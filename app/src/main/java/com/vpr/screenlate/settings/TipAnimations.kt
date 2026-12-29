package com.vpr.screenlate.settings

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.ui.theme.LocalEInk

enum class BubbleGesture {
    PULL_SCAN,
    SINGLE_TAP,
    DOUBLE_TAP,
    HOLD_BUBBLE,
}

enum class WelcomeIllustration {
    POPUP_DICTIONARY,
    PULL_SCAN,
    DICTIONARIES,
    OFFLINE_ANKI,
}

enum class TipBadge {
    ANKI_HOLD,
    AUDIO_HOLD,
    TRANSLATE_HOLD,
    COLLAPSE_DICT,
    FREQ_MORE,
    TAG_INFO,
    TAP_LOOKUP,
    TEXT_SELECTION,
}

private val VisualBoxSize = 48.dp
private val VisualCornerRadius = 12.dp
private const val LOOP_DURATION_MS = 2800

@Composable
private fun VisualContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val eInk = LocalEInk.current
    Surface(
        modifier = modifier.size(VisualBoxSize),
        shape = RoundedCornerShape(VisualCornerRadius),
        color = if (eInk) Color.White else MaterialTheme.colorScheme.surfaceVariant,
        border = if (eInk) BorderStroke(1.5.dp, Color.Black) else null,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

/**
 * Compact 48dp looping animation illustrating a floating bubble gesture.
 * Draws a static high-contrast diagram when [LocalEInk] is active.
 */
@Composable
fun BubbleGestureAnimation(
    gesture: BubbleGesture,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInk.current
    val phaseState = if (eInk) {
        null
    } else {
        val transition = rememberInfiniteTransition(label = "bubbleGesture")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = LOOP_DURATION_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "phase",
        )
    }
    val accent = if (eInk) Color.Black else MaterialTheme.colorScheme.primary
    val fg = if (eInk) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant
    val bgText = if (eInk) Color.Black.copy(alpha = 0.25f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    val bubbleFill = if (eInk) Color.Black else accent.copy(alpha = 0.85f)
    val bubbleContent = Color.White

    VisualContainer(modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val phase = phaseState?.value ?: 0.55f
            when (gesture) {
                BubbleGesture.PULL_SCAN -> drawPullScan(phase, eInk, accent, bgText, bubbleFill, bubbleContent)
                BubbleGesture.SINGLE_TAP -> drawSingleTap(phase, eInk, accent, bgText, bubbleFill, bubbleContent)
                BubbleGesture.DOUBLE_TAP -> drawDoubleTap(phase, eInk, accent, bgText, bubbleFill, bubbleContent)
                BubbleGesture.HOLD_BUBBLE -> drawHoldBubble(phase, eInk, accent, fg, bubbleFill, bubbleContent)
            }
        }
    }
}

private fun DrawScope.drawPullScan(
    phase: Float,
    eInk: Boolean,
    accent: Color,
    bgText: Color,
    bubbleFill: Color,
    bubbleContent: Color,
) {
    val w = size.width
    val h = size.height
    // Right edge bar
    drawLine(
        color = bgText,
        start = Offset(w * 0.86f, h * 0.16f),
        end = Offset(w * 0.86f, h * 0.84f),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
    )
    // Fixed recognized text lines
    val flash = if (eInk) 0.7f else when {
        phase in 0.42f..0.60f -> 0.9f
        else -> 0.28f
    }
    val lineColor = if (flash > 0.5f) accent.copy(alpha = flash) else bgText
    drawRoundRect(
        color = lineColor,
        topLeft = Offset(w * 0.16f, h * 0.24f),
        size = Size(w * 0.44f, 3.dp.toPx()),
        cornerRadius = CornerRadius(2.dp.toPx()),
    )
    drawRoundRect(
        color = lineColor,
        topLeft = Offset(w * 0.16f, h * 0.36f),
        size = Size(w * 0.34f, 3.dp.toPx()),
        cornerRadius = CornerRadius(2.dp.toPx()),
    )
    // Bubble pulling left from edge, pausing over text
    val pullProgress = if (eInk) 1f else when {
        phase < 0.35f -> phase / 0.35f
        phase < 0.85f -> 1f - (phase - 0.35f) * 0.15f
        else -> (1f - phase) / 0.15f
    }.coerceIn(0f, 1f)
    val bx = lerp(w * 0.84f, w * 0.46f, pullProgress)
    val by = h * 0.65f
    val r = 6.5.dp.toPx()
    drawCircle(color = bubbleFill, radius = r, center = Offset(bx, by))
    drawCircle(color = bubbleContent, radius = r - 1.dp.toPx(), center = Offset(bx, by), style = Stroke(1.2.dp.toPx()))
}

