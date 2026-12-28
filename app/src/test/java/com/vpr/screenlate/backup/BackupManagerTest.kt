package com.vpr.screenlate.backup

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ai.AiSecretStore
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.anki.naminori.InMemoryNaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriStatusCache
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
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
import com.vpr.screenlate.dictionary.api.languages.DictionaryLanguageDetector
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.registry.DictionaryDao
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import com.vpr.screenlate.overlay.fonts.PopupFonts
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.overlay.settings.PopupAppearanceRepository
import com.vpr.screenlate.settings.EInkSizes
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

class BackupManagerTest {
    private val temp: File = Files.createTempDirectory("backup-manager").toFile()

    @After
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun `restoring section languages also respects the global selection and the recorded mask`() = runTest {
        val ja = stringPreferencesKey("anki_settings")
        val en = stringPreferencesKey("anki_settings_en")
        val de = stringPreferencesKey("anki_settings_de")
        val store = MemoryStore(mutablePreferencesOf(ja to "keep ja", en to "keep en", de to "keep de"))
        val context = TestContext(File(temp, "partial"))
        val storage = DictionaryStorage(context)
        val repo = DictionaryRepository(FakeDao(), FakeEngine(), storage, store, DictionaryLanguageDetector(context))
        val manager = createManager(context, store, repo, storage, FakeAiSecretStore())
        val sections = setOf(BackupSection.ANKI)
        val bytes = ByteArrayOutputStream().also {
            BackupArchive.write(it, BackupArchive.Contents(
                manifest = BackupManifest(
                    appVersion = "1.2",
                    createdAt = 1,
                    sections = sections.toList(),
                    languages = listOf("ja", "en", "de"),
                    sectionLanguages = mapOf("ANKI" to listOf("en", "de")),
                ),
                settings = BackupPreferences.encode(mutablePreferencesOf(en to "restore en", de to "replace de")),
                dictionaries = BackupDictionaryList(emptyList()),
            ))
        }.toByteArray()

        manager.restoreFromStream(
            ByteArrayInputStream(bytes), bytes.size.toLong(), sections,
            fontIds = emptySet(), dictionaryIndices = emptySet(), languages = setOf("ja", "en"),
            sectionLanguages = mapOf(BackupSection.ANKI to setOf("ja", "en", "de")),
        )

        val restored = store.data.first()
        assertThat(restored[ja]).isEqualTo("keep ja")
        assertThat(restored[en]).isEqualTo("restore en")
        assertThat(restored[de]).isEqualTo("keep de")
    }

