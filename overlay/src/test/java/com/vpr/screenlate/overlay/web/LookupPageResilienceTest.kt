package com.vpr.screenlate.overlay.web

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LookupPageResilienceTest {
    @Test
    fun blocksUnresolvedHttpRequestsWhileOffline() {
        assertThat(LookupPage.shouldBlockOfflineRequest("https", offline = true)).isTrue()
        assertThat(LookupPage.shouldBlockOfflineRequest("http", offline = true)).isTrue()
        assertThat(LookupPage.shouldBlockOfflineRequest("https", offline = false)).isFalse()
        assertThat(LookupPage.shouldBlockOfflineRequest("data", offline = true)).isFalse()
    }
}
