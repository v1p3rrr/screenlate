package com.vpr.screenlate.audio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vpr.screenlate.R
import kotlin.math.sin
import com.vpr.screenlate.overlay.R as OverlayR

private val RecordingRed = Color(0xFFE53935)

internal data class GuidePalette(
    val eInk: Boolean,
    val surface: Color,
    val surfaceAlt: Color,
    val outline: Color,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val recDot: Color,
)

@Composable
internal fun rememberGuidePalette(eInk: Boolean): GuidePalette {
    val colors = MaterialTheme.colorScheme
    return if (eInk) {
        GuidePalette(
            eInk = true,
            surface = Color.White,
            surfaceAlt = Color.White,
            outline = Color.Black,
            ink = Color.Black,
            muted = Color.Black.copy(alpha = 0.55f),
            accent = Color.Black,
            onAccent = Color.White,
            recDot = Color.Black,
        )
    } else {
        GuidePalette(
            eInk = false,
            surface = colors.surface,
            surfaceAlt = colors.surfaceContainerHigh,
            outline = colors.outlineVariant,
            ink = colors.onSurface,
            muted = colors.onSurfaceVariant,
            accent = colors.primary,
            onAccent = colors.onPrimary,
            recDot = RecordingRed,
        )
    }
}

@Composable
internal fun GuideScene(page: GuidePage, phase: Float, palette: GuidePalette, animated: Boolean) {
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.25f)
    val height = if (page == GuidePage.CONTROLS) 316.dp else 206.dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height * fontScale)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (page) {
            GuidePage.SETUP -> SetupAnkiScene(phase, palette)
            GuidePage.RECORD -> RecordingMenuScene(phase, palette, starting = true, animated = animated)
            GuidePage.LOOKUP -> LookupAndAddScene(phase, palette)
            GuidePage.REFRESH -> RefreshContinuationScene(phase, palette)
            GuidePage.CUT -> CutPauseScene(phase, palette)
            GuidePage.SAVE -> ListenAndSaveScene(phase, palette)
            GuidePage.CONTROLS -> EditorControlsScene(phase, palette, animated)
            GuidePage.RECOVERY -> RecordingMenuScene(phase, palette, starting = false, animated = animated)
        }
    }
}

/** Page 1: Anki field template card with {sentence-audio} inserted and optional {screenshot}. */
@Composable
private fun SetupAnkiScene(phase: Float, p: GuidePalette) {
    val inserted = p.eInk || phase >= 0.32f
    val checked = p.eInk || phase >= 0.52f
    MiniCard(p, Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(R.string.anki_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = p.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (checked) {
                    StatusDotBadge("✓", p.accent, p.onAccent)
                }
            }
            // SentenceAudio field box
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (inserted && !p.eInk) p.accent.copy(alpha = 0.08f) else p.surfaceAlt)
                    .border(
                        width = if (inserted) 1.5.dp else 1.dp,
                        color = if (inserted) p.accent else p.outline,
                        shape = RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "SentenceAudio",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.muted,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (inserted) {
                        TokenChip("{sentence-audio}", p, highlighted = true)
                    } else {
                        Text("…", style = MaterialTheme.typography.bodySmall, color = p.muted)
                    }
                }
            }
            // Optional picture field box
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(p.surfaceAlt)
                    .border(1.dp, p.outline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Picture", style = MaterialTheme.typography.labelSmall, color = p.muted)
                TokenChip("{screenshot}", p, highlighted = false)
            }
        }
    }
}

