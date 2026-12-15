package com.vpr.screenlate.core.media

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

enum class PreviewMode { RESULT, ORIGINAL }

enum class PreviewFailure { SOURCE_UNAVAILABLE, OUTPUT_FAILED, OUTPUT_STALLED, OUTPUT_BUSY }

/** A single mono PCM16 output. Cancellation may interrupt writes and position waits from another thread. */
interface AudioSink : AutoCloseable {
    val playedFrames: Long
    fun write(buffer: ByteArray, offset: Int, size: Int): Int
    fun awaitProgress(timeoutMillis: Long)
    /** Queue bounded output-only tail padding if needed to start/drain a short native stream. */
    fun finishInput(): Boolean
    fun play()
    fun pause()
    fun stop()
    fun flush()
}

/**
 * Owns one playback generation and at most one retiring run. Every run owns its sink, cancellation and leases.
 * Commands may wait briefly for retirement and must run off Main. Callbacks are checked again on delivery.
 */
internal class AudioPreviewPlayer(
    private val snapshotProvider: (AudioRange) -> PcmHistory.Snapshot?,
    private val sampleRate: Int = 48000,
    private val sinkFactory: () -> AudioSink = { AndroidAudioTrackSink(sampleRate) },
    private val callbackExecutor: Executor = Executor { it.run() },
    private val stopTimeoutMillis: Long = 500,
    private val stallTimeoutMillis: Long = 2000,
    private val nowNanos: () -> Long = System::nanoTime,
) : AutoCloseable {
    private val commands = ReentrantLock()
    private val state = Any()
    private val generation = AtomicLong()
    private val playing = AtomicBoolean(false)
    private val position = AtomicLong()
    private val latestProgress = AtomicReference<Progress?>()
    private val progressScheduled = AtomicBoolean()
    private var active: Run? = null
    private var retiring: Run? = null
    private var lastRequest: Request? = null

    init { require(stopTimeoutMillis > 0 && stallTimeoutMillis > 0) }

    val isPlaying: Boolean get() = playing.get()
    val currentFrame: Long get() = position.get()
    val isReleased: Boolean get() = commands.withLock {
        synchronized(state) { active == null } && (retiring?.done?.count ?: 0L) == 0L
    }

    fun play(
        edit: AudioEdit,
        mode: PreviewMode = PreviewMode.RESULT,
        startFrame: Long? = null,
        normalize: Boolean = false,
        speed: Float = PlaybackSpeeds.DEFAULT,
        onProgress: ((Long) -> Unit)? = null,
        onComplete: (() -> Unit)? = null,
        onError: ((PreviewFailure) -> Unit)? = null,
        canStart: () -> Boolean = { true },
        endFrame: Long? = null,
    ) = commands.withLock {
        require(speed.isFinite() && speed in PlaybackSpeeds.MIN..PlaybackSpeeds.MAX) {
            "Unsupported playback speed: $speed"
        }
        if (!canStart()) return@withLock
        val token = generation.incrementAndGet()
        val request = Request(edit, mode, normalize, speed, onProgress, onComplete, onError, canStart)
        lastRequest = request
        if (!retire()) {
            deliver(token) { if (canStart()) onError?.invoke(PreviewFailure.OUTPUT_BUSY) }
            return@withLock
        }
        if (!canStart()) return@withLock
        val requested = startFrame ?: currentFrame.takeIf { it < edit.selection.endExclusive } ?: edit.selection.start
        val start = resolveStart(edit, mode, requested)
        val effectiveEnd = (endFrame ?: edit.selection.endExclusive).coerceIn(start, edit.selection.endExclusive)
        position.set(start)
        val hasFrames = start < effectiveEnd && (
            mode == PreviewMode.ORIGINAL ||
                edit.kept.any { it.intersect(AudioRange(start, effectiveEnd)) != null }
        )
        if (!hasFrames) {
            position.set(effectiveEnd)
            deliver(token) { if (canStart()) { onProgress?.invoke(effectiveEnd); onComplete?.invoke() } }
            return@withLock
        }
        val run = Run(token, request, start, effectiveEnd)
        synchronized(state) { active = run; playing.set(true) }
        Thread({ playRun(run) }, "audio-preview-player").apply { isDaemon = true; start() }
    }

    fun pause() = stop()

    fun stop() = commands.withLock {
        generation.incrementAndGet()
        retire()
        Unit
    }

    fun seek(
        frame: Long,
        edit: AudioEdit? = null,
        mode: PreviewMode = PreviewMode.RESULT,
        normalize: Boolean? = null,
        speed: Float? = null,
    ) = commands.withLock {
        val request = lastRequest
        val effectiveEdit = edit ?: request?.edit
        val effectiveMode = if (edit != null) mode else request?.mode ?: mode
        val effectiveNormalize = normalize ?: request?.normalize ?: false
        val effectiveSpeed = speed ?: request?.speed ?: PlaybackSpeeds.DEFAULT
        require(effectiveSpeed.isFinite() && effectiveSpeed in PlaybackSpeeds.MIN..PlaybackSpeeds.MAX) {
            "Unsupported playback speed: $effectiveSpeed"
        }
        val target = effectiveEdit?.let { resolveStart(it, effectiveMode, frame) } ?: frame
        if (isPlaying && effectiveEdit != null) {
            play(effectiveEdit, effectiveMode, target, effectiveNormalize, effectiveSpeed, request?.progress,
                request?.complete, request?.error, request?.canStart ?: { true })
        } else {
            if (request != null) {
                lastRequest = request.copy(
                    edit = effectiveEdit ?: request.edit,
                    mode = effectiveMode,
                    normalize = effectiveNormalize,
                    speed = effectiveSpeed,
                )
            }
            generation.incrementAndGet()
            retire()
            position.set(target)
        }
    }

    override fun close() { stop() }

    private fun retire(): Boolean {
        val previous = synchronized(state) {
            active.also { run ->
                active = null
                playing.set(false)
                run?.cancelled?.set(true)
            }
        }
        val run = previous ?: retiring ?: return true
        retiring = run
        if (run.interruptSent.compareAndSet(false, true)) {
            Thread({
                run.sinkLock.withLock {
                    run.sink?.let { sink ->
                        runCatching { sink.pause() }
                        runCatching { sink.flush() }
                        runCatching { sink.stop() }
                    }
                }
            }, "audio-preview-stop").apply { isDaemon = true; start() }
        }
        if (!run.done.await(stopTimeoutMillis, TimeUnit.MILLISECONDS)) return false
        retiring = null
        return true
    }

    private fun playRun(run: Run) {
        var failure: PreviewFailure? = null
        try {
            val edit = run.request.edit
            val isOriginal = run.request.mode == PreviewMode.ORIGINAL
            val effectiveSpeed = if (isOriginal) PlaybackSpeeds.DEFAULT else run.request.speed
            val window = AudioRange(run.start, run.end)
            var fullSplicePlan: AudioSplicePlan? = null
            val normalizeGain = if (!isOriginal && (run.request.normalize || (edit.kept.size > 1 && window != edit.selection))) {
                val (plan, gain) = prepareFullEdit(run, analyzeGain = run.request.normalize)
                fullSplicePlan = plan
                gain
            } else null
            val sink = sinkFactory()
            run.sinkLock.withLock {
                run.sink = sink
                if (run.isCurrent) sink.play()
            }
            if (!run.isCurrent) return
            val windowEdit = if (isOriginal) null else AudioEdit(window, edit.exclusions)
            var playSplicePlan: AudioSplicePlan? = null
            var totalInputFrames = window.frames
            val stretcher = if (PlaybackSpeeds.isIdentity(effectiveSpeed)) null else SonicTimeStretcher(sampleRate, effectiveSpeed)
            val checkpoints = if (stretcher != null) mutableListOf(longArrayOf(0L, 0L)) else null
            val readBuffer = ByteArray(4096)
            val outBuffer = if (stretcher != null) ByteArray(8192) else readBuffer
            var writtenFrames = 0L
            var lastHead = 0L
            var lastAdvance = nowNanos()
            var lastReport = 0L
            var checkpointIndex = 0

            fun mapSourceFrame(head: Long): Long {
                if (isOriginal) return (run.start + head).coerceAtMost(run.end)
                val plan = checkNotNull(playSplicePlan)
                val map = checkpoints ?: return plan.sourceFrame(head.coerceIn(0L, plan.outputFrames)).coerceAtMost(run.end)
                while (checkpointIndex + 1 < map.size && map[checkpointIndex + 1][0] <= head) {
                    checkpointIndex++
                }
                val startPoint = map[checkpointIndex]
                val mappedInput = if (checkpointIndex + 1 < map.size) {
                    val endPoint = map[checkpointIndex + 1]
                    val outSpan = maxOf(1L, endPoint[0] - startPoint[0])
                    startPoint[1] + ((head - startPoint[0]) * (endPoint[1] - startPoint[1])) / outSpan
                } else {
                    startPoint[1]
                }
                return plan.sourceFrame(mappedInput.coerceIn(0L, plan.outputFrames)).coerceAtMost(run.end)
            }

            fun updatePosition() {
                val head = sink.playedFrames.coerceIn(0, writtenFrames)
                val now = nowNanos()
                if (head > lastHead) { lastHead = head; lastAdvance = now }
                val sourceFrame = mapSourceFrame(lastHead)
                synchronized(state) {
                    if (active === run && run.isCurrent) position.set(sourceFrame)
                }
                if (now - lastReport >= 50_000_000L) {
                    lastReport = now
                    deliverProgress(run.token) { if (run.isCurrent) run.request.progress?.invoke(sourceFrame) }
                }
            }

            fun waitForOutput(draining: Boolean = false) {
                updatePosition()
                if (draining && lastHead >= writtenFrames) return
                if (nowNanos() - lastAdvance >= stallTimeoutMillis * 1_000_000L) {
                    throw PlaybackException(PreviewFailure.OUTPUT_STALLED)
                }
                sink.awaitProgress(50)
            }

            fun writeOutputChunk(bytes: ByteArray, count: Int, consumedInputEnd: Long) {
                if (count <= 0) return
                if (checkpoints != null) {
                    val last = checkpoints.last()
                    val endOut = writtenFrames + count / 2
                    val clampedIn = consumedInputEnd.coerceIn(last[1], totalInputFrames)
                    if (endOut > last[0]) checkpoints += longArrayOf(endOut, clampedIn)
                }
                if (normalizeGain != null) {
                    AudioNormalizer.applyPcm16(bytes, 0, count, normalizeGain)
                }
                var offset = 0
                while (offset < count && run.isCurrent) {
                    val accepted = sink.write(bytes, offset, count - offset)
                    if (accepted < 0 || accepted > count - offset || accepted % 2 != 0) {
                        throw PlaybackException(PreviewFailure.OUTPUT_FAILED)
                    }
                    if (accepted == 0) {
                        waitForOutput()
                    } else {
                        offset += accepted
                        writtenFrames += accepted / 2
                        updatePosition()
                    }
                }
            }

            val snapshot = if (!run.isCurrent) throw PlaybackException(PreviewFailure.SOURCE_UNAVAILABLE)
            else (try { snapshotProvider(window) } catch (_: Exception) { null }
                ?: throw PlaybackException(PreviewFailure.SOURCE_UNAVAILABLE))
            snapshot.use { lease ->
                if (!run.isCurrent) throw PlaybackException(PreviewFailure.SOURCE_UNAVAILABLE)
                val checkRun: () -> Unit = {
                    if (!run.isCurrent) throw PlaybackException(PreviewFailure.SOURCE_UNAVAILABLE)
                }
                val readLeaseSlice: (AudioRange) -> ByteArray? = { slice -> lease.readBytes(slice, checkRun) }
                playSplicePlan = if (isOriginal) null else {
                    val activeEdit = checkNotNull(windowEdit)
                    fullSplicePlan?.slice(
                        window = window,
                        sampleRate = sampleRate,
                        readSlice = readLeaseSlice,
                        checkActive = checkRun,
                    ) ?: AudioSplicePlan.resolve(
                        edit = activeEdit,
                        sampleRate = sampleRate,
                        readSlice = readLeaseSlice,
                        checkActive = checkRun,
                    )
                }
                totalInputFrames = if (isOriginal) window.frames else checkNotNull(playSplicePlan).outputFrames

                lease.openStream().use { raw ->
                    val input = if (isOriginal) {
                        raw
                    } else {
                        AudioEditInputStream(raw, checkNotNull(windowEdit), checkNotNull(playSplicePlan))
                    }
                    var remaining = totalInputFrames * 2L
                    while (remaining > 0L && run.isCurrent) {
                        val count = minOf(readBuffer.size.toLong(), remaining).toInt()
                        input.readPcm16(readBuffer, count, checkRun)
                        if (stretcher == null) {
                            writeOutputChunk(readBuffer, count, 0L)
                        } else {
                            stretcher.queueBytes(readBuffer, 0, count)
                            while (run.isCurrent) {
                                val outBytes = stretcher.readBytes(outBuffer, 0, outBuffer.size)
                                if (outBytes == 0) break
                                writeOutputChunk(outBuffer, outBytes, stretcher.consumedInputFrames)
                            }
                        }
                        remaining -= count
                    }
                }
            }
            if (stretcher != null && run.isCurrent) {
                stretcher.flush()
                while (run.isCurrent) {
                    val outBytes = stretcher.readBytes(outBuffer, 0, outBuffer.size)
                    if (outBytes == 0) break
                    writeOutputChunk(outBuffer, outBytes, totalInputFrames)
                }
            }
            var inputFinished = false
            while (run.isCurrent && lastHead < writtenFrames) {
                if (!inputFinished) inputFinished = sink.finishInput()
                waitForOutput(draining = true)
            }
            if (run.isCurrent) updatePosition()
        } catch (error: PlaybackException) {
            failure = error.reason
        } catch (_: Exception) {
            failure = PreviewFailure.OUTPUT_FAILED
        } finally {
            run.sinkLock.withLock {
                run.sink?.let { sink ->
                    runCatching { sink.stop() }
                    runCatching { sink.flush() }
                    if (runCatching { sink.close() }.isFailure && failure == null) failure = PreviewFailure.OUTPUT_FAILED
                }
                run.sink = null
            }
            synchronized(state) {
                if (active === run) {
                    if (failure == null && run.isCurrent) position.set(run.end)
                    active = null
                    playing.set(false)
                }
            }
            run.done.countDown()
            if (run.isCurrent) {
                latestProgress.updateAndGet { old -> if (old != null && old.token == run.token) null else old }
                val result = failure
                deliver(run.token) {
                    if (!run.isCurrent) return@deliver
                    if (result == null) {
                        run.request.progress?.invoke(run.end)
                        run.request.complete?.invoke()
                    } else run.request.error?.invoke(result)
                }
            }
        }
    }

    private fun deliver(token: Long, callback: () -> Unit) {
        runCatching {
            callbackExecutor.execute {
                if (generation.get() == token) runCatching(callback)
            }
        }
    }

    private fun deliverProgress(token: Long, callback: () -> Unit) {
        if (generation.get() != token) return
        latestProgress.updateAndGet { old ->
            if (old == null || token >= old.token) Progress(token, callback) else old
        }
        scheduleProgress()
    }

    private fun scheduleProgress() {
        if (!progressScheduled.compareAndSet(false, true)) return
        try {
            callbackExecutor.execute {
                val progress = latestProgress.getAndSet(null)
                try {
                    if (progress != null && generation.get() == progress.token) runCatching(progress.callback)
                } finally {
                    progressScheduled.set(false)
                    if (latestProgress.get() != null) scheduleProgress()
                }
            }
        } catch (_: Exception) {
            latestProgress.set(null)
            progressScheduled.set(false)
        }
    }

    private data class Progress(val token: Long, val callback: () -> Unit)

    private fun prepareFullEdit(run: Run, analyzeGain: Boolean): Pair<AudioSplicePlan, Float?> {
        val edit = run.request.edit
        if (edit.outputFrames <= 0L) return AudioSplicePlan.none(edit) to if (analyzeGain) 1.0f else null
        if (!run.isCurrent) throw PlaybackException(PreviewFailure.SOURCE_UNAVAILABLE)
        val snapshot = try { snapshotProvider(edit.selection) } catch (_: Exception) { null }
            ?: throw PlaybackException(PreviewFailure.SOURCE_UNAVAILABLE)
        return snapshot.use { lease ->
            if (!run.isCurrent) throw PlaybackException(PreviewFailure.SOURCE_UNAVAILABLE)
            val checkRun: () -> Unit = {
                if (!run.isCurrent) throw PlaybackException(PreviewFailure.SOURCE_UNAVAILABLE)
            }
            val plan = AudioSplicePlan.resolve(
                edit = edit,
                sampleRate = sampleRate,
                readSlice = { slice -> lease.readBytes(slice, checkRun) },
                checkActive = checkRun,
            )
            if (!analyzeGain) return@use plan to null
            if (plan.outputFrames <= 0L) return@use plan to 1.0f
            val gain = lease.openStream().use { raw ->
                AudioNormalizer.analyze(
                    AudioEditInputStream(raw, edit, plan),
                    plan.outputFrames,
                    sampleRate,
                    checkRun,
                )
            }
            plan to gain
        }
    }

    private fun resolveStart(edit: AudioEdit, mode: PreviewMode, frame: Long): Long {
        val clamped = frame.coerceIn(edit.selection.start, edit.selection.endExclusive)
        return if (mode == PreviewMode.ORIGINAL) clamped else edit.sourceFrame(edit.resultOffset(clamped))
    }

    private data class Request(
        val edit: AudioEdit, val mode: PreviewMode, val normalize: Boolean,
        val speed: Float,
        val progress: ((Long) -> Unit)?, val complete: (() -> Unit)?, val error: ((PreviewFailure) -> Unit)?,
        val canStart: () -> Boolean,
    )

    private class Run(val token: Long, val request: Request, val start: Long, val end: Long) {
        val cancelled = AtomicBoolean(false)
        val isCurrent: Boolean get() = !cancelled.get() && request.canStart()
        val interruptSent = AtomicBoolean(false)
        val done = CountDownLatch(1)
        val sinkLock = ReentrantLock()
        var sink: AudioSink? = null
    }

    private class PlaybackException(val reason: PreviewFailure) : Exception()
}
