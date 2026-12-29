package com.vpr.screenlate.dictionary.api

import com.vpr.screenlate.core.common.language.LanguageSupport
import com.vpr.screenlate.core.common.language.MappedText
import com.vpr.screenlate.core.common.language.SearchResolution
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.TermEntry

/**
 * The result as the language shows it: the reading without notations a dictionary adds, and a word reached through a
 * form-of entry that only spells it in another script (`LanguageSupport.spellingFormTags`) under the spelling that was
 * read. Applies before [LookupResult.inSource], while [LookupResult.matched] is still the searched text.
 */
internal fun LookupResult.asShown(support: LanguageSupport): LookupResult {
    val reading = support.displayReading(term.reading)
    val respelled = trace.size == 1 && trace[0].name in support.spellingFormTags
    if (!respelled) return if (reading == term.reading) this else copy(term = term.copy(reading = reading))
    return copy(
        deinflected = matched,
        trace = emptyList(),
        otherTraces = emptyList(),
        term = term.copy(expression = matched, reading = reading),
    )
}

/**
 * The engine's results for [variant] of [source] as the lookup shows them ([asShown], [LookupResult.inSource]). In a
 * language looked up by words, a match that ends before a combining mark is left out: Yomitan's word resolution takes
 * a stress or tone mark typed apart for the end of a word, which would look up ко in ко́шка and hoa in hoà.
 */
internal fun List<LookupResult>.fromVariant(source: String, variant: MappedText, support: LanguageSupport): List<LookupResult> =
    filterNot { support.searchResolution == SearchResolution.WORD && it.endsBeforeMark(variant.text) }
        .map { it.asShown(support).inSource(source, variant) }

/** Whether a combining mark of [text] follows the match. */
private fun LookupResult.endsBeforeMark(text: String): Boolean {
    if (matched.length >= text.length) return false
    return when (Character.getType(text.codePointAt(matched.length))) {
        Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }
}

/**
 * The result without its chains of steps that go through a form-of entry with one of [tags]
 * (`LanguageSupport.ignoredFormTags`); null when every chain does, so the result is left out.
 */
internal fun LookupResult.withoutChainsThrough(tags: Set<String>): LookupResult? {
    if (tags.isEmpty()) return this
    val chains = listOf(trace) + otherTraces
    val kept = chains.filterNot { chain -> chain.any { it.name in tags } }
    return when {
        kept.size == chains.size -> this
        kept.isEmpty() -> null
        else -> copy(trace = kept.first(), otherTraces = kept.drop(1))
    }
}

/**
 * The result as [support] shows it: null for a headword it leaves out ([LanguageSupport.showsHeadword]), else
 * [withoutChainsThrough] its ignored form tags.
 */
internal fun LookupResult.shownBy(support: LanguageSupport): LookupResult? =
    takeIf { support.showsHeadword(term.expression) }?.withoutChainsThrough(support.ignoredFormTags)

internal fun TermEntry.isReadingless(): Boolean {
    if (reading.isEmpty()) return true
    if (reading == expression) {
        var i = 0
        while (i < expression.length) {
            val cp = Character.codePointAt(expression, i)
            if (Character.isIdeographic(cp)) return true
            i += Character.charCount(cp)
        }
    }
    return false
}

internal fun LookupResult.isReadingless(): Boolean = term.isReadingless()

/**
 * Results of the same word (expression and reading, see [LanguageSupport.normalizeReading]) as one entry in the place
 * of the first: a respelled word ([asShown]) meets the dictionaries that list its spelling itself, spellings of the
 * text may find a word twice, and dictionaries space readings differently. Definitions, frequencies and
 * pronunciations of the later ones join it unless it has them already.
 */
