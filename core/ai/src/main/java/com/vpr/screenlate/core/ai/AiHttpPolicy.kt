package com.vpr.screenlate.core.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Network safety rules for AI calls:
 * - Zero automatic retries (`retryOnConnectionFailure(false)`).
 * - Manual bounded redirect handling (max 3 hops) that strips API credentials whenever the scheme
 *   downgrades (`https` -> `http`) or the origin `(scheme, host, port)` changes.
 */
object AiHttpPolicy {
    const val MAX_REDIRECTS = 3

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    private val SENSITIVE_HEADERS = setOf("authorization", "x-api-key", "api-key")

    /**
     * Parses and validates a user-configured base URL. Accepts only `http` and `https` schemes with a
     * non-blank host, stripping any fragment or query.
     */
    fun normalizeBaseUrl(rawUrl: String): HttpUrl? {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        if (parsed.host.isBlank()) return null
        return parsed.newBuilder()
            .query(null)
            .fragment(null)
            .build()
    }

    /** True when a non-blank API key would be transmitted over cleartext `http://`. */
    fun isCleartextWithKey(rawUrl: String, apiKey: String?): Boolean {
        if (apiKey.isNullOrBlank()) return false
        return normalizeBaseUrl(rawUrl)?.scheme == "http"
    }

    /**
     * Derives an AI-dedicated [OkHttpClient] with zero automatic connection retries and disabled
     * automatic redirects so credentials can never leak across origins or scheme downgrades.
     */
    fun buildClient(baseClient: OkHttpClient, timeoutSeconds: Int): OkHttpClient {
        val clamped = timeoutSeconds.coerceIn(
            AiSettings.MIN_ANKI_TIMEOUT_SECONDS,
            AiProfile.MAX_TIMEOUT_SECONDS,
        )
        return baseClient.newBuilder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(clamped.coerceAtMost(15).toLong(), TimeUnit.SECONDS)
            .readTimeout(clamped.toLong(), TimeUnit.SECONDS)
            .writeTimeout(clamped.toLong(), TimeUnit.SECONDS)
            .callTimeout(clamped.toLong(), TimeUnit.SECONDS)
            .build()
    }

    /**
     * Executes [initialRequest] with manual bounded redirect handling. Strips sensitive credential
     * headers whenever the redirect changes origin `(scheme, host, port)` or downgrades `https` -> `http`.
     */
    suspend fun executeWithSafeRedirects(
        client: OkHttpClient,
        initialRequest: Request,
    ): Response {
        var current = initialRequest
        var hops = 0
        while (true) {
            val response = client.newCall(current).awaitResponse()
            if (response.code !in REDIRECT_CODES || hops >= MAX_REDIRECTS) {
                return response
            }
            val location = response.header("Location")?.trim()
            val nextUrl = location?.let { current.url.resolve(it) }
            if (nextUrl == null || (nextUrl.scheme != "http" && nextUrl.scheme != "https")) {
                return response
            }
            val stripCredentials = !sameOrigin(current.url, nextUrl) ||
                (current.url.scheme == "https" && nextUrl.scheme == "http")
            val preserveBody = response.code == 307 || response.code == 308
            response.close()

            val builder = current.newBuilder().url(nextUrl)
            if (stripCredentials) {
                for (name in current.headers.names()) {
                    if (name.lowercase() in SENSITIVE_HEADERS) {
                        builder.removeHeader(name)
                    }
                }
            }
            if (!preserveBody && current.method.equals("POST", ignoreCase = true)) {
                builder.method("GET", null)
                builder.removeHeader("Transfer-Encoding")
                builder.removeHeader("Content-Length")
                builder.removeHeader("Content-Type")
            }
            current = builder.build()
            hops++
        }
    }

    internal fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        response.close()
                    }
                }
            },
        )
    }
}
