package com.vpr.screenlate.dictionary.api.registry

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.settings.DownloadSourcePreference
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.imports.DownloadRouteKind
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test

class DictionaryUpdatesRoutingTest {
    private val origin = MockWebServer()
    private val mirror = MockWebServer()
    private val client = OkHttpClient()

    @Before
    fun setUp() {
        origin.start()
        mirror.start()
    }

    @After
    fun tearDown() {
        origin.close()
        mirror.close()
    }

    private fun installed(revision: String) = DictionaryEntity(
        id = 1L,
        title = "Jiten",
        revision = revision,
        kind = DictionaryKind.FREQUENCY,
        sourceLanguage = "ja",
        targetLanguage = null,
        frequencyMode = "rank-based",
        enabled = true,
        priority = 1,
        directory = "jiten",
        termCount = 0,
        frequencyCount = 1,
        pitchCount = 0,
        kanjiCount = 0,
        mediaCount = 0,
        isUpdatable = true,
        indexUrl = origin.url("/index.json").toString(),
        downloadUrl = origin.url("/jiten.zip").toString(),
        author = null,
        url = null,
        description = null,
        attribution = null,
        bundled = false,
        importedAt = 0L,
    )

    private fun entry() = CatalogEntry(
        id = "jiten-global",
        title = "Jiten",
        installedTitle = "Jiten",
        kind = DictionaryKind.FREQUENCY,
        sourceLanguage = "ja",
        indexUrl = origin.url("/index.json").toString(),
        downloadUrl = origin.url("/jiten.zip").toString(),
        resolveLatest = true,
        downloadSize = 100L,
        mirrorUrl = mirror.url("/mirrors/jiten.zip").toString(),
        mirrorIndexUrl = mirror.url("/mirrors/index.json").toString(),
        mirrorSha256 = "c".repeat(64),
        mirrorRevision = "Jiten 26-12-06",
        mirrorSize = 200L,
    )

    @Test
    fun `original-first uses origin on success and does not probe mirror unnecessarily`() = runBlocking {
        origin.enqueue(
            MockResponse.Builder().code(200).body(
                """{"revision":"Jiten 26-12-10","downloadUrl":"${origin.url("/new.zip")}"}""",
            ).build(),
        )

        val updates = RoutedUpdateChecker.checkAll(
            listOf(installed("Jiten 26-12-06")),
            listOf(entry()),
            client,
            DownloadSourcePreference.ORIGINAL_FIRST,
        )

        assertThat(updates).hasSize(1)
        assertThat(updates[0].route).isEqualTo(DownloadRouteKind.ORIGINAL)
        assertThat(updates[0].revision).isEqualTo("Jiten 26-12-10")
        assertThat(mirror.requestCount).isEqualTo(0)
    }

    @Test
    fun `original-first falls back to mirror when original index returns error`() = runBlocking {
        origin.enqueue(MockResponse.Builder().code(503).build())
        mirror.enqueue(
            MockResponse.Builder().code(200).body(
                """{"revision":"Jiten 26-12-06","downloadUrl":"${mirror.url("/mirrors/jiten.zip")}"}""",
            ).build(),
        )

        val updates = RoutedUpdateChecker.checkAll(
            listOf(installed("Jiten 26-12-01")),
            listOf(entry()),
            client,
            DownloadSourcePreference.ORIGINAL_FIRST,
        )

        assertThat(updates).hasSize(1)
        assertThat(updates[0].route).isEqualTo(DownloadRouteKind.MIRROR)
        assertThat(updates[0].expectedSha256).isEqualTo("c".repeat(64))
        assertThat(updates[0].expectedSize).isEqualTo(200L)
    }

    @Test
    fun `screenlate-first ignores origin and does not downgrade when mirror has earlier release`() = runBlocking {
        mirror.enqueue(
            MockResponse.Builder().code(200).body(
                """{"revision":"Jiten 26-12-06","downloadUrl":"${mirror.url("/mirrors/jiten.zip")}"}""",
            ).build(),
        )

        val updates = RoutedUpdateChecker.checkAll(
            listOf(installed("Jiten 26-12-10")),
            listOf(entry()),
            client,
            DownloadSourcePreference.SCREENLATE_FIRST,
        )

        assertThat(updates).isEmpty()
        assertThat(origin.requestCount).isEqualTo(0)
    }

