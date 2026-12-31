package com.vpr.screenlate.search

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.dictionary.api.settings.LookupSettingsRepository
import com.vpr.screenlate.languages.LanguageTestFixture
import com.vpr.screenlate.ui.theme.ScreenlateTheme
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchLanguageTest {
    @Test
    fun installingLanguageShowsStatusAndSearchStartsWhenItsDictionaryIsReady() {
        LanguageTestFixture().use { fixture ->
            runBlocking { fixture.profiles.turnOn(Language.ENGLISH) }
            val model = fixture.search()
            ActivityScenario.launch(ComponentActivity::class.java).use { activity ->
                activity.onActivity {
                    it.setContent { ScreenlateTheme { SearchScreen({}, {}, {}, initialQuery = "walk", viewModel = model) } }
                }
                waitForPage("document.querySelector('.message') !== null && document.querySelector('.entry') === null")
                assertTrue(model.results.value?.installation != null)
                assertEquals(0, fixture.lookupCalls)
                runBlocking { fixture.dictionary("English Dictionary") }
                waitForPage("document.querySelector('.entry') !== null && document.querySelector('.message') === null")
                assertTrue(fixture.lookupCalls > 0)
            }
        }
    }
    @Test
    fun switchingProfilesRefreshesAnkiButtonsEvenWhenTheWordResultsAreIdentical() {
        LanguageTestFixture().use { fixture ->
            runBlocking {
                fixture.dictionary("Shared Dictionary", language = null)
                LookupSettingsRepository(fixture.preferences).setRomaji(true)
                fixture.ankiSettings.update(Language.ENGLISH) { it.copy(deckId = 1, modelId = 1, fields = mapOf("Front" to "{expression}")) }
                fixture.profiles.turnOn(Language.ENGLISH, activate = false)
            }
            val model = fixture.search()
            ActivityScenario.launch(ComponentActivity::class.java).use { activity ->
                activity.onActivity {
                    it.setContent {
                        ScreenlateTheme { SearchScreen({}, {}, {}, viewModel = model) }
                    }
                }
                waitForPage("""
                    (function () {
                        if (typeof Popup === 'undefined') return false;
                        if (!window.searchTestTracksRender) {
                            const render = Popup.render;
                            Popup.render = function (state, options) {
                                window.searchTestSourceId = state.noteSourceId;
                                return render(state, options);
                            };
                            const setNoteConfig = Popup.setNoteConfig;
                            Popup.setNoteConfig = function (config) {
                                window.searchTestConfigRevision = config.revision;
                                setNoteConfig(config);
                            };
                            window.searchTestTracksRender = true;
                        }
                        return true;
                    }())
                """.trimIndent())
                activity.onActivity { model.query.value = "walk" }
                waitForPage("""
                    (function () {
                        if (!window.searchTestSourceId || !document.querySelector('.entry') || document.querySelector('.action-add')) return false;
                        window.searchTestPreviousSourceId = window.searchTestSourceId;
                        return true;
                    }())
                """.trimIndent())
                activity.onActivity { model.selectLanguage(Language.ENGLISH) }
                waitForPage("""
                    window.searchTestSourceId !== window.searchTestPreviousSourceId &&
                    document.querySelector('.action-add:not(.unavailable)') !== null
                """.trimIndent())
                waitForPage("""
                    (function () {
                        if (!window.searchTestRejected) {
                            window.searchTestRejected = {};
                            const cancel = Popup.cancelNotePreparation;
                            Popup.cancelNotePreparation = function (request) {
                                window.searchTestRejected[request] = true;
                                return cancel(request);
                            };
                            const note = JSON.stringify({values: {expression: 'walk'}, term: {expression: 'walk'}});
                            const revision = window.searchTestConfigRevision;
                            ScreenlateBridge.onPrepareNote('previous-page', 0, note, window.searchTestPreviousSourceId, revision);
                            ScreenlateBridge.onPrepareNote('previous-config', 0, note, window.searchTestSourceId, 'older-' + revision);
                            ScreenlateBridge.onPrepareNote('current-page', 0, note, window.searchTestSourceId, revision);
                            return false;
                        }
                        return Boolean(window.searchTestRejected['previous-page']) &&
                            Boolean(window.searchTestRejected['previous-config']) && !window.searchTestRejected['current-page'];
                    }())
                """.trimIndent())
                waitForPage("""
                    (function () {
                        ScreenlateBridge.onDismissPreparedNote('current-page');
                        return Boolean(window.searchTestRejected['current-page']);
                    }())
                """.trimIndent())
                assertEquals(Language.JAPANESE, runBlocking { fixture.profiles.current().active })
                activity.onActivity { model.selectLanguage(Language.JAPANESE) }
                waitForPage("document.querySelector('.entry') !== null && document.querySelector('.action-add') === null")
            }
        }
    }

    private fun waitForPage(condition: String) {
        val answer = AtomicReference("false")
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (answer.get() != "true" && SystemClock.elapsedRealtime() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).firstOrNull()
                val view = activity?.window?.decorView?.let(::webView)
                view?.evaluateJavascript(condition) { answer.set(it) }
            }
            SystemClock.sleep(50)
        }
        assertTrue("The result page did not reach the expected state: $condition", answer.get() == "true")
    }

    private fun webView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) webView(view.getChildAt(index))?.let { return it }
        return null
    }
}
