package com.vpr.screenlate.core.common.language

import com.vpr.screenlate.core.common.Language

/**
 * Galician: Yomitan has no descriptor, so the language bundle borrows Portuguese's capitalization and adds the app's
 * demonstrative contractions (`desta → esta`, `noutro → outro`), kept only when the word has no entry of its own
 * ([inflectionRulesOnlyWithoutEntry]), and folds marks at import (`á é í ñ ó ú ü`). Lookups fall back to Spanish
 * ([fallbackLanguage]).
 */
object GalicianSupport : SpacedLanguageSupport() {
    override val language = Language.GALICIAN
    override val glyph = "G"
    override val ocrScript = OcrScript.LATIN
    override val wikidataId = "Q9307"
    override val languageTag = "gl"
    override val fontSample = "O pingüín xogaba feliz co queixo e o kiwi baixo a lúa galega."
    override val translationSample = "Hoxe fai bo tempo. Imos dar un paseo?"
    override val audioTestWord = "auga"
    override val pronunciationSample = "auga → /ˈaw.ɣɐ/"
    override val flagCountries = listOf("es-ga")
    override val systemFonts = LATIN_SYSTEM_FONTS
    override val fontSubsets = LATIN_EXT_FONT_SUBSETS
    override val fontLetters = "áéíñóúü"
    override val foldsMarks = true
    override val fallbackLanguage = Language.SPANISH
    override val inflectionRulesOnlyWithoutEntry = true
    override val defaultAudioSources = listOf("WIKTIONARY", "LINGUA_LIBRE", "TEXT_TO_SPEECH")
    override val quotePairs = CatalanSupport.quotePairs

    override val abbreviations = setOf(
        "sr", "sra", "srta", "dr", "dra", "st", "sta", "núm", "páx", "p.ex", "a.c", "d.c",
    )

    override val abbreviationsBeforeLowercase = setOf("etc")
}
