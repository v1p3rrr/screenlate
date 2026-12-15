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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vpr.screenlate.R
import kotlin.math.abs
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
internal fun GuideScene(page: GuidePage, phase: Float, palette: GuidePalette) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(206.dp)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (page) {
            GuidePage.SETUP -> SetupAnkiScene(phase, palette)
            GuidePage.RECORD -> StartRecordingScene(phase, palette)
            GuidePage.LOOKUP -> LookupAndAddScene(phase, palette)
            GuidePage.REFRESH -> RefreshContinuationScene(phase, palette)
            GuidePage.CUT -> CutPauseScene(phase, palette)
            GuidePage.SAVE -> ListenAndSaveScene(phase, palette)
            GuidePage.CONTROLS -> EditorControlsScene(phase, palette)
            GuidePage.RECOVERY -> StopAndRecoveryScene(phase, palette)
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

/** Page 2: Hold floating bubble -> context menu with "Start recording sentences" -> red recording dot. */
@Composable
private fun StartRecordingScene(phase: Float, p: GuidePalette) {
    val holding = !p.eInk && phase < 0.28f
    val menuOpen = p.eInk || phase in 0.28f..0.72f
    val menuPressed = p.eInk || phase in 0.52f..0.72f
    val recording = p.eInk || phase >= 0.72f

    MiniCard(p, Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(12.dp)) {
            // Subtle background media lines + REC badge when active
            Row(
                modifier = Modifier.align(Alignment.TopStart),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (recording) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (p.eInk) Color.White else p.recDot.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, p.recDot),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(p.recDot))
                            Text("REC", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = p.recDot)
                        }
                    }
                }
            }

            // Bubble menu card left of the bubble
            if (menuOpen) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = p.surface,
                    border = BorderStroke(1.dp, p.outline),
                    shadowElevation = if (p.eInk) 0.dp else 3.dp,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(end = 54.dp)
                        .fillMaxWidth(),
                ) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(0.55f)
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(p.muted.copy(alpha = 0.28f)),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (menuPressed) {
                                        if (p.eInk) p.accent else p.accent.copy(alpha = 0.16f)
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = stringResource(OverlayR.string.overlay_menu_recording_start),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (menuPressed && p.eInk) p.onAccent else if (menuPressed) p.accent else p.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Right screen edge + floating bubble with hold ring / recording dot
            Canvas(Modifier.align(Alignment.CenterEnd).size(width = 48.dp, height = 140.dp)) {
                val edgeX = size.width - 3.dp.toPx()
                drawLine(p.outline, Offset(edgeX, 4.dp.toPx()), Offset(edgeX, size.height - 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                val cx = size.width - 20.dp.toPx()
                val cy = size.height * 0.52f
                val r = 15.dp.toPx()
                if (holding) {
                    val sweep = (phase / 0.28f).coerceIn(0f, 1f) * 360f
                    drawArc(
                        color = p.accent,
                        startAngle = -90f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(cx - r - 5.dp.toPx(), cy - r - 5.dp.toPx()),
                        size = Size((r + 5.dp.toPx()) * 2, (r + 5.dp.toPx()) * 2),
                        style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
                drawBubbleIcon(Offset(cx, cy), r, p, showRecDot = recording)
            }
        }
    }
}

/** Page 3: Video with subtitles -> pull bubble onto word -> popup opens -> tap + to open editor. */
@Composable
private fun LookupAndAddScene(phase: Float, p: GuidePalette) {
    val bubbleProgress = if (p.eInk) 1f else (phase / 0.36f).coerceIn(0f, 1f)
    val showPause = !p.eInk && phase in 0.22f..0.46f
    val showPopup = p.eInk || phase >= 0.38f
    val addPressed = p.eInk || phase >= 0.72f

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
                                Surface(
                                    shape = CircleShape,
                                    color = if (addPressed) p.accent else p.surfaceAlt,
                                    border = BorderStroke(1.dp, if (addPressed) p.accent else p.outline),
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            "+",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (addPressed) p.onAccent else p.ink,
                                        )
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
                val targetX = size.width * 0.34f
                val bx = lerp(startX, targetX, bubbleProgress)
                val by = size.height - 18.dp.toPx()
                drawBubbleIcon(Offset(bx, by), 12.dp.toPx(), p, showRecDot = true)
            }
        }
    }
}

