package com.vpr.screenlate.core.anki.audio

import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test

class AndroidSpeechOutputTest {
    private class FakeTtsEngine(
        private val rejectListener: Boolean = false,
        private val offlineAvailable: Boolean = false,
    ) : TtsEngine {
        val shutdowns = AtomicInteger(0)
        val languagesSet = CopyOnWriteArrayList<Locale>()
        val offlineLanguagesSet = CopyOnWriteArrayList<Locale>()
        private var selectedOfflineVoice = false

        override fun setOnUtteranceProgressListener(listener: UtteranceProgressListener) {
            check(!rejectListener)
        }
        override fun setLanguage(locale: Locale): Int {
            languagesSet += locale
            selectedOfflineVoice = false
            return TextToSpeech.LANG_AVAILABLE
        }
        override fun setOfflineLanguage(locale: Locale): Boolean {
            offlineLanguagesSet += locale
            selectedOfflineVoice = offlineAvailable
            return selectedOfflineVoice
        }
        override fun hasOfflineVoice(): Boolean = selectedOfflineVoice
        override fun setAudioAttributes(attributes: AudioAttributes?) = Unit
        override fun synthesizeToFile(text: String, params: Bundle, file: File, utteranceId: String): Int = TextToSpeech.SUCCESS
        override fun speak(text: String, queueMode: Int, params: Bundle, utteranceId: String): Int = TextToSpeech.SUCCESS
        override fun stop(): Int = TextToSpeech.SUCCESS
        override fun shutdown() {
            shutdowns.incrementAndGet()
        }
    }

    @Test
    fun `offline preparation only tries installed offline voices`() = runBlocking {
        for (installed in listOf(false, true)) {
            val engine = FakeTtsEngine(offlineAvailable = installed)
            val output = AndroidSpeechOutput(
                createEngine = { onInit -> engine.also { onInit(TextToSpeech.SUCCESS) } },
                audioAttributes = { null },
                isOffline = { true },
            )

            assertThat(withTimeoutOrNull(2000) { output.prepare(Language.ENGLISH) { true } }).isEqualTo(installed)
            assertThat(engine.offlineLanguagesSet).isNotEmpty()
            assertThat(engine.languagesSet).isEmpty()
        }
    }

    @Test
    fun `switching offline after preparation blocks both ways of submitting speech to a network voice`() = runBlocking {
        val engine = FakeTtsEngine()
        val offline = AtomicBoolean(false)
        val output = AndroidSpeechOutput(
            createEngine = { onInit -> engine.also { onInit(TextToSpeech.SUCCESS) } },
            audioAttributes = { null },
            maxInputLength = { 4000 },
            isOffline = offline::get,
        )

        assertThat(withTimeoutOrNull(2000) { output.prepare(Language.ENGLISH) { true } }).isTrue()
        offline.set(true)
        assertThat(withTimeoutOrNull(2000) { output.speak("sample", 1f, { true }, {}) }).isFalse()
        assertThat(withTimeoutOrNull(2000) { output.synthesize("sample", File("unused.wav")) { true } }).isFalse()
    }

    @Test
    fun `synchronous success before listener setup does not publish an unusable engine`() = runBlocking {
        val attempts = AtomicInteger()
        val rejected = FakeTtsEngine(rejectListener = true)
        val ready = FakeTtsEngine()
        val output = AndroidSpeechOutput(
            createEngine = { onInit ->
                onInit(TextToSpeech.SUCCESS)
                if (attempts.getAndIncrement() == 0) rejected else ready
            },
            audioAttributes = { null },
        )
        assertThat(withTimeoutOrNull(2000) { output.prepare(Language.ENGLISH) { true } }).isFalse()
        assertThat(withTimeoutOrNull(2000) { output.prepare(Language.ENGLISH) { true } }).isTrue()
        assertThat(rejected.shutdowns.get()).isEqualTo(1)
        assertThat(rejected.languagesSet).isEmpty()
        assertThat(ready.languagesSet).isNotEmpty()
    }

    @Test
    fun `cold start timeout resets initialization so a subsequent prepare succeeds`() = runBlocking {
        val created = CopyOnWriteArrayList<FakeTtsEngine>()
        val callbacks = CopyOnWriteArrayList<(Int) -> Unit>()
        val firstCreated = CountDownLatch(1)
        val output = AndroidSpeechOutput(
            createEngine = { onInit ->
                val engine = FakeTtsEngine()
                created += engine
                callbacks += onInit
                if (created.size == 1) {
                    firstCreated.countDown()
                } else {
                    onInit(TextToSpeech.SUCCESS)
                }
                engine
            },
            maxInputLength = { 4000 },
            audioAttributes = { null },
        )

        val timedOut = withTimeoutOrNull(150) {
            output.prepare(Language.ENGLISH) { true }
        }
        assertThat(timedOut).isNull()
        assertThat(firstCreated.await(2, TimeUnit.SECONDS)).isTrue()

        // Stale callback from the timed-out engine must be ignored and never brick the next attempt.
        callbacks.first().invoke(TextToSpeech.SUCCESS)

        val recovered = withTimeoutOrNull(2000) {
            output.prepare(Language.ENGLISH) { true }
        }
        assertThat(recovered).isTrue()
        assertThat(created).hasSize(2)
        assertThat(created[0].shutdowns.get()).isAtLeast(1)
        assertThat(created[1].languagesSet).isNotEmpty()
    }
}
