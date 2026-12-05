package com.vpr.screenlate.core.common.language

import com.vpr.screenlate.core.common.Language

/**
 * Sanskrit, in Devanagari. Uses [SearchResolution.LETTER] so unsplit sandhi compounds find their longest dictionary
 * start, while [shownMatchLengths] filters out prefix cuts that fall before a combining mark or inside a virama
 * conjunct. The bundle composes text, strips Vedic accents, and applies safe word-end sandhi rules kept only when
 * the word has no entry of its own ([inflectionRulesOnlyWithoutEntry]).
 */
object SanskritSupport : SpacedLanguageSupport() {
    override val language = Language.SANSKRIT
    override val glyph = "सं"
    override val codeLabel = "SA"
    override val ocrScript = OcrScript.DEVANAGARI
    override val searchResolution = SearchResolution.LETTER
    override val defaultScanLength = 24
    override val wikidataId = "Q11059"
    override val languageTag = "sa"
    override val fontSample = "सत्यमेव जयते नानृतम्। धर्मक्षेत्रे कुरुक्षेत्रे समवेता युयुत्सवः॥"
    override val translationSample = "अद्य शोभनं दिनम् अस्ति। किं वयं भ्रमणाय गच्छामः?"
    override val audioTestWord = "जलम्"
    override val pronunciationSample = "जलम् → /ˈd͡ʑɐ.lɐm/"
    override val flagCountries = listOf("in")
    override val systemFonts = HindiSupport.systemFonts
    override val sentenceTerminators = setOf('।', '॥', '.', '!', '?', '…', '\n')
    override val quotePairs = HindiSupport.quotePairs
    override val inflectionRulesOnlyWithoutEntry = true
    override val defaultAudioSources = listOf("LINGUA_LIBRE", "WIKTIONARY", "TEXT_TO_SPEECH")

    private val DEVANAGARI_LETTERS = buildString {
        for (cp in 0x0904..0x097F) if (Character.isLetter(cp)) appendCodePoint(cp)
    }

    private val HOMORGANIC_NASAL_PAIRS: Map<String, String> = buildMap {
        val groups = listOf(
            "ङ्" to "कखगघ",
            "ञ्" to "चछजझ",
            "ण्" to "टठडढ",
            "न्" to "तथदध",
            "म्" to "पफबभ",
        )
        for ((nasal, stops) in groups) {
            for (stop in stops) put("$nasal$stop", "\u0902$stop")
        }
    }

    override val headwordMarks = HeadwordMarks(
        marks = VEDIC_ACCENTS,
        bases = DEVANAGARI_LETTERS,
        everyHeadword = true,
        replacements = HOMORGANIC_NASAL_PAIRS,
        lemmasAsWritten = false,
        formsInScript = true,
    )

    /** ASCII S/s/5 read by OCR for avagraha ऽ between Devanagari characters becomes ऽ. */
    override fun ocrWord(text: String): String = AVAGRAHA_MISREAD.replace(text, "$1\u093D$2")

    /**
     * Drops prefix match lengths that cut mid-akshara (immediately before a combining mark or virama, or right after a
     * virama before a letter in a conjunct).
     */
    override fun shownMatchLengths(text: String, lengths: Set<Int>): Set<Int> {
        if (lengths.isEmpty()) return lengths
        return lengths.filterTo(HashSet()) { len ->
            if (len !in 1..text.length) return@filterTo false
            if (len == text.length) return@filterTo true
            val next = text.codePointAt(len)
            val nextType = Character.getType(next)
            if (nextType == Character.NON_SPACING_MARK.toInt() ||
                nextType == Character.COMBINING_SPACING_MARK.toInt() ||
                nextType == Character.ENCLOSING_MARK.toInt()
            ) {
                return@filterTo false
            }
            if (text[len - 1] == '\u094D' && Character.isLetter(next)) return@filterTo false
            true
        }
    }

    private const val VEDIC_ACCENTS = "\u0951\u0952\u0953\u0954" +
        "\u1CD0\u1CD1\u1CD2\u1CD3\u1CD4\u1CD5\u1CD6\u1CD7\u1CD8\u1CD9\u1CDA\u1CDB\u1CDC\u1CDD\u1CDE\u1CDF" +
        "\u1CE0\u1CE1\u1CE2\u1CE3\u1CE4\u1CE5\u1CE6\u1CE7\u1CE8\u1CE9\u1CEA\u1CEB\u1CEC\u1CED\u1CEE\u1CEF" +
        "\u1CF0\u1CF1\u1CF2\u1CF3\u1CF4\u1CF5\u1CF6\u1CF7\u1CF8\u1CF9\u1CFA\u1CFB\u1CFC\u1CFD\u1CFE\u1CFF"

    private val AVAGRAHA_MISREAD = Regex("([\u0900-\u097F])[Ss5]([\u0900-\u097F])")
}
