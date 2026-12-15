package com.vpr.screenlate.overlay.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.overlay.R
import java.util.Locale

/**
 * The round flags that stand for languages, made from circle-flags by `scripts/flags/circle_flags.py`. On e-ink the
 * language's [code] takes a flag's place: colors turn into greys there, and many flags would look alike.
 */
object Flags {
    private val regionNames = mapOf(
        "es-ct" to R.string.flag_region_es_ct,
        "es-ga" to R.string.flag_region_es_ga,
        "gb-wls" to R.string.flag_region_gb_wls,
        "gb-sct" to R.string.flag_region_gb_sct,
        "ru-ta" to R.string.flag_region_ru_ta,
        "ru-ba" to R.string.flag_region_ru_ba,
    )

    internal val allCountries: Set<String> get() = drawables.keys

    /** Name of a subdivision whose code cannot be resolved by [Locale]. */
    @StringRes
    fun regionNameRes(country: String): Int? = regionNames[country]

    fun countryName(context: Context, country: String, locale: Locale = Locale.getDefault()): String =
        regionNameRes(country)?.let(context::getString) ?: countryName(country, locale)

    private val drawables = mapOf(
        "jp" to R.drawable.flag_jp,
        "us" to R.drawable.flag_us,
        "gb" to R.drawable.flag_gb,
        "cn" to R.drawable.flag_cn,
        "kr" to R.drawable.flag_kr,
        "es" to R.drawable.flag_es,
        "fr" to R.drawable.flag_fr,
        "de" to R.drawable.flag_de,
        "it" to R.drawable.flag_it,
        "br" to R.drawable.flag_br,
        "pt" to R.drawable.flag_pt,
        "pl" to R.drawable.flag_pl,
        "tr" to R.drawable.flag_tr,
        "lv" to R.drawable.flag_lv,
        "nl" to R.drawable.flag_nl,
        "cz" to R.drawable.flag_cz,
        "id" to R.drawable.flag_id,
        "my" to R.drawable.flag_my,
        "ph" to R.drawable.flag_ph,
        "vn" to R.drawable.flag_vn,
        "ru" to R.drawable.flag_ru,
        "hr" to R.drawable.flag_hr,
        "rs" to R.drawable.flag_rs,
        "ua" to R.drawable.flag_ua,
        "by" to R.drawable.flag_by,
        "gr" to R.drawable.flag_gr,
        "in" to R.drawable.flag_in,
        "bd" to R.drawable.flag_bd,
        "ge" to R.drawable.flag_ge,
        "am" to R.drawable.flag_am,
        "th" to R.drawable.flag_th,
        "kh" to R.drawable.flag_kh,
        "sa" to R.drawable.flag_sa,
        "ir" to R.drawable.flag_ir,
        "il" to R.drawable.flag_il,
        "kz" to R.drawable.flag_kz,
        "kg" to R.drawable.flag_kg,
        "se" to R.drawable.flag_se,
        "no" to R.drawable.flag_no,
        "dk" to R.drawable.flag_dk,
        "ro" to R.drawable.flag_ro,
        "lang_la" to R.drawable.flag_lang_la,
        "lt" to R.drawable.flag_lt,
        "sk" to R.drawable.flag_sk,
        "si" to R.drawable.flag_si,
        "lang_eo" to R.drawable.flag_lang_eo,
        "al" to R.drawable.flag_al,
        "tz" to R.drawable.flag_tz,
        "gb-wls" to R.drawable.flag_gb_wls,
        "ie" to R.drawable.flag_ie,
        "gb-sct" to R.drawable.flag_gb_sct,
        "fi" to R.drawable.flag_fi,
        "hu" to R.drawable.flag_hu,
        "ee" to R.drawable.flag_ee,
        "az" to R.drawable.flag_az,
        "uz" to R.drawable.flag_uz,
        "bg" to R.drawable.flag_bg,
        "mk" to R.drawable.flag_mk,
        "mn" to R.drawable.flag_mn,
        "hk" to R.drawable.flag_hk,
        "ru-ta" to R.drawable.flag_ru_ta,
        "ru-ba" to R.drawable.flag_ru_ba,
        "is" to R.drawable.flag_is,
        "za" to R.drawable.flag_za,
        "es-ct" to R.drawable.flag_es_ct,
        "es-ga" to R.drawable.flag_es_ga,
        "pk" to R.drawable.flag_pk,
        "au" to R.drawable.flag_au,
        "ca" to R.drawable.flag_ca,
        "mx" to R.drawable.flag_mx,
        "ar" to R.drawable.flag_ar,
        "co" to R.drawable.flag_co,
        "tw" to R.drawable.flag_tw,
        "mo" to R.drawable.flag_mo,
        "sg" to R.drawable.flag_sg,
        "be" to R.drawable.flag_be,
        "ch" to R.drawable.flag_ch,
        "at" to R.drawable.flag_at,
        "eg" to R.drawable.flag_eg,
        "ma" to R.drawable.flag_ma,
        "ae" to R.drawable.flag_ae,
        "af" to R.drawable.flag_af,
        "tj" to R.drawable.flag_tj,
        "bn" to R.drawable.flag_bn,
        "lk" to R.drawable.flag_lk,
        "md" to R.drawable.flag_md,
        "ke" to R.drawable.flag_ke,
        "ad" to R.drawable.flag_ad,
        "na" to R.drawable.flag_na,
        "ba" to R.drawable.flag_ba,
        "me" to R.drawable.flag_me,
    )

