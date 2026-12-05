package com.vpr.screenlate.core.common.language

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TatarSupportTest {

    private val support = TatarSupport

    private fun ends(text: String, at: Int = text.indexOf('.')) = support.endsSentence(text, at)

    @Test
    fun `abbreviations hold the sentence before a lowercase word or a number only`() {
        assertThat(ends("1995 ел. ахырында")).isFalse()
        assertThat(ends("XX г. башында")).isFalse()
        assertThat(ends("һ.б. сүзләр", "һ.б".length)).isFalse()
        assertThat(ends("б.э.к. 500 елда", "б.э.к".length)).isFalse()
        assertThat(ends("Туган елы – 1991 ел. Аннары")).isTrue()
        assertThat(ends("Бу китап. Ул")).isTrue()
    }

    @Test
    fun `latin and turkish look-alikes in OCR become tatar cyrillic letters, latin words stay`() {
        assertThat(support.ocrWord("\u0259ни")).isEqualTo("әни")
        assertThat(support.ocrWord("\u018Fни")).isEqualTo("Әни")
        assertThat(support.ocrWord("шәhәр")).isEqualTo("шәһәр")
        assertThat(support.ocrWord("\u00E7ылы")).isEqualTo("җылы")
        assertThat(support.ocrWord("\u00C7ылы")).isEqualTo("Җылы")
        assertThat(support.ocrWord("я\u04C8а")).isEqualTo("яңа")
        assertThat(support.ocrWord("Wi-Fi")).isEqualTo("Wi-Fi")
    }

    @Test
    fun `digit-joined ordinals also start lookup at the suffix`() {
        assertThat(support.partStarts("5нче бүлмә", 0, 4)).containsExactly(1).inOrder()
        assertThat(support.partStarts("1990нчы ел", 0, 7)).containsExactly(4).inOrder()
    }

    @Test
    fun `headwords are keyed with tatar letters as their russian twins in both cases`() {
        val marks = support.headwordMarks
        assertThat(marks.everyHeadword).isTrue()
        assertThat(marks.replacements).hasSize(12)
        assertThat(marks.replacements).containsEntry("ә", "а")
        assertThat(marks.replacements).containsEntry("ө", "о")
        assertThat(marks.replacements).containsEntry("ү", "у")
        assertThat(marks.replacements).containsEntry("җ", "ж")
        assertThat(marks.replacements).containsEntry("ң", "н")
        assertThat(marks.replacements).containsEntry("һ", "х")
        assertThat(marks.replacements).containsEntry("Җ", "Ж")
    }

    @Test
    fun `beside an entry, verbs stay and nominals stay only when harmony, assimilation and authentic letters match`() {
        assertThat(support.keepsRuleResultBesideEntry("барам", "барырга", listOf("1sg", "present", "dictionary form"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("китаплар", "китап", listOf("plural"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("китапларда", "китап", listOf("locative", "plural"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("китабым", "китап", listOf("possessive 1sg"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("китабың", "китап", listOf("possessive 2sg"))).isTrue()
        // Disharmonic or wrong consonant assimilation is dropped beside the word's own entry.
        assertThat(support.keepsRuleResultBesideEntry("китапләр", "китап", listOf("plural"))).isFalse()
        assertThat(support.keepsRuleResultBesideEntry("китапда", "китап", listOf("locative"))).isFalse()
        assertThat(support.keepsRuleResultBesideEntry("китапка", "китап", listOf("dative"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("китапга", "китап", listOf("dative"))).isFalse()
        // Russian-twin н instead of ң in possessive 2sg is rejected beside an entry.
        assertThat(support.keepsRuleResultBesideEntry("китабын", "китап", listOf("possessive 2sg"))).isFalse()
        // Back-vowel stems containing ю (юл, аю) accept back-vowel nominal suffixes.
        assertThat(support.keepsRuleResultBesideEntry("аюлар", "аю", listOf("plural"))).isTrue()
        assertThat(support.keepsRuleResultBesideEntry("юлда", "юл", listOf("locative"))).isTrue()
        // Arbitrary last-letter mismatch on a 2-letter stem is rejected.
        assertThat(support.keepsRuleResultBesideEntry("сым", "су", listOf("possessive 1sg"))).isFalse()
    }
}
