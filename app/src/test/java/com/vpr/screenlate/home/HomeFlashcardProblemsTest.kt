package com.vpr.screenlate.home

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.AnkiProblem
import com.vpr.screenlate.core.anki.ProfileProblem
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import org.junit.Test

class HomeFlashcardProblemsTest {

    @Test
    fun `surfaces broken problems across active and inactive profiles`() {
        val anki = FlashcardProfile(
            id = "anki-1",
            name = "Mining",
            kind = FlashcardProfileKind.ANKI,
            deckId = 1L,
            modelId = 2L,
            fields = mapOf("Word" to "{expression}"),
        )
        val naminori = FlashcardProfile.newNaminori(id = "nmn-1", name = "Naminori")
        val settingsByLang = mapOf(
            Language.JAPANESE to LanguageFlashcardSettings(
                activeProfileId = "anki-1",
                profiles = listOf(anki, naminori),
            ),
        )
        val problems = listOf(
            ProfileProblem(Language.JAPANESE, "anki-1", "Mining", FlashcardProfileKind.ANKI, AnkiProblem.DECK_MISSING),
            ProfileProblem(Language.JAPANESE, "nmn-1", "Naminori", FlashcardProfileKind.NAMINORI, AnkiProblem.NAMINORI_NO_TOKEN),
        )
        val result = collectFlashcardHomeProblems(
            languages = LanguageProfilesState(active = Language.JAPANESE, turnedOn = listOf(Language.JAPANESE)),
            settingsByLanguage = settingsByLang,
            profileProblems = problems,
            offlineMode = false,
        )
        assertThat(result).containsExactly(
            HomeProblem.FlashcardProfile(
                problem = AnkiProblem.DECK_MISSING,
                language = Language.JAPANESE,
                profileId = "anki-1",
                profileName = "Mining",
                kind = FlashcardProfileKind.ANKI,
                showProfileName = true,
                showLanguage = false,
            ),
            HomeProblem.FlashcardProfile(
                problem = AnkiProblem.NAMINORI_NO_TOKEN,
                language = Language.JAPANESE,
                profileId = "nmn-1",
                profileName = "Naminori",
                kind = FlashcardProfileKind.NAMINORI,
                showProfileName = true,
                showLanguage = false,
            ),
        ).inOrder()
    }

    @Test
    fun `offline mode with active Naminori surfaces NaminoriOffline instead of duplicate offline card`() {
        val anki = FlashcardProfile(
            id = "anki-1",
            name = "Mining",
            kind = FlashcardProfileKind.ANKI,
            deckId = 1L,
            modelId = 2L,
            fields = mapOf("Word" to "{expression}"),
        )
        val naminori = FlashcardProfile.newNaminori(id = "nmn-1", name = "Naminori")
        val settingsByLang = mapOf(
            Language.JAPANESE to LanguageFlashcardSettings(
                activeProfileId = "nmn-1",
                profiles = listOf(anki, naminori),
            ),
        )
        val problems = listOf(
            ProfileProblem(Language.JAPANESE, "nmn-1", "Naminori", FlashcardProfileKind.NAMINORI, AnkiProblem.NAMINORI_OFFLINE),
        )
        val result = collectFlashcardHomeProblems(
            languages = LanguageProfilesState(active = Language.JAPANESE, turnedOn = listOf(Language.JAPANESE, Language.ENGLISH)),
            settingsByLanguage = settingsByLang,
            profileProblems = problems,
            offlineMode = true,
        )
        assertThat(result).containsExactly(
            HomeProblem.NaminoriOffline(Language.JAPANESE, hasAnkiProfile = true),
        )

        // When no Anki profile exists, hasAnkiProfile is false so Home offers "Configure Anki".
        val naminoriOnly = mapOf(
            Language.JAPANESE to LanguageFlashcardSettings(
                activeProfileId = "nmn-1",
                profiles = listOf(naminori),
            ),
        )
        val soloResult = collectFlashcardHomeProblems(
            languages = LanguageProfilesState(active = Language.JAPANESE, turnedOn = listOf(Language.JAPANESE)),
            settingsByLanguage = naminoriOnly,
            profileProblems = problems,
            offlineMode = true,
        )
        assertThat(soloResult).containsExactly(
            HomeProblem.NaminoriOffline(Language.JAPANESE, hasAnkiProfile = false),
        )
    }
}
