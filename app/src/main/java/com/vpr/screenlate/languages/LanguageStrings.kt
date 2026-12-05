package com.vpr.screenlate.languages

import androidx.annotation.StringRes
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.Language

/**
 * Popup font strings written for each language, so a name such as "Only for Japanese text" reads naturally in every
 * interface language.
 *
 * @property system the option for the phone's own font.
 * @property scriptOnly the switch that keeps an installed font to the language's text.
 * @property systemMissing the warning when the phone declares no font for the language; null where the page keeps the
 *   phone's default font.
 * @property catalogInfo the ⓘ next to the downloadable fonts; null for none.
 * @property weightInfo the ⓘ of the text weight while this is the only language.
 */
class FontStrings(
    @param:StringRes val system: Int,
    @param:StringRes val scriptOnly: Int,
    @param:StringRes val scriptOnlyHint: Int,
    @param:StringRes val systemMissing: Int?,
    @param:StringRes val catalogInfo: Int?,
    @param:StringRes val weightInfo: Int,
)

/** The switch that colors words by their pronunciation (`PopupAppearance.pronunciationColors`). */
class PronunciationColorStrings(
    @param:StringRes val label: Int,
    @param:StringRes val hint: Int,
)

/** Dictionary labels that differ by language: pitch accents and kanji are Japanese, others have transcriptions. */
class DictionaryStrings(
    @param:StringRes val pitchKind: Int,
    @param:StringRes val pitchCount: Int,
    @param:StringRes val kanjiKind: Int,
    @param:StringRes val kanjiCount: Int,
)

/**
 * Labels for dictionaries of the language with [code], an entry's or its dictionaries'; a dictionary without a language
 * keeps the Japanese ones.
 */
fun dictionaryStrings(code: String?): DictionaryStrings = when (if (code == null) Language.JAPANESE else Language.of(code) ?: Language.ofDictionaries(code)) {
    Language.JAPANESE -> DictionaryStrings(
        pitchKind = R.string.dictionaries_kind_pitch,
        pitchCount = R.string.dictionaries_count_pitches,
        kanjiKind = R.string.dictionaries_kind_kanji,
        kanjiCount = R.string.dictionaries_count_kanji,
    )
    Language.ENGLISH, Language.CHINESE, Language.KOREAN, Language.SPANISH, Language.FRENCH, Language.GERMAN, Language.ITALIAN, Language.PORTUGUESE, Language.POLISH, Language.TURKISH, Language.LATVIAN, Language.DUTCH, Language.CZECH, Language.INDONESIAN, Language.MALAY, Language.FILIPINO, Language.VIETNAMESE, Language.RUSSIAN,
    Language.CROATIAN, Language.SERBIAN, Language.UKRAINIAN, Language.BELARUSIAN, Language.GREEK, Language.HINDI, Language.BENGALI, Language.GEORGIAN, Language.ARMENIAN, Language.THAI, Language.KHMER, Language.ARABIC, Language.PERSIAN, Language.HEBREW, Language.KAZAKH, Language.KYRGYZ, Language.SWEDISH, Language.NORWEGIAN, Language.DANISH, Language.ROMANIAN, Language.LATIN, Language.LITHUANIAN, Language.SLOVAK, Language.SLOVENIAN, Language.ESPERANTO, Language.ALBANIAN, Language.SWAHILI, Language.WELSH, Language.IRISH, Language.SCOTTISH_GAELIC, Language.FINNISH, Language.HUNGARIAN, Language.ESTONIAN, Language.AZERBAIJANI, Language.UZBEK, Language.BULGARIAN, Language.MACEDONIAN, Language.MONGOLIAN, Language.MARATHI, Language.TAMIL, Language.TELUGU, Language.KANNADA, Language.CANTONESE, Language.TATAR, Language.BASHKIR, Language.ICELANDIC, Language.AFRIKAANS, Language.CATALAN, Language.GALICIAN, Language.URDU, Language.SANSKRIT, null,
    -> DictionaryStrings(
        pitchKind = R.string.dictionaries_kind_pronunciation,
        pitchCount = R.string.dictionaries_count_transcriptions,
        kanjiKind = R.string.dictionaries_kind_characters,
        kanjiCount = R.string.dictionaries_count_characters,
    )
}

