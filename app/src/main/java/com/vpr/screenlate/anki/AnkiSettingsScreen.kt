package com.vpr.screenlate.anki

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.AnkiAvailability
import com.vpr.screenlate.core.anki.AnkiCheck
import com.vpr.screenlate.core.anki.AnkiDroid
import com.vpr.screenlate.core.anki.AnkiProblem
import com.vpr.screenlate.core.anki.AnkiStatus
import com.vpr.screenlate.core.anki.CheckOutcome
import com.vpr.screenlate.core.anki.message
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.languages.LanguageCard
import com.vpr.screenlate.settings.SectionResetButton
import com.vpr.screenlate.settings.SettingsSection
import com.vpr.screenlate.settings.openUrl
import com.vpr.screenlate.ui.components.BackButton
import com.vpr.screenlate.ui.components.ConfirmDelete
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.NavigationRow
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.components.SwitchRow
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.formContent
import com.vpr.screenlate.ui.components.listSeparator
import com.vpr.screenlate.ui.components.pending
import com.vpr.screenlate.ui.theme.AccentDefaults

private const val ANKI_PLAY_URL = "https://play.google.com/store/apps/details?id=com.ichi2.anki"
private const val ANKI_FDROID_URL = "https://f-droid.org/packages/com.ichi2.anki/"
private const val ANKI_GITHUB_URL = "https://github.com/ankidroid/Anki-Android/releases"

