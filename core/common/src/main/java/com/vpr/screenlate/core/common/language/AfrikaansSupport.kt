package com.vpr.screenlate.core.common.language

import com.vpr.screenlate.core.common.Language

/**
 * Afrikaans: Yomitan has no descriptor, so the language bundle borrows Dutch's capitalization and adds apostrophe
 * normalization for `'n` and `ŉ`, folding marks at import (`á è é ê ë î ï ô û`). Lookups fall back to Dutch
 * ([fallbackLanguage]). Wiktionary links some words to Cape Malay Arabic-Afrikaans spellings, which [showsHeadword]
 * hides in Latin lookups.
 */
object AfrikaansSupport : SpacedLanguageSupport() {
    override val language = Language.AFRIKAANS
    override val glyph = "A"
    override val ocrScript = OcrScript.LATIN
    override val wikidataId = "Q14196"
    override val languageTag = "af"
    override val fontSample = "Pa’s wyse liks het vinnig ’n fiks akwaduk bekyk."
    override val translationSample = "Dit is mooi weer vandag. Sal ons gaan stap?"
    override val audioTestWord = "water"
    override val pronunciationSample = "water → /ˈvɑː.tər/"
    override val flagCountries = listOf("za", "na")
    override val systemFonts = LATIN_SYSTEM_FONTS
    override val fontSubsets = LATIN_EXT_FONT_SUBSETS
    override val fontLetters = "áèéêëîïôû"
    override val foldsMarks = true
    override val fallbackLanguage = Language.DUTCH
    override val defaultAudioSources = listOf("LINGUA_LIBRE", "WIKTIONARY", "TEXT_TO_SPEECH")
    override val compoundLinks = listOf("s", "e")
    override val defaultScanLength = 24
    override val quotePairs = DutchSupport.quotePairs

    override val abbreviations = setOf(
        "bv", "d.w.s", "m.a.w", "nl", "v.g.n", "bl", "nr", "dr", "mnr", "mev", "mej", "prof", "ds", "genl", "kol",
        "lt", "kapt", "sers", "korp", "adv", "t.o.v", "i.p.v", "o.a", "vgl", "asb", "e.a", "jr", "sr", "st", "hfst",
        "ca", "v.c",
    )

    override val abbreviationsBeforeLowercase = setOf("ens", "n.c")

    override fun showsHeadword(headword: String): Boolean =
        headword.none { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' || it in '\u08A0'..'\u08FF' }

    override fun lookupStart(text: String, latinAsNative: Boolean): LookupStart? {
        if (isApostropheArticle(text, 0)) return LookupStart.Any
        return super.lookupStart(text, latinAsNative)
    }

    override fun wordStartOffset(before: String, aimed: String): Int = wordStartOffset(before, aimed, "")

    override fun wordStartOffset(before: String, aimed: String, after: String): Int {
        val fromAim = aimed + after
        if (before.isNotEmpty() && before.last() in ALL_APOSTROPHES &&
            (before.length == 1 || !Character.isLetterOrDigit(before.codePointBefore(before.length - 1))) &&
            fromAim.isNotEmpty() && fromAim[0].lowercaseChar() in ARTICLE_LETTERS &&
            (fromAim.length == 1 || !Character.isLetter(fromAim.codePointAt(1)))
        ) {
            return 1
        }
        return super.wordStartOffset(before, aimed)
    }

    override fun spellingVariants(text: MappedText): List<MappedText> = spellingVariantsWithNormalized(
        text,
        text.replace(PRECOMPOSED_APOSTROPHE_N, "'n").replace(ALL_APOSTROPHES_REGEX, "'"),
    )

    private fun isApostropheArticle(text: String, index: Int): Boolean {
        if (index + 1 >= text.length || text[index] !in ALL_APOSTROPHES) return false
        if (text[index + 1].lowercaseChar() !in ARTICLE_LETTERS) return false
        return index + 2 == text.length || !text[index + 2].isLetter()
    }

    private const val ARTICLE_LETTERS = "nst"
    private val ALL_APOSTROPHES = setOf('\'', '’', '‘', '‛', '`', '´', 'ʼ')
    private val ALL_APOSTROPHES_REGEX = Regex("[’‘‛`´ʼ]")
    private val PRECOMPOSED_APOSTROPHE_N = Regex("\u0149")
}
