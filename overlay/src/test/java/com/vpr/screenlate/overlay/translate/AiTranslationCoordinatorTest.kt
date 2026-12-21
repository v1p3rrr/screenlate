package com.vpr.screenlate.overlay.translate

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ai.AiAvailability
import com.vpr.screenlate.core.ai.AiError
import com.vpr.screenlate.core.ai.AiProfile
import com.vpr.screenlate.core.ai.AiProviderPreset
import com.vpr.screenlate.core.ai.AiResponseCache
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.ai.AiWireFormat
import com.vpr.screenlate.core.ai.InMemoryAiSecretStore
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.translate.SentenceTranslator
import com.vpr.screenlate.core.translate.ServiceChoice
import com.vpr.screenlate.core.translate.TranslationService
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test

class AiTranslationCoordinatorTest {

    private class MemoryDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    private lateinit var aiServer: MockWebServer
    private lateinit var freeServer: MockWebServer
    private val aiHits = AtomicInteger(0)
    private val freeHits = AtomicInteger(0)

    private lateinit var dataStore: MemoryDataStore
    private lateinit var appSettings: AppSettingsRepository
    private lateinit var translationSettings: TranslationSettingsRepository
    private lateinit var aiSettings: AiSettingsRepository
    private lateinit var secretStore: InMemoryAiSecretStore
    private lateinit var aiService: AiService
    private lateinit var translator: SentenceTranslator
    private lateinit var coordinator: SentenceTranslation

    @Volatile
    private var aiResponseFactory: (Int) -> MockResponse = {
        MockResponse.Builder()
            .code(200)
            .body("""{"choices":[{"message":{"content":"AI translation"},"finish_reason":"stop"}]}""")
            .build()
    }

    @Volatile
    private var freeResponseFactory: (Int) -> MockResponse = {
        MockResponse.Builder()
            .code(200)
            .body("""[[["Standard translation","猫が寝ている。",null,null,3]],null,"ja"]""")
            .build()
    }

