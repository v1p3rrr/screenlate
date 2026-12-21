package com.vpr.screenlate.overlay.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.os.BundleCompat
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrLine
import com.vpr.screenlate.core.ocr.OcrPage
import com.vpr.screenlate.core.ocr.OcrParagraph
import com.vpr.screenlate.core.ocr.OcrWord
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reads the text of the app windows on screen from the accessibility node tree, with per-character positions
 * (`EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY`), and shapes it like an OCR result in screen coordinates.
 *
 * Only nodes that report character positions are used: without them the aim cannot be matched to a character.
 */
class AccessibilityText internal constructor(
    private val service: AccessibilityService,
    private val clock: () -> Long,
) {
    constructor(service: AccessibilityService) : this(service, SystemClock::elapsedRealtime)

    /**
     * The visible text of application windows, or null when none of it has character positions.
     *
     * @param separator the language's word separator, put between lines that a space or line break wraps.
     */
    @Suppress("DEPRECATION") // The node and window pools were removed in API 33.
    fun read(
        screenWidth: Int,
        screenHeight: Int,
        separator: String,
        isActive: () -> Boolean = { true },
    ): OcrPage? {
        val started = clock()
        val budget = AccessibilityReadBudget(
            deadlineMs = started + MAX_READ_MS,
            maxVisitedNodes = MAX_VISITED_NODES,
            maxTextNodes = MAX_TEXT_NODES,
            isActive = isActive,
            clock = clock,
        )
        val paragraphs = mutableListOf<OcrParagraph>()
        val screen = Rect(0, 0, screenWidth, screenHeight)
        val stats = Stats()
        if (!budget.canContinue()) return null
        val windows = service.windows
        try {
            for (window in windows) {
                if (!budget.canContinue()) break
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                if (!budget.canVisitNode()) break
                val root = window.root ?: continue
                collect(root, screen, separator, paragraphs, depth = 0, budget = budget, stats = stats)
            }
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) windows.forEach { it.recycle() }
        }
        val stopped = budget.stoppedReason?.let { "; stopped=$it" }.orEmpty()
        Log.d(
            TAG,
            "App text: ${paragraphs.size} of ${stats.withText} text nodes (${budget.visitedNodes} visited) in ${clock() - started} ms; " +
                "${stats.withoutPositions} without character positions, ${stats.sharedBoxes} with one box for all, " +
                "${stats.fieldsAtCorner} fields with boxes at the corner$stopped",
        )
        if (paragraphs.isEmpty()) return null
        return OcrPage(screenWidth, screenHeight, paragraphs, OcrEngineType.ACCESSIBILITY)
    }

    /** What the last [read] found, for the log. */
    private class Stats {
        var withText = 0
        var withoutPositions = 0
        var sharedBoxes = 0
        var fieldsAtCorner = 0
    }

    @Suppress("DEPRECATION")
    private fun collect(
        node: AccessibilityNodeInfo,
        screen: Rect,
        separator: String,
        out: MutableList<OcrParagraph>,
        depth: Int,
        budget: AccessibilityReadBudget,
        stats: Stats,
    ) {
        try {
            if (!budget.canContinue() || !node.isVisibleToUser) return
            val text = node.text?.toString()
            if (!text.isNullOrBlank()) {
                if (!budget.canReadTextNode()) return
                stats.withText++
                paragraph(node, text, screen, separator, budget, stats)?.let(out::add)
            }
            if (depth >= MAX_DEPTH) return
            val childCount = node.childCount
            for (index in 0 until childCount) {
                // Count even a null child: getting it still consumes a Binder call.
                if (!budget.canVisitNode()) return
                val child = node.getChild(index) ?: continue
                collect(child, screen, separator, out, depth + 1, budget, stats)
            }
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) node.recycle()
        }
    }

    private fun paragraph(
        node: AccessibilityNodeInfo,
        text: String,
        screen: Rect,
        separator: String,
        budget: AccessibilityReadBudget,
        stats: Stats,
    ): OcrParagraph? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            stats.withoutPositions++
            return null
        }
        if (AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY !in node.availableExtraData) {
            stats.withoutPositions++
            return null
        }
        if (!budget.canContinue()) return null
        val length = minOf(text.length, MAX_CHARACTERS)
        val arguments = Bundle().apply {
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, 0)
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, length)
        }
        if (!node.refreshWithExtraData(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY, arguments)) return null
        if (!budget.canContinue()) return null
        val locations = BundleCompat.getParcelableArray(
            node.extras,
            AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY,
            RectF::class.java,
        ) ?: return null

        // One entry per code point, with its box where it is visible on screen.
        val characters = ArrayList<Pair<String, Box?>>(length)
        var index = 0
        while (index < length) {
            val next = text.offsetByCodePoints(index, 1).coerceAtMost(text.length)
            val rect = (locations.getOrNull(index) as? RectF)
                ?.takeIf { !it.isEmpty && screen.contains(it.centerX().toInt(), it.centerY().toInt()) }
            characters += text.substring(index, next) to rect?.let { Box(it.left, it.top, it.right, it.bottom) }
            index = next
        }
        val lines = appTextLines(characters, separator)
        if (lines.isEmpty()) return null
        if (node.isEditable) {
            val bounds = Rect().also(node::getBoundsInScreen)
            val field = Box(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
            if (startsAtCorner(field, lines.first().words.single().characterBoxes!!.first())) {
                stats.fieldsAtCorner++
                return null
            }
        }
        // The boxes the node reported: those combining marks took from their letters would count as shared, and short
        // decomposed Vietnamese words (Được) would be left out.
        if (sharesBoxes(characters.mapNotNull { it.second })) {
            stats.sharedBoxes++
            return null
        }
        return OcrParagraph(lines)
    }

    internal companion object {
        const val TAG = "AccessibilityText"
        const val MAX_DEPTH = 64
        const val MAX_CHARACTERS = 2000
        const val MAX_READ_MS = 1500L
        const val MAX_VISITED_NODES = 1500
        const val MAX_TEXT_NODES = 200
    }
}

