package com.vpr.screenlate.core.common.language

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import org.junit.Test

class GalicianSupportTest {

    private val support = GalicianSupport

    private fun ends(text: String, at: Int = text.indexOf('.')) = support.endsSentence(text, at)

    @Test
    fun `fallback is spanish, rules yield to entries, and abbreviations hold the sentence`() {
        assertThat(support.fallbackLanguage).isEqualTo(Language.SPANISH)
        assertThat(support.inflectionRulesOnlyWithoutEntry).isTrue()
        assertThat(ends("Sr. Castelao")).isFalse()
        assertThat(ends("páx. 12")).isFalse()
        assertThat(ends("p.ex. isto", "p.ex".length)).isFalse()
        assertThat(ends("cousas etc. e máis")).isFalse()
        assertThat(ends("cousas etc. Despois")).isTrue()
    }
}