    @Before
    fun setUp() = runBlocking {
        aiHits.set(0)
        freeHits.set(0)
        aiServer = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    aiResponseFactory(aiHits.incrementAndGet())
            }
            start()
        }
        freeServer = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    freeResponseFactory(freeHits.incrementAndGet())
            }
            start()
        }

        dataStore = MemoryDataStore()
        appSettings = AppSettingsRepository(dataStore)
        translationSettings = TranslationSettingsRepository(dataStore)
        translationSettings.setLanguage("en")
        translationSettings.setServices(
            listOf(
                ServiceChoice(TranslationService.GOOGLE, enabled = true),
                ServiceChoice(TranslationService.BING, enabled = false),
                ServiceChoice(TranslationService.EDGE, enabled = false),
            ),
        )

        aiSettings = AiSettingsRepository(dataStore)
        aiSettings.upsertProfile(
            AiProfile(
                id = "p1",
                name = "Mock AI",
                presetId = AiProviderPreset.OPENAI.id,
                wireFormat = AiWireFormat.OPENAI_COMPAT,
                baseUrl = aiServer.url("/v1").toString(),
                modelId = "gpt-4o-mini",
                timeoutSeconds = 10,
            ),
            setActive = true,
        )
        secretStore = InMemoryAiSecretStore(mapOf("p1" to "sk-test"))

        val freeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val original = chain.request()
                val redirected = original.url.newBuilder()
                    .scheme("http")
                    .host(freeServer.hostName)
                    .port(freeServer.port)
                    .build()
                chain.proceed(original.newBuilder().url(redirected).build())
            }
            .build()

        translator = SentenceTranslator(ContextWrapper(null), freeClient, translationSettings)
        aiService = AiService(
            settingsRepository = aiSettings,
            secretStore = secretStore,
            isOffline = AiService.offlineCheck(appSettings),
            baseOkHttpClient = OkHttpClient(),
            isLocalNetworkPermissionMissing = { false },
            cache = AiResponseCache(),
        )
        coordinator = SentenceTranslation(
            translator = translator,
            settings = translationSettings,
            appSettings = appSettings,
            aiService = aiService,
            aiSettings = aiSettings,
            aiAvailability = AiAvailability(),
        )
    }

    @After
    fun tearDown() {
        aiServer.close()
        freeServer.close()
    }

    @Test
    fun `default OFF ordinary tap never calls AI and free failure never falls back to AI`() = runBlocking {
        freeResponseFactory = { MockResponse.Builder().code(500).body("fail").build() }

        val outcome = coordinator.translateForPopupOutcome("猫が寝ている。", Language.JAPANESE, explicitChoice = null)

        assertThat(outcome).isInstanceOf(SentenceTranslation.PopupTranslationOutcome.StandardFailure::class.java)
        assertThat(freeHits.get()).isEqualTo(1)
        assertThat(aiHits.get()).isEqualTo(0)
    }

    @Test
    fun `AI-first ON calls AI once, skips free services on success, and falls back to free on AI error`() = runBlocking {
        aiSettings.setTranslationByDefault(true)

        val success = coordinator.translateForPopupOutcome("猫が寝ている。", Language.JAPANESE, explicitChoice = null)
        assertThat(success).isInstanceOf(SentenceTranslation.PopupTranslationOutcome.AiSuccess::class.java)
        assertThat((success as SentenceTranslation.PopupTranslationOutcome.AiSuccess).outcome.text)
            .isEqualTo("AI translation")
        assertThat(aiHits.get()).isEqualTo(1)
        assertThat(freeHits.get()).isEqualTo(0)

        // Different sentence where AI fails -> falls back to standard translator cleanly.
        aiResponseFactory = { MockResponse.Builder().code(500).body("""{"error":"down"}""").build() }
        val fallback = coordinator.translateForPopupOutcome("犬が走る。", Language.JAPANESE, explicitChoice = null)
        assertThat(fallback).isInstanceOf(SentenceTranslation.PopupTranslationOutcome.StandardSuccess::class.java)
        assertThat((fallback as SentenceTranslation.PopupTranslationOutcome.StandardSuccess).text)
            .isEqualTo("Standard translation")
        assertThat(aiHits.get()).isEqualTo(2)
        assertThat(freeHits.get()).isEqualTo(1)
    }

    @Test
    fun `explicit manual AI does not fall back on error and regenerate bypasses cache`() = runBlocking {
        aiResponseFactory = { hit ->
            when (hit) {
                1 -> MockResponse.Builder()
                    .code(200)
                    .body("""{"choices":[{"message":{"content":"First AI"},"finish_reason":"stop"}]}""")
                    .build()
                2 -> MockResponse.Builder()
                    .code(200)
                    .body("""{"choices":[{"message":{"content":"Regenerated AI"},"finish_reason":"stop"}]}""")
                    .build()
                else -> MockResponse.Builder().code(429).body("""{"error":"limit"}""").build()
            }
        }

        val first = coordinator.translateForPopupOutcome("猫が寝ている。", Language.JAPANESE, TranslationChoice.Ai)
        assertThat((first as SentenceTranslation.PopupTranslationOutcome.AiSuccess).outcome.text).isEqualTo("First AI")
        assertThat(aiHits.get()).isEqualTo(1)

        val regen = coordinator.translateForPopupOutcome(
            "猫が寝ている。",
            Language.JAPANESE,
            TranslationChoice.Ai,
            forceRefresh = true,
        )
        assertThat((regen as SentenceTranslation.PopupTranslationOutcome.AiSuccess).outcome.text)
            .isEqualTo("Regenerated AI")
        assertThat(aiHits.get()).isEqualTo(2)

        // Explicit AI failure surfaces AI error and NEVER touches free services.
        val err = coordinator.translateForPopupOutcome(
            "猫が寝ている。",
            Language.JAPANESE,
            TranslationChoice.Ai,
            forceRefresh = true,
        )
        assertThat(err).isEqualTo(SentenceTranslation.PopupTranslationOutcome.AiFailure(AiError.RateLimited(429)))
        assertThat(freeHits.get()).isEqualTo(0)
    }

    @Test
    fun `Anki Add reuses visible popup AI translation with zero network calls`() = runBlocking {
        val session = PopupTranslationSession().apply {
            setTranslation("猫が寝ている。", "Visible popup AI translation")
        }

        val noteText = coordinator.translateForAnki("猫が寝ている。", Language.JAPANESE, session)

        assertThat(noteText).isEqualTo("Visible popup AI translation")
        assertThat(aiHits.get()).isEqualTo(0)
        assertThat(freeHits.get()).isEqualTo(0)
    }

    @Test
    fun `Anki Add with Anki AI OFF calls standard translators only and zero AI calls`() = runBlocking {
        aiSettings.setTranslationByDefault(true)
        aiSettings.setAnkiAutoTranslate(false)

        val noteText = coordinator.translateForAnki("猫が寝ている。", Language.JAPANESE, PopupTranslationSession())

        assertThat(noteText).isEqualTo("Standard translation")
        assertThat(freeHits.get()).isEqualTo(1)
        assertThat(aiHits.get()).isEqualTo(0)
    }

    @Test
    fun `Anki Add with Anki AI ON coalesces with in-flight popup AI call and falls back on shorter timeout`() = runBlocking {
        aiSettings.setTranslationByDefault(true)
        aiSettings.setAnkiAutoTranslate(true)
        aiSettings.setAnkiTimeoutSeconds(3)

        // AI responds in 4 s (> 3 s Anki timeout, < 10 s popup timeout).
        aiResponseFactory = {
            MockResponse.Builder()
                .code(200)
                .headersDelay(3_500, TimeUnit.MILLISECONDS)
                .body("""{"choices":[{"message":{"content":"Slow AI"},"finish_reason":"stop"}]}""")
                .build()
        }

        val popupDeferred = async {
            coordinator.translateForPopupOutcome("猫が寝ている。", Language.JAPANESE, explicitChoice = null)
        }
        val ankiDeferred = async {
            coordinator.translateForAnki("猫が寝ている。", Language.JAPANESE, PopupTranslationSession())
        }

        val ankiResult = ankiDeferred.await()
        val popupResult = popupDeferred.await()

        // Anki timed out after 3 s and fell back to standard translator; popup still received the single AI response!
        assertThat(ankiResult).isEqualTo("Standard translation")
        assertThat((popupResult as SentenceTranslation.PopupTranslationOutcome.AiSuccess).outcome.text)
            .isEqualTo("Slow AI")
        assertThat(aiHits.get()).isEqualTo(1)
        assertThat(freeHits.get()).isEqualTo(1)
    }

    @Test
    fun `offline mode blocks all AI calls across popup and Anki paths`() = runBlocking {
        appSettings.setOfflineMode(true)
        aiSettings.setTranslationByDefault(true)
        aiSettings.setAnkiAutoTranslate(true)

        val popup = coordinator.translateForPopupOutcome("猫が寝ている。", Language.JAPANESE, TranslationChoice.Ai)
        val anki = coordinator.translateForAnki("猫が寝ている。", Language.JAPANESE, PopupTranslationSession())

        assertThat(popup).isEqualTo(SentenceTranslation.PopupTranslationOutcome.AiFailure(AiError.Offline))
        assertThat(anki).isNull()
        assertThat(aiHits.get()).isEqualTo(0)
        assertThat(freeHits.get()).isEqualTo(0)
    }

    @Test
    fun `ankiField disabled returns null even when popup translationSession is populated`() = runBlocking {
        translationSettings.setAnkiField(false)
        val session = PopupTranslationSession().apply {
            setTranslation("猫が寝ている。", "The cat is sleeping.")
        }

        val anki = coordinator.translateForAnki("猫が寝ている。", Language.JAPANESE, session)

        assertThat(anki).isNull()
        assertThat(aiHits.get()).isEqualTo(0)
        assertThat(freeHits.get()).isEqualTo(0)
    }
}
