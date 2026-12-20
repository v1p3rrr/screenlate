package com.vpr.screenlate.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.audio.LocalNetworkAllowButton
import com.vpr.screenlate.audio.localNetworkMissing
import com.vpr.screenlate.audio.rememberLocalNetworkAsk
import com.vpr.screenlate.core.ai.AiAnswerLanguage
import com.vpr.screenlate.core.ai.AiConnectionTestResult
import com.vpr.screenlate.core.ai.AiHttpPolicy
import com.vpr.screenlate.core.ai.AiPresetGroup
import com.vpr.screenlate.core.ai.AiProfile
import com.vpr.screenlate.core.ai.AiProviderPreset
import com.vpr.screenlate.core.ai.AiScenario
import com.vpr.screenlate.core.ai.AiSettings
import com.vpr.screenlate.core.ai.AiTargetRef
import com.vpr.screenlate.core.ai.AiWireFormat
import com.vpr.screenlate.core.ai.BuiltInScenarioKind
import com.vpr.screenlate.core.translate.TranslationLanguage
import com.vpr.screenlate.core.translate.TranslationLanguages
import com.vpr.screenlate.ui.components.ConfirmDelete
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.OfflineNoticeCard
import com.vpr.screenlate.ui.components.ReorderableColumn
import com.vpr.screenlate.ui.components.ResetButton
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.formContent
import com.vpr.screenlate.ui.theme.AccentDefaults
import java.text.Collator
import java.util.Locale
import java.util.UUID

/** AI settings: answer language, provider connection profiles, sentence translation prompt, and popup scenarios. */
@Composable
fun AiSettingsScreen(
    onBack: () -> Unit,
    onEditScenario: (scenarioId: String) -> Unit,
    onNewScenario: () -> Unit,
    viewModel: AiSettingsViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val offline by viewModel.offlineMode.collectAsStateWithLifecycle()
    val corrupted by viewModel.secretStoreCorrupted.collectAsStateWithLifecycle()
    val profileKeys by viewModel.profileKeys.collectAsStateWithLifecycle()
    val testState by viewModel.connectionTest.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current

    var editingProfile by remember { mutableStateOf<AiProfile?>(null) }
    var addingProfile by remember { mutableStateOf(false) }
    var deletingProfile by remember { mutableStateOf<AiProfile?>(null) }

    SettingsScaffold(
        title = stringResource(R.string.ai_title),
        onBack = onBack,
        actions = {
            ResetButton(
                tooltip = stringResource(R.string.reset_section_tooltip),
                title = stringResource(R.string.reset_section_title),
                text = stringResource(R.string.reset_ai_text),
                onReset = viewModel::resetSettings,
            )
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
            val current = settings ?: return@Column
            if (offline) {
                OfflineNoticeCard(message = stringResource(R.string.ai_offline_notice))
            }
            if (corrupted) {
                WarningBanner(text = stringResource(R.string.ai_keystore_corrupted))
            }
            AnswerLanguageCard(current.answerLanguage, viewModel::setAnswerLanguage)
            ConnectionCard(
                settings = current,
                profileKeys = profileKeys,
                testState = testState,
                viewModel = viewModel,
                onEditProfile = {
                    viewModel.clearConnectionTest()
                    editingProfile = it
                },
                onAddProfile = {
                    viewModel.clearConnectionTest()
                    addingProfile = true
                },
                onDeleteProfile = { deletingProfile = it },
            )
            SentenceTranslationScenarioCard(
                settings = current,
                onEdit = { onEditScenario(BuiltInScenarioKind.TRANSLATE.scenarioId) },
            )
            MenuScenariosCard(
                settings = current,
                onReorder = { ordered -> viewModel.reorderMenuScenarios(ordered.map { it.id }) },
                onToggle = viewModel::setScenarioEnabled,
                onEdit = onEditScenario,
                onAdd = onNewScenario,
            )
        }
    }

    val toEdit = editingProfile
    if (toEdit != null) {
        ProfileEditorDialog(
            initialProfile = toEdit,
            initialKey = profileKeys[toEdit.id].orEmpty(),
            isNew = false,
            testState = testState,
            onTest = viewModel::testConnection,
            onSave = { profile, key ->
                viewModel.saveProfile(profile, key)
                editingProfile = null
                viewModel.clearConnectionTest()
            },
            onDismiss = {
                editingProfile = null
                viewModel.clearConnectionTest()
            },
        )
    }

    if (addingProfile) {
        val fresh = remember {
            val defaultPreset = AiProviderPreset.OPENAI
            AiProfile(
                id = UUID.randomUUID().toString(),
                name = defaultPreset.label,
                presetId = defaultPreset.id,
                wireFormat = defaultPreset.wireFormat,
                baseUrl = defaultPreset.defaultBaseUrl,
                modelId = defaultPreset.exampleModelId,
            )
        }
        ProfileEditorDialog(
            initialProfile = fresh,
            initialKey = "",
            isNew = true,
            testState = testState,
            onTest = viewModel::testConnection,
            onSave = { profile, key ->
                viewModel.saveProfile(profile, key, setActive = settings?.profiles.isNullOrEmpty())
                addingProfile = false
                viewModel.clearConnectionTest()
            },
            onDismiss = {
                addingProfile = false
                viewModel.clearConnectionTest()
            },
        )
    }

    deletingProfile?.let { profile ->
        ConfirmDelete(
            title = stringResource(R.string.ai_profile_delete_title),
            text = stringResource(R.string.ai_profile_delete_text, profile.name.ifBlank { profile.modelId }),
            onDelete = { viewModel.deleteProfile(profile.id) },
            onDismiss = { deletingProfile = null },
        )
    }
}

