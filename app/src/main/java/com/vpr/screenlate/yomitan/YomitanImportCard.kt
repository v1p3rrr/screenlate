package com.vpr.screenlate.yomitan

import android.net.Uri

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.backup.DetectedFileKind
import com.vpr.screenlate.backup.WrongFileNotice
import com.vpr.screenlate.backup.redirectImport
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.dictionaries.rememberImportNotificationsAsk
import com.vpr.screenlate.dictionary.api.registry.formatDictionaryDisplayTitle
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.listSeparator
import com.vpr.screenlate.ui.theme.AccentDefaults

private val JSON_TYPES = arrayOf("application/json", "application/octet-stream", "*/*")

/**
 * Imports from Yomitan, a card of the backup screen: one profile of its settings export, and its dictionary
 * collection export.
 */
@Composable
internal fun YomitanImportCard(
    onOpenDictionaries: () -> Unit,
    onOpenRestore: (Uri) -> Boolean,
    onJumpToRestore: () -> Unit,
    onJumpToSettings: () -> Unit,
    onJumpToCollection: () -> Unit,
    backupWorking: Boolean,
    viewModel: YomitanImportViewModel,
    collection: CollectionImportViewModel,
    modifier: Modifier = Modifier,
    settingsAnchor: Modifier = Modifier,
    collectionAnchor: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settingsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.load(uri)
    }
    val collectionState by collection.state.collectAsStateWithLifecycle()
    val collectionPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) collection.load(uri)
    }
    SectionCard(
        title = stringResource(R.string.yomitan_import_title),
        modifier = modifier,
        trailingContent = { YomitanHelpButton() },
    ) {
        Text(stringResource(R.string.yomitan_import_settings), modifier = settingsAnchor, style = MaterialTheme.typography.titleSmall)
        when (val current = state) {
            SettingsImportState.Idle, is SettingsImportState.NotSettings, SettingsImportState.Failed -> {
                Hint(stringResource(R.string.yomitan_import_settings_hint))
                if (current is SettingsImportState.NotSettings) {
                    when (current.detectedKind) {
                        DetectedFileKind.SCREENLATE_BACKUP ->
                            WrongFileNotice(R.string.yomitan_wrong_file_backup, R.string.backup_open_in_restore, !backupWorking) {
                                redirectImport(current.uri, onOpenRestore) {
                                    viewModel.reset()
                                    onJumpToRestore()
                                }
                            }
                        DetectedFileKind.YOMITAN_COLLECTION ->
                            WrongFileNotice(
                                R.string.yomitan_settings_wrong_file_collection,
                                R.string.yomitan_open_in_dictionaries,
                                !collectionState.isImporting,
                            ) {
                                redirectImport(current.uri, collection::load) {
                                    viewModel.reset()
                                    onJumpToCollection()
                                }
                            }
                        DetectedFileKind.DICTIONARY_ARCHIVE ->
                            WrongFileNotice(R.string.yomitan_settings_wrong_file_dictionary, R.string.home_dictionaries_open) {
                                viewModel.reset()
                                onOpenDictionaries()
                            }
                        else -> WrongFileNotice(R.string.yomitan_import_not_settings)
                    }
                }
                if (current == SettingsImportState.Failed) {
                    Text(stringResource(R.string.yomitan_import_failed), color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = { settingsPicker.launch(JSON_TYPES) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.yomitan_import_choose_settings), textAlign = TextAlign.Center)
                }
            }
            SettingsImportState.Reading -> CircularProgressIndicator(modifier = Modifier.size(32.dp), color = AccentDefaults.progress)
            is SettingsImportState.Loaded -> ProfileChoice(current, viewModel)
            is SettingsImportState.Done -> {
                Summary(current)
                OutlinedButton(onClick = viewModel::reset, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.yomitan_import_another), textAlign = TextAlign.Center)
                }
            }
        }
        HorizontalDivider()
        Text(stringResource(R.string.yomitan_import_dictionaries), modifier = collectionAnchor, style = MaterialTheme.typography.titleSmall)
        when (val current = collectionState) {
            CollectionState.Idle, is CollectionState.NotCollection, CollectionState.Failed -> {
                Hint(stringResource(R.string.yomitan_import_dictionaries_hint))
                if (current is CollectionState.NotCollection) {
                    when (current.detectedKind) {
                        DetectedFileKind.SCREENLATE_BACKUP ->
                            WrongFileNotice(R.string.yomitan_wrong_file_backup, R.string.backup_open_in_restore, !backupWorking) {
                                redirectImport(current.uri, onOpenRestore) {
                                    collection.reset()
                                    onJumpToRestore()
                                }
                            }
                        DetectedFileKind.YOMITAN_SETTINGS ->
                            WrongFileNotice(
                                R.string.yomitan_collection_wrong_file_settings,
                                R.string.yomitan_open_in_settings,
                                !state.isApplying,
                            ) {
                                redirectImport(current.uri, viewModel::load) {
                                    collection.reset()
                                    onJumpToSettings()
                                }
                            }
                        DetectedFileKind.DICTIONARY_ARCHIVE ->
                            WrongFileNotice(R.string.yomitan_collection_wrong_file_dictionary, R.string.home_dictionaries_open) {
                                collection.reset()
                                onOpenDictionaries()
                            }
                        else -> WrongFileNotice(R.string.yomitan_collection_not_collection)
                    }
                }
                if (current == CollectionState.Failed) {
                    Text(stringResource(R.string.yomitan_collection_failed), color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = { collectionPicker.launch(JSON_TYPES) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.dictionaries_import_yomitan_backup), textAlign = TextAlign.Center)
                }
                Hint(stringResource(R.string.yomitan_import_single_hint))
                TextButton(onClick = onOpenDictionaries) { Text(stringResource(R.string.home_dictionaries_open)) }
            }
            CollectionState.Scanning -> CircularProgressIndicator(modifier = Modifier.size(32.dp), color = AccentDefaults.progress)
            is CollectionState.Listed -> CollectionChecklist(current, collection)
            is CollectionState.Queued -> {
                Text(stringResource(R.string.yomitan_collection_queued, current.count))
                Button(onClick = onOpenDictionaries, modifier = Modifier.fillMaxWidth(), colors = AccentDefaults.buttonColors()) {
                    Text(stringResource(R.string.home_dictionaries_open), textAlign = TextAlign.Center)
                }
                TextButton(onClick = collection::reset) { Text(stringResource(R.string.yomitan_import_another)) }
            }
        }
    }
}

