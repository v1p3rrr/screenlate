package com.vpr.screenlate.core.ai

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.job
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
 * - Manual bounded redirect handling (max 3 hops) that refuses `https` -> `http` downgrades,
 *   enforces LAN permission checks on redirect hops, and strips API credentials on origin changes.
 * - Header value validation so invalid API key characters never throw plaintext secrets in OkHttp.
 * - Cancellable, size-bounded response body reading so Cancel / timeout closes the socket promptly.
 */
object AiHttpPolicy {
    const val MAX_REDIRECTS = 3
    const val MAX_RESPONSE_BYTES = 2L * 1024L * 1024L

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    private val SENSITIVE_HEADERS = setOf("authorization", "x-api-key", "api-key")

    /** Thrown when a redirect targets a local-network address without Android LAN permission. */
    class LocalNetworkRedirectException : IOException("Redirect to local network requires permission")

    /** Thrown when a response body exceeds [MAX_RESPONSE_BYTES]. */
    class ResponseTooLargeException : IOException("AI response exceeded maximum allowed size")

    /**
     * Validates that [value] contains only safe HTTP header characters (printable ASCII `0x20..0x7E`,
     * no CR/LF/NUL/control or non-ASCII characters). Checked before passing keys to OkHttp so OkHttp
     * can never throw an `IllegalArgumentException` containing the raw `x-api-key` value.
     */
    fun isValidHeaderValue(value: String): Boolean {
        if (value.isEmpty()) return false
        for (c in value) {
            if (c < '\u0020' || c > '\u007E') return false
        }
        return true
    }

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
     * Executes [initialRequest] with manual bounded redirect handling:
     * - Refuses `https` -> `http` scheme downgrades (never leaks credentials or prompt body in cleartext).
     * - Enforces [isLocalNetworkPermissionMissing] on every redirect target.
     * - Strips sensitive credential headers whenever the redirect changes origin `(scheme, host, port)`.
     */
    suspend fun executeWithSafeRedirects(
        client: OkHttpClient,
        initialRequest: Request,
        isLocalNetworkPermissionMissing: (String) -> Boolean = { false },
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
            // Never follow an https -> http downgrade: protects both API credentials and user prompt body.
            if (current.url.scheme.equals("https", ignoreCase = true) &&
                nextUrl.scheme.equals("http", ignoreCase = true)
            ) {
                return response
            }
            if (isLocalNetworkPermissionMissing(nextUrl.toString())) {
                response.close()
                throw LocalNetworkRedirectException()
            }
            val stripCredentials = !sameOrigin(current.url, nextUrl)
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

    /**
     * Reads [response]'s body as UTF-8 while closing [response] immediately if the calling coroutine
     * is cancelled, and capping total bytes at [maxBytes].
     */
    suspend fun readBodyCancellable(
        response: Response,
        maxBytes: Long = MAX_RESPONSE_BYTES,
    ): String {
        val job = coroutineContext.job
        val handle = job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                runCatching { response.close() }
            }
        }
        try {
            val body = response.body
            val stream = body.byteStream()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                if (!job.isActive) {
                    runCatching { response.close() }
                    throw CancellationException("AI response read cancelled")
                }
                val read = try {
                    stream.read(buffer)
                } catch (e: IOException) {
                    if (!job.isActive) {
                        throw CancellationException("AI response read cancelled", e)
                    }
                    throw e
                }
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    runCatching { response.close() }
                    throw ResponseTooLargeException()
                }
                out.write(buffer, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        } finally {
            handle.dispose()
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

                @Suppress("OPT_IN_USAGE")
                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response) { response.close() }
                    } else {
                        response.close()
                    }
                }
            },
        )
    }
}
