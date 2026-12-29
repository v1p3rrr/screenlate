package com.vpr.screenlate.dictionary.api.imports

import com.vpr.screenlate.core.common.settings.DownloadSourcePreference
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** Which upstream hosts are used for a single catalog download attempt. */
enum class DownloadRouteKind {
    ORIGINAL,
    MIRROR,
}

/** One resolved download attempt (index + archive + integrity + host policy). */
internal data class DownloadRoute(
    val kind: DownloadRouteKind,
    val url: String,
    val indexUrl: String? = null,
    val expectedSha256: String? = null,
    val expectedSize: Long? = null,
    val expectedRevision: String? = null,
    val strictMirrorHost: Boolean = false,
)

/** Thrown when an index link or HTTP redirect attempts to leave the active mirror route. */
internal class RouteViolationException(message: String) : IOException(message)

/** Host and redirect policy for Screenlate mirror routes. */
internal object ScreenlateRoutePolicy {
    private val HF_DELIVERY_SUFFIXES = listOf(".hf.co", ".huggingface.co")
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    private const val MAX_REDIRECTS = 20

    /**
     * Whether [targetUrl] is permitted when following links or redirects from [anchorUrl] on a mirror route:
     * HTTPS same host and default/anchor port (or Screenlate Hugging Face delivery CDN hosts), or same loopback
     * host+port for tests.
     */
    fun isAllowedMirrorUrl(targetUrl: String, anchorUrl: String): Boolean {
        val anchor = anchorUrl.toHttpUrlOrNull() ?: return false
        val target = targetUrl.toHttpUrlOrNull() ?: return false
        val loopback = anchor.host == "localhost" || anchor.host == "127.0.0.1" || anchor.host == "::1"
        if (loopback) {
            return target.scheme == anchor.scheme && target.host == anchor.host && target.port == anchor.port
        }
        if (target.scheme != "https") return false
        if (target.port != 443 && target.port != anchor.port) return false
        if (target.host == anchor.host) return true
        if (anchor.host == "huggingface.co") {
            return target.host == "huggingface.co" || HF_DELIVERY_SUFFIXES.any { target.host.endsWith(it) }
        }
        return false
    }

    /**
     * Returns an [OkHttpClient] sharing connection pools with [base] that disables OkHttp's automatic redirects and
     * validates every request and `Location` hop against [isAllowedMirrorUrl] **before** connecting to the target host.
     */
    fun strictClient(base: OkHttpClient, anchorUrl: String): OkHttpClient = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            var currentRequest = chain.request()
            if (!isAllowedMirrorUrl(currentRequest.url.toString(), anchorUrl)) {
                throw RouteViolationException("Blocked mirror request to ${currentRequest.url.host}")
            }
            var redirects = 0
            while (true) {
                val response = chain.proceed(currentRequest)
                if (response.code !in REDIRECT_CODES) return@addInterceptor response
                val location = response.header("Location")
                val nextUrl = location?.let { currentRequest.url.resolve(it) }
                response.close()
                if (nextUrl == null) {
                    throw RouteViolationException("Blocked unresolvable redirect on mirror route")
                }
                if (!isAllowedMirrorUrl(nextUrl.toString(), anchorUrl)) {
                    throw RouteViolationException("Blocked redirect off mirror route to ${nextUrl.host}")
                }
                if (++redirects > MAX_REDIRECTS) {
                    throw IOException("Too many redirects ($redirects) on mirror route")
                }
                val builder = currentRequest.newBuilder().url(nextUrl)
                if (nextUrl.host != currentRequest.url.host) {
                    builder.removeHeader("Authorization")
                }
                if (response.code == 303 && currentRequest.method != "GET" && currentRequest.method != "HEAD") {
                    builder.method("GET", null)
                }
                currentRequest = builder.build()
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }
        .build()
}

