package com.vpr.screenlate.core.common.language

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UrduSupportTest {

    private val support = UrduSupport

    @Test
    fun `urdu full stop and arabic question mark end sentences`() {
        assertThat(support.endsSentence("یہ کتاب ہے۔ وہ", "یہ کتاب ہے".length)).isTrue()
        assertThat(support.endsSentence("یہ کیا ہے؟ وہ", "یہ کیا ہے".length)).isTrue()
        assertThat(support.endsSentence("آج موسم اچھا ہے۔", "آج موسم اچھا ہے".length)).isTrue()
    }

    @Test
    fun `ocr normalizes arabic kaf and yeh, frequency normalizes variants and zwnj`() {
        assertThat(support.ocrWord("كتاب")).isEqualTo("کتاب")
        assertThat(support.ocrWord("مي")).isEqualTo("می")
        assertThat(support.ocrWord("على")).isEqualTo("علی")
        assertThat(support.frequencyWord("كِتابه")).isEqualTo("کِتابہ")
        assertThat(support.frequencySpellings("کتاب\u200Cیں")).containsExactly("کتابیں")
        assertThat(support.speechText("پانی", "pɑː.niː")).isEqualTo("پانی")
    }

    @Test
    fun `headwords are keyed with arabic variants and zwnj dropped, lemmas without vowel marks`() {
        val marks = support.headwordMarks
        assertThat(marks.everyHeadword).isTrue()
        assertThat(marks.lemmasAsWritten).isFalse()
        assertThat(marks.formsInScript).isTrue()
        assertThat(marks.replacements).containsEntry("ك", "ک")
        assertThat(marks.replacements).containsEntry("ي", "ی")
        assertThat(marks.replacements).containsEntry("ه", "ہ")
        assertThat(marks.replacements).containsEntry("\u200C", "")
    }
}
