package com.vpr.screenlate.core.common.language

import com.vpr.screenlate.core.common.Language

/**
 * Icelandic: Yomitan has no descriptor, so the language bundle borrows Swedish's capitalization and folds marks at
 * import (`á é í ó ú ý ö`). OCR reads Ð/ð as Đ/đ/ž/š (fixed one-for-one in [ocrWord]) and Þ/þ as P/p or Æ/æ as
 * AE/ae (tried when the word as read finds nothing in [misreadSpellings]). Lingua Libre has more recordings than
 * Wiktionary.
 */
object IcelandicSupport : SpacedLanguageSupport() {
    override val language = Language.ICELANDIC
    override val glyph = "Í"
    override val ocrScript = OcrScript.LATIN
    override val wikidataId = "Q294"
    override val languageTag = "is"
    override val fontSample = "Kæmi ný öxi hér ykist þjófum nú bæði víl og ádrepa."
    override val translationSample = "Það er gott veður í dag. Eigum við að fara í göngutúr?"
    override val audioTestWord = "vatn"
    override val pronunciationSample = "vatn → [vahtn̥]"
    override val flagCountries = listOf("is")
    override val systemFonts = LATIN_SYSTEM_FONTS
    override val fontSubsets = LATIN_EXT_FONT_SUBSETS
    override val fontLetters = "áéíóúýðþæö"
    override val foldsMarks = true
    override val defaultAudioSources = listOf("LINGUA_LIBRE", "WIKTIONARY", "TEXT_TO_SPEECH")
    override val compoundLinks = listOf("s", "a", "ar", "u")
    override val defaultScanLength = 24
    override val ordinalPeriod = true
    override val quotePairs = mapOf('„' to '“', '‚' to '‘', '“' to '”', '(' to ')', '[' to ']')

    override val abbreviations = setOf(
        "t.d", "þ.e", "þ.e.a.s", "m.a", "sbr", "nr", "bls", "kl", "dr", "hr", "frk",
        "skv", "u.þ.b", "e.t.v", "þ.m.t", "a.m.k", "ath", "klst", "sr", "o.þ.h",
    )

    override val abbreviationsBeforeLowercase = setOf("o.s.frv", "o.fl", "kr", "f.kr", "e.kr")

    /** Đ/đ, ž/Ž and š/Š read by OCR for Ð/ð become Ð/ð; text read from apps is taken as written. */
    override fun ocrWord(text: String): String = buildString(text.length) {
        for (ch in text) {
            append(
                when (ch) {
                    'Đ', 'Ž', 'Š' -> 'Ð'
                    'đ', 'ž', 'š' -> 'ð'
                    else -> ch
                },
            )
        }
    }

    /**
     * Words from OCR that find nothing as read are tried with word-initial P/p as Þ/þ and AE/Ae/ae as Æ/æ.
     */
    override fun misreadSpellings(text: String): List<MappedText> {
        val word = text.takeWhile(Char::isLetter)
        if (word.isEmpty()) return emptyList()
        val variants = ArrayList<MappedText>()
        if (word[0] == 'P' || word[0] == 'p') {
            val thorn = if (word[0] == 'P') 'Þ' else 'þ'
            val spelled = thorn + text.substring(1)
            variants += MappedText(spelled, IntArray(spelled.length) { it + 1 })
        }
        var index = 0
        var count = 0
        while (index + 1 < word.length && count < MISREAD_PLACES) {
            val first = word[index]
            val second = word[index + 1]
            if ((first == 'A' || first == 'a') && (second == 'E' || second == 'e') && !(first == 'a' && second == 'E')) {
                val ash = if (first == 'A') 'Æ' else 'æ'
                val spelled = text.substring(0, index) + ash + text.substring(index + 2)
                variants += MappedText(spelled, IntArray(spelled.length) { if (it < index) it + 1 else it + 2 })
                count++
                index += 2
            } else {
                index++
            }
        }
        return variants
    }

    private const val MISREAD_PLACES = 3
}