    @Test
    fun `screenlate-first rejects mirror index pointing off mirror host`() = runBlocking {
        mirror.enqueue(
            MockResponse.Builder().code(200).body(
                """{"revision":"Jiten 26-12-10","downloadUrl":"${origin.url("/evil.zip")}"}""",
            ).build(),
        )

        val updates = RoutedUpdateChecker.checkAll(
            listOf(installed("Jiten 26-12-01")),
            listOf(entry()),
            client,
            DownloadSourcePreference.SCREENLATE_FIRST,
        )

        assertThat(updates).isEmpty()
        assertThat(origin.requestCount).isEqualTo(0)
    }

    @Test
    fun `screenlate-first rejects moved mirror index pointing or redirecting off mirror`() = runBlocking {
        // (a) moved indexUrl points off mirror host directly
        mirror.enqueue(
            MockResponse.Builder().code(200).body(
                """{"revision":"Jiten 26-12-10","indexUrl":"${origin.url("/index.json")}","downloadUrl":"${mirror.url("/mirrors/jiten.zip")}"}""",
            ).build(),
        )
        assertThat(
            RoutedUpdateChecker.checkAll(
                listOf(installed("Jiten 26-12-01")),
                listOf(entry()),
                client,
                DownloadSourcePreference.SCREENLATE_FIRST,
            ),
        ).isEmpty()
        assertThat(origin.requestCount).isEqualTo(0)

        // (b) moved indexUrl stays on mirror host but HTTP-302 redirects off mirror
        mirror.enqueue(
            MockResponse.Builder().code(200).body(
                """{"revision":"Jiten 26-12-06","indexUrl":"${mirror.url("/mirrors/moved.json")}","downloadUrl":"${mirror.url("/mirrors/jiten.zip")}"}""",
            ).build(),
        )
        mirror.enqueue(MockResponse.Builder().code(302).addHeader("Location", origin.url("/index.json").toString()).build())
        assertThat(
            RoutedUpdateChecker.checkAll(
                listOf(installed("Jiten 26-12-01")),
                listOf(entry()),
                client,
                DownloadSourcePreference.SCREENLATE_FIRST,
            ),
        ).isEmpty()
        assertThat(origin.requestCount).isEqualTo(0)
    }

    @Test
    fun `checkMirror without mirrorSize and sha256 leaves expectedSize null`() = runBlocking {
        val unverifiedMirrorOnly = CatalogEntry(
            id = "kanjium-like",
            title = "Kanjium-like",
            installedTitle = "Kanjium-like",
            kind = DictionaryKind.PITCH,
            sourceLanguage = "ja",
            indexUrl = origin.url("/kanjium-index.json").toString(),
            downloadUrl = origin.url("/kanjium.zip").toString(),
            downloadSize = 1_048_576L,
            sha256 = null,
            mirrorUrl = mirror.url("/mirrors/kanjium.zip").toString(),
            mirrorRevision = "2",
            mirrorSize = 0L,
            mirrorSha256 = null,
        )
        val outdatedEntity = installed("1").copy(
            title = "Kanjium-like",
            kind = DictionaryKind.PITCH,
            isUpdatable = false,
            indexUrl = null,
            downloadUrl = origin.url("/kanjium.zip").toString(),
        )

        val updates = RoutedUpdateChecker.checkAll(
            listOf(outdatedEntity),
            listOf(unverifiedMirrorOnly),
            client,
            DownloadSourcePreference.SCREENLATE_FIRST,
        )
        assertThat(updates).hasSize(1)
        assertThat(updates[0].expectedSha256).isNull()
        assertThat(updates[0].expectedSize).isNull()
    }

