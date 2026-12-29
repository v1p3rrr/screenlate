package com.vpr.screenlate.yomitan

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.AnkiAvailability
import com.vpr.screenlate.core.anki.AnkiBackend
import com.vpr.screenlate.core.anki.AnkiDeck
import com.vpr.screenlate.core.anki.AnkiDroid
import com.vpr.screenlate.core.anki.AnkiModel
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.ExistingNote
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollections
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.anki.settings.OverwriteMode
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.dictionary.api.DictionaryEngine
import com.vpr.screenlate.dictionary.api.DictionarySet
import com.vpr.screenlate.dictionary.api.ImportedDictionary
import com.vpr.screenlate.dictionary.api.LookupOptions
import com.vpr.screenlate.dictionary.api.languages.DictionaryLanguageDetector
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.registry.DictionaryDao
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import com.vpr.screenlate.dictionary.api.settings.LookupSettingsRepository
import com.vpr.screenlate.overlay.fonts.PopupFonts
import com.vpr.screenlate.overlay.settings.PopupAppearanceRepository
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

class YomitanSettingsImporterTest {
    private val temp: File = Files.createTempDirectory("yomitan-importer-test").toFile()

    @After
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun `imports multiple card formats as profiles and preserves existing Naminori profile`() = runTest {
        val h = createHarness()
        h.anki.decks += listOf(AnkiDeck(1L, "Mining"), AnkiDeck(2L, "SentenceDeck"))
        h.anki.models += listOf(AnkiModel(10L, "Senren"), AnkiModel(11L, "Lapis"))
        h.anki.fieldsByModel[10L] = listOf("word", "sentence")
        h.anki.fieldsByModel[11L] = listOf("Expression", "Meaning")

        val existingNaminori = FlashcardProfile.newNaminori(name = "Naminori")
        h.ankiSettings.updateLanguageSettings(Language.JAPANESE) {
            LanguageFlashcardSettings(
                activeProfileId = existingNaminori.id,
                profiles = listOf(existingNaminori),
            )
        }

        val export = """
            {
              "version": 1,
              "options": {
                "version": 77,
                "profileCurrent": 0,
                "profiles": [{
                  "name": "JP",
                  "options": {
                    "general": {"language": "ja"},
                    "anki": {
                      "tags": ["yomitan"],
                      "checkForDuplicates": true,
                      "duplicateScope": "deck",
                      "duplicateBehavior": "overwrite",
                      "cardFormats": [
                        {
                          "name": "Expression",
                          "type": "term",
                          "deck": "Mining",
                          "model": "Senren",
                          "fields": {
                            "word": {"value": "{expression}", "overwriteMode": "coalesce"},
                            "sentence": {"value": "{sentence}", "overwriteMode": "append"},
                            "Dropped": {"value": "{glossary}", "overwriteMode": "coalesce"}
                          }
                        },
                        {
                          "name": "Reading",
                          "type": "term",
                          "deck": "SentenceDeck",
                          "model": "Lapis",
                          "fields": {
                            "Expression": {"value": "{reading}", "overwriteMode": "coalesce"}
                          }
                        }
                      ]
                    }
                  }
                }]
              }
            }
        """.trimIndent()

        val parsed = YomitanSettings.parse(export).profiles.single()
        val summary = h.importer.apply(parsed, setOf(YomitanSection.ANKI))
        val ankiOutcome = summary.anki!!
        assertThat(ankiOutcome.importedProfiles).containsExactly("Expression", "Reading").inOrder()
        assertThat(ankiOutcome.droppedFields).containsExactly("Dropped")

        val saved = h.ankiSettings.currentLanguageSettings(Language.JAPANESE)
        assertThat(saved.profiles).hasSize(3)
        assertThat(saved.profiles.count { it.kind == FlashcardProfileKind.NAMINORI }).isEqualTo(1)
        val main = saved.profiles.first { it.name == "Expression" }
        val secondary = saved.profiles.first { it.name == "Reading" }
        assertThat(saved.activeProfileId).isEqualTo(main.id)
        assertThat(main.deckId).isEqualTo(1L)
        assertThat(main.modelId).isEqualTo(10L)
        assertThat(main.fields).containsExactly("word", "{expression}", "sentence", "{sentence}")
        assertThat(main.overwriteModes).containsEntry("sentence", OverwriteMode.APPEND)
        assertThat(secondary.deckId).isEqualTo(2L)
        assertThat(secondary.modelId).isEqualTo(11L)

        // Re-importing updates matching profile names in place without creating duplicates
        h.importer.apply(parsed, setOf(YomitanSection.ANKI))
        val afterReimport = h.ankiSettings.currentLanguageSettings(Language.JAPANESE)
        assertThat(afterReimport.profiles).hasSize(3)
    }

