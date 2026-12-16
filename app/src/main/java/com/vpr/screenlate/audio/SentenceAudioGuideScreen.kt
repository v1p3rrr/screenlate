package com.vpr.screenlate.audio

import android.animation.ValueAnimator
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.theme.AccentDefaults
import com.vpr.screenlate.ui.theme.LocalEInk
import kotlinx.coroutines.launch
import com.vpr.screenlate.overlay.R as OverlayR

internal enum class GuidePage(
    @param:StringRes val title: Int,
    @param:StringRes val body: Int,
) {
    SETUP(R.string.sentence_guide_setup_title, R.string.sentence_guide_setup_body),
    RECORD(R.string.sentence_guide_record_title, R.string.sentence_guide_record_body),
    LOOKUP(R.string.sentence_guide_lookup_title, R.string.sentence_guide_lookup_body),
    REFRESH(R.string.sentence_guide_refresh_title, R.string.sentence_guide_refresh_body),
    CUT(R.string.sentence_guide_cut_title, R.string.sentence_guide_cut_body),
    SAVE(R.string.sentence_guide_save_title, R.string.sentence_guide_save_body),
    CONTROLS(R.string.sentence_guide_controls_title, R.string.sentence_guide_controls_body),
    RECOVERY(R.string.sentence_guide_recovery_title, R.string.sentence_guide_recovery_body),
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
        titleMaxLines = 2,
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
                    val body = if (page == GuidePage.RECOVERY) {
                        stringResource(page.body, stringResource(OverlayR.string.overlay_menu_recording_stop))
                    } else {
                        stringResource(page.body)
                    }
                    Text(body, style = MaterialTheme.typography.bodyLarge)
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
                    colors = AccentDefaults.buttonColors(),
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
            animationSpec = infiniteRepeatable(
                tween(
                    durationMillis = when (page) {
                        GuidePage.CONTROLS -> GuideControlStep.StepDurationMillis * GuideControlStep.entries.size
                        GuidePage.SAVE -> 6500
                        else -> 5200
                    },
                    easing = LinearEasing,
                ),
            ),
            label = "step",
        )
    } else {
        null
    }
    val palette = rememberGuidePalette(eInk)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (eInk) Color.White else MaterialTheme.colorScheme.surfaceVariant,
        border = if (eInk) BorderStroke(1.5.dp, Color.Black) else null,
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
    ) {
        val stillFrame = if (page == GuidePage.SAVE) 0.89f else 0.94f
        GuideScene(page = page, phase = phase?.value ?: stillFrame, palette = palette, animated = phase != null)
    }
}
