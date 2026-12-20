package com.vpr.screenlate.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.ai.AiBuiltInPrompts
import com.vpr.screenlate.core.ai.AiPromptContext
import com.vpr.screenlate.core.ai.AiPromptRenderer
import com.vpr.screenlate.core.ai.AiScenario
import com.vpr.screenlate.core.ai.AiSettings
import com.vpr.screenlate.core.ai.AiTargetRef
import com.vpr.screenlate.core.ai.AiTemplateVariables
import com.vpr.screenlate.core.ai.BuiltInScenarioKind
import com.vpr.screenlate.ui.components.ConfirmDelete
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.formContent
import com.vpr.screenlate.ui.theme.AccentDefaults
import java.util.UUID

/**
 * Dedicated editor for built-in and custom AI scenarios with cursor-position variable insertion,
 * unknown-placeholder validation, live prompt preview, and target profile binding.
 */
@Composable
fun AiScenarioEditorScreen(
    scenarioId: String?,
    duplicateFromId: String?,
    onBack: () -> Unit,
    onDuplicate: (sourceId: String) -> Unit,
    onOpenTranslationLanguage: () -> Unit,
    viewModel: AiSettingsViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val translationTarget by viewModel.translationTargetTag.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]

    val current = settings
    if (current == null) {
        SettingsScaffold(stringResource(R.string.ai_scenario_editor_title), onBack) { }
        return
    }

    val existing = scenarioId?.let { id -> current.scenarios.firstOrNull { it.id == id } }
    val sourceForDuplicate = duplicateFromId?.let { id -> current.scenarios.firstOrNull { it.id == id } }
    val builtInKind = existing?.builtInKind

    key(scenarioId, duplicateFromId) {
        val initialTitle = when {
            existing != null && !existing.isBuiltIn -> existing.customTitle
            sourceForDuplicate != null -> stringResource(
                R.string.ai_scenario_copy_title,
                scenarioDisplayTitle(context, sourceForDuplicate),
            )
            else -> ""
        }
        val initialSystem = existing?.systemPrompt ?: sourceForDuplicate?.systemPrompt ?: ""
        val initialUser = existing?.userPrompt ?: sourceForDuplicate?.userPrompt ?: ""
        val initialTarget = existing?.target ?: sourceForDuplicate?.target ?: AiTargetRef.Default

        var title by remember { mutableStateOf(initialTitle) }
        var systemValue by remember { mutableStateOf(TextFieldValue(initialSystem)) }
        var userValue by remember { mutableStateOf(TextFieldValue(initialUser)) }
        var target by remember { mutableStateOf(initialTarget) }
        var previewExpanded by remember { mutableStateOf(false) }
        var confirmingReset by remember { mutableStateOf(false) }
        var confirmingDelete by remember { mutableStateOf(false) }

        val screenTitle = when {
            builtInKind != null -> stringResource(builtInScenarioTitleRes(builtInKind))
            existing != null -> stringResource(R.string.ai_scenario_edit_title)
            else -> stringResource(R.string.ai_scenario_new_title)
        }

        val unknownPlaceholders = remember(systemValue.text, userValue.text) {
            AiTemplateVariables.findUnknownPlaceholders(systemValue.text) +
                AiTemplateVariables.findUnknownPlaceholders(userValue.text)
        }

        val canSave = (builtInKind != null || title.isNotBlank()) && userValue.text.isNotBlank()

        fun saveAndClose() {
            val saved = if (existing != null) {
                existing.copy(
                    customTitle = if (existing.isBuiltIn) "" else title.trim(),
                    systemPrompt = systemValue.text,
                    userPrompt = userValue.text,
                    target = target,
                )
            } else {
                AiScenario(
                    id = "custom_${UUID.randomUUID()}",
                    builtInKind = null,
                    customTitle = title.trim(),
                    systemPrompt = systemValue.text,
                    userPrompt = userValue.text,
                    enabled = true,
                    target = target,
                )
            }
            viewModel.saveScenario(saved)
            onBack()
        }

        SettingsScaffold(
            title = screenTitle,
            onBack = onBack,
            actions = {
                TextButton(onClick = ::saveAndClose, enabled = canSave) {
                    Text(stringResource(R.string.ai_action_save))
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .formContent(padding, focusManager)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (builtInKind == null) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text(stringResource(R.string.ai_scenario_title_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (builtInKind == BuiltInScenarioKind.TRANSLATE) {
                    SectionCard(title = stringResource(R.string.translation_language_title)) {
                        Hint(stringResource(R.string.ai_scenario_translate_language_hint))
                        OutlinedButton(
                            onClick = onOpenTranslationLanguage,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.ai_open_translation_language))
                        }
                    }
                }

                TargetPicker(
                    selected = target,
                    settings = current,
                    onSelect = { target = it },
                )

                if (builtInKind == BuiltInScenarioKind.TRANSLATE && current.isExternalTarget(target)) {
                    Hint(stringResource(R.string.ai_scenario_translate_external_hint))
                }

                PromptTemplateField(
                    label = stringResource(R.string.ai_system_prompt_label),
                    hint = if (builtInKind == null) stringResource(R.string.ai_system_prompt_optional_hint) else null,
                    value = systemValue,
                    onValueChange = { systemValue = it },
                    minLines = 3,
                )

                PromptTemplateField(
                    label = stringResource(R.string.ai_user_prompt_label),
                    hint = null,
                    value = userValue,
                    onValueChange = { userValue = it },
                    minLines = 3,
                )

                if (unknownPlaceholders.isNotEmpty()) {
                    WarningBanner(
                        text = stringResource(
                            R.string.ai_unknown_placeholders_warning,
                            unknownPlaceholders.joinToString(", "),
                        ),
                    )
                }

                // Live rendered preview on neutral sample data (D7).
                SectionCard(title = stringResource(R.string.ai_preview_title)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { previewExpanded = !previewExpanded },
                    ) {
                        Hint(stringResource(R.string.ai_preview_hint), Modifier.weight(1f))
                        Icon(
                            painterResource(R.drawable.ic_expand_more),
                            contentDescription = null,
                            modifier = Modifier.rotate(if (previewExpanded) 180f else 0f),
                        )
                    }
                    if (previewExpanded) {
                        val previewScenario = AiScenario(
                            id = existing?.id ?: "preview",
                            builtInKind = builtInKind,
                            customTitle = title,
                            systemPrompt = systemValue.text,
                            userPrompt = userValue.text,
                        )
                        val rendered = AiPromptRenderer.render(
                            scenario = previewScenario,
                            context = AiPromptContext(
                                word = "studied",
                                headword = "study",
                                reading = null,
                                sentence = "She studied languages every evening.",
                                sourceLanguageName = "English",
                                answerLanguageName = if (builtInKind == BuiltInScenarioKind.TRANSLATE) {
                                    viewModel.translationTargetLanguageName(translationTarget, locale)
                                } else {
                                    resolveAnswerLanguageName(current.answerLanguage, locale)
                                },
                                hasSentenceContext = true,
                            ),
                        )
                        if (current.isExternalTarget(target)) {
                            Text(
                                stringResource(R.string.ai_preview_external_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(rendered.externalText, style = MaterialTheme.typography.bodySmall)
                        } else {
                            rendered.systemPrompt?.let { sys ->
                                Text(
                                    stringResource(R.string.ai_system_prompt_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(sys, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                stringResource(R.string.ai_user_prompt_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(rendered.userPrompt, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Button(
                    onClick = ::saveAndClose,
                    enabled = canSave,
                    modifier = Modifier.fillMaxWidth(),
                    colors = AccentDefaults.buttonColors(),
                ) {
                    Text(stringResource(R.string.ai_action_save))
                }

                if (builtInKind != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = { confirmingReset = true },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.ai_reset_to_default))
                        }
                        OutlinedButton(
                            onClick = { onDuplicate(builtInKind.scenarioId) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.ai_action_duplicate))
                        }
                    }
                } else if (existing != null) {
                    OutlinedButton(
                        onClick = { confirmingDelete = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.action_delete))
                    }
                }
            }
        }

        if (confirmingReset && builtInKind != null) {
            AlertDialog(
                onDismissRequest = { confirmingReset = false },
                title = { Text(stringResource(R.string.ai_reset_scenario_title)) },
                text = { Text(stringResource(R.string.ai_reset_scenario_text)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmingReset = false
                        val default = AiBuiltInPrompts.defaultScenario(builtInKind)
                        systemValue = TextFieldValue(default.systemPrompt)
                        userValue = TextFieldValue(default.userPrompt)
                        viewModel.resetBuiltInScenario(builtInKind)
                    }) {
                        Text(stringResource(R.string.ai_reset_to_default))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingReset = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        if (confirmingDelete && existing != null) {
            ConfirmDelete(
                title = stringResource(R.string.ai_scenario_delete_title),
                text = stringResource(R.string.ai_scenario_delete_text, existing.customTitle),
                onDelete = {
                    viewModel.deleteScenario(existing.id)
                    onBack()
                },
                onDismiss = { confirmingDelete = false },
            )
        }
    }
}

@Composable
private fun TargetPicker(
    selected: AiTargetRef,
    settings: AiSettings,
    onSelect: (AiTargetRef) -> Unit,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val defaultLabel = targetDisplayLabel(context, AiTargetRef.Default, settings)
    val selectedLabel = targetDisplayLabel(context, selected, settings)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.ai_scenario_target_label), style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TargetLeadingIcon(target = selected, settings = settings, size = 20.dp)
                    Text(
                        selectedLabel,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    leadingIcon = if (settings.isExternalTarget(AiTargetRef.Default)) {
                        { TargetLeadingIcon(target = AiTargetRef.Default, settings = settings, size = 20.dp) }
                    } else {
                        null
                    },
                    text = { Text(defaultLabel, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        expanded = false
                        onSelect(AiTargetRef.Default)
                    },
                )
                if (settings.profiles.isNotEmpty()) {
                    HorizontalDivider()
                    settings.profiles.forEach { profile ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        profile.name.ifBlank { profile.modelId },
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Hint(profile.modelId)
                                }
                            },
                            onClick = {
                                expanded = false
                                onSelect(AiTargetRef.ApiProfile(profile.id))
                            },
                        )
                    }
                }
                if (settings.externalApps.isNotEmpty()) {
                    HorizontalDivider()
                    settings.externalApps.forEach { app ->
                        DropdownMenuItem(
                            leadingIcon = { InstalledAppIcon(app.packageName, size = 24.dp) },
                            text = {
                                Column {
                                    Text(app.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Hint(stringResource(externalDeliveryLabelRes(app.delivery)))
                                }
                            },
                            onClick = {
                                expanded = false
                                onSelect(AiTargetRef.ExternalApp(app.id))
                            },
                        )
                    }
                }
                HorizontalDivider()
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_open_in_new),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    text = { Text(stringResource(R.string.ai_target_share_sheet)) },
                    onClick = {
                        expanded = false
                        onSelect(AiTargetRef.ShareSheet)
                    },
                )
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_content_copy),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    text = { Text(stringResource(R.string.ai_target_copy_prompt)) },
                    onClick = {
                        expanded = false
                        onSelect(AiTargetRef.CopyPrompt)
                    },
                )
            }
        }
    }
}

@Composable
private fun PromptTemplateField(
    label: String,
    hint: String?,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    minLines: Int,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                if (hint != null) Hint(hint)
            }
            Box {
                TooltipIconButton(
                    icon = R.drawable.ic_add,
                    tooltip = stringResource(R.string.ai_insert_variable),
                    onClick = { menuOpen = true },
                )
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    AiTemplateVariables.TOKENS.forEach { token ->
                        DropdownMenuItem(
                            text = { Text(token, fontFamily = FontFamily.Monospace) },
                            onClick = {
                                menuOpen = false
                                onValueChange(insertTemplateVariable(value, token))
                            },
                        )
                    }
                }
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            minLines = minLines,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