/** The same bubble menu starts or stops capture from a long press. */
@Composable
private fun RecordingMenuScene(phase: Float, p: GuidePalette, starting: Boolean, animated: Boolean) {
    val holding = animated && phase in 0.08f..<0.30f
    val menuOpen = !animated || phase in 0.30f..<0.68f
    val menuPressed = animated && phase in 0.55f..<0.68f
    val recording = if (starting) animated && phase >= 0.68f else !animated || phase < 0.68f
    val label = if (starting) OverlayR.string.overlay_menu_recording_start else OverlayR.string.overlay_menu_recording_stop
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    MiniCard(p, Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(10.dp)) {
            if (menuOpen) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = p.surfaceAlt,
                    border = BorderStroke(1.dp, p.outline),
                    shadowElevation = if (p.eInk) 0.dp else 3.dp,
                    modifier = Modifier.align(Alignment.CenterStart).padding(end = 49.dp).fillMaxWidth(),
                ) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text(
                            text = stringResource(OverlayR.string.overlay_menu_open_app),
                            style = MaterialTheme.typography.labelMedium,
                            color = p.ink,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (menuPressed) p.accent.copy(alpha = 0.18f) else Color.Transparent)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = stringResource(label),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (menuPressed) p.accent else p.ink,
                                )
                                Text("?", color = p.muted, fontSize = 14.sp)
                            }
                            if (menuPressed) {
                                Canvas(Modifier.matchParentSize()) {
                                    drawTouchFinger(Offset(center.x, center.y), p)
                                }
                            }
                        }
                    }
                }
            }

            Canvas(Modifier.align(Alignment.CenterEnd).size(width = 48.dp, height = 128.dp)) {
                val edge = if (rtl) 3.dp.toPx() else size.width - 3.dp.toPx()
                val bubble = Offset(if (rtl) 20.dp.toPx() else size.width - 20.dp.toPx(), size.height / 2f)
                val radius = 15.dp.toPx()
                drawLine(p.outline, Offset(edge, 0f), Offset(edge, size.height), 1.5.dp.toPx(), StrokeCap.Round)
                if (holding) {
                    val ring = radius + 4.dp.toPx()
                    drawArc(
                        color = p.accent,
                        startAngle = -90f,
                        sweepAngle = ((phase - 0.08f) / 0.22f) * 360f,
                        useCenter = false,
                        topLeft = bubble - Offset(ring, ring),
                        size = Size(ring * 2f, ring * 2f),
                        style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
                drawBubbleIcon(bubble, radius, p, showRecDot = recording)
                if (holding) drawTouchFinger(bubble + Offset(-3.dp.toPx(), 2.dp.toPx()), p, fromAbove = false)
            }
        }
    }
}

/** Page 3: Video with subtitles -> pull bubble onto word -> popup opens -> tap + to open editor. */
@Composable
private fun LookupAndAddScene(phase: Float, p: GuidePalette) {
    val bubbleProgress = guideDrag(phase, 0.09f, 0.34f)
    val showPause = !p.eInk && phase in 0.22f..0.46f
    val showPopup = p.eInk || phase >= 0.38f
    val addTap = !p.eInk && phase in 0.62f..0.76f
    val addPressed = p.eInk || phase >= 0.72f
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    MiniCard(p, Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(10.dp)) {
            // Video frame with subtitles at bottom
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (p.eInk) Color.White else p.surfaceAlt)
                    .border(1.dp, p.outline, RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top area: optional auto-pause badge or popup preview
                if (showPopup) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = p.surface,
                        border = BorderStroke(1.2.dp, if (addPressed) p.accent else p.outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.width(48.dp).height(9.dp).clip(RoundedCornerShape(4.dp)).background(p.accent))
                                    Box(Modifier.width(30.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.muted.copy(alpha = 0.35f)))
                                }
                                Box {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (addPressed || addTap) p.accent else p.surfaceAlt,
                                        border = BorderStroke(1.dp, if (addPressed || addTap) p.accent else p.outline),
                                        modifier = Modifier.size(24.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                "+",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = if (addPressed || addTap) p.onAccent else p.ink,
                                            )
                                        }
                                    }
                                    if (addTap) {
                                        Canvas(Modifier.matchParentSize()) {
                                            drawTouchFinger(center - Offset(5.dp.toPx(), 0f), p, fromAbove = false)
                                        }
                                    }
                                }
                            }
                            if (addPressed) {
                                // Mini waveform strip indicating audio editor opens next
                                Canvas(Modifier.fillMaxWidth().height(26.dp)) {
                                    drawMiniWaveform(
                                        p = p,
                                        bars = 34,
                                        startFrac = 0.08f,
                                        endFrac = 0.88f,
                                        visibleUntil = 1f,
                                        pauseRange = null,
                                        cutApplied = false,
                                        playheadFrac = null,
                                    )
                                }
                            } else {
                                Box(Modifier.fillMaxWidth(0.75f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.muted.copy(alpha = 0.3f)))
                                Box(Modifier.fillMaxWidth(0.52f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.muted.copy(alpha = 0.22f)))
                            }
                        }
                    }
                } else {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        if (showPause) {
                            Surface(
                                shape = CircleShape,
                                color = if (p.eInk) Color.White else p.surface.copy(alpha = 0.9f),
                                border = BorderStroke(1.dp, p.outline),
                                modifier = Modifier.size(34.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("⏸", fontSize = 14.sp, color = p.ink)
                                }
                            }
                        }
                    }
                }

                // Subtitle bar at bottom
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (p.eInk) Color.White else p.surface)
                        .border(1.dp, p.outline.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(34.dp).height(7.dp).clip(RoundedCornerShape(3.dp)).background(p.muted.copy(alpha = 0.35f)))
                    Box(
                        Modifier
                            .width(44.dp)
                            .height(9.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (bubbleProgress > 0.85f) p.accent.copy(alpha = if (p.eInk) 0.9f else 0.32f) else p.muted.copy(alpha = 0.45f))
                            .border(1.dp, if (bubbleProgress > 0.85f) p.accent else Color.Transparent, RoundedCornerShape(3.dp)),
                    )
                    Box(Modifier.width(48.dp).height(7.dp).clip(RoundedCornerShape(3.dp)).background(p.muted.copy(alpha = 0.35f)))
                }
            }

            // Moving floating bubble aimed at the subtitle word
            Canvas(Modifier.fillMaxSize()) {
                val startX = size.width - 18.dp.toPx()
                // Frame inset, subtitle inset, first placeholder, gap, half of the highlighted word.
                val targetX = 78.dp.toPx()
                val x = lerp(startX, targetX, bubbleProgress)
                val bx = if (rtl) size.width - x else x
                val by = size.height - lerp(40.dp.toPx(), 11.dp.toPx(), bubbleProgress) -
                    20.dp.toPx() * sin(bubbleProgress * Math.PI).toFloat()
                val bubble = Offset(bx, by)
                drawBubbleIcon(bubble, 12.dp.toPx(), p, showRecDot = true)
                val aim = bubble - Offset(0f, 7.5.dp.toPx())
                drawCircle(p.surface, 4.dp.toPx(), aim)
                drawCircle(p.accent, 2.8.dp.toPx(), aim)
                if (!p.eInk && phase in 0.04f..0.35f) drawTouchFinger(bubble + Offset(2.dp.toPx(), 4.dp.toPx()), p)
            }
        }
    }
}