private fun DrawScope.drawSingleTap(
    phase: Float,
    eInk: Boolean,
    accent: Color,
    bgText: Color,
    bubbleFill: Color,
    bubbleContent: Color,
) {
    val w = size.width
    val h = size.height
    val lineFlash = eInk || phase in 0.35f..0.65f
    val lineColor = if (lineFlash) accent else bgText
    drawRoundRect(
        color = lineColor,
        topLeft = Offset(w * 0.20f, h * 0.22f),
        size = Size(w * 0.60f, 3.dp.toPx()),
        cornerRadius = CornerRadius(2.dp.toPx()),
    )
    drawRoundRect(
        color = lineColor,
        topLeft = Offset(w * 0.20f, h * 0.34f),
        size = Size(w * 0.45f, 3.dp.toPx()),
        cornerRadius = CornerRadius(2.dp.toPx()),
    )
    val center = Offset(w * 0.50f, h * 0.64f)
    val r = 7.dp.toPx()
    if (eInk) {
        drawCircle(color = accent, radius = r + 4.dp.toPx(), center = center, style = Stroke(1.2.dp.toPx()))
    } else if (phase in 0.15f..0.50f) {
        val t = (phase - 0.15f) / 0.35f
        drawCircle(
            color = accent.copy(alpha = (1f - t) * 0.6f),
            radius = r + t * 8.dp.toPx(),
            center = center,
            style = Stroke(1.5.dp.toPx()),
        )
    }
    drawCircle(color = bubbleFill, radius = r, center = center)
    drawCircle(color = bubbleContent, radius = r - 1.dp.toPx(), center = center, style = Stroke(1.2.dp.toPx()))
}

private fun DrawScope.drawDoubleTap(
    phase: Float,
    eInk: Boolean,
    accent: Color,
    bgText: Color,
    bubbleFill: Color,
    bubbleContent: Color,
) {
    val w = size.width
    val h = size.height
    val center = Offset(w * 0.50f, h * 0.60f)
    val r = 7.dp.toPx()
    if (!eInk) {
        val pulse1 = if (phase in 0.08f..0.28f) (phase - 0.08f) / 0.20f else -1f
        val pulse2 = if (phase in 0.30f..0.50f) (phase - 0.30f) / 0.20f else -1f
        for (p in listOf(pulse1, pulse2)) {
            if (p >= 0f) {
                drawCircle(
                    color = accent.copy(alpha = (1f - p) * 0.6f),
                    radius = r + p * 7.dp.toPx(),
                    center = center,
                    style = Stroke(1.5.dp.toPx()),
                )
            }
        }
    }
    drawCircle(color = bubbleFill, radius = r, center = center)
    drawCircle(color = bubbleContent, radius = r - 1.dp.toPx(), center = center, style = Stroke(1.2.dp.toPx()))
    // Aim dot alternating between above bubble and bubble center
    val aimProgress = if (eInk) 0f else when {
        phase < 0.45f -> 0f
        phase < 0.65f -> (phase - 0.45f) / 0.20f
        phase < 0.90f -> 1f
        else -> (1f - phase) / 0.10f
    }.coerceIn(0f, 1f)
    val aimY = lerp(h * 0.26f, center.y, aimProgress)
    val aimColor = if (aimProgress > 0.5f) bubbleContent else accent
    drawCircle(color = aimColor, radius = 2.5.dp.toPx(), center = Offset(center.x, aimY))
    if (eInk) {
        drawLine(
            color = bgText,
            start = Offset(center.x, h * 0.34f),
            end = Offset(center.x, center.y),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)),
        )
    }
}