/** Page 4: Play video outside editor -> tap Refresh -> new audio appears on right -> drag right handle. */
@Composable
private fun RefreshContinuationScene(phase: Float, p: GuidePalette) {
    val playingVideo = !p.eInk && phase < 0.42f
    val refreshTap = !p.eInk && phase in 0.36f..0.54f
    val hasTail = p.eInk || phase >= 0.48f
    val rightHandle = when {
        p.eInk -> 0.90f
        phase < 0.56f -> 0.44f
        else -> lerp(0.44f, 0.90f, ((phase - 0.56f) / 0.30f).coerceIn(0f, 1f))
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
                    val progress = if (p.eInk) 0.75f else lerp(0.35f, 0.85f, (phase / 0.5f).coerceIn(0f, 1f))
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(p.accent))
                }
                Box(Modifier.size(7.dp).clip(CircleShape).background(p.recDot))
            }
        }

        // Bottom mini audio editor with Refresh button + growing waveform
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
                    Text(
                        stringResource(OverlayR.string.audio_editor_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = p.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    ActionChip(
                        label = stringResource(OverlayR.string.audio_editor_refresh),
                        p = p,
                        active = refreshTap || p.eInk,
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
                    )
                }
            }
        }
    }
}

/** Page 5: Find silence -> dashed draft cut over pause -> Apply -> pause collapses to seam. */
@Composable
private fun CutPauseScene(phase: Float, p: GuidePalette) {
    val findActive = !p.eInk && phase < 0.26f
    val showDraft = !p.eInk && phase in 0.24f..0.60f
    val applyActive = !p.eInk && phase in 0.50f..0.64f
    val applied = p.eInk || phase >= 0.62f
    val playhead = when {
        p.eInk -> 0.44f
        applied -> lerp(0.14f, 0.72f, ((phase - 0.64f) / 0.34f).coerceIn(0f, 1f))
        else -> null
    }

    MiniCard(p, Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionChip(stringResource(OverlayR.string.audio_editor_find_silence), p, active = findActive)
                ActionChip(stringResource(OverlayR.string.audio_editor_apply), p, active = applyActive || (p.eInk))
            }

            Canvas(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp)) {
                drawMiniWaveform(
                    p = p,
                    bars = 44,
                    startFrac = 0.08f,
                    endFrac = if (applied) 0.72f else 0.90f,
                    visibleUntil = 1f,
                    pauseRange = 0.38f..0.60f,
                    cutApplied = applied,
                    playheadFrac = playhead,
                    draftCutRange = if (showDraft) 0.38f..0.60f else null,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Text(
                    stringResource(OverlayR.string.audio_editor_undo),
                    style = MaterialTheme.typography.labelSmall,
                    color = p.muted,
                )
            }
        }
    }
}

/** Page 6: Trim start/end -> toggle Result/Original -> tap Add -> clip saved to Anki. */
@Composable
private fun ListenAndSaveScene(phase: Float, p: GuidePalette) {
    val startHandle = if (p.eInk) 0.16f else lerp(0.06f, 0.16f, (phase / 0.25f).coerceIn(0f, 1f))
    val endHandle = if (p.eInk) 0.84f else lerp(0.94f, 0.84f, (phase / 0.25f).coerceIn(0f, 1f))
    val isOriginal = !p.eInk && phase in 0.45f..0.64f
    val addPressed = p.eInk || phase >= 0.72f
    val playhead = if (p.eInk) 0.50f else lerp(startHandle, endHandle, ((phase - 0.15f) / 0.6f).coerceIn(0f, 1f))

    MiniCard(p, Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Mode segmented toggle: Result / Original
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ActionChip(stringResource(OverlayR.string.audio_editor_result), p, active = !isOriginal)
                    ActionChip(stringResource(OverlayR.string.audio_editor_original), p, active = isOriginal)
                }
                if (addPressed) {
                    StatusDotBadge("✓", p.accent, p.onAccent)
                }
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
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(OverlayR.string.audio_editor_without),
                    style = MaterialTheme.typography.labelSmall,
                    color = p.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ActionChip(stringResource(OverlayR.string.audio_editor_add), p, active = addPressed)
            }
        }
    }
}

