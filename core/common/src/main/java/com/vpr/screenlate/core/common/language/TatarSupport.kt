package com.vpr.screenlate.core.common.language

import com.vpr.screenlate.core.common.Language

/**
 * Yomitan has nothing for Tatar; the language bundle borrows Mongolian's capitalization and adds the app's ending
 * rules in two-way harmony, particle variants (та/тә → да/дә), and legacy 8-bit Cyrillic letters (ђ љ њ ћ ќ џ).
 * Headwords are also found with the Tatar letters written as their Russian twins (ә а, ө о, ү у, җ ж, ң н, һ х),
 * which OCR and a Russian keyboard give ([headwordMarks]); as in Kazakh, a Tatar letter written in a word finds only
 * the spellings with it. Beside a word's own entry, verb-ending results stay, while nominal-ending results stay only
 * when the stripped ending matches the stem's vowel harmony and final consonant and is written in Tatar's own letters
 * ([keepsRuleResultBesideEntry]).
 */
object TatarSupport : TurkicCyrillicSupport() {
    override val language = Language.TATAR
    override val glyph = "Т"
    override val codeLabel = "ТТ"
    override val wikidataId = "Q25285"
    override val languageTag = "tt"
    override val fontSample = "Бүген җылы язгы көн. Балалар мәктәптә яңа китаплар укыйлар."
    override val translationSample = "Бүген һава торышы яхшы. Паркка барабызмы?"
    override val audioTestWord = "китап"
    override val pronunciationSample = "китап → [kiˈtap]"
    override val flagCountries = listOf("ru-ta")
    override val preferDictionaryForms = true
    override val filtersRuleResultsBesideEntry = true
    override val fontLetters = "аәбвгдеёжҗзийклмнңоөпрстуүфхһцчшщъыьэюя"

    /** Tatar letters by the Russian ones that stand for them where a keyboard or OCR lacks them. */
    private val RUSSIAN_TWINS = mapOf(
        "ә" to "а", "ө" to "о", "ү" to "у", "җ" to "ж", "ң" to "н", "һ" to "х",
    )

    override val headwordMarks = HeadwordMarks(
        marks = "",
        bases = "",
        everyHeadword = true,
        replacements = RUSSIAN_TWINS + RUSSIAN_TWINS.entries.associate { (letter, twin) -> letter.uppercase() to twin.uppercase() },
    )

    /** Latin look-alikes in OCR's words (ə, h, ç, ş, ѳ, γ, ӊ) written as the Tatar Cyrillic letters. */
    override fun ocrWord(text: String): String = CyrillicLookAlikes.fix(text, TATAR_LOOK_ALIKES)

    /** Digit-joined ordinals (5нче, 1990нчы): also start lookup at the letters right after leading digits. */
    override fun partStarts(text: String, from: Int, to: Int): List<Int> {
        val starts = super.partStarts(text, from, to)
        if (from >= to || !text[from].isDigit()) return starts
        var i = from + 1
        while (i <= to && i < text.length && text[i].isDigit()) i++
        if (i <= to && i < text.length && text[i].isLetter()) return starts + i
        return starts
    }

    override fun keepsRuleResultBesideEntry(matched: String, headword: String, ruleIds: List<String>): Boolean =
        TurkicEntryFilter.keepsResultBesideEntry(
            matched = matched,
            headword = headword,
            ruleIds = ruleIds,
            nominalRuleSuffixes = NOMINAL_RULE_SUFFIXES,
            backVowels = BACK_VOWELS,
            frontVowels = FRONT_VOWELS,
            voiceless = VOICELESS,
            nasals = NASALS,
        )

    override val abbreviationsBeforeLowercase = setOf(
        "ел", "г", "ш", "һ.б", "б.э.к", "мең", "млн", "млрд", "рәс", "тат", "рус", "ингл",
    )

    private val TATAR_LOOK_ALIKES = mapOf(
        '\u0259' to '\u04D9', '\u018F' to '\u04D8',
        'h' to '\u04BB', 'H' to '\u04BA',
        '\u00E7' to '\u0497', '\u00C7' to '\u0496',
        '\u015F' to '\u0448', '\u015E' to '\u0428',
        '\u0473' to '\u04E9', '\u0472' to '\u04E8',
        '\u03B3' to '\u04AF', '\u04C8' to '\u04A3', '\u04C7' to '\u04A2',
    )

    private val BACK_VOWELS = setOf('а', 'ы', 'о', 'у', 'я', 'ё')
    private val FRONT_VOWELS = setOf('ә', 'е', 'и', 'ө', 'ү', 'э', 'ю')
    private val VOICELESS = setOf('п', 'ф', 'к', 'т', 'ш', 'щ', 'с', 'ч', 'х', 'ц')
    private val NASALS = setOf('м', 'н', 'ң')

    private val NOMINAL_RULE_SUFFIXES = mapOf(
        "question" to setOf("мы", "ме"),
        "plural" to setOf("лар", "ләр", "нар", "нәр"),
        "possessive 1sg" to setOf("ым", "ем", "м"),
        "possessive 2sg" to setOf("ың", "ең", "ң"),
        "possessive 3rd" to setOf("ы", "е", "сы", "се"),
        "possessive 1pl" to setOf("ыбыз", "ебез", "быз", "без"),
        "possessive 2pl" to setOf("ыгыз", "егез", "гыз", "гез"),
        "genitive" to setOf("ның", "нең"),
        "dative" to setOf("га", "гә", "ка", "кә", "на", "нә", "а", "ә"),
        "accusative" to setOf("ны", "не", "н"),
        "locative" to setOf("да", "дә", "та", "тә", "нда", "ндә"),
        "ablative" to setOf("дан", "дән", "тан", "тән", "нан", "нән", "ннан", "ннән"),
        "attributive locative" to setOf("дагы", "дәге", "тагы", "тәге", "ндагы", "ндәге"),
        "terminative" to setOf("гача", "гәчә", "кача", "кәчә"),
        "equative" to setOf("дай", "дәй", "тай", "тәй"),
        "manner" to setOf("ча", "чә"),
        "1sg" to setOf("мын", "мен", "м"),
        "2sg" to setOf("сың", "сең", "ң"),
        "1pl" to setOf("быз", "без"),
        "2pl" to setOf("сыз", "сез", "гыз", "гез"),
    )
}
