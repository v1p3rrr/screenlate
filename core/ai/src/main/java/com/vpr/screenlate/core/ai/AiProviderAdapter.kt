package com.vpr.screenlate.core.ai

import com.vpr.screenlate.core.common.network.OfflineModeException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Parameters for a single outbound adapter invocation. */
internal data class AiAdapterRequest(
    val profile: AiProfile,
    val apiKey: String?,
    val prompt: RenderedPrompt,
    val timeoutSeconds: Int,
    val maxTokensOverride: Int? = null,
    val isLocalNetworkPermissionMissing: (String) -> Boolean = { false },
)

/** Wire protocol adapter invoked exclusively by [AiService]. */
internal interface AiProviderAdapter {
    suspend fun execute(client: OkHttpClient, request: AiAdapterRequest): AiOutcome
}

/** OpenAI Chat Completions wire adapter (`POST .../chat/completions`). */
internal object OpenAiChatAdapter : AiProviderAdapter {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val json = Json { ignoreUnknownKeys = true }

    internal fun resolveEndpoint(baseUrl: String): HttpUrl? {
        val normalized = AiHttpPolicy.normalizeBaseUrl(baseUrl) ?: return null
        val cleanSegments = normalized.pathSegments.filter { it.isNotEmpty() }
        val builder = normalized.newBuilder().encodedPath("/")
        for (segment in cleanSegments) {
            builder.addPathSegment(segment)
        }
        val alreadyCompletions = cleanSegments.size >= 2 &&
            cleanSegments[cleanSegments.size - 2].equals("chat", ignoreCase = true) &&
            cleanSegments[cleanSegments.size - 1].equals("completions", ignoreCase = true)
        if (!alreadyCompletions) {
            builder.addPathSegment("chat")
            builder.addPathSegment("completions")
        }
        return builder.build()
    }

    override suspend fun execute(client: OkHttpClient, request: AiAdapterRequest): AiOutcome {
        val endpoint = resolveEndpoint(request.profile.baseUrl)
            ?: return AiOutcome.Failure(AiError.InvalidEndpoint)

        val payload = buildJsonObject {
            put("model", request.profile.modelId)
            putJsonArray("messages") {
                if (!request.prompt.systemPrompt.isNullOrBlank()) {
                    addJsonObject {
                        put("role", "system")
                        put("content", request.prompt.systemPrompt)
                    }
                }
                addJsonObject {
                    put("role", "user")
                    put("content", request.prompt.userPrompt)
                }
            }
            val effectiveMaxTokens = request.maxTokensOverride ?: request.profile.maxTokens
            if (effectiveMaxTokens != null) {
                put("max_tokens", effectiveMaxTokens)
            }
            if (request.profile.temperature != null) {
                put("temperature", request.profile.temperature)
            }
        }

        val httpRequestBuilder = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))

        if (!request.apiKey.isNullOrBlank()) {
            val cleanKey = request.apiKey.trim()
            if (!AiHttpPolicy.isValidHeaderValue(cleanKey)) {
                return AiOutcome.Failure(AiError.AuthFailed(401))
            }
            httpRequestBuilder.header("Authorization", "Bearer $cleanKey")
        }

        return executeAdapterCall(
            client = client,
            request = httpRequestBuilder.build(),
            isLocalNetworkPermissionMissing = request.isLocalNetworkPermissionMissing,
        ) { body ->
            parseResponse(body, request.profile)
        }
    }

    private fun parseResponse(body: String, profile: AiProfile): AiOutcome {
        val root = try {
            json.parseToJsonElement(body).jsonObject
        } catch (_: SerializationException) {
            return AiOutcome.Failure(AiError.MalformedResponse)
        } catch (_: IllegalArgumentException) {
            return AiOutcome.Failure(AiError.MalformedResponse)
        }

        val choices = (root["choices"] as? JsonArray)
            ?: return AiOutcome.Failure(AiError.MalformedResponse)
        val first = (choices.firstOrNull() as? JsonObject)
            ?: return AiOutcome.Failure(AiError.EmptyResponse)
        val message = (first["message"] as? JsonObject)
            ?: return AiOutcome.Failure(AiError.MalformedResponse)

        val contentElement = message["content"]
        val text = when (contentElement) {
            is JsonPrimitive -> contentElement.contentOrNull.orEmpty()
            is JsonArray -> buildString {
                for (part in contentElement) {
                    val obj = part as? JsonObject ?: continue
                    val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
                    if (type == null || type == "text" || type == "output_text") {
                        val segment = (obj["text"] as? JsonPrimitive)?.contentOrNull
                        if (!segment.isNullOrEmpty()) append(segment)
                    }
                }
            }
            else -> ""
        }.trim()

        if (text.isEmpty()) {
            return AiOutcome.Failure(AiError.EmptyResponse)
        }

        val finishReason = (first["finish_reason"] as? JsonPrimitive)?.contentOrNull
        return AiOutcome.Success(
            text = text,
            truncated = finishReason == "length",
            fromCache = false,
            profileName = profile.name,
            modelId = profile.modelId,
        )
    }
}

/** Anthropic Messages wire adapter (`POST .../v1/messages`). */
internal object AnthropicMessagesAdapter : AiProviderAdapter {
    const val ANTHROPIC_VERSION = "2023-06-01"
    const val DEFAULT_MAX_TOKENS = 1024

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val json = Json { ignoreUnknownKeys = true }

