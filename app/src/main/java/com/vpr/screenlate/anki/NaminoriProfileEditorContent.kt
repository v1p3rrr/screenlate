package com.vpr.screenlate.anki

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.R as CoreAnkiR
import com.vpr.screenlate.core.anki.AnkiStatus
import com.vpr.screenlate.core.anki.message
import com.vpr.screenlate.core.anki.naminori.NaminoriClient
import com.vpr.screenlate.core.anki.naminori.NaminoriDeck
import com.vpr.screenlate.core.anki.naminori.NaminoriError
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.NaminoriProfileConfig
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.languages.furiganaMarkerHints
import com.vpr.screenlate.settings.openUrl
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.LabelWithInfo
import com.vpr.screenlate.ui.components.OfflineNoticeCard
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SwitchRow
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.rememberCredentialFieldFocus
import com.vpr.screenlate.ui.theme.AccentDefaults

/**
 * Naminori profile form (Japanese only): Keystore token, deck picker, media toggles, and plain-text templates.
 */
@Composable
internal fun NaminoriProfileEditorContent(
    profile: FlashcardProfile,
    offlineMode: Boolean,
    corrupted: Boolean,
    hasStoredToken: Boolean,
    tokenInput: String,
    onTokenInputChange: (String) -> Unit,
    testState: NaminoriTestUiState,
    decks: List<NaminoriDeck>,
    textMarkers: List<String>,
    dictionaryMarkers: List<String>,
    status: AnkiStatus?,
    showProfileName: Boolean,
    onTestAndLoadDecks: () -> Unit,
    onUpdateProfile: ((FlashcardProfile) -> FlashcardProfile) -> Unit,
) {
    val context = LocalContext.current
    val cfg = profile.naminori
    var tokenVisible by remember { mutableStateOf(false) }
    val tokenFocus = rememberCredentialFieldFocus(masked = !tokenVisible)
    var confirmingResetFields by remember { mutableStateOf(false) }

    if (offlineMode) {
        OfflineNoticeCard(message = stringResource(R.string.naminori_offline_notice))
    }

    if (corrupted) {
        SectionCard(title = stringResource(R.string.anki_problem_title)) {
            Text(stringResource(CoreAnkiR.string.anki_problem_naminori_keystore_corrupted), color = MaterialTheme.colorScheme.error)
        }
    }

    (status as? AnkiStatus.Broken)?.takeIf { !offlineMode && !corrupted }?.let { broken ->
        SectionCard(title = stringResource(R.string.anki_problem_title)) {
            Text(stringResource(broken.problem.message), color = MaterialTheme.colorScheme.error)
        }
    }

    if (showProfileName) {
        SectionCard(title = stringResource(R.string.flashcards_profile_title)) {
            EditableText(
                key = "profile_name_${profile.id}",
                initial = profile.name,
                label = stringResource(R.string.flashcards_profile_name),
                placeholder = stringResource(R.string.naminori_name),
                onChange = { name -> onUpdateProfile { it.copy(name = name) } },
            )
        }
    }

    SectionCard(
        title = stringResource(R.string.naminori_account_title),
        info = stringResource(R.string.naminori_overview_body),
    ) {
        Hint(stringResource(R.string.naminori_overview_short))
        TextButton(onClick = { openUrl(context, NaminoriClient.NAMINORI_API_TOKENS_URL) }) {
            Text(stringResource(R.string.naminori_open_tokens_page))
        }
        OutlinedTextField(
            value = tokenInput,
            onValueChange = onTokenInputChange,
            label = { Text(stringResource(R.string.naminori_token_label)) },
            placeholder = {
                Text(
                    if (hasStoredToken) stringResource(R.string.naminori_token_saved_placeholder)
                    else stringResource(R.string.naminori_token_placeholder),
                )
            },
            supportingText = if (hasStoredToken && tokenInput.isEmpty()) {
                { Text(stringResource(R.string.naminori_token_saved_hint)) }
            } else {
                null
            },
            singleLine = true,
            visualTransformation = if (tokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = {
                if (tokenVisible) defaultKeyboardAction(ImeAction.Done) else tokenFocus.finishEditing()
            }),
            trailingIcon = {
                TooltipIconButton(
                    icon = if (tokenVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                    tooltip = stringResource(if (tokenVisible) R.string.ai_api_key_hide else R.string.ai_api_key_show),
                    onClick = {
                        tokenVisible = !tokenVisible
                        if (!tokenVisible) tokenFocus.onMasked()
                    },
                )
            },
            modifier = Modifier.fillMaxWidth().then(tokenFocus.modifier),
        )

        val isTesting = testState is NaminoriTestUiState.Testing
        OutlinedButton(
            onClick = onTestAndLoadDecks,
            enabled = !offlineMode && !isTesting && (tokenInput.isNotBlank() || hasStoredToken),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isTesting) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(end = 8.dp).size(18.dp),
                    strokeWidth = 2.dp,
                    color = AccentDefaults.progress,
                )
            }
            Text(
                stringResource(if (isTesting) R.string.anki_checking else R.string.naminori_test_load_decks),
                textAlign = TextAlign.Center,
            )
        }

        when (testState) {
            NaminoriTestUiState.Idle, NaminoriTestUiState.Testing -> Unit
            is NaminoriTestUiState.Success -> {
                val msg = if (testState.accountName.isNotBlank()) {
                    stringResource(R.string.naminori_test_success_named, testState.accountName, testState.deckCount)
                } else {
                    stringResource(R.string.naminori_test_success, testState.deckCount)
                }
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            is NaminoriTestUiState.Error -> {
                Text(
                    stringResource(naminoriErrorStringRes(testState.error)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        val deckOptions = buildList<NaminoriDeck?> {
            add(null)
            addAll(decks)
        }
        val selectedDeckDisplay = if (cfg.deckId == null) {
            stringResource(R.string.naminori_default_deck)
        } else {
            decks.firstOrNull { it.id == cfg.deckId }?.path ?: cfg.deckName ?: cfg.deckId
        }
        Picker(
            label = stringResource(R.string.anki_deck),
            value = selectedDeckDisplay,
            options = deckOptions,
            name = { deck -> deck?.path ?: stringResource(R.string.naminori_default_deck) },
            onSelect = { deck ->
                onUpdateProfile { p ->
                    p.copy(naminori = p.naminori.copy(deckId = deck?.id, deckName = deck?.path))
                }
            },
            onClear = if (cfg.deckId != null) {
                {
                    onUpdateProfile { p ->
                        p.copy(naminori = p.naminori.copy(deckId = null, deckName = null))
                    }
                }
            } else {
                null
            },
        )
        Hint(stringResource(R.string.naminori_privacy_hint))
    }

    SectionCard(title = stringResource(R.string.anki_adding)) {
        SwitchRow(
            label = stringResource(R.string.anki_duplicate_check),
            checked = profile.duplicateCheck,
            onChange = { checked -> onUpdateProfile { it.copy(duplicateCheck = checked) } },
            hint = stringResource(R.string.naminori_duplicate_check_hint),
        )
        SwitchRow(
            label = stringResource(R.string.anki_screenshot_by_default),
            checked = profile.screenshotByDefault,
            onChange = { enabled -> onUpdateProfile { it.copy(screenshotByDefault = enabled) } },
            hint = stringResource(
                if (cfg.includeScreenshot) R.string.anki_screenshot_by_default_hint else R.string.anki_screenshot_missing_marker,
            ),
            enabled = cfg.includeScreenshot,
        )
    }

    SectionCard(title = stringResource(R.string.anki_fields)) {
        LabelWithInfo(
            stringResource(R.string.naminori_fields_how),
            stringResource(R.string.naminori_fields_info),
        )
        val hints = Language.JAPANESE.furiganaMarkerHints
        TemplateField(
            field = stringResource(R.string.naminori_field_word),
            template = cfg.wordTemplate,
            markers = textMarkers,
            dictionaryMarkers = dictionaryMarkers,
            hints = hints,
            onChange = { v -> onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(wordTemplate = v)) } },
        )
        TemplateField(
            field = stringResource(R.string.naminori_field_reading),
            template = cfg.readingTemplate,
            markers = textMarkers,
            dictionaryMarkers = dictionaryMarkers,
            hints = hints,
            onChange = { v -> onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(readingTemplate = v)) } },
        )
        TemplateField(
            field = stringResource(R.string.naminori_field_fallback_meaning),
            template = cfg.fallbackMeaningTemplate,
            markers = textMarkers,
            dictionaryMarkers = dictionaryMarkers,
            hints = hints,
            onChange = { v -> onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(fallbackMeaningTemplate = v)) } },
        )
        HorizontalDivider()
        SwitchRow(
            label = stringResource(R.string.naminori_field_custom_meaning),
            checked = cfg.customMeaningEnabled,
            onChange = { enabled ->
                onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(customMeaningEnabled = enabled)) }
            },
        )
        if (cfg.customMeaningEnabled) {
            TemplateField(
                field = stringResource(R.string.naminori_field_custom_meaning),
                template = cfg.customMeaningTemplate,
                markers = textMarkers,
                dictionaryMarkers = dictionaryMarkers,
                hints = hints,
                showLabel = false,
                onChange = { v -> onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(customMeaningTemplate = v)) } },
            )
        } else {
            DisabledTemplatePreview(cfg.customMeaningTemplate)
        }
        SwitchRow(
            label = stringResource(R.string.naminori_field_sentence),
            checked = cfg.sentenceEnabled,
            onChange = { enabled ->
                onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(sentenceEnabled = enabled)) }
            },
        )
        if (cfg.sentenceEnabled) {
            TemplateField(
                field = stringResource(R.string.naminori_field_sentence),
                template = cfg.sentenceTemplate,
                markers = textMarkers,
                dictionaryMarkers = dictionaryMarkers,
                hints = hints,
                showLabel = false,
                onChange = { v -> onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(sentenceTemplate = v)) } },
            )
        } else {
            DisabledTemplatePreview(cfg.sentenceTemplate)
        }
        SwitchRow(
            label = stringResource(R.string.naminori_field_source_title),
            checked = cfg.sourceTitleEnabled,
            onChange = { enabled ->
                onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(sourceTitleEnabled = enabled)) }
            },
        )
        if (cfg.sourceTitleEnabled) {
            TemplateField(
                field = stringResource(R.string.naminori_field_source_title),
                template = cfg.sourceTitleTemplate,
                markers = textMarkers,
                dictionaryMarkers = dictionaryMarkers,
                hints = hints,
                showLabel = false,
                onChange = { v -> onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(sourceTitleTemplate = v)) } },
            )
        } else {
            DisabledTemplatePreview(cfg.sourceTitleTemplate)
        }
        HorizontalDivider()
        FixedMediaField(
            label = stringResource(R.string.naminori_include_screenshot),
            marker = "screenshot",
            checked = cfg.includeScreenshot,
            onCheckedChange = { enabled ->
                onUpdateProfile { p ->
                    p.copy(
                        naminori = p.naminori.copy(includeScreenshot = enabled),
                        screenshotByDefault = if (enabled) p.screenshotByDefault else false,
                    )
                }
            },
        )
        FixedMediaField(
            label = stringResource(R.string.naminori_include_word_audio),
            marker = "audio",
            checked = cfg.includeWordAudio,
            onCheckedChange = { enabled ->
                onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(includeWordAudio = enabled)) }
            },
            hint = stringResource(R.string.naminori_include_word_audio_hint),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            FixedMediaField(
                label = stringResource(R.string.naminori_include_sentence_audio),
                marker = FieldTemplate.SENTENCE_AUDIO,
                checked = cfg.includeSentenceAudio,
                onCheckedChange = { enabled ->
                    onUpdateProfile { p -> p.copy(naminori = p.naminori.copy(includeSentenceAudio = enabled)) }
                },
                hint = stringResource(R.string.naminori_include_sentence_audio_hint),
            )
        }
        HorizontalDivider()
        EditableText(
            key = "naminori_tags_${profile.id}",
            initial = profile.tags,
            label = stringResource(R.string.anki_tags),
            onChange = { t -> onUpdateProfile { it.copy(tags = t) } },
        )
        Hint(stringResource(R.string.naminori_tags_hint))

        val defaults = NaminoriProfileConfig.defaults()
        val isModified = cfg.wordTemplate != defaults.wordTemplate ||
            cfg.readingTemplate != defaults.readingTemplate ||
            cfg.fallbackMeaningTemplate != defaults.fallbackMeaningTemplate ||
            cfg.customMeaningEnabled != defaults.customMeaningEnabled ||
            cfg.customMeaningTemplate != defaults.customMeaningTemplate ||
            cfg.sentenceEnabled != defaults.sentenceEnabled ||
            cfg.sentenceTemplate != defaults.sentenceTemplate ||
            cfg.sourceTitleEnabled != defaults.sourceTitleEnabled ||
            cfg.sourceTitleTemplate != defaults.sourceTitleTemplate ||
            cfg.includeScreenshot != defaults.includeScreenshot ||
            cfg.includeWordAudio != defaults.includeWordAudio ||
            cfg.includeSentenceAudio != defaults.includeSentenceAudio ||
            profile.tags.isNotEmpty()
        OutlinedButton(
            onClick = {
                if (isModified) {
                    confirmingResetFields = true
                }
            },
            enabled = isModified,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.naminori_reset_fields), textAlign = TextAlign.Center)
        }
    }

    if (confirmingResetFields) {
        AlertDialog(
            onDismissRequest = { confirmingResetFields = false },
            title = { Text(stringResource(R.string.naminori_reset_fields_title)) },
            text = { Text(stringResource(R.string.naminori_reset_fields_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmingResetFields = false
                    val def = NaminoriProfileConfig.defaults()
                    onUpdateProfile { p ->
                        p.copy(
                            tags = "",
                            naminori = p.naminori.copy(
                                wordTemplate = def.wordTemplate,
                                readingTemplate = def.readingTemplate,
                                fallbackMeaningTemplate = def.fallbackMeaningTemplate,
                                customMeaningEnabled = def.customMeaningEnabled,
                                customMeaningTemplate = def.customMeaningTemplate,
                                sentenceEnabled = def.sentenceEnabled,
                                sentenceTemplate = def.sentenceTemplate,
                                sourceTitleEnabled = def.sourceTitleEnabled,
                                sourceTitleTemplate = def.sourceTitleTemplate,
                                includeScreenshot = def.includeScreenshot,
                                includeWordAudio = def.includeWordAudio,
                                includeSentenceAudio = def.includeSentenceAudio,
                            ),
                        )
                    }
                }) { Text(stringResource(R.string.action_reset)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingResetFields = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

internal fun naminoriErrorStringRes(error: NaminoriError): Int = when (error) {
    NaminoriError.Offline -> CoreAnkiR.string.anki_problem_naminori_offline
    NaminoriError.NoToken -> CoreAnkiR.string.anki_problem_naminori_no_token
    NaminoriError.Unauthorized -> CoreAnkiR.string.anki_problem_naminori_token_invalid
    is NaminoriError.RateLimited -> R.string.naminori_error_rate_limited
    NaminoriError.QuotaExceeded -> R.string.naminori_error_quota
    NaminoriError.PayloadTooLarge -> R.string.naminori_error_too_large
    NaminoriError.SilentAudio -> R.string.naminori_error_silent_audio
    NaminoriError.DeckNotFound -> CoreAnkiR.string.anki_problem_naminori_deck_missing
    NaminoriError.Timeout -> R.string.naminori_error_timeout
    NaminoriError.NetworkError -> R.string.naminori_error_network
    is NaminoriError.ServerError, NaminoriError.BadResponse -> R.string.naminori_error_server
}