    @Test
    fun `pinned catalog entry without indexUrl checks against catalog revision without network probes`() = runBlocking {
        val sha = "b".repeat(64)
        val bkrs = CatalogEntry(
            id = "bkrs-zh-ru",
            title = "BKRS (zh–ru)",
            installedTitle = "BKRS",
            kind = DictionaryKind.TERM,
            sourceLanguage = "zh",
            targetLanguage = "ru",
            downloadUrl = origin.url("/bkrs.zip").toString(),
            downloadSize = 68_788_355L,
            sha256 = sha,
            revision = "2026-12-07",
        )
        val installedOld = installed("2026-05-01").copy(
            title = "BKRS",
            kind = DictionaryKind.TERM,
            sourceLanguage = "zh",
            targetLanguage = "ru",
            isUpdatable = false,
            indexUrl = null,
            downloadUrl = bkrs.downloadUrl,
        )

        val updates = RoutedUpdateChecker.checkAll(
            listOf(installedOld),
            listOf(bkrs),
            client,
            DownloadSourcePreference.ORIGINAL_FIRST,
        )
        assertThat(updates).hasSize(1)
        assertThat(updates[0].route).isEqualTo(DownloadRouteKind.ORIGINAL)
        assertThat(updates[0].revision).isEqualTo("2026-12-07")
        assertThat(updates[0].indexUrl).isNull()
        assertThat(updates[0].expectedSha256).isEqualTo(sha)
        assertThat(updates[0].expectedSize).isEqualTo(68_788_355L)
        assertThat(origin.requestCount).isEqualTo(0)
        assertThat(mirror.requestCount).isEqualTo(0)

        // Matching Screenlate-first still falls back to origin when the pinned entry has no mirror.
        val screenlateUpdates = RoutedUpdateChecker.checkAll(
            listOf(installedOld),
            listOf(bkrs),
            client,
            DownloadSourcePreference.SCREENLATE_FIRST,
        )
        assertThat(screenlateUpdates).hasSize(1)
        assertThat(screenlateUpdates[0].route).isEqualTo(DownloadRouteKind.ORIGINAL)

        // Equal or newer local revision does not offer an update or downgrade.
        assertThat(
            RoutedUpdateChecker.checkAll(
                listOf(installedOld.copy(revision = "2026-12-07"), installedOld.copy(id = 2L, revision = "2026-12-20")),
                listOf(bkrs),
                client,
                DownloadSourcePreference.ORIGINAL_FIRST,
            ),
        ).isEmpty()
    }

    @Test
    fun `mirrored entries without indexUrl do not trigger unique pinned catalog updates`() = runBlocking {
        val base = CatalogEntry(
            id = "mirrored-dict",
            title = "Mirrored",
            installedTitle = "Mirrored",
            kind = DictionaryKind.TERM,
            sourceLanguage = "zh",
            targetLanguage = "ru",
            downloadUrl = origin.url("/mirrored.zip").toString(),
            downloadSize = 500L,
            sha256 = "a".repeat(64),
            revision = "2026-12-07",
            mirrorUrl = mirror.url("/mirrors/mirrored.zip").toString(),
            mirrorSha256 = "d".repeat(64),
            mirrorRevision = "2026-12-07",
            mirrorSize = 600L,
        )
        val installedMid = installed("2026-12-05").copy(
            title = "Mirrored",
            kind = DictionaryKind.TERM,
            sourceLanguage = "zh",
            targetLanguage = "ru",
            isUpdatable = false,
            indexUrl = null,
            downloadUrl = base.downloadUrl,
        )

        assertThat(
            RoutedUpdateChecker.checkAll(
                listOf(installedMid),
                listOf(base),
                client,
                DownloadSourcePreference.ORIGINAL_FIRST,
            ),
        ).isEmpty()
        assertThat(
            RoutedUpdateChecker.checkAll(
                listOf(installedMid),
                listOf(base),
                client,
                DownloadSourcePreference.SCREENLATE_FIRST,
            ),
        ).isEmpty()
    }

