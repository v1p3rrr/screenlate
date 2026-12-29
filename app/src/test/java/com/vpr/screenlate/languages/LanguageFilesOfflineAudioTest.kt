package com.vpr.screenlate.languages

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollection
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.dictionary.api.DictionaryEngine
import com.vpr.screenlate.dictionary.api.DictionarySet
import com.vpr.screenlate.dictionary.api.ImportedDictionary
import com.vpr.screenlate.dictionary.api.LookupOptions
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.imports.BundledDictionaries
import com.vpr.screenlate.dictionary.api.imports.DictionaryImports
import com.vpr.screenlate.dictionary.api.languages.DictionaryLanguageDetector
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.registry.DictionaryDao
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

class LanguageFilesOfflineAudioTest {
    private val temp: File = Files.createTempDirectory("lang-files-audio").toFile()

    @After
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun `turning off a language deletes offline audio packs, cancels active job and reports leftovers`() = runTest {
        val prefs = mutablePreferencesOf()
        LanguageProfiles.write(
            prefs,
            LanguageProfilesState(turnedOn = listOf(Language.JAPANESE, Language.ENGLISH), active = Language.ENGLISH, starred = emptyList()),
        )
        val store = MemoryStore(prefs)
        val profiles = LanguageProfiles(store)
        val ctx = TestContext(temp)
        val storage = DictionaryStorage(ctx)
        val repository = DictionaryRepository(
            dao = EmptyDao(),
            engine = EmptyEngine(),
            storage = storage,
            preferences = store,
            languageDetector = DictionaryLanguageDetector(ctx),
        )
        val bundled = BundledDictionaries(ctx, store)
        val catalog = DictionaryCatalog(ctx, OkHttpClient())
        val modelStore = OcrModelStore(ctx)

        val jaPack = Json.decodeFromString<OfflineAudioCollection>(
            """{"id":"ja-pack-1","name":"Japanese Audio","language":"JAPANESE","bytes":123456,"generation":"gen1"}""",
        )
        val packs = mutableListOf(jaPack)
        val removedIds = mutableListOf<String>()
        var activeJob = true
        val cancelledLanguages = mutableListOf<Language>()

        val files = LanguageFiles(
            repository = repository,
            bundled = bundled,
            store = modelStore,
            catalog = catalog,
            profiles = profiles,
            imports = null,
            listOfflineAudio = { packs.toList() },
            removeOfflineAudio = { id ->
                removedIds += id
                packs.removeAll { it.id == id }
            },
            hasActiveOfflineAudio = { lang -> activeJob && lang == Language.JAPANESE },
            cancelOfflineAudio = { lang ->
                cancelledLanguages += lang
                if (lang == Language.JAPANESE) activeJob = false
            },
            listImportTasks = { emptyList() },
            localCatalog = { com.vpr.screenlate.dictionary.api.catalog.Catalog(emptyList()) },
        )

        assertThat(files.isEmpty(Language.JAPANESE)).isFalse()
        assertThat(files.size(Language.JAPANESE)).isEqualTo(123_456L)

        val leftovers = files.leftovers(turnedOn = listOf(Language.ENGLISH))
        assertThat(leftovers).hasSize(1)
        assertThat(leftovers.single().code).isEqualTo("ja")
        assertThat(leftovers.single().offlineAudio).containsExactly(jaPack)
        assertThat(leftovers.single().bytes).isEqualTo(123_456L)

        files.delete(Language.JAPANESE)

        assertThat(cancelledLanguages).containsExactly(Language.JAPANESE)
        assertThat(removedIds).containsExactly("ja-pack-1")
        assertThat(files.isEmpty(Language.JAPANESE)).isTrue()
        assertThat(files.size(Language.JAPANESE)).isEqualTo(0L)
    }

    private class TestContext(base: File) : ContextWrapper(null) {
        private val files = File(base, "files").apply { mkdirs() }
        private val noBackup = File(base, "nobackup").apply { mkdirs() }
        private val cache = File(base, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getNoBackupFilesDir(): File = noBackup
        override fun getCacheDir(): File = cache
    }

    private class MemoryStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        private val flow = MutableStateFlow(initial)
        override val data: Flow<Preferences> = flow
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(flow.value).also { flow.value = it }
    }

    private class EmptyDao : DictionaryDao {
        private val flow = MutableStateFlow<List<DictionaryEntity>>(emptyList())
        override fun observeAll(): Flow<List<DictionaryEntity>> = flow
        override suspend fun getAll(): List<DictionaryEntity> = emptyList()
        override suspend fun get(id: Long): DictionaryEntity? = null
        override suspend fun findByTitle(title: String): DictionaryEntity? = null
        override suspend fun maxPriority(): Int = -1
        override suspend fun insert(dictionary: DictionaryEntity): Long = 1L
        override suspend fun update(dictionary: DictionaryEntity) {}
        override suspend fun update(dictionaries: List<DictionaryEntity>) {}
        override suspend fun delete(dictionary: DictionaryEntity) {}
        override suspend fun deleteAll() {}
    }

    private class EmptyEngine : DictionaryEngine {
        override suspend fun import(archive: File, outputDir: File, formsOnly: Boolean): ImportedDictionary = error("unused")
        override suspend fun load(dictionaries: DictionarySet) {}
        override suspend fun lookup(text: String, options: LookupOptions): List<LookupResult> = emptyList()
        override suspend fun styles(): List<DictionaryStyle> = emptyList()
        override suspend fun media(dictionary: String, path: String): ByteArray? = null
        override suspend fun kanji(character: String): KanjiResult = error("unused")
    }
}
