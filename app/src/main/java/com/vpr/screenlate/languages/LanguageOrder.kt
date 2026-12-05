package com.vpr.screenlate.languages

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.core.common.language.support
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Orders and filters the full language lists shown on first run and in language settings. */
object LanguageOrder {
    /** Most widely studied pop-up dictionary and global L2 languages, shown above the alphabetical list. */
    val POPULAR: List<Language> = listOf(
        Language.JAPANESE,
        Language.ENGLISH,
        Language.CHINESE,
        Language.KOREAN,
        Language.SPANISH,
        Language.FRENCH,
        Language.GERMAN,
        Language.ITALIAN,
        Language.PORTUGUESE,
        Language.RUSSIAN,
        Language.ARABIC,
        Language.HINDI,
        Language.TURKISH,
    )

    private val DIACRITICS = "\\p{M}+".toRegex()
    private val POPULAR_RANK = POPULAR.withIndex().associate { (index, language) -> language to index }

    /** Popular languages first (in [POPULAR] order), followed by the remaining languages sorted by localized name. */
    data class Sections(
        val popular: List<Language>,
        val others: List<Language>,
    ) {
        val all: List<Language> get() = popular + others
    }

    /**
     * Splits [languages] into [Sections.popular] (preserving [POPULAR] order, with [primary] pinned first when given)
     * and [Sections.others] sorted via [Collator] for [locale].
     */
    fun partition(
        languages: Iterable<Language>,
        primary: Language? = null,
        locale: Locale = Locale.getDefault(),
    ): Sections {
        val unique = LinkedHashSet<Language>().apply { addAll(languages) }
        val popular = unique
            .filter { it in POPULAR_RANK || it == primary }
            .sortedBy { if (it == primary) -1 else POPULAR_RANK.getValue(it) }
        val collator = Collator.getInstance(locale)
        val others = unique
            .filter { it !in POPULAR_RANK && it != primary }
            .sortedWith { a, b -> collator.compare(a.displayName(locale), b.displayName(locale)) }
        return Sections(popular = popular, others = others)
    }

    /** Combined [Sections.all] list for [languages]. */
    fun ordered(
        languages: Iterable<Language>,
        primary: Language? = null,
        locale: Locale = Locale.getDefault(),
    ): List<Language> = partition(languages, primary, locale).all

    /**
     * Filters [languages] by [query] across localized name, English name, autonym, and ISO code (2+ characters),
     * sorted alphabetically via [Collator] for [locale].
     */
    fun filter(
        languages: Iterable<Language>,
        query: String,
        locale: Locale = Locale.getDefault(),
    ): List<Language> {
        val trimmed = query.trim()
        val collator = Collator.getInstance(locale)
        val unique = LinkedHashSet<Language>().apply { addAll(languages) }
        if (trimmed.isEmpty()) {
            return unique.sortedWith { a, b -> collator.compare(a.displayName(locale), b.displayName(locale)) }
        }
        val normalized = normalizeForSearch(trimmed)
        if (normalized.isEmpty()) return emptyList()
        return unique
            .filter { language -> matches(language, normalized, locale) }
            .sortedWith { a, b -> collator.compare(a.displayName(locale), b.displayName(locale)) }
    }

    private fun matches(language: Language, normalizedQuery: String, locale: Locale): Boolean {
        if (normalizedQuery.length >= 2 && normalizedQuery == language.code.lowercase(Locale.ROOT)) {
            return true
        }
        val localized = normalizeForSearch(language.displayName(locale))
        if (localized.contains(normalizedQuery)) return true
        val english = normalizeForSearch(language.displayName(Locale.ENGLISH))
        if (english.contains(normalizedQuery)) return true
        val autonym = normalizeForSearch(language.support.nameIn(Locale.forLanguageTag(language.code)))
        return autonym.contains(normalizedQuery)
    }

    private fun normalizeForSearch(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .lowercase(Locale.ROOT)
}
