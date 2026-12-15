package com.vpr.screenlate.audio

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin

internal fun guideDrag(phase: Float, begin: Float, end: Float): Float {
    val time = ((phase - begin) / (end - begin)).coerceIn(0f, 1f)
    return when {
        time < 0.45f -> 0.73f * sin(time / 0.45f * 1.57f)
        time < 0.58f -> 0.73f
        time < 0.85f -> 0.73f + 0.30f * sin((time - 0.58f) / 0.27f * 1.57f)
        else -> 1.03f - 0.03f * ((time - 0.85f) / 0.15f)
    }
}

internal fun DrawScope.drawTouchFinger(contact: Offset, p: GuidePalette, fromAbove: Boolean = true) {
    val unit = 1.dp.toPx()
    val direction = if (fromAbove) -1 else 1
    fun x(value: Float) = contact.x + value * unit
    fun y(value: Float) = contact.y + value * unit * direction
    drawCircle(p.ink.copy(alpha = 0.62f), 6.dp.toPx(), contact, style = Stroke(unit))
    val finger = Path().apply {
        moveTo(x(0f), y(1f))
        cubicTo(x(-3.5f), y(1f), x(-5f), y(4f), x(-3.5f), y(7f))
        lineTo(x(1f), y(15f))
        cubicTo(x(-3f), y(13f), x(-6f), y(16f), x(-3f), y(19f))
        lineTo(x(5f), y(27f))
        cubicTo(x(10f), y(30f), x(22f), y(27f), x(21f), y(21f))
        cubicTo(x(20f), y(16f), x(17f), y(13f), x(12f), y(14f))
        lineTo(x(5f), y(4f))
        quadraticTo(x(3f), y(1f), x(0f), y(1f))
        close()
    }
    drawPath(finger, p.surface)
    drawPath(finger, p.ink, style = Stroke(1.35.dp.toPx(), join = StrokeJoin.Round))
}

internal fun DrawScope.drawMiniWaveform(
    p: GuidePalette,
    bars: Int,
    startFrac: Float,
    endFrac: Float,
    visibleUntil: Float,
    pauseRange: ClosedFloatingPointRange<Float>?,
    cutApplied: Boolean,
    playheadFrac: Float?,
    draftCutRange: ClosedFloatingPointRange<Float>? = null,
    touchedBoundary: Float? = null,
    view: ClosedFloatingPointRange<Float> = 0f..1f,
) {
    val margin = 7.dp.toPx()
    val width = (size.width - 2 * margin).coerceAtLeast(1f)
    val top = 2.dp.toPx()
    val bottom = (size.height - margin).coerceAtLeast(top + 1f)
    val middle = (top + bottom) / 2f
    val height = bottom - top
    val viewLength = view.endInclusive - view.start
    fun x(fraction: Float) = margin + width * (fraction - view.start) / viewLength
    val rounded = CornerRadius(8.dp.toPx())
    val trackStart = Offset(margin, top)
    val trackSize = Size(width, height)
    drawRoundRect(p.surfaceAlt, trackStart, trackSize, rounded)
    val left = x(startFrac.coerceIn(view.start, view.endInclusive))
    val right = x(endFrac.coerceIn(view.start, view.endInclusive))
    if (left < right) {
        drawRoundRect(p.accent.copy(alpha = 0.12f), Offset(left, top), Size(right - left, height), rounded)
    }

    val removed = if (cutApplied && pauseRange != null) pauseRange.endInclusive - pauseRange.start else 0f
    for (index in 0 until bars) {
        val fraction = view.start + viewLength * index / (bars - 1f)
        val sample = if (removed > 0f && pauseRange != null && fraction > pauseRange.start) {
            fraction + removed
        } else {
            fraction
        }
        if (sample > visibleUntil) break
        val level = speechPeak(sample, pauseRange) * height * 0.44f
        val color = if (fraction in startFrac..endFrac) p.accent.copy(alpha = 0.9f) else p.muted.copy(alpha = 0.40f)
        val bar = x(fraction).coerceIn(margin + 1.dp.toPx(), margin + width - 1.dp.toPx())
        drawLine(color, Offset(bar, middle - level), Offset(bar, middle + level), 2.dp.toPx(), StrokeCap.Round)
    }

    val cutColor = if (p.eInk) p.ink else Color(0xFFD64559)
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 2.5.dp.toPx()))
    if (draftCutRange != null) {
        val cutLeft = x(draftCutRange.start)
        val cutRight = x(draftCutRange.endInclusive)
        drawRect(cutColor.copy(alpha = 0.18f), Offset(cutLeft, top), Size(cutRight - cutLeft, height))
        for (edge in listOf(cutLeft, cutRight)) {
            drawRoundRect(
                color = cutColor,
                topLeft = Offset(edge - 5.dp.toPx(), top),
                size = Size(10.dp.toPx(), height),
                cornerRadius = CornerRadius(4.dp.toPx()),
                style = Stroke(1.8.dp.toPx(), pathEffect = dash),
            )
        }
    }
    if (cutApplied && pauseRange != null && pauseRange.start in view) {
        val seam = x(pauseRange.start)
        drawRect(cutColor.copy(alpha = 0.18f), Offset(seam - 2.dp.toPx(), top), Size(4.dp.toPx(), height))
        for (edge in listOf(seam - 2.dp.toPx(), seam + 2.dp.toPx())) {
            drawLine(cutColor, Offset(edge, top), Offset(edge, bottom), 1.dp.toPx(), pathEffect = dash)
        }
    }

    val scan = 0.34f
    if (scan in view) {
        val marker = x(scan)
        drawLine(
            if (p.eInk) p.ink else Color(0xFFB88A24),
            Offset(marker, top),
            Offset(marker, bottom),
            1.dp.toPx(),
        )
    }
    drawRoundRect(p.outline, trackStart, trackSize, rounded, style = Stroke(1.dp.toPx()))

    if (playheadFrac != null && playheadFrac in view) {
        val cursor = x(playheadFrac)
        drawLine(p.ink, Offset(cursor, top), Offset(cursor, bottom), 1.5.dp.toPx())
        drawCircle(p.accent, 3.5.dp.toPx(), Offset(cursor, bottom + 3.dp.toPx()))
    }
    if (startFrac in view) drawTrimEar(x(startFrac), top, height, -1, p)
    if (endFrac in view) drawTrimEar(x(endFrac), top, height, 1, p)
    if (touchedBoundary != null && touchedBoundary in view) {
        drawTouchFinger(Offset(x(touchedBoundary), middle + 2.dp.toPx()), p, fromAbove = middle > 29.dp.toPx())
    }
}

