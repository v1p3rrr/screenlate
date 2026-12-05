package com.vpr.screenlate.core.common.language

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SanskritSupportTest {

    private val support = SanskritSupport

    @Test
    fun `danda and double danda end sentences`() {
        assertThat(support.endsSentence("सत्यमेव जयते। ततः", "सत्यमेव जयते".length)).isTrue()
        assertThat(support.endsSentence("धर्मक्षेत्रे॥ ततः", "धर्मक्षेत्रे".length)).isTrue()
    }

    @Test
    fun `ocr replaces ascii S s 5 between devanagari characters with avagraha`() {
        assertThat(support.ocrWord("सोSहम्")).isEqualTo("सोऽहम्")
        assertThat(support.ocrWord("सोsहम्")).isEqualTo("सोऽहम्")
        assertThat(support.ocrWord("सो5हम्")).isEqualTo("सोऽहम्")
        assertThat(support.ocrWord("S5")).isEqualTo("S5")
    }

    @Test
    fun `headwords key vedic accents and homorganic nasals to anusvara`() {
        val marks = support.headwordMarks
        assertThat(marks.everyHeadword).isTrue()
        assertThat(marks.lemmasAsWritten).isFalse()
        assertThat(marks.formsInScript).isTrue()
        assertThat(marks.marks).contains("\u0951")
        assertThat(marks.marks).doesNotContain("\u0901")
        assertThat(marks.replacements).hasSize(20)
        assertThat(marks.replacements).containsEntry("ङ्क", "ंक")
        assertThat(marks.replacements).containsEntry("न्त", "ंत")
        assertThat(marks.replacements).containsEntry("म्प", "ंप")
        assertThat(marks.replacements).doesNotContainKey("म्")
        assertThat(marks.replacements).doesNotContainKey("न्")
    }

    @Test
    fun `letter resolution keeps akshara boundaries and drops mid-vowel or mid-conjunct cuts`() {
        assertThat(support.searchResolution).isEqualTo(SearchResolution.LETTER)
        // रामाय (र + ा + म + ा + य): 3 = राम (before ा, invalid), 5 = रामाय (whole).
        assertThat(support.shownMatchLengths("रामाय", setOf(3, 5))).containsExactly(5)
        // धर्मक्षेत्रे: 4 = धर्म (before क, valid akshara boundary), 12 = धर्मक्षेत्रे.
        assertThat(support.shownMatchLengths("धर्मक्षेत्रे", setOf(4, 12))).containsExactly(4, 12)
        // क्षेत्रे (क + ् + ष + ...): 2 = क् (ends with virama before letter ष, invalid).
        assertThat(support.shownMatchLengths("क्षेत्रे", setOf(2, 8))).containsExactly(8)
        // ज्ञानम् (word-final म् at end of string is valid).
        assertThat(support.shownMatchLengths("ज्ञानम्", setOf("ज्ञानम्".length))).containsExactly("ज्ञानम्".length)
    }
}
