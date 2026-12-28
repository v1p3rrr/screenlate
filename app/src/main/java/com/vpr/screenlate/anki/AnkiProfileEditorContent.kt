package com.vpr.screenlate.anki

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.AnkiDeck
import com.vpr.screenlate.core.anki.AnkiModel
import com.vpr.screenlate.core.anki.AnkiProblem
import com.vpr.screenlate.core.anki.AnkiStatus
import com.vpr.screenlate.core.anki.message
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.DuplicateBehavior
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.OverwriteMode
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.languages.ankiPronunciationColorStrings
import com.vpr.screenlate.languages.furiganaMarkerHints
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.LabelWithInfo
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.Segments
import com.vpr.screenlate.ui.components.SwitchRow
import com.vpr.screenlate.ui.theme.AccentDefaults

/**
 * Reusable AnkiDroid profile form used both inline (0–1 profile) and inside [FlashcardProfileEditorScreen] (2+).
 */
@Composable
internal fun AnkiProfileEditorContent(
    language: Language,
    profile: FlashcardProfile,
    fieldNames: List<String>,
    decks: List<AnkiDeck>,
    models: List<AnkiModel>,
    markers: List<String>,
    dictionaryMarkers: List<String>,
    status: AnkiStatus?,
    showProfileName: Boolean,
    crossLanguageProfiles: List<CrossLanguageProfile>,
    showPrefillOption: Boolean,
    matchingModelProfiles: List<CrossLanguageProfile>,
    onNameChange: (String) -> Unit,
    onPrefillFrom: (CrossLanguageProfile) -> Unit,
    onCopyTemplatesFrom: (FlashcardProfile) -> Unit,
    onUpdateFieldList: () -> Unit,
    onSelectDeck: (AnkiDeck) -> Unit,
    onClearDeck: () -> Unit,
    onSelectModel: (AnkiModel) -> Unit,
    onClearModel: () -> Unit,
    onSuggestTemplates: () -> Unit,
    onSuggestEmptyTemplates: () -> Unit,
    onSetFieldTemplate: (String, String) -> Unit,
    onSetOverwriteMode: (String, OverwriteMode) -> Unit,
    onSetTags: (String) -> Unit,
    onSetScreenshotByDefault: (Boolean) -> Unit,
    onSetDuplicateCheck: (Boolean) -> Unit,
    onSetDuplicateScope: (DuplicateScope) -> Unit,
    onSetDuplicateAllModels: (Boolean) -> Unit,
    onSetDuplicateBehavior: (DuplicateBehavior) -> Unit,
    onSetDuplicateScopeDeckOnly: (Boolean) -> Unit,
    onSetPronunciationColors: (Boolean) -> Unit,
) {
    val focusManager = LocalFocusManager.current

    if (showPrefillOption && crossLanguageProfiles.isNotEmpty()) {
        SectionCard(title = stringResource(R.string.flashcards_prefill_title)) {
            Hint(stringResource(R.string.flashcards_prefill_hint))
            Picker(
                label = stringResource(R.string.flashcards_prefill_select),
                value = null,
                options = crossLanguageProfiles,
                name = { item ->
                    val model = item.profile.modelName?.let { " ($it)" }.orEmpty()
                    "${item.language.displayName()} · ${item.profile.displayName()}$model"
                },
                onSelect = onPrefillFrom,
            )
        }
    }

    (status as? AnkiStatus.Broken)?.problem?.let { problem ->
        SectionCard(title = stringResource(R.string.anki_problem_title)) {
            Text(stringResource(problem.message), color = MaterialTheme.colorScheme.error)
            Text(
                stringResource(
                    when (problem) {
                        AnkiProblem.MODEL_MISSING -> R.string.anki_problem_fix_model
                        AnkiProblem.DECK_MISSING -> R.string.anki_problem_fix_deck
                        else -> R.string.anki_problem_fix_fields
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            if (problem == AnkiProblem.FIELDS_CHANGED) {
                Button(
                    onClick = onUpdateFieldList,
                    modifier = Modifier.fillMaxWidth(),
                    colors = AccentDefaults.buttonColors(),
                ) {
                    Text(stringResource(R.string.anki_update_fields), textAlign = TextAlign.Center)
                }
            }
        }
    }

    if (showProfileName) {
        SectionCard(title = stringResource(R.string.flashcards_profile_title)) {
            EditableText(
                key = "profile_name_${profile.id}",
                initial = profile.name,
                label = stringResource(R.string.flashcards_profile_name),
                placeholder = profile.displayName(),
                onChange = onNameChange,
            )
        }
    }

    SectionCard(title = stringResource(R.string.anki_adding)) {
        val hasScreenshot = profile.usesMarker("screenshot")
        SwitchRow(
            label = stringResource(R.string.anki_screenshot_by_default),
            checked = profile.screenshotByDefault,
            onChange = onSetScreenshotByDefault,
            hint = stringResource(
                if (hasScreenshot) R.string.anki_screenshot_by_default_hint else R.string.anki_screenshot_missing_marker,
            ),
            enabled = hasScreenshot,
        )
        SwitchRow(stringResource(R.string.anki_duplicate_check), profile.duplicateCheck, onSetDuplicateCheck)
        if (profile.duplicateCheck) {
            Text(stringResource(R.string.anki_duplicate_scope), style = MaterialTheme.typography.labelLarge)
            Segments(
                options = DuplicateScope.entries,
                selected = profile.duplicateScope,
                label = {
                    stringResource(
                        when (it) {
                            DuplicateScope.COLLECTION -> R.string.anki_scope_collection
                            DuplicateScope.DECK -> R.string.anki_scope_deck
                            DuplicateScope.DECK_ROOT -> R.string.anki_scope_deck_root
                        },
                    )
                },
                onSelect = onSetDuplicateScope,
            )
            SwitchRow(
                label = stringResource(R.string.anki_duplicate_all_models),
                checked = profile.duplicateAllModels,
                onChange = onSetDuplicateAllModels,
                hint = stringResource(R.string.anki_duplicate_all_models_hint),
            )
            Text(stringResource(R.string.anki_duplicate_behavior), style = MaterialTheme.typography.labelLarge)
            Segments(
                options = DuplicateBehavior.entries,
                selected = profile.duplicateBehavior,
                label = {
                    stringResource(
                        when (it) {
                            DuplicateBehavior.PREVENT -> R.string.anki_behavior_prevent
                            DuplicateBehavior.OVERWRITE -> R.string.anki_behavior_overwrite
                            DuplicateBehavior.NEW -> R.string.anki_behavior_new
                        },
                    )
                },
                onSelect = onSetDuplicateBehavior,
            )
            val behaviorHint = when (profile.duplicateBehavior) {
                DuplicateBehavior.PREVENT -> R.string.anki_behavior_prevent_hint
                DuplicateBehavior.OVERWRITE -> R.string.anki_behavior_overwrite_hint
                DuplicateBehavior.NEW -> R.string.anki_behavior_new_hint
            }
            Text(
                stringResource(behaviorHint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (profile.duplicateScope == DuplicateScope.COLLECTION &&
                profile.duplicateBehavior != DuplicateBehavior.NEW
            ) {
                val preventsDuplicates = profile.duplicateBehavior == DuplicateBehavior.PREVENT
                SwitchRow(
                    label = stringResource(
                        if (preventsDuplicates) R.string.anki_duplicate_deck_only_prevent else R.string.anki_duplicate_deck_only,
                    ),
                    checked = profile.duplicateScopeDeckOnly,
                    onChange = onSetDuplicateScopeDeckOnly,
                    hint = stringResource(
                        if (preventsDuplicates) R.string.anki_duplicate_deck_only_prevent_hint else R.string.anki_duplicate_deck_only_hint,
                    ),
                )
            }
        }
    }

    SectionCard(title = stringResource(R.string.anki_note)) {
        language.ankiPronunciationColorStrings?.let { colorStrings ->
            SwitchRow(
                label = stringResource(colorStrings.label),
                checked = profile.pronunciationColorsInAnki,
                onChange = onSetPronunciationColors,
                hint = stringResource(colorStrings.hint),
            )
        }
        Picker(
            label = stringResource(R.string.anki_deck),
            value = profile.deckName,
            options = decks,
            name = { it.name },
            onSelect = onSelectDeck,
            onClear = onClearDeck,
        )
        Picker(
            label = stringResource(R.string.anki_model),
            value = profile.modelName,
            options = models,
            name = { it.name },
            onSelect = onSelectModel,
            onClear = onClearModel,
        )
        EditableText(
            key = "tags_${profile.id}",
            initial = profile.tags,
            label = stringResource(R.string.anki_tags),
            onChange = onSetTags,
        )
    }

    if (fieldNames.isNotEmpty()) {
        var confirmingSuggest by remember { mutableStateOf(false) }
        var pendingCopySource by remember { mutableStateOf<FlashcardProfile?>(null) }
        var copyMenuExpanded by remember { mutableStateOf(false) }

        SectionCard(title = stringResource(R.string.anki_fields)) {
            val hint = stringResource(R.string.anki_fields_hint)
            val rightToLeftHint = stringResource(R.string.anki_fields_hint_rtl)
            LabelWithInfo(
                stringResource(R.string.anki_fields_how),
                if (language.support.rightToLeft) "$hint\n\n$rightToLeftHint" else hint,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        focusManager.clearFocus()
                        if (fieldNames.any { !profile.fields[it].isNullOrBlank() }) {
                            confirmingSuggest = true
                        } else {
                            onSuggestTemplates()
                        }
                    },
                ) {
                    Text(stringResource(R.string.anki_suggest_templates), textAlign = TextAlign.Center)
                }
                if (matchingModelProfiles.isNotEmpty()) {
                    Box {
                        OutlinedButton(
                            onClick = {
                                focusManager.clearFocus()
                                if (matchingModelProfiles.size == 1) {
                                    val src = matchingModelProfiles.single().profile
                                    if (fieldNames.any { !profile.fields[it].isNullOrBlank() }) {
                                        pendingCopySource = src
                                    } else {
                                        onCopyTemplatesFrom(src)
                                    }
                                } else {
                                    copyMenuExpanded = true
                                }
                            },
                        ) {
                            val label = if (matchingModelProfiles.size == 1) {
                                stringResource(
                                    R.string.flashcards_copy_templates_from,
                                    matchingModelProfiles.single().profile.displayName(),
                                )
                            } else {
                                stringResource(R.string.flashcards_copy_templates_choose)
                            }
                            Text(label, textAlign = TextAlign.Center)
                        }
                        DropdownMenu(expanded = copyMenuExpanded, onDismissRequest = { copyMenuExpanded = false }) {
                            matchingModelProfiles.forEach { item ->
                                DropdownMenuItem(
                                    text = {
                                        Text("${item.language.displayName()} · ${item.profile.displayName()}")
                                    },
                                    onClick = {
                                        copyMenuExpanded = false
                                        if (fieldNames.any { !profile.fields[it].isNullOrBlank() }) {
                                            pendingCopySource = item.profile
                                        } else {
                                            onCopyTemplatesFrom(item.profile)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            val allowsOverwrite = profile.duplicateCheck && profile.duplicateBehavior == DuplicateBehavior.OVERWRITE
            fieldNames.forEach { field ->
                val template = profile.fields[field].orEmpty()
                TemplateField(
                    field = field,
                    template = template,
                    markers = markers,
                    dictionaryMarkers = dictionaryMarkers,
                    hints = language.furiganaMarkerHints + (FieldTemplate.SENTENCE_AUDIO to R.string.anki_marker_sentence_audio),
                    overwriteMode = if (allowsOverwrite) profile.overwriteModes[field] ?: OverwriteMode.COALESCE else null,
                    onOverwriteModeSelect = if (allowsOverwrite) { mode -> onSetOverwriteMode(field, mode) } else null,
                    addMarker = { text, marker ->
                        FieldTemplate.withMarker(text, marker, language, firstField = field == fieldNames.first())
                    },
                    onChange = { onSetFieldTemplate(field, it) },
                )
            }
        }
        if (confirmingSuggest) {
            val hasEmpty = fieldNames.any { profile.fields[it].isNullOrBlank() }
            AlertDialog(
                onDismissRequest = { confirmingSuggest = false },
                title = { Text(stringResource(R.string.anki_suggest_confirm_title)) },
                text = {
                    Text(
                        stringResource(
                            if (hasEmpty) R.string.anki_suggest_confirm_text else R.string.anki_suggest_confirm_all_text,
                        ),
                    )
                },
                confirmButton = {
                    if (hasEmpty) {
                        TextButton(onClick = {
                            confirmingSuggest = false
                            onSuggestEmptyTemplates()
                        }) { Text(stringResource(R.string.anki_suggest_empty)) }
                    } else {
                        TextButton(onClick = {
                            confirmingSuggest = false
                            onSuggestTemplates()
                        }) { Text(stringResource(R.string.anki_suggest_replace_all)) }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingSuggest = false }) { Text(stringResource(R.string.action_cancel)) }
                    if (hasEmpty) {
                        TextButton(onClick = {
                            confirmingSuggest = false
                            onSuggestTemplates()
                        }) { Text(stringResource(R.string.anki_suggest_replace_all)) }
                    }
                },
            )
        }
        pendingCopySource?.let { source ->
            AlertDialog(
                onDismissRequest = { pendingCopySource = null },
                title = { Text(stringResource(R.string.flashcards_copy_templates_confirm_title)) },
                text = { Text(stringResource(R.string.flashcards_copy_templates_confirm_text, source.displayName())) },
                confirmButton = {
                    TextButton(onClick = {
                        onCopyTemplatesFrom(source)
                        pendingCopySource = null
                    }) { Text(stringResource(R.string.anki_suggest_replace_all)) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingCopySource = null }) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
    }
}
