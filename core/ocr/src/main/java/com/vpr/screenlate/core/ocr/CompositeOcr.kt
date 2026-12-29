package com.vpr.screenlate.core.ocr

import android.graphics.Bitmap
import android.os.SystemClock
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.ocr.lens.LensHttpException
import com.vpr.screenlate.core.ocr.lens.LensOcrEngine
import com.vpr.screenlate.core.ocr.model.DeviceOcr
import java.io.IOException
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

sealed interface OcrUpdate {
    val page: OcrPage

    /** On-device result shown while Lens is still pending. A [Final] update always follows. */
    data class Draft(override val page: OcrPage) : OcrUpdate

    /** The result to keep. [lensError] is set when Lens failed or was skipped and [page] comes from the device. */
    data class Final(override val page: OcrPage, val lensError: Throwable? = null) : OcrUpdate
}

class OfflineException : IOException("No network connection")

/** Lens refused recent requests (e.g. HTTP 429); it is not asked again for a while. */
class LensPausedException : IOException("Lens refused recent requests")

/**
 * Runs the device ([DeviceOcr]: ML Kit, or an engine with downloaded models) and Lens in parallel: device pages are
 * emitted as [OcrUpdate.Draft]s while Lens is pending, the Lens page as the [OcrUpdate.Final]. Without network or after
 * a Lens failure the device page of the whole image becomes final. [OcrOptions] can leave out either engine; a
 * language the device cannot read goes to Lens alone.
 *
 * The device first reads a band around the aim ([FocusBand]), and another one when the aim has moved out of it meanwhile,
 * so the word under the aim has a draft long before the whole screen is read.
 */
