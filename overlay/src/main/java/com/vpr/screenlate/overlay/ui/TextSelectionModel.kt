package com.vpr.screenlate.overlay.ui

import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.ocr.TextLayout
import com.vpr.screenlate.core.ocr.isRightToLeftWord
import com.vpr.screenlate.overlay.source.TextFrame
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs

internal data class SelectableChar(
    val text: String,
    val trailingSeparator: String,
    val box: Box,
    val paragraphIndex: Int,
    val lineIndex: Int,
    val rightToLeft: Boolean,
    val wordRange: SelectionRange,
)

internal data class SelectableLine(
    val box: Box,
    val vertical: Boolean,
    val indices: IntRange,
)

internal data class SelectionRange(val start: Int, val endInclusive: Int) {
    init {
        require(start <= endInclusive)
    }

    companion object {
        fun between(anchor: Int, active: Int) = SelectionRange(minOf(anchor, active), maxOf(anchor, active))
    }
}

internal data class HandleAnchor(
    val x: Float,
    val y: Float,
    val leanLeft: Boolean = false,
    val above: Boolean = false,
    val vertical: Boolean = false,
)

/** Reading-order characters whose boxes lie in the current screen or photo viewport. */
internal class TextSelectionModel private constructor(
    val chars: List<SelectableChar>,
    val lines: List<SelectableLine>,
) {
    private val linesByOrientation = lines.indices.groupBy { lines[it].vertical }.values

    fun charIndexAt(x: Float, y: Float, tolerance: Float): Int? {
        var index: Int? = null
        var best = Float.POSITIVE_INFINITY
        chars.forEachIndexed { i, char ->
            val box = char.box
            val distance = box.distanceTo(x, y)
            if (distance > tolerance) return@forEachIndexed
            val score = if (distance == 0f) {
                val dx = box.centerX - x
                val dy = box.centerY - y
                -1f / (1f + dx * dx + dy * dy)
            } else {
                distance
            }
            if (score < best) {
                index = i
                best = score
            }
        }
        return index
    }

    fun wordRangeAt(x: Float, y: Float, tolerance: Float): SelectionRange? =
        charIndexAt(x, y, tolerance)?.let { chars[it].wordRange }

    /** Chooses a line across its reading axis, then projects along the line, clamping at the ends. */
    fun projectPointer(x: Float, y: Float, preferredLine: Int? = null): Pair<Int, Int>? {
        val nearest = linesByOrientation.minOfOrNull { indices ->
            nearestInOrientation(indices, x, y)
        }?.index ?: return null
        val previous = preferredLine?.let(lines::getOrNull)
        val lineIndex = if (previous != null && previous !== lines[nearest] &&
            sticky(previous, lines[nearest], x, y)
        ) {
            preferredLine
        } else {
            nearest
        }
        val line = lines[lineIndex]
        val charIndex = line.indices.minBy { i ->
            if (line.vertical) abs(chars[i].box.centerY - y) else abs(chars[i].box.centerX - x)
        }
        return charIndex to lineIndex
    }

    private fun nearestInOrientation(indices: List<Int>, x: Float, y: Float): LineScore {
        var best = LineScore(indices.first(), Float.POSITIVE_INFINITY)
        var bestInBand = false
        for (index in indices) {
            val (box, vertical) = lines[index]
            val dx = maxOf(box.left - x, x - box.right, 0f)
            val dy = maxOf(box.top - y, y - box.bottom, 0f)
            val cross = if (vertical) dx else dy
            val along = if (vertical) dy else dx
            val inBand = cross == 0f
            val score = cross * 4f + along * 0.25f
            if (inBand && !bestInBand || inBand == bestInBand && score < best.distance) {
                best = LineScore(index, score)
                bestInBand = inBand
            }
        }
        return best
    }

    private data class LineScore(val index: Int, val distance: Float) : Comparable<LineScore> {
        override fun compareTo(other: LineScore): Int = distance.compareTo(other.distance)
    }

    private fun sticky(previous: SelectableLine, next: SelectableLine, x: Float, y: Float): Boolean {
        if (next.box.contains(x, y)) return false
        val axis = if (previous.vertical) x else y
        val start = if (previous.vertical) previous.box.left else previous.box.top
        val end = if (previous.vertical) previous.box.right else previous.box.bottom
        val margin = (end - start) * 0.25f
        if (axis < start - margin || axis > end + margin) return false
        if (previous.vertical != next.vertical) return true
        val center = (start + end) / 2f
        val nextCenter = if (previous.vertical) next.box.centerX else next.box.centerY
        return abs(axis - center) <= abs(axis - nextCenter)
    }

    fun updateHandle(range: SelectionRange, draggingStart: Boolean, targetIndex: Int): Pair<SelectionRange, Boolean> {
        val fixed = if (draggingStart) range.endInclusive else range.start
        return SelectionRange.between(fixed, targetIndex) to (targetIndex < fixed || targetIndex == fixed && draggingStart)
    }

    fun selectionBoxes(range: SelectionRange): List<Box> = buildList {
        var box = chars[range.start].box
        for (i in range.start + 1..range.endInclusive) {
            if (chars[i].lineIndex == chars[i - 1].lineIndex) {
                box = box.union(chars[i].box)
            } else {
                add(box)
                box = chars[i].box
            }
        }
        add(box)
    }

    fun handleAnchors(range: SelectionRange, bounds: Box, clearance: Float): Pair<HandleAnchor, HandleAnchor> {
        fun anchor(index: Int, start: Boolean): HandleAnchor {
            val char = chars[index]
            val box = char.box
            if (lines[char.lineIndex].vertical) {
                val y = if (start) box.top else box.bottom
                val above = if (start) y - clearance >= bounds.top else y + clearance > bounds.bottom
                return HandleAnchor(box.centerX, y, above = above, vertical = true)
            }
            val left = start != char.rightToLeft
            val above = box.bottom + clearance > bounds.bottom && box.top - bounds.top > bounds.bottom - box.bottom
            return HandleAnchor(if (left) box.left else box.right, if (above) box.top else box.bottom, left, above)
        }
        return anchor(range.start, true) to anchor(range.endInclusive, false)
    }

    fun extractText(range: SelectionRange, paragraphSeparator: String = System.lineSeparator()): String = buildString {
        for (i in range.start..range.endInclusive) {
            val char = chars[i]
            append(char.text)
            if (i < range.endInclusive) {
                append(if (chars[i + 1].paragraphIndex != char.paragraphIndex) paragraphSeparator else char.trailingSeparator)
            }
        }
    }.trim()

    fun previewText(range: SelectionRange): String = extractText(range, " ").replace(lineBreaks, " ")

    companion object {
        private val lineBreaks = Regex("[\r\n\u2028\u2029]+")

        fun from(layout: TextLayout, frame: TextFrame, clip: Box? = null, locale: Locale = Locale.ROOT): TextSelectionModel {
            fun visible(box: Box): Box? {
                val screen = frame.toScreen(box) ?: return null
                return if (clip == null) screen else screen.intersection(clip)
            }
            val paragraphs = layout.readingParagraphs.mapIndexedNotNull { index, paragraph ->
                val boxes = paragraph.lines.mapNotNull { line ->
                    if (line.text.isBlank()) null else visible(line.box)?.let { line to it }
                }
                val bounds = Box.unionOf(boxes.map { it.second }) ?: return@mapIndexedNotNull null
                Paragraph(index, bounds, boxes.all { it.first.vertical }, boxes.all { it.first.rightToLeft })
            }
            val verticalCount = paragraphs.count(Paragraph::vertical)
            val ordered = if (verticalCount > paragraphs.size - verticalCount) {
                paragraphs.sortedWith(compareByDescending<Paragraph> { it.box.right }.thenBy { it.box.top })
            } else {
                paragraphs.groupBy { it.box.top }.toSortedMap().values.flatMap { row ->
                    if (row.all(Paragraph::rightToLeft)) row.sortedByDescending { it.box.right } else row.sortedBy { it.box.left }
                }
            }

            val chars = mutableListOf<SelectableChar>()
            val lines = mutableListOf<SelectableLine>()
            val words = BreakIterator.getWordInstance(locale)
            for ((p) in ordered) {
                val paragraphStart = chars.size
                fun appendSeparator(text: String) {
                    if (text.isEmpty() || chars.size == paragraphStart) return
                    val last = chars.last()
                    chars[chars.lastIndex] = last.copy(trailingSeparator = last.trailingSeparator + text)
                }
                val paragraphChars = layout.paragraphs[p]
                var offset = 0
                for (line in layout.readingParagraphs[p].lines) {
                    val lineStart = chars.size
                    for (word in line.words) {
                        val count = word.text.codePointCount(0, word.text.length)
                        val glyphs = paragraphChars.subList(offset, offset + count)
                        offset += count + word.separator.codePointCount(0, word.separator.length)
                        // App text supplies whole lines as words. Segment them without changing the engine's boxes.
                        words.setText(word.text)
                        val wordStart = chars.size
                        var utf16 = words.first()
                        var glyphStart = 0
                        var boundary = words.next()
                        while (boundary != BreakIterator.DONE) {
                            val glyphEnd = glyphStart + word.text.codePointCount(utf16, boundary)
                            val visibleGlyphs = (glyphStart until glyphEnd).mapNotNull { index ->
                                visible(glyphs[index].box)?.let { index to it }
                            }
                            val segment = word.text.substring(utf16, boundary)
                            if (visibleGlyphs.isNotEmpty()) {
                                if (segment.isBlank()) {
                                    // App text can report full rectangles for spaces and explicit line breaks.
                                    appendSeparator(segment)
                                } else {
                                    val range = SelectionRange(chars.size, chars.size + visibleGlyphs.lastIndex)
                                    val rtl = !line.vertical && isRightToLeftWord(segment, line.rightToLeft)
                                    for ((index, box) in visibleGlyphs) {
                                        chars += SelectableChar(glyphs[index].text, "", box, p, lines.size, rtl, range)
                                    }
                                }
                            }
                            utf16 = boundary
                            glyphStart = glyphEnd
                            boundary = words.next()
                        }
                        if (chars.size > wordStart) {
                            appendSeparator(word.separator)
                        }
                    }
                    val indices = lineStart until chars.size
                    if (!indices.isEmpty()) {
                        val box = chars.subList(lineStart, chars.size).map(SelectableChar::box).reduce(Box::union)
                        lines += SelectableLine(box, line.vertical, indices)
                    }
                }
            }
            return TextSelectionModel(chars, lines)
        }

        private data class Paragraph(val index: Int, val box: Box, val vertical: Boolean, val rightToLeft: Boolean)
    }
}
