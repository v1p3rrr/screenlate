package com.vpr.screenlate.search

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import org.junit.Test

class SearchScreenResilienceTest {

    @Test
    fun `cleared query or unavailable WebView hides search page`() {
        assertThat(shouldShowSearchPage("", Language.JAPANESE, Language.JAPANESE, webViewAvailable = true)).isFalse()
        assertThat(shouldShowSearchPage("   ", Language.JAPANESE, Language.JAPANESE, webViewAvailable = true)).isFalse()
        assertThat(shouldShowSearchPage("猫", null, Language.JAPANESE, webViewAvailable = true)).isFalse()
        assertThat(shouldShowSearchPage("猫", Language.ENGLISH, Language.JAPANESE, webViewAvailable = true)).isFalse()
        assertThat(shouldShowSearchPage("猫", Language.JAPANESE, Language.JAPANESE, webViewAvailable = false)).isFalse()
        assertThat(shouldShowSearchPage("猫", Language.JAPANESE, Language.JAPANESE, webViewAvailable = true)).isTrue()
    }

    @Test
    fun `callbacks are ignored when currentPage is null`() {
        var invoked = 0
        guardSearchCallback(hasCurrentPage = false) { invoked++ }
        assertThat(invoked).isEqualTo(0)

        guardSearchCallback(hasCurrentPage = true) { invoked++ }
        assertThat(invoked).isEqualTo(1)
    }
}