@Singleton
class CompositeOcr internal constructor(
    private val lens: OcrEngine,
    private val device: OcrEngine,
    private val isOnline: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val heightOf: (Bitmap) -> Int = Bitmap::getHeight,
    private val cropRows: (Bitmap, IntRange) -> Bitmap = { image, rows ->
        Bitmap.createBitmap(image, 0, rows.first, image.width, rows.last - rows.first + 1)
    },
    private val copyOf: (Bitmap) -> Bitmap = { it.copy(it.config ?: Bitmap.Config.ARGB_8888, false) },
    private val release: (Bitmap) -> Unit = Bitmap::recycle,
    /** Where images are copied and cropped, off the collector's (main) thread. */
    private val worker: CoroutineContext = Dispatchers.Default,
    /** What reads a language on the device, now and after each change ([DeviceOcr.activeUpdates]). */
    private val deviceModels: (Language) -> Flow<Any?> = { emptyFlow() },
) {
    @Inject
    constructor(lens: LensOcrEngine, device: DeviceOcr, networkStatus: NetworkStatus) :
        this(lens, device, networkStatus::isOnline, deviceModels = device::activeUpdates)

    /**
     * @param focus the aim's row in [image] at the moment, or null without an aim.
     * @return pages with their words as [language] writes them ([inLanguage]).
     */
    fun recognize(
        image: Bitmap,
        language: Language,
        options: OcrOptions = OcrOptions(),
        focus: () -> Float? = { null },
    ): Flow<OcrUpdate> = channelFlow {
        // A language the device cannot read goes to the cloud alone, unless the device alone was asked for.
        (device as? DeviceOcr)?.ensureReady()
        val deviceReads = deviceReads(language)
        if (!deviceReads && options.engines == OcrEngines.DEVICE) throw NoDeviceOcrException()
        if (options.engines == OcrEngines.CLOUD || !deviceReads) {
            if (!deviceReads) Log.d(TAG, "No on-device recognition for ${language.code}; cloud only")
            send(OcrUpdate.Final(recognizeWithLens(image, language)))
            return@channelFlow
        }
        val lensSkipped = when {
            options.engines == OcrEngines.DEVICE -> null
            !withContext(worker) { isOnline() } -> OfflineException()
            lensPaused() -> LensPausedException()
            else -> null
        }
        val useLens = options.engines == OcrEngines.BOTH && lensSkipped == null
        val wholeImage = CompletableDeferred<Unit>()
        if (!useLens || !options.deferWholeImage) wholeImage.complete(Unit)

        val emitter = UpdateEmitter(this)
        // The device cannot be stopped once it runs, so it reads its own copy outside this flow: the flow ends with
        // the Lens result while the device finishes, and the copy is freed once the device no longer reads it. Started
        // at once, so a scan cancelled before the draft would have run still frees the copy.
        val copy = copyOnWorker(image)
        val draft = CoroutineScope(coroutineContext.minusKey(Job)).async(start = CoroutineStart.UNDISPATCHED) {
            try {
                runCatching { recognizeOnDevice(copy, language, focus, emitter, wholeImage) }
                    .onFailure { if (it !is CancellationException) Log.w(TAG, "On-device OCR failed", it.redacted()) }
            } finally {
                release(copy)
            }
        }
        try {
            if (!useLens) {
                emitter.emitFinal(OcrUpdate.Final(draft.await().getOrThrow(), lensSkipped))
                return@channelFlow
            }
            launch { draft.await().onSuccess { emitter.emitDraft(OcrUpdate.Draft(it)) } }
            if (options.deferWholeImage) {
                launch {
                    delay(WHOLE_IMAGE_DELAY)
                    wholeImage.complete(Unit)
                }
            }
            runCatching { askLens { lens.recognize(image, language) } }
                .onFailure { if (it is CancellationException) throw it }
                .onFailure(::noteLensFailure)
                .onSuccess { page -> emitter.emitFinal(OcrUpdate.Final(page)) }
                .onFailure { lensError ->
                    wholeImage.complete(Unit)
                    val fallback = draft.await().getOrElse { throw lensError }
                    emitter.emitFinal(OcrUpdate.Final(fallback, lensError))
                }
        } finally {
            draft.cancel()
            coroutineContext.job.cancelChildren()
        }
    }.map { update ->
        withContext(worker) {
            when (update) {
                is OcrUpdate.Draft -> update.copy(page = update.page.inLanguage(language))
                is OcrUpdate.Final -> update.copy(page = update.page.inLanguage(language))
            }
        }
    }

    /** [image] copied on [worker]. A scan cancelled meanwhile drops what withContext returns, so the copy is freed here. */
    private suspend fun copyOnWorker(image: Bitmap): Bitmap {
        var copy: Bitmap? = null
        try {
            return withContext(worker) { copyOf(image).also { copy = it } }
        } catch (e: CancellationException) {
            copy?.let(release)
            throw e
        }
    }

    private suspend fun recognizeWithLens(image: Bitmap, language: Language): OcrPage {
        if (!withContext(worker) { isOnline() }) throw OfflineException()
        if (lensPaused()) throw LensPausedException()
        return try {
            askLens { lens.recognize(image, language) }
        } catch (e: Exception) {
            noteLensFailure(e)
            throw e
        }
    }

    /**
     * A photo tile has no aim, draft, deferred bands or model changes; the tile is not read after this returns. With
     * both engines the cloud reads it alone, and only its failure hands it to [pinnedDevice]: waiting for the device
     * as well would make every photo as slow as the device. When the device fails too, the cloud's error is thrown.
     */
    suspend fun recognizePhotoTile(
        image: Bitmap,
        language: Language,
        engines: OcrEngines,
        pinnedDevice: OcrEngine?,
    ): OcrPage {
        if (engines == OcrEngines.CLOUD || (engines == OcrEngines.BOTH && pinnedDevice == null)) {
            return recognizeWithLens(image, language)
        }
        val local = pinnedDevice ?: throw NoDeviceOcrException()
        if (engines == OcrEngines.DEVICE) return local.recognize(image, language)
        val cloud = photoResult { recognizeWithLens(image, language) }
        return cloud.getOrElse { error -> photoResult { local.recognize(image, language) }.getOrElse { throw error } }
    }

    private suspend fun photoResult(read: suspend () -> OcrPage): Result<OcrPage> = try {
        Result.success(read())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /**
     * Runs a Lens request with the timeout. The timeout becomes a [SocketTimeoutException]: as a
     * [TimeoutCancellationException] it would pass for a cancellation of the caller and end the scan without an error.
     */
    private suspend fun <T> askLens(block: suspend () -> T): T = try {
        withTimeout(LENS_TIMEOUT) { block() }
    } catch (e: TimeoutCancellationException) {
        // A timeout of the caller's own stays a cancellation.
        currentCoroutineContext().ensureActive()
        throw SocketTimeoutException("Lens timed out").apply { initCause(e) }
    }

    /**
     * Focus bands around the aim as drafts, then the whole image, which is returned. The whole image waits for
     * [wholeImage]; meanwhile an aim that moves away still gets its band.
     */
    private suspend fun recognizeOnDevice(
        image: Bitmap,
        language: Language,
        focus: () -> Float?,
        emitter: UpdateEmitter,
        wholeImage: Deferred<Unit>,
    ): OcrPage {
        val height = heightOf(image)
        val done = mutableListOf<IntRange>()
        var draft: OcrPage? = null
        while (true) {
            val rows = if (done.size < MAX_FOCUS_BANDS) FocusBand.next(height, focus(), done) else null
            if (rows == null) {
                if (wholeImage.isCompleted) break
                if (done.size < MAX_FOCUS_BANDS) withTimeoutOrNull(FOCUS_POLL) { wholeImage.await() } else wholeImage.await()
                continue
            }
            val started = clock()
            val crop = withContext(worker) { cropRows(image, rows) }
            val band = try {
                device.recognize(crop, language)
            } finally {
                if (crop !== image) release(crop)
            }
            Log.d(TAG, "${band.source} band: ${band.paragraphs.size} paragraphs in ${clock() - started} ms")
            val placed = band.offset(0f, rows.first.toFloat()).copy(height = height)
            draft = draft?.let(placed::withMissingFrom) ?: placed
            done += rows
            emitter.emitDraft(OcrUpdate.Draft(draft))
        }
        val started = clock()
        return device.recognize(image, language).also {
            Log.d(TAG, "${it.source}: ${it.paragraphs.size} paragraphs in ${clock() - started} ms")
        }
    }

    /** The on-device engine that read the page, for the log. */
    private val OcrPage.source: String get() = if (engine == OcrEngineType.ML_KIT) "ML Kit" else "On-device model"

    /** Whether the device reads [language]; a scan of a language it does not read asks the cloud alone. */
    fun deviceReads(language: Language): Boolean = device.reads(language)

    /** A scan may follow (the bubble is touched): Lens opens its connection meanwhile, unless it cannot be asked. */
    fun prepareLens() {
        if (isOnline() && !lensPaused()) lens.prepare()
    }

    /** Unloads the on-device model when it is turned off; a later scan loads it again. */
    fun releaseOnDevice() {
        device.release()
        Log.i(TAG, "Released the on-device model")
    }

    /** Emits each time another on-device model takes over reading [language]: chosen, installed or deleted. */
    fun deviceModelChanges(language: Language): Flow<Unit> = deviceModels(language).drop(1).map { }

    /** Loads the on-device model for [language], which would otherwise delay the first draft. */
    suspend fun warmUp(language: Language) = withContext(worker) {
        (device as? DeviceOcr)?.ensureReady()
        if (!device.reads(language)) return@withContext
        val image = Bitmap.createBitmap(WARM_UP_SIZE, WARM_UP_SIZE, Bitmap.Config.ARGB_8888)
        try {
            val started = SystemClock.elapsedRealtime()
            device.recognize(image, language)
            Log.i(TAG, "On-device recognition for ${language.code} warmed up in ${SystemClock.elapsedRealtime() - started} ms")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "On-device OCR warm-up failed", e.redacted())
        } finally {
            image.recycle()
        }
    }

    /**
     * Lens only, for a crop of the screen (small text). Null without network, while Lens is paused, or on failure:
     * the crop only adds to a result the caller already has.
     */
    suspend fun recognizeRegion(image: Bitmap, language: Language): OcrPage? {
        if (lensPaused() || !withContext(worker) { isOnline() }) return null
        return runCatching { askLens { lens.recognize(image, language) } }
            .onFailure { if (it is CancellationException) throw it }
            .onFailure(::noteLensFailure)
            .getOrNull()
            ?.let { page -> withContext(worker) { page.inLanguage(language) } }
    }

    @Volatile
    private var lensPausedUntil = 0L

    private fun lensPaused(): Boolean = clock() < lensPausedUntil

    private fun noteLensFailure(error: Throwable) {
        if (error is LensHttpException && error.refused) {
            lensPausedUntil = clock() + LENS_PAUSE.inWholeMilliseconds
            Log.w(TAG, "Lens refused a request (HTTP ${error.code}); using on-device OCR for $LENS_PAUSE")
        }
    }

    /** Guarantees that no draft is emitted after the final update. */
    private class UpdateEmitter(private val scope: ProducerScope<OcrUpdate>) {
        private val mutex = Mutex()
        private var finished = false

        suspend fun emitDraft(update: OcrUpdate.Draft) = mutex.withLock {
            if (!finished) scope.send(update)
        }

        suspend fun emitFinal(update: OcrUpdate.Final) = mutex.withLock {
            finished = true
            scope.send(update)
        }
    }

    private companion object {
        const val TAG = "CompositeOcr"
        val LENS_TIMEOUT = 15.seconds
        val WHOLE_IMAGE_DELAY = 3.seconds
        val FOCUS_POLL = 150.milliseconds
        const val MAX_FOCUS_BANDS = 3
        const val WARM_UP_SIZE = 32
        val LENS_PAUSE = 5.minutes
    }
}
