package com.vpr.screenlate.anki

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.languages.LanguageTestFixture
import com.vpr.screenlate.ui.theme.ScreenlateTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FlashcardProfileEditorDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun newAnkiProfileStartsWithScreenshotDefaultOn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val language = Language.JAPANESE
        LanguageTestFixture().use { fixture ->
            val model = fixture.flashcardEditor(language)
            compose.setContent {
                ScreenlateTheme {
                    FlashcardProfileEditorScreen(
                        language.code,
                        profileId = null,
                        kindName = FlashcardProfileKind.ANKI.name,
                        onBack = {},
                        viewModel = model,
                    )
                }
            }
            compose.onNodeWithText(context.getString(R.string.anki_screenshot_by_default)).performScrollTo()
            compose.onAllNodes(isToggleable())[0].assertIsOn()
        }
    }

    @Test
    fun openAnkiEditorFollowsSavedScreenshotDefaultUntilLocallyEdited() {
        verifyScreenshotDefault(FlashcardProfile(
            id = "anki",
            name = "Mining",
            deckId = 1,
            modelId = 1,
            fields = mapOf("Front" to "{screenshot}"),
        ))
    }

    @Test
    fun openNaminoriEditorFollowsSavedScreenshotDefaultUntilLocallyEdited() {
        verifyScreenshotDefault(FlashcardProfile.newNaminori(name = "Naminori"))
    }

    private fun verifyScreenshotDefault(profile: FlashcardProfile) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val language = Language.JAPANESE
        LanguageTestFixture().use { fixture ->
            val saved = fixture.ankiSettings
            val initial = profile.copy(screenshotByDefault = true)
            runBlocking {
                saved.updateLanguageSettings(language) {
                    LanguageFlashcardSettings(activeProfileId = profile.id, profiles = listOf(initial))
                }
            }

            val model = fixture.flashcardEditor(language)
            var closeRequests = 0
            compose.setContent {
                ScreenlateTheme {
                    FlashcardProfileEditorScreen(
                        language.code,
                        profile.id,
                        profile.kind.name,
                        onBack = { closeRequests++ },
                        viewModel = model,
                    )
                }
            }
            val name = compose.onNodeWithText(profile.name)
            val label = compose.onNodeWithText(context.getString(R.string.anki_screenshot_by_default))
            label.performScrollTo()
            // Naminori's duplicate-check switch precedes the screenshot switch.
            val screenshot = compose.onAllNodes(isToggleable())[if (profile.kind == FlashcardProfileKind.NAMINORI) 1 else 0]
            screenshot.assertIsOn()
            name.performScrollTo().performTextReplacement("Edited profile")
            label.performScrollTo()

            fun writeFromPopup(enabled: Boolean) = runBlocking {
                saved.updateLanguageSettings(language) { current ->
                    current.copy(profiles = current.profiles.map { it.copy(screenshotByDefault = enabled) })
                }
                val refreshed = withTimeoutOrNull(5_000) {
                    model.state.first { it.languageSettings.profile(profile.id)?.screenshotByDefault == enabled }
                }
                checkNotNull(refreshed) { "The editor did not observe the saved screenshot default $enabled" }
            }

            fun waitForSwitch(expected: ToggleableState) = compose.waitUntil(5_000) {
                screenshot.fetchSemanticsNode().config[SemanticsProperties.ToggleableState] == expected
            }

            writeFromPopup(false)
            waitForSwitch(ToggleableState.Off)
            writeFromPopup(true)
            waitForSwitch(ToggleableState.On)
            compose.onNodeWithText("Edited profile").assertExists()

            screenshot.performClick().assertIsOff()
            assertThat(runBlocking { saved.currentLanguageSettings(language) }.activeProfile?.screenshotByDefault).isTrue()
            compose.onAllNodesWithText(context.getString(R.string.ai_action_save))
                .filterToOne(SemanticsMatcher("visible Save") { !it.boundsInWindow.isEmpty })
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle { assertThat(closeRequests).isEqualTo(1) }
            val persisted = runBlocking {
                val settings = withTimeoutOrNull(5_000) {
                    saved.languageSettings(language).first { it.activeProfile?.screenshotByDefault == false }
                }
                checkNotNull(settings) { "Save did not persist the edited screenshot default" }
            }
            assertThat(persisted.activeProfile?.name).isEqualTo("Edited profile")
        }
    }
}