/** Flashcards (AnkiDroid and optional Naminori on Japanese): profiles, fields, and shared export options. */
@Composable
fun AnkiSettingsScreen(
    onBack: () -> Unit,
    initialProfileId: String? = null,
    onOpenAiSettings: () -> Unit = {},
    onEditProfile: (Language, String) -> Unit = { _, _ -> },
    onAddProfile: (Language, FlashcardProfileKind) -> Unit = { _, _ -> },
    viewModel: AnkiSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val profiles by viewModel.shown.profiles.collectAsStateWithLifecycle()
    val shown by viewModel.shown.language.collectAsStateWithLifecycle()
    val offlineMode by viewModel.offlineMode.collectAsStateWithLifecycle()
    val hasStoredToken by viewModel.hasNaminoriToken.collectAsStateWithLifecycle()
    val naminoriCorrupted by viewModel.naminoriCorrupted.collectAsStateWithLifecycle()
    val naminoriTestState by viewModel.naminoriTestState.collectAsStateWithLifecycle()
    val naminoriDecks by viewModel.naminoriDecks.collectAsStateWithLifecycle()
    val allAnkiProfiles by viewModel.allAnkiProfiles.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.refresh() }
    val focusManager = LocalFocusManager.current

    var consumedDeepLink by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(initialProfileId, state.languageSettings) {
        if (!consumedDeepLink && initialProfileId != null && state.languageSettings.profiles.size >= 2) {
            if (state.languageSettings.profile(initialProfileId) != null) {
                consumedDeepLink = true
                onEditProfile(state.language, initialProfileId)
            }
        }
    }

    LifecycleResumeEffect(Unit) {
        viewModel.refreshOnResume()
        onPauseOrDispose { }
    }

    var choosingAddKind by remember { mutableStateOf(false) }
    var deletingProfile by remember { mutableStateOf<FlashcardProfile?>(null) }

    fun handleAddProfileClick() {
        if (state.language == Language.JAPANESE && !state.languageSettings.hasNaminori()) {
            choosingAddKind = true
        } else {
            onAddProfile(state.language, FlashcardProfileKind.ANKI)
        }
    }

    SettingsScaffold(
        title = stringResource(R.string.anki_title),
        onBack = onBack,
        actions = {
            AnkiHelpButton()
            SectionResetButton(SettingsSection.ANKI, shown, profiles.several, onReset = viewModel::resetSettings)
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
            if (profiles.several) {
                LanguageCard(
                    profiles = profiles,
                    shown = shown,
                    onShow = { language ->
                        focusManager.clearFocus()
                        viewModel.show(language)
                    },
                    hint = stringResource(R.string.anki_languages_hint),
                )
            }

            val check by viewModel.check.collectAsStateWithLifecycle()
            val langSettings = state.languageSettings
            val isJapanese = state.language == Language.JAPANESE
            val hasOnlyNaminori = langSettings.profiles.size == 1 &&
                langSettings.profiles.single().kind == FlashcardProfileKind.NAMINORI

            // Show AnkiDroid guidance whenever unavailable or when Anki profiles/empty state are shown (never blocking Naminori).
            if (!hasOnlyNaminori || state.availability != AnkiAvailability.READY) {
                AnkiConnectionCard(
                    availability = state.availability,
                    isJapanese = isJapanese,
                    check = check,
                    showCheckButton = !hasOnlyNaminori && (langSettings.profiles.any { it.kind == FlashcardProfileKind.ANKI } || langSettings.profiles.isEmpty()),
                    onCheck = viewModel::checkConnection,
                    onGrant = { permission.launch(AnkiDroid.PERMISSION) },
                )
            }

            when {
                langSettings.profiles.size >= 2 -> {
                    ProfilesCard(
                        profiles = langSettings.profiles,
                        activeProfileId = langSettings.activeProfile?.id,
                        profileStatuses = state.profileStatuses,
                        canAddAnki = state.availability == AnkiAvailability.READY,
                        canAddNaminori = isJapanese && !langSettings.hasNaminori(),
                        onSelectActive = viewModel::setActiveProfile,
                        onEdit = { profile -> onEditProfile(state.language, profile.id) },
                        onDelete = { profile -> deletingProfile = profile },
                        onAdd = ::handleAddProfileClick,
                    )
                }

                langSettings.profiles.isEmpty() && isJapanese -> {
                    JapaneseStarterCard(
                        ankiReady = state.availability == AnkiAvailability.READY,
                        onStartAnki = viewModel::startStarterAnkiProfile,
                        onStartNaminori = viewModel::startStarterNaminoriProfile,
                    )
                }

                else -> {
                    val single = langSettings.profiles.firstOrNull()
                    if (single?.kind == FlashcardProfileKind.NAMINORI) {
                        OutlinedButton(
                            onClick = ::handleAddProfileClick,
                            enabled = state.availability == AnkiAvailability.READY,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.flashcards_add_profile), textAlign = TextAlign.Center)
                        }
                        var tokenInput by remember(single.id) { mutableStateOf("") }
                        NaminoriProfileEditorContent(
                            profile = single,
                            offlineMode = offlineMode,
                            corrupted = naminoriCorrupted,
                            hasStoredToken = hasStoredToken,
                            tokenInput = tokenInput,
                            onTokenInputChange = { tokenInput = it },
                            testState = naminoriTestState,
                            decks = naminoriDecks,
                            textMarkers = state.textMarkers,
                            dictionaryMarkers = state.dictionaryMarkers,
                            status = state.profileStatuses[single.id],
                            showProfileName = true,
                            onTestAndLoadDecks = { viewModel.testAndLoadNaminori(tokenInput) { tokenInput = "" } },
                            onUpdateProfile = { transform ->
                                viewModel.updateInlineProfile(single.id, transform)
                            },
                        )
                        if (tokenInput.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    if (viewModel.saveNaminoriTokenIfValid(tokenInput)) {
                                        tokenInput = ""
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.naminori_save_token), textAlign = TextAlign.Center)
                            }
                        }
                        OutlinedButton(
                            onClick = { deletingProfile = single },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.flashcards_delete_profile), textAlign = TextAlign.Center)
                        }
                    } else {
                        // 0 profiles on non-Japanese OR 1 Anki profile on any language: inline Anki editor.
                        val profile = single ?: FlashcardProfile(
                            id = LanguageFlashcardSettings.DEFAULT_PROFILE_ID,
                            name = "",
                            kind = FlashcardProfileKind.ANKI,
                        )
                        when (state.availability) {
                            AnkiAvailability.NOT_INSTALLED, AnkiAvailability.NO_PERMISSION -> {
                                if (single != null) {
                                    SingleProfileActionRow(
                                        canAdd = isJapanese,
                                        addLabel = stringResource(R.string.flashcards_add_profile),
                                        onAdd = ::handleAddProfileClick,
                                        onDelete = { deletingProfile = single },
                                    )
                                }
                            }
                            AnkiAvailability.READY -> {
                                val crossProfiles = remember(allAnkiProfiles, profile.id) {
                                    allAnkiProfiles.filter { it.profile.id != profile.id }
                                }
                                val matchingModels = remember(allAnkiProfiles, profile.id, profile.modelId, profile.modelName) {
                                    viewModel.matchingModelProfiles(profile.modelId, profile.modelName, profile.id)
                                }
                                Column(
                                    modifier = Modifier.pending(state.refreshing),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = ::handleAddProfileClick,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(stringResource(R.string.flashcards_add_profile), textAlign = TextAlign.Center)
                                    }
                                    AnkiProfileEditors(state.language, "${profile.id}_${profile.modelId}") {
                                        AnkiProfileEditorContent(
                                            language = state.language,
                                            profile = profile,
                                            fieldNames = state.fieldsFor(profile),
                                            decks = state.decks,
                                            models = state.models,
                                            markers = state.markers,
                                            dictionaryMarkers = state.dictionaryMarkers,
                                            status = single?.let { state.profileStatuses[it.id] },
                                            showProfileName = single != null,
                                            crossLanguageProfiles = crossProfiles,
                                            showPrefillOption = !profile.configured,
                                            matchingModelProfiles = matchingModels,
                                            onNameChange = { name ->
                                                viewModel.updateInlineProfile(single?.id) { it.copy(name = name) }
                                            },
                                            onPrefillFrom = { source ->
                                                viewModel.applyInlinePrefill(single?.id, source)
                                            },
                                            onCopyTemplatesFrom = { source ->
                                                viewModel.applyInlineCopyTemplates(single?.id, source)
                                            },
                                            onUpdateFieldList = { viewModel.updateInlineFieldList(single?.id) },
                                            onSelectDeck = { deck -> viewModel.selectInlineDeck(single?.id, deck) },
                                            onClearDeck = { viewModel.clearInlineDeck(single?.id) },
                                            onSelectModel = { model -> viewModel.selectInlineModel(single?.id, model) },
                                            onClearModel = { viewModel.clearInlineModel(single?.id) },
                                            onSuggestTemplates = {
                                                val fields = state.fieldsFor(profile)
                                                viewModel.updateInlineProfile(single?.id) { p ->
                                                    p.copy(fields = FieldTemplate.guess(p.modelName.orEmpty(), fields, state.language))
                                                }
                                            },
                                            onSuggestEmptyTemplates = {
                                                val fields = state.fieldsFor(profile)
                                                viewModel.updateInlineProfile(single?.id) { p ->
                                                    val suggested = FieldTemplate.guess(p.modelName.orEmpty(), fields, state.language)
                                                    p.copy(
                                                        fields = fields.associateWith { f ->
                                                            p.fields[f]?.takeIf { it.isNotBlank() } ?: suggested[f].orEmpty()
                                                        },
                                                    )
                                                }
                                            },
                                            onSetFieldTemplate = { f, t ->
                                                viewModel.updateInlineProfile(single?.id) { p -> p.copy(fields = p.fields + (f to t)) }
                                            },
                                            onSetOverwriteMode = { f, m ->
                                                viewModel.updateInlineProfile(single?.id) { p ->
                                                    p.copy(overwriteModes = p.overwriteModes + (f to m))
                                                }
                                            },
                                            onSetTags = { tags ->
                                                viewModel.updateInlineProfile(single?.id) { it.copy(tags = tags) }
                                            },
                                            onSetScreenshotByDefault = { enabled ->
                                                viewModel.updateInlineProfile(single?.id) { it.copy(screenshotByDefault = enabled) }
                                            },
                                            onSetDuplicateCheck = { enabled ->
                                                viewModel.updateInlineProfile(single?.id) { it.copy(duplicateCheck = enabled) }
                                            },
                                            onSetDuplicateScope = { scope ->
                                                viewModel.updateInlineProfile(single?.id) { it.copy(duplicateScope = scope) }
                                            },
                                            onSetDuplicateAllModels = { allModels ->
                                                viewModel.updateInlineProfile(single?.id) { it.copy(duplicateAllModels = allModels) }
                                            },
                                            onSetDuplicateBehavior = { behavior ->
                                                viewModel.updateInlineProfile(single?.id) { it.copy(duplicateBehavior = behavior) }
                                            },
                                            onSetDuplicateScopeDeckOnly = { deckOnly ->
                                                viewModel.updateInlineProfile(single?.id) { it.copy(duplicateScopeDeckOnly = deckOnly) }
                                            },
                                            onSetPronunciationColors = { colors ->
                                                viewModel.updateInlineProfile(single?.id) { it.copy(pronunciationColorsInAnki = colors) }
                                            },
                                        )
                                    }
                                    if (single != null) {
                                        OutlinedButton(
                                            onClick = { deletingProfile = single },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(stringResource(R.string.flashcards_delete_profile), textAlign = TextAlign.Center)
                                        }
                                    }
                                }
                            }
                            null -> CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                                color = AccentDefaults.progress,
                            )
                        }
                    }
                }
            }

            SharedFlashcardSettingsCard(
                activeProfile = langSettings.activeProfile,
                viewModel = viewModel,
                onOpenAiSettings = onOpenAiSettings,
            )

            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }

    if (choosingAddKind) {
        AddProfileKindDialog(
            ankiReady = state.availability == AnkiAvailability.READY,
            onSelectAnki = {
                choosingAddKind = false
                onAddProfile(state.language, FlashcardProfileKind.ANKI)
            },
            onSelectNaminori = {
                choosingAddKind = false
                onAddProfile(state.language, FlashcardProfileKind.NAMINORI)
            },
            onDismiss = { choosingAddKind = false },
        )
    }

    deletingProfile?.let { profile ->
        ConfirmDelete(
            title = stringResource(R.string.flashcards_delete_title),
            text = stringResource(R.string.flashcards_delete_text, profile.displayName()),
            onDelete = {
                viewModel.deleteProfile(profile.id)
                deletingProfile = null
            },
            onDismiss = { deletingProfile = null },
        )
    }
}

