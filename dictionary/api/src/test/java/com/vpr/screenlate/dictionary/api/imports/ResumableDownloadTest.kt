package com.vpr.screenlate.dictionary.api.imports

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class ResumableDownloadTest {
    private val server = MockWebServer()
    private val directory: File = Files.createTempDirectory("download").toFile()
    private val file = File(directory, "a.zip")
    private val state = File(directory, "a.zip.state")
    private val download = ResumableDownload(OkHttpClient())
    private val progress = mutableListOf<Pair<Long, Long>>()

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
        directory.deleteRecursively()
    }

    private val url get() = server.url("/dict.zip").toString()

    private fun fetch() = runBlocking { download.fetch(url, file, state) { copied, total -> progress += copied to total } }

    private fun ok(body: String, etag: String? = "\"v1\"") =
        MockResponse.Builder().code(200).body(body).apply { if (etag != null) addHeader("ETag", etag) }.build()

    @Test
    fun `a fresh download is written and remembered as finished`() {
        server.enqueue(ok("0123456789"))

        fetch()

        assertThat(file.readText()).isEqualTo("0123456789")
        assertThat(ResumableDownload.isComplete(file, state)).isTrue()
        assertThat(progress.last()).isEqualTo(10L to 10L)
        // A run after the app died during the import does not download it again.
        fetch()
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `a partial file continues with a range request`() {
        file.writeText("01234")
        state.writeText("\"v1\"")
        server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 5-9/10").body("56789").build())

        fetch()

        val request = server.takeRequest()
        assertThat(request.headers["Range"]).isEqualTo("bytes=5-")
        assertThat(request.headers["If-Range"]).isEqualTo("\"v1\"")
        assertThat(file.readText()).isEqualTo("0123456789")
        assertThat(progress.first()).isEqualTo(5L to 10L)
        assertThat(ResumableDownload.isComplete(file, state)).isTrue()
    }

    @Test
    fun `a changed file on the server starts over`() {
        file.writeText("old")
        state.writeText("\"v1\"")
        // If-Range did not match: the whole new file comes back.
        server.enqueue(ok("new file", etag = "\"v2\""))

        fetch()

        assertThat(file.readText()).isEqualTo("new file")
        assertThat(state.readLines().first()).isEqualTo("\"v2\"")
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `a range past the end starts over with a plain request`() {
        file.writeText("0123456789")
        state.writeText("\"v1\"")
        server.enqueue(MockResponse.Builder().code(416).build())
        server.enqueue(ok("short"))

        fetch()

        server.takeRequest()
        assertThat(server.takeRequest().headers["Range"]).isNull()
        assertThat(file.readText()).isEqualTo("short")
    }

    @Test
    fun `without a validator a partial file starts over`() {
        file.writeText("01234")
        server.enqueue(ok("0123456789", etag = null))

        fetch()

        assertThat(server.takeRequest().headers["Range"]).isNull()
        assertThat(file.readText()).isEqualTo("0123456789")
    }

    @Test
    fun `a weak ETag is not used, Last-Modified is`() {
        server.enqueue(
            MockResponse.Builder().code(200).addHeader("ETag", "W/\"weak\"")
                .addHeader("Last-Modified", "Tue, 14 Oct 2026 10:00:00 GMT").body("abc").build(),
        )

        fetch()

        assertThat(state.readLines().first()).isEqualTo("Tue, 14 Oct 2026 10:00:00 GMT")
    }

    @Test
    fun `a download that breaks off keeps what arrived for the next try`() {
        server.enqueue(
            MockResponse.Builder().code(200).addHeader("ETag", "\"v1\"").body("0123456789")
                .onResponseBody(SocketEffect.ShutdownConnection).build(),
        )

        assertThrows(IOException::class.java) { fetch() }

        assertThat(ResumableDownload.isComplete(file, state)).isFalse()
        assertThat(state.readLines().first()).isEqualTo("\"v1\"")
    }

    @Test
    fun `client errors are final, server errors are not`() {
        server.enqueue(MockResponse.Builder().code(404).build())
        val notFound = assertThrows(ResumableDownload.FinalStatusException::class.java) { fetch() }
        assertThat(notFound.code).isEqualTo(404)

        server.enqueue(MockResponse.Builder().code(503).build())
        val unavailable = assertThrows(IOException::class.java) { fetch() }
        assertThat(unavailable).isNotInstanceOf(ResumableDownload.FinalStatusException::class.java)

        server.enqueue(MockResponse.Builder().code(429).build())
        assertThat(assertThrows(IOException::class.java) { fetch() })
            .isNotInstanceOf(ResumableDownload.FinalStatusException::class.java)
    }

    @Test
    fun `content ranges are read`() {
        assertThat(ResumableDownload.contentRangeStart("bytes 100-199/200")).isEqualTo(100L)
        assertThat(ResumableDownload.contentRangeTotal("bytes 100-199/200")).isEqualTo(200L)
        assertThat(ResumableDownload.contentRangeTotal("bytes 100-199/*")).isNull()
        assertThat(ResumableDownload.contentRangeStart(null)).isNull()
    }

    @Test
    fun `source key change deletes partial and mismatched resumed checksum forces fresh transfer`() {
        val full = "0123456789"
        val fullSha = java.security.MessageDigest.getInstance("SHA-256")
            .digest(full.toByteArray()).joinToString("") { "%02x".format(it) }

        // 1. Source change with unknown checksum discards partial and fetches cleanly from 0.
        file.writeText("01234")
        state.writeText("\"v1\"\n\nORIGINAL:https://old.example/a.zip\n")
        server.enqueue(ok(full))
        runBlocking {
            download.fetch(url, file, state, sourceKey = "MIRROR:$url", expectedSha256 = fullSha, expectedSize = 10L) { _, _ -> }
        }
        assertThat(server.takeRequest().headers["Range"]).isNull()
        assertThat(file.readText()).isEqualTo(full)

        // 2. Partial file with matching verified sha256 keeps bytes and resumes via Range across source switch.
        val server2 = MockWebServer()
        server2.start()
        try {
            val file2 = File(directory, "b.zip").apply { writeText("01234") }
            val state2 = File(directory, "b.zip.state").apply {
                writeText("\"v1\"\n\nORIGINAL:https://old.example/b.zip\n$fullSha")
            }
            server2.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 5-9/10").body("56789").build())
            val mirrorUrl = server2.url("/mirror/b.zip").toString()
            runBlocking {
                download.fetch(mirrorUrl, file2, state2, sourceKey = "MIRROR:$mirrorUrl", expectedSha256 = fullSha, expectedSize = 10L) { _, _ -> }
            }
            assertThat(server2.takeRequest().headers["Range"]).isEqualTo("bytes=5-")
            assertThat(file2.readText()).isEqualTo(full)
        } finally {
            server2.close()
        }

        // 3. Resumed file that fails checksum deletes corrupt partial and re-downloads fresh.
        val file3 = File(directory, "c.zip").apply { writeText("XXXXX") }
        val state3 = File(directory, "c.zip.state").apply { writeText("\"v1\"\n\nMIRROR:$url\n$fullSha") }
        server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 5-9/10").body("56789").build())
        server.enqueue(ok(full))
        runBlocking {
            download.fetch(url, file3, state3, sourceKey = "MIRROR:$url", expectedSha256 = fullSha, expectedSize = 10L) { _, _ -> }
        }
        assertThat(server.takeRequest().headers["Range"]).isEqualTo("bytes=5-")
        assertThat(server.takeRequest().headers["Range"]).isNull()
        assertThat(file3.readText()).isEqualTo(full)

        // 4. Legacy 1-line sidecar transitioning onto a mirror restarts cleanly from byte 0.
        val file4 = File(directory, "d.zip").apply { writeText("01234") }
        val state4 = File(directory, "d.zip.state").apply { writeText("\"legacy-v1\"\n") }
        server.enqueue(ok(full))
        runBlocking {
            download.fetch(url, file4, state4, sourceKey = "MIRROR:$url", expectedSha256 = fullSha, expectedSize = 10L) { _, _ -> }
        }
        assertThat(server.takeRequest().headers["Range"]).isNull()
        assertThat(file4.readText()).isEqualTo(full)

        // 5. Cross-source resume with mixed-case SHA-256 omits Server A's If-Range validator and records Server B's validator + sourceKey.
        val serverB = MockWebServer()
        serverB.start()
        try {
            val file5 = File(directory, "e.zip").apply { writeText("01234") }
            val state5 = File(directory, "e.zip.state").apply {
                writeText("\"server-a-etag\"\n\nORIGINAL:https://a.example/e.zip\n${fullSha.uppercase()}")
            }
            serverB.enqueue(
                MockResponse.Builder()
                    .code(206)
                    .addHeader("Content-Range", "bytes 5-9/10")
                    .addHeader("ETag", "\"server-b-etag\"")
                    .body("56789")
                    .build(),
            )
            val urlB = serverB.url("/mirror/e.zip").toString()
            runBlocking {
                download.fetch(urlB, file5, state5, sourceKey = "MIRROR:$urlB", expectedSha256 = fullSha.lowercase(), expectedSize = 10L) { _, _ -> }
            }
            val reqB = serverB.takeRequest()
            assertThat(reqB.headers["Range"]).isEqualTo("bytes=5-")
            assertThat(reqB.headers["If-Range"]).isNull()
            assertThat(file5.readText()).isEqualTo(full)
            assertThat(state5.readLines()).containsExactly("\"server-b-etag\"", "complete", "MIRROR:$urlB", fullSha.lowercase()).inOrder()
        } finally {
            serverB.close()
        }
    }

    @Test
    fun `ENOSPC during stream deletes partial files and throws NotEnoughSpaceException`() {
        server.enqueue(ok("0123456789".repeat(100)))
        val out = File(directory, "enospc.zip")
        val sidecar = File(directory, "enospc.zip.state")
        val failingOutput = object : java.io.OutputStream() {
            override fun write(b: Int) {
                throw IOException("write failed: ENOSPC (No space left on device)")
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                throw IOException("write failed: ENOSPC (No space left on device)")
            }
        }

        assertThrows(NotEnoughSpaceException::class.java) {
            runBlocking {
                download.fetch(
                    url = url,
                    file = out,
                    sidecar = sidecar,
                    sourceKey = url,
                    expectedSha256 = null,
                    expectedSize = null,
                    openOutput = { _, _ -> failingOutput },
                ) { _, _ -> }
            }
        }
        assertThat(out.exists()).isFalse()
        assertThat(sidecar.exists()).isFalse()
    }

    @Test
    fun `flipping offline mode mid-download throws OfflineModeException immediately`() {
        val payload = ByteArray(128 * 1024) { 0x41 }
        server.enqueue(MockResponse.Builder().code(200).body(okio.Buffer().write(payload)).build())
        var offline = false
        var chunks = 0

        assertThrows(com.vpr.screenlate.core.common.network.OfflineModeException::class.java) {
            runBlocking {
                download.fetch(
                    url = url,
                    file = file,
                    sidecar = state,
                    isOffline = { offline },
                ) { copied, _ ->
                    if (copied > 0) {
                        chunks++
                        offline = true
                    }
                }
            }
        }
        assertThat(chunks).isEqualTo(1)
    }

    @Test
    fun `failed restart keeps the validator of the untouched partial file`() {
        file.writeText("old partial")
        state.writeText("old-etag")
        server.enqueue(MockResponse.Builder().code(200).addHeader("ETag", "new-etag").body("new full").build())
        assertThrows(IOException::class.java) {
            runBlocking {
                download.fetch(
                    url = url, file = file, sidecar = state, sourceKey = url,
                    expectedSha256 = null, expectedSize = null,
                    openOutput = { _, _ -> throw IOException("Opening the output failed") },
                ) { _, _ -> }
            }
        }
        assertThat(file.readText()).isEqualTo("old partial")
        assertThat(state.readText()).isEqualTo("old-etag")
    }

    @Test
    fun `offline mode opens no request and preserves partial files`() {
        server.enqueue(ok("unused"))
        file.writeText("part")
        state.writeText("validator")
        assertThrows(com.vpr.screenlate.core.common.network.OfflineModeException::class.java) {
            runBlocking { download.fetch(url, file, state, isOffline = { true }) { _, _ -> } }
        }
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(file.readText()).isEqualTo("part")
        assertThat(state.readText()).isEqualTo("validator")
    }

    @Test
    fun `captive portal HTML response throws IOException instead of saving HTML as archive`() {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/html; charset=utf-8")
                .body("<html><body>Captive portal login</body></html>")
                .build(),
        )
        val error = assertThrows(IOException::class.java) { fetch() }
        assertThat(error.message).contains("HTML")
        assertThat(file.exists()).isFalse()
    }
}