/** Page 4: Play video outside editor -> tap Refresh -> new audio appends on right without shrinking left -> drag right handle. */
@Composable
private fun RefreshContinuationScene(phase: Float, p: GuidePalette) {
    val playingVideo = !p.eInk && phase < 0.40f
    val refreshTap = !p.eInk && phase in 0.38f..<0.49f
    val hasTail = p.eInk || phase >= 0.49f
    val rightHandle = when {
        p.eInk -> 0.90f
        phase < 0.56f -> 0.44f
        else -> lerp(0.44f, 0.90f, guideDrag(phase, 0.57f, 0.84f))
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Top mini video player bar
        MiniCard(p, Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (playingVideo) p.accent else p.surfaceAlt,
                    border = BorderStroke(1.dp, if (playingVideo) p.accent else p.outline),
                    modifier = Modifier.size(24.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("▶", fontSize = 10.sp, color = if (playingVideo) p.onAccent else p.ink)
                    }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(p.outline.copy(alpha = 0.4f)),
                ) {
                    val progress = if (p.eInk) 0.75f else lerp(0.35f, 0.85f, (phase / 0.40f).coerceIn(0f, 1f))
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(p.accent))
                }
                Box(Modifier.size(7.dp).clip(CircleShape).background(p.recDot))
            }
        }

        // Bottom mini audio editor with compact top Refresh pill + waveform anchored in place as new audio appends
        MiniCard(p, Modifier.fillMaxWidth().weight(1f)) {
            Column(
                modifier = Modifier.fillMaxSize().padding(10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(p.recDot))
                        EditorTitle(p)
                    }
                    Spacer(Modifier.width(6.dp))
                    ActionChip(
                        label = "↻ ${stringResource(OverlayR.string.audio_editor_refresh)}",
                        p = p,
                        active = refreshTap || p.eInk,
                        touched = refreshTap,
                        fingerFromAbove = false,
                    )
                }
                Canvas(Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp)) {
                    drawMiniWaveform(
                        p = p,
                        bars = 44,
                        startFrac = 0.08f,
                        endFrac = rightHandle,
                        visibleUntil = if (hasTail) 1f else 0.46f,
                        pauseRange = 0.44f..0.60f,
                        cutApplied = false,
                        playheadFrac = null,
                        touchedBoundary = rightHandle.takeIf { !p.eInk && phase in 0.55f..0.85f },
                        view = 0f..1f,
                    )
                }
            }
        }
    }
}

