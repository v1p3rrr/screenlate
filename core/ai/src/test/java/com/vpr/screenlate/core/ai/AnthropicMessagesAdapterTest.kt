package com.vpr.screenlate.core.ai

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test

class AnthropicMessagesAdapterTest {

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
        baseUrl: String = server.url("/").toString(),
        maxTokens: Int? = null,
        temperature: Double? = null,
    ) = AiProfile(
        id = "p_anth",
        name = "Test Claude",
        presetId = AiProviderPreset.ANTHROPIC.id,
        wireFormat = AiWireFormat.ANTHROPIC,
        baseUrl = baseUrl,
        modelId = "claude-haiku-4-5",
        maxTokens = maxTokens,
        temperature = temperature,
    )

    @Test
    fun resolveEndpointHandlesRootV1AndFullMessagesPaths() {
        assertThat(AnthropicMessagesAdapter.resolveEndpoint("https://api.anthropic.com")?.toString())
            .isEqualTo("https://api.anthropic.com/v1/messages")
        assertThat(AnthropicMessagesAdapter.resolveEndpoint("https://api.anthropic.com/v1")?.toString())
            .isEqualTo("https://api.anthropic.com/v1/messages")
        assertThat(AnthropicMessagesAdapter.resolveEndpoint("https://api.anthropic.com/v1/messages")?.toString())
            .isEqualTo("https://api.anthropic.com/v1/messages")
    }

    @Test
    fun sendsHeadersDefaultMaxTokensAndConcatenatesTextBlocks() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(
                    """{"content":[{"type":"text","text":"Line one."},{"type":"tool_use","id":"1"},{"type":"text","text":" Line two."}],"stop_reason":"max_tokens"}""",
                )
                .build(),
        )

        val client = AiHttpPolicy.buildClient(OkHttpClient(), 10)
        val outcome = AnthropicMessagesAdapter.execute(
            client,
            AiAdapterRequest(
                profile = profile(maxTokens = null),
                apiKey = "sk-ant-test",
                prompt = RenderedPrompt(systemPrompt = "Be brief.", userPrompt = "Explain.", combinedText = "Be brief.\n\nExplain."),
                timeoutSeconds = 10,
            ),
        )

        assertThat(outcome).isEqualTo(
            AiOutcome.Success(
                text = "Line one. Line two.",
                truncated = true,
                fromCache = false,
                profileName = "Test Claude",
                modelId = "claude-haiku-4-5",
            ),
        )

        val recorded = server.takeRequest()
        assertThat(recorded.url.encodedPath).isEqualTo("/v1/messages")
        assertThat(recorded.headers["x-api-key"]).isEqualTo("sk-ant-test")
        assertThat(recorded.headers["anthropic-version"]).isEqualTo(AnthropicMessagesAdapter.ANTHROPIC_VERSION)
        val body = json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        assertThat(body["max_tokens"]!!.jsonPrimitive.content)
            .isEqualTo(AnthropicMessagesAdapter.DEFAULT_MAX_TOKENS.toString())
        assertThat(body["system"]!!.jsonPrimitive.content).isEqualTo("Be brief.")
    }

    @Test
    fun classifiesErrorCodesAndStripsApiKeyOnCrossOriginRedirect() = runBlocking {
        val client = AiHttpPolicy.buildClient(OkHttpClient(), 10)
        server.enqueue(MockResponse.Builder().code(403).body("""{"error":"forbidden"}""").build())
        val authErr = AnthropicMessagesAdapter.execute(
            client,
            AiAdapterRequest(profile(), "sk-ant-secret", RenderedPrompt(null, "Hi", "Hi"), 10),
        )
        assertThat(authErr).isEqualTo(AiOutcome.Failure(AiError.AuthFailed(403)))

        val targetUrl = redirectTarget.url("/v1/messages").toString()
        server.enqueue(MockResponse.Builder().code(307).addHeader("Location", targetUrl).build())
        redirectTarget.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"content":[{"type":"text","text":"OK"}],"stop_reason":"end_turn"}""")
                .build(),
        )
        val redirected = AnthropicMessagesAdapter.execute(
            client,
            AiAdapterRequest(profile(), "sk-ant-secret", RenderedPrompt(null, "Hi", "Hi"), 10),
        )
        assertThat(redirected).isInstanceOf(AiOutcome.Success::class.java)
        server.takeRequest() // 403
        val first = server.takeRequest()
        assertThat(first.headers["x-api-key"]).isEqualTo("sk-ant-secret")
        val second = redirectTarget.takeRequest()
        assertThat(second.headers["x-api-key"]).isNull()
    }

    @Test
    fun invalidHeaderCharsInApiKeyFailCleanlyWithoutThrowingOrLeaking() = runBlocking {
        val client = AiHttpPolicy.buildClient(OkHttpClient(), 10)
        val outcome = AnthropicMessagesAdapter.execute(
            client,
            AiAdapterRequest(profile(), "sk-ant-bad\nsecret-value", RenderedPrompt(null, "Hi", "Hi"), 10),
        )
        assertThat(outcome).isEqualTo(AiOutcome.Failure(AiError.AuthFailed(401)))
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun redirectToLocalNetworkWithoutPermissionIsBlocked() = runBlocking {
        val targetUrl = redirectTarget.url("/v1/messages").toString()
        server.enqueue(MockResponse.Builder().code(307).addHeader("Location", targetUrl).build())

        val client = AiHttpPolicy.buildClient(OkHttpClient(), 10)
        val outcome = AnthropicMessagesAdapter.execute(
            client,
            AiAdapterRequest(
                profile = profile(),
                apiKey = "sk-ant-ok",
                prompt = RenderedPrompt(null, "Hi", "Hi"),
                timeoutSeconds = 10,
                isLocalNetworkPermissionMissing = { url -> url == targetUrl },
            ),
        )
        assertThat(outcome).isEqualTo(AiOutcome.Failure(AiError.LocalNetworkPermissionMissing))
        assertThat(redirectTarget.requestCount).isEqualTo(0)
    }
}
