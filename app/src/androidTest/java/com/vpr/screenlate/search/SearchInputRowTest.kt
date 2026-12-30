package com.vpr.screenlate.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.ui.theme.ScreenlateTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchInputRowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun longProfileNameLeavesRoomForQueryWhenLanguageButtonIsVisible() {
        val active = FlashcardProfile(
            id = "long-profile",
            name = "Long profile name that should never take all the space from the search field",
            deckId = 1,
            modelId = 1,
            fields = mapOf("Front" to "{expression}"),
        )
        val profiles = LanguageProfilesState(listOf(Language.ENGLISH, Language.JAPANESE), active = Language.ENGLISH)
        val flashcardSettings = LanguageFlashcardSettings(
            activeProfileId = active.id,
            profiles = listOf(active, active.copy(id = "other", name = "Other profile")),
        )
        var screenWidth by mutableStateOf(320.dp)
        var allowLanguageSelection by mutableStateOf(true)

        compose.setContent {
            ScreenlateTheme {
                Box(Modifier.requiredWidth(screenWidth)) {
                    SearchInputRow(
                        query = "walk",
                        onQueryChange = {},
                        language = Language.ENGLISH,
                        profiles = profiles,
                        allowLanguageSelection = allowLanguageSelection,
                        onSelectLanguage = {},
                        flashcardSettings = flashcardSettings,
                        onSelectProfile = {},
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val profile = compose.onNodeWithContentDescription(context.getString(R.string.search_flashcards_profile_label, active.name))
        val query = compose.onNodeWithText("walk")
        profile.assertWidthIsEqualTo(80.dp)
        query.assertWidthIsEqualTo(144.dp)

        compose.runOnIdle { screenWidth = 384.dp }
        profile.assertWidthIsEqualTo(128.dp)
        query.assertWidthIsEqualTo(160.dp)

        compose.runOnIdle {
            screenWidth = 320.dp
            allowLanguageSelection = false
        }
        profile.assertWidthIsEqualTo(128.dp)
        query.assertWidthIsEqualTo(152.dp)
    }
}