/** The pronunciation color switch for this language; null for a language without such colors. */
val Language.pronunciationColorStrings: PronunciationColorStrings?
    get() = when (this) {
        Language.JAPANESE -> PronunciationColorStrings(R.string.popup_pitch_colors, R.string.popup_pitch_colors_hint)
        Language.CHINESE -> PronunciationColorStrings(R.string.popup_tone_colors, R.string.popup_tone_colors_hint)
        Language.CANTONESE -> PronunciationColorStrings(R.string.popup_tone_colors, R.string.popup_tone_colors_hint_yue)
        Language.ENGLISH, Language.KOREAN, Language.SPANISH, Language.FRENCH, Language.GERMAN, Language.ITALIAN, Language.PORTUGUESE, Language.POLISH, Language.TURKISH, Language.LATVIAN, Language.DUTCH, Language.CZECH, Language.INDONESIAN, Language.MALAY, Language.FILIPINO, Language.VIETNAMESE, Language.RUSSIAN,
        Language.CROATIAN, Language.SERBIAN, Language.UKRAINIAN, Language.BELARUSIAN, Language.GREEK, Language.HINDI, Language.BENGALI, Language.GEORGIAN, Language.ARMENIAN, Language.THAI, Language.KHMER, Language.ARABIC, Language.PERSIAN, Language.HEBREW, Language.KAZAKH, Language.KYRGYZ, Language.SWEDISH, Language.NORWEGIAN, Language.DANISH, Language.ROMANIAN, Language.LATIN, Language.LITHUANIAN, Language.SLOVAK, Language.SLOVENIAN, Language.ESPERANTO, Language.ALBANIAN, Language.SWAHILI, Language.WELSH, Language.IRISH, Language.SCOTTISH_GAELIC, Language.FINNISH, Language.HUNGARIAN, Language.ESTONIAN, Language.AZERBAIJANI, Language.UZBEK, Language.BULGARIAN, Language.MACEDONIAN, Language.MONGOLIAN, Language.MARATHI, Language.TAMIL, Language.TELUGU, Language.KANNADA, Language.TATAR, Language.BASHKIR, Language.ICELANDIC, Language.AFRIKAANS, Language.CATALAN, Language.GALICIAN, Language.URDU, Language.SANSKRIT -> null
    }

/**
 * Second lines under Anki's furigana markers in a field's + menu, by marker: what they give in a language whose
 * readings are not kana. Empty where the marker names say it (Japanese) or the markers are not offered.
 */