    /** The flag of [country] (or of a language, `lang_la`); null for a country without one. */
    @DrawableRes
    fun drawable(country: String): Int? = drawables[country]

    /** The flag [state] gives [language]. */
    @DrawableRes
    fun of(state: LanguageProfilesState, language: Language): Int? = drawable(state.flagCountry(language))

    /** The letters shown instead of a flag, and on a flag that another language shows too ([FlagCodes]). */
    fun code(language: Language): String = language.support.codeLabel

    /**
     * The country's name in [locale], or the language's for a language's own flag, for a flag's choice and TalkBack. A
     * region's flag (`gb-wls`), which locales do not name, gives its code.
     */
    fun countryName(country: String, locale: Locale = Locale.getDefault()): String =
        if (country.startsWith(LANGUAGE_FLAG)) {
            Locale.forLanguageTag(country.removePrefix(LANGUAGE_FLAG)).getDisplayLanguage(locale)
        } else if ('-' in country) {
            country.uppercase(Locale.ROOT)
        } else {
            Locale.Builder().setRegion(country.uppercase(Locale.ROOT)).build().getDisplayCountry(locale)
        }

    /** The prefix of a language's own flag in `LanguageSupport.flagCountries`: Latin's laurel wreath, `lang_la`. */
    private const val LANGUAGE_FLAG = "lang_"
}

/**
 * Which flags carry their language's [Flags.code] on a badge: a flag that another language the app offers shows too,
 * turned on or not, with the user's flag choices in [state] ([LanguageProfilesState.flagCountry]). Hindi, Marathi,
 * Tamil, Telugu and Kannada all show India's flag, so each carries its code wherever it is drawn, also with no other
 * of them on screen.
 */
class FlagCodes(state: LanguageProfilesState = LanguageProfilesState.DEFAULT) {
    private val countries: Map<Language, String> = Language.entries.associateWith(state::flagCountry)
    private val shownBy: Map<String, List<Language>> = countries.keys.groupBy(countries::getValue)

    /**
     * Whether [language]'s flag of [country] carries its code: another language shows that flag. [country] is the flag
     * [language] shows unless a flag to choose is drawn.
     */
    fun coded(language: Language, country: String = countries.getValue(language)): Boolean =
        shownBy[country].orEmpty().any { it != language }

    override fun equals(other: Any?): Boolean = other is FlagCodes && other.countries == countries

    override fun hashCode(): Int = countries.hashCode()
}
