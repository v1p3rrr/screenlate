package com.vpr.screenlate.anki

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ai.AiSecretStore
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.anki.AnkiAvailability
import com.vpr.screenlate.core.anki.AnkiBackend
import com.vpr.screenlate.core.anki.AnkiDeck
import com.vpr.screenlate.core.anki.AnkiDroid
import com.vpr.screenlate.core.anki.AnkiModel
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.ExistingNote
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollections
import com.vpr.screenlate.core.anki.naminori.InMemoryNaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriClient
import com.vpr.screenlate.core.anki.naminori.NaminoriError
import com.vpr.screenlate.core.anki.naminori.NaminoriStatusCache
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.CropAreaRepository
import com.vpr.screenlate.core.anki.settings.DuplicateBehavior
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.anki.settings.OverwriteMode
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.media.RecordingSettingsRepository
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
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
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.overlay.settings.PopupAppearanceRepository
import com.vpr.screenlate.settings.EInkSizes
import com.vpr.screenlate.settings.SettingsReset
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnkiSettingsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val temp: File = Files.createTempDirectory("anki-vm-test").toFile()
    private val vmStores = mutableListOf<ViewModelStore>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        vmStores.forEach { it.clear() }
        vmStores.clear()
        Dispatchers.resetMain()
        temp.deleteRecursively()
    }

    private suspend fun TestScope.awaitUntil(timeoutMs: Long = 5_000, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            if (!predicate()) Thread.sleep(10)
        }
        advanceUntilIdle()
    }

    @Test
    fun `inline Naminori deck change clears deckMissing flag and refreshes status`() =
        runTest(testDispatcher) {
            val h = createHarness()
            val collectJob = backgroundScope.launch { h.viewModel.state.collect() }
            h.secretStore.setToken("nmn_test_token")
            h.viewModel.startStarterNaminoriProfile()
            advanceUntilIdle()
            val naminori = h.settingsRepository.currentLanguageSettings(Language.JAPANESE).profiles.single()
            h.naminoriStatusCache.markDeckMissing()
            assertThat(h.naminoriStatusCache.deckMissing).isTrue()

            h.viewModel.updateInlineProfile(naminori.id) { p ->
                p.copy(naminori = p.naminori.copy(deckId = "deck-2", deckName = "Deck 2"))
            }
            advanceUntilIdle()

            assertThat(h.naminoriStatusCache.deckMissing).isFalse()
            collectJob.cancel()
        }

    @Test
    fun `profile CRUD supports zero to multiple profiles and deleting Naminori clears secret and cache`() =
        runTest(testDispatcher) {
            val h = createHarness()
            val collectJob = backgroundScope.launch { h.viewModel.state.collect() }
            advanceUntilIdle()

            assertThat(h.viewModel.state.value.languageSettings.profiles).isEmpty()

            h.viewModel.startStarterAnkiProfile()
            advanceUntilIdle()
            val afterFirst = h.settingsRepository.currentLanguageSettings(Language.JAPANESE)
            assertThat(afterFirst.profiles).hasSize(1)
            assertThat(afterFirst.activeProfileId).isEqualTo(afterFirst.profiles.first().id)
            assertThat(afterFirst.activeProfile?.screenshotByDefault).isTrue()

            val second = FlashcardProfile(
                id = "anki-2",
                name = "Vocab",
                kind = FlashcardProfileKind.ANKI,
                deckId = 1L,
                deckName = "Mining",
                modelId = 10L,
                modelName = "Senren",
                fields = mapOf("Word" to "{expression}"),
            )
            h.viewModel.saveProfile(Language.JAPANESE, second)
            advanceUntilIdle()

            h.viewModel.startStarterNaminoriProfile()
            advanceUntilIdle()
            val withThree = h.settingsRepository.currentLanguageSettings(Language.JAPANESE)
            assertThat(withThree.profiles).hasSize(3)
            val naminori = withThree.profiles.first { it.kind == FlashcardProfileKind.NAMINORI }

            // Switch to another language and verify Naminori starter cannot be created off Japanese.
            h.viewModel.show(Language.ENGLISH)
            advanceUntilIdle()
            h.viewModel.startStarterNaminoriProfile()
            advanceUntilIdle()
            assertThat(h.settingsRepository.currentLanguageSettings(Language.ENGLISH).hasNaminori()).isFalse()

            // Switch back to Japanese, make Naminori active, store a token, then delete Naminori.
            h.viewModel.show(Language.JAPANESE)
            advanceUntilIdle()
            h.viewModel.setActiveProfile(naminori.id)
            val initialTokenVersion = h.secretStore.tokenVersion.value
            assertThat(h.viewModel.saveNaminoriTokenIfValid("nmn_secret_token")).isTrue()
            val savedTokenVersion = h.secretStore.tokenVersion.first { it > initialTokenVersion }
            assertThat(h.secretStore.hasToken()).isTrue()

            h.viewModel.deleteProfile(naminori.id)
            h.secretStore.tokenVersion.first { it > savedTokenVersion }
            advanceUntilIdle()

            val afterDelete = h.settingsRepository.currentLanguageSettings(Language.JAPANESE)
            assertThat(afterDelete.hasNaminori()).isFalse()
            assertThat(afterDelete.activeProfileId).isEqualTo(afterDelete.profiles.first().id)
            assertThat(h.secretStore.hasToken()).isFalse()
            assertThat(h.viewModel.naminoriTestState.value).isEqualTo(NaminoriTestUiState.Idle)
            assertThat(h.viewModel.naminoriDecks.value).isEmpty()
            collectJob.cancel()
        }

    @Test
    fun `inline setup enables screenshots for a new Anki profile and preserves a later opt out`() = runTest(testDispatcher) {
        val h = createHarness()
        val language = Language.JAPANESE

        h.viewModel.selectInlineDeck(null, AnkiDeck(1L, "Mining"))
        advanceUntilIdle()
        val created = h.settingsRepository.currentLanguageSettings(language).activeProfile!!
        assertThat(created.screenshotByDefault).isTrue()

        h.viewModel.updateInlineProfile(created.id) { it.copy(screenshotByDefault = false) }
        advanceUntilIdle()
        h.viewModel.selectInlineDeck(created.id, AnkiDeck(2L, "Vocabulary"))
        advanceUntilIdle()

        val updated = h.settingsRepository.currentLanguageSettings(language).activeProfile!!
        assertThat(updated.deckId).isEqualTo(2L)
        assertThat(updated.screenshotByDefault).isFalse()
    }

    @Test
    fun `saving an unrelated edit keeps the latest screenshot default`() = runTest(testDispatcher) {
        val h = createHarness()
        val language = Language.JAPANESE
        val draft = FlashcardProfile(id = "anki", name = "Mining", screenshotByDefault = false)
        h.settingsRepository.updateLanguageSettings(language) {
            it.copy(profiles = listOf(draft.copy(screenshotByDefault = true)))
        }

        h.viewModel.saveProfile(language, draft.copy(name = "Vocabulary"), preserveScreenshotDefault = true)
        advanceUntilIdle()
        var saved = h.settingsRepository.currentLanguageSettings(language).profile(draft.id)!!
        assertThat(saved.name).isEqualTo("Vocabulary")
        assertThat(saved.screenshotByDefault).isTrue()

        h.viewModel.saveProfile(language, saved.copy(screenshotByDefault = false))
        advanceUntilIdle()
        saved = h.settingsRepository.currentLanguageSettings(language).profile(draft.id)!!
        assertThat(saved.screenshotByDefault).isFalse()
    }

    @Test
    fun `cross language prefill keeps deck only on same language and gates pronunciation colors`() =
        runTest(testDispatcher) {
            val h = createHarness()
            h.anki.decks += listOf(AnkiDeck(1L, "Japanese"), AnkiDeck(2L, "English"))
            h.anki.models += listOf(AnkiModel(10L, "Senren"), AnkiModel(11L, "Basic"))
            h.anki.fieldsByModel[10L] = listOf("Word", "Reading", "Sentence")
            val source = FlashcardProfile(
                id = "src-ja",
                name = "Mining",
                kind = FlashcardProfileKind.ANKI,
                deckId = 1L,
                deckName = "Japanese",
                modelId = 10L,
                modelName = "Senren",
                fields = mapOf("Word" to "{expression}", "Reading" to "{furigana}", "Sentence" to "{sentence}"),
                overwriteModes = mapOf("Sentence" to OverwriteMode.APPEND),
                tags = "custom-tag",
                duplicateCheck = true,
                duplicateScope = DuplicateScope.DECK,
                duplicateScopeDeckOnly = false,
                duplicateAllModels = true,
                duplicateBehavior = DuplicateBehavior.OVERWRITE,
                screenshotByDefault = true,
                pronunciationColorsInAnki = true,
            )
            val collectJob = backgroundScope.launch { h.viewModel.state.collect() }
            advanceUntilIdle()

            val base = FlashcardProfile(id = "target", name = "Target", kind = FlashcardProfileKind.ANKI)
            val sameLang = h.viewModel.prefillProfileFrom(
                Language.JAPANESE,
                CrossLanguageProfile(Language.JAPANESE, source),
                base,
            )
            assertThat(sameLang.deckId).isEqualTo(1L)
            assertThat(sameLang.deckName).isEqualTo("Japanese")
            assertThat(sameLang.modelId).isEqualTo(10L)
            assertThat(sameLang.fields).containsExactly(
                "Word", "{expression}",
                "Reading", "{furigana}",
                "Sentence", "{sentence}",
            ).inOrder()
            assertThat(sameLang.overwriteModes).containsExactly("Sentence", OverwriteMode.APPEND)
            assertThat(sameLang.tags).isEqualTo("custom-tag")
            assertThat(sameLang.duplicateBehavior).isEqualTo(DuplicateBehavior.OVERWRITE)
            assertThat(sameLang.pronunciationColorsInAnki).isTrue()

            val otherLang = h.viewModel.prefillProfileFrom(
                Language.ENGLISH,
                CrossLanguageProfile(Language.JAPANESE, source),
                base,
            )
            assertThat(otherLang.deckId).isNull()
            assertThat(otherLang.deckName).isNull()
            assertThat(otherLang.modelId).isEqualTo(10L)
            assertThat(otherLang.fields).isEqualTo(sameLang.fields)
            assertThat(otherLang.pronunciationColorsInAnki).isFalse()
            collectJob.cancel()
        }

    @Test
    fun `matchingModelProfiles finds profiles with matching note type and copyTemplatesFrom filters live fields`() =
        runTest(testDispatcher) {
            val h = createHarness()
            val allCollect = backgroundScope.launch { h.viewModel.allAnkiProfiles.collect() }
            val stateCollect = backgroundScope.launch { h.viewModel.state.collect() }
            val jaProfile = FlashcardProfile(
                id = "ja-1",
                name = "Japanese",
                kind = FlashcardProfileKind.ANKI,
                deckId = 1L,
                deckName = "JP",
                modelId = 10L,
                modelName = "Senren",
                fields = mapOf("Word" to "{expression}", "Extra" to "{glossary}"),
                overwriteModes = mapOf("Word" to OverwriteMode.COALESCE, "Extra" to OverwriteMode.APPEND),
            )
            val koProfile = FlashcardProfile(
                id = "ko-1",
                name = "Korean",
                kind = FlashcardProfileKind.ANKI,
                deckId = 2L,
                deckName = "KO",
                modelId = 11L,
                modelName = "Basic",
                fields = mapOf("Front" to "{expression}"),
            )
            h.settingsRepository.updateLanguageSettings(Language.JAPANESE) {
                LanguageFlashcardSettings(activeProfileId = jaProfile.id, profiles = listOf(jaProfile))
            }
            h.settingsRepository.updateLanguageSettings(Language.KOREAN) {
                LanguageFlashcardSettings(activeProfileId = koProfile.id, profiles = listOf(koProfile))
            }
            advanceUntilIdle()

            val matches = h.viewModel.matchingModelProfiles(modelId = 10L, modelName = "Senren", excludeProfileId = "new-id")
            assertThat(matches.map { it.profile.id }).containsExactly("ja-1")

            val target = FlashcardProfile(id = "new-id", name = "New", kind = FlashcardProfileKind.ANKI, modelId = 10L, modelName = "Senren")
            val copied = h.viewModel.copyTemplatesFrom(target, jaProfile, listOf("Word"))
            assertThat(copied.fields).containsExactly("Word", "{expression}")
            assertThat(copied.overwriteModes).containsExactly("Word", OverwriteMode.COALESCE)
            allCollect.cancel()
            stateCollect.cancel()
        }

    @Test
    fun `testAndLoadNaminori respects offline mode and handles success and unauthorized`() =
        runTest(testDispatcher) {
            val h = createHarness()
            h.viewModel.startStarterNaminoriProfile()
            advanceUntilIdle()

            // Offline block prevents HTTP calls
            h.appSettings.setOfflineMode(true)
            advanceUntilIdle()
            h.viewModel.testAndLoadNaminori("nmn_valid_token")
            advanceUntilIdle()
            assertThat(h.viewModel.naminoriTestState.value).isEqualTo(NaminoriTestUiState.Error(NaminoriError.Offline))
            assertThat(h.httpCalls).isEmpty()

            // Go online and simulate 200 /me + 200 /vocab/decks
            h.appSettings.setOfflineMode(false)
            advanceUntilIdle()
            h.httpResponder = { path ->
                when (path) {
                    "/api/v1/me" -> jsonResponse(200, """{"user":{"name":"Taro","vocabLearned":42}}""")
                    "/api/v1/vocab/decks" -> jsonResponse(
                        200,
                        """{"decks":[{"id":"11111111-1111-4111-8111-111111111111","name":"Anime","path":"Anime","isDefault":true}]}""",
                    )
                    else -> jsonResponse(404, """{}""")
                }
            }

            var deliveredDeckCount = -1
            h.viewModel.testAndLoadNaminori("nmn_valid_token") { deliveredDeckCount = it.size }
            awaitUntil { h.viewModel.naminoriTestState.value is NaminoriTestUiState.Success }

            assertThat(h.httpCalls).containsExactly("/api/v1/me", "/api/v1/vocab/decks").inOrder()
            assertThat(h.secretStore.getToken()).isEqualTo("nmn_valid_token")
            assertThat(deliveredDeckCount).isEqualTo(1)
            assertThat(h.viewModel.naminoriDecks.value.map { it.name }).containsExactly("Anime")
            assertThat(h.viewModel.naminoriTestState.value).isEqualTo(NaminoriTestUiState.Success("Taro", 1))
            val savedProfile = h.settingsRepository.currentLanguageSettings(Language.JAPANESE).profiles
                .first { it.kind == FlashcardProfileKind.NAMINORI }
            assertThat(savedProfile.naminori.tokenPreviouslyConfigured).isTrue()

            // Bad candidate token (401) reports Unauthorized without overwriting stored token or marking tokenInvalid
            h.httpResponder = { jsonResponse(401, """{"error":"Unauthorized"}""") }
            h.viewModel.testAndLoadNaminori("nmn_bad_token")
            awaitUntil { h.viewModel.naminoriTestState.value is NaminoriTestUiState.Error }
            assertThat(h.viewModel.naminoriTestState.value).isEqualTo(NaminoriTestUiState.Error(NaminoriError.Unauthorized))
            assertThat(h.secretStore.getToken()).isEqualTo("nmn_valid_token")
            assertThat(h.naminoriStatusCache.tokenInvalid).isFalse()

            // Testing the stored token (empty input) with 401 marks tokenInvalid
            h.viewModel.testAndLoadNaminori("")
            awaitUntil { h.naminoriStatusCache.tokenInvalid }
            assertThat(h.naminoriStatusCache.tokenInvalid).isTrue()

            // Candidate token tested with persistOnSuccess = false loads decks without writing to secretStore
            h.httpResponder = { path ->
                when (path) {
                    "/api/v1/me" -> jsonResponse(200, """{"user":{"name":"Hana","vocabLearned":7}}""")
                    "/api/v1/vocab/decks" -> jsonResponse(
                        200,
                        """{"decks":[{"id":"22222222-2222-4222-8222-222222222222","name":"Novel","path":"Novel","isDefault":false}]}""",
                    )
                    else -> jsonResponse(404, """{}""")
                }
            }
            h.viewModel.testAndLoadNaminori("nmn_preview_only", persistOnSuccess = false)
            awaitUntil { h.viewModel.naminoriTestState.value is NaminoriTestUiState.Success }
            assertThat(h.secretStore.getToken()).isEqualTo("nmn_valid_token")
            assertThat(h.viewModel.naminoriDecks.value.map { it.name }).containsExactly("Novel")
        }

    private fun jsonResponse(code: Int, body: String): (Request) -> Response = { req ->
        Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private class Harness(
        val viewModel: AnkiSettingsViewModel,
        val settingsRepository: AnkiSettingsRepository,
        val appSettings: AppSettingsRepository,
        val secretStore: InMemoryNaminoriSecretStore,
        val naminoriStatusCache: NaminoriStatusCache,
        val anki: FakeAnki,
        val httpCalls: MutableList<String>,
        var httpResponder: (String) -> (Request) -> Response,
    )

    private fun createHarness(): Harness {
        val ctx = TestContext(File(temp, "case-${System.nanoTime()}"))
        val store = MemoryStore()
        val appSettings = AppSettingsRepository(store)
        val settingsRepo = AnkiSettingsRepository(store)
        val secretStore = InMemoryNaminoriSecretStore()
        val statusCache = NaminoriStatusCache()
        val anki = FakeAnki()
        val httpCalls = mutableListOf<String>()
        lateinit var harness: Harness
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                httpCalls += req.url.encodedPath
                harness.httpResponder(req.url.encodedPath)(req)
            }
            .build()
        val naminoriClient = NaminoriClient(okHttp, secretStore, appSettings)
        val notes = AnkiNotes(
            context = ctx,
            anki = anki,
            settingsRepository = settingsRepo,
            naminoriClient = naminoriClient,
            naminoriSecrets = secretStore,
            naminoriStatusCache = statusCache,
            appSettings = appSettings,
        )
        val aiSettings = AiSettingsRepository(store)
        val aiSecrets = object : AiSecretStore {
            override fun getKey(profileId: String): String? = null
            override fun hasKey(profileId: String): Boolean = false
            override fun setKey(profileId: String, key: String) {}
            override fun removeKey(profileId: String) {}
            override fun clearAll() {}
            override fun isCorrupted(): Boolean = false
        }
        val aiService = AiService(aiSettings, aiSecrets, { false }, okHttp, { false })
        val eInkSizes = EInkSizes(appSettings, OverlaySettingsRepository(store), PopupAppearanceRepository(store))
        val audioSettings = AudioSettingsRepository(store, OfflineAudioCollections(ctx))
        val reset = SettingsReset(ctx, store, eInkSizes, audioSettings, aiSecrets, aiService)
        val dictRepo = DictionaryRepository(
            FakeDao(),
            FakeEngine(),
            DictionaryStorage(ctx),
            store,
            DictionaryLanguageDetector(ctx),
        )
        val vm = AnkiSettingsViewModel(
            anki = anki,
            notes = notes,
            settingsRepository = settingsRepo,
            settingsReset = reset,
            cache = AnkiConnectionCache(),
            translationSettings = TranslationSettingsRepository(store),
            aiSettings = aiSettings,
            cropAreaSettings = CropAreaRepository(store),
            recordingSettings = RecordingSettingsRepository(store),
            naminoriClient = naminoriClient,
            naminoriSecretStore = secretStore,
            naminoriStatusCache = statusCache,
            appSettings = appSettings,
            dictionaries = dictRepo,
            profiles = LanguageProfiles(store),
            savedState = SavedStateHandle(mapOf(AnkiSettingsViewModel.ARG_LANGUAGE to Language.JAPANESE.code)),
        )
        vmStores += ViewModelStore().apply { put("vm", vm) }
        harness = Harness(
            viewModel = vm,
            settingsRepository = settingsRepo,
            appSettings = appSettings,
            secretStore = secretStore,
            naminoriStatusCache = statusCache,
            anki = anki,
            httpCalls = httpCalls,
            httpResponder = { path ->
                { req ->
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            },
        )
        return harness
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
