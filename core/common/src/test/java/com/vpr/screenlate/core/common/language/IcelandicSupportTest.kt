package com.vpr.screenlate.core.common.language

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class IcelandicSupportTest {

    private val support = IcelandicSupport

    private fun ends(text: String, at: Int = text.indexOf('.')) = support.endsSentence(text, at)

    @Test
    fun `abbreviations hold the sentence, o s frv and kr before lowercase or numbers only`() {
        assertThat(ends("t.d. epli", "t.d".length)).isFalse()
        assertThat(ends("þ.e.a.s. í dag", "þ.e.a.s".length)).isFalse()
        assertThat(ends("epli o.s.frv. og fleira", "epli o.s.frv".length)).isFalse()
        assertThat(ends("epli o.s.frv. Síðan", "epli o.s.frv".length)).isTrue()
        assertThat(ends("500 kr. fyrir")).isFalse()
        assertThat(ends("500 kr. Síðan")).isTrue()
        assertThat(ends("3. kafli")).isFalse()
    }

    @Test
    fun `ocr fixes eth look-alikes and tries thorn and ash when unfound`() {
        assertThat(support.ocrWord("það")).isEqualTo("það")
        assertThat(support.ocrWord("þađ")).isEqualTo("það")
        assertThat(support.ocrWord("ÞAĐ")).isEqualTo("ÞAÐ")
        assertThat(support.ocrWord("mažur")).isEqualTo("maður")
        assertThat(support.ocrWord("mašur")).isEqualTo("maður")
        assertThat(support.ocrWord("Škoda")).isEqualTo("Škoda")
        assertThat(support.ocrWord("Wi-Fi")).isEqualTo("Wi-Fi")

        assertThat(support.misreadSpellings("Pad").map { it.text }).containsExactly("Þad")
        assertThat(support.misreadSpellings("pad").map { it.text }).containsExactly("þad")
        assertThat(support.misreadSpellings("baedi").map { it.text }).containsExactly("bædi")
        assertThat(support.misreadSpellings("AEgir").map { it.text }).containsExactly("Ægir")
        assertThat(support.misreadSpellings("Pae").map { it.text }).containsExactly("Þae", "Pæ")
    }
}
