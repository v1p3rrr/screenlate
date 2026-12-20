package com.vpr.screenlate.core.ai

import com.google.common.truth.Truth.assertThat
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test

class AiServiceTest {

    private lateinit var server: MockWebServer
    private lateinit var settingsRepo: AiSettingsRepository
    private lateinit var secretStore: InMemoryAiSecretStore
    private val requestCount = AtomicInteger(0)

    @Before
    fun setUp() {
        requestCount.set(0)
        server = MockWebServer().apply { start() }
        settingsRepo = AiSettingsRepository(MemoryDataStore())
        secretStore = InMemoryAiSecretStore(mapOf("p1" to "sk-test"))
    }

    @After
    fun tearDown() {
        server.close()
    }

    private suspend fun configureDefaultProfile(timeoutSeconds: Int = 10) {
        settingsRepo.upsertProfile(
            AiProfile(
                id = "p1",
                name = "Mock OpenAI",
                presetId = AiProviderPreset.OPENAI.id,
                wireFormat = AiWireFormat.OPENAI_COMPAT,
                baseUrl = server.url("/v1").toString(),
                modelId = "gpt-4o-mini",
                timeoutSeconds = timeoutSeconds,
            ),
            setActive = true,
        )
    }

    private fun sampleContext() = AiPromptContext(
        word = "猫",
        headword = "猫",
        reading = "ねこ",
        sentence = "猫が寝ている。",
        sourceLanguageName = "Japanese",
        answerLanguageName = "English",
        hasSentenceContext = true,
    )

    private fun newService(
        offline: () -> Boolean = { false },
        localNetworkMissing: (String) -> Boolean = { false },
        cache: AiResponseCache = AiResponseCache(),
    ) = AiService(
        settingsRepository = settingsRepo,
        secretStore = secretStore,
        isOffline = offline,
        baseOkHttpClient = OkHttpClient(),
        isLocalNetworkPermissionMissing = localNetworkMissing,
        cache = cache,
    )