    @Test
    fun `keeps raw templates in savedTemplates when AnkiDroid is unavailable`() = runTest {
        val h = createHarness()
        h.anki.availability = AnkiAvailability.NOT_INSTALLED

        val export = """
            {
              "version": 1,
              "options": {
                "version": 77,
                "profileCurrent": 0,
                "profiles": [{
                  "name": "JP",
                  "options": {
                    "general": {"language": "ja"},
                    "anki": {
                      "cardFormats": [{
                        "name": "OfflineFormat",
                        "type": "term",
                        "deck": "Mining",
                        "model": "CustomModel",
                        "fields": {
                          "Word": {"value": "{expression}", "overwriteMode": "coalesce"}
                        }
                      }]
                    }
                  }
                }]
              }
            }
        """.trimIndent()

        val summary = h.importer.apply(YomitanSettings.parse(export).profiles.single(), setOf(YomitanSection.ANKI))
        val ankiOutcome = summary.anki!!
        assertThat(ankiOutcome.unavailable).isTrue()
        assertThat(ankiOutcome.deckMissing).isEqualTo("Mining")
        assertThat(ankiOutcome.modelMissing).isEqualTo("CustomModel")
        assertThat(ankiOutcome.importedProfiles).containsExactly("OfflineFormat")

        val saved = h.ankiSettings.currentLanguageSettings(Language.JAPANESE)
        assertThat(saved.savedTemplates).containsKey("CustomModel")
        assertThat(saved.savedTemplates["CustomModel"]?.fields).containsExactly("Word", "{expression}")
    }

    private class Harness(
        val importer: YomitanSettingsImporter,
        val ankiSettings: AnkiSettingsRepository,
        val anki: FakeAnki,
    )

    private fun createHarness(): Harness {
        val ctx = TestContext(File(temp, "case-${System.nanoTime()}"))
        val store = MemoryStore()
        val dictRepo = DictionaryRepository(
            FakeDao(),
            FakeEngine(),
            DictionaryStorage(ctx),
            store,
            DictionaryLanguageDetector(ctx),
        )
        val anki = FakeAnki()
        val ankiSettings = AnkiSettingsRepository(store)
        val importer = YomitanSettingsImporter(
            dictionaries = dictRepo,
            lookupSettings = LookupSettingsRepository(store),
            ankiSettings = ankiSettings,
            ankiDroid = anki,
            notes = AnkiNotes(anki, ankiSettings),
            audioSettings = AudioSettingsRepository(store, OfflineAudioCollections(ctx)),
            appearance = PopupAppearanceRepository(store),
            fonts = PopupFonts(ctx, OkHttpClient()),
            profiles = LanguageProfiles(store),
        )
        return Harness(importer, ankiSettings, anki)
    }

    private class FakeAnki : AnkiBackend {
        var availability = AnkiAvailability.READY
        val decks = mutableListOf<AnkiDeck>()
        val models = mutableListOf<AnkiModel>()
        val fieldsByModel = mutableMapOf<Long, List<String>>()
        override fun availability() = availability
        override suspend fun decks() = decks.toList()
        override suspend fun models() = models.toList()
        override suspend fun fields(modelId: Long) = fieldsByModel[modelId].orEmpty()
        override suspend fun addNote(modelId: Long, deckId: Long, fields: List<String>, tags: Set<String>) = 1L
        override suspend fun updateNote(noteId: Long, fields: List<String>, tags: Set<String>) = true
        override suspend fun findDuplicates(
            firstField: String,
            modelIds: List<Long>,
            scope: DuplicateScope,
            deckId: Long,
        ) = emptyList<ExistingNote>()

        override suspend fun addMedia(file: File, preferredName: String, kind: AnkiDroid.MediaKind): String? = null
    }

    private class TestContext(base: File) : ContextWrapper(null) {
        private val files = File(base, "files").apply { mkdirs() }
        private val noBackup = File(base, "nobackup").apply { mkdirs() }
        private val cache = File(base, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getNoBackupFilesDir(): File = noBackup
        override fun getCacheDir(): File = cache
    }

    private class MemoryStore : DataStore<Preferences> {
        private val flow = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = flow
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(flow.value).also { flow.value = it }
    }

    private class FakeDao : DictionaryDao {
        private val nextId = AtomicLong(1L)
        private val rows = linkedMapOf<Long, DictionaryEntity>()
        private val flow = MutableStateFlow<List<DictionaryEntity>>(emptyList())
        override fun observeAll(): Flow<List<DictionaryEntity>> = flow
        override suspend fun getAll(): List<DictionaryEntity> = rows.values.toList()
        override suspend fun get(id: Long): DictionaryEntity? = rows[id]
        override suspend fun findByTitle(title: String): DictionaryEntity? = null
        override suspend fun maxPriority(): Int = -1
        override suspend fun insert(dictionary: DictionaryEntity): Long = nextId.getAndIncrement()
        override suspend fun update(dictionary: DictionaryEntity) {}
        override suspend fun update(dictionaries: List<DictionaryEntity>) {}
        override suspend fun delete(dictionary: DictionaryEntity) {}
        override suspend fun deleteAll() {}
    }

    private class FakeEngine : DictionaryEngine {
        override suspend fun import(archive: File, outputDir: File, formsOnly: Boolean): ImportedDictionary = error("unused")
        override suspend fun load(dictionaries: DictionarySet) {}
        override suspend fun lookup(text: String, options: LookupOptions): List<LookupResult> = emptyList()
        override suspend fun styles(): List<DictionaryStyle> = emptyList()
        override suspend fun media(dictionary: String, path: String): ByteArray? = null
        override suspend fun kanji(character: String): KanjiResult = error("unused")
    }
}
