package com.vpr.screenlate.core.anki.naminori

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NaminoriTextFormatterTest {
    @Test
    fun `toPlainText strips style and HTML tags, converts breaks, and decodes entities`() {
        val html = """
            <style>.pitch { color: red; }</style>
            <p>1. <b>Кошка</b> &amp; &quot;кот&quot;</p>
            <div>2. Животное<br/>домашнее</div>
            <ul><li>Элемент&nbsp;&#x300C;текст&#x300D;</li></ul>
        """.trimIndent()

        val plain = NaminoriTextFormatter.toPlainText(html)
        assertThat(plain).isEqualTo("1. Кошка & \"кот\"\n2. Животное\nдомашнее\nЭлемент 「текст」")
    }

    @Test
    fun `truncate never splits a surrogate pair`() {
        val emojiAndKanji = "漢\uD842\uDFB7字" // 1 + 2 + 1 = 4 UTF-16 code units
        assertThat(NaminoriTextFormatter.truncate(emojiAndKanji, 2)).isEqualTo("漢")
        assertThat(NaminoriTextFormatter.truncate(emojiAndKanji, 3)).isEqualTo("漢\uD842\uDFB7")
    }

    @Test
    fun `pure-kana fallback and blank fallback meaning rules`() {
        assertThat(NaminoriTextFormatter.resolveKana("コーヒー", "")).isEqualTo("コーヒー")
        assertThat(NaminoriTextFormatter.resolveKana("猫", "ねこ")).isEqualTo("ねこ")

        assertThat(NaminoriTextFormatter.resolveFallbackMeaning("", "猫")).isEqualTo("猫")
        assertThat(NaminoriTextFormatter.resolveFallbackMeaning("   ", "")).isEqualTo("-")
        assertThat(NaminoriTextFormatter.resolveFallbackMeaning("кошка", "猫")).isEqualTo("кошка")
    }

    @Test
    fun `written is sent only when uninflected and different from dictionary jp`() {
        assertThat(NaminoriTextFormatter.resolveWritten("煩い", "うるさい", hasDeinflectionTrace = false))
            .isEqualTo("うるさい")
        assertThat(NaminoriTextFormatter.resolveWritten("食べる", "食べた", hasDeinflectionTrace = true))
            .isNull()
        assertThat(NaminoriTextFormatter.resolveWritten("猫", "猫", hasDeinflectionTrace = false))
            .isNull()
        assertThat(NaminoriTextFormatter.resolveWritten("猫", null, hasDeinflectionTrace = false))
            .isNull()
    }

    @Test
    fun `sanitizeDisplayText strips control and BiDi override characters`() {
        val hostile = "\u202Eevil\u2066\tdeck\u0007 name\u202C"
        assertThat(NaminoriTextFormatter.sanitizeDisplayText(hostile)).isEqualTo("evil deck name")
    }

    @Test
    fun `server field length limits match Naminori API`() {
        assertThat(NaminoriTextFormatter.MAX_JP).isEqualTo(60)
        assertThat(NaminoriTextFormatter.MAX_KANA).isEqualTo(60)
        assertThat(NaminoriTextFormatter.MAX_WRITTEN).isEqualTo(60)
        assertThat(NaminoriTextFormatter.MAX_RU).isEqualTo(1500)
        assertThat(NaminoriTextFormatter.MAX_SELECTION).isEqualTo(1500)
        assertThat(NaminoriTextFormatter.MAX_SOURCE_URL).isEqualTo(2000)
    }

    @Test
    fun `media path and UUID validators reject traversal and external URLs`() {
        assertThat(NaminoriTextFormatter.isValidMediaPath("/api/media/abc_123.webp")).isTrue()
        assertThat(NaminoriTextFormatter.isValidMediaPath("/api/media/" + "a".repeat(81))).isFalse()
        assertThat(NaminoriTextFormatter.isValidMediaPath("/api/media/../secret")).isFalse()
        assertThat(NaminoriTextFormatter.isValidMediaPath("/api/media/file?x=1")).isFalse()
        assertThat(NaminoriTextFormatter.isValidMediaPath("https://evil.test/api/media/a.png")).isFalse()

        assertThat(NaminoriTextFormatter.isValidUuid("123e4567-e89b-12d3-a456-426614174000")).isTrue()
        assertThat(NaminoriTextFormatter.isValidUuid("123e4567-e89b-12d3-a456-426614174000?x=1")).isFalse()
        assertThat(NaminoriTextFormatter.isValidUuid("../admin")).isFalse()
    }
}
