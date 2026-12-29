package com.vpr.screenlate.dictionary.api

import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.dictionary.api.model.FrequencyGroup
import com.vpr.screenlate.dictionary.api.model.LookupResult
import kotlin.math.floor

/**
 * Orders lookup results the way Yomitan does:
 * primary reading, longer match, fewer text normalizations, spellings found as written before those found only
 * without their marks ([LookupResult.respelled], the native lookup's own key), shorter deinflection chain, term
 * equal to the deinflected text, sort frequency, dictionary priority, score, longer term, term text, and more
 * definitions.
 *
 * Engines may already sort by most of these; this adds dictionary priority and makes the order independent of
 * the engine.
 */
object YomitanSorter {
    private class SortKey(
        val result: LookupResult,
        val isPrimary: Boolean,
        val matchedCodePoints: Int,
        val preprocessorSteps: Int,
        val respelled: Boolean,
        val traceSize: Int,
        val hasForm: Boolean,
        val exactMatch: Boolean,
        val frequency: Int?,
        val readingless: Boolean,
        val dictionaryIndex: Int,
        val score: Int,
        val expressionLength: Int,
        val expression: String,
        val glossariesSize: Int,
    )

    /**
     * @param dictionaryOrder term dictionary titles, highest priority first.
     * @param frequencyModes `"rank-based"` or `"occurrence-based"` by frequency dictionary title, used when sorting by
     *   [FrequencySort.HARMONIC_TITLE] or [FrequencySort.AVERAGE_TITLE] to exclude occurrence-based dictionaries.
     */
    fun sort(
        results: List<LookupResult>,
        options: LookupOptions,
        dictionaryOrder: List<String>,
        frequencyModes: Map<String, String> = emptyMap(),
    ): List<LookupResult> {
        if (results.size <= 1) return results
        val priority = dictionaryRank(dictionaryOrder)
        val frequencyDictionary = options.frequencyDictionary.takeIf { options.frequencyOrder != FrequencyOrder.DISABLED }
        val aggregate = FrequencySort.isAggregateTitle(frequencyDictionary)
        val descending = !aggregate && options.frequencyOrder == FrequencyOrder.DESCENDING
        val primaryReading = options.primaryReading
        val preferDictionaryForms = options.language.support.preferDictionaryForms

        fun frequency(result: LookupResult, readingless: Boolean): Int? {
            if (frequencyDictionary == null) return null
            if (aggregate && readingless) return null
            if (frequencyDictionary == FrequencySort.HARMONIC_TITLE) {
                return harmonicRank(result.term.frequencies, frequencyModes)
            }
            if (frequencyDictionary == FrequencySort.AVERAGE_TITLE) {
                return averageRank(result.term.frequencies, frequencyModes)
            }
            var best: Int? = null
            for (group in result.term.frequencies) {
                if (group.dictionary != frequencyDictionary) continue
                for (entry in group.values) {
                    val v = entry.value
                    if (v < 0) continue
                    best = when {
                        best == null -> v
                        descending -> maxOf(best, v)
                        else -> minOf(best, v)
                    }
                }
            }
            return best
        }

        fun dictionaryIndex(result: LookupResult): Int {
            var best = Int.MAX_VALUE
            for (glossary in result.term.glossaries) {
                val rank = priority[glossary.dictionary] ?: Int.MAX_VALUE
                if (rank < best) best = rank
            }
            return best
        }

        val keys = Array(results.size) { index ->
            val r = results[index]
            val readingless = r.isReadingless()
            SortKey(
                result = r,
                isPrimary = primaryReading != null && r.term.reading == primaryReading,
                matchedCodePoints = r.matched.codePointCount(0, r.matched.length),
                preprocessorSteps = r.preprocessorSteps,
                respelled = r.respelled,
                traceSize = r.trace.size,
                hasForm = preferDictionaryForms && r.trace.any { it.form },
                exactMatch = r.term.expression == r.deinflected,
                frequency = frequency(r, readingless),
                readingless = readingless,
                dictionaryIndex = dictionaryIndex(r),
                score = r.term.score,
                expressionLength = r.term.expression.length,
                expression = r.term.expression,
                glossariesSize = r.term.glossaries.size,
            )
        }
        keys.sortWith { a, b ->
            if (a.isPrimary != b.isPrimary) return@sortWith if (a.isPrimary) -1 else 1
            if (a.matchedCodePoints != b.matchedCodePoints) return@sortWith b.matchedCodePoints.compareTo(a.matchedCodePoints)
            if (a.preprocessorSteps != b.preprocessorSteps) return@sortWith a.preprocessorSteps.compareTo(b.preprocessorSteps)
            if (a.respelled != b.respelled) return@sortWith if (a.respelled) 1 else -1
            if (a.traceSize != b.traceSize) return@sortWith a.traceSize.compareTo(b.traceSize)
            if (a.hasForm != b.hasForm) return@sortWith if (a.hasForm) -1 else 1
            if (a.exactMatch != b.exactMatch) return@sortWith if (a.exactMatch) -1 else 1
            val freqCmp = compareFrequency(a.frequency, b.frequency, descending)
            if (freqCmp != 0) return@sortWith freqCmp
            if (a.readingless != b.readingless) return@sortWith if (a.readingless) 1 else -1
            if (a.dictionaryIndex != b.dictionaryIndex) return@sortWith a.dictionaryIndex.compareTo(b.dictionaryIndex)
            if (a.score != b.score) return@sortWith b.score.compareTo(a.score)
            if (a.expressionLength != b.expressionLength) return@sortWith b.expressionLength.compareTo(a.expressionLength)
            val exprCmp = a.expression.compareTo(b.expression)
            if (exprCmp != 0) return@sortWith exprCmp
            b.glossariesSize.compareTo(a.glossariesSize)
        }
        return ArrayList<LookupResult>(keys.size).apply {
            for (key in keys) add(key.result)
        }
    }