@Composable
private fun CollectionChecklist(state: CollectionState.Listed, viewModel: CollectionImportViewModel) {
    val askNotifications = rememberImportNotificationsAsk()
    Text(stringResource(R.string.yomitan_collection_choose), style = MaterialTheme.typography.labelLarge)
    state.items.forEach { item ->
        val dictionary = item.dictionary
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { viewModel.toggle(dictionary.title) },
        ) {
            Checkbox(checked = item.checked, onCheckedChange = { viewModel.toggle(dictionary.title) }, colors = AccentDefaults.checkboxColors())
            Column {
                Text(formatDictionaryDisplayTitle(dictionary.title), fontWeight = FontWeight.SemiBold)
                Hint(
                    listOfNotNull(
                        stringResource(R.string.yomitan_collection_entries, dictionary.entries),
                        stringResource(R.string.yomitan_collection_media, dictionary.media).takeIf { dictionary.media > 0 },
                        stringResource(R.string.yomitan_collection_installed).takeIf { item.installed },
                    ).joinToString(" · "),
                )
            }
        }
    }
    Hint(stringResource(R.string.yomitan_collection_hint))
    Button(
        onClick = {
            askNotifications()
            viewModel.import()
        },
        enabled = !state.importing && state.items.any { it.checked },
        modifier = Modifier.fillMaxWidth(),
        colors = AccentDefaults.buttonColors(),
    ) { Text(stringResource(R.string.yomitan_collection_import, state.items.count { it.checked }), textAlign = TextAlign.Center) }
}

@Composable
private fun ProfileChoice(state: SettingsImportState.Loaded, viewModel: YomitanImportViewModel) {
    Text(stringResource(R.string.yomitan_import_profile), style = MaterialTheme.typography.labelLarge)
    state.settings.profiles.forEachIndexed { index, profile ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { viewModel.selectProfile(index) },
        ) {
            RadioButton(selected = index == state.profile, onClick = { viewModel.selectProfile(index) }, colors = AccentDefaults.radioButtonColors())
            Text(
                if (index == state.settings.currentProfile) {
                    stringResource(R.string.yomitan_import_profile_current, profile.name)
                } else {
                    profile.name
                },
            )
        }
    }
    Text(stringResource(R.string.yomitan_import_sections), style = MaterialTheme.typography.labelLarge)
    YomitanSection.entries.forEach { section ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { viewModel.toggleSection(section) },
        ) {
            Checkbox(checked = section in state.sections, onCheckedChange = { viewModel.toggleSection(section) }, colors = AccentDefaults.checkboxColors())
            Column {
                Text(stringResource(sectionTitle(section)), fontWeight = FontWeight.SemiBold)
                Hint(stringResource(sectionHint(section)))
            }
        }
    }
    Button(
        onClick = viewModel::apply,
        enabled = !state.applying && state.sections.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
        colors = AccentDefaults.buttonColors(),
    ) { Text(stringResource(R.string.yomitan_import_apply), textAlign = TextAlign.Center) }
}

