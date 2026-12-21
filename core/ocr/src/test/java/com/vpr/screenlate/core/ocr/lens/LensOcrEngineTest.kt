package com.vpr.screenlate.core.ocr.lens

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import java.io.IOException
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class LensOcrEngineTest {
    private lateinit var server: MockWebServer
    private lateinit var engine: LensOcrEngine

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        val base = server.url("/").toString()
        engine = LensOcrEngine(
            client = OkHttpClient(),
            endpointUrl = "${base}v1/crupload",
            hostUrl = base,
            clock = { 0L },
        )
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `empty 200 response throws IOException`() = runTest {
        server.enqueue(MockResponse(code = 200, body = ""))
        val error = assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking {
                engine.sendEncoded(byteArrayOf(1, 2, 3), 100, 100, Language.JAPANESE)
            }
        }
        assertThat(error.message).contains("empty")
    }

    @Test
    fun `captive portal html 200 response throws IOException`() = runTest {
        server.enqueue(
            MockResponse(
                code = 200,
                headers = headersOf("Content-Type", "text/html; charset=utf-8"),
                body = "<html><body>Sign in to Wi-Fi</body></html>",
            ),
        )
        val error = assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking {
                engine.sendEncoded(byteArrayOf(1, 2, 3), 100, 100, Language.JAPANESE)
            }
        }
        assertThat(error.message).contains("HTML")
    }

    @Test
    fun `oversized 200 response throws IOException`() = runTest {
        val oversized = ByteArray(4 * 1024 * 1024 + 16) { 0x2A }
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/x-protobuf")
                .body(Buffer().write(oversized))
                .build(),
        )
        val error = assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking {
                engine.sendEncoded(byteArrayOf(1, 2, 3), 100, 100, Language.JAPANESE)
            }
        }
        assertThat(error.message).contains("exceeded")
    }

    @Test
    fun `valid protobuf 200 response returns body bytes`() = runTest {
        val payload = byteArrayOf(0x0A, 0x02, 0x08, 0x01)
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/x-protobuf")
                .body(Buffer().write(payload))
                .build(),
        )
        val received = engine.sendEncoded(byteArrayOf(1, 2, 3), 100, 100, Language.JAPANESE)
        assertThat(received).isEqualTo(payload)
    }
}
