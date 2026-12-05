package com.vpr.screenlate.core.common.language

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CatalanSupportTest {

    private val support = CatalanSupport

    private fun ends(text: String, at: Int = text.indexOf('.')) = support.endsSentence(text, at)

    @Test
    fun `elisions start a new word after the apostrophe and ela geminada stays one word`() {
        assertThat(support.wordStartOffset("l'", "aigua")).isEqualTo(0)
        assertThat(support.wordStartOffset("d'", "or")).isEqualTo(0)
        assertThat(support.wordStartOffset("col·l", "egi")).isEqualTo(5)
        assertThat(support.wordStartOffset("col\u0387l", "egi")).isEqualTo(5)
    }

    @Test
    fun `ela geminada variants normalize and ocr ll is tried as l middle dot l`() {
        assertThat(support.spellingVariants(MappedText.identity("col.legi")).map { it.text }).contains("col·legi")
        assertThat(support.spellingVariants(MappedText.identity("col-legi")).map { it.text }).contains("col·legi")
        assertThat(support.spellingVariants(MappedText.identity("col\u0387legi")).map { it.text }).contains("col·legi")
        assertThat(support.spellingVariants(MappedText.identity("coŀlegi")).map { it.text }).contains("col·legi")
        assertThat(support.spellingVariants(MappedText.identity("COĿLEGI")).map { it.text }).contains("COL·LEGI")
        assertThat(support.misreadSpellings("collegi").map { it.text }).containsExactly("col·legi")
    }

    @Test
    fun `abbreviations including Il lm hold the sentence`() {
        assertThat(ends("Il·lm. Sr. Puig", "Il·lm".length)).isFalse()
        assertThat(ends("dl. 10 de març")).isFalse()
        assertThat(ends("p.ex. això", "p.ex".length)).isFalse()
        assertThat(ends("llibres etc. i més")).isFalse()
        assertThat(ends("llibres etc. Després")).isTrue()
    }
}