    /** Harmonic mean of rank-based frequency numbers, matching `note.js` (`{frequency-harmonic-rank}`). */
    fun harmonicRank(frequencies: List<FrequencyGroup>, frequencyModes: Map<String, String> = emptyMap()): Int? {
        var count = 0
        var sum = 0.0
        forEachRankNumber(frequencies, frequencyModes) { n ->
            count++
            sum += 1.0 / n
        }
        return if (count > 0 && sum > 0.0) floor(count / sum).toInt() else null
    }

    /** Arithmetic mean of rank-based frequency numbers, matching `note.js` (`{frequency-average-rank}`). */
    fun averageRank(frequencies: List<FrequencyGroup>, frequencyModes: Map<String, String> = emptyMap()): Int? {
        var count = 0
        var sum = 0L
        forEachRankNumber(frequencies, frequencyModes) { n ->
            count++
            sum += n.toLong()
        }
        return if (count > 0) (sum / count).toInt() else null
    }

    private inline fun forEachRankNumber(
        frequencies: List<FrequencyGroup>,
        frequencyModes: Map<String, String>,
        action: (Int) -> Unit,
    ) {
        for (group in frequencies) {
            if (!FrequencySort.isRankBased(frequencyModes[group.dictionary])) continue
            val first = group.values.firstOrNull() ?: continue
            val parsed = parseLeadingDigits(first.displayValue)
            val value = when {
                parsed > 0 -> parsed
                first.value > 0 -> first.value
                else -> continue
            }
            action(value)
        }
    }

    /** Parses leading ASCII digits without regex allocation; returns 0 when absent or overflowing [Int]. */
    private fun parseLeadingDigits(text: String): Int {
        var end = 0
        while (end < text.length && text[end] in '0'..'9') end++
        if (end == 0) return 0
        return text.substring(0, end).toIntOrNull() ?: 0
    }

    /** Terms with a frequency come before terms without one. */
    private fun compareFrequency(a: Int?, b: Int?, descending: Boolean): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        descending -> b.compareTo(a)
        else -> a.compareTo(b)
    }
}
