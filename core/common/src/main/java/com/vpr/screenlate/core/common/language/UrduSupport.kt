package com.vpr.screenlate.core.common.language

import com.vpr.screenlate.core.common.Language

/**
 * Urdu, written right to left in the Arabic script (Nastaliq). The bundle normalizes Arabic kaf, yeh and heh variants
 * and zero-width non-joiners (`urduLetters`) and strips vowel marks, while [headwordMarks] keys every headword and
 * form in-script with those replacements. Both the Arabic question mark `؟` and the Urdu full stop `۔` end sentences.
 */
object UrduSupport : SpacedLanguageSupport() {
    override val language = Language.URDU
    override val glyph = "ا"
    override val ocrScript = OcrScript.ARABIC
    override val wikidataId = "Q1617"
    override val languageTag = "ur"
    override val rightToLeft = true
    override val defaultScanLength = 24
    override val fontSample = "آج موسم اچھا ہے؛ «کیا حال ہے؟» اردو نستعلیق رسم الخط۔"
    override val translationSample = "آج موسم اچھا ہے۔ کیا ہم سیر کے لیے چلیں؟"
    override val audioTestWord = "پانی"
    override val pronunciationSample = "پانی → /pɑː.niː/"
    override val flagCountries = listOf("pk", "in")
    override val sentenceTerminators = setOf('.', '۔', '!', '?', '؟', '…', '\n')
    override val quotePairs = mapOf('“' to '”', '‘' to '’', '«' to '»', '(' to ')', '[' to ']')
    override val defaultAudioSources = listOf("LINGUA_LIBRE", "WIKTIONARY", "TEXT_TO_SPEECH")
    override val systemFonts = ArabicSupport.systemFonts
    override val fontSubsets = setOf(ARABIC_FONT_SUBSET)
    override val fontLetters = "آابپتٹثجچحخدڈذرڑزژسشصضطظعغفقکگلمنںوہھءیے"

    private val URDU_LETTERS = mapOf(
        "ك" to "ک",
        "ي" to "ی",
        "ى" to "ی",
        "ه" to "ہ",
        "ة" to "ہ",
        "ۀ" to "ہ",
    )

    override val headwordMarks = HeadwordMarks(
        marks = ARABIC_VOWEL_MARKS,
        bases = ARABIC_LETTERS,
        everyHeadword = true,
        replacements = URDU_LETTERS + ("\u200C" to ""),
        lemmasAsWritten = false,
        formsInScript = true,
    )

    override val recordingMarks = ARABIC_VOWEL_MARKS

    override fun ocrWord(text: String): String = text.replace('ك', 'ک').replace('ي', 'ی').replace('ى', 'ی')

    override fun speechText(term: String, reading: String): String = term

    override fun frequencyWord(word: String): String =
        URDU_LETTERS.entries.fold(word) { result, (from, to) -> result.replace(from, to) }

    override fun frequencySpellings(word: String): List<String> =
        listOf(word.replace("\u200C", "")).filter { it != word }
}