/** Page 7: Zoom, focus, pan overview bar, speed chip, expand control, and fine-nudge strip. */
@Composable
private fun EditorControlsScene(phase: Float, p: GuidePalette) {
    val focusActive = !p.eInk && phase in 0.28f..0.46f
    val finePhase = p.eInk || phase >= 0.52f
    val nudgeTick = when {
        p.eInk -> 2
        phase < 0.56f -> 0
        phase < 0.68f -> 1
        phase < 0.80f -> 2
        else -> 3
    }
    val nudgeActive = !p.eInk && phase in 0.56f..0.82f
    val autoActive = p.eInk || phase >= 0.78f
    val speedChanged = p.eInk || phase in 0.14f..0.52f
    val zoom = when {
        p.eInk -> 1.7f
        focusActive || finePhase -> 1.8f
        else -> 1f + 0.8f * sin((phase / 0.34f).coerceIn(0f, 1f) * Math.PI).toFloat().coerceAtLeast(0f)
    }
    val pan = when {
        p.eInk -> 0.30f
        focusActive || finePhase -> 0.28f
        else -> (phase * 0.9f).coerceIn(0f, 0.38f)
    }
    val startFrac = 0.14f
    val endFrac = 0.78f + nudgeTick * 0.03f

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
                ActionChip(if (speedChanged) "0.75×" else "1×", p, active = speedChanged)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActionChip("⊡", p, active = focusActive)
                    ActionChip("−  +", p, active = !focusActive && !finePhase && zoom > 1.3f)
                    ActionChip("⤢", p, active = false)
                }
            }

            // Zoomed waveform with active selection handles
            Canvas(Modifier.fillMaxWidth().weight(1f).padding(vertical = 4.dp)) {
                val barCount = 36
                val w = size.width
                val h = size.height
                val cy = h * 0.5f
                val stroke = (2.2f * (0.85f + 0.22f * zoom)).dp.toPx()
                val selLeft = w * (0.04f + 0.92f * startFrac)
                val selRight = w * (0.04f + 0.92f * endFrac)
                drawRoundRect(
                    color = p.accent.copy(alpha = if (p.eInk) 0.12f else 0.14f),
                    topLeft = Offset(selLeft, h * 0.10f),
                    size = Size((selRight - selLeft).coerceAtLeast(2f), h * 0.80f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
                for (i in 0 until barCount) {
                    val norm = i / (barCount - 1f)
                    val samplePos = (norm - 0.5f) / zoom + 0.5f + (pan - 0.25f) * 0.4f
                    if (samplePos !in 0f..1f) continue
                    val amp = (0.14f + 0.34f * abs(sin(samplePos * 28f))) * h
                    val x = w * (0.04f + 0.92f * norm)
                    val inSelection = x in selLeft..selRight
                    drawLine(
                        color = if (inSelection) p.accent else p.muted.copy(alpha = 0.45f),
                        start = Offset(x, cy - amp),
                        end = Offset(x, cy + amp),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
                val handleW = 4.dp.toPx()
                for (hx in listOf(selLeft, selRight)) {
                    drawRoundRect(
                        color = p.accent,
                        topLeft = Offset(hx - handleW / 2f, h * 0.06f),
                        size = Size(handleW, h * 0.88f),
                        cornerRadius = CornerRadius(2.dp.toPx()),
                    )
                }
            }

            // Overview bar with shrinking/sliding viewport window
            Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = p.outline.copy(alpha = if (p.eInk) 0.35f else 0.45f),
                    topLeft = Offset(0f, h * 0.25f),
                    size = Size(w, h * 0.5f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
                val winW = (w / zoom).coerceIn(w * 0.28f, w * 0.85f)
                val winX = (w - winW) * (pan / 0.55f).coerceIn(0f, 1f)
                drawRoundRect(
                    color = p.accent.copy(alpha = if (p.eInk) 0.2f else 0.24f),
                    topLeft = Offset(winX, 1.dp.toPx()),
                    size = Size(winW, h - 2.dp.toPx()),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
                drawRoundRect(
                    color = p.accent,
                    topLeft = Offset(winX, 1.dp.toPx()),
                    size = Size(winW, h - 2.dp.toPx()),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(1.5.dp.toPx()),
                )
            }

            // Compact fine-nudge strip: step size, step arrows, and Auto preview toggle
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionChip(
                    label = stringResource(OverlayR.string.audio_editor_seconds_short, "0.1"),
                    p = p,
                    active = false,
                )
                ActionChip("◀  ▶", p, active = nudgeActive)
                ActionChip(
                    label = stringResource(OverlayR.string.audio_editor_auto_preview),
                    p = p,
                    active = autoActive,
                )
            }
        }
    }
}

/** Page 8: Stop recording -> dot disappears, but current scan's preserved audio still opens via Add. */
@Composable
private fun StopAndRecoveryScene(phase: Float, p: GuidePalette) {
    val stopped = p.eInk || phase >= 0.40f
    val addHighlight = p.eInk || phase >= 0.68f

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Left: Bubble stops recording (dot goes away)
        MiniCard(p, Modifier.weight(1f).fillMaxHeight()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Canvas(Modifier.size(48.dp)) {
                    drawBubbleIcon(center, 16.dp.toPx(), p, showRecDot = !stopped)
                }
                ActionChip(
                    label = stringResource(OverlayR.string.overlay_menu_recording_stop),
                    p = p,
                    active = !stopped || p.eInk,
                    maxLines = 2,
                )
            }
        }

        // Right: Preserved scan audio still opens via Add
        MiniCard(p, Modifier.weight(1.15f).fillMaxHeight()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(44.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(p.ink.copy(alpha = 0.7f)))
                    StatusDotBadge("✓", p.accent, p.onAccent)
                }
                Canvas(Modifier.fillMaxWidth().weight(1f).padding(vertical = 6.dp)) {
                    drawMiniWaveform(
                        p = p,
                        bars = 22,
                        startFrac = 0.08f,
                        endFrac = 0.92f,
                        visibleUntil = 1f,
                        pauseRange = null,
                        cutApplied = false,
                        playheadFrac = null,
                    )
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    ActionChip(stringResource(OverlayR.string.audio_editor_add), p, active = addHighlight)
                }
            }
        }
    }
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
private fun ActionChip(label: String, p: GuidePalette, active: Boolean, maxLines: Int = 1) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (active) p.accent else p.surfaceAlt,
        border = BorderStroke(1.dp, if (active) p.accent else p.outline),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (active) p.onAccent else p.ink,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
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