val Language.furiganaMarkerHints: Map<String, Int>
    get() = when (this) {
        Language.CHINESE -> mapOf(
            "furigana" to R.string.anki_marker_furigana_zh,
            "furigana-plain" to R.string.anki_marker_furigana_plain_zh,
            "sentence-furigana" to R.string.anki_marker_sentence_furigana_zh,
            "sentence-furigana-plain" to R.string.anki_marker_sentence_furigana_plain_zh,
        )
        Language.CANTONESE -> mapOf(
            "furigana" to R.string.anki_marker_furigana_yue,
            "furigana-plain" to R.string.anki_marker_furigana_plain_yue,
            "sentence-furigana" to R.string.anki_marker_sentence_furigana_yue,
            "sentence-furigana-plain" to R.string.anki_marker_sentence_furigana_plain_yue,
        )
        Language.RUSSIAN -> mapOf(
            "furigana" to R.string.anki_marker_furigana_ru,
            "furigana-plain" to R.string.anki_marker_furigana_plain_ru,
            "sentence-furigana" to R.string.anki_marker_sentence_furigana_ru,
            "sentence-furigana-plain" to R.string.anki_marker_sentence_furigana_plain_ru,
        )
        Language.JAPANESE, Language.ENGLISH, Language.KOREAN, Language.SPANISH, Language.FRENCH, Language.GERMAN, Language.ITALIAN, Language.PORTUGUESE, Language.POLISH, Language.TURKISH, Language.LATVIAN, Language.DUTCH, Language.CZECH, Language.INDONESIAN, Language.MALAY, Language.FILIPINO, Language.VIETNAMESE,
        Language.CROATIAN, Language.SERBIAN, Language.UKRAINIAN, Language.BELARUSIAN, Language.GREEK, Language.HINDI, Language.BENGALI, Language.GEORGIAN, Language.ARMENIAN, Language.THAI, Language.KHMER, Language.ARABIC, Language.PERSIAN, Language.HEBREW, Language.KAZAKH, Language.KYRGYZ, Language.SWEDISH, Language.NORWEGIAN, Language.DANISH, Language.ROMANIAN, Language.LATIN, Language.LITHUANIAN, Language.SLOVAK, Language.SLOVENIAN, Language.ESPERANTO, Language.ALBANIAN, Language.SWAHILI, Language.WELSH, Language.IRISH, Language.SCOTTISH_GAELIC, Language.FINNISH, Language.HUNGARIAN, Language.ESTONIAN, Language.AZERBAIJANI, Language.UZBEK, Language.BULGARIAN, Language.MACEDONIAN, Language.MONGOLIAN, Language.MARATHI, Language.TAMIL, Language.TELUGU, Language.KANNADA, Language.TATAR, Language.BASHKIR, Language.ICELANDIC, Language.AFRIKAANS, Language.CATALAN, Language.GALICIAN, Language.URDU, Language.SANSKRIT -> emptyMap()
    }

/** The switch for entries of the other characters of a found word (`LanguageSupport.hasCharacterEntries`). */
class CharacterEntryStrings(
    @param:StringRes val label: Int,
    @param:StringRes val hint: Int,
)

val Language.characterEntryStrings: CharacterEntryStrings
    get() = when (this) {
        Language.JAPANESE -> CharacterEntryStrings(R.string.lookup_single_kanji, R.string.lookup_single_kanji_hint)
        Language.ENGLISH, Language.CHINESE, Language.KOREAN, Language.SPANISH, Language.FRENCH, Language.GERMAN, Language.ITALIAN, Language.PORTUGUESE, Language.POLISH, Language.TURKISH, Language.LATVIAN, Language.DUTCH, Language.CZECH, Language.INDONESIAN, Language.MALAY, Language.FILIPINO, Language.VIETNAMESE, Language.RUSSIAN,
        Language.CROATIAN, Language.SERBIAN, Language.UKRAINIAN, Language.BELARUSIAN, Language.GREEK, Language.HINDI, Language.BENGALI, Language.GEORGIAN, Language.ARMENIAN, Language.THAI, Language.KHMER, Language.ARABIC, Language.PERSIAN, Language.HEBREW, Language.KAZAKH, Language.KYRGYZ, Language.SWEDISH, Language.NORWEGIAN, Language.DANISH, Language.ROMANIAN, Language.LATIN, Language.LITHUANIAN, Language.SLOVAK, Language.SLOVENIAN, Language.ESPERANTO, Language.ALBANIAN, Language.SWAHILI, Language.WELSH, Language.IRISH, Language.SCOTTISH_GAELIC, Language.FINNISH, Language.HUNGARIAN, Language.ESTONIAN, Language.AZERBAIJANI, Language.UZBEK, Language.BULGARIAN, Language.MACEDONIAN, Language.MONGOLIAN, Language.MARATHI, Language.TAMIL, Language.TELUGU, Language.KANNADA, Language.CANTONESE, Language.TATAR, Language.BASHKIR, Language.ICELANDIC, Language.AFRIKAANS, Language.CATALAN, Language.GALICIAN, Language.URDU, Language.SANSKRIT ->
            CharacterEntryStrings(R.string.lookup_single_characters, R.string.lookup_single_characters_hint)
    }

