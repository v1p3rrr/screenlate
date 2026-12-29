package com.vpr.screenlate.dictionaries

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.dictionary.api.DictionaryEngine
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.dictionary.api.DictionarySet
import com.vpr.screenlate.dictionary.api.ImportedDictionary
import com.vpr.screenlate.dictionary.api.LookupOptions
import com.vpr.screenlate.dictionary.api.imports.DictionaryImports
import com.vpr.screenlate.dictionary.api.languages.DictionaryLanguageDetector
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.registry.DictionaryDao
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import com.vpr.screenlate.dictionary.api.settings.LookupSettingsRepository
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test

class DictionariesRemoteCssTest {
    private val temp: File = Files.createTempDirectory("dict-vm-css").toFile()

    @After
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun `querying styles for a single shown language loads engine at most once`() = runTest {
        val ctx = TestContext(temp)
        val store = MemoryStore()
        val loadCalls = AtomicInteger(0)
        val engine = object : DictionaryEngine {
            override suspend fun import(archive: File, outputDir: File, formsOnly: Boolean): ImportedDictionary = error("unused")
            override suspend fun load(dictionaries: DictionarySet) { loadCalls.incrementAndGet() }
            override suspend fun lookup(text: String, options: LookupOptions): List<LookupResult> = emptyList()
            override suspend fun styles(): List<DictionaryStyle> = listOf(DictionaryStyle("TestDict", "@import url('https://example.com/a.css');"))
            override suspend fun media(dictionary: String, path: String): ByteArray? = null
            override suspend fun kanji(character: String): KanjiResult = error("unused")
        }
        val storage = DictionaryStorage(ctx)
        val repo = DictionaryRepository(
            dao = EmptyDao(),
            engine = engine,
            storage = storage,
            preferences = store,
            languageDetector = DictionaryLanguageDetector(ctx),
        )
        val lookup = DictionaryLookup(repo, engine, LookupSettingsRepository(store), javax.inject.Provider { error("unused") })

        val styles = lookup.styles(Language.JAPANESE)
        assertThat(styles.map { it.dictionary }).containsExactly("TestDict")
        assertThat(loadCalls.get()).isEqualTo(1)
        // Second call for the same shown language hits PerGeneration cache without reloading engine.
        assertThat(lookup.styles(Language.JAPANESE).map { it.dictionary }).containsExactly("TestDict")
        assertThat(loadCalls.get()).isEqualTo(1)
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
}
