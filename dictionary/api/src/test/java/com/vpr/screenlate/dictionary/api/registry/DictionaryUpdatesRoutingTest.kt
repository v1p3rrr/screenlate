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
}
