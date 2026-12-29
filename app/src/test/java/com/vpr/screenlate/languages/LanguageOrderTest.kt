package com.vpr.screenlate.languages

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import java.text.Collator
import java.util.Locale
import org.junit.Test

class LanguageOrderTest {
    @Test
    fun popularLanguagesLeadInExactOrderFollowedByAlphabeticalOthers() {
        val sections = LanguageOrder.partition(Language.entries, primary = Language.JAPANESE, locale = Locale.ENGLISH)

        assertThat(sections.popular).containsExactly(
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
        ).inOrder()

        assertThat(sections.popular.size + sections.others.size).isEqualTo(Language.entries.size)
        assertThat(sections.others).containsNoneIn(sections.popular)

        val expectedOthers = sections.others.sortedWith(
            compareBy(Collator.getInstance(Locale.ENGLISH)) { it.displayName(Locale.ENGLISH) },
        )
        assertThat(sections.others).isEqualTo(expectedOthers)
    }

    @Test
    fun russianLocaleSortsRemainingLanguagesAlphabetically() {
        val ru = Locale.forLanguageTag("ru")
        val sections = LanguageOrder.partition(Language.entries, locale = ru)
        val expectedOthers = sections.others.sortedWith(
            compareBy(Collator.getInstance(ru)) { it.displayName(ru) },
        )
        assertThat(sections.others).isEqualTo(expectedOthers)
    }

    @Test
    fun subsetPartitionPreservesOrderAndOmitsExcludedLanguages() {
        val turnedOn = setOf(Language.JAPANESE, Language.ENGLISH, Language.AFRIKAANS)
        val candidates = Language.entries.filterNot { it in turnedOn }

        val sections = LanguageOrder.partition(candidates, locale = Locale.ENGLISH)

        assertThat(sections.popular.first()).isEqualTo(Language.CHINESE)
        assertThat(sections.popular).doesNotContain(Language.JAPANESE)
        assertThat(sections.popular).doesNotContain(Language.ENGLISH)
        assertThat(sections.others).doesNotContain(Language.AFRIKAANS)
    }

    @Test
    fun filterMatchesLocalizedEnglishAutonymDiacriticsAndExactIsoCode() {
        val ru = Locale.forLanguageTag("ru")

        assertThat(LanguageOrder.filter(Language.entries, "немец", ru)).contains(Language.GERMAN)
        assertThat(LanguageOrder.filter(Language.entries, "japanese", ru)).contains(Language.JAPANESE)
        assertThat(LanguageOrder.filter(Language.entries, "한국어", ru)).contains(Language.KOREAN)
        assertThat(LanguageOrder.filter(Language.entries, "francais", ru)).contains(Language.FRENCH)
        assertThat(LanguageOrder.filter(Language.entries, "yue", Locale.ENGLISH)).contains(Language.CANTONESE)
        assertThat(LanguageOrder.filter(Language.entries, "ko", ru)).contains(Language.KOREAN)

        // Single-letter queries must not match via 2-letter ISO codes like "ja".
        val singleLetter = LanguageOrder.filter(Language.entries, "а", ru)
        assertThat(singleLetter).doesNotContain(Language.JAPANESE)
    }

    @Test
    fun filterHandlesNoMatchesAndCombiningMarks() {
        assertThat(LanguageOrder.filter(Language.entries, "zzzzzz", Locale.ENGLISH)).isEmpty()
        assertThat(LanguageOrder.filter(Language.entries, "\u0301", Locale.ENGLISH)).isEmpty()
    }

    @Test
    fun languagesStatePrecomputesRestOnceAndLeavesItEmptyWhileLeftoversLoad() {
        val profiles = LanguageProfilesState.DEFAULT
        val loading = LanguagesState(profiles = profiles, leftovers = null)
        assertThat(loading.rest).isEmpty()

        val loaded = LanguagesState(profiles = profiles, leftovers = emptyList())
        assertThat(loaded.rest).isNotEmpty()
        assertThat(loaded.rest).doesNotContain(profiles.active)
        assertThat(loaded.rest).isSameInstanceAs(loaded.rest)
    }
}
