package com.vpr.screenlate.core.anki.note

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import kotlin.math.abs

/** A non-blank paragraph from a scan's text layout, identified by its stable [paragraphIndex]. */
data class ContextParagraph(val paragraphIndex: Int, val text: String)

/** Stable UTF-16 position inside a specific paragraph of a layout. */
data class SourceEndpoint(val paragraphIndex: Int, val utf16Offset: Int)

/** Stable source span across one or more paragraphs in the same layout. */
data class SourceSpan(val start: SourceEndpoint, val end: SourceEndpoint)

/** One boundary-stepping segment inside the sentence editor. */
data class SentenceSegment(
    val paragraphIndex: Int,
    val startOffset: Int,
    val endOffset: Int,
    val text: String,
    val isParagraphStart: Boolean,
    val containsTarget: Boolean,
)

/** Result of resolving a manually edited sentence into cloze parts. */
data class ManualSentenceResolution(
    val sentence: Sentence,
    val wordFound: Boolean,
    val wordStartOffset: Int?,
)

/** Assembled sentence together with its exact source span and cloze offset. */
data class AssembledSentence(
    val sentence: Sentence,
    val span: SourceSpan,
    val wordStartOffset: Int?,
    val wordFound: Boolean,
)

/**
 * Pure segmentation, paragraph-joining, and manual-cloze logic for the popup sentence editor.
 *
 * Guarantees that an untouched default selection matches [Sentence.extract] byte-for-byte, that boundary stepping
 * preserves exact punctuation and source offsets without rematching, and that stored [SourceSpan] endpoints stay valid
 * when additional neighboring paragraphs are loaded.
 */
object SentenceSegments {
    /** Hard safety cap on saved sentence length to keep furigana parsing and network actions bounded. */
    const val MAX_SENTENCE_CHARS = 2_000

    /** Soft cap on total loaded preview context characters for "Load more". */
    const val MAX_PREVIEW_CHARS = 6_000

    /** Per-side cap on loaded neighbor characters so a huge paragraph on one side does not block the opposite side. */
    const val MAX_SIDE_PREVIEW_CHARS = MAX_PREVIEW_CHARS / 2

    /** Default number of neighboring paragraphs loaded on each side of the target paragraph. */
    const val INITIAL_NEIGHBOR_RADIUS = 2

    private val LINE_BREAK_RUN = Regex("[\r\n\u2028\u2029]+")
    private const val APOSTROPHES = "'’"

    /**
     * Joins two non-empty paragraph texts using [language]'s paragraph join separator, preserving punctuation and
     * avoiding duplicate whitespace. For CJK languages whose separator is empty, inserts a space if ASCII/Latin
     * alphanumerics meet across the break.
     */
    fun joinParagraphs(previous: String, next: String, language: Language): String {
        if (previous.isEmpty()) return next
        if (next.isEmpty()) return previous
        val sep = separatorBetween(previous, next, language)
        return previous + sep + next
    }

    /** The separator inserted between [previous] and [next] across a paragraph or collapsed line break. */
    fun separatorBetween(previous: String, next: String, language: Language): String {
        if (previous.isEmpty() || next.isEmpty()) return ""
        if (isSpace(previous.last()) || isSpace(next.first())) return ""
        val sep = language.support.paragraphJoinSeparator
        if (sep.isNotEmpty()) return sep
        return if (isAsciiAlphaNum(previous.codePointBefore(previous.length)) && isAsciiAlphaNum(next.codePointAt(0))) {
            " "
        } else {
            ""
        }
    }

    /**
     * Normalizes manually entered or pasted text by collapsing all line breaks into a single line using [language]'s
     * paragraph join separator and trimming outer whitespace, while keeping internal combining marks and joiners.
     */
    fun normalizeManualText(raw: String, language: Language): String {
        if (raw.isEmpty()) return ""
        val pieces = LINE_BREAK_RUN.split(raw)
        if (pieces.size == 1) return raw.trim { isSpace(it) }
        val out = StringBuilder(raw.length)
        for (piece in pieces) {
            val cleaned = piece.trim { isHorizontalSpace(it) }
            if (cleaned.isEmpty()) continue
            if (out.isNotEmpty()) {
                out.append(separatorBetween(out.toString(), cleaned, language))
            }
            out.append(cleaned)
        }
        return out.toString().trim { isSpace(it) }
    }