internal fun List<LookupResult>.mergeSameWords(dictionaryOrder: List<String>, support: LanguageSupport): List<LookupResult> {
    val unambiguousReadings = groupBy { it.term.expression }
        .mapValues { (_, results) ->
            results.filterNot { it.isReadingless() }
                .map { support.normalizeReading(it.term.reading) }
                .distinct()
        }
        .filterValues { it.size == 1 }
        .mapValues { it.value.first() }

    val rank = dictionaryRank(dictionaryOrder)
    val merged = LinkedHashMap<Pair<String, String>, LookupResult>()
    for (result in this) {
        val reading = if (!result.isReadingless()) {
            support.normalizeReading(result.term.reading)
        } else {
            unambiguousReadings[result.term.expression] ?: support.normalizeReading(result.term.reading)
        }
        val key = result.term.expression to reading
        val existing = merged[key]
        merged[key] = if (existing == null) {
            if (result.isReadingless()) {
                unambiguousReadings[result.term.expression]?.let { targetReading ->
                    result.copy(term = result.term.copy(reading = targetReading))
                } ?: result
            } else {
                result
            }
        } else {
            existing.joined(result.term, rank)
        }
    }
    return merged.values.toList()
}

/**
 * Merges entries with the same matched prefix, normalized reading and identical primary-dictionary glossary content
 * into one entry (Yomitan's `merge` grouping mode). The highest-ranked entry stays primary; distinct expressions of
 * merged entries are listed in [TermEntry.alternativeExpressions].
 */
internal fun List<LookupResult>.mergeSpellingVariants(
    dictionaryOrder: List<String>,
    support: LanguageSupport,
): List<LookupResult> {
    if (size < 2) return this
    val rank = dictionaryRank(dictionaryOrder)
    fun mergeKey(result: LookupResult): Triple<String, String, List<Pair<String, String>>>? {
        val reading = support.normalizeReading(result.term.reading.ifEmpty { result.term.expression })
        if (reading.isEmpty()) return null
        val primary = result.term.glossaries.minByOrNull { rank[it.dictionary] ?: Int.MAX_VALUE }?.dictionary ?: return null
        val primaryContents = result.term.glossaries
            .filter { it.dictionary == primary }
            .map { it.dictionary to it.content }
        return Triple(result.matched, reading, primaryContents)
    }
    val merged = LinkedHashMap<Any, LookupResult>()
    for ((index, result) in withIndex()) {
        val key: Any = mergeKey(result) ?: index
        val existing = merged[key]
        if (existing == null) {
            merged[key] = result
        } else {
            val alt = result.term.expression
            val alts = if (alt != existing.term.expression && alt !in existing.term.alternativeExpressions) {
                existing.term.alternativeExpressions + alt
            } else {
                existing.term.alternativeExpressions
            }
            val combined = existing.joined(result.term, rank, dedupeByContent = true)
            merged[key] = combined.copy(term = combined.term.copy(alternativeExpressions = alts))
        }
    }
    return merged.values.toList()
}

/**
 * With [LookupSettings.fixedScript][com.vpr.screenlate.dictionary.api.settings.LookupSettings.fixedScript]: a word
 * written in another script than [tag] gives way to the same word in [tag] where the lookup found that too (the text in
 * [tag] is looked up as well), which takes its place and its definitions. Words no dictionary spells in [tag] stay.
 */
internal fun List<LookupResult>.inScript(
    tag: String,
    support: LanguageSupport,
    dictionaryOrder: List<String>,
): List<LookupResult> {
    if (size < 2) return this
    val rank = dictionaryRank(dictionaryOrder)
    val byExpressionAndReading = HashMap<Pair<String, String>, Int>(size * 2)
    val normalizedReadings = Array(size) { i -> support.normalizeReading(this[i].term.reading) }
    for (i in indices) {
        val result = this[i]
        byExpressionAndReading.putIfAbsent(result.term.expression to normalizedReadings[i], i)
    }
    // Keyed by the shown word; it takes the first place of itself and the words it replaces.
    val shown = LinkedHashMap<LookupResult, LookupResult>()
    for (i in indices) {
        val result = this[i]
        val script = support.scriptOf(result.term.expression)
        val target = if (script == null || script == tag) {
            result
        } else {
            val reading = normalizedReadings[i]
            val spellings = support.inScript(MappedText.identity(result.term.expression), tag)
            var found: LookupResult? = null
            var bestIndex = Int.MAX_VALUE
            for (spelling in spellings) {
                val idx = byExpressionAndReading[spelling.text to reading] ?: continue
                // Preserve first-occurrence tie-breaking when multiple spellings match.
                if (idx < bestIndex) {
                    bestIndex = idx
                    found = this[idx]
                }
            }
            found ?: result
        }
        val current = shown[target]
        shown[target] = when {
            current == null -> if (target === result) result else target.joined(result.term, rank)
            target === result -> current
            else -> current.joined(result.term, rank)
        }
    }
    return shown.values.toList()
}