/**
 * Compares upstream revision strings safely so an earlier mirror copy never triggers a downgrade update.
 * Strings that share a comparable non-numeric skeleton (`"Jiten 26-12-06"` vs `"Jiten 26-12-10"`, `"2025.11.23"` vs
 * `"2026.10.22"`) or a strict numeric suffix extension (`"2026-12-06"` vs `"2026-12-06.1"`) are ordered numerically
 * segment-by-segment; otherwise [opaqueAssumedNewer] applies.
 */
internal object RevisionOrder {
    private val PART_RE = Regex("\\d+|\\D+")
    private val NUMERIC_SUFFIX_RE = Regex("(?:[-]#)+")

    fun isNewer(installed: String, candidate: String, opaqueAssumedNewer: Boolean): Boolean {
        if (candidate.isBlank() || candidate == installed) return false
        val a = tokenize(installed)
        val b = tokenize(candidate)
        if (a.skeleton.isEmpty() || a.numbers.isEmpty() || b.numbers.isEmpty()) {
            return opaqueAssumedNewer
        }
        if (a.skeleton == b.skeleton) {
            for (i in a.numbers.indices) {
                val diff = b.numbers[i].compareTo(a.numbers[i])
                if (diff != 0) return diff > 0
            }
            return false
        }
        if (isNumericSuffixExtension(a.skeleton, b.skeleton)) {
            for (i in a.numbers.indices) {
                val diff = b.numbers[i].compareTo(a.numbers[i])
                if (diff != 0) return diff > 0
            }
            return true
        }
        if (isNumericSuffixExtension(b.skeleton, a.skeleton)) {
            for (i in b.numbers.indices) {
                val diff = b.numbers[i].compareTo(a.numbers[i])
                if (diff != 0) return diff > 0
            }
            return false
        }
        return opaqueAssumedNewer
    }

    private fun isNumericSuffixExtension(shorter: String, longer: String): Boolean {
        if (!longer.startsWith(shorter) || longer.length <= shorter.length) return false
        val suffix = longer.substring(shorter.length)
        return NUMERIC_SUFFIX_RE.matches(suffix)
    }

    private data class Tokens(val skeleton: String, val numbers: List<Long>)

    private fun tokenize(value: String): Tokens {
        val skeleton = StringBuilder()
        val numbers = mutableListOf<Long>()
        for (match in PART_RE.findAll(value.trim())) {
            val part = match.value
            if (part[0].isDigit()) {
                val parsed = part.toLongOrNull() ?: return Tokens("", emptyList())
                skeleton.append('#')
                numbers += parsed
            } else {
                skeleton.append(
                    part.lowercase()
                        .replace('.', '-')
                        .replace('_', '-')
                        .replace('/', '-'),
                )
            }
        }
        return Tokens(skeleton.toString(), numbers)
    }
}

/**
 * Plans the ordered download routes for an archive transfer.
 *
 * - In [DownloadSourcePreference.ORIGINAL_FIRST]: try original first, then mirror (when present and matching any
 *   explicit [requiredRevision]).
 * - In [DownloadSourcePreference.SCREENLATE_FIRST]: when [entry] has a mirror, try only the Screenlate mirror route;
 *   otherwise try only the original route.
 * - When [lockRoute] is true and [preferredRoute] is set (updating an existing dictionary installed from that source),
 *   keep that route exclusively instead of letting [preference] switch between original and mirror.
 */
