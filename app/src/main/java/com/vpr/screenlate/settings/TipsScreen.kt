package com.vpr.screenlate.settings

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.anki.AnkiHelpButton
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.theme.LocalEInk
import com.vpr.screenlate.yomitan.YomitanHelpButton
import com.vpr.screenlate.overlay.R as OverlayR

/** Settings destination a tip can jump to directly. */
enum class TipTarget(@param:StringRes val labelRes: Int) {
    YOMITAN_IMPORT(R.string.yomitan_import_title),
    BACKUP(R.string.backup_title),
    BUBBLE(R.string.bubble_title),
    POPUP(R.string.popup_settings_title),
    TRANSLATION(R.string.translation_title),
    AI(R.string.ai_title),
    RECOGNITION(R.string.recognition_title),
    BACKGROUND(R.string.background_title),
    ANKI(R.string.anki_title),
    AUDIO(R.string.audio_title),
    SENTENCE_AUDIO_GUIDE(R.string.sentence_guide_title),
}

sealed interface TipVisual {
    data class Animation(val gesture: BubbleGesture) : TipVisual
    data class Badge(val badge: TipBadge) : TipVisual
    data class Icon(@param:DrawableRes val iconRes: Int) : TipVisual
}

data class TipItem(
    @param:StringRes val titleRes: Int,
    @param:StringRes val bodyRes: Int,
    val visual: TipVisual,
    val target: TipTarget? = null,
    val hasAnkiHelp: Boolean = false,
    val hasEngineLegend: Boolean = false,
)

data class TipSection(
    @param:StringRes val titleRes: Int,
    val items: List<TipItem>,
)

