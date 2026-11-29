package com.vpr.screenlate.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.audio.VideoAutoPauseCard
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.languages.PronunciationColorStrings
import com.vpr.screenlate.languages.pronunciationColorStrings
import com.vpr.screenlate.overlay.settings.DefinitionCopyMode
import com.vpr.screenlate.overlay.settings.OverlaySettings
import com.vpr.screenlate.overlay.settings.PopupAppearance
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.Segments
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.components.SwitchRow

/**
 * The lookup page (popup and search): popup elements (the recognized text, the translation button, pronunciation colors,
 * definition copying), auto-hide, its font, text size and weight, and custom CSS.
 */
@Composable
fun PopupSettingsScreen(onBack: () -> Unit, viewModel: PopupAppearanceViewModel = hiltViewModel()) {
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val overlay by viewModel.overlay.collectAsStateWithLifecycle()
    val translation by viewModel.translation.collectAsStateWithLifecycle()
    val profiles by viewModel.shown.profiles.collectAsStateWithLifecycle()
    val shown by viewModel.shown.language.collectAsStateWithLifecycle()
    SettingsScaffold(
        stringResource(R.string.popup_settings_title),
        onBack,
        actions = { SectionResetButton(SettingsSection.POPUP, shown, profiles.several, onReset = viewModel::resetSettings) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val current = appearance
            val stored = overlay
            if (current != null && stored != null) {
                // With several languages the pronunciation colors are in the language's card.
                val pronunciation = if (profiles.several) null else shown.pronunciationColorStrings
                PopupContentCard(current, stored.showSourceText, translation?.button, pronunciation, viewModel)
                AutoHideCard(stored, viewModel)
                VideoAutoPauseCard(
                    settings = stored,
                    onAutoPauseChange = viewModel::setVideoAutoPause,
                    onAutoResumeChange = viewModel::setVideoAutoResume,
                    onPauseModeChange = viewModel::setVideoPauseMode,
                )
            }
            PopupTextSections(viewModel)
        }
    }
}

/** The popup over other apps closes by itself; the app's own search is not affected. */
@Composable
private fun AutoHideCard(settings: OverlaySettings, viewModel: PopupAppearanceViewModel) {
    SectionCard(title = stringResource(R.string.popup_auto_hide_title)) {
        SwitchRow(
            label = stringResource(R.string.popup_hide_after_add),
            checked = settings.hideAfterAdd,
            onChange = viewModel::setHideAfterAdd,
            hint = stringResource(R.string.popup_hide_after_add_hint),
        )
        SwitchRow(
            label = stringResource(R.string.popup_hide_off_word),
            checked = settings.hideOffWord,
            onChange = viewModel::setHideOffWord,
            hint = stringResource(R.string.popup_hide_off_word_hint),
        )
        SwitchRow(
            label = stringResource(R.string.popup_hide_outside_tap),
            checked = settings.hideOnOutsideTap,
            onChange = viewModel::setHideOnOutsideTap,
            hint = stringResource(R.string.popup_hide_outside_tap_hint),
        )
    }
}

@Composable
private fun PopupContentCard(
    appearance: PopupAppearance,
    showSourceText: Boolean,
    translateButton: Boolean?,
    pronunciation: PronunciationColorStrings?,
    viewModel: PopupAppearanceViewModel,
) {
    SectionCard(title = stringResource(R.string.popup_content_title)) {
        SwitchRow(
            label = stringResource(R.string.popup_show_source),
            checked = showSourceText,
            onChange = viewModel::setShowSourceText,
            hint = stringResource(R.string.popup_show_source_hint),
        )
        if (translateButton != null) {
            SwitchRow(
                label = stringResource(R.string.translation_button),
                checked = translateButton,
                onChange = viewModel::setTranslateButton,
                hint = stringResource(R.string.translation_button_hint),
            )
        }
        if (pronunciation != null) PronunciationColorsRow(pronunciation, appearance, viewModel)
        SwitchRow(
            label = stringResource(R.string.popup_tap_lookup),
            checked = appearance.tapLookup,
            onChange = viewModel::setTapLookup,
            hint = stringResource(R.string.popup_tap_lookup_hint),
        )
        SwitchRow(
            label = stringResource(R.string.popup_copy_switch),
            checked = appearance.copyDefinitions,
            onChange = viewModel::setCopyDefinitions,
            hint = stringResource(R.string.popup_copy_switch_hint),
        )
        Segments(
            options = DefinitionCopyMode.entries,
            selected = appearance.copyMode,
            label = {
                stringResource(
                    when (it) {
                        DefinitionCopyMode.ALL -> R.string.popup_copy_mode_all
                        DefinitionCopyMode.MEANINGS -> R.string.popup_copy_mode_meanings
                        DefinitionCopyMode.HTML -> R.string.popup_copy_mode_html
                    },
                )
            },
            onSelect = viewModel::setCopyMode,
            enabled = appearance.copyDefinitions,
        )
        Hint(
            stringResource(
                when (appearance.copyMode) {
                    DefinitionCopyMode.ALL -> R.string.popup_copy_mode_all_hint
                    DefinitionCopyMode.MEANINGS -> R.string.popup_copy_mode_meanings_hint
                    DefinitionCopyMode.HTML -> R.string.popup_copy_mode_html_hint
                },
            ),
        )
    }
}
