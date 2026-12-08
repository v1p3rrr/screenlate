package com.vpr.screenlate.audio

import android.animation.ValueAnimator
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.theme.LocalEInk
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.launch
import com.vpr.screenlate.overlay.R as OverlayR

internal enum class GuidePage(
    @param:StringRes val title: Int,
    @param:StringRes val body: Int,
    @param:StringRes val action: Int? = null,
) {
    SETUP(R.string.sentence_guide_setup_title, R.string.sentence_guide_setup_body),
    RECORD(R.string.sentence_guide_record_title, R.string.sentence_guide_record_body, OverlayR.string.overlay_menu_recording_start),
    LOOKUP(R.string.sentence_guide_lookup_title, R.string.sentence_guide_lookup_body, OverlayR.string.audio_editor_add),
    REFRESH(R.string.sentence_guide_refresh_title, R.string.sentence_guide_refresh_body, OverlayR.string.audio_editor_refresh),
    CUT(R.string.sentence_guide_cut_title, R.string.sentence_guide_cut_body, OverlayR.string.audio_editor_apply),
    SAVE(R.string.sentence_guide_save_title, R.string.sentence_guide_save_body, OverlayR.string.audio_editor_add),
    CONTROLS(R.string.sentence_guide_controls_title, R.string.sentence_guide_controls_body),
    RECOVERY(R.string.sentence_guide_recovery_title, R.string.sentence_guide_recovery_body, OverlayR.string.overlay_menu_recording_stop),
}