/** Catalog of hidden features, gestures, and off-by-default options shown on [TipsScreen]. */
object TipsCatalog {
    fun sections(includeSentenceAudio: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q): List<TipSection> = listOf(
        TipSection(
            titleRes = R.string.tips_section_bubble,
            items = listOf(
                TipItem(
                    titleRes = R.string.tips_bubble_pull_title,
                    bodyRes = R.string.tips_bubble_pull_body,
                    visual = TipVisual.Animation(BubbleGesture.PULL_SCAN),
                ),
                TipItem(
                    titleRes = R.string.tips_bubble_tap_title,
                    bodyRes = R.string.tips_bubble_tap_body,
                    visual = TipVisual.Animation(BubbleGesture.SINGLE_TAP),
                ),
                TipItem(
                    titleRes = R.string.tips_bubble_double_tap_title,
                    bodyRes = R.string.tips_bubble_double_tap_body,
                    visual = TipVisual.Animation(BubbleGesture.DOUBLE_TAP),
                ),
                TipItem(
                    titleRes = R.string.tips_bubble_hold_title,
                    bodyRes = if (includeSentenceAudio) R.string.tips_bubble_hold_body_audio else R.string.tips_bubble_hold_body,
                    visual = TipVisual.Animation(BubbleGesture.HOLD_BUBBLE),
                ),
                TipItem(
                    titleRes = R.string.tips_bubble_hide_title,
                    bodyRes = R.string.tips_bubble_hide_body,
                    visual = TipVisual.Icon(R.drawable.ic_touch_app),
                    target = TipTarget.BUBBLE,
                ),
            ),
        ),
        TipSection(
            titleRes = R.string.tips_section_popup,
            items = listOf(
                TipItem(
                    titleRes = R.string.tips_popup_anki_hold_title,
                    bodyRes = if (includeSentenceAudio) R.string.tips_popup_anki_hold_body_audio else R.string.tips_popup_anki_hold_body,
                    visual = TipVisual.Badge(TipBadge.ANKI_HOLD),
                    target = TipTarget.ANKI,
                    hasAnkiHelp = true,
                ),
                TipItem(
                    titleRes = R.string.tips_popup_audio_hold_title,
                    bodyRes = R.string.tips_popup_audio_hold_body,
                    visual = TipVisual.Badge(TipBadge.AUDIO_HOLD),
                ),
                TipItem(
                    titleRes = R.string.tips_popup_translate_hold_title,
                    bodyRes = R.string.tips_popup_translate_hold_body,
                    visual = TipVisual.Badge(TipBadge.TRANSLATE_HOLD),
                ),
                TipItem(
                    titleRes = R.string.tips_popup_ai_title,
                    bodyRes = R.string.tips_popup_ai_body,
                    visual = TipVisual.Icon(R.drawable.ic_ai),
                    target = TipTarget.AI,
                ),
                TipItem(
                    titleRes = R.string.tips_popup_ocr_badges_title,
                    bodyRes = R.string.tips_popup_ocr_badges_body,
                    visual = TipVisual.Icon(R.drawable.ic_engine_device),
                    target = TipTarget.RECOGNITION,
                    hasEngineLegend = true,
                ),
                TipItem(
                    titleRes = R.string.tips_popup_sentence_edit_title,
                    bodyRes = R.string.tips_popup_sentence_edit_body,
                    visual = TipVisual.Icon(R.drawable.ic_edit),
                    target = TipTarget.POPUP,
                ),
                TipItem(
                    titleRes = R.string.tips_popup_collapse_title,
                    bodyRes = R.string.tips_popup_collapse_body,
                    visual = TipVisual.Badge(TipBadge.COLLAPSE_DICT),
                ),
                TipItem(
                    titleRes = R.string.tips_popup_freq_title,
                    bodyRes = R.string.tips_popup_freq_body,
                    visual = TipVisual.Badge(TipBadge.FREQ_MORE),
                ),
                TipItem(
                    titleRes = R.string.tips_popup_tags_title,
                    bodyRes = R.string.tips_popup_tags_body,
                    visual = TipVisual.Badge(TipBadge.TAG_INFO),
                ),
                TipItem(
                    titleRes = R.string.tips_popup_links_title,
                    bodyRes = R.string.tips_popup_links_body,
                    visual = TipVisual.Badge(TipBadge.TAP_LOOKUP),
                ),
                TipItem(
                    titleRes = R.string.tips_popup_selection_title,
                    bodyRes = R.string.tips_popup_selection_body,
                    visual = TipVisual.Badge(TipBadge.TEXT_SELECTION),
                ),
            ),
        ),
        TipSection(
            titleRes = R.string.tips_section_more,
            items = buildList {
                add(
                    TipItem(
                        titleRes = R.string.tips_more_external_title,
                        bodyRes = R.string.tips_more_external_body,
                        visual = TipVisual.Icon(R.drawable.ic_manage_search),
                        target = TipTarget.POPUP,
                    ),
                )
                add(
                    TipItem(
                        titleRes = R.string.tips_more_translation_title,
                        bodyRes = R.string.tips_more_translation_body,
                        visual = TipVisual.Icon(R.drawable.ic_translate),
                        target = TipTarget.TRANSLATION,
                    ),
                )
                add(
                    TipItem(
                        titleRes = R.string.tips_more_popup_options_title,
                        bodyRes = R.string.tips_more_popup_options_body,
                        visual = TipVisual.Icon(R.drawable.ic_web_asset),
                        target = TipTarget.POPUP,
                    ),
                )
                if (includeSentenceAudio) {
                    add(
                        TipItem(
                            titleRes = R.string.tips_more_sentence_audio_title,
                            bodyRes = R.string.tips_more_sentence_audio_body,
                            visual = TipVisual.Icon(R.drawable.ic_volume_up),
                            target = TipTarget.SENTENCE_AUDIO_GUIDE,
                        ),
                    )
                }
                add(
                    TipItem(
                        titleRes = R.string.tips_more_video_auto_pause_title,
                        bodyRes = R.string.tips_more_video_auto_pause_body,
                        visual = TipVisual.Icon(R.drawable.ic_volume_up),
                        target = TipTarget.AUDIO,
                    ),
                )
                add(
                    TipItem(
                        titleRes = R.string.tips_more_yomitan_title,
                        bodyRes = R.string.tips_more_yomitan_body,
                        visual = TipVisual.Icon(R.drawable.ic_library_add),
                        target = TipTarget.YOMITAN_IMPORT,
                    ),
                )
                add(
                    TipItem(
                        titleRes = R.string.tips_more_backup_title,
                        bodyRes = R.string.tips_more_backup_body,
                        visual = TipVisual.Icon(R.drawable.ic_backup),
                        target = TipTarget.BACKUP,
                    ),
                )
                add(
                    TipItem(
                        titleRes = R.string.tips_more_other_apps_title,
                        bodyRes = R.string.tips_more_other_apps_body,
                        visual = TipVisual.Icon(R.drawable.ic_photo_camera),
                    ),
                )
                add(
                    TipItem(
                        titleRes = R.string.tips_more_recognition_title,
                        bodyRes = R.string.tips_more_recognition_body,
                        visual = TipVisual.Icon(R.drawable.ic_document_scanner),
                        target = TipTarget.RECOGNITION,
                    ),
                )
                add(
                    TipItem(
                        titleRes = R.string.tips_more_background_title,
                        bodyRes = R.string.tips_more_background_body,
                        visual = TipVisual.Icon(R.drawable.ic_battery),
                        target = TipTarget.BACKGROUND,
                    ),
                )
            },
        ),
    )
}