private fun DrawScope.drawHoldBubble(
    phase: Float,
    eInk: Boolean,
    accent: Color,
    fg: Color,
    bubbleFill: Color,
    bubbleContent: Color,
) {
    val w = size.width
    val h = size.height
    val center = Offset(w * 0.50f, h * 0.72f)
    val r = 6.5.dp.toPx()
    drawCircle(color = bubbleFill, radius = r, center = center)
    drawCircle(color = bubbleContent, radius = r - 1.dp.toPx(), center = center, style = Stroke(1.2.dp.toPx()))

    val sweep = if (eInk) 280f else (phase / 0.45f).coerceIn(0f, 1f) * 360f
    if (sweep > 0f) {
        drawArc(
            color = accent,
            startAngle = -90f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(center.x - r - 2.5.dp.toPx(), center.y - r - 2.5.dp.toPx()),
            size = Size((r + 2.5.dp.toPx()) * 2, (r + 2.5.dp.toPx()) * 2),
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
        )
    }
    // Mini menu card above bubble
    val menuAlpha = if (eInk) 1f else if (phase >= 0.40f) ((phase - 0.40f) / 0.15f).coerceIn(0f, 1f) else 0f
    if (menuAlpha > 0f) {
        val cardLeft = w * 0.20f
        val cardTop = h * 0.14f
        val cardW = w * 0.60f
        val cardH = h * 0.36f
        drawRoundRect(
            color = if (eInk) Color.White else bubbleContent.copy(alpha = menuAlpha * 0.92f),
            topLeft = Offset(cardLeft, cardTop),
            size = Size(cardW, cardH),
            cornerRadius = CornerRadius(4.dp.toPx()),
        )
        drawRoundRect(
            color = fg.copy(alpha = menuAlpha * 0.55f),
            topLeft = Offset(cardLeft, cardTop),
            size = Size(cardW, cardH),
            cornerRadius = CornerRadius(4.dp.toPx()),
            style = Stroke(1.dp.toPx()),
        )
        // Mini flag dots row + menu line
        for (i in 0..2) {
            drawCircle(
                color = accent.copy(alpha = menuAlpha),
                radius = 1.8.dp.toPx(),
                center = Offset(cardLeft + 6.dp.toPx() + i * 6.dp.toPx(), cardTop + 5.dp.toPx()),
            )
        }
        drawRoundRect(
            color = fg.copy(alpha = menuAlpha * 0.6f),
            topLeft = Offset(cardLeft + 4.dp.toPx(), cardTop + 10.dp.toPx()),
            size = Size(cardW - 8.dp.toPx(), 2.2.dp.toPx()),
            cornerRadius = CornerRadius(1.dp.toPx()),
        )
    }
}