@Composable
internal fun AnkiUnavailableNoticeCard(
    availability: AnkiAvailability?,
    isJapanese: Boolean,
    onGrantPermission: () -> Unit,
) {
    val context = LocalContext.current
    SectionCard(title = stringResource(R.string.anki_connection)) {
        when (availability) {
            AnkiAvailability.NOT_INSTALLED -> {
                Text(stringResource(R.string.anki_not_installed))
                if (isJapanese) {
                    Hint(stringResource(R.string.naminori_works_without_ankidroid))
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = { openUrl(context, ANKI_PLAY_URL) }) {
                        Text(stringResource(R.string.ankidroid_link_play))
                    }
                    TextButton(onClick = { openUrl(context, ANKI_FDROID_URL) }) {
                        Text(stringResource(R.string.ankidroid_link_fdroid))
                    }
                    TextButton(onClick = { openUrl(context, ANKI_GITHUB_URL) }) {
                        Text(stringResource(R.string.ankidroid_link_github))
                    }
                }
            }
            AnkiAvailability.NO_PERMISSION -> {
                Text(stringResource(R.string.anki_permission_explanation))
                if (isJapanese) {
                    Hint(stringResource(R.string.naminori_works_without_ankidroid))
                }
                Button(
                    onClick = onGrantPermission,
                    modifier = Modifier.fillMaxWidth(),
                    colors = AccentDefaults.buttonColors(),
                ) {
                    Text(stringResource(R.string.anki_grant_permission), textAlign = TextAlign.Center)
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun AnkiConnectionCard(
    availability: AnkiAvailability?,
    isJapanese: Boolean,
    check: ConnectionCheck,
    showCheckButton: Boolean,
    onCheck: () -> Unit,
    onGrant: () -> Unit,
) {
    val context = LocalContext.current
    SectionCard(title = stringResource(R.string.anki_connection)) {
        when (availability) {
            AnkiAvailability.NOT_INSTALLED -> {
                Text(stringResource(R.string.anki_not_installed))
                if (isJapanese) {
                    Hint(stringResource(R.string.naminori_works_without_ankidroid))
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = { openUrl(context, ANKI_PLAY_URL) }) {
                        Text(stringResource(R.string.ankidroid_link_play))
                    }
                    TextButton(onClick = { openUrl(context, ANKI_FDROID_URL) }) {
                        Text(stringResource(R.string.ankidroid_link_fdroid))
                    }
                    TextButton(onClick = { openUrl(context, ANKI_GITHUB_URL) }) {
                        Text(stringResource(R.string.ankidroid_link_github))
                    }
                }
            }
            AnkiAvailability.NO_PERMISSION -> {
                Text(stringResource(R.string.anki_permission_explanation))
                if (isJapanese) {
                    Hint(stringResource(R.string.naminori_works_without_ankidroid))
                }
                Button(
                    onClick = onGrant,
                    modifier = Modifier.fillMaxWidth(),
                    colors = AccentDefaults.buttonColors(),
                ) {
                    Text(stringResource(R.string.anki_grant_permission), textAlign = TextAlign.Center)
                }
            }
            AnkiAvailability.READY, null -> Unit
        }
        if (showCheckButton) {
            OutlinedButton(onClick = onCheck, enabled = !check.running, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(if (check.running) R.string.anki_checking else R.string.anki_check),
                    textAlign = TextAlign.Center,
                )
            }
            check.result?.let { CheckList(it, Modifier.pending(check.running)) }
        }
    }
}

@Composable
private fun JapaneseStarterCard(
    ankiReady: Boolean,
    onStartAnki: () -> Unit,
    onStartNaminori: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.flashcards_starter_title)) {
        Hint(stringResource(R.string.flashcards_starter_hint))
        Button(
            onClick = onStartAnki,
            enabled = ankiReady,
            modifier = Modifier.fillMaxWidth(),
            colors = AccentDefaults.buttonColors(),
        ) {
            Text(stringResource(R.string.flashcards_starter_anki), textAlign = TextAlign.Center)
        }
        HorizontalDivider()
        Hint(stringResource(R.string.naminori_overview_short))
        OutlinedButton(
            onClick = onStartNaminori,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.flashcards_starter_naminori), textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun ProfilesCard(
    profiles: List<FlashcardProfile>,
    activeProfileId: String?,
    profileStatuses: Map<String, AnkiStatus>,
    canAddAnki: Boolean,
    canAddNaminori: Boolean,
    onSelectActive: (String) -> Unit,
    onEdit: (FlashcardProfile) -> Unit,
    onDelete: (FlashcardProfile) -> Unit,
    onAdd: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.flashcards_profiles_title)) {
        Hint(stringResource(R.string.flashcards_profiles_hint))
        profiles.forEachIndexed { index, profile ->
            if (index > 0) HorizontalDivider()
            val selected = profile.id == activeProfileId
            val status = profileStatuses[profile.id]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectActive(profile.id) }
                    .padding(vertical = 4.dp),
            ) {
                RadioButton(
                    selected = selected,
                    onClick = { onSelectActive(profile.id) },
                    colors = AccentDefaults.radioButtonColors(),
                )
                Column(modifier = Modifier.weight(1f).padding(end = 4.dp)) {
                    Text(
                        profile.displayName(),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = when (profile.kind) {
                        FlashcardProfileKind.ANKI -> {
                            val parts = listOfNotNull(
                                stringResource(R.string.anki_connection),
                                profile.deckName,
                                profile.modelName,
                            )
                            parts.joinToString(" · ")
                        }
                        FlashcardProfileKind.NAMINORI -> {
                            val deckLabel = profile.naminori.deckName ?: stringResource(R.string.naminori_default_deck)
                            "${stringResource(R.string.naminori_name)} · $deckLabel"
                        }
                    }
                    Hint(subtitle)
                    if (status is AnkiStatus.Broken) {
                        Text(
                            stringResource(status.problem.message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                TooltipIconButton(
                    icon = R.drawable.ic_edit,
                    tooltip = stringResource(R.string.ai_action_edit),
                    onClick = { onEdit(profile) },
                )
                TooltipIconButton(
                    icon = R.drawable.ic_delete,
                    tooltip = stringResource(R.string.action_delete),
                    onClick = { onDelete(profile) },
                )
            }
        }
        OutlinedButton(
            onClick = onAdd,
            enabled = canAddAnki || canAddNaminori,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.flashcards_add_profile), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SingleProfileActionRow(
    canAdd: Boolean,
    addLabel: String,
    onAdd: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = onAdd,
            enabled = canAdd,
            modifier = Modifier.weight(1f),
        ) {
            Text(addLabel, textAlign = TextAlign.Center)
        }
        OutlinedButton(
            onClick = onDelete,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.flashcards_delete_profile), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun AddProfileKindDialog(
    ankiReady: Boolean,
    onSelectAnki: () -> Unit,
    onSelectNaminori: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.flashcards_add_profile)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = onSelectAnki,
                    enabled = ankiReady,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.anki_connection), textAlign = TextAlign.Center)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = onSelectNaminori,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.naminori_name), textAlign = TextAlign.Center)
                    }
                    Hint(stringResource(R.string.naminori_overview_short))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun SharedFlashcardSettingsCard(
    activeProfile: FlashcardProfile?,
    viewModel: AnkiSettingsViewModel,
    onOpenAiSettings: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.flashcards_shared_title)) {
        val rememberCropArea by viewModel.rememberCropArea.collectAsStateWithLifecycle()
        rememberCropArea?.let { on ->
            SwitchRow(
                label = stringResource(R.string.anki_remember_crop_area),
                checked = on,
                onChange = viewModel::setRememberCropArea,
                hint = stringResource(R.string.anki_remember_crop_area_hint),
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasSentenceAudio = activeProfile?.usesMarker(FieldTemplate.SENTENCE_AUDIO) == true
            val defaultAudioEditor by viewModel.defaultAudioEditor.collectAsStateWithLifecycle()
            SwitchRow(
                label = stringResource(R.string.sentence_audio_default_editor),
                checked = defaultAudioEditor,
                onChange = viewModel::setDefaultAudioEditor,
                hint = stringResource(
                    if (hasSentenceAudio) R.string.sentence_audio_default_editor_hint else R.string.sentence_guide_missing_field,
                ),
                enabled = hasSentenceAudio,
            )
        }
        val translation by viewModel.translationInNotes.collectAsStateWithLifecycle()
        val aiConfigured by viewModel.aiConfigured.collectAsStateWithLifecycle()
        translation?.let { on ->
            SwitchRow(
                label = stringResource(R.string.translation_anki),
                checked = on,
                onChange = viewModel::setTranslationInNotes,
                hint = stringResource(R.string.translation_anki_hint),
            )
            if (aiConfigured) {
                NavigationRow(
                    label = stringResource(R.string.ai_title),
                    summary = stringResource(R.string.anki_ai_settings_hint),
                    onClick = onOpenAiSettings,
                )
            }
        }
    }
}