/** Enforces node count, text node count, wall-clock, and cancellation caps for [AccessibilityText.read]. */
internal class AccessibilityReadBudget(
    private val deadlineMs: Long,
    private val maxVisitedNodes: Int = AccessibilityText.MAX_VISITED_NODES,
    private val maxTextNodes: Int = AccessibilityText.MAX_TEXT_NODES,
    private val isActive: () -> Boolean = { true },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    var visitedNodes: Int = 0
        private set
    var textNodes: Int = 0
        private set
    var stoppedReason: String? = null
        private set

    fun canContinue(): Boolean {
        if (!isActive()) {
            stoppedReason = stoppedReason ?: "cancelled"
            return false
        }
        if (clock() >= deadlineMs) {
            stoppedReason = stoppedReason ?: "timeout"
            return false
        }
        return true
    }

    fun canVisitNode(): Boolean {
        if (!canContinue()) return false
        if (visitedNodes >= maxVisitedNodes) {
            stoppedReason = stoppedReason ?: "max_visited_nodes"
            return false
        }
        if (textNodes >= maxTextNodes) {
            stoppedReason = stoppedReason ?: "max_text_nodes"
            return false
        }
        visitedNodes++
        return true
    }

    fun canReadTextNode(): Boolean {
        if (!canContinue()) return false
        if (textNodes >= maxTextNodes) {
            stoppedReason = stoppedReason ?: "max_text_nodes"
            return false
        }
        textNodes++
        return true
    }
}

/**
 * A scan can stop awaiting a blocking accessibility IPC. At most one read can outlive its caller, and it sees
 * cancellation as soon as the current IPC returns.
 */
internal class AccessibilityReadRunner(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMs: Long = 2_000L,
) {
    private val reading = AtomicBoolean()

    suspend fun read(block: suspend (isActive: () -> Boolean) -> OcrPage?): OcrPage? {
        val pending = scope.async(dispatcher) {
            if (!reading.compareAndSet(false, true)) return@async null
            try {
                block { isActive }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w(AccessibilityText.TAG, "Reading app text failed", e.redacted())
                null
            } finally {
                reading.set(false)
            }
        }
        return try {
            withTimeoutOrNull(timeoutMs) { pending.await() }
        } finally {
            pending.cancel()
        }
    }
}

/**
 * A node's text as lines, one word each, from its code points and their boxes on screen (null where a character has no
 * visible location). A character without a location ends the line, and so does one below the previous one or one that
 * starts back against the direction of its paragraph, as a wrapped line does. Where a space or line break without a
 * location ends it, the line takes [separator], so the words on both sides of a wrap stay apart in a language written
 * with spaces. A combining mark typed apart (a stress or tone mark: ко́шка, hoà; harakat) has an empty box in a text
 * view; it stays with its letter and takes the letter's box. A paragraph whose first letter of a strong direction is
 * Arabic or Hebrew gives right-to-left lines, as a text view lays it out.
 */
