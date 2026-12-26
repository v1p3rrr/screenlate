package com.vpr.screenlate.core.common.network

import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import okhttp3.Dns
import okhttp3.OkHttpClient

/** Shared HTTP client. Callers needing other timeouts derive one with [OkHttpClient.newBuilder]. */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideOkHttpClient(appSettings: AppSettingsRepository): OkHttpClient {
        val offline = OfflineInterceptor(appSettings::blocksRemoteAccess)
        val systemProxy = ProxySelector.getDefault()
        val client = OkHttpClient.Builder()
            .addInterceptor(offline)
            .addNetworkInterceptor(offline::interceptRedirects)
            .eventListener(offline.callListener)
            .proxySelector(object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> =
                    if (uri.host?.let(LocalNetwork::isLoopbackHost) == true) listOf(Proxy.NO_PROXY)
                    else systemProxy?.select(uri) ?: listOf(Proxy.NO_PROXY)

                override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) {
                    systemProxy?.connectFailed(uri, address, error)
                }
            })
            .dns { host ->
                if (host.equals("localhost", ignoreCase = true) || host.equals("localhost.", ignoreCase = true)) {
                    listOf(InetAddress.getByName("127.0.0.1"), InetAddress.getByName("::1"))
                } else Dns.SYSTEM.lookup(host)
            }
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            appSettings.offlineMode
                .retryWhen { failure, _ ->
                    if (failure !is IOException) return@retryWhen false
                    offline.cancelOnlineCalls()
                    delay(1_000)
                    true
                }
                .distinctUntilChanged()
                .collect { offlineMode -> if (offlineMode) offline.cancelOnlineCalls() }
        }
        return client
    }
}
