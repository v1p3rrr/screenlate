package com.vpr.screenlate.core.ai

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test

class OpenAiChatAdapterTest {

    private lateinit var server: MockWebServer
    private lateinit var redirectTarget: MockWebServer
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        redirectTarget = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.close()
        redirectTarget.close()
    }

    private fun profile(
        baseUrl: String = server.url("/v1").toString(),
        maxTokens: Int? = null,
        temperature: Double? = null,
    ) = AiProfile(
        id = "p1",
        name = "Test OpenAI",
        presetId = AiProviderPreset.OPENAI.id,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        baseUrl = baseUrl,
        modelId = "gpt-4o-mini",
        maxTokens = maxTokens,
        temperature = temperature,
    )

    @Test
    fun resolveEndpointNormalizesTrailingSlashAndExistingCompletionsPath() {
        assertThat(OpenAiChatAdapter.resolveEndpoint("https://api.openai.com/v1")?.toString())
            .isEqualTo("https://api.openai.com/v1/chat/completions")
        assertThat(OpenAiChatAdapter.resolveEndpoint("https://api.openai.com/v1/")?.toString())
            .isEqualTo("https://api.openai.com/v1/chat/completions")
        assertThat(OpenAiChatAdapter.resolveEndpoint("https://api.openai.com/v1/chat/completions")?.toString())
            .isEqualTo("https://api.openai.com/v1/chat/completions")
        assertThat(OpenAiChatAdapter.resolveEndpoint("ftp://example.com/v1")).isNull()
    }

    @Test
    fun omitsAuthWhenBlankAndOmitsNullOptionalFields() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"choices":[{"message":{"content":"Hello world"},"finish_reason":"stop"}]}""")
                .build(),
        )

        val client = AiHttpPolicy.buildClient(OkHttpClient(), 10)
        val outcome = OpenAiChatAdapter.execute(
            client,
            AiAdapterRequest(
                profile = profile(maxTokens = null, temperature = null),
                apiKey = "",
                prompt = RenderedPrompt(systemPrompt = null, userPrompt = "Hi", combinedText = "Hi"),
                timeoutSeconds = 10,
            ),
        )

        assertThat(outcome).isEqualTo(
            AiOutcome.Success(
                text = "Hello world",
                truncated = false,
                fromCache = false,
                profileName = "Test OpenAI",
                modelId = "gpt-4o-mini",
            ),
        )

        val recorded = server.takeRequest()
        assertThat(recorded.url.encodedPath).isEqualTo("/v1/chat/completions")
        assertThat(recorded.headers["Authorization"]).isNull()
        val body = json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        assertThat(body["model"]!!.jsonPrimitive.content).isEqualTo("gpt-4o-mini")
        assertThat(body.containsKey("max_tokens")).isFalse()
        assertThat(body.containsKey("temperature")).isFalse()
        assertThat(body["messages"]!!.jsonArray).hasSize(1)
    }

    @Test
    fun parsesArrayContentPartsAndLengthTruncation() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(
                    """{"choices":[{"message":{"content":[{"type":"text","text":"Part 1 "},{"type":"text","text":"Part 2"}]},"finish_reason":"length"}]}""",
                )
                .build(),
        )

        val client = AiHttpPolicy.buildClient(OkHttpClient(), 10)
        val outcome = OpenAiChatAdapter.execute(
            client,
            AiAdapterRequest(
                profile = profile(maxTokens = 256, temperature = 0.2),
                apiKey = "sk-test-123",
                prompt = RenderedPrompt(systemPrompt = "System", userPrompt = "User", combinedText = "System\n\nUser"),
                timeoutSeconds = 10,
            ),
        )

        assertThat(outcome).isEqualTo(
            AiOutcome.Success(
                text = "Part 1 Part 2",
                truncated = true,
                fromCache = false,
                profileName = "Test OpenAI",
                modelId = "gpt-4o-mini",
            ),
        )
        val recorded = server.takeRequest()
        assertThat(recorded.headers["Authorization"]).isEqualTo("Bearer sk-test-123")
        val body = json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        assertThat(body["max_tokens"]!!.jsonPrimitive.content).isEqualTo("256")
        assertThat(body["temperature"]!!.jsonPrimitive.content).isEqualTo("0.2")
        assertThat(body["messages"]!!.jsonArray).hasSize(2)
    }

    @Test
    fun classifiesHttpErrorsAndMalformedJson() = runBlocking {
        val client = AiHttpPolicy.buildClient(OkHttpClient(), 10)
        val cases = listOf(
            401 to AiError.AuthFailed(401),
            404 to AiError.ModelOrEndpointNotFound(404),
            429 to AiError.RateLimited(429),
            500 to AiError.ServerError(500),
        )
        for ((code, expected) in cases) {
            server.enqueue(MockResponse.Builder().code(code).body("""{"error":"fail"}""").build())
            val outcome = OpenAiChatAdapter.execute(
                client,
                AiAdapterRequest(
                    profile = profile(),
                    apiKey = "sk-test",
                    prompt = RenderedPrompt(null, "Hi", "Hi"),
                    timeoutSeconds = 10,
                ),
            )
            assertThat(outcome).isEqualTo(AiOutcome.Failure(expected))
        }

        server.enqueue(MockResponse.Builder().code(200).body("{not valid json").build())
        val malformed = OpenAiChatAdapter.execute(
            client,
            AiAdapterRequest(
                profile = profile(),
                apiKey = "sk-test",
                prompt = RenderedPrompt(null, "Hi", "Hi"),
                timeoutSeconds = 10,
            ),
        )
        assertThat(malformed).isEqualTo(AiOutcome.Failure(AiError.MalformedResponse))
    }

    @Test
    fun crossOriginRedirectStripsAuthorizationHeader() = runBlocking {
        val targetUrl = redirectTarget.url("/v1/chat/completions").toString()
        server.enqueue(
            MockResponse.Builder()
                .code(307)
                .addHeader("Location", targetUrl)
                .build(),
        )
        redirectTarget.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"choices":[{"message":{"content":"Redirected"},"finish_reason":"stop"}]}""")
                .build(),
        )

        val client = AiHttpPolicy.buildClient(OkHttpClient(), 10)
        val outcome = OpenAiChatAdapter.execute(
            client,
            AiAdapterRequest(
                profile = profile(),
                apiKey = "sk-secret-key",
                prompt = RenderedPrompt(null, "Hi", "Hi"),
                timeoutSeconds = 10,
            ),
        )

        assertThat(outcome).isInstanceOf(AiOutcome.Success::class.java)
        val initialReq = server.takeRequest()
        assertThat(initialReq.headers["Authorization"]).isEqualTo("Bearer sk-secret-key")
        val redirectedReq = redirectTarget.takeRequest()
        assertThat(redirectedReq.headers["Authorization"]).isNull()
    }

    @Test
    fun httpsToHttpOriginCheckDetectsSchemeDowngrade() {
        val httpsUrl = AiHttpPolicy.normalizeBaseUrl("https://api.example.com/v1")!!
        val httpUrl = AiHttpPolicy.normalizeBaseUrl("http://api.example.com/v1")!!
        assertThat(AiHttpPolicy.sameOrigin(httpsUrl, httpUrl)).isFalse()
        assertThat(AiHttpPolicy.isCleartextWithKey("http://192.168.1.5:8080/v1", "sk-key")).isTrue()
        assertThat(AiHttpPolicy.isCleartextWithKey("http://192.168.1.5:8080/v1", "")).isFalse()
        assertThat(AiHttpPolicy.isCleartextWithKey("https://api.openai.com/v1", "sk-key")).isFalse()
    }
}