internal fun appTextLines(characters: List<Pair<String, Box?>>, separator: String): List<OcrLine> {
    val rightToLeft = paragraphDirections(characters.map { it.first })
    val lines = mutableListOf<OcrLine>()
    var current = mutableListOf<Pair<String, Box>>()
    var currentRightToLeft = false
    fun endLine(spaced: Boolean) {
        if (current.isEmpty()) return
        val word = OcrWord(
            text = current.joinToString("") { it.first },
            separator = if (spaced) separator else "",
            box = Box.unionOf(current.map { it.second })!!,
            characterBoxes = current.map { it.second },
        )
        lines += OcrLine(listOf(word), word.box, vertical = false, rightToLeft = currentRightToLeft)
        current = mutableListOf()
    }
    // Characters without a location since the last visible one, and whether a space or line break was among them.
    var broken = false
    var spaced = false
    characters.forEachIndexed { index, (character, box) ->
        val last = current.lastOrNull()
        val previous = last?.second
        if (box == null && previous != null && !broken && isCombiningMark(character)) {
            current += character to previous
            return@forEachIndexed
        }
        if (box == null) {
            broken = true
            if (character.isBlank()) spaced = true
            return@forEachIndexed
        }
        if (broken || last != null && (box.top >= last.second.bottom || startsBack(character to box, last, rightToLeft[index]))) {
            endLine(spaced)
        }
        broken = false
        spaced = false
        if (current.isEmpty()) currentRightToLeft = rightToLeft[index]
        current += character to box
    }
    endLine(spaced)
    return lines
}

/** Per character, whether its paragraph (up to a line break) has an Arabic or Hebrew letter before any Latin one. */
private fun paragraphDirections(characters: List<String>): BooleanArray {
    val result = BooleanArray(characters.size)
    var start = 0
    while (start < characters.size) {
        var end = start
        while (end < characters.size && characters[end] != "\n") end++
        val rightToLeft = characters.subList(start, end).firstNotNullOfOrNull(::strongDirection) == true
        for (i in start until minOf(end + 1, characters.size)) result[i] = rightToLeft
        start = end + 1
    }
    return result
}

/**
 * Whether [character] lies back against its paragraph's direction by half the previous box's width, as the first one
 * of a wrapped line does, and is no part of a run in the other direction: a letter of that direction, a digit in a
 * right-to-left paragraph (where numbers run left to right) or a sign right after one moves that way within a line
 * (an Arabic word in an English line, iPhone 15 in an Arabic one).
 */
private fun startsBack(character: Pair<String, Box>, previous: Pair<String, Box>, rightToLeft: Boolean): Boolean {
    val (text, box) = character
    val (previousText, previousBox) = previous
    val back = if (rightToLeft) {
        box.right > previousBox.right + previousBox.width / 2
    } else {
        box.left < previousBox.left - previousBox.width / 2
    }
    if (!back) return false
    fun otherWay(text: String) =
        strongDirection(text) == !rightToLeft || rightToLeft && Character.isDigit(text.codePointAt(0))
    val neutral = strongDirection(text) == null && !Character.isDigit(text.codePointAt(0))
    return !otherWay(text) && !(neutral && otherWay(previousText))
}

/** True for an Arabic or Hebrew letter, false for a letter written left to right, null for digits, signs and marks. */
private fun strongDirection(character: String): Boolean? = when (Character.getDirectionality(character.codePointAt(0))) {
    Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
    Character.DIRECTIONALITY_LEFT_TO_RIGHT -> false
    else -> null
}

private fun isCombiningMark(character: String): Boolean = when (Character.getType(character.codePointAt(0))) {
    Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() -> true
    else -> false
}

/**
 * True when most characters report the same box as the one before them. Some views (a WebView without laid-out text
 * runs, for one) answer with the whole node's bounds for every character, which cannot place the aim on a character;
 * such text is left to OCR.
 */
internal fun sharesBoxes(boxes: List<Box>): Boolean {
    if (boxes.size < 2) return false
    val repeated = boxes.zipWithNext().count { (previous, box) -> previous == box }
    return repeated * 2 >= boxes.size - 1
}

/**
 * True when a text field's first character box sits exactly at the field's top-left corner. Compose text fields place
 * the character boxes relative to the whole field, padding included, so every box lands up and left of its glyph by
 * the padding; such text is left to OCR. A field without padding matches too and is read by OCR as well, which only
 * costs the exactness of app text.
 */
internal fun startsAtCorner(field: Box, first: Box): Boolean =
    abs(first.left - field.left) < CORNER_TOLERANCE && abs(first.top - field.top) < CORNER_TOLERANCE

private const val CORNER_TOLERANCE = 1f
