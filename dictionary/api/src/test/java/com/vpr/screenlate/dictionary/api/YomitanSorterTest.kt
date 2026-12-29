package com.vpr.screenlate.dictionary.api

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.dictionary.api.model.FrequencyGroup
import com.vpr.screenlate.dictionary.api.model.FrequencyValue
import com.vpr.screenlate.dictionary.api.model.Glossary
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.TermEntry
import com.vpr.screenlate.dictionary.api.model.Transform
import org.junit.Test

class YomitanSorterTest {
    private val options = LookupOptions(frequencyDictionary = "Freq", frequencyOrder = FrequencyOrder.ASCENDING)

    @Test
    fun dictionaryFormsBreakEqualChainTiesOnlyForKazakh() {
        val rule = result("ал", matched = "алды", trace = 1, frequency = 1)
        val form = result("алу", matched = "алды", trace = 1, frequency = 900)
            .copy(trace = listOf(Transform("past", form = true)))
        for (language in Language.entries) {
            val sorted = YomitanSorter.sort(listOf(rule, form), options.copy(language = language), emptyList())
            val prefers = language in setOf(Language.KAZAKH, Language.TATAR, Language.BASHKIR)
            assertThat(sorted.first()).isEqualTo(if (prefers) form else rule)
            assertThat(language.support.preferDictionaryForms).isEqualTo(prefers)
        }
    }

    @Test
    fun formPreferencePreservesMatchSpellingAndChainLengthPriorities() {
        val form = result("алу", matched = "алды", trace = 1).copy(trace = listOf(Transform("past", form = true)))
        val plain = result("алды", matched = "алды")
        val longer = result("алдыға", matched = "алдыға", trace = 2)
        val written = result("ал", matched = "алды", trace = 1)
        val kazakh = options.copy(language = Language.KAZAKH)
        assertThat(YomitanSorter.sort(listOf(form, plain, longer), kazakh, emptyList()))
            .containsExactly(longer, plain, form).inOrder()
        assertThat(YomitanSorter.sort(listOf(form.copy(respelled = true), written), kazakh, emptyList()).first()).isEqualTo(written)
        assertThat(YomitanSorter.sort(listOf(form.copy(preprocessorSteps = 1), written), kazakh, emptyList()).first()).isEqualTo(written)
    }

    @Test
    fun longerMatchWins() {
        val short = result("食", matched = "食")
        val long = result("食べる", matched = "食べ")
        assertThat(sort(short, long)).containsExactly(long, short).inOrder()
    }

    @Test
    fun shorterDeinflectionChainWins() {
        val inflected = result("する", matched = "しない", trace = 1)
        val plain = result("市内", matched = "しない")
        assertThat(sort(inflected, plain)).containsExactly(plain, inflected).inOrder()
    }

    @Test
    fun spellingsFoundAsWrittenComeBeforeMoreFrequentOnesFoundWithoutTheirMarks() {
        val written = result("si", frequency = 26)
        // și, a form-of entry's lemma, is its own deinflected text, as the native lookup reports it.
        val withMarks = result("și", matched = "si", frequency = 3).copy(deinflected = "și")
        assertThat(sort(withMarks, written)).containsExactly(withMarks, written).inOrder()
        assertThat(sort(withMarks.copy(respelled = true), written))
            .containsExactly(written, withMarks.copy(respelled = true)).inOrder()
    }

    @Test
    fun rankFrequencyOrdersAscendingAndMissingFrequencyGoesLast() {
        val rare = result("a", frequency = 5000)
        val common = result("b", frequency = 12)
        val unknown = result("c")
        assertThat(sort(unknown, rare, common)).containsExactly(common, rare, unknown).inOrder()
    }

    @Test
    fun occurrenceFrequencyOrdersDescending() {
        val rare = result("a", frequency = 3)
        val common = result("b", frequency = 900)
        val sorted = YomitanSorter.sort(
            listOf(rare, common),
            options.copy(frequencyOrder = FrequencyOrder.DESCENDING),
            emptyList(),
        )
        assertThat(sorted).containsExactly(common, rare).inOrder()
    }

    @Test
    fun dictionaryPriorityBreaksFrequencyTies() {
        val second = result("a", dictionary = "Second", score = 10)
        val first = result("b", dictionary = "First")
        val sorted = YomitanSorter.sort(listOf(second, first), options, listOf("First", "Second"))
        assertThat(sorted).containsExactly(first, second).inOrder()
    }

    @Test
    fun primaryReadingComesFirst() {
        val other = result("日本", reading = "にっぽん", matched = "日本")
        val primary = result("日本", reading = "にほん", matched = "日")
        val sorted = YomitanSorter.sort(listOf(other, primary), options.copy(primaryReading = "にほん"), emptyList())
        assertThat(sorted.first()).isEqualTo(primary)
    }

    @Test
    fun remainingTiesGoToTheLongerTermThenTheTermTextThenMoreDefinitions() {
        val short = result("見", reading = "み", matched = "み")
        val fewer = result("見る", reading = "みる", matched = "み")
        val more = result("見る", reading = "める", matched = "み", definitions = 2)
        val otherText = result("観る", reading = "みる", matched = "み")
        val kana = result("みる", matched = "み")
        assertThat(sort(short, fewer, otherText, more, kana))
            .containsExactly(kana, more, fewer, otherText, short).inOrder()
    }

