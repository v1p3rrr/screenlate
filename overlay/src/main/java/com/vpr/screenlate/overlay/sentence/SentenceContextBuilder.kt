package com.vpr.screenlate.overlay.sentence

import com.vpr.screenlate.core.anki.note.ContextParagraph
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.TextLayout
import com.vpr.screenlate.core.ocr.TextPosition

/**
 * Builds reading-order paragraph context and resolves effective sentences over a [TextLayout].
 *
 * Keeps App text nodes (`OcrEngineType.ACCESSIBILITY`) isolated from OCR blocks while including all non-blank
 * paragraphs in the same source family (including off-viewport paragraphs on zoomed Camera photos).
 */
object SentenceContextBuilder {

    /**
     * Returns non-blank paragraphs from [layout] belonging to the same source family (App text vs OCR) as
     * [targetParagraphIndex], ordered in page reading order while preserving [TextLayout]'s paragraph indices.
     */
    fun contextParagraphs(layout: TextLayout, targetParagraphIndex: Int): List<ContextParagraph> {
        val targetPara = layout.readingParagraphs.getOrNull(targetParagraphIndex) ?: return emptyList()
        val targetIsAppText = isAccessibilityParagraph(layout, targetParagraphIndex)

        val candidates = layout.readingParagraphs.mapIndexedNotNull { index, paragraph ->
            if (isAccessibilityParagraph(layout, index) != targetIsAppText) return@mapIndexedNotNull null
            val text = paragraphText(layout, index)
            if (!SentenceSegments.isMeaningfulText(text) && index != targetParagraphIndex) return@mapIndexedNotNull null
            val nonBlankLines = paragraph.lines.filter { it.text.isNotBlank() }
            val box = Box.unionOf(nonBlankLines.map { it.box }) ?: Box.unionOf(paragraph.lines.map { it.box })
            val vertical = nonBlankLines.isNotEmpty() && nonBlankLines.all { it.vertical }
            val rtl = nonBlankLines.isNotEmpty() && nonBlankLines.all { it.rightToLeft }
            Candidate(index, text, box, vertical, rtl)
        }
        if (candidates.size <= 1) {
            return candidates.map { ContextParagraph(it.index, it.text) }
        }
        return sortReadingOrder(candidates).map { ContextParagraph(it.index, it.text) }
    }

    /** Resolves the effective sentence for the lookup at [position] of [layout], applying any saved override. */
    fun resolveEffective(
        scanId: Int,
        layoutId: Long,
        layout: TextLayout,
        position: TextPosition,
        matchedCodePoints: Int,
        language: Language,
        variantMatched: String?,
        overrides: SentenceOverrides,
    ): EffectiveSentence {
        val (paragraph, utf16Start) = layout.paragraphText(position)
        val utf16Length = layout.textFrom(position, matchedCodePoints.coerceAtLeast(1)).length
        val extracted = Sentence.extractWithRanges(paragraph, utf16Start, utf16Length, language, variantMatched)
        val key = SentenceKey(
            scanId = scanId,
            layoutId = layoutId,
            paragraphIndex = position.paragraphIndex,
            originalStart = extracted.trimmedStart,
            originalEnd = extracted.trimmedEnd,
        )
        val saved = overrides[key]
        if (saved == null) {
            return EffectiveSentence(
                key = key,
                extracted = extracted,
                sentence = extracted.sentence,
                isModified = false,
                override = null,
                wordStartOffset = extracted.sentence.prefix.length,
                wordFound = true,
            )
        }
        return when (saved) {
            is SentenceOverride.Boundaries -> {
                val context = contextParagraphs(layout, position.paragraphIndex)
                val assembled = SentenceSegments.resolveBoundaries(
                    allParagraphs = context,
                    targetParagraphIndex = position.paragraphIndex,
                    extracted = extracted,
                    span = saved.span,
                    language = language,
                    variantMatched = variantMatched,
                )
                if (assembled != null) {
                    EffectiveSentence(
                        key = key,
                        extracted = extracted,
                        sentence = assembled.sentence,
                        isModified = true,
                        override = saved,
                        wordStartOffset = assembled.wordStartOffset,
                        wordFound = assembled.wordFound,
                    )
                } else {
                    EffectiveSentence(
                        key = key,
                        extracted = extracted,
                        sentence = extracted.sentence,
                        isModified = false,
                        override = null,
                        wordStartOffset = extracted.sentence.prefix.length,
                        wordFound = true,
                    )
                }
            }
            is SentenceOverride.Manual -> {
                val resolved = SentenceSegments.resolveManualSentence(
                    rawInput = saved.text,
                    originalBody = extracted.sentence.body,
                    expectedOffset = extracted.sentence.prefix.length,
                    language = language,
                )
                EffectiveSentence(
                    key = key,
                    extracted = extracted,
                    sentence = resolved.sentence,
                    isModified = true,
                    override = saved,
                    wordStartOffset = resolved.wordStartOffset,
                    wordFound = resolved.wordFound,
                )
            }
        }
    }

    private fun isAccessibilityParagraph(layout: TextLayout, paragraphIndex: Int): Boolean {
        val para = layout.readingParagraphs[paragraphIndex]
        val engine = para.engine
            ?: para.lines.firstOrNull()?.words?.firstOrNull()?.engine
            ?: layout.page.engine
        return engine == OcrEngineType.ACCESSIBILITY
    }

    private fun paragraphText(layout: TextLayout, paragraphIndex: Int): String =
        layout.paragraphs[paragraphIndex].joinToString("") { it.text }

    private fun sortReadingOrder(candidates: List<Candidate>): List<Candidate> {
        val withBoxes = candidates.filter { it.box != null }
        val withoutBoxes = candidates.filter { it.box == null }
        val verticalCount = withBoxes.count { it.vertical }
        val ordered = if (verticalCount > withBoxes.size - verticalCount) {
            withBoxes.sortedWith(compareByDescending<Candidate> { it.box!!.right }.thenBy { it.box!!.top }.thenBy { it.index })
        } else {
            val byTop = withBoxes.sortedWith(compareBy<Candidate> { it.box!!.top }.thenBy { it.box!!.left }.thenBy { it.index })
            val rows = mutableListOf<MutableList<Candidate>>()
            for (item in byTop) {
                val itemBox = item.box!!
                val existingRow = rows.lastOrNull()?.takeIf { row ->
                    val refBox = row.first().box!!
                    val overlap = minOf(refBox.bottom, itemBox.bottom) - maxOf(refBox.top, itemBox.top)
                    val minHeight = minOf(refBox.height, itemBox.height).coerceAtLeast(1f)
                    overlap >= minHeight * 0.5f
                }
                if (existingRow != null) existingRow += item else rows += mutableListOf(item)
            }
            rows.flatMap { row ->
                if (row.all { it.rightToLeft }) {
                    row.sortedWith(compareByDescending<Candidate> { it.box!!.right }.thenBy { it.index })
                } else {
                    row.sortedWith(compareBy<Candidate> { it.box!!.left }.thenBy { it.index })
                }
            }
        }
        return ordered + withoutBoxes
    }

    private data class Candidate(
        val index: Int,
        val text: String,
        val box: Box?,
        val vertical: Boolean,
        val rightToLeft: Boolean,
    )
}
