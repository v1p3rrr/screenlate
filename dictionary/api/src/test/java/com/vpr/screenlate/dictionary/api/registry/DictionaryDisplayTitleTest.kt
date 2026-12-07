package com.vpr.screenlate.dictionary.api.registry

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DictionaryDisplayTitleTest {
    @Test
    fun `expands wiktionary variants with original pill badge in parentheses`() {
        assertThat(formatDictionaryDisplayTitle("wty-mn-ru"))
            .isEqualTo("Wiktionary: Mongolian–Russian (wty-mn-ru)")
        assertThat(formatDictionaryDisplayTitle("kty-ja-en"))
            .isEqualTo("Wiktionary: Japanese–English (kty-ja-en)")
        assertThat(formatDictionaryDisplayTitle("wty-ru-ipa"))
            .isEqualTo("Wiktionary: Russian IPA (wty-ru-ipa)")
        assertThat(formatDictionaryDisplayTitle("wty-ja-en-gloss"))
            .isEqualTo("Wiktionary short translations: Japanese–English (wty-ja-en-gloss)")
        assertThat(formatDictionaryDisplayTitle("wty-fi-en (forms)"))
            .isEqualTo("Wiktionary word forms: Finnish (wty-fi-en (forms))")
        assertThat(formatDictionaryDisplayTitle("wty-sh-en"))
            .isEqualTo("Wiktionary: Serbo-Croatian–English (wty-sh-en)")
        assertThat(formatDictionaryDisplayTitle("wty-yue-en"))
            .isEqualTo("Wiktionary: Cantonese–English (wty-yue-en)")
        assertThat(formatDictionaryDisplayTitle("wty-en-simple"))
            .isEqualTo("Wiktionary: English–Simple English (wty-en-simple)")
    }

    @Test
    fun `expands frequency, corpus, and bilingual catalog abbreviations`() {
        assertThat(formatDictionaryDisplayTitle("MonWN mn-en"))
            .isEqualTo("Mongolian WordNet: Mongolian–English (MonWN mn-en)")
        assertThat(formatDictionaryDisplayTitle("OpenRussian ru-en"))
            .isEqualTo("OpenRussian: Russian–English (OpenRussian ru-en)")
        assertThat(formatDictionaryDisplayTitle("PanLex ky-en"))
            .isEqualTo("PanLex: Kyrgyz–English (PanLex ky-en)")
        assertThat(formatDictionaryDisplayTitle("FreeDict sl-en"))
            .isEqualTo("FreeDict: Slovenian–English (FreeDict sl-en)")
        assertThat(formatDictionaryDisplayTitle("FreeDict eo-en"))
            .isEqualTo("ESPDIC: Esperanto–English (FreeDict eo-en)")
        assertThat(formatDictionaryDisplayTitle("Mueller 7 en-ru"))
            .isEqualTo("Mueller 7th Edition: English–Russian (Mueller 7 en-ru)")
        assertThat(formatDictionaryDisplayTitle("Monier-Williams sa-en"))
            .isEqualTo("Monier-Williams Dictionary: Sanskrit–English (Monier-Williams sa-en)")
        assertThat(formatDictionaryDisplayTitle("wordfreq ru"))
            .isEqualTo("Word frequency: Russian (wordfreq ru)")
        assertThat(formatDictionaryDisplayTitle("Leipzig Corpora Collection (mn)"))
            .isEqualTo("Leipzig Corpora Collection: Mongolian (Leipzig Corpora Collection (mn))")
        assertThat(formatDictionaryDisplayTitle("Thai National Corpus (th)"))
            .isEqualTo("Thai National Corpus: Thai (Thai National Corpus (th))")
        assertThat(formatDictionaryDisplayTitle("rime-cantonese (yue)"))
            .isEqualTo("Rime Cantonese frequency: Cantonese (rime-cantonese (yue))")
        assertThat(formatDictionaryDisplayTitle("KRDICT EN"))
            .isEqualTo("Korean Learners' Dictionary: Korean–English (KRDICT EN)")
        assertThat(formatDictionaryDisplayTitle("BÍN is"))
            .isEqualTo("Database of Modern Icelandic Inflections: Icelandic (BÍN is)")
        assertThat(formatDictionaryDisplayTitle("BÍN is (forms)"))
            .isEqualTo("Database of Modern Icelandic Inflections, word forms: Icelandic (BÍN is (forms))")
        assertThat(formatDictionaryDisplayTitle("BKRS zh-ru"))
            .isEqualTo("Big Chinese–Russian Dictionary: Chinese–Russian (BKRS zh-ru)")
    }

    @Test
    fun `expands named acronyms and handles revision suffixes while keeping known readable names untouched`() {
        assertThat(formatDictionaryDisplayTitle("BCCWJ"))
            .isEqualTo("Balanced Corpus of Contemporary Written Japanese (BCCWJ)")
        assertThat(formatDictionaryDisplayTitle("JLPT"))
            .isEqualTo("Japanese Language Proficiency Test Levels (JLPT)")
        assertThat(formatDictionaryDisplayTitle("JPDBv2"))
            .isEqualTo("JPDB Media Frequency (JPDBv2)")
        assertThat(formatDictionaryDisplayTitle("Conversation Corpus"))
            .isEqualTo("Corpus of Everyday Japanese Conversation (Conversation Corpus)")
        assertThat(formatDictionaryDisplayTitle("STDICT"))
            .isEqualTo("Standard Korean Language Dictionary (STDICT)")
        assertThat(formatDictionaryDisplayTitle("JA Wikipedia"))
            .isEqualTo("Japanese Wikipedia (JA Wikipedia)")
        assertThat(formatDictionaryDisplayTitle("Words.hk 粵典 [2025-01-01]"))
            .isEqualTo("Words.hk Cantonese Dictionary (Words.hk 粵典 [2025-01-01])")
        assertThat(formatDictionaryDisplayTitle("wty-mn-ru [2026-01-01]"))
            .isEqualTo("Wiktionary: Mongolian–Russian (wty-mn-ru [2026-01-01])")

        assertThat(formatDictionaryDisplayTitle("Jitendex.org")).isEqualTo("Jitendex.org")
        assertThat(formatDictionaryDisplayTitle("JMdict (Russian)")).isEqualTo("JMdict (Russian)")
        assertThat(formatDictionaryDisplayTitle("Kanjium Pitch Accents")).isEqualTo("Kanjium Pitch Accents")
        assertThat(formatDictionaryDisplayTitle("Колобок 400k")).isEqualTo("Колобок 400k")
        assertThat(formatDictionaryDisplayTitle("wty-zz-qq")).isEqualTo("wty-zz-qq")
    }
}