@Composable
private fun CheckList(check: AnkiCheck, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CheckRow(
            check.installed,
            stringResource(if (check.installed == CheckOutcome.PASSED) R.string.anki_check_installed else R.string.anki_check_not_installed),
        )
        when (check.access) {
            CheckOutcome.PASSED -> CheckRow(check.access, stringResource(R.string.anki_check_access))
            CheckOutcome.FAILED -> CheckRow(
                check.access,
                stringResource(R.string.anki_check_no_access),
                stringResource(R.string.anki_check_fix_access),
            )
            else -> CheckRow(check.access, notChecked(R.string.anki_check_access_item))
        }
        val deck = check.deckName.orEmpty()
        when (check.deck) {
            CheckOutcome.PASSED -> CheckRow(check.deck, stringResource(R.string.anki_check_deck_found, deck))
            CheckOutcome.FAILED -> CheckRow(
                check.deck,
                stringResource(R.string.anki_check_deck_missing, deck),
                stringResource(R.string.anki_problem_fix_deck),
            )
            CheckOutcome.NOT_CHOSEN -> CheckRow(
                check.deck,
                stringResource(R.string.anki_check_deck_not_chosen),
                stringResource(R.string.anki_check_fix_choose),
            )
            CheckOutcome.NO_ANSWER -> CheckRow(check.deck, noAnswer(R.string.anki_deck), stringResource(R.string.anki_check_fix_no_answer))
            CheckOutcome.NOT_CHECKED -> CheckRow(check.deck, notChecked(R.string.anki_deck))
        }
        val model = check.modelName.orEmpty()
        when (check.model) {
            CheckOutcome.PASSED -> CheckRow(check.model, stringResource(R.string.anki_check_model_found, model))
            CheckOutcome.FAILED -> CheckRow(
                check.model,
                stringResource(R.string.anki_check_model_missing, model),
                stringResource(R.string.anki_problem_fix_model),
            )
            CheckOutcome.NOT_CHOSEN -> CheckRow(
                check.model,
                stringResource(R.string.anki_check_model_not_chosen),
                stringResource(R.string.anki_check_fix_choose),
            )
            CheckOutcome.NO_ANSWER -> CheckRow(check.model, noAnswer(R.string.anki_model), stringResource(R.string.anki_check_fix_no_answer))
            CheckOutcome.NOT_CHECKED -> CheckRow(check.model, notChecked(R.string.anki_model))
        }
        when (check.fields) {
            CheckOutcome.PASSED -> CheckRow(check.fields, stringResource(R.string.anki_check_fields_match))
            CheckOutcome.FAILED -> CheckRow(
                check.fields,
                stringResource(R.string.anki_check_fields_differ),
                *listOfNotNull(
                    check.missingFields.takeIf { it.isNotEmpty() }
                        ?.let { stringResource(R.string.anki_check_fields_missing, it.joinToString(listSeparator())) },
                    check.newFields.takeIf { it.isNotEmpty() }
                        ?.let { stringResource(R.string.anki_check_fields_new, it.joinToString(listSeparator())) },
                    stringResource(R.string.anki_check_fix_fields),
                ).toTypedArray(),
            )
            else -> CheckRow(check.fields, notChecked(R.string.anki_fields))
        }
    }
}

@Composable
private fun notChecked(item: Int) = stringResource(R.string.anki_check_not_checked, stringResource(item))

@Composable
private fun noAnswer(item: Int) = stringResource(R.string.anki_check_no_answer, stringResource(item))

@Composable
private fun CheckRow(outcome: CheckOutcome, text: String, vararg hints: String) {
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val (icon, tint) = when (outcome) {
            CheckOutcome.PASSED -> R.drawable.ic_check to MaterialTheme.colorScheme.primary
            CheckOutcome.FAILED, CheckOutcome.NOT_CHOSEN, CheckOutcome.NO_ANSWER -> R.drawable.ic_close to MaterialTheme.colorScheme.error
            CheckOutcome.NOT_CHECKED -> R.drawable.ic_remove to MaterialTheme.colorScheme.onSurfaceVariant
        }
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            hints.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