    @Test
    fun concurrentIdenticalRequestsCoalesceIntoStrictlyOneHttpCall() = runBlocking {
        configureDefaultProfile()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestCount.incrementAndGet()
                return MockResponse.Builder()
                    .code(200)
                    .headersDelay(200, TimeUnit.MILLISECONDS)
                    .body("""{"choices":[{"message":{"content":"The cat is sleeping."},"finish_reason":"stop"}]}""")
                    .build()
            }
        }

        val service = newService()
        val scenario = settingsRepo.current().translationScenario
        val context = sampleContext()

        val results = listOf(
            async { service.execute(scenario, context) },
            async { service.execute(scenario, context) },
            async { service.execute(scenario, context) },
        ).awaitAll()

        assertThat(requestCount.get()).isEqualTo(1)
        for (result in results) {
            assertThat(result).isInstanceOf(AiOutcome.Success::class.java)
            assertThat((result as AiOutcome.Success).text).isEqualTo("The cat is sleeping.")
        }

        // Subsequent call hits in-memory cache with 0 additional HTTP calls.
        val cached = service.execute(scenario, context) as AiOutcome.Success
        assertThat(cached.fromCache).isTrue()
        assertThat(requestCount.get()).isEqualTo(1)
    }

    @Test
    fun zeroAutomaticRetriesOnRateLimitOrServerError() = runBlocking {
        configureDefaultProfile()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val n = requestCount.incrementAndGet()
                val code = if (n == 1) 429 else 500
                return MockResponse.Builder().code(code).body("""{"error":"err"}""").build()
            }
        }

        val service = newService()
        val scenario = settingsRepo.current().translationScenario

        val r1 = service.execute(scenario, sampleContext())
        assertThat(r1).isEqualTo(AiOutcome.Failure(AiError.RateLimited(429)))
        assertThat(requestCount.get()).isEqualTo(1)

        val r2 = service.execute(scenario, sampleContext())
        assertThat(r2).isEqualTo(AiOutcome.Failure(AiError.ServerError(500)))
        assertThat(requestCount.get()).isEqualTo(2)
    }

    @Test
    fun offlineModeAndMissingLocalNetworkPermissionBlockAllNetworkCalls() = runBlocking {
        configureDefaultProfile()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestCount.incrementAndGet()
                return MockResponse.Builder().code(200).body("""{"choices":[{"message":{"content":"No"}}]}""").build()
            }
        }

        val scenario = settingsRepo.current().translationScenario

        val offlineOutcome = newService(offline = { true }).execute(scenario, sampleContext())
        assertThat(offlineOutcome).isEqualTo(AiOutcome.Failure(AiError.Offline))

        val lanOutcome = newService(localNetworkMissing = { true }).execute(scenario, sampleContext())
        assertThat(lanOutcome).isEqualTo(AiOutcome.Failure(AiError.LocalNetworkPermissionMissing))

        assertThat(requestCount.get()).isEqualTo(0)
    }

    @Test
    fun forceRefreshBypassesCacheAndPreservesPreviousCacheEntryOnFailure() = runBlocking {
        configureDefaultProfile()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (requestCount.incrementAndGet()) {
                    1 -> MockResponse.Builder()
                        .code(200)
                        .body("""{"choices":[{"message":{"content":"First reply"},"finish_reason":"stop"}]}""")
                        .build()
                    2 -> MockResponse.Builder().code(503).body("""{"error":"unavailable"}""").build()
                    else -> MockResponse.Builder()
                        .code(200)
                        .body("""{"choices":[{"message":{"content":"Fresh reply"},"finish_reason":"stop"}]}""")
                        .build()
                }
            }
        }

        val service = newService()
        val scenario = settingsRepo.current().translationScenario
        val context = sampleContext()

        val first = service.execute(scenario, context) as AiOutcome.Success
        assertThat(first.text).isEqualTo("First reply")

        // Force refresh fails -> previous cache entry remains intact.
        val failedRefresh = service.execute(scenario, context, forceRefresh = true)
        assertThat(failedRefresh).isEqualTo(AiOutcome.Failure(AiError.ServerError(503)))

        val stillCached = service.execute(scenario, context) as AiOutcome.Success
        assertThat(stillCached.fromCache).isTrue()
        assertThat(stillCached.text).isEqualTo("First reply")
        assertThat(requestCount.get()).isEqualTo(2)

        // Force refresh succeeds -> replaces cache entry.
        val refreshed = service.execute(scenario, context, forceRefresh = true) as AiOutcome.Success
        assertThat(refreshed.text).isEqualTo("Fresh reply")
        val afterRefresh = service.execute(scenario, context) as AiOutcome.Success
        assertThat(afterRefresh.fromCache).isTrue()
        assertThat(afterRefresh.text).isEqualTo("Fresh reply")
        assertThat(requestCount.get()).isEqualTo(3)
    }

    @Test
    fun shorterAnkiTimeoutSharesInFlightPopupCallWithoutSendingSecondRequestOrCancellingPopup() = runBlocking {
        configureDefaultProfile(timeoutSeconds = 10)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestCount.incrementAndGet()
                return MockResponse.Builder()
                    .code(200)
                    .headersDelay(1_500, TimeUnit.MILLISECONDS)
                    .body("""{"choices":[{"message":{"content":"Popup finished"},"finish_reason":"stop"}]}""")
                    .build()
            }
        }

        val service = newService()
        val scenario = settingsRepo.current().translationScenario
        val context = sampleContext()

        val popupDeferred = async { service.execute(scenario, context) }
        val ankiDeferred = async { service.execute(scenario, context, timeoutOverrideSeconds = 1) }

        val ankiResult = ankiDeferred.await()
        assertThat(ankiResult).isEqualTo(AiOutcome.Failure(AiError.Timeout))

        val popupResult = popupDeferred.await()
        assertThat(popupResult).isInstanceOf(AiOutcome.Success::class.java)
        assertThat((popupResult as AiOutcome.Success).text).isEqualTo("Popup finished")
        assertThat(requestCount.get()).isEqualTo(1)
    }

    @Test
    fun testConnectionUsesAdapterWithoutPollutingPopupCache() = runBlocking {
        configureDefaultProfile()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestCount.incrementAndGet()
                return MockResponse.Builder()
                    .code(200)
                    .body("""{"choices":[{"message":{"content":"OK"},"finish_reason":"stop"}]}""")
                    .build()
            }
        }

        val cache = AiResponseCache()
        val service = newService(cache = cache)
        val profile = settingsRepo.current().activeProfile!!

        val result = service.testConnection(profile, "sk-test")
        assertThat(result).isInstanceOf(AiConnectionTestResult.Success::class.java)
        assertThat(requestCount.get()).isEqualTo(1)
        assertThat(cache.size()).isEqualTo(0)
    }

    @Test
    fun forceRefreshRegistersInFlightSoConcurrentCallerCoalescesToSingleHttpCall() = runBlocking {
        configureDefaultProfile()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestCount.incrementAndGet()
                return MockResponse.Builder()
                    .code(200)
                    .headersDelay(300, TimeUnit.MILLISECONDS)
                    .body("""{"choices":[{"message":{"content":"Regenerated once"},"finish_reason":"stop"}]}""")
                    .build()
            }
        }

        val service = newService()
        val scenario = settingsRepo.current().translationScenario
        val context = sampleContext()

        val regen = async { service.execute(scenario, context, forceRefresh = true) }
        kotlinx.coroutines.delay(50)
        val anki = async { service.execute(scenario, context, forceRefresh = false) }

        val r1 = regen.await() as AiOutcome.Success
        val r2 = anki.await() as AiOutcome.Success
        assertThat(r1.text).isEqualTo("Regenerated once")
        assertThat(r2.text).isEqualTo("Regenerated once")
        assertThat(requestCount.get()).isEqualTo(1)
    }

    @Test
    fun invalidateProfileCacheDetachesStaleInFlightCallSoUpdatedKeyStartsFreshCall() = runBlocking {
        configureDefaultProfile()
        secretStore.setKey("p1", "sk-old-bad")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestCount.incrementAndGet()
                val auth = request.headers["Authorization"]
                return if (auth == "Bearer sk-old-bad") {
                    MockResponse.Builder()
                        .code(401)
                        .headersDelay(300, TimeUnit.MILLISECONDS)
                        .build()
                } else {
                    MockResponse.Builder()
                        .code(200)
                        .body("""{"choices":[{"message":{"content":"Fixed key OK"},"finish_reason":"stop"}]}""")
                        .build()
                }
            }
        }

        val service = newService()
        val scenario = settingsRepo.current().translationScenario
        val context = sampleContext()

        val stale = async { service.execute(scenario, context) }
        kotlinx.coroutines.delay(50)
        secretStore.setKey("p1", "sk-new-good")
        service.invalidateProfileCache("p1")

        val fresh = service.execute(scenario, context) as AiOutcome.Success
        assertThat(fresh.text).isEqualTo("Fixed key OK")
        assertThat(stale.await()).isEqualTo(AiOutcome.Failure(AiError.AuthFailed(401)))
        assertThat(requestCount.get()).isEqualTo(2)
    }

    @Test
    fun dispatchExternalAndCopyTargetsMakeZeroHttpCallsEvenOffline() = runBlocking {
        val extApp = AiExternalApp(
            id = "ext_1",
            packageName = "com.example.chat",
            label = "Chat",
            delivery = AiExternalDeliveryMode.AUTO,
        )
        settingsRepo.upsertExternalApp(extApp, setDefault = true)

        val service = newService(offline = { true })
        val scenario = settingsRepo.current().scenarios.first { it.builtInKind == BuiltInScenarioKind.WORD_CONTEXT }
        val handoff = service.dispatch(scenario, sampleContext())
        assertThat(handoff).isInstanceOf(AiDispatchOutcome.Handoff::class.java)
        val cast = handoff as AiDispatchOutcome.Handoff
        assertThat(cast.target).isEqualTo(AiTargetRef.ExternalApp("ext_1"))
        assertThat(cast.externalApp).isEqualTo(extApp)
        assertThat(cast.promptText).doesNotContain("<sentence>")
        assertThat(requestCount.get()).isEqualTo(0)

        val copyOutcome = service.dispatch(scenario.copy(target = AiTargetRef.CopyPrompt), sampleContext())
        assertThat(copyOutcome).isInstanceOf(AiDispatchOutcome.Handoff::class.java)
        assertThat((copyOutcome as AiDispatchOutcome.Handoff).target).isEqualTo(AiTargetRef.CopyPrompt)
        assertThat(requestCount.get()).isEqualTo(0)
    }
}