private fun DrawScope.drawMiniWaveform(
    p: GuidePalette,
    bars: Int,
    startFrac: Float,
    endFrac: Float,
    visibleUntil: Float,
    pauseRange: ClosedFloatingPointRange<Float>?,
    cutApplied: Boolean,
    playheadFrac: Float?,
    draftCutRange: ClosedFloatingPointRange<Float>? = null,
) {
    val w = size.width
    val h = size.height
    val cy = h * 0.5f
    val stroke = 2.2.dp.toPx()

    // Selection highlight band
    val selLeft = w * startFrac
    val selRight = w * endFrac
    if (selRight > selLeft) {
        drawRoundRect(
            color = p.accent.copy(alpha = if (p.eInk) 0.12f else 0.14f),
            topLeft = Offset(selLeft, h * 0.08f),
            size = Size(selRight - selLeft, h * 0.84f),
            cornerRadius = CornerRadius(4.dp.toPx()),
        )
    }

    // Waveform bars
    val pauseWidth = if (pauseRange != null) pauseRange.endInclusive - pauseRange.start else 0f
    for (i in 0 until bars) {
        val pos = i / (bars - 1f)
        if (pos > visibleUntil) break
        val inPause = pauseRange != null && pos in pauseRange
        if (inPause && cutApplied) continue
        val mappedPos = if (cutApplied && pauseRange != null && pos > pauseRange.endInclusive) {
            pos - pauseWidth + 0.03f
        } else {
            pos
        }
        val x = w * (0.04f + 0.92f * mappedPos)
        val amp = if (inPause) h * 0.04f else h * (0.12f + 0.30f * abs(sin(i * 1.73f + 0.4f)))
        val inside = mappedPos in startFrac..endFrac
        val barColor = if (inside) p.accent else p.muted.copy(alpha = 0.45f)
        drawLine(barColor, Offset(x, cy - amp), Offset(x, cy + amp), stroke, StrokeCap.Round)
    }

    // Draft cut overlay with dashed handles
    if (draftCutRange != null) {
        val cLeft = w * (0.04f + 0.92f * draftCutRange.start)
        val cRight = w * (0.04f + 0.92f * draftCutRange.endInclusive)
        drawRoundRect(
            color = p.ink.copy(alpha = if (p.eInk) 0.16f else 0.20f),
            topLeft = Offset(cLeft, h * 0.08f),
            size = Size(cRight - cLeft, h * 0.84f),
            cornerRadius = CornerRadius(3.dp.toPx()),
        )
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))
        drawLine(p.ink, Offset(cLeft, h * 0.08f), Offset(cLeft, h * 0.92f), 1.8.dp.toPx(), pathEffect = dash)
        drawLine(p.ink, Offset(cRight, h * 0.08f), Offset(cRight, h * 0.92f), 1.8.dp.toPx(), pathEffect = dash)
    }

    // Applied cut seam
    if (cutApplied && pauseRange != null) {
        val seamX = w * (0.04f + 0.92f * (pauseRange.start + 0.015f))
        drawLine(p.ink, Offset(seamX, h * 0.08f), Offset(seamX, h * 0.92f), 2.dp.toPx(), StrokeCap.Round)
    }

    // Outer trim handles
    for (edge in listOf(selLeft, selRight)) {
        drawLine(p.ink, Offset(edge, h * 0.08f), Offset(edge, h * 0.92f), 2.8.dp.toPx(), StrokeCap.Round)
        drawCircle(p.ink, 3.5.dp.toPx(), Offset(edge, h * 0.10f))
    }

    // Playhead
    if (playheadFrac != null) {
        val px = w * playheadFrac
        drawLine(p.recDot, Offset(px, h * 0.06f), Offset(px, h * 0.94f), 1.8.dp.toPx(), StrokeCap.Round)
        drawCircle(p.recDot, 3.dp.toPx(), Offset(px, h * 0.92f))
    }
}

private fun lerp(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction
