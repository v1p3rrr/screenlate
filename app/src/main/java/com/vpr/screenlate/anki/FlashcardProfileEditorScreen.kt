package com.vpr.screenlate.anki

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.AnkiAvailability
import com.vpr.screenlate.core.anki.AnkiDroid
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.anki.settings.NoteTemplate
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.ui.components.ConfirmDelete
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.formContent
import com.vpr.screenlate.ui.theme.AccentDefaults
import java.util.UUID
import kotlinx.coroutines.launch

/**
 * Full-screen editor for creating a new flashcard profile or editing one of 2+ profiles.
 */
@Composable
fun FlashcardProfileEditorScreen(
    languageCode: String,
    profileId: String?,
    kindName: String?,
    onBack: () -> Unit,
    viewModel: AnkiSettingsViewModel = hiltViewModel(),
) {
    val language = Language.of(languageCode) ?: Language.JAPANESE
    LaunchedEffect(language) {
        viewModel.show(language)
        viewModel.clearNaminoriTestState()
    }
    LifecycleResumeEffect(Unit) {
        viewModel.refreshOnResume()
        onPauseOrDispose { }
    }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val offlineMode by viewModel.offlineMode.collectAsStateWithLifecycle()
    val hasStoredToken by viewModel.hasNaminoriToken.collectAsStateWithLifecycle()
    val naminoriCorrupted by viewModel.naminoriCorrupted.collectAsStateWithLifecycle()
    val naminoriTestState by viewModel.naminoriTestState.collectAsStateWithLifecycle()
    val naminoriDecks by viewModel.naminoriDecks.collectAsStateWithLifecycle()
    val allAnkiProfiles by viewModel.allAnkiProfiles.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.refresh() }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    val existing = profileId?.let { state.languageSettings.profile(it) }
    val targetKind = existing?.kind
        ?: kindName?.let { raw -> FlashcardProfileKind.entries.firstOrNull { it.name == raw } }
        ?: FlashcardProfileKind.ANKI

    val initialProfile = remember(existing?.id, targetKind) {
        existing ?: if (targetKind == FlashcardProfileKind.NAMINORI) {
            FlashcardProfile.newNaminori()
        } else {
            FlashcardProfile(
                id = UUID.randomUUID().toString(),
                name = "",
                kind = FlashcardProfileKind.ANKI,
            )
        }
    }

    var draft by remember(initialProfile.id) { mutableStateOf(initialProfile) }
    var screenshotDefaultEdited by remember(initialProfile.id) { mutableStateOf(false) }
    var draftSavedTemplates by remember(initialProfile.id) { mutableStateOf(state.languageSettings.savedTemplates) }
    var tokenInput by remember(initialProfile.id) { mutableStateOf("") }
    var draftFields by remember(initialProfile.id) { mutableStateOf(state.fieldsFor(initialProfile)) }
    var confirmingDiscard by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(state.fieldsByModel, draft.modelId) {
        val modelId = draft.modelId
        if (modelId != null) {
            val loaded = state.fieldsByModel[modelId] ?: viewModel.loadModelFields(modelId)
            if (loaded.isNotEmpty()) draftFields = loaded
        } else {
            draftFields = emptyList()
        }
    }

    val savedScreenshotDefault = existing?.screenshotByDefault ?: initialProfile.screenshotByDefault
    fun preserveScreenshotDefault(): Boolean {
        val disabledNaminoriScreenshot = draft.kind == FlashcardProfileKind.NAMINORI &&
            initialProfile.naminori.includeScreenshot && !draft.naminori.includeScreenshot
        return !screenshotDefaultEdited && !disabledNaminoriScreenshot
    }
    // An open editor follows the saved default until the user edits this field in the draft.
    fun readDraft(): FlashcardProfile {
        return if (existing != null && preserveScreenshotDefault() &&
            draft.screenshotByDefault != savedScreenshotDefault
        ) {
            draft.copy(screenshotByDefault = savedScreenshotDefault)
        } else {
            draft
        }
    }
    val effectiveDraft = readDraft()
    val dirty = effectiveDraft != initialProfile.copy(screenshotByDefault = savedScreenshotDefault) ||
        tokenInput.isNotBlank()
    val canSave = !saving && if (draft.kind == FlashcardProfileKind.NAMINORI) {
        draft.naminori.wordTemplate.isNotBlank() && draft.naminori.readingTemplate.isNotBlank()
    } else {
        state.availability == AnkiAvailability.READY || existing != null
    }
    fun saveAndClose() {
        if (saving) return
        val candidateToken = if (draft.kind == FlashcardProfileKind.NAMINORI && tokenInput.isNotBlank()) {
            tokenInput.trim()
        } else {
            null
        }
        saving = true
        if (viewModel.saveProfile(
                language = language,
                profile = readDraft(),
                updatedSavedTemplates = draftSavedTemplates,
                naminoriTokenInput = candidateToken,
                preserveScreenshotDefault = preserveScreenshotDefault(),
            )
        ) {
            onBack()
        } else {
            saving = false
        }
    }
    fun handleBack() {
        if (dirty) confirmingDiscard = true else onBack()
    }
    BackHandler(enabled = dirty) { confirmingDiscard = true }

    val screenTitle = when {
        existing != null -> stringResource(R.string.flashcards_editor_edit_title)
        targetKind == FlashcardProfileKind.NAMINORI -> stringResource(R.string.flashcards_editor_new_naminori_title)
        else -> stringResource(R.string.flashcards_editor_new_anki_title)
    }

    SettingsScaffold(
        title = screenTitle,
        onBack = ::handleBack,
        actions = {
            TextButton(onClick = ::saveAndClose, enabled = canSave) {
                Text(stringResource(R.string.ai_action_save), maxLines = 1)
            }
            if (existing != null) {
                TooltipIconButton(
                    icon = R.drawable.ic_delete,
                    tooltip = stringResource(R.string.action_delete),
                    onClick = { confirmingDelete = true },
                )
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
            if (draft.kind == FlashcardProfileKind.NAMINORI) {
                NaminoriProfileEditorContent(
                    profile = effectiveDraft,
                    offlineMode = offlineMode,
                    corrupted = naminoriCorrupted,
                    hasStoredToken = hasStoredToken,
                    tokenInput = tokenInput,
                    onTokenInputChange = { tokenInput = it },
                    testState = naminoriTestState,
                    decks = naminoriDecks,
                    textMarkers = state.textMarkers,
                    dictionaryMarkers = state.dictionaryMarkers,
                    status = existing?.let { state.profileStatuses[it.id] },
                    showProfileName = true,
                    onTestAndLoadDecks = {
                        viewModel.testAndLoadNaminori(
                            tokenInput = tokenInput,
                            persistOnSuccess = false,
                        )
                    },
                    onUpdateProfile = { transform ->
                        val currentDraft = readDraft()
                        val updated = transform(currentDraft)
                        if (updated.screenshotByDefault != currentDraft.screenshotByDefault) {
                            screenshotDefaultEdited = updated.screenshotByDefault != savedScreenshotDefault
                        }
                        draft = updated
                    },
                )
            } else {
                when (state.availability) {
                    AnkiAvailability.NOT_INSTALLED, AnkiAvailability.NO_PERMISSION -> {
                        AnkiUnavailableNoticeCard(
                            availability = state.availability,
                            isJapanese = language == Language.JAPANESE,
                            onGrantPermission = { permission.launch(AnkiDroid.PERMISSION) },
                        )
                    }
                    AnkiAvailability.READY, null -> {
                        val crossProfiles = remember(allAnkiProfiles, draft.id) {
                            allAnkiProfiles.filter { it.profile.id != draft.id }
                        }
                        val matchingModels = remember(allAnkiProfiles, draft.id, draft.modelId, draft.modelName) {
                            viewModel.matchingModelProfiles(draft.modelId, draft.modelName, draft.id)
                        }
                        AnkiProfileEditors(language, "${draft.id}_${draft.modelId}") {
                            AnkiProfileEditorContent(
                                language = language,
                                profile = effectiveDraft,
                                fieldNames = draftFields,
                                decks = state.decks,
                                models = state.models,
                                markers = state.markers,
                                dictionaryMarkers = state.dictionaryMarkers,
                                status = existing?.let { state.profileStatuses[it.id] },
                                showProfileName = true,
                                crossLanguageProfiles = crossProfiles,
                                showPrefillOption = existing == null,
                                matchingModelProfiles = matchingModels,
                                onNameChange = { name -> draft = draft.copy(name = name) },
                                onPrefillFrom = { source ->
                                    scope.launch {
                                        val filled = viewModel.prefillProfileFrom(language, source, draft)
                                        draft = filled
                                        filled.modelId?.let { draftFields = viewModel.loadModelFields(it) }
                                    }
                                },
                                onCopyTemplatesFrom = { source ->
                                    draft = viewModel.copyTemplatesFrom(draft, source, draftFields)
                                },
                                onUpdateFieldList = {
                                    scope.launch {
                                        val modelId = draft.modelId ?: return@launch
                                        val fields = viewModel.loadModelFields(modelId)
                                        if (fields.isEmpty()) return@launch
                                        val suggested = FieldTemplate.guess(draft.modelName.orEmpty(), fields, language)
                                        draftFields = fields
                                        draft = draft.copy(
                                            fields = fields.associateWith { draft.fields[it] ?: suggested[it].orEmpty() },
                                            overwriteModes = draft.overwriteModes.filterKeys { it in fields },
                                        )
                                    }
                                },
                                onSelectDeck = { deck -> draft = draft.copy(deckId = deck.id, deckName = deck.name) },
                                onClearDeck = { draft = draft.copy(deckId = null, deckName = null) },
                                onSelectModel = { model ->
                                    scope.launch {
                                        val fields = viewModel.loadModelFields(model.id)
                                        if (fields.isEmpty()) return@launch
                                        val saved = draft.modelName
                                            ?.let { draftSavedTemplates + (it to NoteTemplate(draft.fields, draft.overwriteModes)) }
                                            ?: draftSavedTemplates
                                        val restored = saved[model.name]
                                        val suggested = FieldTemplate.guess(model.name, fields, language)
                                        draftSavedTemplates = saved - model.name
                                        draftFields = fields
                                        draft = draft.copy(
                                            modelId = model.id,
                                            modelName = model.name,
                                            fields = fields.associateWith { restored?.fields?.get(it) ?: suggested[it].orEmpty() },
                                            overwriteModes = restored?.overwriteModes.orEmpty(),
                                        )
                                    }
                                },
                                onClearModel = {
                                    draft.modelName?.let {
                                        draftSavedTemplates = draftSavedTemplates + (it to NoteTemplate(draft.fields, draft.overwriteModes))
                                    }
                                    draftFields = emptyList()
                                    draft = draft.copy(
                                        modelId = null,
                                        modelName = null,
                                        fields = emptyMap(),
                                        overwriteModes = emptyMap(),
                                    )
                                },
                                onSuggestTemplates = {
                                    draft = draft.copy(
                                        fields = FieldTemplate.guess(draft.modelName.orEmpty(), draftFields, language),
                                    )
                                },
                                onSuggestEmptyTemplates = {
                                    val suggested = FieldTemplate.guess(draft.modelName.orEmpty(), draftFields, language)
                                    draft = draft.copy(
                                        fields = draftFields.associateWith { field ->
                                            draft.fields[field]?.takeIf { it.isNotBlank() } ?: suggested[field].orEmpty()
                                        },
                                    )
                                },
                                onSetFieldTemplate = { f, t -> draft = draft.copy(fields = draft.fields + (f to t)) },
                                onSetOverwriteMode = { f, m -> draft = draft.copy(overwriteModes = draft.overwriteModes + (f to m)) },
                                onSetTags = { t -> draft = draft.copy(tags = t) },
                                onSetScreenshotByDefault = { enabled ->
                                    screenshotDefaultEdited = enabled != savedScreenshotDefault
                                    draft = draft.copy(screenshotByDefault = enabled)
                                },
                                onSetDuplicateCheck = { d -> draft = draft.copy(duplicateCheck = d) },
                                onSetDuplicateScope = { s -> draft = draft.copy(duplicateScope = s) },
                                onSetDuplicateAllModels = { a -> draft = draft.copy(duplicateAllModels = a) },
                                onSetDuplicateBehavior = { b -> draft = draft.copy(duplicateBehavior = b) },
                                onSetDuplicateScopeDeckOnly = { o -> draft = draft.copy(duplicateScopeDeckOnly = o) },
                                onSetPronunciationColors = { c -> draft = draft.copy(pronunciationColorsInAnki = c) },
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = ::handleBack,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.action_cancel), textAlign = TextAlign.Center)
                }
                Button(
                    onClick = ::saveAndClose,
                    enabled = canSave,
                    modifier = Modifier.weight(1f),
                    colors = AccentDefaults.buttonColors(),
                ) {
                    Text(stringResource(R.string.ai_action_save), textAlign = TextAlign.Center)
                }
            }
        }
    }

    if (confirmingDiscard) {
        AlertDialog(
            onDismissRequest = { confirmingDiscard = false },
            title = { Text(stringResource(R.string.flashcards_discard_title)) },
            text = { Text(stringResource(R.string.flashcards_discard_text)) },
            confirmButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { confirmingDiscard = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    TextButton(onClick = {
                        confirmingDiscard = false
                        onBack()
                    }) {
                        Text(stringResource(R.string.flashcards_discard_confirm))
                    }
                    if (canSave) {
                        TextButton(onClick = {
                            confirmingDiscard = false
                            saveAndClose()
                        }) {
                            Text(stringResource(R.string.ai_action_save))
                        }
                    }
                }
            },
        )
    }

    if (confirmingDelete && existing != null) {
        ConfirmDelete(
            title = stringResource(R.string.flashcards_delete_title),
            text = stringResource(R.string.flashcards_delete_text, existing.displayName()),
            onDelete = {
                confirmingDelete = false
                viewModel.deleteProfile(existing.id)
                onBack()
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}