/** Compact 48dp icon or mini-badge for popup actions and settings tips. */
@Composable
fun TipBadgeVisual(
    badge: TipBadge,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInk.current
    val accent = if (eInk) Color.Black else MaterialTheme.colorScheme.primary
    val fg = if (eInk) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant

    VisualContainer(modifier) {
        when (badge) {
            TipBadge.ANKI_HOLD -> {
                HoldRingCanvas(accent)
                Icon(
                    painterResource(R.drawable.ic_add),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            TipBadge.AUDIO_HOLD -> {
                HoldRingCanvas(accent)
                Icon(
                    painterResource(R.drawable.ic_volume_up),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            TipBadge.TRANSLATE_HOLD -> {
                HoldRingCanvas(accent)
                Icon(
                    painterResource(R.drawable.ic_translate),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            TipBadge.COLLAPSE_DICT -> Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = accent.copy(alpha = if (eInk) 1f else 0.18f),
                    topLeft = Offset(w * 0.16f, h * 0.28f),
                    size = Size(w * 0.68f, h * 0.22f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = if (eInk) Stroke(1.2.dp.toPx()) else androidx.compose.ui.graphics.drawscope.Fill,
                )
                // Chevron pointing right (collapsed)
                val cx = w * 0.28f
                val cy = h * 0.39f
                drawLine(accent, Offset(cx - 2.dp.toPx(), cy - 2.5.dp.toPx()), Offset(cx + 1.5.dp.toPx(), cy), 1.5.dp.toPx(), StrokeCap.Round)
                drawLine(accent, Offset(cx + 1.5.dp.toPx(), cy), Offset(cx - 2.dp.toPx(), cy + 2.5.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Round)
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(w * 0.38f, h * 0.36f),
                    size = Size(w * 0.36f, 2.5.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
                // Collapsed second chip below
                drawRoundRect(
                    color = fg.copy(alpha = 0.45f),
                    topLeft = Offset(w * 0.16f, h * 0.60f),
                    size = Size(w * 0.50f, 3.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
            }
            TipBadge.FREQ_MORE -> Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = accent.copy(alpha = if (eInk) 1f else 0.2f),
                    topLeft = Offset(w * 0.14f, h * 0.36f),
                    size = Size(w * 0.44f, h * 0.28f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = if (eInk) Stroke(1.2.dp.toPx()) else androidx.compose.ui.graphics.drawscope.Fill,
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(w * 0.20f, h * 0.47f),
                    size = Size(w * 0.32f, 2.5.dp.toPx()),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
                // +N pill
                drawRoundRect(
                    color = fg.copy(alpha = 0.25f),
                    topLeft = Offset(w * 0.64f, h * 0.36f),
                    size = Size(w * 0.24f, h * 0.28f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
                val px = w * 0.76f
                val py = h * 0.50f
                drawLine(fg, Offset(px - 2.5.dp.toPx(), py), Offset(px + 2.5.dp.toPx(), py), 1.5.dp.toPx(), StrokeCap.Round)
                drawLine(fg, Offset(px, py - 2.5.dp.toPx()), Offset(px, py + 2.5.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Round)
            }
            TipBadge.TAG_INFO -> Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = fg.copy(alpha = 0.2f),
                    topLeft = Offset(w * 0.16f, h * 0.28f),
                    size = Size(w * 0.46f, h * 0.26f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
                drawLine(
                    color = accent,
                    start = Offset(w * 0.20f, h * 0.54f),
                    end = Offset(w * 0.58f, h * 0.54f),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                )
                // Info dot
                val ix = w * 0.76f
                val iy = h * 0.66f
                drawCircle(color = accent, radius = 6.dp.toPx(), center = Offset(ix, iy), style = Stroke(1.5.dp.toPx()))
                drawCircle(color = accent, radius = 1.dp.toPx(), center = Offset(ix, iy - 2.5.dp.toPx()))
                drawLine(accent, Offset(ix, iy - 0.5.dp.toPx()), Offset(ix, iy + 3.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Round)
            }
            TipBadge.TAP_LOOKUP -> Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = fg.copy(alpha = 0.3f),
                    topLeft = Offset(w * 0.16f, h * 0.26f),
                    size = Size(w * 0.68f, 3.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(w * 0.16f, h * 0.42f),
                    size = Size(w * 0.36f, 3.5.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
                drawRoundRect(
                    color = fg.copy(alpha = 0.3f),
                    topLeft = Offset(w * 0.58f, h * 0.42f),
                    size = Size(w * 0.26f, 3.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
                // Arrow pointing down-right
                val ax = w * 0.66f
                val ay = h * 0.68f
                drawLine(accent, Offset(ax - 5.dp.toPx(), ay), Offset(ax + 4.dp.toPx(), ay), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(accent, Offset(ax + 1.dp.toPx(), ay - 3.dp.toPx()), Offset(ax + 4.dp.toPx(), ay), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(accent, Offset(ax + 1.dp.toPx(), ay + 3.dp.toPx()), Offset(ax + 4.dp.toPx(), ay), 1.8.dp.toPx(), StrokeCap.Round)
            }
            TipBadge.TEXT_SELECTION -> Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = accent.copy(alpha = if (eInk) 0.25f else 0.28f),
                    topLeft = Offset(w * 0.22f, h * 0.32f),
                    size = Size(w * 0.56f, h * 0.24f),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                )
                drawRoundRect(
                    color = fg.copy(alpha = 0.7f),
                    topLeft = Offset(w * 0.26f, h * 0.41f),
                    size = Size(w * 0.48f, 3.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
                // Two selection handle teardrops/pins
                drawLine(accent, Offset(w * 0.22f, h * 0.32f), Offset(w * 0.22f, h * 0.66f), 1.6.dp.toPx())
                drawCircle(accent, 2.5.dp.toPx(), Offset(w * 0.22f, h * 0.68f))
                drawLine(accent, Offset(w * 0.78f, h * 0.32f), Offset(w * 0.78f, h * 0.66f), 1.6.dp.toPx())
                drawCircle(accent, 2.5.dp.toPx(), Offset(w * 0.78f, h * 0.68f))
            }
        }
    }
}

@Composable
fun TipIconVisual(
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
) {
    val tint = if (LocalEInk.current) Color.Black else MaterialTheme.colorScheme.primary
    VisualContainer(modifier) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * Compact 48dp illustration for the first-launch overview screen.
 * Draws a static high-contrast diagram when [LocalEInk] is active.
 */
@Composable
fun WelcomeIllustrationBox(
    illustration: WelcomeIllustration,
    modifier: Modifier = Modifier,
) {
    if (illustration == WelcomeIllustration.PULL_SCAN) {
        BubbleGestureAnimation(BubbleGesture.PULL_SCAN, modifier)
        return
    }
    val eInk = LocalEInk.current
    val phaseState = if (eInk) {
        null
    } else {
        val transition = rememberInfiniteTransition(label = "welcomeIllustration")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = LOOP_DURATION_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "phase",
        )
    }
    val accent = if (eInk) Color.Black else MaterialTheme.colorScheme.primary
    val fg = if (eInk) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant
    val cardBg = if (eInk) Color.White else MaterialTheme.colorScheme.surface
    val cardBorder = if (eInk) Color.Black else MaterialTheme.colorScheme.outlineVariant

    VisualContainer(modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val phase = phaseState?.value ?: 0.55f
            when (illustration) {
                WelcomeIllustration.POPUP_DICTIONARY ->
                    drawPopupDictionary(phase, eInk, accent, fg, cardBg, cardBorder)
                WelcomeIllustration.DICTIONARIES ->
                    drawDictionaries(phase, eInk, accent, fg, cardBg, cardBorder)
                WelcomeIllustration.OFFLINE_ANKI ->
                    drawOfflineAnki(phase, eInk, accent, fg, cardBg, cardBorder)
                WelcomeIllustration.PULL_SCAN -> Unit
            }
        }
    }
}

private fun DrawScope.drawPopupDictionary(
    phase: Float,
    eInk: Boolean,
    accent: Color,
    fg: Color,
    cardBg: Color,
    cardBorder: Color,
) {
    val w = size.width
    val h = size.height
    val appear = if (eInk) 1f else when {
        phase < 0.25f -> phase / 0.25f
        phase < 0.85f -> 1f
        else -> (1f - phase) / 0.15f
    }

    // Two subtle text lines at top; highlighted word pill in the first line
    drawRoundRect(
        color = accent.copy(alpha = if (eInk) 0.22f else 0.25f),
        topLeft = Offset(w * 0.16f, h * 0.16f),
        size = Size(w * 0.34f, 5.dp.toPx()),
        cornerRadius = CornerRadius(2.dp.toPx()),
    )
    drawRoundRect(
        color = accent,
        topLeft = Offset(w * 0.18f, h * 0.19f),
        size = Size(w * 0.30f, 2.5.dp.toPx()),
        cornerRadius = CornerRadius(1.dp.toPx()),
    )
    drawRoundRect(
        color = fg.copy(alpha = 0.28f),
        topLeft = Offset(w * 0.54f, h * 0.19f),
        size = Size(w * 0.30f, 2.5.dp.toPx()),
        cornerRadius = CornerRadius(1.dp.toPx()),
    )

    // Pop-up dictionary card rising underneath the highlighted word
    val yOffset = lerp(4.dp.toPx(), 0f, appear)
    val cardTop = h * 0.36f + yOffset
    val cardH = h * 0.48f
    drawRoundRect(
        color = cardBg.copy(alpha = appear),
        topLeft = Offset(w * 0.14f, cardTop),
        size = Size(w * 0.72f, cardH),
        cornerRadius = CornerRadius(5.dp.toPx()),
    )
    drawRoundRect(
        color = cardBorder.copy(alpha = appear),
        topLeft = Offset(w * 0.14f, cardTop),
        size = Size(w * 0.72f, cardH),
        cornerRadius = CornerRadius(5.dp.toPx()),
        style = Stroke(1.2.dp.toPx()),
    )
    // Headword bar + two definition lines
    drawRoundRect(
        color = accent.copy(alpha = appear),
        topLeft = Offset(w * 0.22f, cardTop + cardH * 0.22f),
        size = Size(w * 0.34f, 3.dp.toPx()),
        cornerRadius = CornerRadius(1.5.dp.toPx()),
    )
    drawRoundRect(
        color = fg.copy(alpha = 0.5f * appear),
        topLeft = Offset(w * 0.22f, cardTop + cardH * 0.50f),
        size = Size(w * 0.54f, 2.2.dp.toPx()),
        cornerRadius = CornerRadius(1.dp.toPx()),
    )
    drawRoundRect(
        color = fg.copy(alpha = 0.35f * appear),
        topLeft = Offset(w * 0.22f, cardTop + cardH * 0.72f),
        size = Size(w * 0.42f, 2.2.dp.toPx()),
        cornerRadius = CornerRadius(1.dp.toPx()),
    )
}

private fun DrawScope.drawDictionaries(
    phase: Float,
    eInk: Boolean,
    accent: Color,
    fg: Color,
    cardBg: Color,
    cardBorder: Color,
) {
    val w = size.width
    val h = size.height
    // Miniature dictionary book body
    val bookLeft = w * 0.20f
    val bookTop = h * 0.18f
    val bookW = w * 0.54f
    val bookH = h * 0.64f
    drawRoundRect(
        color = cardBg,
        topLeft = Offset(bookLeft, bookTop),
        size = Size(bookW, bookH),
        cornerRadius = CornerRadius(4.dp.toPx()),
    )
    drawRoundRect(
        color = cardBorder,
        topLeft = Offset(bookLeft, bookTop),
        size = Size(bookW, bookH),
        cornerRadius = CornerRadius(4.dp.toPx()),
        style = Stroke(1.2.dp.toPx()),
    )
    // Spine stripe
    drawRoundRect(
        color = accent.copy(alpha = if (eInk) 0.9f else 0.85f),
        topLeft = Offset(bookLeft, bookTop),
        size = Size(4.dp.toPx(), bookH),
        cornerRadius = CornerRadius(2.dp.toPx()),
    )
    // Two horizontal lines on the book cover
    drawRoundRect(
        color = fg.copy(alpha = 0.55f),
        topLeft = Offset(bookLeft + 8.dp.toPx(), bookTop + bookH * 0.30f),
        size = Size(bookW * 0.48f, 2.5.dp.toPx()),
        cornerRadius = CornerRadius(1.dp.toPx()),
    )
    drawRoundRect(
        color = fg.copy(alpha = 0.32f),
        topLeft = Offset(bookLeft + 8.dp.toPx(), bookTop + bookH * 0.48f),
        size = Size(bookW * 0.36f, 2.2.dp.toPx()),
        cornerRadius = CornerRadius(1.dp.toPx()),
    )

    // Corner badge: pulses/settles to checkmark
    val badgeCx = w * 0.74f
    val badgeCy = h * 0.72f
    val badgeR = 6.5.dp.toPx()
    val pulse = if (eInk) 1f else 0.88f + 0.12f * kotlin.math.sin(phase * Math.PI * 2.0).toFloat()
    drawCircle(color = accent, radius = badgeR * pulse, center = Offset(badgeCx, badgeCy))
    // Checkmark inside badge
    drawLine(
        color = Color.White,
        start = Offset(badgeCx - 3.dp.toPx(), badgeCy + 0.2.dp.toPx()),
        end = Offset(badgeCx - 0.6.dp.toPx(), badgeCy + 2.6.dp.toPx()),
        strokeWidth = 1.6.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = Color.White,
        start = Offset(badgeCx - 0.6.dp.toPx(), badgeCy + 2.6.dp.toPx()),
        end = Offset(badgeCx + 3.2.dp.toPx(), badgeCy - 2.2.dp.toPx()),
        strokeWidth = 1.6.dp.toPx(),
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawOfflineAnki(
    phase: Float,
    eInk: Boolean,
    accent: Color,
    fg: Color,
    cardBg: Color,
    cardBorder: Color,
) {
    val w = size.width
    val h = size.height
    // Back stacked card
    drawRoundRect(
        color = fg.copy(alpha = 0.14f),
        topLeft = Offset(w * 0.24f, h * 0.18f),
        size = Size(w * 0.56f, h * 0.50f),
        cornerRadius = CornerRadius(4.dp.toPx()),
    )
    // Front flashcard
    val cardLeft = w * 0.16f
    val cardTop = h * 0.26f
    val cardW = w * 0.58f
    val cardH = h * 0.52f
    drawRoundRect(
        color = cardBg,
        topLeft = Offset(cardLeft, cardTop),
        size = Size(cardW, cardH),
        cornerRadius = CornerRadius(4.dp.toPx()),
    )
    drawRoundRect(
        color = cardBorder,
        topLeft = Offset(cardLeft, cardTop),
        size = Size(cardW, cardH),
        cornerRadius = CornerRadius(4.dp.toPx()),
        style = Stroke(1.2.dp.toPx()),
    )
    drawRoundRect(
        color = fg.copy(alpha = 0.6f),
        topLeft = Offset(cardLeft + 5.dp.toPx(), cardTop + cardH * 0.28f),
        size = Size(cardW * 0.55f, 2.8.dp.toPx()),
        cornerRadius = CornerRadius(1.2.dp.toPx()),
    )
    drawRoundRect(
        color = fg.copy(alpha = 0.3f),
        topLeft = Offset(cardLeft + 5.dp.toPx(), cardTop + cardH * 0.54f),
        size = Size(cardW * 0.42f, 2.2.dp.toPx()),
        cornerRadius = CornerRadius(1.dp.toPx()),
    )

    // Animated '+' export badge in bottom-right
    val pop = if (eInk) 1f else {
        when {
            phase < 0.3f -> lerp(0.82f, 1.08f, phase / 0.3f)
            phase < 0.5f -> lerp(1.08f, 1f, (phase - 0.3f) / 0.2f)
            else -> 1f
        }
    }
    val bx = w * 0.74f
    val by = h * 0.74f
    val br = 6.5.dp.toPx() * pop
    drawCircle(color = accent, radius = br, center = Offset(bx, by))
    val arm = 3.2.dp.toPx() * pop
    drawLine(Color.White, Offset(bx - arm, by), Offset(bx + arm, by), 1.6.dp.toPx(), StrokeCap.Round)
    drawLine(Color.White, Offset(bx, by - arm), Offset(bx, by + arm), 1.6.dp.toPx(), StrokeCap.Round)
}

@Composable
private fun HoldRingCanvas(accent: Color) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val r = 16.dp.toPx()
        drawArc(
            color = accent.copy(alpha = 0.65f),
            startAngle = -90f,
            sweepAngle = 275f,
            useCenter = false,
            topLeft = Offset(center.x - r, center.y - r),
            size = Size(r * 2, r * 2),
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

private fun lerp(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction
