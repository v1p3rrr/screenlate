package com.vpr.screenlate.dictionary.api.imports

import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.settings.DownloadSourcePreference
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class DownloadRoutingTest {
    private val originServer = MockWebServer()
    private val mirrorServer = MockWebServer()
    private val directory: File = Files.createTempDirectory("route-test").toFile()

    @Before
    fun setUp() {
        originServer.start()
        mirrorServer.start()
    }

    @After
    fun tearDown() {
        originServer.close()
        mirrorServer.close()
        directory.deleteRecursively()
    }

    private fun mirroredEntry() = CatalogEntry(
        id = "jiten-global",
        title = "Jiten",
        kind = DictionaryKind.FREQUENCY,
        sourceLanguage = "ja",
        indexUrl = "https://api.jiten.moe/index",
        downloadUrl = "https://api.jiten.moe/download.zip",
        resolveLatest = true,
        downloadSize = 8_388_608L,
        mirrorUrl = "https://huggingface.co/datasets/vprlol/screenlate-dictionaries/resolve/abc/mirrors/jiten/jiten-global.zip",
        mirrorIndexUrl = "https://huggingface.co/datasets/vprlol/screenlate-dictionaries/resolve/abc/mirrors/jiten/jiten-global-index.json",
        mirrorSha256 = "a".repeat(64),
        mirrorRevision = "Jiten 26-12-06",
        mirrorSize = 100L,
    )

    private fun unmirroredEntry() = CatalogEntry(
        id = "other",
        title = "Other",
        kind = DictionaryKind.TERM,
        sourceLanguage = "ja",
        targetLanguage = "en",
        downloadUrl = "https://example.org/other.zip",
        downloadSize = 1234L,
        sha256 = "b".repeat(64),
    )

    @Test
    fun `route planner follows original-first fallback and screenlate-only rules`() {
        val mirrored = mirroredEntry()

        val originalFirst = planDownloadRoutes(
            entry = mirrored,
            fallbackUrl = mirrored.downloadUrl,
            fallbackIndexUrl = mirrored.indexUrl,
            preference = DownloadSourcePreference.ORIGINAL_FIRST,
        )
        assertThat(originalFirst.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL, DownloadRouteKind.MIRROR).inOrder()
        assertThat(originalFirst[0].indexUrl).isEqualTo(mirrored.indexUrl)
        assertThat(originalFirst[1].indexUrl).isEqualTo(mirrored.mirrorIndexUrl)
        assertThat(originalFirst[1].strictMirrorHost).isTrue()

        val screenlateFirst = planDownloadRoutes(
            entry = mirrored,
            fallbackUrl = mirrored.downloadUrl,
            fallbackIndexUrl = mirrored.indexUrl,
            preference = DownloadSourcePreference.SCREENLATE_FIRST,
        )
        assertThat(screenlateFirst.map { it.kind }).containsExactly(DownloadRouteKind.MIRROR)
        assertThat(screenlateFirst[0].url).isEqualTo(mirrored.mirrorUrl)
        assertThat(screenlateFirst[0].expectedSha256).isEqualTo(mirrored.mirrorSha256)
        assertThat(screenlateFirst[0].expectedSize).isEqualTo(mirrored.mirrorSize)

        val unmirrored = unmirroredEntry()
        val fallbackOriginal = planDownloadRoutes(
            entry = unmirrored,
            fallbackUrl = unmirrored.downloadUrl,
            fallbackIndexUrl = null,
            preference = DownloadSourcePreference.SCREENLATE_FIRST,
        )
        assertThat(fallbackOriginal.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL)
        assertThat(fallbackOriginal[0].expectedSha256).isEqualTo(unmirrored.sha256)
        assertThat(fallbackOriginal[0].expectedSize).isEqualTo(unmirrored.downloadSize)

        val unverifiedDisplaySizeOnly = unmirrored.copy(sha256 = null, downloadSize = 1_048_576L)
        val unverifiedRoute = planDownloadRoutes(
            entry = unverifiedDisplaySizeOnly,
            fallbackUrl = unverifiedDisplaySizeOnly.downloadUrl,
            fallbackIndexUrl = null,
            preference = DownloadSourcePreference.ORIGINAL_FIRST,
        )
        assertThat(unverifiedRoute[0].expectedSha256).isNull()
        assertThat(unverifiedRoute[0].expectedSize).isNull()

        // Toggling preference overrides a stale preferredRoute on resume/retry when a catalog entry is present.
        val toggledToOriginal = planDownloadRoutes(
            entry = mirrored,
            fallbackUrl = mirrored.mirrorUrl!!,
            fallbackIndexUrl = mirrored.mirrorIndexUrl,
            preference = DownloadSourcePreference.ORIGINAL_FIRST,
            preferredRoute = DownloadRouteKind.MIRROR,
        )
        assertThat(toggledToOriginal.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL, DownloadRouteKind.MIRROR).inOrder()
        assertThat(toggledToOriginal[0].url).isEqualTo(mirrored.downloadUrl)
        assertThat(toggledToOriginal[0].indexUrl).isEqualTo(mirrored.indexUrl)

        val toggledToScreenlate = planDownloadRoutes(
            entry = mirrored,
            fallbackUrl = mirrored.downloadUrl,
            fallbackIndexUrl = mirrored.indexUrl,
            preference = DownloadSourcePreference.SCREENLATE_FIRST,
            preferredRoute = DownloadRouteKind.ORIGINAL,
        )
        assertThat(toggledToScreenlate.map { it.kind }).containsExactly(DownloadRouteKind.MIRROR)

        // Fresh installs leave expectedRevision null so an updated floating mirror index can install cleanly.
        assertThat(toggledToScreenlate[0].expectedRevision).isNull()
    }

    @Test
    fun `revision comparison prevents mirror downgrades and guards opaque revisions on mirrors`() {
        assertThat(RevisionOrder.isNewer("Jiten 26-12-10", "Jiten 26-12-06", opaqueAssumedNewer = false)).isFalse()
        assertThat(RevisionOrder.isNewer("Jiten 26-12-06", "Jiten 26-12-10", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("Jiten 26-12-06", "Jiten 26-12-06", opaqueAssumedNewer = true)).isFalse()
        assertThat(RevisionOrder.isNewer("2025.11.23", "2026-11-26", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("2026_12_06", "2026-12-07", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("2026-12-06", "2026-12-06.1", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("1.2", "1.2.1", opaqueAssumedNewer = false)).isTrue()
        assertThat(RevisionOrder.isNewer("1.2.1", "1.2", opaqueAssumedNewer = false)).isFalse()

        // Opaque revisions assume newer only on original upstream feeds, keeping installed copy on mirror feeds.
        assertThat(RevisionOrder.isNewer("build-alpha", "release-zeta", opaqueAssumedNewer = true)).isTrue()
        assertThat(RevisionOrder.isNewer("build-alpha", "release-zeta", opaqueAssumedNewer = false)).isFalse()
    }

    @Test
    fun `screenlate route policy allows HF CDN redirects and blocks off-mirror redirects before connecting`() {
        val hfAnchor = "https://huggingface.co/datasets/vprlol/screenlate-dictionaries/resolve/main/a.zip"
        assertThat(ScreenlateRoutePolicy.isAllowedMirrorUrl(hfAnchor, hfAnchor)).isTrue()
        assertThat(ScreenlateRoutePolicy.isAllowedMirrorUrl("https://cdn-lfs-us-1.hf.co/repos/a", hfAnchor)).isTrue()
        assertThat(ScreenlateRoutePolicy.isAllowedMirrorUrl("https://cas-bridge.xethub.hf.co/obj/a", hfAnchor)).isTrue()
        assertThat(ScreenlateRoutePolicy.isAllowedMirrorUrl("https://cdn-lfs-us-1.hf.co:8443/repos/a", hfAnchor)).isFalse()
        assertThat(ScreenlateRoutePolicy.isAllowedMirrorUrl("https://api.jiten.moe/api/frequency-list/download", hfAnchor)).isFalse()
        assertThat(ScreenlateRoutePolicy.isAllowedMirrorUrl("http://huggingface.co/insecure", hfAnchor)).isFalse()
        assertThat(ScreenlateRoutePolicy.isAllowedMirrorUrl("http://[::1]:8080/a", "http://[::1]:8080/b")).isTrue()

        // Find a closed port by starting and closing an ephemeral MockWebServer; redirect must fail with RouteViolationException, never ConnectException.
        val closedServer = MockWebServer()
        closedServer.start()
        val closedUrl = closedServer.url("/closed.zip").toString()
        closedServer.close()

        val mirrorUrl = mirrorServer.url("/mirrors/dict.zip").toString()
        mirrorServer.enqueue(MockResponse.Builder().code(302).addHeader("Location", closedUrl).build())
        mirrorServer.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/mirrors/final.zip").build())
        mirrorServer.enqueue(MockResponse.Builder().code(200).body("relative-ok").build())

        val strict = ScreenlateRoutePolicy.strictClient(OkHttpClient(), mirrorUrl)
        val out = File(directory, "out.zip")
        val state = File(directory, "out.zip.state")
        assertThrows(RouteViolationException::class.java) {
            runBlocking {
                ResumableDownload(strict).fetch(mirrorUrl, out, state, sourceKey = "MIRROR:$mirrorUrl", expectedSha256 = null, expectedSize = null) { _, _ -> }
            }
        }
        // Relative redirect on the same mirror host succeeds.
        runBlocking {
            ResumableDownload(strict).fetch(mirrorUrl, out, state, sourceKey = "MIRROR:$mirrorUrl", expectedSha256 = null, expectedSize = null) { _, _ -> }
        }
        assertThat(out.readText()).isEqualTo("relative-ok")

        // Moved index hopping off mirror via HTTP redirect throws RouteViolationException (never falls back to first index).
        val firstIndexUrl = mirrorServer.url("/mirrors/index1.json").toString()
        val movedIndexUrl = mirrorServer.url("/mirrors/index2.json").toString()
        mirrorServer.enqueue(
            MockResponse.Builder().code(200)
                .body("""{"revision":"1","indexUrl":"$movedIndexUrl","downloadUrl":"${mirrorServer.url("/mirrors/dict.zip")}"}""")
                .build(),
        )
        mirrorServer.enqueue(MockResponse.Builder().code(302).addHeader("Location", originServer.url("/origin/index2.json").toString()).build())
        assertThrows(RouteViolationException::class.java) {
            fetchRemoteIndex(OkHttpClient(), firstIndexUrl, strictMirrorHost = true)
        }
        assertThat(originServer.requestCount).isEqualTo(0)
    }

    @Test
    fun `toggling mirror-queued resolveLatest task to original drops mirror pinned hash from original route`() {
        val jiten = CatalogEntry(
            id = "jiten-global",
            title = "Jiten",
            kind = DictionaryKind.FREQUENCY,
            sourceLanguage = "ja",
            downloadUrl = "https://api.jiten.moe/api/frequency-list/download",
            indexUrl = "https://api.jiten.moe/api/frequency-list/index",
            resolveLatest = true,
            mirrorUrl = "https://huggingface.co/datasets/vprlol/screenlate-dictionaries/resolve/abc/jiten.zip",
            mirrorIndexUrl = "https://huggingface.co/datasets/vprlol/screenlate-dictionaries/resolve/abc/jiten-index.json",
            mirrorSha256 = "a".repeat(64),
            mirrorSize = 1234L,
        )
        val routes = planDownloadRoutes(
            entry = jiten,
            fallbackUrl = jiten.mirrorUrl!!,
            fallbackIndexUrl = jiten.mirrorIndexUrl,
            preference = DownloadSourcePreference.ORIGINAL_FIRST,
            pinnedSha256 = jiten.mirrorSha256,
            pinnedSize = jiten.mirrorSize,
            preferredRoute = DownloadRouteKind.MIRROR,
        )
        assertThat(routes.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL, DownloadRouteKind.MIRROR).inOrder()
        assertThat(routes[0].url).isEqualTo(jiten.downloadUrl)
        assertThat(routes[0].indexUrl).isEqualTo(jiten.indexUrl)
        assertThat(routes[0].expectedSha256).isNull()
        assertThat(routes[0].expectedSize).isNull()
        assertThat(routes[1].expectedSha256).isEqualTo(jiten.mirrorSha256)
        assertThat(routes[1].expectedSize).isEqualTo(jiten.mirrorSize)
    }

    @Test
    fun `resumed mirror task with newer resolved mirror urls restores original urls on toggle`() {
        val entry = mirroredEntry()
        val routes = planDownloadRoutes(
            entry = entry,
            fallbackUrl = "https://cdn-lfs-us-1.hf.co/repos/newer-jiten.zip",
            fallbackIndexUrl = "https://huggingface.co/datasets/vprlol/screenlate-dictionaries/resolve/other/jiten-index.json",
            preference = DownloadSourcePreference.ORIGINAL_FIRST,
            preferredRoute = DownloadRouteKind.MIRROR,
        )
        assertThat(routes.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL, DownloadRouteKind.MIRROR).inOrder()
        assertThat(routes[0].url).isEqualTo(entry.downloadUrl)
        assertThat(routes[0].indexUrl).isEqualTo(entry.indexUrl)
    }

    @Test
    fun `locked route keeps update on original or mirror regardless of preference toggle`() {
        val entry = mirroredEntry()
        val lockedOriginal = planDownloadRoutes(
            entry = entry,
            fallbackUrl = entry.downloadUrl,
            fallbackIndexUrl = entry.indexUrl,
            preference = DownloadSourcePreference.SCREENLATE_FIRST,
            preferredRoute = DownloadRouteKind.ORIGINAL,
            lockRoute = true,
        )
        assertThat(lockedOriginal.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL)
        assertThat(lockedOriginal[0].indexUrl).isEqualTo(entry.indexUrl)

        val lockedMirror = planDownloadRoutes(
            entry = entry,
            fallbackUrl = entry.mirrorUrl!!,
            fallbackIndexUrl = entry.mirrorIndexUrl,
            preference = DownloadSourcePreference.ORIGINAL_FIRST,
            preferredRoute = DownloadRouteKind.MIRROR,
            lockRoute = true,
        )
        assertThat(lockedMirror.map { it.kind }).containsExactly(DownloadRouteKind.MIRROR)
        assertThat(lockedMirror[0].indexUrl).isEqualTo(entry.mirrorIndexUrl)

        // Removing the mirror from the catalog stops locked mirror updates instead of falling back to the original URL.
        val mirrorRemoved = unmirroredEntry()
        assertThat(
            planDownloadRoutes(
                entry = mirrorRemoved,
                fallbackUrl = mirrorRemoved.downloadUrl,
                fallbackIndexUrl = mirrorRemoved.indexUrl,
                preference = DownloadSourcePreference.ORIGINAL_FIRST,
                preferredRoute = DownloadRouteKind.MIRROR,
                lockRoute = true,
            ),
        ).isEmpty()

        // Unlocked resumed downloads use the original route rather than labeling the original URL as MIRROR.
        val unlockedFallback = planDownloadRoutes(
            entry = mirrorRemoved,
            fallbackUrl = mirrorRemoved.downloadUrl,
            fallbackIndexUrl = mirrorRemoved.indexUrl,
            preference = DownloadSourcePreference.SCREENLATE_FIRST,
            preferredRoute = DownloadRouteKind.MIRROR,
            lockRoute = false,
        )
        assertThat(unlockedFallback.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL)
        assertThat(unlockedFallback[0].url).isEqualTo(mirrorRemoved.downloadUrl)
    }

    @Test
    fun `worker route planning locks replacement tasks to existing route while letting fresh installs follow toggles`() {
        val entry = mirroredEntry()
        val resumedReplacement = workDataOf(
            DictionaryImportWorker.KEY_URL to entry.downloadUrl,
            DictionaryImportWorker.KEY_INDEX_URL to entry.indexUrl,
            DictionaryImportWorker.KEY_REPLACE_ID to 7L,
        )
        val mirrorRoutes = planRoutesForTask(
            inputData = resumedReplacement,
            entry = entry,
            existingRoute = DownloadRouteKind.MIRROR,
            preference = DownloadSourcePreference.ORIGINAL_FIRST,
        )
        assertThat(mirrorRoutes.map { it.kind }).containsExactly(DownloadRouteKind.MIRROR)

        val originalRoutes = planRoutesForTask(
            inputData = resumedReplacement,
            entry = entry,
            existingRoute = DownloadRouteKind.ORIGINAL,
            preference = DownloadSourcePreference.SCREENLATE_FIRST,
        )
        assertThat(originalRoutes.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL)

        val freshResumed = workDataOf(
            DictionaryImportWorker.KEY_URL to entry.mirrorUrl,
            DictionaryImportWorker.KEY_INDEX_URL to entry.mirrorIndexUrl,
            DictionaryImportWorker.KEY_ROUTE to DownloadRouteKind.MIRROR.name,
        )
        val freshAfterToggle = planRoutesForTask(
            inputData = freshResumed,
            entry = entry,
            existingRoute = null,
            preference = DownloadSourcePreference.ORIGINAL_FIRST,
        )
        assertThat(freshAfterToggle.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL, DownloadRouteKind.MIRROR).inOrder()
    }

    @Test
    fun `repair mode unlocks route fallback when existing mirror was removed`() {
        val removedMirror = unmirroredEntry()
        val repairInput = workDataOf(
            DictionaryImportWorker.KEY_URL to removedMirror.downloadUrl,
            DictionaryImportWorker.KEY_INDEX_URL to removedMirror.indexUrl,
            DictionaryImportWorker.KEY_REPLACE_ID to 1L,
            DictionaryImportWorker.KEY_ALLOW_ROUTE_FALLBACK to true,
        )
        val routes = planRoutesForTask(
            inputData = repairInput,
            entry = removedMirror,
            existingRoute = DownloadRouteKind.MIRROR,
            preference = DownloadSourcePreference.ORIGINAL_FIRST,
        )
        assertThat(routes.map { it.kind }).containsExactly(DownloadRouteKind.ORIGINAL)
        assertThat(routes[0].url).isEqualTo(removedMirror.downloadUrl)
    }

    @Test
    fun `resume keys preserve route, expected sha256, expected size and repair fallback flag`() {
        assertThat(DictionaryImports.RESUME_KEYS).containsAtLeast(
            DictionaryImportWorker.KEY_ROUTE,
            DictionaryImportWorker.KEY_EXPECTED_SHA256,
            DictionaryImportWorker.KEY_EXPECTED_SIZE,
            DictionaryImportWorker.KEY_ALLOW_ROUTE_FALLBACK,
        )
    }
}
