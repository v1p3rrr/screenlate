package com.vpr.screenlate.core.common.language

import com.vpr.screenlate.core.common.Language

object JapaneseSupport : LanguageSupport {
    override val language = Language.JAPANESE
    override val glyph = "あ"
    override val wordSeparator = ""
    override val ocrScript = OcrScript.JAPANESE
    override val flagCountries = listOf("jp")
    override val searchResolution = SearchResolution.LETTER
    override val hasCharacterEntries = true
    override val hasJapaneseExternalLinks = true
    override val convertsLatin = true
    override val furiganaMarkers = true
    override val sentenceTerminators = setOf('。', '！', '？', '!', '?', '．', '…', '\n')
    override val softClauseBreaks = setOf('、', '，', '；')
    override val quotePairs = mapOf('「' to '」', '『' to '』', '（' to '）', '(' to ')')

    override fun endsSentence(text: String, index: Int): Boolean = CjkText.endsSentence(text, index, sentenceTerminators)

    override val ankiMarkers = listOf(
        "cloze-body-kana",
        "pitch-accents",
        "pitch-accent-graphs",
        "pitch-accent-graphs-jj",
        "pitch-accent-positions",
        "pitch-accent-categories",
    )

    override val defaultAudioSources = listOf("JAPANESE_POD_101", "LANGUAGE_POD_101", "JISHO")
    override val wikidataId = "Q5287"
    override val languageTag = "ja"
    override val fontSample = "置く・直す・骨 — あいうえお アイウエオ"

    override val translationSample = "今日はいい天気ですね。散歩に行きましょう。"
    override val audioTestWord = "読む"

    /**
     * Noto Sans/Serif CJK JP, which Android ships; asking for the Japanese face by name keeps Japanese glyph forms
     * even where the phone's main font covers Chinese. Windows and macOS Japanese fonts map to them.
     */
    override val systemFonts = SystemFonts(
        sans = listOf("NotoSansCJKjp-Regular", "Noto Sans CJK JP Regular", "NotoSansJP-Regular", "Noto Sans JP Regular"),
        serif = listOf("NotoSerifCJKjp-Regular", "Noto Serif CJK JP", "NotoSerifJP-Regular", "Noto Serif JP Regular"),
        unicodeRange = "U+2E80-2FDF, U+3000-30FF, U+31F0-31FF, U+3200-9FFF, U+F900-FAFF, U+FF00-FFEF, U+20000-2FA1F",
        aliases = listOf(
            "Meiryo", "メイリオ", "Meiryo UI", "Yu Gothic", "YuGothic", "游ゴシック", "Yu Gothic UI", "MS Gothic",
            "ＭＳ ゴシック", "MS PGothic", "ＭＳ Ｐゴシック", "MS UI Gothic", "Hiragino Sans", "Hiragino Kaku Gothic ProN",
            "Hiragino Kaku Gothic Pro", "ヒラギノ角ゴ ProN", "Osaka", "Noto Sans JP", "Noto Sans CJK JP",
            "Source Han Sans", "Source Han Sans JP", "IPAGothic", "IPAPGothic", "TakaoGothic",
        ).associateWith { FontStyle.SANS } + listOf(
            "Yu Mincho", "YuMincho", "游明朝", "MS Mincho", "ＭＳ 明朝", "MS PMincho", "ＭＳ Ｐ明朝", "Hiragino Mincho ProN",
            "Hiragino Mincho Pro", "ヒラギノ明朝 ProN", "Noto Serif JP", "Noto Serif CJK JP", "Source Han Serif",
            "Source Han Serif JP", "IPAMincho", "IPAPMincho",
        ).associateWith { FontStyle.SERIF },
    )

    /**
     * Japanese text starts a word, and so do Latin letters and digits that Japanese follows directly (Tシャツ, ３月,
     * ＣＤ-ＲＯＭドライブ). A Latin word on its own (ＯＬ, ＤＮＡ, Ｗｉ-Ｆｉ) counts only as a whole and with at least two
     * characters, one of them a letter: dictionaries list single letters, and English text should not bring up
     * entries for its first letters. Converted romaji takes any match only when the whole Latin word converts to kana
     * without leftover Latin letters (so English words like `conscience` or `IT` stay whole-word Latin lookups).
     */
    override fun lookupStart(text: String, latinAsNative: Boolean): LookupStart? {
        if (text.isEmpty()) return null
        val first = text.codePointAt(0)
        if (isJapaneseLetter(first)) return LookupStart.Any
        if (latinAsNative && CjkText.isLatinLetter(first) && startsWithCompleteRomaji(text)) return LookupStart.Any
        return CjkText.latinStart(text, ::isJapaneseLetter)
    }

