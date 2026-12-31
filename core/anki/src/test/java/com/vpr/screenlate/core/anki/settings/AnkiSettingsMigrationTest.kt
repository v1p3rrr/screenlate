package com.vpr.screenlate.core.anki.settings

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.MemoryDataStore
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.preferenceKey
import kotlinx.coroutines.runBlocking
import org.junit.Test

class AnkiSettingsMigrationTest {

    @Test
    fun `legacy configured v1 settings migrate into a single default Anki profile`() = runBlocking {
        val store = MemoryDataStore()
        store.edit { prefs ->
            prefs[stringPreferencesKey(Language.JAPANESE.preferenceKey(AnkiSettingsRepository.KEY))] = """
                {
                  "deckId": 10,
                  "deckName": "Mining",
                  "modelId": 20,
                  "modelName": "Senren",
                  "fields": {
                    "Word": "{expression}",
                    "Picture": "{clipboard-image}"
                  },
                  "overwriteModes": {
                    "Word": "OVERWRITE"
                  },
                  "savedTemplates": {
                    "Other": {
                      "fields": { "Front": "{clipboard-image}" },
                      "overwriteModes": {}
                    }
                  },
                  "tags": "jp mined",
                  "duplicateBehavior": "OVERWRITE",
                  "screenshotByDefault": true
                }
            """.trimIndent()
        }

        val repo = AnkiSettingsRepository(store)
        val migrated = repo.currentLanguageSettings(Language.JAPANESE)

        assertThat(migrated.version).isEqualTo(LanguageFlashcardSettings.SCHEMA_VERSION)
        assertThat(migrated.activeProfileId).isEqualTo(LanguageFlashcardSettings.DEFAULT_PROFILE_ID)
        assertThat(migrated.profiles).hasSize(1)

        val profile = migrated.profiles.single()
        assertThat(profile.id).isEqualTo(LanguageFlashcardSettings.DEFAULT_PROFILE_ID)
        assertThat(profile.name).isEqualTo("Mining")
        assertThat(profile.kind).isEqualTo(FlashcardProfileKind.ANKI)
        assertThat(profile.deckId).isEqualTo(10L)
        assertThat(profile.modelId).isEqualTo(20L)
        assertThat(profile.fields["Picture"]).isEqualTo("{screenshot}")
        assertThat(profile.overwriteModes["Word"]).isEqualTo(OverwriteMode.OVERWRITE)
        assertThat(profile.tags).isEqualTo("jp mined")
        assertThat(profile.duplicateBehavior).isEqualTo(DuplicateBehavior.OVERWRITE)
        assertThat(profile.screenshotByDefault).isTrue()
        assertThat(migrated.savedTemplates["Other"]?.fields?.get("Front")).isEqualTo("{screenshot}")
    }

    @Test
    fun `existing profiles without a stored screenshot flag stay off when a new Anki profile is added`() = runBlocking {
        val store = MemoryDataStore()
        store.edit { prefs ->
            prefs[stringPreferencesKey(Language.JAPANESE.preferenceKey(AnkiSettingsRepository.KEY))] = """
                {
                  "version": 2,
                  "activeProfileId": "old",
                  "profiles": [
                    {"id": "old", "name": "Mining", "fields": {"Picture": "{screenshot}"}},
                    {"id": "on", "name": "Pictures", "screenshotByDefault": true}
                  ]
                }
            """.trimIndent()
        }

        val repo = AnkiSettingsRepository(store)
        repo.updateLanguageSettings(Language.JAPANESE) {
            it.copy(profiles = it.profiles + FlashcardProfile.newAnki("new"))
        }

        val saved = repo.currentLanguageSettings(Language.JAPANESE)
        assertThat(saved.activeProfile?.id).isEqualTo("old")
        assertThat(saved.profiles.associate { it.id to it.screenshotByDefault })
            .containsExactly("old", false, "on", true, "new", true).inOrder()
    }

    @Test
    fun `empty v1 settings migrate to zero profiles while preserving saved templates`() = runBlocking {
        val store = MemoryDataStore()
        store.edit { prefs ->
            prefs[stringPreferencesKey(Language.ENGLISH.preferenceKey(AnkiSettingsRepository.KEY))] = """
                {
                  "savedTemplates": {
                    "Basic": {
                      "fields": { "Front": "{expression}" },
                      "overwriteModes": {}
                    }
                  }
                }
            """.trimIndent()
        }

        val repo = AnkiSettingsRepository(store)
        val migrated = repo.currentLanguageSettings(Language.ENGLISH)

        assertThat(migrated.profiles).isEmpty()
        assertThat(migrated.activeProfileId).isNull()
        assertThat(migrated.savedTemplates).containsKey("Basic")
    }

