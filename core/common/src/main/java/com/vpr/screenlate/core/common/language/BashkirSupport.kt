package com.vpr.screenlate.core.common.language

import com.vpr.screenlate.core.common.Language

/**
 * Yomitan has nothing for Bashkir; the language bundle borrows Mongolian's capitalization and adds the app's ending
 * rules with rounding harmony and Bashkir's ҡ ғ ҙ ҫ letters. Headwords are also found with Bashkir letters written as
 * their Russian twins (ә а, ө о, ү у, ҡ к, ғ г, ҙ з, ҫ с, ң н, һ х), which OCR and a Russian keyboard give
 * ([headwordMarks]). Beside a word's own entry, verb-ending results stay, while nominal-ending results stay only when
 * the stripped ending matches the stem's vowel harmony and final consonant and is written in Bashkir's own letters
 * ([keepsRuleResultBesideEntry]).
 */
object BashkirSupport : TurkicCyrillicSupport() {
    override val language = Language.BASHKIR
    override val glyph = "Б"
    override val codeLabel = "БА"
    override val wikidataId = "Q13389"
    override val languageTag = "ba"
    override val fontSample = "Бөгөн яҡты яҙғы көн. Балалар мәктәптә яңы китаптар уҡыйҙар."
    override val translationSample = "Бөгөн һауа торошо яҡшы. Паркка барабыҙмы?"
    override val audioTestWord = "китап"
    override val pronunciationSample = "китап → [kiˈtɑp]"
    override val flagCountries = listOf("ru-ba")
    override val preferDictionaryForms = true
    override val filtersRuleResultsBesideEntry = true
    override val defaultAudioSources = listOf("WIKTIONARY", "LINGUA_LIBRE", "TEXT_TO_SPEECH")
    override val fontLetters = "аәбвгғдҙеёжзийкҡлмнңоөпрсҫтуүфхһцчшщъыьэюя"

    /** Bashkir letters by the Russian ones that stand for them where a keyboard or OCR lacks them. */
    private val RUSSIAN_TWINS = mapOf(
        "ә" to "а", "ө" to "о", "ү" to "у", "ҡ" to "к", "ғ" to "г",
        "ҙ" to "з", "ҫ" to "с", "ң" to "н", "һ" to "х",
    )

    override val headwordMarks = HeadwordMarks(
        marks = "",
        bases = "",
        everyHeadword = true,
        replacements = RUSSIAN_TWINS + RUSSIAN_TWINS.entries.associate { (letter, twin) -> letter.uppercase() to twin.uppercase() },
    )

    /** Latin and Turkish look-alikes in OCR's words (Ç→Ҫ, ç→ҫ, ə, h, ѳ, γ) written as Bashkir Cyrillic letters. */
    override fun ocrWord(text: String): String = CyrillicLookAlikes.fix(text, BASHKIR_LOOK_ALIKES)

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
        "й", "йй", "б", "бб", "ҡ", "һ.б", "б.э.т", "мең", "млн", "млрд", "обл", "р-н", "башҡ", "урыҫ", "ингл",
    )

    private val BASHKIR_LOOK_ALIKES = mapOf(
        '\u00C7' to '\u04AA', '\u00E7' to '\u04AB',
        '\u0259' to '\u04D9', '\u018F' to '\u04D8',
        'h' to '\u04BB', 'H' to '\u04BA',
        '\u0473' to '\u04E9', '\u0472' to '\u04E8',
        '\u03B3' to '\u04AF', '\u04C8' to '\u04A3', '\u04C7' to '\u04A2',
    )

    private val BACK_VOWELS = setOf('а', 'ы', 'о', 'у', 'я', 'ё')
    private val FRONT_VOWELS = setOf('ә', 'е', 'и', 'ө', 'ү', 'э', 'ю')
    private val VOICELESS = setOf('п', 'ф', 'ҡ', 'к', 'т', 'ш', 'щ', 'ҫ', 'с', 'ч', 'х', 'ц')
    private val NASALS = setOf('м', 'н', 'ң')

    private val NOMINAL_RULE_SUFFIXES = mapOf(
        "question" to setOf("мы", "ме", "мо", "мө"),
        "plural" to setOf("лар", "ләр", "лор", "лөр", "дар", "дәр", "дор", "дөр", "тар", "тәр", "тор", "төр", "ҙар", "ҙәр", "ҙор", "ҙөр", "нар", "нәр", "нор", "нөр"),
        "possessive 1sg" to setOf("ым", "ем", "ом", "өм", "м"),
        "possessive 2sg" to setOf("ың", "ең", "оң", "өң", "ң"),
        "possessive 3rd" to setOf("ы", "е", "о", "ө", "һы", "һе", "һо", "һө"),
        "possessive 1pl" to setOf("ыбыҙ", "ебеҙ", "обоҙ", "өбөҙ", "быҙ", "беҙ", "боҙ", "бөҙ"),
        "possessive 2pl" to setOf("ығыҙ", "егеҙ", "оғоҙ", "өгөҙ", "ғыҙ", "геҙ", "ғоҙ", "гөҙ"),
        "genitive" to setOf("ның", "нең", "ноң", "нөң", "дың", "дең", "доң", "дөң", "тың", "тең", "тоң", "төң", "ҙың", "ҙең", "ҙоң", "ҙөң"),
        "dative" to setOf("ға", "гә", "ҡа", "кә", "го", "гө", "на", "нә", "а", "ә"),
        "accusative" to setOf("ны", "не", "но", "нө", "ды", "де", "до", "дө", "ты", "те", "то", "тө", "ҙы", "ҙе", "ҙо", "ҙө", "н"),
        "locative" to setOf("ла", "лә", "да", "дә", "та", "тә", "ҙа", "ҙә", "нда", "ндә"),
        "ablative" to setOf("нан", "нән", "дан", "дән", "тан", "тән", "ҙан", "ҙән", "ндан", "ндән"),
        "attributive locative" to setOf("лағы", "ләге", "дағы", "дәге", "тағы", "тәге", "ҙағы", "ҙәге", "ндағы", "ндәге"),
        "until" to setOf("ғаса", "гәсә", "ҡаса", "кәсә"),
        "equative" to setOf("лай", "ләй", "дай", "дәй", "тай", "тәй", "ҙай", "ҙәй"),
        "manner" to setOf("са", "сә"),
        "1sg" to setOf("мын", "мен", "мон", "мөн", "м"),
        "2sg" to setOf("һың", "һең", "һоң", "һөң", "ң"),
        "1pl" to setOf("быҙ", "беҙ", "боҙ", "бөҙ"),
        "2pl" to setOf("һығыҙ", "һегеҙ", "һоғоҙ", "һөгөҙ", "ғыҙ", "геҙ", "ғоҙ", "гөҙ"),
    )
}
