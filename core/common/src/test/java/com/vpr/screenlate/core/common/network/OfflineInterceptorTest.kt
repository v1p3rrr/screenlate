package com.vpr.screenlate.core.common.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class OfflineInterceptorTest {
    private val server = MockWebServer()

    private fun client(offline: OfflineInterceptor): OkHttpClient.Builder = OkHttpClient.Builder()
        .addInterceptor(offline)
        .addNetworkInterceptor(offline::interceptRedirects)
        .eventListener(offline.callListener)

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `requests proceed when offline mode is false`() {
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())
        var offline = false
        val client = client(OfflineInterceptor { offline }).build()

        val response = client.newCall(Request.Builder().url(server.url("/test")).build()).execute()
        assertThat(response.isSuccessful).isTrue()
        assertThat(response.body.string()).isEqualTo("ok")
    }

    @Test
    fun `requests throw OfflineModeException when offline mode is true for external hosts`() {
        var offline = true
        val client = client(OfflineInterceptor { offline }).build()

        val exception = assertThrows(OfflineModeException::class.java) {
            client.newCall(Request.Builder().url("https://example.com/test").build()).execute()
        }
        assertThat(exception.message).contains("Forced Offline Mode")
    }

    @Test
    fun `requests to localhost or loopback proceed even when offline mode is true`() {
        server.enqueue(MockResponse.Builder().code(200).body("local").build())
        var offline = true
        val client = client(OfflineInterceptor { offline }).build()

        val response = client.newCall(Request.Builder().url(server.url("/local")).build()).execute()
        assertThat(response.isSuccessful).isTrue()
        assertThat(response.body.string()).isEqualTo("local")
    }

    @Test
    fun `offline redirect outside loopback is refused before DNS`() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "http://remote.invalid/audio").build())
        val client = client(OfflineInterceptor { true })
            .dns { throw AssertionError("Unexpected DNS lookup") }
            .proxy(Proxy.NO_PROXY)
            .build()
        val url = server.url("/local").newBuilder().host("127.0.0.1").build()

        assertThrows(OfflineModeException::class.java) {
            client.newCall(Request.Builder().url(url).build()).execute().close()
        }
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `offline redirect within loopback still works`() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/clip").build())
        server.enqueue(MockResponse.Builder().body("clip").build())
        val client = client(OfflineInterceptor { true }).build()

        client.newCall(Request.Builder().url(server.url("/local")).build()).execute().use {
            assertThat(it.body.string()).isEqualTo("clip")
        }
    }

    @Test
    fun `loopback host must be a loopback address or localhost`() {
        assertThat(LocalNetwork.isLoopbackHost("127.0.0.2")).isTrue()
        assertThat(LocalNetwork.isLoopbackHost("[::1]")).isTrue()
        assertThat(LocalNetwork.isLoopbackHost("localhost.")).isTrue()
        assertThat(LocalNetwork.isLoopbackHost("127.0.0.256")).isFalse()
        assertThat(LocalNetwork.isLoopbackHost("127.example.invalid")).isFalse()
        assertThat(LocalNetwork.isLoopbackHost("127.0.0.1.")).isFalse()
        assertThat(LocalNetwork.isLoopbackHost("localhost..")).isFalse()
    }

    @Test
    fun `switching offline cancels an online call after the dispatcher has returned its response`() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body("download").bodyDelay(5, TimeUnit.SECONDS).build())
        val settings = AppSettingsRepository(object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        })
        val client = NetworkModule.provideOkHttpClient(settings).newBuilder().build()
        val call = client.newCall(Request.Builder().url(server.url("/download")).build())

        call.execute().use { response ->
            assertThat(client.dispatcher.runningCalls()).isEmpty()
            settings.setOfflineMode(true)
            withTimeout(2000) { while (!call.isCanceled()) delay(10) }
            assertThrows(IOException::class.java) { response.body.string() }
        }
        server.enqueue(MockResponse.Builder().body("local").build())
        client.newCall(Request.Builder().url(server.url("/local")).build()).execute().use {
            assertThat(it.body.string()).isEqualTo("local")
        }
    }
}