    @Test
    fun `a legacy settings-only language is restored only in its recorded section`() = runTest {
        val enAnki = stringPreferencesKey("anki_settings_en")
        val enLookup = stringPreferencesKey("lookup_scan_length_en")
        val store = MemoryStore(mutablePreferencesOf(enAnki to "old anki", enLookup to "keep lookup"))
        val context = TestContext(File(temp, "legacy-section"))
        val storage = DictionaryStorage(context)
        val repo = DictionaryRepository(FakeDao(), FakeEngine(), storage, store, DictionaryLanguageDetector(context))
        val manager = createManager(context, store, repo, storage, FakeAiSecretStore())
        val entries = mapOf(
            BackupLayout.MANIFEST to
                """{"appVersion":"1.2","createdAt":0,"sections":["GENERAL","ANKI","LOOKUP"],"languages":["ja"],"sectionLanguages":{"ANKI":["en"]}}""",
            BackupLayout.SETTINGS to BackupPreferences.encode(
                mutablePreferencesOf(enAnki to "new anki", enLookup to "unexpected lookup"),
            ).toString(),
        )
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                for ((name, value) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(value.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()

        manager.restoreFromStream(
            ByteArrayInputStream(bytes), bytes.size.toLong(), setOf(BackupSection.GENERAL, BackupSection.ANKI, BackupSection.LOOKUP),
            fontIds = emptySet(), dictionaryIndices = emptySet(), languages = setOf("ja"),
            sectionLanguages = mapOf(BackupSection.ANKI to setOf("en"), BackupSection.LOOKUP to setOf("en")),
        )

        val restored = store.data.first()
        assertThat(restored[enAnki]).isEqualTo("new anki")
        assertThat(restored[enLookup]).isEqualTo("keep lookup")
        assertThat(LanguageProfiles(store).current().turnedOn).doesNotContain(Language.ENGLISH)
    }

    @Test
    fun `truncated backup after head leaves Keystore AI keys, DataStore and dictionaries untouched`() = runTest {
        val existingKey = stringPreferencesKey("theme_mode")
        val store = MemoryStore(mutablePreferencesOf(existingKey to "dark"))
        val secretStore = FakeAiSecretStore(mutableMapOf("p1" to "secret-key"))
        val ctx = TestContext(File(temp, "app1"))
        val storage = DictionaryStorage(ctx)
        val repo = DictionaryRepository(
            dao = FakeDao(),
            engine = FakeEngine(),
            storage = storage,
            preferences = store,
            languageDetector = DictionaryLanguageDetector(ctx),
        )
        val existingDict = repo.restore(
            testEntity("ExistingDict", "ja"),
            storage.newStagingDirectory().apply { File(this, "data.bin").writeText("ok") },
        )

        val dictDir = File(temp, "source-dict").apply {
            mkdirs()
            val randomBytes = ByteArray(16_384).also { java.util.Random(42).nextBytes(it) }
            File(this, "terms.bin").writeBytes(randomBytes)
        }
        val backupSettings = BackupPreferences.encode(
            mutablePreferencesOf(existingKey to "light", booleanPreferencesKey("e_ink") to true),
            setOf(BackupSection.GENERAL, BackupSection.AI),
            setOf(Language.JAPANESE),
        )
        val fullZip = ByteArrayOutputStream().also { out ->
            BackupArchive.write(
                out,
                BackupArchive.Contents(
                    manifest = BackupManifest(
                        appVersion = "1.2.0",
                        createdAt = 1L,
                        sections = listOf(BackupSection.GENERAL, BackupSection.AI, BackupSection.DICTIONARY_LIST, BackupSection.DICTIONARY_FILES),
                        languages = listOf("ja"),
                    ),
                    settings = backupSettings,
                    dictionaries = BackupDictionaryList(
                        dictionaries = listOf(
                            BackupDictionary(
                                title = "NewDict",
                                revision = "2",
                                kind = DictionaryKind.TERM.name,
                                sourceLanguage = "ja",
                                enabled = true,
                                priority = 0,
                                files = true,
                                bytes = 4096,
                            ),
                        ),
                    ),
                    dictionaryFiles = mapOf(0 to dictDir),
                ),
            )
        }.toByteArray()
        val manager = createManager(ctx, store, repo, storage, secretStore)

        val centralDirectoryOffset = ByteBuffer.wrap(fullZip).order(ByteOrder.LITTLE_ENDIAN).getInt(fullZip.size - 6)
        for (end in listOf(fullZip.size - 4000, centralDirectoryOffset)) {
            val truncated = fullZip.copyOf(end)
            val error = runCatching {
                manager.restoreFromStream(
                    input = ByteArrayInputStream(truncated),
                    total = truncated.size.toLong(),
                    sections = setOf(BackupSection.GENERAL, BackupSection.AI, BackupSection.DICTIONARY_LIST, BackupSection.DICTIONARY_FILES),
                    fontIds = emptySet(),
                    dictionaryIndices = setOf(0),
                    languages = setOf("ja"),
                )
            }.exceptionOrNull()

            assertThat(error).isNotNull()
            assertThat(secretStore.getKey("p1")).isEqualTo("secret-key")
            assertThat(secretStore.clearAllCalls).isEqualTo(0)
            assertThat(store.data.first()[existingKey]).isEqualTo("dark")
            assertThat(repo.getAll().map { it.title }).containsExactly(existingDict.title)
        }
    }

    @Test
    fun `restoring only Slovak keeps Czech off and its settings untouched while allowing Czech fallback dictionary`() = runTest {
        val csLookupKey = stringPreferencesKey("lookup_scan_length_cs")
        val initialPrefs = mutablePreferencesOf(csLookupKey to "keep-czech")
        LanguageProfiles.write(initialPrefs, LanguageProfilesState(turnedOn = listOf(Language.JAPANESE), active = Language.JAPANESE, starred = emptyList()))
        val store = MemoryStore(initialPrefs)
        val secretStore = FakeAiSecretStore()
        val ctx = TestContext(File(temp, "app2"))
        val storage = DictionaryStorage(ctx)
        val repo = DictionaryRepository(
            dao = FakeDao(),
            engine = FakeEngine(),
            storage = storage,
            preferences = store,
            languageDetector = DictionaryLanguageDetector(ctx),
        )
        val csDictDir = File(temp, "cs-dict").apply {
            mkdirs()
            File(this, "terms.bin").writeText("czech-fallback")
        }
        val backupPrefs = mutablePreferencesOf(csLookupKey to "overwritten-czech")
        LanguageProfiles.write(
            backupPrefs,
            LanguageProfilesState(turnedOn = listOf(Language.SLOVAK, Language.CZECH), active = Language.SLOVAK, starred = emptyList()),
        )
        val zipBytes = ByteArrayOutputStream().also { out ->
            BackupArchive.write(
                out,
                BackupArchive.Contents(
                    manifest = BackupManifest(
                        appVersion = "1.2.0",
                        createdAt = 1L,
                        sections = listOf(BackupSection.GENERAL, BackupSection.LOOKUP, BackupSection.DICTIONARY_FILES),
                        languages = listOf("sk", "cs"),
                    ),
                    settings = BackupPreferences.encode(backupPrefs, setOf(BackupSection.GENERAL, BackupSection.LOOKUP), setOf(Language.SLOVAK, Language.CZECH)),
                    dictionaries = BackupDictionaryList(
                        dictionaries = listOf(
                            BackupDictionary(
                                title = "CzechFallback",
                                revision = "1",
                                kind = DictionaryKind.TERM.name,
                                sourceLanguage = "cs",
                                enabled = true,
                                priority = 0,
                                files = true,
                                bytes = 14,
                            ),
                        ),
                    ),
                    dictionaryFiles = mapOf(0 to csDictDir),
                ),
            )
        }.toByteArray()

        val manager = createManager(ctx, store, repo, storage, secretStore)

        val summary = manager.restoreFromStream(
            input = ByteArrayInputStream(zipBytes),
            total = zipBytes.size.toLong(),
            sections = setOf(BackupSection.GENERAL, BackupSection.LOOKUP, BackupSection.DICTIONARY_FILES),
            fontIds = emptySet(),
            dictionaryIndices = setOf(0),
            languages = setOf("sk"),
        )

        val profilesAfter = LanguageProfiles(store).current()
        assertThat(profilesAfter.turnedOn).contains(Language.SLOVAK)
        assertThat(profilesAfter.turnedOn).doesNotContain(Language.CZECH)
        assertThat(summary.turnedOn).containsExactly(Language.SLOVAK)
        assertThat(store.data.first()[csLookupKey]).isEqualTo("keep-czech")
        assertThat(repo.getAll().map { it.title }).containsExactly("CzechFallback")
    }

    @Test
    fun `startup font sweep waits for the active backup operation`() = runTest {
        val ctx = TestContext(File(temp, "app"))
        val store = MemoryStore()
        val storage = DictionaryStorage(ctx)
        val repo = DictionaryRepository(FakeDao(), FakeEngine(), storage, store, DictionaryLanguageDetector(ctx))
        val manager = createManager(ctx, store, repo, storage, FakeAiSecretStore())
        val stage = File(ctx.cacheDir, "backup-fonts-active").apply { mkdirs() }
        val unrelated = File(ctx.cacheDir, "other-cache").apply { mkdirs() }

        val release = CompletableDeferred<Unit>()
        val backup = launch(start = CoroutineStart.UNDISPATCHED) { manager.runWhenIdle { release.await() } }
        val sweep = launch(start = CoroutineStart.UNDISPATCHED) { manager.cleanupStagedFonts() }
        assertThat(sweep.isCompleted).isFalse()
        assertThat(stage.isDirectory).isTrue()
        release.complete(Unit)
        backup.join()
        sweep.join()

        assertThat(stage.exists()).isFalse()
        assertThat(unrelated.isDirectory).isTrue()
    }

    @Test
    fun `restoring Japanese ANKI clears Naminori secret and migrates v1 Anki settings while English restore keeps token`() = runTest {
        val ctx = TestContext(File(temp, "naminori-wipe"))
        val ja = stringPreferencesKey("anki_settings")
        val en = stringPreferencesKey("anki_settings_en")
        val legacyV1 = """{"deckId":10,"deckName":"V1Deck","modelId":20,"modelName":"V1Model","fields":{"Word":"{expression}"}}"""
        val store = MemoryStore(mutablePreferencesOf(ja to "existing", en to "existing-en"))
        val storage = DictionaryStorage(ctx)
        val repo = DictionaryRepository(FakeDao(), FakeEngine(), storage, store, DictionaryLanguageDetector(ctx))
        val naminoriSecrets = InMemoryNaminoriSecretStore("nmn_secret_123")
        val statusCache = NaminoriStatusCache().apply { markTokenInvalid() }
        var invalidated = 0
        val manager = createManager(ctx, store, repo, storage, FakeAiSecretStore(), naminoriSecrets, statusCache) { invalidated++ }

        // English-only ANKI restore leaves Japanese Naminori token intact.
        val enBytes = ByteArrayOutputStream().also {
            BackupArchive.write(it, BackupArchive.Contents(
                manifest = BackupManifest(
                    appVersion = "1.2",
                    createdAt = 1,
                    sections = listOf(BackupSection.ANKI),
                    languages = listOf("en"),
                    sectionLanguages = mapOf("ANKI" to listOf("en")),
                ),
                settings = BackupPreferences.encode(mutablePreferencesOf(en to legacyV1)),
                dictionaries = BackupDictionaryList(emptyList()),
            ))
        }.toByteArray()
        manager.restoreFromStream(
            input = ByteArrayInputStream(enBytes),
            total = enBytes.size.toLong(),
            sections = setOf(BackupSection.ANKI),
            fontIds = emptySet(),
            dictionaryIndices = emptySet(),
            languages = setOf("en"),
        )
        assertThat(naminoriSecrets.hasToken()).isTrue()
        assertThat(invalidated).isEqualTo(0)

        // Japanese v1 ANKI restore clears token, invalidates cache, and migrates v1 JSON into v2 multi-profile settings.
        val jaBytes = ByteArrayOutputStream().also {
            BackupArchive.write(it, BackupArchive.Contents(
                manifest = BackupManifest(
                    appVersion = "1.2",
                    createdAt = 2,
                    sections = listOf(BackupSection.ANKI),
                    languages = listOf("ja"),
                    sectionLanguages = mapOf("ANKI" to listOf("ja")),
                ),
                settings = BackupPreferences.encode(mutablePreferencesOf(ja to legacyV1)),
                dictionaries = BackupDictionaryList(emptyList()),
            ))
        }.toByteArray()
        manager.restoreFromStream(
            input = ByteArrayInputStream(jaBytes),
            total = jaBytes.size.toLong(),
            sections = setOf(BackupSection.ANKI),
            fontIds = emptySet(),
            dictionaryIndices = emptySet(),
            languages = setOf("ja"),
        )
        assertThat(naminoriSecrets.hasToken()).isFalse()
        assertThat(statusCache.tokenInvalid).isFalse()
        assertThat(invalidated).isGreaterThan(0)
        val migrated = AnkiSettingsRepository(store).currentLanguageSettings(Language.JAPANESE)
        assertThat(migrated.profiles).hasSize(1)
        assertThat(migrated.activeProfile?.kind).isEqualTo(FlashcardProfileKind.ANKI)
        assertThat(migrated.activeProfile?.deckName).isEqualTo("V1Deck")
        assertThat(migrated.activeProfile?.modelName).isEqualTo("V1Model")
    }

    private fun createManager(
        ctx: TestContext,
        store: DataStore<Preferences>,
        repo: DictionaryRepository,
        storage: DictionaryStorage,
        secretStore: AiSecretStore,
        naminoriSecretStore: NaminoriSecretStore = InMemoryNaminoriSecretStore(),
        naminoriStatusCache: NaminoriStatusCache = NaminoriStatusCache(),
        invalidateAnkiNotes: () -> Unit = {},
    ): BackupManager {
        val appSettings = AppSettingsRepository(store)
        val http = OkHttpClient()
        val aiSettings = AiSettingsRepository(store)
        val aiService = AiService(aiSettings, secretStore, { false }, http, { false })
        return BackupManager(
            context = ctx,
            preferences = store,
            dictionaries = repo,
            storage = storage,
            fonts = PopupFonts(ctx, http),
            appSettings = appSettings,
            eInkSizes = EInkSizes(appSettings, OverlaySettingsRepository(store), PopupAppearanceRepository(store)),
            profiles = LanguageProfiles(store),
            models = OcrModelStore(ctx),
            catalog = DictionaryCatalog(ctx, http),
            aiService = aiService,
            aiSecretStore = secretStore,
            naminoriSecretStore = naminoriSecretStore,
            naminoriStatusCache = naminoriStatusCache,
            invalidateAnkiNotes = invalidateAnkiNotes,
            cancelActiveImports = {},
        )
    }

    private class TestContext(base: File) : ContextWrapper(null) {
        private val files = File(base, "files").apply { mkdirs() }
        private val noBackup = File(base, "nobackup").apply { mkdirs() }
        private val cache = File(base, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getNoBackupFilesDir(): File = noBackup
        override fun getCacheDir(): File = cache
    }

    private fun testEntity(title: String, sourceLanguage: String) = DictionaryEntity(
        title = title,
        revision = "1",
        kind = DictionaryKind.TERM,
        sourceLanguage = sourceLanguage,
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

    private class FakeAiSecretStore(private val keys: MutableMap<String, String> = mutableMapOf()) : AiSecretStore {
        var clearAllCalls = 0
        override fun getKey(profileId: String): String? = keys[profileId]
        override fun hasKey(profileId: String): Boolean = profileId in keys
        override fun setKey(profileId: String, key: String) {
            keys[profileId] = key
        }
        override fun removeKey(profileId: String) {
            keys.remove(profileId)
        }
        override fun clearAll() {
            clearAllCalls++
            keys.clear()
        }
        override fun isCorrupted(): Boolean = false
    }

    private class MemoryStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        private val flow = MutableStateFlow(initial)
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
        override suspend fun update(dictionary: DictionaryEntity) = synchronized(rows) { rows[dictionary.id] = dictionary; publish() }
        override suspend fun update(dictionaries: List<DictionaryEntity>) = synchronized(rows) { dictionaries.forEach { rows[it.id] = it }; publish() }
        override suspend fun delete(dictionary: DictionaryEntity) = synchronized(rows) { rows.remove(dictionary.id); publish() }
        override suspend fun deleteAll() = synchronized(rows) { rows.clear(); publish() }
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