@Composable
fun SentenceAudioGuideScreen(onClose: () -> Unit, firstStart: Boolean = false) {
    val pages = GuidePage.entries
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val pageIndex = pager.currentPage

    SettingsScaffold(
        title = stringResource(R.string.sentence_guide_title),
        onBack = onClose,
        actions = {
            if (firstStart) {
                TextButton(onClick = onClose) { Text(stringResource(R.string.sentence_guide_skip)) }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
                val page = pages[index]
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(stringResource(page.title), style = MaterialTheme.typography.headlineSmall)
                    GuideIllustration(page, animated = pager.settledPage == index)
                    Text(stringResource(page.body), style = MaterialTheme.typography.bodyLarge)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { scope.launch { pager.animateScrollToPage(pageIndex - 1) } },
                    enabled = pageIndex > 0,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.action_back), textAlign = TextAlign.Center) }
                Text(
                    stringResource(R.string.sentence_guide_page, pageIndex + 1, pages.size),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        if (pageIndex == pages.lastIndex) onClose()
                        else scope.launch { pager.animateScrollToPage(pageIndex + 1) }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        stringResource(if (pageIndex == pages.lastIndex) R.string.sentence_guide_done else R.string.action_next),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideIllustration(page: GuidePage, animated: Boolean) {
    val eInk = LocalEInk.current
    val motion = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
    val phase = if (animated && motion && !eInk) {
        val transition = rememberInfiniteTransition(label = "sentenceGuide")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 5200, easing = LinearEasing)),
            label = "step",
        )
    } else {
        null
    }
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.fillMaxWidth().height(158.dp).padding(horizontal = 18.dp, vertical = 10.dp)) {
                val ink = if (eInk) Color.Black else colors.onSurfaceVariant
                val highlight = if (eInk) Color.Black else colors.primary
                drawGuideStep(page, phase?.value ?: 0.88f, colors.surface, ink, highlight)
            }
            val label = when (page) {
                GuidePage.SETUP -> "{sentence-audio}"
                else -> page.action?.let { stringResource(it) }
            }
            if (label != null) {
                Text(label, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

private fun DrawScope.drawGuideStep(page: GuidePage, phase: Float, surface: Color, ink: Color, accent: Color) {
    val width = size.width
    val height = size.height
    val stroke = 2.dp.toPx()
    val rounding = CornerRadius(8.dp.toPx())
    fun point(x: Float, y: Float) = Offset(width * x, height * y)
    fun panel(x: Float, y: Float, w: Float, h: Float, color: Color) {
        drawRoundRect(color, point(x, y), Size(width * w, height * h), rounding)
    }
    fun rule(x: Float, y: Float, end: Float, color: Color = ink) {
        drawLine(color, point(x, y), point(end, y), stroke, StrokeCap.Round)
    }
    fun play(x: Float, y: Float) {
        drawPath(Path().apply {
            val a = point(x, y - 0.05f)
            val b = point(x + 0.045f, y)
            val c = point(x, y + 0.05f)
            moveTo(a.x, a.y)
            lineTo(b.x, b.y)
            lineTo(c.x, c.y)
            close()
        }, accent)
    }

    when (page) {
        GuidePage.SETUP, GuidePage.RECORD, GuidePage.LOOKUP, GuidePage.RECOVERY -> {
            panel(0.08f, 0.12f, 0.84f, 0.76f, surface)
            rule(0.16f, 0.26f, 0.54f)
            rule(0.16f, 0.38f, 0.38f, ink.copy(alpha = 0.45f))
            val travel = (phase * 2f).coerceIn(0f, 1f)
            when (page) {
                GuidePage.SETUP -> {
                    panel(0.15f, 0.48f, 0.7f, 0.27f, accent.copy(alpha = 0.14f))
                    rule(0.21f, 0.61f, 0.21f + 0.51f * travel, accent)
                }
                GuidePage.RECORD, GuidePage.RECOVERY -> {
                    panel(0.55f, 0.5f, 0.25f, 0.22f, accent.copy(alpha = 0.14f))
                    val enabled = (phase >= 0.4f) == (page == GuidePage.RECORD)
                    drawCircle(accent, 8.dp.toPx(), point(if (enabled) 0.74f else 0.61f, 0.61f))
                    if (enabled) drawCircle(accent, 4.dp.toPx(), point(0.83f, 0.26f))
                    if (page == GuidePage.RECOVERY && !enabled) play(0.22f, 0.61f)
                }
                else -> {
                    rule(0.2f, 0.68f, 0.52f)
                    drawCircle(accent, 10.dp.toPx(), point(0.86f - 0.51f * travel, 0.66f))
                    if (phase > 0.55f) panel(0.46f, 0.46f, 0.35f, 0.2f, accent.copy(alpha = 0.18f))
                }
            }
        }
        GuidePage.REFRESH, GuidePage.CUT, GuidePage.SAVE, GuidePage.CONTROLS -> {
            panel(0.04f, 0.27f, 0.92f, 0.61f, surface)
            if (page == GuidePage.REFRESH) play(0.1f, 0.14f)
            val showTail = page != GuidePage.REFRESH || phase > 0.46f
            val applied = page == GuidePage.CUT && phase > 0.66f
            val handle = when {
                applied -> 0.71f
                page == GuidePage.REFRESH -> 0.49f + 0.39f * ((phase - 0.56f) * 4f).coerceIn(0f, 1f)
                page == GuidePage.SAVE -> 0.88f - 0.08f * (phase * 3f).coerceIn(0f, 1f)
                else -> 0.88f
            }
            panel(0.13f, 0.33f, handle - 0.13f, 0.41f, accent.copy(alpha = 0.13f))
            for (bar in 0..53) {
                val position = bar / 53f
                if (!showTail && position > 0.48f) break
                val pause = position in 0.4f..0.65f
                if (pause && applied) continue
                val x = 0.1f + 0.8f * if (applied && position > 0.65f) position - 0.22f else position
                val amplitude = if (pause) 0.014f else 0.035f + 0.13f * abs(sin(bar * 1.91f))
                drawLine(accent, point(x, 0.53f - amplitude), point(x, 0.53f + amplitude), stroke, StrokeCap.Round)
            }
            if (page == GuidePage.CUT && phase in 0.26f..0.66f) {
                panel(0.42f, 0.32f, 0.2f, 0.43f, ink.copy(alpha = 0.27f))
            }
            if (applied) {
                drawLine(ink, point(0.43f, 0.33f), point(0.43f, 0.74f), stroke)
            }
            for (edge in listOf(0.13f, handle)) {
                drawLine(ink, point(edge, 0.34f), point(edge, 0.73f), stroke * 1.6f, StrokeCap.Round)
            }
            if (page == GuidePage.SAVE || page == GuidePage.CONTROLS) {
                val x = 0.15f + phase * 0.62f
                drawLine(ink, point(x, 0.35f), point(x, 0.7f), stroke)
                drawCircle(ink, 3.dp.toPx(), point(x, 0.73f))
            }
            rule(0.12f, 0.8f, 0.87f, ink.copy(alpha = 0.45f))
            if (page == GuidePage.CONTROLS) {
                val start = 0.18f + phase * 0.45f
                rule(start, 0.8f, start + 0.2f, accent)
            }
        }
    }
}