internal fun planDownloadRoutes(
    entry: CatalogEntry?,
    fallbackUrl: String,
    fallbackIndexUrl: String?,
    preference: DownloadSourcePreference,
    pinnedSha256: String? = null,
    pinnedSize: Long? = null,
    preferredRoute: DownloadRouteKind? = null,
    requiredRevision: String? = null,
    lockRoute: Boolean = false,
): List<DownloadRoute> {
    val mirrorRoute = entry?.takeIf { it.hasMirror }?.let { mirrorRouteOf(it, requiredRevision) }
    val originFallbackUrl = if (entry != null && (preferredRoute == DownloadRouteKind.MIRROR || fallbackUrl == entry.mirrorUrl)) {
        entry.downloadUrl
    } else {
        fallbackUrl
    }
    val originFallbackIndex = if (entry != null && (preferredRoute == DownloadRouteKind.MIRROR || fallbackIndexUrl == entry.mirrorIndexUrl)) {
        entry.indexUrl
    } else {
        fallbackIndexUrl
    }
    val effectiveIndex = originFallbackIndex
        ?: entry?.indexUrl?.takeIf { entry.resolveLatest && originFallbackUrl == entry.downloadUrl }
    val pinnedOriginal = effectiveIndex == null && entry != null && originFallbackUrl == entry.downloadUrl
    val originPinnedSha = pinnedSha256.takeIf { preferredRoute != DownloadRouteKind.MIRROR && effectiveIndex == null }
    val originPinnedSize = pinnedSize?.takeIf { it > 0 && preferredRoute != DownloadRouteKind.MIRROR && effectiveIndex == null }
    val expectedSha256 = originPinnedSha ?: entry?.sha256?.takeIf { pinnedOriginal }
    // Catalog entries without sha256 carry rounded display sizes (e.g. 1 MiB for Kanjium), not exact byte counts.
    val expectedSize = originPinnedSize ?: entry?.downloadSize?.takeIf { pinnedOriginal && it > 0 && expectedSha256 != null }
    val originalRoute = DownloadRoute(
        kind = DownloadRouteKind.ORIGINAL,
        url = originFallbackUrl,
        indexUrl = effectiveIndex,
        expectedSha256 = expectedSha256,
        expectedSize = expectedSize,
        expectedRevision = requiredRevision,
        strictMirrorHost = false,
    )

    if (preferredRoute == DownloadRouteKind.MIRROR) {
        if (!lockRoute && preference == DownloadSourcePreference.ORIGINAL_FIRST && entry != null) {
            return listOfNotNull(originalRoute, mirrorRoute)
        }
        if (mirrorRoute != null) return listOf(mirrorRoute)
        if (entry != null) {
            return if (lockRoute) emptyList() else listOf(originalRoute)
        }
        return listOf(
            DownloadRoute(
                kind = DownloadRouteKind.MIRROR,
                url = fallbackUrl,
                indexUrl = fallbackIndexUrl,
                expectedSha256 = pinnedSha256,
                expectedSize = pinnedSize?.takeIf { it > 0 },
                expectedRevision = requiredRevision,
                strictMirrorHost = true,
            ),
        )
    }

    if (preferredRoute == DownloadRouteKind.ORIGINAL) {
        if (lockRoute) return listOf(originalRoute)
        if (preference == DownloadSourcePreference.SCREENLATE_FIRST && mirrorRoute != null) {
            return listOf(mirrorRoute)
        }
        return if (preference == DownloadSourcePreference.ORIGINAL_FIRST && mirrorRoute != null) {
            listOf(originalRoute, mirrorRoute)
        } else {
            listOf(originalRoute)
        }
    }

    return when (preference) {
        DownloadSourcePreference.ORIGINAL_FIRST -> listOfNotNull(originalRoute, mirrorRoute)
        DownloadSourcePreference.SCREENLATE_FIRST -> listOfNotNull(mirrorRoute ?: originalRoute)
    }
}

private fun mirrorRouteOf(entry: CatalogEntry, requiredRevision: String?): DownloadRoute {
    val sha256 = entry.mirrorSha256 ?: entry.sha256?.takeIf { entry.mirrorIndexUrl == null }
    val size = when {
        entry.mirrorSize > 0 -> entry.mirrorSize
        entry.mirrorIndexUrl == null && entry.downloadSize > 0 && sha256 != null -> entry.downloadSize
        else -> null
    }
    return DownloadRoute(
        kind = DownloadRouteKind.MIRROR,
        url = requireNotNull(entry.mirrorUrl),
        indexUrl = entry.mirrorIndexUrl,
        expectedSha256 = sha256,
        expectedSize = size,
        expectedRevision = requiredRevision,
        strictMirrorHost = true,
    )
}