@Composable
private fun AnswerLanguageCard(
    answerLanguage: AiAnswerLanguage,
    onSelect: (AiAnswerLanguage) -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    SectionCard(title = stringResource(R.string.ai_answer_language_title)) {
        Hint(stringResource(R.string.ai_answer_language_hint))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { picking = true }
                .padding(vertical = 8.dp),
        ) {
            Text(
                answerLanguageDisplayLabel(context, answerLanguage, locale),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (picking) {
        AiAnswerLanguageDialog(
            selected = answerLanguage,
            onSelect = {
                onSelect(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun ConnectionCard(
    settings: AiSettings,
    profileKeys: Map<String, String>,
    testState: ConnectionTestUiState,
    viewModel: AiSettingsViewModel,
    onEditProfile: (AiProfile) -> Unit,
    onAddProfile: () -> Unit,
    onDeleteProfile: (AiProfile) -> Unit,
) {
    SectionCard(title = stringResource(R.string.ai_connection_title)) {
        Hint(stringResource(R.string.ai_connection_hint))
        if (settings.profiles.size <= 1) {
            val existing = settings.profiles.firstOrNull()
            key(existing?.id ?: "new") {
                val initialProfile = existing ?: AiProfile(
                    id = remember { UUID.randomUUID().toString() },
                    name = AiProviderPreset.OPENAI.label,
                    presetId = AiProviderPreset.OPENAI.id,
                    wireFormat = AiProviderPreset.OPENAI.wireFormat,
                    baseUrl = AiProviderPreset.OPENAI.defaultBaseUrl,
                    modelId = AiProviderPreset.OPENAI.exampleModelId,
                )
                val initialKey = existing?.let { profileKeys[it.id] }.orEmpty()
                InlineSingleProfileEditor(
                    initialProfile = initialProfile,
                    initialKey = initialKey,
                    isSaved = existing != null,
                    testState = testState,
                    onTest = viewModel::testConnection,
                    onSave = { profile, apiKey -> viewModel.saveProfile(profile, apiKey, setActive = true) },
                    onDelete = existing?.let { p -> { onDeleteProfile(p) } },
                    onAddAnother = if (existing != null) onAddProfile else null,
                )
            }
        } else {
            settings.profiles.forEach { profile ->
                val active = profile.id == settings.activeProfileId
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setActiveProfile(profile.id) }
                        .padding(vertical = 4.dp),
                ) {
                    RadioButton(
                        selected = active,
                        onClick = { viewModel.setActiveProfile(profile.id) },
                        colors = AccentDefaults.radioButtonColors(),
                    )
                    Column(modifier = Modifier.weight(1f).padding(end = 4.dp)) {
                        Text(
                            profile.name.ifBlank { profile.modelId },
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Hint(profile.modelId)
                    }
                    TooltipIconButton(
                        icon = R.drawable.ic_edit,
                        tooltip = stringResource(R.string.ai_action_edit),
                        onClick = { onEditProfile(profile) },
                    )
                    TooltipIconButton(
                        icon = R.drawable.ic_delete,
                        tooltip = stringResource(R.string.action_delete),
                        onClick = { onDeleteProfile(profile) },
                    )
                }
            }
            OutlinedButton(
                onClick = onAddProfile,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.ai_profile_add))
            }
        }
    }
}

@Composable
private fun InlineSingleProfileEditor(
    initialProfile: AiProfile,
    initialKey: String,
    isSaved: Boolean,
    testState: ConnectionTestUiState,
    onTest: (AiProfile, String) -> Unit,
    onSave: (AiProfile, String) -> Unit,
    onDelete: (() -> Unit)?,
    onAddAnother: (() -> Unit)?,
) {
    val formState = rememberProfileFormState(initialProfile, initialKey)
    val draftProfile = formState.toProfile(initialProfile.id)
    val dirty = !isSaved || draftProfile != initialProfile || formState.apiKey.trim() != initialKey.trim()
    val valid = draftProfile.isConfigured && AiHttpPolicy.normalizeBaseUrl(draftProfile.baseUrl) != null

    ProfileFormFields(state = formState)
    ConnectionTestSection(
        profile = draftProfile,
        apiKey = formState.apiKey,
        valid = valid,
        testState = testState,
        onTest = onTest,
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Button(
            onClick = { onSave(draftProfile, formState.apiKey) },
            enabled = valid && dirty,
            modifier = Modifier.weight(1f),
            colors = AccentDefaults.buttonColors(),
        ) {
            Text(stringResource(R.string.ai_action_save))
        }
        if (onDelete != null) {
            OutlinedButton(onClick = onDelete) {
                Text(stringResource(R.string.action_delete))
            }
        }
    }
    if (onAddAnother != null) {
        OutlinedButton(
            onClick = onAddAnother,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.ai_profile_add_another))
        }
    }
}

private class ProfileFormState(
    initialProfile: AiProfile,
    initialKey: String,
) {
    var presetId by mutableStateOf(initialProfile.presetId)
    var name by mutableStateOf(initialProfile.name)
    var wireFormat by mutableStateOf(initialProfile.wireFormat)
    var baseUrl by mutableStateOf(initialProfile.baseUrl)
    var modelId by mutableStateOf(initialProfile.modelId)
    var apiKey by mutableStateOf(initialKey)
    var timeoutText by mutableStateOf(initialProfile.timeoutSeconds.toString())
    var maxTokensText by mutableStateOf(initialProfile.maxTokens?.toString().orEmpty())
    var temperatureText by mutableStateOf(initialProfile.temperature?.toString().orEmpty())
    var showKey by mutableStateOf(false)
    var advancedExpanded by mutableStateOf(false)

    fun applyPreset(preset: AiProviderPreset) {
        val previousPreset = AiProviderPreset.byId(presetId)
        if (name.isBlank() || previousPreset?.label == name) {
            name = preset.label
        }
        presetId = preset.id
        wireFormat = preset.wireFormat
        baseUrl = preset.defaultBaseUrl
        modelId = preset.exampleModelId
        timeoutText = preset.defaultTimeoutSec.toString()
    }

    fun toProfile(id: String): AiProfile {
        val parsedTimeout = timeoutText.trim().toIntOrNull()
            ?.coerceIn(AiProfile.MIN_TIMEOUT_SECONDS, AiProfile.MAX_TIMEOUT_SECONDS)
            ?: AiProfile.DEFAULT_TIMEOUT_SECONDS
        val parsedMaxTokens = maxTokensText.trim().toIntOrNull()
            ?.coerceIn(AiProfile.MIN_MAX_TOKENS, AiProfile.MAX_MAX_TOKENS)
        val parsedTemp = temperatureText.trim().replace(',', '.').toDoubleOrNull()
            ?.takeIf { !it.isNaN() && !it.isInfinite() }
            ?.coerceIn(AiProfile.MIN_TEMPERATURE, AiProfile.MAX_TEMPERATURE)
        return AiProfile(
            id = id,
            name = name.trim().ifBlank { AiProviderPreset.byId(presetId)?.label ?: modelId.trim() },
            presetId = presetId,
            wireFormat = wireFormat,
            baseUrl = baseUrl.trim(),
            modelId = modelId.trim(),
            timeoutSeconds = parsedTimeout,
            maxTokens = parsedMaxTokens,
            temperature = parsedTemp,
        )
    }
}

@Composable
private fun rememberProfileFormState(initialProfile: AiProfile, initialKey: String): ProfileFormState =
    remember(initialProfile.id, initialProfile, initialKey) {
        ProfileFormState(initialProfile, initialKey)
    }

@Composable
private fun ProfileFormFields(state: ProfileFormState) {
    val context = LocalContext.current
    var presetMenuOpen by remember { mutableStateOf(false) }
    val selectedPreset = AiProviderPreset.byId(state.presetId)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ai_preset_label), style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(
                onClick = { presetMenuOpen = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        selectedPreset?.label ?: state.presetId,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
            DropdownMenu(
                expanded = presetMenuOpen,
                onDismissRequest = { presetMenuOpen = false },
            ) {
                AiPresetGroup.entries.forEachIndexed { groupIndex, group ->
                    if (groupIndex > 0) HorizontalDivider()
                    Text(
                        stringResource(presetGroupTitleRes(group)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    AiProviderPreset.entries.filter { it.group == group }.forEach { preset ->
                        DropdownMenuItem(
                            text = { Text(preset.label) },
                            onClick = {
                                presetMenuOpen = false
                                state.applyPreset(preset)
                            },
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = state.name,
            onValueChange = { state.name = it },
            label = { Text(stringResource(R.string.ai_profile_name_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = state.baseUrl,
            onValueChange = { state.baseUrl = it },
            label = { Text(stringResource(R.string.ai_base_url_label)) },
            placeholder = { Text("https://api.openai.com/v1") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = state.modelId,
            onValueChange = { state.modelId = it },
            label = { Text(stringResource(R.string.ai_model_id_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = state.apiKey,
            onValueChange = { state.apiKey = it },
            label = { Text(stringResource(R.string.ai_api_key_label)) },
            placeholder = { Text(stringResource(R.string.ai_api_key_optional_hint)) },
            singleLine = true,
            visualTransformation = if (state.showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TooltipIconButton(
                    icon = if (state.showKey) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                    tooltip = stringResource(if (state.showKey) R.string.ai_api_key_hide else R.string.ai_api_key_show),
                    onClick = { state.showKey = !state.showKey },
                )
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )

        if (AiHttpPolicy.isCleartextWithKey(state.baseUrl, state.apiKey)) {
            WarningBanner(text = stringResource(R.string.ai_http_key_warning))
        }

        if (localNetworkMissing(context, state.baseUrl)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Hint(stringResource(R.string.ai_error_local_network), Modifier.weight(1f))
                LocalNetworkAllowButton()
            }
        }

        // Collapsible advanced parameters (D5: timeout, max tokens, temperature; no reasoning effort).
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { state.advancedExpanded = !state.advancedExpanded }
                .padding(vertical = 4.dp),
        ) {
            Text(
                stringResource(R.string.ai_advanced_title),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painterResource(R.drawable.ic_expand_more),
                contentDescription = null,
                modifier = Modifier.rotate(if (state.advancedExpanded) 180f else 0f),
            )
        }

        if (state.advancedExpanded) {
            OutlinedTextField(
                value = state.timeoutText,
                onValueChange = { input -> state.timeoutText = input.filter { it.isDigit() } },
                label = { Text(stringResource(R.string.ai_timeout_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.maxTokensText,
                onValueChange = { input -> state.maxTokensText = input.filter { it.isDigit() } },
                label = { Text(stringResource(R.string.ai_max_tokens_label)) },
                placeholder = { Text(stringResource(R.string.ai_blank_default_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.temperatureText,
                onValueChange = { input ->
                    state.temperatureText = input.filter { it.isDigit() || it == '.' || it == ',' }
                },
                label = { Text(stringResource(R.string.ai_temperature_label)) },
                placeholder = { Text(stringResource(R.string.ai_blank_default_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ConnectionTestSection(
    profile: AiProfile,
    apiKey: String,
    valid: Boolean,
    testState: ConnectionTestUiState,
    onTest: (AiProfile, String) -> Unit,
) {
    val context = LocalContext.current
    val askLocalNetwork = rememberLocalNetworkAsk()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(
            onClick = {
                askLocalNetwork(profile.baseUrl)
                onTest(profile, apiKey)
            },
            enabled = valid && !testState.running,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (testState.running) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp).padding(end = 8.dp),
                    strokeWidth = 2.dp,
                    color = AccentDefaults.progress,
                )
            }
            Text(stringResource(if (testState.running) R.string.ai_test_running else R.string.ai_test_connection))
        }
        when (val result = testState.result) {
            is AiConnectionTestResult.Success -> Text(
                stringResource(R.string.ai_test_success, result.elapsedMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            is AiConnectionTestResult.Failure -> Text(
                aiErrorMessage(context, result.error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            null -> Unit
        }
    }
}

@Composable
private fun ProfileEditorDialog(
    initialProfile: AiProfile,
    initialKey: String,
    isNew: Boolean,
    testState: ConnectionTestUiState,
    onTest: (AiProfile, String) -> Unit,
    onSave: (AiProfile, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val formState = rememberProfileFormState(initialProfile, initialKey)
    val draftProfile = formState.toProfile(initialProfile.id)
    val valid = draftProfile.isConfigured && AiHttpPolicy.normalizeBaseUrl(draftProfile.baseUrl) != null

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.padding(16.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(stringResource(if (isNew) R.string.ai_profile_add else R.string.ai_profile_edit)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                ProfileFormFields(state = formState)
                ConnectionTestSection(
                    profile = draftProfile,
                    apiKey = formState.apiKey,
                    valid = valid,
                    testState = testState,
                    onTest = onTest,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(draftProfile, formState.apiKey) },
                enabled = valid,
            ) {
                Text(stringResource(R.string.ai_action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun SentenceTranslationScenarioCard(
    settings: AiSettings,
    onEdit: () -> Unit,
) {
    val scenario = settings.translationScenario
    SectionCard(title = stringResource(R.string.ai_scenario_translate)) {
        Hint(stringResource(R.string.ai_scenario_translate_hint))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.ai_scenario_translate),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Hint(targetSubtitle(scenario.target, settings))
            }
            TooltipIconButton(
                icon = R.drawable.ic_edit,
                tooltip = stringResource(R.string.ai_action_edit),
                onClick = onEdit,
            )
        }
    }
}

@Composable
private fun MenuScenariosCard(
    settings: AiSettings,
    onReorder: (List<AiScenario>) -> Unit,
    onToggle: (scenarioId: String, enabled: Boolean) -> Unit,
    onEdit: (scenarioId: String) -> Unit,
    onAdd: () -> Unit,
) {
    val context = LocalContext.current
    SectionCard(title = stringResource(R.string.ai_scenarios_title)) {
        Hint(stringResource(R.string.ai_scenarios_hint))
        ReorderableColumn(
            items = settings.menuScenarios,
            key = { it.id },
            onReorder = onReorder,
        ) { scenario, handle, dragging ->
            ScenarioRow(
                title = scenarioDisplayTitle(context, scenario),
                subtitle = targetSubtitle(scenario.target, settings),
                enabled = scenario.enabled,
                handle = handle,
                dragging = dragging,
                onEdit = { onEdit(scenario.id) },
                onToggle = { onToggle(scenario.id, it) },
            )
        }
        OutlinedButton(
            onClick = onAdd,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.ai_scenario_add))
        }
    }
}

@Suppress("ModifierParameter")
@Composable
private fun ScenarioRow(
    title: String,
    subtitle: String,
    enabled: Boolean,
    handle: Modifier,
    dragging: Boolean,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    Surface(
        color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
        shape = MaterialTheme.shapes.medium,
        shadowElevation = if (dragging) 4.dp else 0.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                painterResource(R.drawable.ic_drag_handle),
                contentDescription = stringResource(R.string.dictionaries_reorder),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = handle.padding(10.dp),
            )
            Column(modifier = Modifier.weight(1f).padding(end = 4.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Hint(subtitle)
            }
            TooltipIconButton(
                icon = R.drawable.ic_edit,
                tooltip = stringResource(R.string.ai_action_edit),
                onClick = onEdit,
            )
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = AccentDefaults.switchColors(),
            )
        }
    }
}

@Composable
private fun targetSubtitle(target: AiTargetRef, settings: AiSettings): String = when (target) {
    AiTargetRef.Default -> {
        val activeName = settings.activeProfile?.let { it.name.ifBlank { it.modelId } }
        if (activeName != null) {
            stringResource(R.string.ai_target_default_named, activeName)
        } else {
            stringResource(R.string.ai_target_default)
        }
    }
    is AiTargetRef.ApiProfile -> {
        val bound = settings.profiles.firstOrNull { it.id == target.profileId }
        bound?.let { it.name.ifBlank { it.modelId } } ?: stringResource(R.string.ai_target_default)
    }
}

@Composable
internal fun WarningBanner(text: String, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_warning),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

private class AnswerLanguageItem(
    val language: TranslationLanguage,
    val name: String,
    private val searchText: String,
) {
    fun matches(query: String): Boolean = searchText.contains(query, ignoreCase = true)
}

@Composable
private fun AiAnswerLanguageDialog(
    selected: AiAnswerLanguage,
    onSelect: (AiAnswerLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var query by rememberSaveable { mutableStateOf("") }
    var customInput by rememberSaveable {
        mutableStateOf((selected as? AiAnswerLanguage.Custom)?.name.orEmpty())
    }
    val items = remember(locale) {
        val collator = Collator.getInstance(locale)
        TranslationLanguages.all.map { lang ->
            val name = lang.displayName(locale)
            val own = Locale.forLanguageTag(lang.tag).let { it.getDisplayName(it) }
            AnswerLanguageItem(lang, name, listOf(name, own, lang.englishName, lang.tag).joinToString("\n"))
        }.sortedWith { a, b -> collator.compare(a.name, b.name) }
    }
    val trimmed = query.trim()
    val matches = if (trimmed.isEmpty()) items else items.filter { it.matches(trimmed) }
    val listState = rememberLazyListState()
    LaunchedEffect(trimmed) { listState.scrollToItem(0) }

    val interfaceName = remember(locale) {
        TranslationLanguages.of(locale.toLanguageTag())?.displayName(locale)
            ?: TranslationLanguages.of(locale.language)?.displayName(locale)
            ?: locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_answer_language_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxHeight()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = customInput,
                        onValueChange = { customInput = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.ai_answer_language_custom)) },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { onSelect(AiAnswerLanguage.Custom(customInput.trim())) },
                        enabled = customInput.isNotBlank(),
                    ) {
                        Text(stringResource(R.string.action_ok))
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.translation_language_search)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                    if (trimmed.isEmpty()) {
                        item(key = "interface") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(AiAnswerLanguage.Interface) },
                            ) {
                                RadioButton(
                                    selected = selected == AiAnswerLanguage.Interface,
                                    onClick = null,
                                    colors = AccentDefaults.radioButtonColors(),
                                    modifier = Modifier.padding(12.dp),
                                )
                                Text(
                                    stringResource(R.string.ai_answer_language_interface, interfaceName),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    }
                    items(matches, key = { it.language.tag }) { item ->
                        val isSelected = selected is AiAnswerLanguage.Tag &&
                            selected.bcp47.equals(item.language.tag, ignoreCase = true)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(AiAnswerLanguage.Tag(item.language.tag)) },
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = null,
                                colors = AccentDefaults.radioButtonColors(),
                                modifier = Modifier.padding(12.dp),
                            )
                            Text(item.name, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}