/** Page 5: Find silence -> dashed draft cut over pause -> Apply (below stable edit row) -> pause collapses to seam. */
@Composable
private fun CutPauseScene(phase: Float, p: GuidePalette) {
    val findActive = !p.eInk && phase in 0.06f..<0.24f
    val showDraft = !p.eInk && phase in 0.22f..<0.65f
    val applyActive = !p.eInk && phase in 0.56f..<0.65f
    val applied = p.eInk || phase >= 0.65f
    val draftEnd = lerp(0.55f, 0.60f, guideDrag(phase, 0.35f, 0.54f))
    val listenTap = applied && !p.eInk && phase in 0.69f..<0.77f
    val preview = applied && phase >= 0.73f
    val playhead = if (preview) lerp(0.25f, 0.59f, ((phase - 0.73f) / 0.25f).coerceIn(0f, 1f)) else null

    MiniCard(p, Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            EditorTitle(p)

            Canvas(Modifier.fillMaxWidth().weight(1f).padding(vertical = 6.dp)) {
                drawMiniWaveform(
                    p = p,
                    bars = 44,
                    startFrac = 0.08f,
                    endFrac = if (applied) 0.68f else 0.90f,
                    visibleUntil = 1f,
                    pauseRange = 0.38f..0.60f,
                    cutApplied = applied,
                    playheadFrac = playhead,
                    draftCutRange = if (showDraft) 0.38f..draftEnd else null,
                    touchedBoundary = draftEnd.takeIf { !p.eInk && phase in 0.33f..0.55f },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionChip(stringResource(OverlayR.string.audio_editor_cut), p, active = false)
                ActionChip(
                    stringResource(OverlayR.string.audio_editor_find_silence), p,
                    active = findActive, touched = findActive, modifier = Modifier.weight(1f, fill = false),
                )
                ActionChip("↶", p, active = false, enabled = applied)
            }
            if (showDraft) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(OverlayR.string.audio_editor_found_pauses, 1),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = p.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ActionChip(stringResource(OverlayR.string.audio_editor_apply), p, active = applyActive, touched = applyActive)
                    ActionChip(stringResource(OverlayR.string.audio_editor_dismiss), p, active = false)
                }
            }
            Box(Modifier.padding(top = 4.dp)) {
                ActionChip(
                    stringResource(OverlayR.string.audio_editor_listen),
                    p,
                    active = preview && !p.eInk,
                    touched = listenTap,
                )
            }
        }
    }
}

/** Page 6: Trim start/end -> toggle Result/Original -> tap Add -> clip saved to Anki. */
@Composable
private fun ListenAndSaveScene(phase: Float, p: GuidePalette) {
    if (!p.eInk && phase >= 0.91f) {
        SavedAudioScene(p)
        return
    }
    val startHandle = lerp(0.06f, 0.16f, guideDrag(phase, 0.07f, 0.23f))
    val endHandle = lerp(0.94f, 0.84f, guideDrag(phase, 0.29f, 0.44f))
    val playTap = !p.eInk && phase in 0.45f..<0.53f
    val resultPreview = phase in 0.47f..0.66f
    val origTap = !p.eInk && phase in 0.67f..<0.75f
    val isOriginal = !p.eInk && phase in 0.69f..<0.85f
    val originalPreview = isOriginal && phase >= 0.75f
    val addTap = !p.eInk && phase in 0.85f..<0.91f
    val addPressed = p.eInk || phase >= 0.87f
    val playhead = when {
        p.eInk -> 0.50f
        originalPreview -> lerp(startHandle, 0.53f, ((phase - 0.75f) / 0.10f).coerceIn(0f, 1f))
        phase >= 0.85f -> 0.53f
        phase >= 0.47f -> lerp(startHandle, endHandle, ((phase - 0.47f) / 0.19f).coerceIn(0f, 1f))
        else -> null
    }

    MiniCard(p, Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EditorTitle(p, Modifier.weight(1f))
            }

            Canvas(Modifier.fillMaxWidth().weight(1f).padding(vertical = 6.dp)) {
                drawMiniWaveform(
                    p = p,
                    bars = 42,
                    startFrac = startHandle,
                    endFrac = endHandle,
                    visibleUntil = 1f,
                    pauseRange = null,
                    cutApplied = false,
                    playheadFrac = playhead,
                    touchedBoundary = if (p.eInk) null else when (phase) {
                        in 0.05f..0.24f -> startHandle
                        in 0.27f..0.45f -> endHandle
                        else -> null
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ActionChip("▶", p, active = !p.eInk && (resultPreview || originalPreview), touched = playTap)
                ActionChip(
                    stringResource(OverlayR.string.audio_editor_result), p,
                    active = !isOriginal, modifier = Modifier.weight(1f, fill = false),
                )
                ActionChip(
                    stringResource(OverlayR.string.audio_editor_original), p,
                    active = isOriginal, touched = origTap, modifier = Modifier.weight(1f, fill = false),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(OverlayR.string.audio_editor_without),
                    style = MaterialTheme.typography.labelSmall,
                    color = p.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ActionChip(stringResource(OverlayR.string.audio_editor_add), p, active = addPressed, touched = addTap)
            }
        }
    }
}

@Composable
private fun SavedAudioScene(p: GuidePalette) {
    MiniCard(p, Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            MiniCard(p, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(58.dp).height(9.dp).clip(RoundedCornerShape(4.dp)).background(p.accent))
                        ActionChip("📖", p, active = true)
                    }
                    Box(Modifier.fillMaxWidth(0.78f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.outline))
                    Box(Modifier.fillMaxWidth(0.54f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.outline))
                }
            }
        }
    }
}

