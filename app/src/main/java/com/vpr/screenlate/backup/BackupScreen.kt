package com.vpr.screenlate.backup

import android.net.Uri

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.listSeparator
import com.vpr.screenlate.ui.theme.AccentDefaults
import com.vpr.screenlate.ui.theme.LocalEInk
import com.vpr.screenlate.yomitan.CollectionImportViewModel
import com.vpr.screenlate.yomitan.CollectionState
import com.vpr.screenlate.yomitan.SettingsImportState
import com.vpr.screenlate.yomitan.YomitanImportCard
import com.vpr.screenlate.yomitan.YomitanImportViewModel
import com.vpr.screenlate.yomitan.isApplying
import com.vpr.screenlate.yomitan.isImporting
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val BACKUP_TYPES = arrayOf("application/zip", "application/octet-stream", "*/*")

private enum class BackupAnchor { RESTORE, YOMITAN, SETTINGS, COLLECTION }

/**
 * Saves the chosen settings, fonts and dictionaries to a file the user picks, restores chosen parts from one, and
 * imports from Yomitan. [showYomitan] opens the page at the Yomitan card.
 */
@Composable
fun BackupScreen(
    onBack: () -> Unit,
    onOpenDictionaries: () -> Unit,
    showYomitan: Boolean = false,
    showCollection: Boolean = false,
    viewModel: BackupViewModel = hiltViewModel(),
    yomitan: YomitanImportViewModel = hiltViewModel(),
    collection: CollectionImportViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val createChoice by viewModel.createChoice.collectAsStateWithLifecycle()
    val createDraft by viewModel.createDraft.collectAsStateWithLifecycle()
    val restoreChoice by viewModel.restoreChoice.collectAsStateWithLifecycle()
    val confirmCancelImports by viewModel.confirmCancelImports.collectAsStateWithLifecycle()
    val yomitanState by yomitan.state.collectAsStateWithLifecycle()
    val collectionState by collection.state.collectAsStateWithLifecycle()
    val createPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.create(uri)
    }
    val openPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.open(uri)
    }
    val scroll = rememberScrollState()
    var pendingAnchor by rememberSaveable {
        mutableStateOf(when {
            showCollection -> BackupAnchor.COLLECTION
            showYomitan -> BackupAnchor.YOMITAN
            else -> null
        })
    }
    val positions = remember { mutableStateMapOf<BackupAnchor, Float>() }
    var viewportTop by remember { mutableStateOf(0f) }
    fun anchor(target: BackupAnchor) = Modifier.onGloballyPositioned {
        positions[target] = it.positionInRoot().y + scroll.value
    }
    val requestedTop = pendingAnchor?.let { positions[it] }
    val loadingTarget = when (pendingAnchor) {
        BackupAnchor.RESTORE -> state is BackupState.Working
        BackupAnchor.SETTINGS -> yomitanState is SettingsImportState.Reading
        BackupAnchor.COLLECTION -> collectionState is CollectionState.Scanning
        else -> false
    }
    val maxScroll = scroll.maxValue
    LaunchedEffect(pendingAnchor, requestedTop, viewportTop, loadingTarget, maxScroll) {
        val top = requestedTop ?: return@LaunchedEffect
        if (loadingTarget || maxScroll == Int.MAX_VALUE) return@LaunchedEffect
        scroll.scrollTo((top - viewportTop).roundToInt().coerceAtLeast(0))
        pendingAnchor = null
    }
    val working = state is BackupState.Working
    SettingsScaffold(stringResource(R.string.backup_title), onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .onGloballyPositioned { viewportTop = it.positionInRoot().y }
                .verticalScroll(scroll)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard(title = stringResource(R.string.backup_screenlate_title)) {
                Text(stringResource(R.string.backup_create), style = MaterialTheme.typography.titleSmall)
                Hint(stringResource(R.string.backup_create_hint))
                val current = state
                when {
                    current is BackupState.Working && !current.restoring -> Progress(stringResource(R.string.backup_creating), current.progress)
                    current is BackupState.Created -> {
                        val size = Formatter.formatShortFileSize(LocalContext.current, current.bytes)
                        Text(
                            if (current.dictionaries > 0) {
                                pluralStringResource(R.plurals.backup_created_dictionaries, current.dictionaries, size, current.dictionaries)
                            } else {
                                stringResource(R.string.backup_created, size)
                            },
                        )
                    }
                    current is BackupState.Failed && current.reason == BackupFailure.WRITE ->
                        Text(stringResource(R.string.backup_write_failed), color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = viewModel::openCreateChoice,
                    enabled = !working && files != null && createChoice != null,
                    modifier = Modifier.fillMaxWidth(),
                    colors = AccentDefaults.buttonColors(),
                ) { Text(stringResource(R.string.backup_create_button), textAlign = TextAlign.Center) }
                HorizontalDivider()
                Text(
                    stringResource(R.string.backup_restore),
                    modifier = anchor(BackupAnchor.RESTORE),
                    style = MaterialTheme.typography.titleSmall,
                )
                when (val current = state) {
                    is BackupState.Working -> if (current.restoring) {
                        Progress(stringResource(R.string.backup_restoring), current.progress)
                    } else {
                        Hint(stringResource(R.string.backup_restore_hint))
                    }
                    is BackupState.Loaded -> Checklist(current, restoreChoice, viewModel)
                    is BackupState.Restored -> {
                        Summary(current.summary)
                        OutlinedButton(onClick = viewModel::reset, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.action_close), textAlign = TextAlign.Center)
                        }
                    }
                    else -> {
                        Hint(stringResource(R.string.backup_restore_hint))
                        if (current is BackupState.Failed && current.reason != BackupFailure.WRITE) {
                            RestoreFailure(
                                current,
                                settingsWorking = yomitanState.isApplying,
                                collectionWorking = collectionState.isImporting,
                                openYomitanSettings = { uri ->
                                    redirectImport(uri, yomitan::load) {
                                        viewModel.reset()
                                        pendingAnchor = BackupAnchor.SETTINGS
                                    }
                                },
                                openYomitanCollection = { uri ->
                                    redirectImport(uri, collection::load) {
                                        viewModel.reset()
                                        pendingAnchor = BackupAnchor.COLLECTION
                                    }
                                },
                                openDictionaries = {
                                    viewModel.reset()
                                    onOpenDictionaries()
                                },
                            )
                        }
                        FilledTonalButton(
                            onClick = { openPicker.launch(BACKUP_TYPES) },
                            enabled = !working,
                            modifier = Modifier.fillMaxWidth(),
                            border = if (LocalEInk.current) ButtonDefaults.outlinedButtonBorder(enabled = !working) else null,
                        ) { Text(stringResource(R.string.backup_choose), textAlign = TextAlign.Center) }
                    }
                }
            }
            YomitanImportCard(
                onOpenDictionaries = onOpenDictionaries,
                onOpenRestore = viewModel::open,
                onJumpToRestore = { pendingAnchor = BackupAnchor.RESTORE },
                onJumpToSettings = { pendingAnchor = BackupAnchor.SETTINGS },
                onJumpToCollection = { pendingAnchor = BackupAnchor.COLLECTION },
                backupWorking = working,
                modifier = anchor(BackupAnchor.YOMITAN),
                settingsAnchor = anchor(BackupAnchor.SETTINGS),
                collectionAnchor = anchor(BackupAnchor.COLLECTION),
                viewModel = yomitan,
                collection = collection,
            )
        }
    }
    val available = files
    val draft = createDraft
    if (available != null && draft != null) {
        CreateChoiceDialog(
            files = available,
            choice = draft,
            onChange = viewModel::changeCreateDraft,
            onNext = {
                viewModel.acceptCreateChoice()
                val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                createPicker.launch("screenlate-backup-$today.zip")
            },
            onDismiss = viewModel::closeCreateChoice,
        )
    }
    if (confirmCancelImports) {
        AlertDialog(
            onDismissRequest = viewModel::dismissCancelImportsDialog,
            title = { Text(stringResource(R.string.backup_cancel_imports_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.backup_cancel_imports_message))
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmRestoreAfterCancelImports) {
                    Text(stringResource(R.string.backup_cancel_imports_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissCancelImportsDialog) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun RestoreFailure(
    failure: BackupState.Failed,
    settingsWorking: Boolean,
    collectionWorking: Boolean,
    openYomitanSettings: (Uri) -> Unit,
    openYomitanCollection: (Uri) -> Unit,
    openDictionaries: () -> Unit,
) {
    val uri = failure.uri
    when {
        failure.reason == BackupFailure.NEWER_VERSION -> WrongFileNotice(R.string.backup_newer)
        failure.reason != BackupFailure.NOT_BACKUP -> WrongFileNotice(R.string.backup_read_failed)
        uri == null -> WrongFileNotice(R.string.backup_not_backup)
        failure.detectedKind == DetectedFileKind.YOMITAN_SETTINGS ->
            WrongFileNotice(R.string.backup_wrong_file_settings, R.string.backup_open_in_yomitan_settings, !settingsWorking) {
                openYomitanSettings(uri)
            }
        failure.detectedKind == DetectedFileKind.YOMITAN_COLLECTION ->
            WrongFileNotice(R.string.backup_wrong_file_collection, R.string.backup_open_in_yomitan_dictionaries, !collectionWorking) {
                openYomitanCollection(uri)
            }
        failure.detectedKind == DetectedFileKind.DICTIONARY_ARCHIVE ->
            WrongFileNotice(R.string.backup_wrong_file_dictionary, R.string.home_dictionaries_open, onAction = openDictionaries)
        else -> WrongFileNotice(R.string.backup_not_backup)
    }
}

/** The parts of a new backup, chosen after "Create backup…": the list scrolls, the buttons stay in view. */
@Composable
private fun CreateChoiceDialog(
    files: BackupFiles,
    choice: BackupChoice,
    onChange: (BackupChoice) -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
) {
    val fonts = choice.visible(files.fonts, files.languages)
    val dictionaries = choice.visible(files.dictionaries, files.languages)
    val sectionVisible = choice.selectableSectionLanguages(BackupSection.entries, files.languages)
    val sections = choice.sections(BackupSection.entries, fonts.map { it.key }, dictionaries.map { it.key }, sectionVisible)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.padding(16.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(stringResource(R.string.backup_parts_save)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ChoiceList(
                    sections = BackupSection.entries,
                    choice = choice,
                    fonts = fonts,
                    dictionaries = dictionaries,
                    listed = files.listed,
                    languages = files.languages,
                    enabled = true,
                    onChange = onChange,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onNext, enabled = sections.isNotEmpty() || choice.takesModels(files.languages)) {
                Text(stringResource(R.string.action_next))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun Progress(label: String, progress: Float?) {
    Text(label)
    if (progress == null) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AccentDefaults.progress)
    } else {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = AccentDefaults.progress)
    }
}

@Composable
private fun Checklist(state: BackupState.Loaded, choice: BackupChoice, viewModel: BackupViewModel) {
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(state.manifest.createdAt))
    Text(stringResource(R.string.backup_loaded, date, state.manifest.appVersion), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.backup_sections), style = MaterialTheme.typography.labelLarge)
    val fonts = choice.visible(state.fonts, state.languages)
    val dictionaries = choice.visible(state.dictionaryFiles, state.languages)
    ChoiceList(
        sections = state.sections,
        choice = choice,
        fonts = fonts,
        dictionaries = dictionaries,
        listed = state.listed,
        languages = state.languages,
        sectionLanguages = state.sectionLanguages,
        legacyManifest = state.manifest,
        enabled = true,
        onChange = viewModel::changeRestoreChoice,
    )
    Hint(stringResource(R.string.backup_replace_warning))
    val sectionVisible = choice.selectableSectionLanguages(
        state.sections,
        state.languages,
        state.sectionLanguages,
        state.manifest,
    )
    val sections = choice.sections(state.sections, fonts.map { it.key }, dictionaries.map { it.key }, sectionVisible)
    Button(
        onClick = viewModel::restore,
        enabled = sections.isNotEmpty() || choice.takesModels(state.languages),
        modifier = Modifier.fillMaxWidth(),
        colors = AccentDefaults.buttonColors(),
    ) {
        Text(stringResource(R.string.backup_restore_button), textAlign = TextAlign.Center)
    }
    TextButton(onClick = viewModel::reset) { Text(stringResource(R.string.action_cancel)) }
}

/**
 * The parts to save or restore: the languages when there is a choice among them, then a box per section; languages,
 * fonts and dictionaries have a box for all and expand into a box per language or file. Items without files are left
 * out. [fonts] and [dictionaries] are those of the chosen languages.
 *
 * @param listed the language of each dictionary in the dictionary list.
 */
@Composable
private fun ChoiceList(
    sections: List<BackupSection>,
    choice: BackupChoice,
    fonts: List<BackupFile>,
    dictionaries: List<BackupFile>,
    listed: List<String?>,
    languages: List<BackupFile>,
    enabled: Boolean,
    onChange: (BackupChoice) -> Unit,
    sectionLanguages: Map<BackupSection, List<BackupFile>> = emptyMap(),
    legacyManifest: BackupManifest? = null,
) {
    if (choice.offersLanguages(languages)) {
        LanguagesItem(languages, choice.languages, enabled) {
            onChange(choice.withGlobalLanguages(it, sections, languages, sectionLanguages, legacyManifest))
        }
    }
    val chosenLanguages = choice.chosenLanguages(languages)
    val selectedLanguages = choice.selectedLanguages(languages)
    val listCount = listed.count { it == null || it in chosenLanguages }
    sections.forEach { section ->
        when (section) {
            BackupSection.FONTS -> if (fonts.isNotEmpty()) {
                FileItem(section, fonts, choice.fonts, enabled) { onChange(choice.copy(fonts = it)) }
            }
            BackupSection.DICTIONARY_FILES -> if (dictionaries.isNotEmpty()) {
                FileItem(section, dictionaries, choice.dictionaries, enabled) { onChange(choice.copy(dictionaries = it)) }
            }
            in BackupChoice.PER_LANGUAGE_SECTIONS -> {
                val sectionList = sectionLanguages[section] ?: languages
                val legacyLanguages = legacyManifest?.legacySectionOnlyLanguages(section).orEmpty()
                val visibleLanguages = sectionList.filter { it.key in selectedLanguages || it.key in legacyLanguages }
                if (sectionList.size < languages.size && visibleLanguages.isEmpty()) {
                    // Narrowed archive section has no languages left in the global selection.
                } else if (sectionList.size > 1 && visibleLanguages.isNotEmpty()) {
                    SectionLanguagesItem(section, visibleLanguages, sectionList.map { it.key }, choice, enabled, onChange)
                } else {
                    val showSingleLanguage = visibleLanguages.size == 1 &&
                        (legacyLanguages.isNotEmpty() || sectionList.size < languages.size)
                    CheckRow(
                        state = ToggleableState(section !in choice.off),
                        title = stringResource(sectionTitle(section)),
                        hint = if (showSingleLanguage) {
                            stringResource(sectionHint(section)) + "\n" + visibleLanguages.single().name
                        } else {
                            stringResource(sectionHint(section))
                        },
                        enabled = enabled,
                        onClick = { onChange(choice.toggle(section)) },
                    )
                }
            }
            else -> CheckRow(
                state = ToggleableState(section !in choice.off),
                title = stringResource(sectionTitle(section)),
                hint = if (section == BackupSection.DICTIONARY_LIST) {
                    pluralStringResource(R.plurals.backup_section_dictionary_list_hint, listCount, listCount)
                } else {
                    stringResource(sectionHint(section))
                },
                enabled = enabled,
                onClick = { onChange(choice.toggle(section)) },
            )
        }
    }
}

@Composable
private fun SectionLanguagesItem(
    section: BackupSection,
    languages: List<BackupFile>,
    allCodes: List<String>,
    choice: BackupChoice,
    enabled: Boolean,
    onChange: (BackupChoice) -> Unit,
) {
    var expanded by rememberSaveable("SECTION_LANG_${section.name}") { mutableStateOf(false) }
    val keys = languages.map { it.key }
    val sectionOn = section !in choice.off
    val languageChoice = choice.languagesFor(section)
    val chosenCount = if (sectionOn) languages.count { languageChoice.isOn(it.key) } else 0
    val boxState = if (!sectionOn) ToggleableState.Off else languageChoice.state(keys)
    CheckRow(
        state = boxState,
        title = stringResource(sectionTitle(section)),
        hint = stringResource(sectionHint(section)) + "\n" +
            stringResource(R.string.backup_files_chosen_count, chosenCount, languages.size),
        enabled = enabled,
        onClick = {
            when (boxState) {
                ToggleableState.Off -> {
                    val turnedOn = if (!sectionOn) choice.toggle(section) else choice
                    val restored = if (languageChoice.chosen(keys).isEmpty()) {
                        keys.fold(languageChoice) { acc, code -> if (acc.isOn(code)) acc else acc.toggle(code, allCodes) }
                    } else {
                        languageChoice
                    }
                    onChange(turnedOn.withSectionLanguages(section, restored))
                }
                ToggleableState.Indeterminate -> {
                    val allVisibleOn = keys.fold(languageChoice) { acc, code ->
                        if (acc.isOn(code)) acc else acc.toggle(code, allCodes)
                    }
                    onChange(choice.withSectionLanguages(section, allVisibleOn))
                }
                ToggleableState.On -> onChange(choice.toggle(section))
            }
        },
        trailing = {
            val label = stringResource(if (expanded) R.string.backup_files_hide else R.string.backup_files_show)
            TooltipIconButton(label, onClick = { expanded = !expanded }) {
                Icon(painterResource(R.drawable.ic_expand_more), label, Modifier.rotate(if (expanded) 180f else 0f))
            }
        },
    )
    if (expanded) {
        Column(Modifier.padding(start = 32.dp)) {
            languages.forEach { language ->
                CheckRow(
                    state = ToggleableState(sectionOn && languageChoice.isOn(language.key)),
                    title = language.name,
                    hint = null,
                    enabled = enabled,
                    onClick = {
                        val updated = if (!sectionOn) {
                            choice.toggle(section).withSectionLanguages(
                                section,
                                FileChoice(on = false).toggle(language.key, allCodes),
                            )
                        } else {
                            choice.toggleSectionLanguage(section, language.key, allCodes, keys)
                        }
                        onChange(updated)
                    },
                )
            }
        }
    }
}

@Composable
private fun FileItem(section: BackupSection, files: List<BackupFile>, choice: FileChoice, enabled: Boolean, onChange: (FileChoice) -> Unit) {
    val chosen = files.filter { choice.isOn(it.key) }
    val context = LocalContext.current
    val hint = if (chosen.isNotEmpty() && chosen.all { it.bytes != null }) {
        stringResource(R.string.backup_files_chosen, chosen.size, files.size, Formatter.formatShortFileSize(context, chosen.sumOf { it.bytes ?: 0 }))
    } else {
        stringResource(R.string.backup_files_chosen_count, chosen.size, files.size)
    }
    ExpandableItem(
        id = section.name,
        title = stringResource(sectionTitle(section)),
        hint = hint,
        files = files,
        choice = choice,
        enabled = enabled,
        rowHint = { file -> file.bytes?.let { Formatter.formatShortFileSize(context, it) } },
        onChange = onChange,
    )
}

/** The languages, keyed by code; a language's row shows the size of its recognition models. */
@Composable
private fun LanguagesItem(languages: List<BackupFile>, choice: FileChoice, enabled: Boolean, onChange: (FileChoice) -> Unit) {
    val context = LocalContext.current
    val chosen = languages.count { choice.isOn(it.key) }
    ExpandableItem(
        id = "LANGUAGES",
        title = stringResource(R.string.backup_languages),
        hint = stringResource(R.string.backup_languages_hint) + "\n" +
            stringResource(R.string.backup_files_chosen_count, chosen, languages.size),
        files = languages,
        choice = choice,
        enabled = enabled,
        rowHint = { language ->
            language.bytes?.let { stringResource(R.string.backup_language_models, Formatter.formatShortFileSize(context, it)) }
        },
        onChange = onChange,
    )
}

/** A box for all [files] that expands into a box per file; [id] keeps the expanded state apart from other items. */
@Composable
private fun ExpandableItem(
    id: String,
    title: String,
    hint: String,
    files: List<BackupFile>,
    choice: FileChoice,
    enabled: Boolean,
    rowHint: @Composable (BackupFile) -> String?,
    onChange: (FileChoice) -> Unit,
) {
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    val keys = files.map { it.key }
    CheckRow(
        state = choice.state(keys),
        title = title,
        hint = hint,
        enabled = enabled,
        onClick = { onChange(choice.toggleAll(keys)) },
        trailing = {
            val label = stringResource(if (expanded) R.string.backup_files_hide else R.string.backup_files_show)
            TooltipIconButton(label, onClick = { expanded = !expanded }) {
                Icon(painterResource(R.drawable.ic_expand_more), label, Modifier.rotate(if (expanded) 180f else 0f))
            }
        },
    )
    if (expanded) {
        Column(Modifier.padding(start = 32.dp)) {
            files.forEach { file ->
                CheckRow(
                    state = ToggleableState(choice.isOn(file.key)),
                    title = file.name,
                    hint = rowHint(file),
                    enabled = enabled,
                    onClick = { onChange(choice.toggle(file.key, keys)) },
                )
            }
        }
    }
}

@Composable
private fun CheckRow(
    state: ToggleableState,
    title: String,
    hint: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        TriStateCheckbox(state = state, onClick = onClick, enabled = enabled, colors = AccentDefaults.checkboxColors())
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            hint?.let { Hint(it) }
        }
        Box { trailing() }
    }
}

@Composable
private fun Summary(summary: RestoreSummary) {
    Text(stringResource(R.string.backup_restored), style = MaterialTheme.typography.titleSmall)
    summary.settings.forEach { SummaryLine(stringResource(sectionTitle(it))) }
    summary.fonts?.let { if (it > 0) SummaryLine(pluralStringResource(R.plurals.backup_summary_fonts, it, it)) }
    summary.dictionaryFiles?.let { SummaryLine(pluralStringResource(R.plurals.backup_summary_dictionaries, it, it)) }
    if (summary.models > 0) SummaryLine(pluralStringResource(R.plurals.languages_model_count, summary.models, summary.models))
    if (summary.turnedOn.isNotEmpty()) {
        SummaryLine(stringResource(R.string.backup_summary_languages, summary.turnedOn.joinToString(listSeparator()) { it.displayName() }))
    }
    if (summary.listApplied) SummaryLine(stringResource(R.string.backup_section_dictionary_list))
    if (summary.failed.isNotEmpty()) {
        SummaryLine(stringResource(R.string.backup_summary_failed, summary.failed.joinToString(listSeparator())), warning = true)
    }
    if (summary.missing.isNotEmpty()) {
        SummaryLine(stringResource(R.string.backup_summary_missing, summary.missing.joinToString(listSeparator())), warning = true)
    }
    if (summary.keptOn.isNotEmpty()) {
        SummaryLine(stringResource(R.string.dictionaries_kept_on, summary.keptOn.joinToString(listSeparator())), warning = true)
    }
}

@Composable
private fun SummaryLine(text: String, warning: Boolean = false) {
    Text(
        (if (warning) "⚠ " else "✓ ") + text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
}

private fun sectionTitle(section: BackupSection): Int = when (section) {
    BackupSection.GENERAL -> R.string.backup_section_general
    BackupSection.BUBBLE -> R.string.backup_section_bubble
    BackupSection.LOOKUP -> R.string.backup_section_lookup
    BackupSection.POPUP -> R.string.backup_section_popup
    BackupSection.FONTS -> R.string.backup_section_fonts
    BackupSection.ANKI -> R.string.backup_section_anki
    BackupSection.AUDIO -> R.string.backup_section_audio
    BackupSection.TRANSLATION -> R.string.backup_section_translation
    BackupSection.AI -> R.string.backup_section_ai
    BackupSection.DICTIONARY_LIST -> R.string.backup_section_dictionary_list
    BackupSection.DICTIONARY_FILES -> R.string.backup_section_dictionary_files
}

private fun sectionHint(section: BackupSection): Int = when (section) {
    BackupSection.GENERAL -> R.string.backup_section_general_hint
    BackupSection.BUBBLE -> R.string.backup_section_bubble_hint
    BackupSection.LOOKUP -> R.string.backup_section_lookup_hint
    BackupSection.POPUP -> R.string.backup_section_popup_hint
    BackupSection.ANKI -> R.string.backup_section_anki_hint
    BackupSection.AUDIO -> R.string.backup_section_audio_hint
    BackupSection.TRANSLATION -> R.string.backup_section_translation_hint
    BackupSection.AI -> R.string.backup_section_ai_hint
    BackupSection.DICTIONARY_LIST, BackupSection.DICTIONARY_FILES, BackupSection.FONTS -> R.string.backup_section_general_hint
}
