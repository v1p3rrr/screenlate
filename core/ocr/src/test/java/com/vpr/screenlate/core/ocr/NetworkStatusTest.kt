package com.vpr.screenlate.core.ocr

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NetworkStatusTest {
    @Test
    fun `isOnline returns false when offline mode is active even if system is online`() {
        val status = NetworkStatus(isOffline = { true }, systemOnline = { true })
        assertThat(status.isOnline()).isFalse()
    }

    @Test
    fun `isOnline returns system status when offline mode is false`() {
        val onlineStatus = NetworkStatus(isOffline = { false }, systemOnline = { true })
        assertThat(onlineStatus.isOnline()).isTrue()

        val offlineStatus = NetworkStatus(isOffline = { false }, systemOnline = { false })
        assertThat(offlineStatus.isOnline()).isFalse()
    }

    @Test
    fun `hasValidatedInternet requires both internet and validated capabilities`() {
        assertThat(NetworkStatus.hasValidatedInternet(hasInternet = true, hasValidated = true)).isTrue()
        assertThat(NetworkStatus.hasValidatedInternet(hasInternet = true, hasValidated = false)).isFalse()
        assertThat(NetworkStatus.hasValidatedInternet(hasInternet = false, hasValidated = true)).isFalse()
        assertThat(NetworkStatus.hasValidatedInternet(hasInternet = false, hasValidated = false)).isFalse()
    }
}