    override fun wordStartOffset(before: String, aimed: String): Int = CjkText.latinWordStartOffset(before, aimed)

    override fun offlineAudioReadingKey(reading: String): String = reading.map {
        if (it in '\u30a1'..'\u30f6' || it in '\u30fd'..'\u30fe') it - 0x60 else it
    }.joinToString("")

    override fun offlineAudioReadingVariants(reading: String): List<String> {
        val katakana = reading.map {
            if (it in '\u3041'..'\u3096' || it in '\u309d'..'\u309e') it + 0x60 else it
        }.joinToString("")
        return listOf(reading, offlineAudioReadingKey(reading), katakana).distinct()
    }

    /**
     * Romaji to hiragana with Mozc's input rules, longest rule first. `nn` before a vowel (or `'`) is read as ん + n
     * (konnichiha → こんにちは), and `-`/`－` becomes ー only after a letter. Only Latin words that convert completely
     * to kana without leftover Latin letters (and are not joined to digits) are converted, so English words like
     * `conscience`, `IT`, `don’t`, or `do–it` are left intact instead of turning into partial kana prefixes (`こん`).
     */
    override fun fromLatin(text: MappedText): MappedText? {
        val source = text.text
        if (source.none { CjkText.isLatinLetter(it.code) }) return null
        val lower = String(CharArray(source.length) { normalizeRomajiChar(source[it]) })
        val out = StringBuilder()
        val ends = ArrayList<Int>(source.length)
        var changed = false
        var i = 0
        while (i < lower.length) {
            val c = lower[i]
            if (c !in 'a'..'z') {
                out.append(source[i])
                ends += i + 1
                i++
                continue
            }
            val wordEnd = romajiWordEnd(lower, i)
            if (convertRomajiWord(lower, i, wordEnd, out, ends) != null) {
                changed = true
            } else {
                for (j in i until wordEnd) {
                    out.append(source[j])
                    ends += j + 1
                }
            }
            i = wordEnd
        }
        return if (changed) text.then(MappedText(out.toString(), ends.toIntArray())) else null
    }