    @Test
    fun harmonicAndAverageFrequencySortSkipOccurrenceDictionaries() {
        fun multi(expression: String, jpdb: Int, bccwj: Int, occ: Int) = LookupResult(
            matched = "x",
            deinflected = "x",
            term = TermEntry(
                expression = expression,
                reading = "x",
                glossaries = listOf(Glossary("Dict", "[]")),
                frequencies = listOf(
                    FrequencyGroup("JPDB", listOf(FrequencyValue(jpdb))),
                    FrequencyGroup("BCCWJ", listOf(FrequencyValue(bccwj))),
                    FrequencyGroup("Occ", listOf(FrequencyValue(occ))),
                ),
            ),
        )
        // a: harmonic(100, 900) = 180, average(100, 900) = 500
        // b: harmonic(300, 300) = 300, average(300, 300) = 300
        val a = multi("a", 100, 900, 1)
        val b = multi("b", 300, 300, 99999)
        val modes = mapOf("JPDB" to "rank-based", "BCCWJ" to "rank-based", "Occ" to "occurrence-based")

        val byHarmonic = YomitanSorter.sort(
            listOf(b, a),
            LookupOptions(frequencyDictionary = FrequencySort.HARMONIC_TITLE, frequencyOrder = FrequencyOrder.ASCENDING),
            listOf("Dict"),
            modes,
        )
        assertThat(byHarmonic).containsExactly(a, b).inOrder()

        val byAverage = YomitanSorter.sort(
            listOf(a, b),
            LookupOptions(frequencyDictionary = FrequencySort.AVERAGE_TITLE, frequencyOrder = FrequencyOrder.ASCENDING),
            listOf("Dict"),
            modes,
        )
        assertThat(byAverage).containsExactly(b, a).inOrder()
    }

    @Test
    fun readinglessEntryDoesNotReceiveAggregateHarmonicRankAndRanksBelowEntryWithReading() {
        val withReading = result("感心", reading = "かんしん").copy(
            term = TermEntry(
                expression = "感心",
                reading = "かんしん",
                glossaries = listOf(Glossary("Dict", "[]")),
                frequencies = listOf(
                    FrequencyGroup("JPDB", listOf(FrequencyValue(2000))),
                    FrequencyGroup("BCCWJ", listOf(FrequencyValue(2200))),
                ),
            ),
        )
        val withoutReading = result("感心", reading = "感心").copy(
            term = TermEntry(
                expression = "感心",
                reading = "感心",
                glossaries = listOf(Glossary("Dict", "[]")),
                frequencies = listOf(
                    FrequencyGroup("JPDB", listOf(FrequencyValue(100))),
                ),
            ),
        )
        val modes = mapOf("JPDB" to "rank-based", "BCCWJ" to "rank-based")

        val sorted = YomitanSorter.sort(
            listOf(withoutReading, withReading),
            LookupOptions(frequencyDictionary = FrequencySort.HARMONIC_TITLE, frequencyOrder = FrequencyOrder.ASCENDING),
            listOf("Dict"),
            modes,
        )
        assertThat(sorted).containsExactly(withReading, withoutReading).inOrder()
    }

    @Test
    fun entryWithReadingRanksAboveReadinglessEntryAtEqualFrequency() {
        val withReading = result("感心", reading = "かんしん", frequency = 1000)
        val withoutReading = result("感心", reading = "感心", frequency = 1000)

        val sorted = YomitanSorter.sort(
            listOf(withoutReading, withReading),
            options,
            listOf("Dict"),
        )
        assertThat(sorted).containsExactly(withReading, withoutReading).inOrder()
    }

    @Test
    fun aggregateRankParsesLeadingDigitsFromDisplayAndSkipsNonPositiveOrNonDigit() {
        fun entry(expression: String, vararg values: FrequencyValue) = LookupResult(
            matched = "x",
            deinflected = "x",
            term = TermEntry(
                expression = expression,
                reading = "x",
                glossaries = listOf(Glossary("Dict", "[]")),
                frequencies = listOf(FrequencyGroup("JPDB", values.toList())),
            ),
        )
        val fromDisplay = entry("a", FrequencyValue(0, "42㋕"))
        val fromValue = entry("b", FrequencyValue(100, "100"))
        val invalidDisplay = entry("c", FrequencyValue(0, "no-digits"), FrequencyValue(-1, "-5"))
        val modes = mapOf("JPDB" to "rank-based")

        val sorted = YomitanSorter.sort(
            listOf(invalidDisplay, fromValue, fromDisplay),
            LookupOptions(frequencyDictionary = FrequencySort.HARMONIC_TITLE, frequencyOrder = FrequencyOrder.ASCENDING),
            listOf("Dict"),
            modes,
        )
        assertThat(sorted).containsExactly(fromDisplay, fromValue, invalidDisplay).inOrder()
    }

    @Test
    fun supplementaryPlaneIdeographWithSelfReadingIsTreatedAsReadingless() {
        val extB = "\uD840\uDC00" // U+20000 (CJK Unified Ideographs Extension B)
        val withReading = result(extB, reading = "てすと", frequency = 500)
        val withoutReading = result(extB, reading = extB, frequency = 500)

        val sorted = YomitanSorter.sort(
            listOf(withoutReading, withReading),
            options,
            listOf("Dict"),
        )
        assertThat(sorted).containsExactly(withReading, withoutReading).inOrder()
    }

    private fun sort(vararg results: LookupResult) = YomitanSorter.sort(results.toList(), options, listOf("Dict"))

    private fun result(
        expression: String,
        reading: String = expression,
        matched: String = expression,
        trace: Int = 0,
        frequency: Int? = null,
        dictionary: String = "Dict",
        score: Int = 0,
        definitions: Int = 1,
    ) = LookupResult(
        matched = matched,
        deinflected = if (trace > 0) expression else matched,
        trace = List(trace) { Transform("step$it") },
        term = TermEntry(
            expression = expression,
            reading = reading,
            score = score,
            glossaries = List(definitions) { Glossary(dictionary, "[]") },
            frequencies = frequency?.let { listOf(FrequencyGroup("Freq", listOf(FrequencyValue(it)))) }.orEmpty(),
        ),
    )
}
