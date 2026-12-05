package com.vpr.screenlate.core.common.language

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BashkirSupportTest {

    private val support = BashkirSupport

    private fun ends(text: String, at: Int = text.indexOf('.')) = support.endsSentence(text, at)

    @Test
    fun `abbreviations hold the sentence before a lowercase word or a number only`() {
        assertThat(ends("1995 й. аҙағында")).isFalse()
        assertThat(ends("XX б. башында")).isFalse()
        assertThat(ends("һ.б. һүҙҙәр", "һ.б".length)).isFalse()
        assertThat(ends("б.э.т. 500 йылда", "б.э.т".length)).isFalse()
        assertThat(ends("Тыуған йылы – 1991 й. Аҙаҡ")).isTrue()
        assertThat(ends("Был китап. Ул")).isTrue()
    }

    @Test
    fun `turkish and latin look-alikes in OCR become bashkir cyrillic letters, latin words stay`() {
        assertThat(support.ocrWord("\u00E7ыҡты")).isEqualTo("ҫыҡты")
        assertThat(support.ocrWord("\u00C7ыҡты")).isEqualTo("Ҫыҡты")
        assertThat(support.ocrWord("\u0259сәй")).isEqualTo("әсәй")
        assertThat(support.ocrWord("шәhәр")).isEqualTo("шәһәр")
        assertThat(support.ocrWord("я\u04C8а")).isEqualTo("яңа")
        assertThat(support.ocrWord("Wi-Fi")).isEqualTo("Wi-Fi")
    }

    @Test
    fun `headwords are keyed with bashkir letters as their russian twins in both cases`() {
        val marks = support.headwordMarks
        assertThat(marks.everyHeadword).isTrue()
        assertThat(marks.replacements).hasSize(18)
        assertThat(marks.replacements).containsEntry("ҡ", "к")
        assertThat(marks.replacements).containsEntry("ғ", "г")
        assertThat(marks.replacements).containsEntry("ҙ", "з")
        assertThat(marks.replacements).containsEntry("ҫ", "с")
        assertThat(marks.replacements).containsEntry("ң", "н")
        assertThat(marks.replacements).containsEntry("һ", "х")
        assertThat(marks.replacements).containsEntry("Ҡ", "К")
    }

    @Test
    fun `beside an entry, verbs stay and nominals stay only when harmony, assimilation and authentic letters match`() {
        assertThat(support.keepsRuleResultBesideEntry("барамын", "барыу", listOf("1sg", "present", "dictionary form"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("китаптар", "китап", listOf("plural"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("китаптарҙа", "китап", listOf("locative", "plural"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("китабым", "китап", listOf("possessive 1sg"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("ҡунағым", "ҡунаҡ", listOf("possessive 1sg"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("ҡалала", "ҡала", listOf("locative"))).isTrue()
        // Disharmonic or wrong consonant assimilation is dropped beside the word's own entry.
        assertThat(support.keepsRuleResultBesideEntry("китаптәр", "китап", listOf("plural"))).isFalse()
        assertThat(support.keepsRuleResultBesideEntry("китапдар", "китап", listOf("plural"))).isFalse()
        assertThat(support.keepsRuleResultBesideEntry("балатар", "бала", listOf("plural"))).isFalse()
        assertThat(support.keepsRuleResultBesideEntry("китапда", "китап", listOf("locative"))).isFalse()
        assertThat(support.keepsRuleResultBesideEntry("китапдың", "китап", listOf("genitive"))).isFalse()
        assertThat(support.keepsRuleResultBesideEntry("ҡалаты", "ҡала", listOf("accusative"))).isFalse()
        assertThat(support.keepsRuleResultBesideEntry("ҡалаға", "ҡала", listOf("dative"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("ҡалаҡа", "ҡала", listOf("dative"))).isFalse()
        assertThat(support.keepsRuleResultBesideEntry("болотго", "болот", listOf("dative"))).isFalse()
        // Back-vowel stems containing ю (аю, юл) accept back-vowel nominal suffixes.
        assertThat(support.keepsRuleResultBesideEntry("аюлар", "аю", listOf("plural"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("юлда", "юл", listOf("locative"))).isTrue()
        // Russian-twin н instead of ң in possessive 2sg is rejected beside an entry.
        assertThat(support.keepsRuleResultBesideEntry("китабын", "китап", listOf("possessive 2sg"))).isFalse()
    }
}