    private fun startsWithCompleteRomaji(text: String): Boolean {
        val buf = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = normalizeRomajiChar(text[i])
            val part = c in 'a'..'z' ||
                (isRomajiApostrophe(c) && i > 0) ||
                (isRomajiDash(c) && i > 0 && buf[i - 1] in 'a'..'z')
            if (!part) break
            buf.append(c)
            i++
        }
        if (i == 0) return false
        // Include one trailing char (if digit) so convertRomajiWord's trailing-digit guard sees it.
        if (i < text.length) buf.append(normalizeRomajiChar(text[i]))
        val prefix = buf.toString()
        val wordEnd = romajiWordEnd(prefix, 0)
        if (wordEnd == 0) return false
        return convertRomajiWord(prefix, 0, wordEnd, null, null) != null
    }

    private fun romajiWordEnd(lower: String, start: Int): Int {
        var i = start
        while (i < lower.length) {
            val c = lower[i]
            val part = c in 'a'..'z' ||
                (isRomajiApostrophe(c) && i > start &&
                    ((i + 1 < lower.length && lower[i + 1] in 'a'..'z') || lower[i - 1] == 'n')) ||
                (c == '–' && i > start && i + 1 < lower.length && lower[i + 1] in 'a'..'z') ||
                (c == '-' && i > start && lower[i - 1] in 'a'..'z')
            if (!part) break
            i++
        }
        return i
    }

    /**
     * Converts `lower[start until end]` using Mozc rules into [out]/[ends] (or validates only when [out] is null).
     * Returns null if any character cannot be converted, is adjacent to a digit, or produces a Latin letter, rolling
     * back any appended output.
     */
    private fun convertRomajiWord(
        lower: String,
        start: Int,
        end: Int,
        out: StringBuilder?,
        ends: ArrayList<Int>?,
    ): Unit? {
        if (end - start < 2) return null
        if (start > 0 && isRomajiDigit(lower[start - 1])) return null
        if (end < lower.length && isRomajiDigit(lower[end])) return null
        val savedOut = out?.length ?: 0
        val savedEnds = ends?.size ?: 0
        var i = start
        while (i < end) {
            val c = lower[i]
            if (c == 'n' && i + 1 < end && lower[i + 1] == 'n' &&
                i + 2 < end && lower[i + 2] in "aiueoy'"
            ) {
                out?.append('ん')
                ends?.add(i + 1)
                i++
                continue
            }
            var rule: MozcRomaji.Rule? = null
            var length = minOf(MozcRomaji.MAX_INPUT, end - i)
            while (length > 0) {
                rule = MozcRomaji.RULES[lower.substring(i, i + length)]
                if (rule != null) break
                length--
            }
            if (rule == null || rule.output.any { CjkText.isLatinLetter(it.code) }) {
                out?.setLength(savedOut)
                if (ends != null) {
                    while (ends.size > savedEnds) ends.removeAt(ends.lastIndex)
                }
                return null
            }
            val consumed = length - rule.pending.length
            if (out != null && ends != null) {
                rule.output.forEach {
                    out.append(it)
                    ends += i + consumed
                }
            }
            i += consumed
        }
        return Unit
    }

    private fun isRomajiApostrophe(c: Char): Boolean = c == '\''
    private fun isRomajiDash(c: Char): Boolean = c == '-' || c == '–'
    private fun isRomajiDigit(c: Char): Boolean = c in '0'..'9' || c in '０'..'９'

    /**
     * One variant with all rules applied in order, a common set of Yomitan text replacements: digits 1–9 (ASCII and
     * full-width) to kanji numerals, a character followed by 々 doubled, ッ to っ, and ・、-. and whitespace removed.
     */
    override fun spellingVariants(text: MappedText): List<MappedText> {
        val replaced = SPELLING_RULES.fold(text) { current, (regex, replacement) -> current.replace(regex, replacement) }
        return if (replaced.text != text.text && replaced.text.isNotEmpty()) listOf(replaced) else emptyList()
    }

    private val SPELLING_RULES: List<Pair<Regex, String>> =
        "一二三四五六七八九".mapIndexed { index, numeral -> Regex("[${'1' + index}${'１' + index}]") to numeral.toString() } +
            listOf(
                Regex("(.)々") to "$1$1",
                Regex("ッ") to "っ",
                Regex("[・、\\-.\\s]") to "",
            )

    override fun singleCharacterEntries(matched: String): List<String> = CjkText.laterCharacters(matched, ::isKanji)

    override fun characterEntry(text: String): String? {
        if (text.isEmpty()) return null
        val codePoint = text.codePointAt(0)
        return if (isKanji(codePoint)) String(Character.toChars(codePoint)) else null
    }

    fun isKanji(codePoint: Int): Boolean = CjkText.isHan(codePoint)

    private fun isKana(codePoint: Int): Boolean =
        codePoint in 0x3041..0x309F ||
            codePoint in 0x30A0..0x30FF ||
            codePoint in 0x31F0..0x31FF ||
            codePoint in 0xFF66..0xFF9F

    /** Kana, kanji, their radical look-alikes and the marks 々〆〇. */
    private fun isJapaneseLetter(codePoint: Int): Boolean =
        isKana(codePoint) || isKanji(codePoint) || CjkText.isRadical(codePoint) || codePoint in 0x3005..0x3007

    /** ASCII and full-width Latin letters to lower-case ASCII, plus curly apostrophe and full-width hyphen. */
    private fun normalizeRomajiChar(c: Char): Char = when (c) {
        in 'A'..'Z' -> c + ('a' - 'A')
        in 'Ａ'..'Ｚ' -> 'a' + (c - 'Ａ')
        in 'ａ'..'ｚ' -> 'a' + (c - 'ａ')
        '’' -> '\''
        '－' -> '-'
        else -> c
    }
}