    @Test
    fun `dictionary installed from original always checks original regardless of source preference`() = runBlocking {
        origin.enqueue(
            MockResponse.Builder().code(200).body(
                """{"revision":"Jiten 26-12-10","downloadUrl":"${origin.url("/new.zip")}"}""",
            ).build(),
        )

        val updates = RoutedUpdateChecker.checkAll(
            listOf(installed("Jiten 26-12-06").copy(installRoute = DownloadRouteKind.ORIGINAL)),
            listOf(entry()),
            client,
            DownloadSourcePreference.SCREENLATE_FIRST,
        )

        assertThat(updates).hasSize(1)
        assertThat(updates[0].route).isEqualTo(DownloadRouteKind.ORIGINAL)
        assertThat(updates[0].revision).isEqualTo("Jiten 26-12-10")
        assertThat(mirror.requestCount).isEqualTo(0)

        // Original failure does not fall back to mirror when installed from original.
        origin.enqueue(MockResponse.Builder().code(503).build())
        val noFallback = RoutedUpdateChecker.checkAll(
            listOf(installed("Jiten 26-12-01").copy(installRoute = DownloadRouteKind.ORIGINAL)),
            listOf(entry()),
            client,
            DownloadSourcePreference.ORIGINAL_FIRST,
        )
        assertThat(noFallback).isEmpty()
        assertThat(mirror.requestCount).isEqualTo(0)
    }

    @Test
    fun `dictionary installed from mirror stays pinned to mirror regardless of source preference`() = runBlocking {
        mirror.enqueue(
            MockResponse.Builder().code(200).body(
                """{"revision":"Jiten 26-12-06","downloadUrl":"${mirror.url("/mirrors/jiten.zip")}"}""",
            ).build(),
        )

        val mirrorUpdate = RoutedUpdateChecker.checkAll(
            listOf(installed("Jiten 26-12-01").copy(installRoute = DownloadRouteKind.MIRROR)),
            listOf(entry()),
            client,
            DownloadSourcePreference.ORIGINAL_FIRST,
        )

        assertThat(mirrorUpdate).hasSize(1)
        assertThat(mirrorUpdate[0].route).isEqualTo(DownloadRouteKind.MIRROR)
        assertThat(mirrorUpdate[0].expectedSha256).isEqualTo("c".repeat(64))
        assertThat(origin.requestCount).isEqualTo(0)

        // Mirror still does not downgrade if mirror lags behind installed copy.
        mirror.enqueue(
            MockResponse.Builder().code(200).body(
                """{"revision":"Jiten 26-12-06","downloadUrl":"${mirror.url("/mirrors/jiten.zip")}"}""",
            ).build(),
        )
        val noDowngrade = RoutedUpdateChecker.checkAll(
            listOf(installed("Jiten 26-12-10").copy(installRoute = DownloadRouteKind.MIRROR)),
            listOf(entry()),
            client,
            DownloadSourcePreference.ORIGINAL_FIRST,
        )
        assertThat(noDowngrade).isEmpty()
        assertThat(origin.requestCount).isEqualTo(0)

        // If the mirror entry disappears from the catalog, a mirror-installed copy does not jump to origin.
        val withoutMirror = entry().copy(mirrorUrl = null, mirrorIndexUrl = null)
        assertThat(
            RoutedUpdateChecker.checkAll(
                listOf(installed("Jiten 26-12-01").copy(installRoute = DownloadRouteKind.MIRROR)),
                listOf(withoutMirror),
                client,
                DownloadSourcePreference.ORIGINAL_FIRST,
            ),
        ).isEmpty()
        assertThat(origin.requestCount).isEqualTo(0)

        // Even if the entry becomes a pinned original build later, a mirror-installed copy never switches to origin.
        val becamePinnedOriginal = CatalogEntry(
            id = "jiten-global",
            title = "Jiten",
            installedTitle = "Jiten",
            kind = DictionaryKind.FREQUENCY,
            sourceLanguage = "ja",
            downloadUrl = origin.url("/jiten.zip").toString(),
            downloadSize = 100L,
            sha256 = "b".repeat(64),
            revision = "Jiten 26-12-12",
        )
        assertThat(
            RoutedUpdateChecker.checkAll(
                listOf(installed("Jiten 26-12-01").copy(isUpdatable = false, indexUrl = null, installRoute = DownloadRouteKind.MIRROR)),
                listOf(becamePinnedOriginal),
                client,
                DownloadSourcePreference.ORIGINAL_FIRST,
            ),
        ).isEmpty()
        assertThat(origin.requestCount).isEqualTo(0)
    }
}