/** The name of one of `LanguageSupport.scriptTags`. */
@StringRes
fun scriptName(tag: String): Int = when (tag) {
    "zh-Hans" -> R.string.lookup_script_simplified
    "zh-Hant" -> R.string.lookup_script_traditional
    "yue-Hans" -> R.string.lookup_script_simplified
    "yue-HK" -> R.string.lookup_script_traditional
    else -> error("No name for the script $tag")
}

/** The hint under the choice of `LanguageSupport.scriptTags`: words found by their reading take the chosen script. */
@StringRes
fun scriptHint(language: Language): Int =
    if (language == Language.CANTONESE) R.string.lookup_script_hint_yue else R.string.lookup_script_hint

val Language.fontStrings: FontStrings
    get() = when (this) {
        Language.JAPANESE -> FontStrings(
            system = R.string.popup_font_system,
            scriptOnly = R.string.popup_font_script_only,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = R.string.popup_font_system_missing,
            catalogInfo = R.string.popup_font_proprietary,
            weightInfo = R.string.popup_text_weight_info,
        )
        Language.ENGLISH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_en,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.CHINESE -> FontStrings(
            system = R.string.popup_font_system_zh,
            scriptOnly = R.string.popup_font_script_only_zh,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = R.string.popup_font_proprietary_zh,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.KOREAN -> FontStrings(
            system = R.string.popup_font_system_ko,
            scriptOnly = R.string.popup_font_script_only_ko,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = R.string.popup_font_proprietary_ko,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.SPANISH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_es,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.FRENCH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_fr,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.GERMAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_de,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.ITALIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_it,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.PORTUGUESE -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_pt,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.POLISH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_pl,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.TURKISH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_tr,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.LATVIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_lv,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.DUTCH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_nl,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.CZECH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_cs,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.INDONESIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_id,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.MALAY -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ms,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.FILIPINO -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_tl,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.VIETNAMESE -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_vi,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.RUSSIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ru,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.CROATIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_hr,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.SERBIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_sr,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.UKRAINIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_uk,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.BELARUSIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_be,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.GREEK -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_el,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.HINDI -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_hi,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.BENGALI -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_bn,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.GEORGIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ka,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.ARMENIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_hy,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.THAI -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_th,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.KHMER -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_km,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.ARABIC -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ar,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.PERSIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_fa,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.HEBREW -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_he,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.KAZAKH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_kk,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.KYRGYZ -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ky,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.SWEDISH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_sv,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.NORWEGIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_no,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.DANISH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_da,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.ROMANIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ro,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.LATIN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_la,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.LITHUANIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_lt,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.SLOVAK -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_sk,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.SLOVENIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_sl,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.ESPERANTO -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_eo,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.ALBANIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_sq,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.SWAHILI -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_sw,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.WELSH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_cy,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.IRISH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ga,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.SCOTTISH_GAELIC -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_gd,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.FINNISH -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_fi,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.HUNGARIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_hu,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.ESTONIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_et,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.AZERBAIJANI -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_az,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.UZBEK -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_uz,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.BULGARIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_bg,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.MACEDONIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_mk,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.MONGOLIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_mn,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.MARATHI -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_mr,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.TAMIL -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ta,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.TELUGU -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_te,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.KANNADA -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_kn,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.CANTONESE -> FontStrings(
            system = R.string.popup_font_system_zh,
            scriptOnly = R.string.popup_font_script_only_yue,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = R.string.popup_font_proprietary_zh,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.TATAR -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_tt,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.BASHKIR -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ba,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.ICELANDIC -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_is,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.AFRIKAANS -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_af,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.CATALAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ca,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.GALICIAN -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_gl,
            scriptOnlyHint = R.string.popup_font_script_only_hint_any,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.URDU -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_ur,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
        Language.SANSKRIT -> FontStrings(
            system = R.string.popup_font_system_default,
            scriptOnly = R.string.popup_font_script_only_sa,
            scriptOnlyHint = R.string.popup_font_script_only_hint,
            systemMissing = null,
            catalogInfo = null,
            weightInfo = R.string.popup_text_weight_info_languages,
        )
    }