internal fun DrawScope.drawMiniOverview(
    p: GuidePalette,
    view: ClosedFloatingPointRange<Float>,
) {
    val middle = size.height / 2f
    val radius = CornerRadius(4.dp.toPx())
    drawRoundRect(p.surfaceAlt, cornerRadius = radius)
    val left = view.start * size.width
    val width = (view.endInclusive - view.start) * size.width
    drawRoundRect(p.accent.copy(alpha = 0.14f), Offset(left, 1f), Size(width, size.height - 2f), radius)
    for (index in 1 until 64) {
        val fraction = index / 64f
        val x = fraction * size.width
        val peak = speechPeak(fraction, 0.43f..0.55f) * middle * 0.82f
        val color = if (fraction in view) p.accent else p.muted.copy(alpha = 0.40f)
        drawLine(color, Offset(x, middle - peak), Offset(x, middle + peak), 1.dp.toPx(), StrokeCap.Round)
    }
    drawRoundRect(p.outline, cornerRadius = radius, style = Stroke(1.dp.toPx()))
    drawRoundRect(p.accent, Offset(left + 0.75f, 1f), Size((width - 1.5f).coerceAtLeast(1f), size.height - 2f), radius, style = Stroke(1.5.dp.toPx()))
}

private fun speechPeak(position: Float, pause: ClosedFloatingPointRange<Float>?): Float {
    if (pause != null && position in pause) return 0.04f
    val syllables = abs(sin(29f * position + 0.8f) * sin(47f * position - 0.3f))
    val detail = abs(sin(181f * position + 1.3f) + 0.43f * sin(303f * position)) / 1.43f
    return 0.06f + (0.28f + 0.68f * syllables) * (0.22f + 0.78f * detail)
}

private fun DrawScope.drawTrimEar(x: Float, top: Float, height: Float, direction: Int, p: GuidePalette) {
    val width = 12.dp.toPx()
    drawRoundRect(p.accent, Offset(x - width / 2f, top), Size(width, height), CornerRadius(4.dp.toPx()))
    val y = top + height / 2f
    val half = 2.5.dp.toPx()
    val chevron = Path().apply {
        moveTo(x - direction * half, y - half)
        lineTo(x + direction * half, y)
        lineTo(x - direction * half, y + half)
    }
    drawPath(chevron, p.onAccent, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}
