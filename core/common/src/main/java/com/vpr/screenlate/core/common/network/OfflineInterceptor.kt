package com.vpr.screenlate.core.common.network

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.Response

/** Thrown when an outbound network request is blocked because Forced Offline Mode is active. */
class OfflineModeException(
    message: String = "Network requests are blocked in Forced Offline Mode",
) : IOException(message)

/** Checks the initial request and prevents automatic redirects from leaving loopback while offline. */
class OfflineInterceptor(private val isOffline: () -> Boolean) : Interceptor {
    private val onlineCalls = ConcurrentHashMap.newKeySet<Call>()

    // A synchronous call can leave the dispatcher before its response body has finished streaming.
    internal val callListener = object : EventListener() {
        override fun callEnd(call: Call) { onlineCalls.remove(call) }
        override fun callFailed(call: Call, ioe: IOException) { onlineCalls.remove(call) }
    }

    internal fun cancelOnlineCalls() {
        onlineCalls.forEach(Call::cancel)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        trackOnlineCall(chain.call(), chain.request().url.host)
        return chain.proceed(chain.request())
    }

    internal fun interceptRedirects(chain: Interceptor.Chain): Response {
        trackOnlineCall(chain.call(), chain.request().url.host)
        val response = chain.proceed(chain.request())
        try {
            if (response.isRedirect) {
                val target = response.header("Location")?.let(response.request.url::resolve)
                if (target != null) trackOnlineCall(chain.call(), target.host)
            }
            return response
        } catch (failure: Exception) {
            response.close()
            throw failure
        }
    }

    private fun trackOnlineCall(call: Call, host: String) {
        if (!isOffline()) {
            // Catch a mode change between the preference read and registering the call for cancellation.
            if (!onlineCalls.add(call) || !isOffline()) return
        }
        if (!LocalNetwork.isLoopbackHost(host)) throw OfflineModeException()
    }
}
