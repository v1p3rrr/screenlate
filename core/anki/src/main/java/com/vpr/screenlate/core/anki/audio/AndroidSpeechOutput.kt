package com.vpr.screenlate.core.anki.audio

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal interface TtsEngine {
    fun setOnUtteranceProgressListener(listener: UtteranceProgressListener)
    fun setLanguage(locale: Locale): Int
    fun setOfflineLanguage(locale: Locale): Boolean
    fun hasOfflineVoice(): Boolean
    fun setAudioAttributes(attributes: AudioAttributes?)
    fun synthesizeToFile(text: String, params: Bundle, file: File, utteranceId: String): Int
    fun speak(text: String, queueMode: Int, params: Bundle, utteranceId: String): Int
    fun stop(): Int
    fun shutdown()
}

private class PlatformTtsEngine(context: Context, onInit: (Int) -> Unit) : TtsEngine {
    private val tts = TextToSpeech(context, onInit)
    override fun setOnUtteranceProgressListener(listener: UtteranceProgressListener) {
        tts.setOnUtteranceProgressListener(listener)
    }
    override fun setLanguage(locale: Locale): Int = tts.setLanguage(locale)
    override fun setOfflineLanguage(locale: Locale): Boolean = tts.voices.orEmpty()
        .filter { it.isInstalledOffline() && it.locale.language == locale.language }
        .sortedWith(compareByDescending<Voice> { it.locale == locale }
            .thenByDescending { locale.script.isNotEmpty() && it.locale.script == locale.script }
            .thenByDescending { locale.country.isNotEmpty() && it.locale.country == locale.country }
            .thenByDescending { it.quality }
            .thenBy { it.name })
        .any { candidate ->
            tts.setVoice(candidate) == TextToSpeech.SUCCESS &&
                tts.voice?.let { it.name == candidate.name && it.isInstalledOffline() } == true
        }

    override fun hasOfflineVoice(): Boolean = tts.voice?.isInstalledOffline() == true

    private fun Voice.isInstalledOffline(): Boolean =
        !isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()
    override fun setAudioAttributes(attributes: AudioAttributes?) {
        if (attributes != null) tts.setAudioAttributes(attributes)
    }
    override fun synthesizeToFile(text: String, params: Bundle, file: File, utteranceId: String): Int =
        tts.synthesizeToFile(text, params, file, utteranceId)
    override fun speak(text: String, queueMode: Int, params: Bundle, utteranceId: String): Int =
        tts.speak(text, queueMode, params, utteranceId)
    override fun stop(): Int = tts.stop()
    override fun shutdown() = tts.shutdown()
}