/** Page 7: one editor action at a time, keeping previous changes visible. */
@Composable
private fun EditorControlsScene(phase: Float, p: GuidePalette, animated: Boolean) {
    val step = if (animated) GuideControlStep.at(phase) else GuideControlStep.NUDGE
    val progress = if (animated) (phase * GuideControlStep.entries.size - step.ordinal).coerceIn(0f, 1f) else 0.94f
    val pressed = animated && progress in 0.16f..0.49f
    val afterTap = progress >= 0.42f
    val zoom = guideDrag(progress, 0.20f, 0.61f).coerceAtMost(1f)
    val view = guideControlsViewport(step, zoom, afterTap)
    val closingFineControls = step == GuideControlStep.SPEED && progress < 0.23f
    val hasFineControls = closingFineControls ||
        (step in GuideControlStep.FINE_TUNE..GuideControlStep.NUDGE && (step != GuideControlStep.FINE_TUNE || afterTap))
    val autoEnabled = step >= GuideControlStep.NUDGE || (step == GuideControlStep.AUTO && afterTap)
    val nudged = step > GuideControlStep.NUDGE || (step == GuideControlStep.NUDGE && afterTap)
    val end = if (nudged) 0.76f else 0.73f
    val playhead = when {
        step == GuideControlStep.NUDGE && afterTap -> lerp(0.61f, end, ((progress - 0.42f) / 0.58f).coerceIn(0f, 1f))
        step > GuideControlStep.SEEK || (step == GuideControlStep.SEEK && afterTap) -> 0.56f
        else -> 0.40f
    }

    if ((step == GuideControlStep.COLLAPSE && afterTap) || step == GuideControlStep.DRAG_BAR) {
        CollapsedEditorScene(
            p,
            dragging = step == GuideControlStep.DRAG_BAR && progress in 0.12f..0.68f,
            progress = if (step == GuideControlStep.DRAG_BAR) zoom else 0f,
        )
        return
    }

    val expanded = step in GuideControlStep.EXPAND..GuideControlStep.COLLAPSE &&
        (step != GuideControlStep.EXPAND || afterTap)
    MiniCard(p, Modifier.fillMaxSize().padding(horizontal = if (expanded) 0.dp else 12.dp)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("⠿", color = p.muted)
                EditorTitle(p, Modifier.weight(1f))
                val collapsePressed = step == GuideControlStep.COLLAPSE && pressed
                val expandPressed = step == GuideControlStep.EXPAND && pressed
                EditorIconButton(EditorIcon.COLLAPSE, p, active = collapsePressed, touched = collapsePressed)
                EditorIconButton(
                    if (expanded) EditorIcon.COMPACT else EditorIcon.EXPAND,
                    p, active = expandPressed, touched = expandPressed,
                )
            }
            Canvas(Modifier.fillMaxWidth().height(19.dp)) {
                drawMiniOverview(p, view)
            }
            Canvas(Modifier.fillMaxWidth().weight(1f)) {
                drawMiniWaveform(
                    p = p,
                    bars = 56,
                    startFrac = 0.24f,
                    endFrac = end,
                    visibleUntil = 1f,
                    pauseRange = 0.43f..0.55f,
                    cutApplied = false,
                    playheadFrac = playhead,
                    view = view,
                )
                val touchY = size.height * 0.56f
                if (animated && progress in 0.12f..0.68f) {
                    when (step) {
                        GuideControlStep.ZOOM -> {
                            val separation = size.width * lerp(0.12f, 0.32f, zoom)
                            drawTouchFinger(Offset(size.width / 2f - separation, touchY), p)
                            drawTouchFinger(Offset(size.width / 2f + separation, touchY), p, fromAbove = false)
                        }
                        GuideControlStep.PAN -> drawTouchFinger(Offset(size.width * lerp(0.70f, 0.56f, zoom), touchY), p)
                        GuideControlStep.SEEK -> {
                            val offset = (0.56f - view.start) / (view.endInclusive - view.start)
                            val inset = 7.dp.toPx()
                            drawTouchFinger(Offset(inset + offset * (size.width - 2 * inset), size.height - inset), p)
                        }
                        else -> Unit
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val endTime = if (nudged) "+0:01.1" else "+0:01.0"
                Text(
                    "−0:00.8 · $endTime",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = p.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val focusPressed = step == GuideControlStep.FOCUS && pressed
                EditorIconButton(EditorIcon.FOCUS, p, active = focusPressed, touched = focusPressed)
                EditorIconButton(EditorIcon.ZOOM_OUT, p, active = false)
                EditorIconButton(EditorIcon.ZOOM_IN, p, active = false)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ActionChip(stringResource(OverlayR.string.audio_editor_cut), p, active = false)
                ActionChip(
                    stringResource(OverlayR.string.audio_editor_find_silence),
                    p,
                    active = false,
                    modifier = Modifier.weight(1f),
                )
                EditorIconButton(
                    EditorIcon.BOUNDARIES,
                    p,
                    active = (hasFineControls && !closingFineControls) || (step == GuideControlStep.FINE_TUNE && pressed),
                    touched = (step == GuideControlStep.FINE_TUNE && pressed) || (closingFineControls && progress >= 0.08f),
                )
            }
            if (hasFineControls) {
                FineControlsScene(
                    p = p,
                    autoEnabled = autoEnabled,
                    autoTouched = step == GuideControlStep.AUTO && pressed,
                    nudgePressed = step == GuideControlStep.NUDGE && pressed,
                    label = stringResource(OverlayR.string.audio_editor_seconds_short, "0.1"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    ActionChip(
                        stringResource(OverlayR.string.audio_editor_listen),
                        p,
                        active = step == GuideControlStep.NUDGE && afterTap && animated,
                    )
                }
                Box {
                    val slow = step > GuideControlStep.SPEED || (step == GuideControlStep.SPEED && progress > 0.78f)
                    val speedTap = step == GuideControlStep.SPEED && progress in 0.16f..0.40f
                    ActionChip(
                        if (slow) "0.75× ⌄" else "1× ⌄",
                        p,
                        active = speedTap,
                        touched = speedTap,
                    )
                    if (step == GuideControlStep.SPEED && progress in 0.39f..0.78f) {
                        Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomEnd) {
                            SpeedMenuScene(p, choosing = progress >= 0.58f, touched = animated && progress in 0.56f..0.74f)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeedMenuScene(p: GuidePalette, choosing: Boolean, touched: Boolean = false) {
    Box(modifier = Modifier.offset(y = (-25).dp).wrapContentHeight(Alignment.Bottom, unbounded = true).width(62.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = p.surface,
            border = BorderStroke(1.dp, p.outline),
            shadowElevation = if (p.eInk) 0.dp else 3.dp,
        ) {
            Column {
                for (speed in listOf("0.5×", "0.75×", "1×")) {
                    val highlighted = speed == if (choosing) "0.75×" else "1×"
                    Text(
                        speed,
                        modifier = Modifier.fillMaxWidth()
                            .background(if (highlighted) p.accent.copy(alpha = 0.18f) else Color.Transparent)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        color = if (highlighted) p.accent else p.ink,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
            }
        }
        if (touched) {
            Canvas(Modifier.matchParentSize()) {
                drawTouchFinger(Offset(center.x - 4.dp.toPx(), center.y), p, fromAbove = false)
            }
        }
    }
}

private enum class EditorIcon { COLLAPSE, EXPAND, COMPACT, BOUNDARIES, FOCUS, ZOOM_OUT, ZOOM_IN, WAVEFORM }

@Composable
private fun EditorIconButton(icon: EditorIcon, p: GuidePalette, active: Boolean, touched: Boolean = false) {
    Box {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (active) p.accent else p.surfaceAlt,
            border = BorderStroke(1.dp, if (active || icon == EditorIcon.BOUNDARIES) p.accent else p.outline),
            modifier = Modifier.size(25.dp),
        ) {
            val color = when {
                active -> p.onAccent
                icon == EditorIcon.BOUNDARIES -> p.accent
                else -> p.ink
            }
            Canvas(Modifier.padding(5.dp)) { drawEditorIcon(icon, color, if (active) p.accent else p.surfaceAlt) }
        }
        if (touched) {
            Canvas(Modifier.matchParentSize()) {
                val headerAction = icon in EditorIcon.COLLAPSE..EditorIcon.COMPACT
                drawTouchFinger(center, p, fromAbove = !headerAction)
            }
        }
    }
}

private fun DrawScope.drawEditorIcon(icon: EditorIcon, color: Color, background: Color = Color.Transparent) {
    val unit = size.width / 16f
    val stroke = 1.4.dp.toPx()
    fun point(x: Number, y: Number) = Offset(x.toFloat() * unit, y.toFloat() * unit)
    fun line(x1: Number, y1: Number, x2: Number, y2: Number) {
        drawLine(color, point(x1, y1), point(x2, y2), stroke, StrokeCap.Round)
    }
    when (icon) {
        EditorIcon.COLLAPSE -> line(3, 8, 13, 8)
        EditorIcon.EXPAND -> {
            line(3, 13, 13, 3)
            line(9, 3, 13, 3)
            line(13, 3, 13, 7)
            line(3, 9, 3, 13)
            line(3, 13, 7, 13)
        }
        EditorIcon.COMPACT -> {
            line(3, 13, 7, 9)
            line(3, 9, 7, 9)
            line(7, 9, 7, 13)
            line(13, 3, 9, 7)
            line(9, 3, 9, 7)
            line(9, 7, 13, 7)
        }
        EditorIcon.BOUNDARIES -> {
            for (left in listOf(1, 10)) {
                drawRoundRect(color, point(left, 2), Size(5 * unit, 12 * unit), CornerRadius(1.3f * unit))
                val tipX = if (left == 1) left + 1.6f else left + 3.4f
                val backX = if (left == 1) left + 3.4f else left + 1.6f
                drawLine(background, point(backX, 6), point(tipX, 8), unit, StrokeCap.Round)
                drawLine(background, point(tipX, 8), point(backX, 10), unit, StrokeCap.Round)
            }
        }
        EditorIcon.FOCUS -> {
            val corners = Path().apply {
                moveTo(2 * unit, 6 * unit)
                lineTo(2 * unit, 2 * unit)
                lineTo(6 * unit, 2 * unit)
                moveTo(10 * unit, 2 * unit)
                lineTo(14 * unit, 2 * unit)
                lineTo(14 * unit, 6 * unit)
                moveTo(14 * unit, 10 * unit)
                lineTo(14 * unit, 14 * unit)
                lineTo(10 * unit, 14 * unit)
                moveTo(6 * unit, 14 * unit)
                lineTo(2 * unit, 14 * unit)
                lineTo(2 * unit, 10 * unit)
            }
            drawPath(corners, color, style = Stroke(stroke, cap = StrokeCap.Round))
            drawRect(color, point(6, 6), Size(4 * unit, 4 * unit))
        }
        EditorIcon.ZOOM_IN, EditorIcon.ZOOM_OUT -> {
            drawCircle(color, 5 * unit, point(7, 7), style = Stroke(stroke))
            line(11, 11, 14, 14)
            line(4.5f, 7, 9.5f, 7)
            if (icon == EditorIcon.ZOOM_IN) line(7, 4.5f, 7, 9.5f)
        }
        EditorIcon.WAVEFORM -> {
            val amplitudes = listOf(2, 4, 6, 3, 4, 2)
            for ((index, amplitude) in amplitudes.withIndex()) {
                val x = 1 + index * 2.8f
                line(x, 8 - amplitude, x, 8 + amplitude)
            }
        }
    }
}

private val GuidePannedView = 0.24f..0.96f
private val GuideFocusedView = 0.17f..0.82f

internal fun guideControlsViewport(step: GuideControlStep, gesture: Float, focusApplied: Boolean): ClosedFloatingPointRange<Float> =
    when (step) {
        GuideControlStep.ZOOM -> {
            val inset = lerp(0f, 0.14f, gesture)
            inset..(1f - inset)
        }
        GuideControlStep.PAN -> {
            val left = lerp(0.14f, 0.24f, gesture)
            left..(left + 0.72f)
        }
        GuideControlStep.FOCUS -> if (focusApplied) GuideFocusedView else GuidePannedView
        else -> GuideFocusedView
    }

internal enum class GuideControlStep {
    ZOOM, PAN, FOCUS, SEEK, FINE_TUNE, AUTO, NUDGE, SPEED, EXPAND, COLLAPSE, DRAG_BAR;

    companion object {
        const val StepDurationMillis = 1650

        fun at(phase: Float): GuideControlStep = entries[(phase * entries.size).toInt().coerceIn(entries.indices)]
    }
}

@Composable
private fun FineControlsScene(
    p: GuidePalette,
    autoEnabled: Boolean,
    autoTouched: Boolean,
    nudgePressed: Boolean,
    label: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.surfaceAlt, RoundedCornerShape(10.dp))
            .border(1.dp, p.outline, RoundedCornerShape(10.dp))
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionChip("−  $label  +", p, active = false)
            ActionChip(
                stringResource(OverlayR.string.audio_editor_auto_preview),
                p,
                active = autoEnabled,
                touched = autoTouched,
                fingerFromAbove = false,
            )
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "❮ ${stringResource(OverlayR.string.audio_editor_start)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        ActionChip("◀", p, active = false, modifier = Modifier.weight(1f), fillWidth = true)
                        ActionChip("▶", p, active = false, modifier = Modifier.weight(1f), fillWidth = true)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "${stringResource(OverlayR.string.audio_editor_end)} ❯",
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                        style = MaterialTheme.typography.labelSmall,
                        color = p.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        ActionChip("◀", p, active = false, modifier = Modifier.weight(1f), fillWidth = true)
                        ActionChip("▶", p, active = nudgePressed, touched = nudgePressed, modifier = Modifier.weight(1f), fillWidth = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsedEditorScene(p: GuidePalette, dragging: Boolean, progress: Float) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .padding(end = 42.dp)
                .offset(x = lerp(16f, 37f, progress).dp, y = lerp(34f, -39f, progress).dp),
        ) {
            Surface(shape = RoundedCornerShape(999.dp), color = p.accent, border = BorderStroke(1.dp, p.outline)) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Canvas(Modifier.size(16.dp)) { drawEditorIcon(EditorIcon.WAVEFORM, p.onAccent) }
                    Text(
                        text = stringResource(OverlayR.string.audio_editor_title),
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = p.onAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("⌃", color = p.onAccent)
                }
            }
            if (dragging) {
                Canvas(Modifier.matchParentSize()) {
                    drawTouchFinger(Offset(12.dp.toPx(), center.y), p)
                }
            }
        }
    }
}

@Composable
private fun EditorTitle(p: GuidePalette, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(OverlayR.string.audio_editor_title),
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = p.ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun MiniCard(p: GuidePalette, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = p.surface,
        border = BorderStroke(1.dp, p.outline),
    ) {
        content()
    }
}

@Composable
private fun TokenChip(text: String, p: GuidePalette, highlighted: Boolean) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (highlighted) p.accent else p.surface,
        border = BorderStroke(1.dp, if (highlighted) p.accent else p.outline),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = if (highlighted) p.onAccent else p.ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun ActionChip(
    label: String,
    p: GuidePalette,
    active: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    touched: Boolean = false,
    fingerFromAbove: Boolean = true,
    fillWidth: Boolean = false,
) {
    Box(modifier = modifier) {
        Surface(
            modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier,
            shape = RoundedCornerShape(8.dp),
            color = if (active) p.accent else p.surfaceAlt,
            border = BorderStroke(1.dp, if (active) p.accent else p.outline),
        ) {
            Text(
                text = label,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    active -> p.onAccent
                    enabled -> p.ink
                    else -> p.muted
                },
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (touched) {
            Canvas(Modifier.matchParentSize()) {
                drawTouchFinger(center, p, fromAbove = fingerFromAbove)
            }
        }
    }
}

@Composable
private fun StatusDotBadge(symbol: String, bg: Color, fg: Color) {
    Surface(shape = CircleShape, color = bg, modifier = Modifier.size(20.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Text(symbol, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = fg)
        }
    }
}

private fun DrawScope.drawBubbleIcon(center: Offset, radius: Float, p: GuidePalette, showRecDot: Boolean) {
    drawCircle(color = p.accent, radius = radius, center = center)
    drawCircle(color = p.surface, radius = radius, center = center, style = Stroke(1.5.dp.toPx()))
    // Subtle aim dot inside bubble
    drawCircle(color = p.onAccent, radius = radius * 0.24f, center = center)
    if (showRecDot) {
        val dotCenter = Offset(center.x + radius * 0.72f, center.y - radius * 0.72f)
        drawCircle(color = p.surface, radius = 5.5.dp.toPx(), center = dotCenter)
        drawCircle(color = p.recDot, radius = 4.dp.toPx(), center = dotCenter)
    }
}


private fun lerp(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction
