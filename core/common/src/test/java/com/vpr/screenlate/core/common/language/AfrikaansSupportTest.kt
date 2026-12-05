package com.vpr.screenlate.core.common.language

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import org.junit.Test

class AfrikaansSupportTest {

    private val support = AfrikaansSupport

    private fun ends(text: String, at: Int = text.indexOf('.')) = support.endsSentence(text, at)

    @Test
    fun `abbreviations hold the sentence and fallback is dutch`() {
        assertThat(support.fallbackLanguage).isEqualTo(Language.DUTCH)
        assertThat(ends("bv. appels")).isFalse()
        assertThat(ends("d.w.s. môre", "d.w.s".length)).isFalse()
        assertThat(ends("appels ens. en pere")).isFalse()
        assertThat(ends("appels ens. Daarna")).isTrue()
    }

    @Test
    fun `apostrophe-n starts a lookup, keeps the apostrophe under the aim, and normalizes variants`() {
        assertThat(support.lookupStart("'n boek", latinAsNative = false)).isEqualTo(LookupStart.Any)
        assertThat(support.lookupStart("’n boek", latinAsNative = false)).isEqualTo(LookupStart.Any)
        assertThat(support.wordStartOffset("Ek het '", "n boek")).isEqualTo(1)
        assertThat(support.wordStartOffset("Ek het ’", "n boek")).isEqualTo(1)
        assertThat(support.wordStartOffset("Ek het '", "n", " boek")).isEqualTo(1)
        assertThat(support.wordStartOffset("Ek het '", "n", "aam")).isEqualTo(0)
        assertThat(support.wordStartOffset("Ek het '", "t", "il")).isEqualTo(0)
        assertThat(support.spellingVariants(MappedText.identity("ŉ boek")).map { it.text }).contains("'n boek")
        assertThat(support.spellingVariants(MappedText.identity("’n boek")).map { it.text }).contains("'n boek")
    }

    @Test
    fun `arabic-script cape malay headwords are hidden`() {
        assertThat(support.showsHeadword("boek")).isTrue()
        assertThat(support.showsHeadword("بوك")).isFalse()
    }
}