/** Compact guide to gestures, hidden popup interactions, and off-by-default features. */
@Composable
fun TipsScreen(
    onBack: () -> Unit,
    onOpenBubble: () -> Unit,
    onOpenPopup: () -> Unit,
    onOpenTranslation: () -> Unit,
    onOpenRecognition: () -> Unit,
    onOpenAi: () -> Unit = {},
    onOpenBackground: () -> Unit = {},
    onOpenAnki: () -> Unit = {},
    onOpenAudio: () -> Unit = {},
    onOpenSentenceAudioGuide: () -> Unit = {},
    onOpenBackup: (yomitan: Boolean) -> Unit = {},
) {
    val sections = TipsCatalog.sections()
    SettingsScaffold(stringResource(R.string.tips_title), onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            sections.forEach { section ->
                SectionCard(title = stringResource(section.titleRes)) {
                    section.items.forEachIndexed { index, item ->
                        if (index > 0) HorizontalDivider()
                        TipRow(
                            item = item,
                            onNavigate = { target ->
                                when (target) {
                                    TipTarget.BUBBLE -> onOpenBubble()
                                    TipTarget.POPUP -> onOpenPopup()
                                    TipTarget.TRANSLATION -> onOpenTranslation()
                                    TipTarget.AI -> onOpenAi()
                                    TipTarget.RECOGNITION -> onOpenRecognition()
                                    TipTarget.BACKGROUND -> onOpenBackground()
                                    TipTarget.ANKI -> onOpenAnki()
                                    TipTarget.AUDIO -> onOpenAudio()
                                    TipTarget.SENTENCE_AUDIO_GUIDE -> onOpenSentenceAudioGuide()
                                    TipTarget.YOMITAN_IMPORT -> onOpenBackup(true)
                                    TipTarget.BACKUP -> onOpenBackup(false)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TipRow(
    item: TipItem,
    onNavigate: (TipTarget) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        when (val visual = item.visual) {
            is TipVisual.Animation -> BubbleGestureAnimation(visual.gesture)
            is TipVisual.Badge -> TipBadgeVisual(visual.badge)
            is TipVisual.Icon -> TipIconVisual(visual.iconRes)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (item.hasAnkiHelp || item.target == TipTarget.YOMITAN_IMPORT) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(item.titleRes), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (item.hasAnkiHelp) AnkiHelpButton() else YomitanHelpButton()
                }
            } else {
                Text(stringResource(item.titleRes), style = MaterialTheme.typography.titleSmall)
            }
            Text(
                stringResource(item.bodyRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (item.hasAnkiHelp) PopupIconGuide()
            if (item.hasEngineLegend) EngineBadgeLegend()
            item.target?.let { target ->
                TextButton(
                    onClick = { onNavigate(target) },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 36.dp),
                ) {
                    Text(stringResource(target.labelRes), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PopupIconGuide() {
    PopupIconLine(R.drawable.ic_popup_note_open, OverlayR.string.overlay_open_in_anki)
    PopupIconLine(R.drawable.ic_popup_note_add, OverlayR.string.overlay_add_as_new)
    PopupIconLine(R.drawable.ic_popup_note_update, OverlayR.string.overlay_update_note_action)
    PopupIconLine(R.drawable.ic_popup_note_other, OverlayR.string.overlay_add_note_other_deck)
    var expanded by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) {
        Text(stringResource(R.string.tips_popup_icons))
        Text(if (expanded) " ▴" else " ▾")
    }
    if (expanded) {
        PopupIconLine(R.drawable.ic_add, OverlayR.string.overlay_add_note_action)
        PopupIconLine(R.drawable.ic_volume_up, OverlayR.string.overlay_play_audio)
        PopupIconLine(R.drawable.ic_translate, R.string.tips_more_translation_title)
        PopupIconLine(R.drawable.ic_ai, R.string.tips_popup_ai_title)
        PopupIconLine(R.drawable.ic_engine_device, R.string.tips_engine_device_short)
        PopupIconLine(R.drawable.ic_engine_cloud, R.string.tips_engine_cloud_short)
        PopupIconLine(R.drawable.ic_engine_app_text, R.string.tips_engine_app_text_short)
        PopupIconLine(R.drawable.ic_arrow_back, R.string.action_back)
        PopupIconLine(R.drawable.ic_close, OverlayR.string.overlay_close)
        PopupIconLine(R.drawable.ic_warning, OverlayR.string.overlay_ocr_error_title)
        PopupIconLine(R.drawable.ic_popup_copy, OverlayR.string.overlay_copy_sentence)
        PopupIconLine(R.drawable.ic_popup_copy, OverlayR.string.overlay_copy_definition)
        PopupIconLine(R.drawable.ic_search, R.string.tips_more_external_title)
    }
}

@Composable
private fun EngineBadgeLegend() {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        EngineBadgeLegendLine(R.drawable.ic_engine_device, dashed = false, label = R.string.tips_engine_device_detail)
        EngineBadgeLegendLine(R.drawable.ic_engine_device, dashed = true, label = R.string.tips_engine_draft_detail)
        EngineBadgeLegendLine(R.drawable.ic_engine_cloud, dashed = false, label = R.string.tips_engine_cloud_detail)
        EngineBadgeLegendLine(R.drawable.ic_engine_app_text, dashed = false, label = R.string.tips_engine_app_text_detail)
    }
}

@Composable
private fun EngineBadgeLegendLine(
    @DrawableRes icon: Int,
    dashed: Boolean,
    @StringRes label: Int,
) {
    val eInk = LocalEInk.current
    val borderColor = if (eInk) Color.Black else MaterialTheme.colorScheme.outline
    val bgColor = if (eInk) Color.White else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    val iconTint = if (eInk) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .padding(top = 1.dp)
                .width(26.dp)
                .height(20.dp)
                .background(bgColor, RoundedCornerShape(5.dp))
                .then(
                    if (dashed) {
                        Modifier
                    } else {
                        Modifier.border(1.dp, borderColor, RoundedCornerShape(5.dp))
                    },
                ),
        ) {
            if (dashed) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRoundRect(
                        color = borderColor,
                        cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                        style = Stroke(
                            width = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 3.5f)),
                        ),
                    )
                }
            }
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PopupIconLine(@DrawableRes icon: Int, @StringRes label: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp))
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall)
    }
}