@Composable
private fun Summary(done: SettingsImportState.Done) {
    val summary = done.summary
    Text(stringResource(R.string.yomitan_import_done, done.profile), style = MaterialTheme.typography.titleSmall)
    summary.language?.let { SummaryLine(stringResource(R.string.yomitan_summary_language, it.displayName())) }
    summary.dictionaries?.let { outcome ->
        SummaryLine(stringResource(R.string.yomitan_summary_dictionaries, outcome.matched))
        if (outcome.missing.isNotEmpty()) {
            SummaryLine(stringResource(R.string.yomitan_summary_dictionaries_missing, outcome.missing.joinToString(listSeparator())), warning = true)
        }
        outcome.sortDictionary?.let { SummaryLine(stringResource(R.string.yomitan_summary_sort, it)) }
        outcome.sortMissing?.let { SummaryLine(stringResource(R.string.yomitan_summary_sort_missing, it), warning = true) }
        if (outcome.keptOn.isNotEmpty()) {
            SummaryLine(stringResource(R.string.dictionaries_kept_on, outcome.keptOn.joinToString(listSeparator())), warning = true)
        }
    }
    summary.anki?.let { outcome ->
        if (outcome.unavailable) SummaryLine(stringResource(R.string.yomitan_summary_anki_unavailable), warning = true)
        if (outcome.importedProfiles.isNotEmpty()) {
            SummaryLine(
                stringResource(
                    R.string.yomitan_summary_anki_profiles,
                    outcome.importedProfiles.size,
                    outcome.importedProfiles.joinToString(listSeparator()),
                ),
            )
        }
        outcome.model?.let { SummaryLine(stringResource(R.string.yomitan_summary_anki_model, it)) }
        outcome.modelMissing?.let { SummaryLine(stringResource(R.string.yomitan_summary_anki_model_missing, it), warning = true) }
        outcome.deck?.let { SummaryLine(stringResource(R.string.yomitan_summary_anki_deck, it)) }
        outcome.deckMissing?.let { SummaryLine(stringResource(R.string.yomitan_summary_anki_deck_missing, it), warning = true) }
        if (outcome.droppedFields.isNotEmpty()) {
            SummaryLine(stringResource(R.string.yomitan_summary_anki_dropped, outcome.droppedFields.joinToString(listSeparator())), warning = true)
        }
        if (outcome.savedModels.isNotEmpty()) {
            SummaryLine(stringResource(R.string.yomitan_summary_anki_saved, outcome.savedModels.joinToString(listSeparator())))
        }
    }
    summary.audio?.let { outcome ->
        SummaryLine(
            if (outcome.disabledInYomitan) {
                stringResource(R.string.yomitan_summary_audio_off)
            } else {
                stringResource(R.string.yomitan_summary_audio, outcome.sources)
            },
        )
        if (outcome.unknown.isNotEmpty()) {
            SummaryLine(stringResource(R.string.yomitan_summary_audio_unknown, outcome.unknown.joinToString(listSeparator())), warning = true)
        }
    }
    summary.appearance?.let { outcome ->
        outcome.fontSize?.let { SummaryLine(stringResource(R.string.yomitan_summary_font_size, it)) }
        if (outcome.cssLines > 0) SummaryLine(stringResource(R.string.yomitan_summary_css, outcome.cssLines))
        if (outcome.cssIssues > 0) {
            SummaryLine(stringResource(R.string.yomitan_summary_css_issues, outcome.cssIssues), warning = true)
        }
        outcome.fontFamily?.let {
            SummaryLine(stringResource(R.string.yomitan_summary_font_family, it.trim('"', '\'')), warning = true)
        }
    }
    summary.lookup?.let { outcome ->
        SummaryLine(
            stringResource(
                R.string.yomitan_summary_lookup,
                outcome.scanLength?.toString() ?: "–",
                outcome.maxResults?.toString() ?: "–",
            ),
        )
        if (outcome.importedReplacements > 0) {
            SummaryLine(stringResource(R.string.yomitan_summary_replacements_imported, outcome.importedReplacements))
        }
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

private fun sectionTitle(section: YomitanSection): Int = when (section) {
    YomitanSection.DICTIONARIES -> R.string.yomitan_section_dictionaries
    YomitanSection.ANKI -> R.string.yomitan_section_anki
    YomitanSection.AUDIO -> R.string.yomitan_section_audio
    YomitanSection.LOOKUP -> R.string.yomitan_section_lookup
    YomitanSection.APPEARANCE -> R.string.yomitan_section_appearance
}

private fun sectionHint(section: YomitanSection): Int = when (section) {
    YomitanSection.DICTIONARIES -> R.string.yomitan_section_dictionaries_hint
    YomitanSection.ANKI -> R.string.yomitan_section_anki_hint
    YomitanSection.AUDIO -> R.string.yomitan_section_audio_hint
    YomitanSection.LOOKUP -> R.string.yomitan_section_lookup_hint
    YomitanSection.APPEARANCE -> R.string.yomitan_section_appearance_hint
}
