package com.vpr.screenlate.overlay.web

import android.content.Context
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import androidx.test.filters.SdkSuppress
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.JapaneseSupport
import com.vpr.screenlate.dictionary.api.model.Glossary
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.PitchAccent
import com.vpr.screenlate.dictionary.api.model.PitchGroup
import com.vpr.screenlate.dictionary.api.model.TermEntry
import com.vpr.screenlate.overlay.fonts.FontFile
import com.vpr.screenlate.overlay.fonts.InstalledFont
import com.vpr.screenlate.overlay.fonts.PageAppearance
import com.vpr.screenlate.overlay.fonts.PageFonts
import com.vpr.screenlate.overlay.settings.PopupAppearance
import java.io.File
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The lookup page in a real WebView: rendering, appearance, the bridge and the font files it is served. */
@RunWith(AndroidJUnit4::class)
class LookupPageTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val events = Collections.synchronizedList(mutableListOf<String>())
    private lateinit var page: LookupPage
    private val fontDirectory = File(context.filesDir, PageFonts.DIRECTORY)

    private val callbacks = object : LookupPage.Callbacks {
        override fun onClose() {
            events += "close"
        }

        override fun onLookup(query: String, primaryReading: String?) {
            events += "lookup:$query:$primaryReading"
        }

        override fun onOpenUrl(url: String) {
            events += "url:$url"
        }

        override fun onKanji(character: String) {
            events += "kanji:$character"
        }

        override fun onCopy(text: String, html: String?) {
            events += if (html == null) "copy:$text" else "copy:$text|$html"
        }

        override fun media(dictionary: String, path: String): ByteArray? = null
    }

    @Before
    fun setUp() = onMain {
        fontDirectory.mkdirs()
        File(fontDirectory, "probe-0.ttf").writeBytes(byteArrayOf(0, 1, 0, 0, 1, 2, 3))
        page = LookupPage(context, callbacks)
    }

    @After
    fun tearDown() = onMain {
        page.destroy()
        File(fontDirectory, "probe-0.ttf").delete()
    }

    private fun onMain(block: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { block() } }

    /** Evaluates [script] once the page is ready; the result is JSON. */
    private suspend fun evaluate(script: String): String = withTimeout(TIMEOUT_MS) {
        while (true) {
            page.evaluate(script)?.let { return@withTimeout it }
            delay(POLL_MS)
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    /** Waits until [script] evaluates to [expected]; scripts that start async work store their result in a global. */
    private suspend fun awaitValue(script: String, expected: String) {
        var last: String? = null
        try {
            withTimeout(TIMEOUT_MS) {
                while (evaluate(script).also { last = it } != expected) delay(POLL_MS)
            }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("$script: expected $expected, last $last", e)
        }
    }

    private fun result(expression: String, reading: String, meaning: String) = LookupResult(
        matched = expression,
        deinflected = expression,
        term = TermEntry(expression, reading, glossaries = listOf(Glossary("Test [1]", "[\"$meaning\"]"))),
    )

    @Test
    fun noteQueriesReturnJsonArraysAndObjects() = onMain {
        page.render(PageState.build(
            context, theme = PageTheme.DARK, text = "猫", matched = 1,
            results = listOf(result("猫", "ねこ", "cat")), message = null, language = Language.JAPANESE,
        ))
        awaitValue("Popup.terms()", """[["猫","ねこ"]]""")
        assertThat(evaluate("""Popup.allNoteData(["expression"], true)""")).startsWith("[{")
        assertThat(evaluate("""Object.assign(NoteData.sentenceFurigana([], "ja", false), { alternate: null })"""))
            .startsWith("{")
    }

    @Test
    fun addedNoteCanOpenFromTheBookMenu() = onMain {
        page.noteActions = object : LookupPage.NoteActions {
            override fun onPrepareNote(
                request: String,
                index: Int,
                noteData: String,
                noteSourceId: String?,
                configRevision: String?,
            ) {
                events += "prepare:$index"
            }
            override fun onCommitPreparedNote(request: String, withScreenshot: Boolean, force: Boolean, audio: Int) {
                events += "commit"
            }
            override fun onDismissPreparedNote(request: String) { events += "dismiss" }
            override fun onOpenNote(index: Int) { events += "open:$index" }
            override fun onNoteWaiting() = Unit
            override fun onPlayAudio(index: Int, expression: String, reading: String) = Unit
            override fun onAudioMenu(view: Int, request: Int, expression: String, reading: String) = Unit
            override fun onPlayClip(request: Int, clipId: String) = Unit
            override fun onOpenApp() = Unit
            override fun onViewRestored() = Unit
        }
        page.setNoteConfig(JsonObject(mapOf("revision" to JsonPrimitive("test"))))
        page.setActions(anki = true, audio = false)
        page.render(PageState.build(
            context, theme = PageTheme.DARK, text = "猫", matched = 1,
            results = listOf(result("猫", "ねこ", "cat")), message = null, language = Language.JAPANESE,
        ))
        awaitValue("Boolean(document.querySelector('.action-add'))", "true")
        page.setNoteStates(mapOf(0 to "added"))
        awaitValue("document.querySelector('.action-add').dataset.state", "\"added\"")

        evaluate("document.querySelector('.action-add').dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }))")
        awaitValue("Boolean(document.querySelector('.add-menu-primary'))", "true")
        evaluate("document.querySelector('.action-add').dispatchEvent(new PointerEvent('pointerup', { bubbles: true }))")
        assertThat(evaluate("document.querySelectorAll('.add-menu .menu-item').length")).isEqualTo("2")
        evaluate("document.querySelector('.add-menu-primary').click()")
        withTimeout(TIMEOUT_MS) {
            while ("dismiss" !in events) delay(POLL_MS)
        }
        assertThat(events).containsExactly("prepare:0", "open:0", "dismiss").inOrder()
        awaitValue("Boolean(document.querySelector('.add-menu'))", "false")
    }

    @SdkSuppress(minSdkVersion = 26)
    @Test
    fun failedRendererRecoveryReportsUnavailableAndCanBeRetried() = onMain {
        val availability = mutableListOf<Boolean>()
        val embeddedCallbacks = object : LookupPage.Callbacks by callbacks {
            override fun onRendererReset(available: Boolean) { availability += available }
        }
        var attempts = 0
        val embedded = LookupPage(
            context, embeddedCallbacks, embedded = true,
            webViewFactory = { attemptContext ->
                if (++attempts == 2) throw IllegalStateException("Test WebView provider unavailable")
                WebView(attemptContext)
            },
        )
        try {
            val view = embedded.container.getChildAt(0) as WebView
            val handled = view.webViewClient.onRenderProcessGone(view, object : RenderProcessGoneDetail() {
                override fun didCrash() = true
                override fun rendererPriorityAtExit() = WebView.RENDERER_PRIORITY_IMPORTANT
            })
            assertThat(handled).isTrue()
            assertThat(availability).containsExactly(false)
            assertThat(embedded.webViewAvailable).isFalse()
            assertThat(embedded.container.childCount).isEqualTo(0)
            assertThat(embedded.prepare()).isTrue()
            assertThat(embedded.container.childCount).isEqualTo(1)
        } finally {
            embedded.destroy()
        }
    }

    @Test
    fun identifiedAudioCommandsReachMainAndAwaitMatchingNativeCompletion() = onMain {
        val commands = mutableListOf<String>()
        page.audioEditorActions = object : LookupPage.AudioEditorActions {
            override fun onAudioEditorCommand(payload: String) {
                check(Looper.myLooper() === Looper.getMainLooper())
                commands += payload
            }
        }
        page.render(PageState.build(context, theme = PageTheme.DARK, text = "", matched = 0,
            results = emptyList(), message = "-", language = Language.JAPANESE))
        evaluate("typeof AudioEditor")
        page.openAudioEditor("""{"operation":"fixture-a","sourceRevision":0,"totalFrames":480000,"selection":[48000,240000]}""")
        awaitValue("AudioEditor.state.isOpen", "true")
        evaluate("""
            document.getElementById('sl-action-cut').click();
            document.getElementById('sl-action-accept-silence').click();
            document.getElementById('sl-action-add').click();
            true
        """.trimIndent())
        withTimeout(TIMEOUT_MS) { while (commands.none { it.contains("\"action\":\"save\"") }) delay(POLL_MS) }
        assertThat(commands.last()).contains("\"operation\":\"fixture-a\"")
        assertThat(commands.last()).doesNotContain("\"exclusions\":[]")
        assertThat(evaluate("document.getElementById('audio-editor').hidden")).isEqualTo("false")
        page.audioEditorMessage("""{"operation":"fixture-old","closed":true}""")
        assertThat(evaluate("AudioEditor.state.isOpen")).isEqualTo("true")
        page.audioEditorMessage("""{"operation":"fixture-a","phase":"failed","error":"Fixture export failure"}""")
        awaitValue("document.getElementById('sl-action-add').disabled", "false")
        page.audioEditorMessage("""{"operation":"fixture-a","closed":true}""")
        awaitValue("AudioEditor.state.isOpen", "false")
    }

    @Test
    fun rendersResultsWithTheLanguageAndFonts() = onMain {
        val appearance = PageAppearance.build(
            JapaneseSupport,
            PopupAppearance(fontSize = 19, customCss = ".tag { font-family: Meiryo }"),
            emptyList(),
        )
        page.setAppearance(appearance)
        page.render(PageState.build(context, theme = PageTheme.DARK, text = "猫舌", matched = 2, results = listOf(result("猫舌", "ねこじた", "sensitive to heat"), result("猫", "ねこ", "cat")), message = null, language = Language.JAPANESE))

        awaitValue("document.querySelectorAll('article.entry').length", "2")
        assertThat(evaluate("document.documentElement.lang")).isEqualTo("\"ja\"")
        assertThat(evaluate("document.documentElement.dataset.theme")).isEqualTo("\"dark\"")
        assertThat(evaluate("getComputedStyle(document.body).fontFamily")).contains("Screenlate Sans")
        assertThat(evaluate("getComputedStyle(document.documentElement).getPropertyValue('--font-size-no-units').trim()"))
            .isEqualTo("\"19\"")
        assertThat(evaluate("document.getElementById('custom-css').textContent")).contains("Meiryo, \\\"Screenlate Sans\\\"")
        assertThat(evaluate("document.querySelector('.definition-body').textContent")).contains("sensitive to heat")
    }

    @Test
    fun heavierTextAppliesToTheScriptOrToAllText() = onMain {
        val heavier = PopupAppearance(textWeight = 700, letterThickness = 2)
        page.setAppearance(PageAppearance.build(JapaneseSupport, heavier, emptyList()))
        page.render(PageState.build(context, theme = PageTheme.LIGHT, text = "猫舌", matched = 2, results = listOf(result("猫舌", "ねこじた", "sensitive to heat")), message = null, language = Language.JAPANESE))

        awaitValue("document.querySelectorAll('.expression .script-run').length > 0", "true")
        assertThat(evaluate("getComputedStyle(document.querySelector('.expression .script-run')).fontWeight")).isEqualTo("\"700\"")
        assertThat(evaluate("parseFloat(getComputedStyle(document.querySelector('.expression .script-run')).webkitTextStrokeWidth) > 0"))
            .isEqualTo("true")
        assertThat(evaluate("document.querySelectorAll('.definition-body .script-run').length")).isEqualTo("0")
        assertThat(evaluate("getComputedStyle(document.body).fontWeight")).isEqualTo("\"400\"")

        // All text, with a chosen font set for all text: no marks, the whole page is heavier.
        val klee = InstalledFont("klee", "Klee", listOf(FontFile("probe-0.ttf")))
        page.setAppearance(PageAppearance.build(JapaneseSupport, heavier.copy(fontId = "klee", fontForAllText = true), listOf(klee)))
        awaitValue("document.documentElement.dataset.heavier", "\"all\"")
        assertThat(evaluate("document.querySelectorAll('.script-run').length")).isEqualTo("0")
        assertThat(evaluate("getComputedStyle(document.querySelector('.definition-body')).fontWeight")).isEqualTo("\"700\"")
        assertThat(evaluate("getComputedStyle(document.querySelector('.dictionary-name')).fontWeight")).isEqualTo("\"700\"")
    }

    @Test
    fun pitchAccentColorsFollowTheSwitchTheThemeAndCustomCss() = onMain {
        // 箸 has atamadaka [1] first, then heiban [0]: the word takes the first accent's color, each button its own.
        val chopsticks = result("箸", "はし", "chopsticks").let {
            it.copy(term = it.term.copy(pitches = listOf(PitchGroup("Pitch", listOf(PitchAccent(1), PitchAccent(0))))))
        }
        fun state(theme: PageTheme) =
            PageState.build(context, theme = theme, text = "箸", matched = 1, results = listOf(chopsticks), message = null, language = Language.JAPANESE)
        val expression = "getComputedStyle(document.querySelector('.expression')).color"
        val reading = "getComputedStyle(document.querySelector('.expression rt')).color"
        val buttons = "Array.from(document.querySelectorAll('.pitch-item')).map(item => item.dataset.pitchCategory + ' ' + getComputedStyle(item).color).join('; ')"

        page.setAppearance(PageAppearance.build(JapaneseSupport, PopupAppearance(), emptyList()))
        page.render(state(PageTheme.LIGHT))
        awaitValue("document.querySelectorAll('.pitch-item').length", "2")
        assertThat(evaluate("document.documentElement.dataset.pronunciationColors")).isEqualTo("\"false\"")
        assertThat(evaluate(expression)).isNotEqualTo("\"$LIGHT_ATAMADAKA\"")

        page.setAppearance(PageAppearance.build(JapaneseSupport, PopupAppearance(pronunciationColors = true), emptyList()))
        awaitValue("document.documentElement.dataset.pronunciationColors", "\"true\"")
        assertThat(evaluate("document.querySelector('.expression').dataset.pitchCategory")).isEqualTo("\"atamadaka\"")
        assertThat(evaluate(expression)).isEqualTo("\"$LIGHT_ATAMADAKA\"")
        assertThat(evaluate(reading)).isEqualTo("\"$LIGHT_ATAMADAKA\"")
        assertThat(evaluate(buttons)).isEqualTo("\"atamadaka $LIGHT_ATAMADAKA; heiban $LIGHT_HEIBAN\"")

        page.render(state(PageTheme.DARK))
        awaitValue("document.documentElement.dataset.theme", "\"dark\"")
        awaitValue("document.querySelectorAll('.pitch-item').length", "2")
        assertThat(evaluate(expression)).isEqualTo("\"$DARK_ATAMADAKA\"")
        assertThat(evaluate(buttons)).isEqualTo("\"atamadaka $DARK_ATAMADAKA; heiban $DARK_HEIBAN\"")

        val custom = PopupAppearance(pronunciationColors = true, customCss = ":root { --pitch-atamadaka-color: rgb(1, 2, 3); }")
        page.setAppearance(PageAppearance.build(JapaneseSupport, custom, emptyList()))
        awaitValue(expression, "\"rgb(1, 2, 3)\"")
        assertThat(evaluate(buttons)).isEqualTo("\"atamadaka rgb(1, 2, 3); heiban $DARK_HEIBAN\"")
    }

    @Test
    fun bridgeCallsReachTheHost() = onMain {
        page.render(PageState.build(context, theme = PageTheme.LIGHT, text = "猫", matched = 1, results = listOf(result("猫", "ねこ", "cat")), message = null, language = Language.JAPANESE))
        awaitValue("document.querySelectorAll('article.entry').length", "1")
        evaluate("document.querySelector('.action-copy').click(); document.getElementById('close').click(); true")
        withTimeout(TIMEOUT_MS) { while (events.size < 2) delay(POLL_MS) }
        assertThat(events).containsExactly("copy:猫", "close").inOrder()
    }

    @Test
    fun servesInstalledFontsOnly() = onMain {
        page.render(PageState.build(context, theme = PageTheme.LIGHT, text = "", matched = 0, results = emptyList(), message = "-", language = Language.JAPANESE))
        evaluate(
            """
            window.fontStatus = null;
            Promise.all(['/fonts/probe-0.ttf', '/fonts/fonts.json', '/fonts/missing-0.ttf', '/fonts/..%2Ffonts%2Fprobe-0.ttf']
                .map(path => fetch(path).then(response => response.status).catch(() => -1)))
                .then(statuses => { window.fontStatus = statuses.join(','); });
            true
            """.trimIndent(),
        )
        awaitValue("window.fontStatus !== null", "true")
        assertThat(evaluate("window.fontStatus")).isEqualTo("\"200,404,404,404\"")
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val POLL_MS = 100L

        // --pitch-*-color in popup.css.
        const val LIGHT_HEIBAN = "rgb(26, 95, 208)"
        const val LIGHT_ATAMADAKA = "rgb(211, 47, 47)"
        const val DARK_HEIBAN = "rgb(130, 177, 255)"
        const val DARK_ATAMADAKA = "rgb(255, 138, 128)"
    }
}