/**
 * [expression] read as [reading] spelled in the script [tag], for Anki's script markers: [expression] itself when it is
 * written in [tag]; otherwise the first of its likely conversions ([LanguageSupport.inScript]), and of [expression]
 * itself where it is written alike in both scripts, that [listed] finds as a word with the same reading. Characters
 * with several forms are different words (干 gān: 乾 "dry", 幹 gàn "to do"), so the reading rules out some. Without
 * such a word, the most likely conversion, or [expression] where it is written alike in both.
 */
internal suspend fun spelling(
    expression: String,
    reading: String,
    tag: String,
    support: LanguageSupport,
    listed: suspend (String) -> List<LookupResult>,
): String {
    val script = support.scriptOf(expression)
    if (script == tag) return expression
    val conversions = support.inScript(MappedText.identity(expression), tag).map { it.text }
    if (conversions.isEmpty()) return expression
    val candidates = if (script == null) conversions + expression else conversions
    val key = support.normalizeReading(support.displayReading(reading))
    return candidates.firstOrNull { candidate ->
        listed(candidate).any {
            it.term.expression == candidate && support.normalizeReading(support.displayReading(it.term.reading)) == key
        }
    } ?: if (script == null) expression else conversions.first()
}

internal fun dictionaryRank(dictionaryOrder: List<String>): Map<String, Int> =
    HashMap<String, Int>(dictionaryOrder.size * 2).apply {
        dictionaryOrder.forEachIndexed { index, title -> put(title, index) }
    }

/** This result with [other]'s definitions, frequencies and pronunciations that it lacks. */
private fun LookupResult.joined(
    other: TermEntry,
    rank: Map<String, Int>,
    dedupeByContent: Boolean = false,
): LookupResult {
    val glossaries = if (dedupeByContent) {
        val existingKeys = term.glossaries.mapTo(HashSet(term.glossaries.size * 2)) { it.dictionary to it.content }
        other.glossaries.filter { (it.dictionary to it.content) !in existingKeys }
    } else {
        val existingGlossaries = HashSet(term.glossaries)
        other.glossaries.filter { it !in existingGlossaries }
    }
    val existingFreqDicts = if (term.frequencies.isEmpty()) emptySet() else term.frequencies.mapTo(HashSet()) { it.dictionary }
    val frequencies = other.frequencies.filter { it.dictionary !in existingFreqDicts }
    val existingPitchDicts = if (term.pitches.isEmpty()) emptySet() else term.pitches.mapTo(HashSet()) { it.dictionary }
    val pitches = other.pitches.filter { it.dictionary !in existingPitchDicts }
    if (glossaries.isEmpty() && frequencies.isEmpty() && pitches.isEmpty()) return this
    val targetReading = if (term.isReadingless()) {
        other.reading.ifEmpty { term.reading }
    } else {
        term.reading
    }
    return copy(
        term = term.copy(
            reading = targetReading,
            glossaries = (term.glossaries + glossaries).sortedBy { rank[it.dictionary] ?: Int.MAX_VALUE },
            frequencies = term.frequencies + frequencies,
            pitches = term.pitches + pitches,
        ),
    )
}