    @Test
    fun `v2 normalization strips Naminori on non-Japanese and deduplicates IDs and Naminori profiles`() = runBlocking {
        val store = MemoryDataStore()
        val repo = AnkiSettingsRepository(store)

        repo.updateLanguageSettings(Language.ENGLISH) {
            LanguageFlashcardSettings(
                activeProfileId = "naminori",
                profiles = listOf(
                    FlashcardProfile.newNaminori(),
                    FlashcardProfile(id = "anki1", name = "Main", deckId = 1L, modelId = 2L, fields = mapOf("Front" to "{expression}")),
                    FlashcardProfile(id = "anki1", name = "Duplicate ID"),
                ),
            )
        }
        val en = repo.currentLanguageSettings(Language.ENGLISH)
        assertThat(en.profiles.map { it.id }).containsExactly("anki1")
        assertThat(en.activeProfileId).isEqualTo("anki1")

        repo.updateLanguageSettings(Language.JAPANESE) {
            LanguageFlashcardSettings(
                activeProfileId = "missing",
                profiles = listOf(
                    FlashcardProfile.newNaminori(id = "n1"),
                    FlashcardProfile.newNaminori(id = "n2"),
                ),
            )
        }
        val ja = repo.currentLanguageSettings(Language.JAPANESE)
        assertThat(ja.profiles.map { it.id }).containsExactly("n1")
        assertThat(ja.activeProfileId).isEqualTo("n1")
    }

    @Test
    fun `last saved note keeps Anki note id independent of Naminori saves and clears cleanly`() = runBlocking {
        val store = MemoryDataStore()
        store.edit { it[longPreferencesKey(AnkiSettingsRepository.LAST_SAVED_NOTE_LEGACY_KEY)] = 77L }

        val repo = AnkiSettingsRepository(store)
        assertThat(repo.lastSavedNote()).isEqualTo(LastSavedNote.Anki(77L))
        assertThat(repo.lastSavedNoteId()).isEqualTo(77L)

        // Saving a Naminori card must not wipe the last Anki note ID.
        val naminoriNote = LastSavedNote.Naminori(cardId = "card-123", deckId = "deck-1", deckName = "Core")
        val profile = FlashcardProfile.newNaminori()
        repo.updateLanguageSettings(Language.JAPANESE) { it.copy(profiles = listOf(profile), activeProfileId = profile.id) }
        repo.rememberSavedNaminoriNote(Language.JAPANESE, profile.id, naminoriNote)
        assertThat(repo.lastSavedNote()).isEqualTo(naminoriNote)
        assertThat(repo.lastSavedNoteId()).isEqualTo(77L)

        // Forgetting an unrelated Naminori note leaves both untouched.
        repo.forgetSavedNote(LastSavedNote.Naminori(cardId = "other"))
        assertThat(repo.lastSavedNote()).isEqualTo(naminoriNote)
        assertThat(repo.lastSavedNoteId()).isEqualTo(77L)

        // Clearing Naminori on profile deletion removes the Naminori entry while keeping Anki's last note ID.
        repo.updateLanguageSettings(Language.JAPANESE) { it.copy(profiles = emptyList(), activeProfileId = null) }
        repo.rememberSavedNaminoriNote(Language.JAPANESE, profile.id, naminoriNote)
        assertThat(repo.lastSavedNote()).isEqualTo(LastSavedNote.Anki(77L))
        assertThat(repo.lastSavedNoteId()).isEqualTo(77L)

        // Forgetting the Anki note ID removes it cleanly.
        repo.forgetSavedNote(77L)
        assertThat(repo.lastSavedNoteId()).isNull()
        assertThat(repo.lastSavedNote()).isNull()

        // Even if a Naminori note is still stored, forgetting the Anki note leaves lastSavedNoteId() null.
        repo.rememberSavedNote(88L)
        repo.rememberSavedNote(naminoriNote)
        repo.forgetSavedNote(88L)
        assertThat(repo.lastSavedNoteId()).isNull()
        assertThat(repo.lastSavedNote()).isEqualTo(naminoriNote)
    }
}