    internal fun resolveEndpoint(baseUrl: String): HttpUrl? {
        val normalized = AiHttpPolicy.normalizeBaseUrl(baseUrl) ?: return null
        val cleanSegments = normalized.pathSegments.filter { it.isNotEmpty() }
        val builder = normalized.newBuilder().encodedPath("/")
        for (segment in cleanSegments) {
            builder.addPathSegment(segment)
        }
        val last = cleanSegments.lastOrNull()?.lowercase()
        when {
            last == "messages" -> Unit
            last == "v1" -> builder.addPathSegment("messages")
            else -> {
                builder.addPathSegment("v1")
                builder.addPathSegment("messages")
            }
        }
        return builder.build()
    }

    override suspend fun execute(client: OkHttpClient, request: AiAdapterRequest): AiOutcome {
        val endpoint = resolveEndpoint(request.profile.baseUrl)
            ?: return AiOutcome.Failure(AiError.InvalidEndpoint)

        val effectiveMaxTokens = request.maxTokensOverride
            ?: request.profile.maxTokens
            ?: DEFAULT_MAX_TOKENS

        val payload = buildJsonObject {
            put("model", request.profile.modelId)
            put("max_tokens", effectiveMaxTokens)
            if (!request.prompt.systemPrompt.isNullOrBlank()) {
                put("system", request.prompt.systemPrompt)
            }
            if (request.profile.temperature != null) {
                put("temperature", request.profile.temperature)
            }
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", request.prompt.userPrompt)
                }
            }
        }

        val httpRequestBuilder = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json")
            .header("anthropic-version", ANTHROPIC_VERSION)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))

        if (!request.apiKey.isNullOrBlank()) {
            val cleanKey = request.apiKey.trim()
            if (!AiHttpPolicy.isValidHeaderValue(cleanKey)) {
                return AiOutcome.Failure(AiError.AuthFailed(401))
            }
            httpRequestBuilder.header("x-api-key", cleanKey)
        }

        return executeAdapterCall(
            client = client,
            request = httpRequestBuilder.build(),
            isLocalNetworkPermissionMissing = request.isLocalNetworkPermissionMissing,
        ) { body ->
            parseResponse(body, request.profile)
        }
    }

    private fun parseResponse(body: String, profile: AiProfile): AiOutcome {
        val root = try {
            json.parseToJsonElement(body).jsonObject
        } catch (_: SerializationException) {
            return AiOutcome.Failure(AiError.MalformedResponse)
        } catch (_: IllegalArgumentException) {
            return AiOutcome.Failure(AiError.MalformedResponse)
        }

        val content = (root["content"] as? JsonArray)
            ?: return AiOutcome.Failure(AiError.MalformedResponse)

        val text = buildString {
            for (block in content) {
                val obj = block as? JsonObject ?: continue
                val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
                if (type == "text") {
                    val segment = (obj["text"] as? JsonPrimitive)?.contentOrNull
                    if (!segment.isNullOrEmpty()) append(segment)
                }
            }
        }.trim()

        if (text.isEmpty()) {
            return AiOutcome.Failure(AiError.EmptyResponse)
        }

        val stopReason = (root["stop_reason"] as? JsonPrimitive)?.contentOrNull
        return AiOutcome.Success(
            text = text,
            truncated = stopReason == "max_tokens",
            fromCache = false,
            profileName = profile.name,
            modelId = profile.modelId,
        )
    }
}

private suspend fun executeAdapterCall(
    client: OkHttpClient,
    request: Request,
    isLocalNetworkPermissionMissing: (String) -> Boolean,
    parseBody: (String) -> AiOutcome,
): AiOutcome {
    return try {
        AiHttpPolicy.executeWithSafeRedirects(client, request, isLocalNetworkPermissionMissing).use { response ->
            val code = response.code
            if (!response.isSuccessful) {
                return AiOutcome.Failure(classifyHttpError(code))
            }
            val body = AiHttpPolicy.readBodyCancellable(response)
            if (body.isBlank()) {
                return AiOutcome.Failure(AiError.EmptyResponse)
            }
            parseBody(body)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: AiHttpPolicy.LocalNetworkRedirectException) {
        AiOutcome.Failure(AiError.LocalNetworkPermissionMissing)
    } catch (_: AiHttpPolicy.ResponseTooLargeException) {
        AiOutcome.Failure(AiError.MalformedResponse)
    } catch (_: OfflineModeException) {
        AiOutcome.Failure(AiError.Offline)
    } catch (_: SSLException) {
        AiOutcome.Failure(AiError.TlsError)
    } catch (_: SocketTimeoutException) {
        AiOutcome.Failure(AiError.Timeout)
    } catch (_: InterruptedIOException) {
        AiOutcome.Failure(AiError.Timeout)
    } catch (_: IOException) {
        AiOutcome.Failure(AiError.NetworkError)
    }
}

private fun classifyHttpError(code: Int): AiError = when (code) {
    401, 403 -> AiError.AuthFailed(code)
    404, 410 -> AiError.ModelOrEndpointNotFound(code)
    429 -> AiError.RateLimited(code)
    in 500..599 -> AiError.ServerError(code)
    else -> AiError.HttpError(code)
}
