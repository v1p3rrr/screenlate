package com.vpr.screenlate.dictionary.api.registry

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.dictionary.api.DictionaryEngine
import com.vpr.screenlate.dictionary.api.DictionarySet
import com.vpr.screenlate.dictionary.api.ImportedDictionary
import com.vpr.screenlate.dictionary.api.LookupOptions
import android.content.ContextWrapper
import com.vpr.screenlate.dictionary.api.languages.DictionaryLanguageDetector
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test

class DictionaryRepositoryUpdateStatesTest {
    private val temp: File = Files.createTempDirectory("repo-states").toFile()

    @After
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun `sort choices use the legacy and translated keys from one snapshot`() = runTest {
        val preferences = MemoryStore()
        val repository = DictionaryRepository(
            dao = FakeDao(),
            engine = FakeEngine(),
            storage = DictionaryStorage(File(temp, "files"), File(temp, "nobackup"), File(temp, "cache")),
            preferences = preferences,
            languageDetector = DictionaryLanguageDetector(ContextWrapper(null)),
        )
        val japanese = longPreferencesKey("sort_dictionary_id")
        val english = longPreferencesKey("sort_dictionary_id_en")
        preferences.edit {
            it[japanese] = 15L
            it[english] = -2L
            it[longPreferencesKey("unrelated")] = 17L
        }
        assertThat(repository.sortDictionaryIds().first())
            .containsExactly(Language.JAPANESE, 15L, Language.ENGLISH, -2L)
        preferences.edit { it.remove(english) }
        assertThat(repository.sortDictionaryIds().first()).containsExactly(Language.JAPANESE, 15L)
    }

    @Test
    fun `concurrent restore and updateStates serialize under mutex with contiguous priorities`() = runTest {
        val dao = FakeDao()
        val storage = DictionaryStorage(
            filesDir = File(temp, "files"),
            noBackupFilesDir = File(temp, "nobackup"),
            cacheDir = File(temp, "cache"),
        )
        val repo = DictionaryRepository(
            dao = dao,
            engine = FakeEngine(),
            storage = storage,
            preferences = MemoryStore(),
            languageDetector = DictionaryLanguageDetector(ContextWrapper(null)),
        )

        val d1 = repo.restore(testEntity("Alpha"), storage.newStagingDirectory())
        val d2 = repo.restore(testEntity("Beta"), storage.newStagingDirectory())

        val tasks = listOf(
            async(Dispatchers.Default) {
                repo.restore(testEntity("Gamma"), storage.newStagingDirectory())
            },
            async(Dispatchers.Default) {
                repo.updateStates { installed ->
                    val reordered = installed.sortedByDescending { it.title }.mapIndexed { index, entity ->
                        entity.copy(priority = index)
                    }
                    StatesUpdate(reordered, emptyMap()) to reordered.size
                }
            },
        )
        tasks.awaitAll()

        val all = repo.getAll().sortedBy { it.priority }
        assertThat(all.map { it.title }).containsExactly("Alpha", "Beta", "Gamma")
        assertThat(all.map { it.priority }).containsExactly(0, 1, 2).inOrder()
        assertThat(d1.id).isNotEqualTo(d2.id)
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

        private fun snapshot() = rows.values.sortedWith(compareBy({ it.priority }, { it.id }))
        private fun publish() { flow.value = snapshot() }

        override fun observeAll(): Flow<List<DictionaryEntity>> = flow
        override suspend fun getAll(): List<DictionaryEntity> = synchronized(rows) { snapshot() }
        override suspend fun get(id: Long): DictionaryEntity? = synchronized(rows) { rows[id] }
        override suspend fun findByTitle(title: String): DictionaryEntity? = synchronized(rows) { rows.values.firstOrNull { it.title == title } }
        override suspend fun maxPriority(): Int = synchronized(rows) { rows.values.maxOfOrNull { it.priority } ?: -1 }
        override suspend fun insert(dictionary: DictionaryEntity): Long = synchronized(rows) {
            val id = if (dictionary.id > 0) dictionary.id else nextId.getAndIncrement()
            rows[id] = dictionary.copy(id = id)
            publish()
            id
        }
        override suspend fun update(dictionary: DictionaryEntity) = synchronized(rows) {
            rows[dictionary.id] = dictionary
            publish()
        }
        override suspend fun update(dictionaries: List<DictionaryEntity>) = synchronized(rows) {
            dictionaries.forEach { rows[it.id] = it }
            publish()
        }
        override suspend fun delete(dictionary: DictionaryEntity) = synchronized(rows) {
            rows.remove(dictionary.id)
            publish()
        }

        override suspend fun deleteAll() = synchronized(rows) {
            rows.clear()
            publish()
        }
    }

    private fun testEntity(title: String) = DictionaryEntity(
        title = title,
        revision = "1",
        kind = DictionaryKind.TERM,
        sourceLanguage = "ja",
        targetLanguage = "en",
        frequencyMode = null,
        enabled = true,
        priority = 0,
        directory = "",
        termCount = 1,
        frequencyCount = 0,
        pitchCount = 0,
        kanjiCount = 0,
        mediaCount = 0,
        isUpdatable = false,
        indexUrl = null,
        downloadUrl = null,
        author = null,
        url = null,
        description = null,
        attribution = null,
        bundled = false,
        importedAt = 0L,
    )

    private class FakeEngine : DictionaryEngine {
        override suspend fun import(archive: File, outputDir: File, formsOnly: Boolean): ImportedDictionary = error("unused")
        override suspend fun load(dictionaries: DictionarySet) {}
        override suspend fun lookup(text: String, options: LookupOptions): List<LookupResult> = emptyList()
        override suspend fun styles(): List<DictionaryStyle> = emptyList()
        override suspend fun media(dictionary: String, path: String): ByteArray? = null
        override suspend fun kanji(character: String): KanjiResult = error("unused")
    }
}