    /**
     * True if [text] contains at least one visible, meaningful code point (not solely whitespace, control, or
     * invisible format characters such as zero-width spaces or bidi isolates).
     */
    fun isMeaningfulText(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val type = Character.getType(cp)
            val ignorable = Character.isWhitespace(cp) ||
                type == Character.SPACE_SEPARATOR.toInt() ||
                type == Character.LINE_SEPARATOR.toInt() ||
                type == Character.PARAGRAPH_SEPARATOR.toInt() ||
                type == Character.CONTROL.toInt() ||
                type == Character.FORMAT.toInt() ||
                type == Character.UNASSIGNED.toInt()
            if (!ignorable) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /**
     * Resolves manually edited text into a [Sentence] with deterministic cloze rematching.
     *
     * For spaced scripts, requires whole-word boundaries so short words never highlight inside unrelated words.
     * For unspaced scripts, respects script cluster boundaries ([LanguageSupport.isValidMatchBoundary]). When multiple
     * occurrences match, picks the one closest to [expectedOffset], tie-breaking to the earlier occurrence.
     */
    fun resolveManualSentence(
        rawInput: String,
        originalBody: String,
        expectedOffset: Int,
        language: Language,
    ): ManualSentenceResolution {
        val normalized = normalizeManualText(rawInput, language)
        if (originalBody.isEmpty() || normalized.isEmpty()) {
            return ManualSentenceResolution(Sentence("", "", normalized), wordFound = false, wordStartOffset = null)
        }
        val support = language.support
        val spaced = support.wordSeparator.isNotEmpty()
        fun findBestMatch(ignoreCase: Boolean): Int {
            var bestIndex = -1
            var bestDistance = Int.MAX_VALUE
            var searchFrom = 0
            while (searchFrom <= normalized.length - originalBody.length) {
                val found = normalized.indexOf(originalBody, searchFrom, ignoreCase = ignoreCase)
                if (found < 0) break
                val end = found + originalBody.length
                val valid = if (spaced) {
                    isWholeWordMatch(normalized, found, end)
                } else {
                    support.isValidMatchBoundary(normalized, found) && support.isValidMatchBoundary(normalized, end)
                }
                if (valid) {
                    val distance = abs(found - expectedOffset)
                    // Strict `<` breaks ties in favor of the earlier occurrence.
                    if (distance < bestDistance) {
                        bestDistance = distance
                        bestIndex = found
                    }
                }
                searchFrom = found + 1
            }
            return bestIndex
        }
        var bestIndex = findBestMatch(ignoreCase = false)
        if (bestIndex < 0 && spaced) {
            bestIndex = findBestMatch(ignoreCase = true)
        }
        if (bestIndex < 0) {
            return ManualSentenceResolution(Sentence("", "", normalized), wordFound = false, wordStartOffset = null)
        }
        val matchedBody = normalized.substring(bestIndex, bestIndex + originalBody.length)
        return ManualSentenceResolution(
            sentence = Sentence(
                prefix = normalized.substring(0, bestIndex),
                body = matchedBody,
                suffix = normalized.substring(bestIndex + originalBody.length),
            ),
            wordFound = true,
            wordStartOffset = bestIndex,
        )
    }

    /**
     * Resolves a saved [SourceSpan] against [allParagraphs] for the current [extracted] word without building full UI
     * preview state. When [extracted]'s word lies inside [span], preserves exact source offsets; if the user previously
     * shrunk the span so it excludes another word in the same original sentence, degrades safely via
     * [resolveManualSentence].
     */
    fun resolveBoundaries(
        allParagraphs: List<ContextParagraph>,
        targetParagraphIndex: Int,
        extracted: ExtractedSentence,
        span: SourceSpan,
        language: Language,
        variantMatched: String? = null,
    ): AssembledSentence? {
        val startListIdx = allParagraphs.indexOfFirst { it.paragraphIndex == span.start.paragraphIndex }
        val endListIdx = allParagraphs.indexOfFirst { it.paragraphIndex == span.end.paragraphIndex }
        if (startListIdx < 0 || endListIdx < 0 || startListIdx > endListIdx) return null
        val targetListIdx = allParagraphs.indexOfFirst { it.paragraphIndex == targetParagraphIndex }
        val assembled = StringBuilder()
        var wordStartInAssembled: Int? = null
        var wordEndInAssembled: Int? = null
        for (listIdx in startListIdx..endListIdx) {
            val paragraph = allParagraphs[listIdx]
            val pText = paragraph.text
            val from = if (listIdx == startListIdx) span.start.utf16Offset.coerceIn(0, pText.length) else 0
            val to = if (listIdx == endListIdx) span.end.utf16Offset.coerceIn(from, pText.length) else pText.length
            var trimStart = from
            var trimEnd = to
            while (trimStart < trimEnd && isSpace(pText[trimStart])) trimStart++
            while (trimEnd > trimStart && isSpace(pText[trimEnd - 1])) trimEnd--
            if (trimStart >= trimEnd) continue
            val mapped = appendCollapsedSlice(
                out = assembled,
                paragraph = pText,
                sliceStart = trimStart,
                sliceEnd = trimEnd,
                language = language,
                targetWordStart = if (listIdx == targetListIdx) extracted.wordStart else null,
                targetWordEnd = if (listIdx == targetListIdx) extracted.wordEnd else null,
            )
            if (mapped != null) {
                wordStartInAssembled = mapped.first
                wordEndInAssembled = mapped.second
            }
        }
        val text = assembled.toString()
        if (text.isEmpty()) return null
        if (wordStartInAssembled != null && wordEndInAssembled != null) {
            val prefix = text.substring(0, wordStartInAssembled)
            val rawBody = text.substring(wordStartInAssembled, wordEndInAssembled)
            val repaired = variantMatched?.let { language.support.hyphenBreakVariant(rawBody, it) }
            val suffix = text.substring(wordEndInAssembled)
            return AssembledSentence(
                sentence = Sentence(prefix, repaired ?: rawBody, suffix),
                span = span,
                wordStartOffset = wordStartInAssembled,
                wordFound = true,
            )
        }
        val manual = resolveManualSentence(text, extracted.sentence.body, extracted.sentence.prefix.length, language)
        return AssembledSentence(
            sentence = manual.sentence,
            span = span,
            wordStartOffset = manual.wordStartOffset,
            wordFound = manual.wordFound,
        )
    }

    /**
     * Interactive boundary-stepping model over [allParagraphs], starting with ±[INITIAL_NEIGHBOR_RADIUS] paragraphs
     * around [targetParagraphIndex] and supporting incremental loading at either edge.
     */
    class Session(
        val allParagraphs: List<ContextParagraph>,
        val targetParagraphIndex: Int,
        val extracted: ExtractedSentence,
        val language: Language,
        val variantMatched: String? = null,
        initialSpan: SourceSpan? = null,
    ) {
        val targetListIndex: Int = allParagraphs.indexOfFirst { it.paragraphIndex == targetParagraphIndex }
            .also { require(it >= 0) { "Target paragraph $targetParagraphIndex not present in context" } }

        private val paragraphByIndex: Map<Int, String> = allParagraphs.associate { it.paragraphIndex to it.text }

        var loadedStartListIndex: Int = (targetListIndex - INITIAL_NEIGHBOR_RADIUS).coerceAtLeast(0)
            private set
        var loadedEndListIndex: Int = (targetListIndex + INITIAL_NEIGHBOR_RADIUS).coerceAtMost(allParagraphs.lastIndex)
            private set

        var segments: List<SentenceSegment> = emptyList()
            private set
        var defaultStartSeg: Int = 0
            private set
        var defaultEndSeg: Int = 0
            private set
        var targetSegStart: Int = 0
            private set
        var targetSegEnd: Int = 0
            private set

        var selectedStartSeg: Int = 0
            private set
        var selectedEndSeg: Int = 0
            private set

        init {
            if (initialSpan != null) {
                val spanStartIdx = allParagraphs.indexOfFirst { it.paragraphIndex == initialSpan.start.paragraphIndex }
                val spanEndIdx = allParagraphs.indexOfFirst { it.paragraphIndex == initialSpan.end.paragraphIndex }
                if (spanStartIdx >= 0) loadedStartListIndex = minOf(loadedStartListIndex, spanStartIdx)
                if (spanEndIdx >= 0) loadedEndListIndex = maxOf(loadedEndListIndex, spanEndIdx)
            }
            rebuildSegments(preserveSpan = initialSpan)
        }

        val currentSpan: SourceSpan
            get() = SourceSpan(
                start = SourceEndpoint(segments[selectedStartSeg].paragraphIndex, segments[selectedStartSeg].startOffset),
                end = SourceEndpoint(segments[selectedEndSeg].paragraphIndex, segments[selectedEndSeg].endOffset),
            )

        val defaultSpan: SourceSpan
            get() = SourceSpan(
                start = SourceEndpoint(segments[defaultStartSeg].paragraphIndex, segments[defaultStartSeg].startOffset),
                end = SourceEndpoint(segments[defaultEndSeg].paragraphIndex, segments[defaultEndSeg].endOffset),
            )

        val isAtDefault: Boolean
            get() = selectedStartSeg == defaultStartSeg && selectedEndSeg == defaultEndSeg

        val canExpandStart: Boolean get() = selectedStartSeg > 0
        val canShrinkStart: Boolean get() = selectedStartSeg < targetSegStart
        val canShrinkEnd: Boolean get() = selectedEndSeg > targetSegEnd
        val canExpandEnd: Boolean get() = selectedEndSeg < segments.lastIndex

        val loadedCharCount: Int
            get() = (loadedStartListIndex..loadedEndListIndex).sumOf { allParagraphs[it].text.length }

        private val beforeLoadedCharCount: Int
            get() = (loadedStartListIndex until targetListIndex).sumOf { allParagraphs[it].text.length }

        private val afterLoadedCharCount: Int
            get() = ((targetListIndex + 1)..loadedEndListIndex).sumOf { allParagraphs[it].text.length }

        val canLoadMoreBefore: Boolean
            get() = loadedStartListIndex > 0 && beforeLoadedCharCount < MAX_SIDE_PREVIEW_CHARS

        val canLoadMoreAfter: Boolean
            get() = loadedEndListIndex < allParagraphs.lastIndex && afterLoadedCharCount < MAX_SIDE_PREVIEW_CHARS

        val canExpandStartOrLoad: Boolean get() = canExpandStart || canLoadMoreBefore
        val canExpandEndOrLoad: Boolean get() = canExpandEnd || canLoadMoreAfter

        fun expandStart(): Boolean {
            if (!canExpandStart) return false
            selectedStartSeg--
            return true
        }

        /** Expands the start boundary by one segment, auto-loading preceding paragraphs (skipping empty ones) if at edge. */
        fun expandStartOrLoad(): Boolean {
            if (canExpandStart) return expandStart()
            while (!canExpandStart && loadMoreBefore()) {
                // Keep loading if a neighbor paragraph yielded 0 trimmed segments.
            }
            return expandStart()
        }

        fun shrinkStart(): Boolean {
            if (!canShrinkStart) return false
            selectedStartSeg++
            return true
        }

        fun shrinkEnd(): Boolean {
            if (!canShrinkEnd) return false
            selectedEndSeg--
            return true
        }

        fun expandEnd(): Boolean {
            if (!canExpandEnd) return false
            selectedEndSeg++
            return true
        }

        /** Expands the end boundary by one segment, auto-loading following paragraphs (skipping empty ones) if at edge. */
        fun expandEndOrLoad(): Boolean {
            if (canExpandEnd) return expandEnd()
            while (!canExpandEnd && loadMoreAfter()) {
                // Keep loading if a neighbor paragraph yielded 0 trimmed segments.
            }
            return expandEnd()
        }

        /**
         * Adjusts selection boundaries when the user taps a preview segment directly:
         * tapping outside expands to that segment; tapping an outer selected edge excludes it;
         * tapping an inner selected segment before/after the looked-up word pulls that edge to it.
         */
        fun toggleSegment(index: Int): Boolean {
            if (index !in segments.indices) return false
            return when {
                index < selectedStartSeg -> {
                    selectedStartSeg = index
                    true
                }
                index > selectedEndSeg -> {
                    selectedEndSeg = index
                    true
                }
                index == selectedStartSeg && canShrinkStart -> {
                    selectedStartSeg++
                    true
                }
                index == selectedEndSeg && canShrinkEnd -> {
                    selectedEndSeg--
                    true
                }
                index in (selectedStartSeg + 1) until targetSegStart -> {
                    selectedStartSeg = index
                    true
                }
                index in (targetSegEnd + 1) until selectedEndSeg -> {
                    selectedEndSeg = index
                    true
                }
                else -> false
            }
        }

        fun resetToDefault() {
            selectedStartSeg = defaultStartSeg
            selectedEndSeg = defaultEndSeg
        }

        fun loadMoreBefore(): Boolean {
            if (!canLoadMoreBefore) return false
            val span = currentSpan
            loadedStartListIndex--
            rebuildSegments(preserveSpan = span)
            return true
        }

        fun loadMoreAfter(): Boolean {
            if (!canLoadMoreAfter) return false
            val span = currentSpan
            loadedEndListIndex++
            rebuildSegments(preserveSpan = span)
            return true
        }

        /** Assembles the currently selected boundary range into an exact [AssembledSentence]. */
        fun assemble(): AssembledSentence = assembleRange(selectedStartSeg, selectedEndSeg)

        fun assembleRange(startSeg: Int, endSeg: Int): AssembledSentence {
            val s = startSeg.coerceIn(0, segments.lastIndex)
            val e = endSeg.coerceIn(s, segments.lastIndex)
            val span = SourceSpan(
                start = SourceEndpoint(segments[s].paragraphIndex, segments[s].startOffset),
                end = SourceEndpoint(segments[e].paragraphIndex, segments[e].endOffset),
            )
            val assembled = StringBuilder()
            var wordStartInAssembled: Int? = null
            var wordEndInAssembled: Int? = null

            var i = s
            while (i <= e) {
                val pIdx = segments[i].paragraphIndex
                var j = i
                while (j + 1 <= e && segments[j + 1].paragraphIndex == pIdx) j++
                val pText = paragraphByIndex.getValue(pIdx)
                val sliceStart = segments[i].startOffset
                val sliceEnd = segments[j].endOffset
                val mapped = appendCollapsedSlice(
                    out = assembled,
                    paragraph = pText,
                    sliceStart = sliceStart,
                    sliceEnd = sliceEnd,
                    language = language,
                    targetWordStart = if (pIdx == targetParagraphIndex) extracted.wordStart else null,
                    targetWordEnd = if (pIdx == targetParagraphIndex) extracted.wordEnd else null,
                )
                if (mapped != null) {
                    wordStartInAssembled = mapped.first
                    wordEndInAssembled = mapped.second
                }
                i = j + 1
            }

            val text = assembled.toString()
            if (wordStartInAssembled != null && wordEndInAssembled != null) {
                val prefix = text.substring(0, wordStartInAssembled)
                val rawBody = text.substring(wordStartInAssembled, wordEndInAssembled)
                val repaired = variantMatched?.let { language.support.hyphenBreakVariant(rawBody, it) }
                val suffix = text.substring(wordEndInAssembled)
                return AssembledSentence(
                    sentence = Sentence(prefix, repaired ?: rawBody, suffix),
                    span = span,
                    wordStartOffset = wordStartInAssembled,
                    wordFound = true,
                )
            }
            val manual = resolveManualSentence(text, extracted.sentence.body, extracted.sentence.prefix.length, language)
            return AssembledSentence(manual.sentence, span, manual.wordStartOffset, manual.wordFound)
        }

        private fun rebuildSegments(preserveSpan: SourceSpan?) {
            val built = mutableListOf<SentenceSegment>()
            var defStart = -1
            var defEnd = -1
            var tgtStart = -1
            var tgtEnd = -1

            for (listIdx in loadedStartListIndex..loadedEndListIndex) {
                val para = allParagraphs[listIdx]
                val paraStartInBuilt = built.size
                if (para.paragraphIndex == targetParagraphIndex) {
                    val before = splitRange(
                        paragraph = para.text,
                        paragraphIndex = para.paragraphIndex,
                        rangeStart = 0,
                        rangeEnd = extracted.trimmedStart,
                        language = language,
                        allowHardBreaks = true,
                        allowSoftBreaks = true,
                        protectedStart = -1,
                        protectedEnd = -1,
                    )
                    built += before
                    defStart = built.size
                    val inside = splitRange(
                        paragraph = para.text,
                        paragraphIndex = para.paragraphIndex,
                        rangeStart = extracted.trimmedStart,
                        rangeEnd = extracted.trimmedEnd,
                        language = language,
                        allowHardBreaks = false,
                        allowSoftBreaks = true,
                        protectedStart = extracted.wordStart,
                        protectedEnd = extracted.wordEnd,
                    ).ifEmpty {
                        listOf(
                            SentenceSegment(
                                paragraphIndex = para.paragraphIndex,
                                startOffset = extracted.wordStart,
                                endOffset = extracted.wordEnd,
                                text = para.text.substring(extracted.wordStart, extracted.wordEnd),
                                isParagraphStart = false,
                                containsTarget = true,
                            ),
                        )
                    }
                    inside.forEach { seg ->
                        val overlapsTarget = seg.startOffset < extracted.wordEnd && seg.endOffset > extracted.wordStart ||
                            (extracted.wordStart == extracted.wordEnd && seg.startOffset <= extracted.wordStart && extracted.wordStart <= seg.endOffset)
                        if (overlapsTarget) {
                            if (tgtStart < 0) tgtStart = built.size
                            tgtEnd = built.size
                        }
                        built += seg.copy(containsTarget = overlapsTarget)
                    }
                    defEnd = built.lastIndex
                    val after = splitRange(
                        paragraph = para.text,
                        paragraphIndex = para.paragraphIndex,
                        rangeStart = extracted.trimmedEnd,
                        rangeEnd = para.text.length,
                        language = language,
                        allowHardBreaks = true,
                        allowSoftBreaks = true,
                        protectedStart = -1,
                        protectedEnd = -1,
                    )
                    built += after
                } else {
                    built += splitRange(
                        paragraph = para.text,
                        paragraphIndex = para.paragraphIndex,
                        rangeStart = 0,
                        rangeEnd = para.text.length,
                        language = language,
                        allowHardBreaks = true,
                        allowSoftBreaks = true,
                        protectedStart = -1,
                        protectedEnd = -1,
                    )
                }
                if (built.size > paraStartInBuilt) {
                    built[paraStartInBuilt] = built[paraStartInBuilt].copy(isParagraphStart = listIdx > loadedStartListIndex)
                }
            }

            segments = built
            defaultStartSeg = defStart.coerceAtLeast(0)
            defaultEndSeg = defEnd.coerceIn(defaultStartSeg, built.lastIndex)
            targetSegStart = (if (tgtStart >= 0) tgtStart else defaultStartSeg).coerceIn(0, built.lastIndex)
            targetSegEnd = (if (tgtEnd >= 0) tgtEnd else defaultEndSeg).coerceIn(targetSegStart, built.lastIndex)

            if (preserveSpan != null) {
                val mappedStart = mapStartEndpoint(preserveSpan.start)
                val mappedEnd = mapEndEndpoint(preserveSpan.end)
                if (mappedStart != null && mappedEnd != null && mappedStart <= mappedEnd) {
                    selectedStartSeg = minOf(mappedStart, targetSegStart)
                    selectedEndSeg = maxOf(mappedEnd, targetSegEnd)
                } else {
                    selectedStartSeg = defaultStartSeg
                    selectedEndSeg = defaultEndSeg
                }
            } else {
                selectedStartSeg = defaultStartSeg
                selectedEndSeg = defaultEndSeg
            }
        }

        private fun mapStartEndpoint(endpoint: SourceEndpoint): Int? {
            val exact = segments.indexOfFirst {
                it.paragraphIndex == endpoint.paragraphIndex && it.startOffset == endpoint.utf16Offset
            }
            if (exact >= 0) return exact
            return segments.indexOfFirst {
                it.paragraphIndex == endpoint.paragraphIndex && endpoint.utf16Offset in it.startOffset..it.endOffset
            }.takeIf { it >= 0 }
        }

        private fun mapEndEndpoint(endpoint: SourceEndpoint): Int? {
            val exact = segments.indexOfLast {
                it.paragraphIndex == endpoint.paragraphIndex && it.endOffset == endpoint.utf16Offset
            }
            if (exact >= 0) return exact
            return segments.indexOfLast {
                it.paragraphIndex == endpoint.paragraphIndex && endpoint.utf16Offset in it.startOffset..it.endOffset
            }.takeIf { it >= 0 }
        }
    }

    private fun splitRange(
        paragraph: String,
        paragraphIndex: Int,
        rangeStart: Int,
        rangeEnd: Int,
        language: Language,
        allowHardBreaks: Boolean,
        allowSoftBreaks: Boolean,
        protectedStart: Int,
        protectedEnd: Int,
    ): List<SentenceSegment> {
        if (rangeStart >= rangeEnd) return emptyList()
        val support = language.support
        val terminators = support.sentenceTerminators
        val softBreaks = support.softClauseBreaks
        val quotes = support.quotePairs
        val closing = quotes.values.toSet()
        val quotedDepth = computeMatchedQuoteDepth(paragraph, rangeStart, rangeEnd, quotes, closing)

        val result = mutableListOf<SentenceSegment>()
        var pieceStart = rangeStart
        var i = rangeStart
        while (i < rangeEnd) {
            if (quotedDepth[i - rangeStart] > 0) {
                i++
                continue
            }
            val c = paragraph[i]
            val hard = allowHardBreaks && support.endsSentence(paragraph, i)
            val soft = allowSoftBreaks && c in softBreaks
            if (!hard && !soft) {
                i++
                continue
            }
            var cut = i + 1
            if (isSpace(c)) {
                // Whitespace separator (e.g. Thai/Khmer space, NBSP, or newline): consume contiguous spaces.
                while (cut < rangeEnd && isSpace(paragraph[cut])) cut++
            } else {
                // Punctuation terminator or soft break: keep immediately following closing quotes/terminators attached.
                while (cut < rangeEnd) {
                    val next = paragraph[cut]
                    if (isSpace(next)) break
                    val attached = next in closing || next in Sentence.CLOSING_ONLY ||
                        (hard && next in terminators) || (soft && next in softBreaks)
                    if (!attached) break
                    cut++
                }
            }
            // Never split inside the protected looked-up word range or inside a UTF-16 surrogate pair.
            val insideProtected = protectedStart >= 0 && protectedStart < cut && cut < protectedEnd
            val insideSurrogate = cut in (rangeStart + 1) until rangeEnd &&
                Character.isHighSurrogate(paragraph[cut - 1]) && Character.isLowSurrogate(paragraph[cut])
            if (insideProtected || insideSurrogate) {
                i = cut
                continue
            }
            emitTrimmedSegment(result, paragraph, paragraphIndex, pieceStart, cut)
            pieceStart = cut
            i = cut
        }
        emitTrimmedSegment(result, paragraph, paragraphIndex, pieceStart, rangeEnd)
        return result
    }

    private fun emitTrimmedSegment(
        out: MutableList<SentenceSegment>,
        paragraph: String,
        paragraphIndex: Int,
        rawStart: Int,
        rawEnd: Int,
    ) {
        var s = rawStart
        var e = rawEnd
        while (s < e && isSpace(paragraph[s])) s++
        while (e > s && isSpace(paragraph[e - 1])) e--
        if (s >= e) return
        val text = paragraph.substring(s, e)
        if (!isMeaningfulText(text)) return
        out += SentenceSegment(
            paragraphIndex = paragraphIndex,
            startOffset = s,
            endOffset = e,
            text = text,
            isParagraphStart = false,
            containsTarget = false,
        )
    }

    /**
     * Marks characters strictly inside matched quote pairs within `[rangeStart, rangeEnd)` with depth > 0.
     * Unclosed opening quotes (e.g. list item `1)` or mismatched quotes) are excluded so they do not suppress
     * sentence breaks for the remainder of the paragraph.
     */
    private fun computeMatchedQuoteDepth(
        paragraph: String,
        rangeStart: Int,
        rangeEnd: Int,
        quotes: Map<Char, Char>,
        closing: Set<Char>,
    ): IntArray {
        val len = rangeEnd - rangeStart
        val diff = IntArray(len + 1)
        val openStack = ArrayDeque<Pair<Char, Int>>() // expected closing char -> opening local index
        for (idx in 0 until len) {
            val c = paragraph[rangeStart + idx]
            val closesInner = c in closing && openStack.lastOrNull()?.first == c
            when {
                closesInner -> {
                    val (_, openIdx) = openStack.removeLast()
                    // Mark interior (openIdx + 1 .. idx - 1) as quoted so closing quote stays at outer depth.
                    if (openIdx + 1 < idx) {
                        diff[openIdx + 1] += 1
                        diff[idx] -= 1
                    }
                }
                c in quotes -> {
                    openStack.addLast(quotes.getValue(c) to idx)
                }
                c in closing -> {
                    // Try matching an outer unclosed opener of this closing char if present.
                    val matchPos = openStack.indexOfLast { it.first == c }
                    if (matchPos >= 0) {
                        while (openStack.size > matchPos + 1) openStack.removeLast()
                        val (_, openIdx) = openStack.removeLast()
                        if (openIdx + 1 < idx) {
                            diff[openIdx + 1] += 1
                            diff[idx] -= 1
                        }
                    }
                }
            }
        }
        val depth = IntArray(len)
        var running = 0
        for (idx in 0 until len) {
            running += diff[idx]
            depth[idx] = running
        }
        return depth
    }

    /**
     * Appends `paragraph[sliceStart..sliceEnd)` onto [out], collapsing internal line-break runs with
     * [separatorBetween] while tracking the exact mapped UTF-16 range of `[targetWordStart, targetWordEnd)` if present.
     */
    private fun appendCollapsedSlice(
        out: StringBuilder,
        paragraph: String,
        sliceStart: Int,
        sliceEnd: Int,
        language: Language,
        targetWordStart: Int?,
        targetWordEnd: Int?,
    ): Pair<Int, Int>? {
        val slice = paragraph.substring(sliceStart, sliceEnd)
        val hasTarget = targetWordStart != null && targetWordEnd != null &&
            targetWordStart >= sliceStart && targetWordEnd <= sliceEnd
        if (!LINE_BREAK_RUN.containsMatchIn(slice)) {
            if (out.isNotEmpty()) {
                out.append(separatorBetween(out.toString(), slice, language))
            }
            val base = out.length
            out.append(slice)
            return if (hasTarget) {
                (base + (targetWordStart - sliceStart)) to (base + (targetWordEnd - sliceStart))
            } else {
                null
            }
        }
        var mappedStart: Int? = null
        var mappedEnd: Int? = null
        var pieceStart = sliceStart
        for (match in LINE_BREAK_RUN.findAll(slice)) {
            val pieceEnd = sliceStart + match.range.first
            val mapped = appendTrimmedPiece(out, paragraph, pieceStart, pieceEnd, language, hasTarget, targetWordStart, targetWordEnd)
            if (mapped.first != null && mappedStart == null) mappedStart = mapped.first
            if (mapped.second != null) mappedEnd = mapped.second
            pieceStart = sliceStart + match.range.last + 1
        }
        val mapped = appendTrimmedPiece(out, paragraph, pieceStart, sliceEnd, language, hasTarget, targetWordStart, targetWordEnd)
        if (mapped.first != null && mappedStart == null) mappedStart = mapped.first
        if (mapped.second != null) mappedEnd = mapped.second
        return if (mappedStart != null && mappedEnd != null) mappedStart to mappedEnd else null
    }

    private fun appendTrimmedPiece(
        out: StringBuilder,
        paragraph: String,
        rawStart: Int,
        rawEnd: Int,
        language: Language,
        hasTarget: Boolean,
        targetWordStart: Int?,
        targetWordEnd: Int?,
    ): Pair<Int?, Int?> {
        var s = rawStart
        var e = rawEnd
        while (s < e && isHorizontalSpace(paragraph[s])) s++
        while (e > s && isHorizontalSpace(paragraph[e - 1])) e--
        if (s >= e) return null to null
        val piece = paragraph.substring(s, e)
        if (out.isNotEmpty()) {
            out.append(separatorBetween(out.toString(), piece, language))
        }
        val base = out.length
        out.append(piece)
        if (!hasTarget) return null to null
        val emptyWord = targetWordStart!! == targetWordEnd!!
        val start = if (targetWordStart in s until e || (emptyWord && targetWordStart in s..e)) {
            base + (targetWordStart - s)
        } else {
            null
        }
        val end = if (targetWordEnd in (s + 1)..e || (emptyWord && targetWordEnd in s..e)) {
            base + (targetWordEnd - s)
        } else {
            null
        }
        return start to end
    }

    private fun isWholeWordMatch(text: String, start: Int, end: Int): Boolean {
        if (start > 0 && isWordCore(text.codePointBefore(start))) return false
        if (end < text.length) {
            val after = text.codePointAt(end)
            if (isWordCore(after)) return false
            // Reject contractions like "don" inside "don't", while still allowing quoted words like 'cat' / ‘cat’.
            if (after < 0x10000 && after.toChar() in APOSTROPHES) {
                val afterNext = end + Character.charCount(after)
                if (afterNext < text.length && isWordCore(text.codePointAt(afterNext))) return false
            }
        }
        return true
    }

    private fun isWordCore(cp: Int): Boolean {
        if (Character.isLetterOrDigit(cp)) return true
        val type = Character.getType(cp)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun isSpace(c: Char): Boolean =
        c.isWhitespace() || Character.getType(c) == Character.SPACE_SEPARATOR.toInt()

    private fun isHorizontalSpace(c: Char): Boolean =
        isSpace(c) && c != '\n' && c != '\r' && c != '\u2028' && c != '\u2029'

    private fun isAsciiAlphaNum(cp: Int): Boolean =
        cp in '0'.code..'9'.code || cp in 'A'.code..'Z'.code || cp in 'a'.code..'z'.code
}
