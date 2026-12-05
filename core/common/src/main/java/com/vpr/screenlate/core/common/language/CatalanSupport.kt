package com.vpr.screenlate.core.common.language

import com.vpr.screenlate.core.common.Language

/**
 * Catalan: Yomitan has no descriptor, so the language bundle borrows Portuguese's capitalization and adds apostrophe
 * variants, folding marks at import (`à ç è é í ï ò ó ú ü`). Proclitic elisions (`l'aigua`, `d'or`) start a new word
 * after the apostrophe; the punt volat `·` keeps `l·l` inside one word ([wordConnectors]), and variants typed or
 * read with `. - • ‧ ⋅ ∙` or `ŀl` are normalized in [spellingVariants]. OCR words read as `ll` are tried as `l·l`
 * when unfound ([misreadSpellings]).
 */
object CatalanSupport : SpacedLanguageSupport() {
    override val language = Language.CATALAN
    override val glyph = "C"
    override val ocrScript = OcrScript.LATIN
    override val wikidataId = "Q7026"
    override val languageTag = "ca"
    override val fontSample = "Jove xef, porti whisky amb quinze glaçons d’hidrogen, coi!"
    override val translationSample = "Avui fa bon temps. Anem a fer una passejada?"
    override val audioTestWord = "aigua"
    override val pronunciationSample = "aigua → /ˈaj.ɣwə/"
    override val flagCountries = listOf("es-ct")
    override val systemFonts = LATIN_SYSTEM_FONTS
    override val fontSubsets = LATIN_EXT_FONT_SUBSETS
    override val fontLetters = "àçèéíïòóúü"
    override val foldsMarks = true
    override val defaultAudioSources = listOf("LINGUA_LIBRE", "WIKTIONARY", "TEXT_TO_SPEECH")
    override val elisions = setOf("l", "d", "s", "m", "t", "n")
    override val wordConnectors = super.wordConnectors + '·'
    override val quotePairs = mapOf('«' to '»', '“' to '”', '‘' to '’', '(' to ')', '[' to ']')

    override val abbreviations = setOf(
        "dl", "dt", "dc", "dj", "dv", "ds", "dg", "sr", "sra", "srta", "dr", "dra", "st", "sta", "núm", "pàg",
        "aprox", "p.ex", "il·lm", "il·lma",
    )

    override val abbreviationsBeforeLowercase = setOf("etc")

    override fun spellingVariants(text: MappedText): List<MappedText> {
        val normalized = text
            .replace(GEMINI_DOT_LOWER, "$1·$2")
            .replace(COMPAT_ELE_MIDDLE_LOWER, "l·l")
            .replace(COMPAT_ELE_MIDDLE_UPPER_BOTH, "L·L")
            .replace(COMPAT_ELE_MIDDLE_UPPER_FIRST, "L·l")
        val base = super.spellingVariants(normalized)
        return if (normalized.text != text.text) (listOf(normalized) + base).distinctBy { it.text } else base
    }

    override fun misreadSpellings(text: String): List<MappedText> {
        val word = text.takeWhile { it.isLetter() || it == '·' }
        val variants = ArrayList<MappedText>()
        var index = 0
        var count = 0
        while (index + 1 < word.length && count < MISREAD_PLACES) {
            val first = word[index]
            val second = word[index + 1]
            if ((first == 'l' || first == 'L') && (second == 'l' || second == 'L')) {
                val spelled = text.substring(0, index + 1) + '·' + text.substring(index + 1)
                variants += MappedText(spelled, IntArray(spelled.length) { if (it <= index) it + 1 else it })
                count++
                index += 2
            } else {
                index++
            }
        }
        return variants
    }

    private const val MISREAD_PLACES = 3
    private val GEMINI_DOT_LOWER = Regex("([lL])[.\\-•‧⋅∙]([lL])")
    private val COMPAT_ELE_MIDDLE_LOWER = Regex("ŀl")
    private val COMPAT_ELE_MIDDLE_UPPER_BOTH = Regex("ĿL")
    private val COMPAT_ELE_MIDDLE_UPPER_FIRST = Regex("Ŀl")
}