/** A bounded native lane keeps engine IPC off Main and prevents a late queued Speak from passing Stop. */
internal class AndroidSpeechOutput internal constructor(
    private val createEngine: (onInit: (Int) -> Unit) -> TtsEngine,
    private val maxInputLength: () -> Int = { TextToSpeech.getMaxSpeechInputLength() },
    private val audioAttributes: () -> AudioAttributes? = ::speechAudioAttributes,
    private val isOffline: () -> Boolean = { false },
) : SpeechOutput {
    constructor(context: Context, isOffline: () -> Boolean) : this(
        createEngine = { onInit -> PlatformTtsEngine(context, onInit) }, isOffline = isOffline,
    )

    private val lane = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(2),
        { task -> Thread(task, "pronunciation-tts").apply { isDaemon = true } })
    private val control = Any()
    private class Initialization {
        val configured = CompletableDeferred<Boolean>()
        val status = CompletableDeferred<Boolean>()
    }

    private var initialized: Initialization? = null
    // Ownership and all engine calls stay on the native lane.
    private var engine: TtsEngine? = null
    private var engineOwner: Initialization? = null
    private var stopping: CompletableDeferred<Boolean>? = null
    @Volatile private var stopFailed = false
    private val utterance = AtomicReference<Utterance?>()

    override suspend fun prepare(language: Language, canStart: () -> Boolean): Boolean {
        val attempt = synchronized(control) {
            stopping = null
            initialized ?: Initialization().also { started ->
                initialized = started
                try {
                    lane.execute { initialize(started) }
                } catch (_: RejectedExecutionException) {
                    started.configured.complete(false)
                }
            }
        }
        val isReady = try {
            attempt.configured.await() && attempt.status.await()
        } catch (cancelled: CancellationException) {
            if (!(attempt.configured.getCompletedOrFalse() && attempt.status.getCompletedOrFalse())) {
                discard(attempt)
            }
            throw cancelled
        }
        if (!isReady) {
            discard(attempt)
            return false
        }
        return native {
            if (!canStart()) return@native false
            val tts = engine?.takeIf { engineOwner === attempt } ?: return@native false
            val locales = (listOf(language.support.speechTag) + language.support.otherSpeechTags).map(Locale::forLanguageTag)
            val available = if (isOffline()) locales.any(tts::setOfflineLanguage)
            else locales.any { tts.setLanguage(it) >= TextToSpeech.LANG_AVAILABLE }
            if (available) tts.setAudioAttributes(audioAttributes())
            available
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun CompletableDeferred<Boolean>.getCompletedOrFalse(): Boolean = isCompleted && getCompleted()

    private fun initialize(attempt: Initialization) {
        retireStaleEngine()
        if (synchronized(control) { initialized !== attempt }) {
            attempt.configured.complete(false)
            return
        }
        try {
            val newEngine = createEngine { status -> attempt.status.complete(status == TextToSpeech.SUCCESS) }
            engine = newEngine
            engineOwner = attempt
            newEngine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = finish(utteranceId, true)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finish(utteranceId, false)
                override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId, false)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId, false)
            })
            attempt.configured.complete(true)
        } catch (_: Exception) {
            attempt.configured.complete(false)
        } finally {
            retireStaleEngine()
        }
    }

    private fun discard(attempt: Initialization) {
        val removed = synchronized(control) {
            if (initialized !== attempt) false else {
                initialized = null
                true
            }
        }
        if (removed) {
            attempt.configured.complete(false)
            attempt.status.complete(false)
            // If the queue is full, its pending operations also retire stale engines before using the lane.
            try { lane.execute(::retireStaleEngine) } catch (_: RejectedExecutionException) { }
        }
    }

    private fun retireStaleEngine() {
        if (engineOwner === synchronized(control) { initialized }) return
        val stale = engine
        engine = null
        engineOwner = null
        runCatching { stale?.shutdown() }
    }

    override suspend fun synthesize(text: String, file: File, canStart: () -> Boolean): Boolean {
        val result = CompletableDeferred<Boolean>()
        val request = Utterance(UUID.randomUUID().toString()) { result.complete(it) }
        utterance.set(request)
        val accepted = native {
            if (text.length > maxInputLength()) return@native false
            val tts = engine?.takeIf { !isOffline() || it.hasOfflineVoice() } ?: return@native false
            if (!canStart()) return@native false
            (tts.synthesizeToFile(text, Bundle(), file, request.id) == TextToSpeech.SUCCESS)
                .also { request.submitted.set(it) }
        }
        if (!accepted) finish(request.id, false)
        return result.await()
    }

    override suspend fun speak(text: String, volume: Float, canStart: () -> Boolean, finished: () -> Unit): Boolean {
        val request = Utterance(UUID.randomUUID().toString()) { finished() }
        utterance.set(request)
        val accepted = native {
            if (text.length > maxInputLength()) return@native false
            val tts = engine?.takeIf { !isOffline() || it.hasOfflineVoice() } ?: return@native false
            val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }
            if (!canStart()) return@native false
            (tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, request.id) == TextToSpeech.SUCCESS)
                .also { request.submitted.set(it) }
        }
        if (!accepted) finish(request.id, false)
        return accepted
    }

    override suspend fun stop(): Boolean {
        val pending = synchronized(control) {
            if (stopFailed) { stopping = null; stopFailed = false }
            stopping ?: CompletableDeferred<Boolean>().also { result ->
                stopping = result
                val request = utterance.get()
                try {
                    lane.execute {
                        retireStaleEngine()
                        val stopped = runCatching { engine?.stop() != TextToSpeech.ERROR }.getOrDefault(false)
                        if (!stopped) { stopFailed = true; result.complete(false) }
                        else if (request == null) result.complete(true)
                        else {
                            if (!request.submitted.get()) finish(request.id, false)
                            request.terminal.invokeOnCompletion { result.complete(true) }
                        }
                    }
                } catch (_: RejectedExecutionException) { stopFailed = true; result.complete(false) }
            }
        }
        // Timeout does not cancel queued/in-flight Stop or admit another engine around it.
        return withTimeoutOrNull(2000) { pending.await() } == true
    }

    private fun finish(id: String?, success: Boolean) {
        val request = utterance.get()?.takeIf { it.id == id } ?: return
        if (utterance.compareAndSet(request, null)) {
            request.complete(success)
            request.terminal.complete(Unit)
        }
    }

    private suspend fun native(action: () -> Boolean): Boolean = suspendCancellableCoroutine { continuation ->
        val task = FutureTask {
            retireStaleEngine()
            if (continuation.isActive) {
                try { continuation.resume(action()) }
                catch (error: Exception) { continuation.resumeWithException(error) }
            }
        }
        continuation.invokeOnCancellation { task.cancel(false); lane.remove(task) }
        try { lane.execute(task) }
        catch (_: RejectedExecutionException) { continuation.resume(false) }
    }

    private class Utterance(val id: String, val complete: (Boolean) -> Unit) {
        val submitted = AtomicBoolean()
        val terminal = CompletableDeferred<Unit>()
    }
}
