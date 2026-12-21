package com.vpr.screenlate.core.media

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.vpr.screenlate.core.common.audio.PlaybackCoordinator
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface SentenceRecordingState {
    data object Idle : SentenceRecordingState
    data object Starting : SentenceRecordingState
    data class Recording(val startTimeMillis: Long) : SentenceRecordingState
    data object Stopping : SentenceRecordingState
    data class Stopped(val state: PcmCoordinatorState) : SentenceRecordingState
    data class Failed(val failure: PcmCoordinatorFailure) : SentenceRecordingState
}

/** Owns recording sessions. File, platform and worker waits suspend callers instead of blocking Main. */
@Singleton
class SentenceRecorder internal constructor(
    private val storageDir: File,
    private val settingsRepository: RecordingSettingsRepository,
    private val nowMillis: () -> Long = { SystemClock.elapsedRealtime() },
    private val nowNanos: () -> Long = { SystemClock.elapsedRealtimeNanos() },
    private val previewCallbackExecutor: Executor = Executor { it.run() },
    private val playback: PlaybackCoordinator = PlaybackCoordinator(),
    private val previewSinkFactory: (() -> AudioSink)? = null,
    private val storageLedger: PcmStorageLedger = PcmStorageLedger(),
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        settingsRepository: RecordingSettingsRepository,
        playback: PlaybackCoordinator,
    ) : this(File(context.noBackupFilesDir, RECORDING_DIR_NAME), settingsRepository,
        previewCallbackExecutor = ContextCompat.getMainExecutor(context), playback = playback) {
        runCatching { initializedAppRoots.add(storageDir.canonicalPath) }
    }

    private val lifecycle = Mutex()
    private val previewCommands = Mutex()
    private val waveforms = Mutex()
    private val analysis = Mutex()
    private val previewRequest = AtomicLong()
    private val generation = AtomicLong()
    private var waveformContext: AudioContextId? = null
    private var waveformIndex: WaveformIndex? = null
    internal val waveformCacheContext: AudioContextId? get() = waveformContext
    internal val waveformCacheBytes: Long get() = waveformIndex?.allocatedBytes ?: 0L
    private class ContextOwner(val session: PcmStorageCoordinator) {
        var uiOwned = true
        var readers = 0
    }
    private val contexts = mutableMapOf<AudioContextId, ContextOwner>()

    /** Holds the original stopped source through an already started note operation. Close is idempotent. */
    class ContextLease internal constructor(private val release: suspend () -> Unit) {
        private val closed = AtomicBoolean()
        suspend fun close() {
            if (closed.compareAndSet(false, true)) withContext(NonCancellable) { release() }
        }
    }

    /** Metadata-only acquisition, before an attachment chooser or another suspension can release the scan. */
    fun retainContext(id: AudioContextId): ContextLease? = synchronized(contexts) {
        val owner = contexts[id]?.takeIf { it.uiOwned } ?: return@synchronized null
        owner.readers++
        ContextLease { releaseReader(id) }
    }

    fun isRecording(id: AudioContextId): Boolean = contextSession(id)?.currentState == PcmCoordinatorState.RUNNING
    @Volatile private var coordinator: PcmStorageCoordinator? = null
    @Volatile private var currentSource: AudioSource? = null
    private var abandonedCleaned = false
    @Volatile private var previewPlayer: AudioPreviewPlayer? = null
    private var previewSession: PcmStorageCoordinator? = null
    private var previewSampleRate: Int = DEFAULT_SAMPLE_RATE
    private var previewLease: PlaybackCoordinator.Lease? = null
    private var previewStopped: (() -> Unit)? = null
    private val _recordingState = MutableStateFlow<SentenceRecordingState>(SentenceRecordingState.Idle)
    val recordingState: StateFlow<SentenceRecordingState> = _recordingState.asStateFlow()
    val isRecording: Boolean get() = recordingState.value is SentenceRecordingState.Recording
    val isCaptureActive: Boolean get() = coordinator?.hasActiveInput == true || when (recordingState.value) {
        SentenceRecordingState.Starting, is SentenceRecordingState.Recording, SentenceRecordingState.Stopping -> true
        else -> false
    }

    suspend fun prepareCapture(): PlaybackCoordinator.CaptureLease? = playback.beginCapture().also {
        if (it == null) _recordingState.value = SentenceRecordingState.Failed(PcmCoordinatorFailure.PLAYBACK_STOP_FAILED)
    }

    suspend fun start(source: AudioSource): Boolean {
        var attempt: PcmStorageCoordinator? = null
        var previous: PcmStorageCoordinator? = null
        var replaced = false
        var sourceReleased = false
        var captureLease: PlaybackCoordinator.CaptureLease? = null
        var captureTransferred = false
        try {
            return withContext(Dispatchers.IO) {
                lifecycle.withLock {
                    currentCoroutineContext().ensureActive()
                    if (isRecording) {
                        if (source !== currentSource) {
                            source.close()
                            sourceReleased = true
                        }
                        return@withLock true
                    }
                    stopPreview()
                    coordinator?.stop()
                    if (coordinator?.hasActiveInput == true) {
                        source.close()
                        sourceReleased = true
                        return@withLock false
                    }
                    previous = coordinator
                    currentCoroutineContext().ensureActive()
                    captureLease = prepareCapture()
                    if (captureLease == null) {
                        source.close()
                        sourceReleased = true
                        _recordingState.value = SentenceRecordingState.Failed(PcmCoordinatorFailure.PLAYBACK_STOP_FAILED)
                        return@withLock false
                    }
                    val initialLimits = try {
                        cleanupAbandonedSessions()
                        settingsRepository.settings.first().limits
                    } catch (error: IOException) {
                        runCatching { source.close() }
                        sourceReleased = true
                        _recordingState.value = SentenceRecordingState.Failed(PcmCoordinatorFailure.STORAGE_IO_ERROR)
                        Log.w(TAG, "Cannot prepare recording storage", error.redacted())
                        return@withLock false
                    }
                    val limits = AtomicReference(initialLimits)
                    // This observer belongs to the capture session. The PCM owner reads the latest value before pruning.
                    val limitsWatch = CoroutineScope(Dispatchers.IO).launch(start = CoroutineStart.UNDISPATCHED) {
                        settingsRepository.settings.map { it.limits }.distinctUntilChanged()
                            .catch { failure -> Log.w(TAG, "Cannot observe recording limits", failure.redacted()) }
                            .collect(limits::set)
                    }
                    val token = generation.incrementAndGet()
                    val sessionCapture = checkNotNull(captureLease)
                    var inputReleased = false
                    var terminal = false
                    val session = try {
                        PcmStorageCoordinator(
                            directory = File(storageDir, UUID.randomUUID().toString()),
                            limits = limits.get(),
                            config = PcmCoordinatorConfig(sampleRate = source.sampleRate, storageLedger = storageLedger),
                            nowMillis = nowMillis,
                            nowNanos = nowNanos,
                            retireWhenUnused = true,
                            currentLimits = limits::get,
                            onInputReleased = {
                                inputReleased = true
                                if (terminal) sessionCapture.close()
                            },
                            onStateChanged = { state, failure ->
                                if (generation.get() == token) {
                                    if (state == PcmCoordinatorState.CLOSED) currentSource = null
                                    _recordingState.value = when (state) {
                                        PcmCoordinatorState.STARTING -> SentenceRecordingState.Starting
                                        PcmCoordinatorState.RUNNING -> SentenceRecordingState.Recording(nowMillis())
                                        PcmCoordinatorState.STOPPING -> SentenceRecordingState.Stopping
                                        PcmCoordinatorState.STOPPED -> SentenceRecordingState.Stopped(state)
                                        PcmCoordinatorState.FAILED -> SentenceRecordingState.Failed(checkNotNull(failure))
                                        else -> _recordingState.value
                                    }
                                }
                                if (state == PcmCoordinatorState.STOPPED || state == PcmCoordinatorState.FAILED ||
                                    state == PcmCoordinatorState.CLOSED) {
                                    limitsWatch.cancel()
                                    terminal = true
                                    if (inputReleased || state == PcmCoordinatorState.CLOSED) sessionCapture.close()
                                }
                            },
                        )
                    } catch (error: Throwable) {
                        limitsWatch.cancel()
                        throw error
                    }
                    attempt = session
                    captureTransferred = true
                    coordinator = session
                    currentSource = source
                    val started = try {
                        session.start(source)
                    } catch (error: Throwable) {
                        limitsWatch.cancel()
                        throw error
                    }
                    if (started) {
                        currentCoroutineContext().ensureActive()
                        replaced = true
                        previous?.let { old ->
                            retireUiContexts(old)
                            if (!hasReaders(old)) old.close()
                        }
                    } else {
                        limitsWatch.cancel()
                        session.close()
                        coordinator = previous
                        currentSource = null
                    }
                    started
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) {
                lifecycle.withLock {
                    val session = attempt
                    if (session != null) {
                        session.close()
                        if (coordinator === session && session.isReleased) {
                            coordinator = previous.takeUnless { replaced }
                            currentSource = null
                            generation.incrementAndGet()
                            _recordingState.value = SentenceRecordingState.Stopped(PcmCoordinatorState.STOPPED)
                        }
                    } else if (!sourceReleased && source !== currentSource) source.close()
                }
            }
            throw cancelled
        } finally {
            if (!captureTransferred) captureLease?.close()
        }
    }

    suspend fun stop() = withContext(NonCancellable + Dispatchers.IO) {
        lifecycle.withLock { coordinator?.stop() }
        Unit
    }

    suspend fun acquireScan(scanMillis: Long = nowMillis()): AudioContextId? {
        var session: PcmStorageCoordinator? = null
        var acquired: AudioContextId? = null
        try {
            return withContext(Dispatchers.IO) {
                lifecycle.withLock {
                    session = coordinator
                    val limits = settingsRepository.settings.first().limits
                    val replaced = synchronized(contexts) {
                        if (contexts.values.any { it.session === session && it.readers > 0 }) null
                        else contexts.values.filter { it.session === session && it.uiOwned }
                            .also { owners -> owners.forEach { it.uiOwned = false } }
                    } ?: return@withLock null
                    try {
                        session?.acquireScan(scanMillis, limits).also { id ->
                            acquired = id
                            if (id != null) synchronized(contexts) {
                                contexts.entries.removeAll { it.value.session === session }
                                contexts[id] = ContextOwner(checkNotNull(session))
                            }
                        }
                    } finally {
                        if (acquired == null) synchronized(contexts) { replaced.forEach { it.uiOwned = true } }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) {
                lifecycle.withLock {
                    acquired?.let { releaseUiContext(it) }
                }
            }
            throw cancelled
        }
    }

    suspend fun prepareEditor(id: AudioContextId, openMillis: Long = nowMillis()): AudioTimelineView? =
        withContext(Dispatchers.IO) { lifecycle.withLock { contextSession(id)?.prepareEditor(id, openMillis) } }

    suspend fun openEditor(id: AudioContextId, openMillis: Long = nowMillis()): AudioTimelineView? =
        withContext(Dispatchers.IO) { lifecycle.withLock { contextSession(id)?.openEditor(id, openMillis) } }

    suspend fun refresh(id: AudioContextId, refreshMillis: Long = nowMillis()): AudioTimelineView? =
        withContext(Dispatchers.IO) { lifecycle.withLock { contextSession(id)?.refresh(id, refreshMillis) } }

    /** Current retention/availability without opening or refreshing the shown source. */
    suspend fun view(id: AudioContextId): AudioTimelineView? =
        withContext(Dispatchers.IO) { lifecycle.withLock { contextSession(id)?.view(id) } }

    suspend fun releaseContext(id: AudioContextId) = withContext(NonCancellable + Dispatchers.IO) {
        lifecycle.withLock { releaseUiContext(id) }
        Unit
    }

    internal suspend fun snapshot(range: AudioRange, contextId: AudioContextId? = null): PcmHistory.Snapshot? {
        var acquired: PcmHistory.Snapshot? = null
        try {
            return withContext(Dispatchers.IO) {
                lifecycle.withLock {
                    val session = if (contextId == null) coordinator else contextSession(contextId)
                    if (contextId != null && session?.view(contextId) == null) return@withLock null
                    snapshotFrom(session, range).also { acquired = it }
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { acquired?.close() }
            throw cancelled
        }
    }

    suspend fun waveformSummary(range: AudioRange, buckets: Int = 200, contextId: AudioContextId? = null): WaveformSummary? = withContext(Dispatchers.IO) {
        if (range.frames <= 0 || buckets !in 1..2048) return@withContext null
        val caller = currentCoroutineContext()
        try {
            val cached = if (contextId == null) null else lifecycle.withLock {
                val owner = synchronized(contexts) { contexts[contextId] }
                val shown = owner?.session?.view(contextId)?.source
                if (owner != null && shown != null && shown.intersect(range) == range) shown else null
            }
            if (cached != null) {
                return@withContext waveforms.withLock {
                    val current = waveformIndex
                    val index = if (waveformContext == contextId && current?.startFrame == cached.start) current else {
                        // Only one rebuildable cache is retained across current and leased contexts.
                        waveformContext = contextId
                        WaveformIndex(cached.start).also { waveformIndex = it }
                    }
                    if (index.endFrame < cached.endExclusive) {
                        val tail = AudioRange(index.endFrame, cached.endExclusive)
                        val snapshot = snapshot(tail, contextId) ?: return@withLock null
                        snapshot.use { lease -> lease.openStream().use { index.append(it, tail) { caller.ensureActive() } } }
                    }
                    index.summary(range, buckets)
                }
            }
            val snapshot = snapshot(range, contextId) ?: return@withContext null
            snapshot.use { lease -> lease.openStream().use { WaveformSummary.compute(it, range, buckets) { caller.ensureActive() } } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Waveform computation failed: ${e.redacted()}")
            null
        }
    }

    suspend fun findSilence(
        range: AudioRange,
        sampleRate: Int? = null,
        minSilenceMillis: Long = SilenceDetector.DEFAULT_MIN_SILENCE_MILLIS,
        edgePaddingMillis: Long = SilenceDetector.DEFAULT_EDGE_PADDING_MILLIS,
        contextId: AudioContextId? = null,
    ): List<AudioRange> = withContext(Dispatchers.IO) {
        val caller = currentCoroutineContext()
        val effectiveSampleRate = sampleRate ?: sessionSampleRate(contextId)
        analysis.withLock {
            val snapshot = snapshot(range, contextId) ?: return@withLock emptyList()
            snapshot.use { lease ->
                try {
                    lease.openStream().use {
                        SilenceDetector.findSilenceCuts(
                            stream = it,
                            range = range,
                            sampleRate = effectiveSampleRate,
                            minSilenceMillis = minSilenceMillis,
                            edgePaddingMillis = edgePaddingMillis,
                            readSlice = { slice -> lease.readBytes(slice) { caller.ensureActive() } },
                            checkActive = { caller.ensureActive() },
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w(TAG, "Silence search failed: ${e.redacted()}")
                    emptyList()
                }
            }
        }
    }

    fun initialBounds(view: AudioTimelineView, sampleRate: Int = view.sampleRate): AudioRange? =
        view.source?.let { InitialSelection.suggest(view.scanFrame, it, sampleRate) }

    suspend fun initialSelection(view: AudioTimelineView, sampleRate: Int = view.sampleRate): AudioEdit? = withContext(Dispatchers.IO) {
        val source = view.source ?: return@withContext null
        val initial = InitialSelection.suggest(view.scanFrame, source, sampleRate) ?: return@withContext null
        val caller = currentCoroutineContext()
        analysis.withLock {
            val snapshot = snapshot(initial, view.contextId) ?: return@withLock AudioEdit(initial)
            snapshot.use { lease ->
                try {
                    val quiet = lease.openStream().use {
                        SilenceDetector.detectLeadingQuiet(
                            stream = it,
                            range = initial,
                            sampleRate = sampleRate,
                            readSlice = { slice -> lease.readBytes(slice) { caller.ensureActive() } },
                            checkActive = { caller.ensureActive() },
                        )
                    }
                    AudioEdit(InitialSelection.refine(initial, quiet, sampleRate))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    AudioEdit(initial)
                }
            }
        }
    }

    suspend fun startPreview(
        edit: AudioEdit,
        mode: PreviewMode = PreviewMode.RESULT,
        startFrame: Long? = null,
        onProgress: ((Long) -> Unit)? = null,
        onComplete: (() -> Unit)? = null,
        onError: ((PreviewFailure) -> Unit)? = null,
        onStopped: (() -> Unit)? = null,
        contextId: AudioContextId? = null,
        normalize: Boolean? = null,
        speed: Float = PlaybackSpeeds.DEFAULT,
        canStart: () -> Boolean = { true },
        endFrame: Long? = null,
    ) {
        require(speed.isFinite() && speed in PlaybackSpeeds.MIN..PlaybackSpeeds.MAX) {
            "Unsupported playback speed: $speed"
        }
        if (!canStart()) return
        val shouldNormalize = resolveNormalize(normalize)
        val request = previewRequest.incrementAndGet()
        var requestLease: PlaybackCoordinator.Lease? = null
        requestLease = playback.acquire { stopPreviewOwned(requestLease) }
        val lease = requestLease ?: run {
            previewCallbackExecutor.execute {
                if (previewRequest.get() == request) runCatching { onError?.invoke(PreviewFailure.OUTPUT_BUSY) }
            }
            return
        }
        var installed = false
        try {
            previewCommands.withLock {
                val caller = currentCoroutineContext()
                withContext(NonCancellable + Dispatchers.IO) {
                    caller.ensureActive()
                    if (!lease.isCurrent || !canStart()) return@withContext
                    val session = if (contextId == null) coordinator else contextSession(contextId)
                    if (contextId != null && session?.view(contextId) == null) {
                        previewCallbackExecutor.execute {
                            if (previewRequest.get() == request) runCatching { onError?.invoke(PreviewFailure.SOURCE_UNAVAILABLE) }
                        }
                        return@withContext
                    }
                    val deliveredTerminal = AtomicBoolean(false)
                    previewLease = lease
                    previewStopped = {
                        previewCallbackExecutor.execute {
                            if (previewRequest.get() == request && deliveredTerminal.compareAndSet(false, true)) {
                                runCatching { onStopped?.invoke() }
                            }
                        }
                    }
                    installed = true
                    val sampleRate = session?.sampleRate ?: DEFAULT_SAMPLE_RATE
                    if (previewPlayer != null && (previewSession !== session || previewSampleRate != sampleRate)) {
                        previewPlayer?.close()
                        if (previewPlayer?.isReleased == false) {
                            previewStopped = null
                            previewCallbackExecutor.execute {
                                if (lease.isCurrent && previewRequest.get() == request && deliveredTerminal.compareAndSet(false, true)) {
                                    runCatching { onError?.invoke(PreviewFailure.OUTPUT_BUSY) }
                                }
                            }
                            return@withContext
                        }
                        previewPlayer = null
                    }
                    val player = previewPlayer ?: AudioPreviewPlayer(
                        snapshotProvider = { snapshotFrom(session, it) },
                        sampleRate = sampleRate,
                        callbackExecutor = previewCallbackExecutor,
                        sinkFactory = previewSinkFactory ?: { AndroidAudioTrackSink(sampleRate) },
                    ).also { previewPlayer = it; previewSession = session; previewSampleRate = sampleRate }
                    player.play(edit, mode, startFrame,
                        normalize = shouldNormalize,
                        speed = speed,
                        onProgress = { if (lease.isCurrent) onProgress?.invoke(it) },
                        onComplete = {
                            if (lease.isCurrent && deliveredTerminal.compareAndSet(false, true)) {
                                lease.close()
                                onComplete?.invoke()
                            }
                        },
                        onError = {
                            if (lease.isCurrent && deliveredTerminal.compareAndSet(false, true)) {
                                if (it != PreviewFailure.OUTPUT_BUSY) lease.close()
                                onError?.invoke(it)
                            }
                        }, canStart = { lease.isCurrent && canStart() }, endFrame = endFrame)
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { stopPreviewOwned(lease) }
            throw cancelled
        } finally {
            if (!installed) lease.close()
        }
    }

    suspend fun pausePreview() = previewCommands.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            previewPlayer?.pause()
            previewStopped?.invoke()
            previewStopped = null
            if (previewPlayer?.isReleased != false) { previewLease?.close(); previewLease = null }
        }
    }

    suspend fun stopPreview() { stopPreviewOwned(null) }

    private suspend fun stopPreviewOwned(lease: PlaybackCoordinator.Lease?): Boolean = previewCommands.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            if (lease != null && previewLease !== lease) return@withContext true
            previewPlayer?.close()
            previewStopped?.invoke()
            previewStopped = null
            if (previewPlayer?.isReleased == false) return@withContext false
            previewPlayer = null
            previewSession = null
            previewLease?.close()
            previewLease = null
            true
        }
    }

    suspend fun seekPreview(
        frame: Long,
        edit: AudioEdit? = null,
        mode: PreviewMode = PreviewMode.RESULT,
        normalize: Boolean? = null,
        speed: Float? = null,
    ) = previewCommands.withLock {
        withContext(Dispatchers.IO) {
            if (previewPlayer?.isPlaying == true && previewLease?.isCurrent != true) return@withContext
            previewPlayer?.seek(frame, edit, mode, normalize, speed)
            Unit
        }
    }

    val isPreviewPlaying: Boolean get() = previewPlayer?.isPlaying == true
    val previewPosition: Long get() = previewPlayer?.currentFrame ?: 0L

    data class ExportOutcome(val isQuiet: Boolean, val isDigitalSilence: Boolean = false)

    suspend fun export(
        edit: AudioEdit,
        outputFile: File,
        sampleRate: Int? = null,
        contextId: AudioContextId? = null,
        normalize: Boolean? = null,
        speed: Float = PlaybackSpeeds.DEFAULT,
    ): ExportOutcome? = withContext(Dispatchers.IO) {
        require(speed.isFinite() && speed in PlaybackSpeeds.MIN..PlaybackSpeeds.MAX) {
            "Unsupported playback speed: $speed"
        }
        val caller = currentCoroutineContext()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext null
        val effectiveSampleRate = sampleRate ?: sessionSampleRate(contextId)
        val shouldNormalize = resolveNormalize(normalize)
        val snapshot = snapshot(edit.selection, contextId) ?: return@withContext null
        snapshot.use { lease ->
            try {
                val splicePlan = AudioSplicePlan.resolve(
                    edit = edit,
                    sampleRate = effectiveSampleRate,
                    readSlice = { slice -> lease.readBytes(slice) { caller.ensureActive() } },
                    checkActive = { caller.ensureActive() },
                )
                val normalizeGain = if (shouldNormalize && splicePlan.outputFrames > 0L) {
                    lease.openStream().use {
                        AudioNormalizer.analyze(
                            AudioEditInputStream(it, edit, splicePlan),
                            splicePlan.outputFrames,
                            effectiveSampleRate,
                        ) {
                            caller.ensureActive()
                        }
                    }
                } else null
                val result = lease.openStream().use {
                    AudioExporter.exportOpus(
                        stream = AudioEditInputStream(it, edit, splicePlan),
                        edit = edit,
                        sampleRate = effectiveSampleRate,
                        destination = outputFile,
                        normalizeGain = normalizeGain,
                        speed = speed,
                        checkActive = { caller.ensureActive() },
                        outputFrames = splicePlan.outputFrames,
                    )
                }
                ExportOutcome(isQuiet = result.isQuiet, isDigitalSilence = result.isDigitalSilence)
            } catch (cancelled: CancellationException) {
                outputFile.delete()
                throw cancelled
            } catch (e: Exception) {
                Log.w(TAG, "Export failed: ${e.redacted()}")
                outputFile.delete()
                null
            }
        }
    }

    /** Drops only derived memory; retained PCM remains available and the next waveform request rebuilds the cache. */
    suspend fun releaseRebuildableCaches() {
        // Never wait for this cache while holding lifecycle: waveform loading acquires lifecycle for snapshots.
        waveforms.withLock {
            waveformContext = null
            waveformIndex = null
        }
    }

    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        lifecycle.withLock {
            stopPreview()
            coordinator?.stop()
            if (coordinator?.hasActiveInput == true) return@withLock
            retireUiContexts(null)
            if (!hasReaders(coordinator)) coordinator?.close()
            if (!hasReaders(coordinator) && coordinator?.isReleased == false) return@withLock
            coordinator = null
            currentSource = null
            generation.incrementAndGet()
            _recordingState.value = SentenceRecordingState.Idle
            abandonedCleaned = false
            runCatching { storageDir.canonicalPath }.getOrNull()?.let { rootPath ->
                synchronized(storageCleanupLock) { activeRoots.remove(rootPath) }
            }
        }
        releaseRebuildableCaches()
    }

    private suspend fun resolveNormalize(normalize: Boolean?): Boolean =
        normalize ?: settingsRepository.cachedSettingsOrNull?.normalizeAudio
            ?: settingsRepository.settings.first().normalizeAudio

    private fun contextSession(id: AudioContextId): PcmStorageCoordinator? =
        synchronized(contexts) { contexts[id]?.session }

    private fun sessionSampleRate(contextId: AudioContextId? = null): Int =
        (if (contextId == null) coordinator else contextSession(contextId))?.sampleRate ?: DEFAULT_SAMPLE_RATE

    private fun hasReaders(session: PcmStorageCoordinator?): Boolean = synchronized(contexts) {
        session != null && contexts.values.any { it.session === session && it.readers > 0 }
    }

    /** Called under lifecycle; no native/worker call is made while the metadata monitor is held. */
    private fun retireUiContexts(session: PcmStorageCoordinator?) {
        val ids = synchronized(contexts) {
            contexts.filterValues { session == null || it.session === session }.keys.toList()
        }
        ids.forEach(::releaseUiContext)
    }

    private fun releaseUiContext(id: AudioContextId) {
        val released = synchronized(contexts) {
            val owner = contexts[id] ?: return@synchronized null
            owner.uiOwned = false
            if (owner.readers == 0) contexts.remove(id) else null
        }
        released?.let { retireContext(id, it) }
    }

    private suspend fun releaseReader(id: AudioContextId) = withContext(NonCancellable + Dispatchers.IO) {
        lifecycle.withLock {
            val released = synchronized(contexts) {
                val owner = checkNotNull(contexts[id])
                check(owner.readers > 0)
                owner.readers--
                if (!owner.uiOwned && owner.readers == 0) contexts.remove(id) else null
            }
            released?.let { retireContext(id, it) }
        }
    }

    private fun retireContext(id: AudioContextId, owner: ContextOwner) {
        owner.session.releaseContext(id)
        if (owner.session !== coordinator) owner.session.close()
    }

    private fun snapshotFrom(session: PcmStorageCoordinator?, range: AudioRange): PcmHistory.Snapshot? =
        try { session?.snapshot(range) } catch (_: IllegalStateException) { null } catch (_: java.io.IOException) { null }

    /** Runs once before this singleton owns any session; later starts must not sweep live prior leases. */
    private fun cleanupAbandonedSessions() {
        if (abandonedCleaned) return
        if (!storageDir.isDirectory && !storageDir.mkdirs()) throw IOException("Cannot create recording directory")
        val root = storageDir.canonicalFile
        synchronized(storageCleanupLock) {
            activeRoots.add(root.path)
            sweepAbandonedDirectories(root)
        }
        abandonedCleaned = true
    }

    companion object {
        private const val TAG = "SentenceRecorder"
        private const val RECORDING_DIR_NAME = "sentence_recording"
        private const val DEFAULT_SAMPLE_RATE = 48_000
        private val storageCleanupLock = Any()
        private val activeRoots = ConcurrentHashMap.newKeySet<String>()
        private val initializedAppRoots = ConcurrentHashMap.newKeySet<String>()

        fun hasInitializedInstance(context: Context): Boolean =
            runCatching { File(context.noBackupFilesDir, RECORDING_DIR_NAME).canonicalPath in initializedAppRoots }
                .getOrDefault(false)

        fun cleanupOrphanedStorage(context: Context) {
            cleanupOrphanedStorage(File(context.noBackupFilesDir, RECORDING_DIR_NAME))
        }

        internal fun cleanupOrphanedStorage(directory: File) {
            val root = runCatching { directory.canonicalFile }.getOrNull() ?: return
            if (!root.isDirectory) return
            synchronized(storageCleanupLock) {
                if (root.path in activeRoots) return
                runCatching { sweepAbandonedDirectories(root) }
            }
        }

        private fun sweepAbandonedDirectories(root: File) {
            fun clear(directory: File) {
                PcmStorageCoordinator.cleanAbandonedFiles(directory)
                val remaining = directory.listFiles() ?: throw IOException("Cannot read recording directory")
                if (remaining.any { it.isFile && (it.name.endsWith(".pcm") || it.name.endsWith(".tmp")) }) {
                    throw IOException("Cannot clear abandoned recording files")
                }
            }
            clear(root)
            for (child in root.listFiles() ?: throw IOException("Cannot read recording directory")) {
                if (!child.isDirectory || child.canonicalFile.parentFile != root) continue
                if (runCatching { UUID.fromString(child.name) }.isFailure) continue
                clear(child)
                child.delete() // Only empty session directories are removed; unrelated contents stay intact.
            }
        }
    }
}
