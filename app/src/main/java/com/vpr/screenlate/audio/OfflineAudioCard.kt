package com.vpr.screenlate.audio

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollection
import com.vpr.screenlate.core.anki.audio.OfflineAudioOrdering
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.settings.openUrl
import com.vpr.screenlate.ui.components.ConfirmDelete
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SwitchRow
import com.vpr.screenlate.ui.components.WithTooltip

@Composable
internal fun OfflineAudioCard(
    language: Language,
    onlyCollections: Boolean,
    offlineSubSources: List<String>,
    viewModel: AudioSettingsViewModel,
) {
    val context = LocalContext.current
    val current by viewModel.offlineAudioJob.collectAsStateWithLifecycle()
    val collections by viewModel.offlineAudio.installed.collectAsStateWithLifecycle()
    val catalog by viewModel.offlineAudio.catalog.packs.collectAsStateWithLifecycle()
    val check by viewModel.audioCatalogCheck.collectAsStateWithLifecycle()
    val offline by viewModel.offlineMode.collectAsStateWithLifecycle()
    val removeFailed by viewModel.offlineAudioRemoveFailed.collectAsStateWithLifecycle()
    val queueError by viewModel.offlineAudio.queueError.collectAsStateWithLifecycle()
    val pendingConflict by viewModel.pendingImportConflict.collectAsStateWithLifecycle()
    val checkingImport by viewModel.checkingImport.collectAsStateWithLifecycle()
    val jobRunning = current?.state?.isFinished == false
    val busy = jobRunning || checkingImport
    val currentForLanguage = current?.takeIf { OfflineAudioWorker.languageTag(language) in it.tags }
    val queueErrorForLanguage = queueError?.takeIf { it.language == language }
    var pickerLanguage by rememberSaveable { mutableStateOf<String?>(null) }
    var replaceId by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<OfflineAudioCollection?>(null) }
    var helpOpen by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pickedLanguage = Language.of(pickerLanguage)
        val replacing = replaceId
        if (uri != null && pickedLanguage != null) {
            if (replacing != null) {
                viewModel.importOfflineAudio(uri, pickedLanguage, replacing)
            } else {
                viewModel.pickOfflineAudioToImport(uri, pickedLanguage)
            }
        }
        pickerLanguage = null
        replaceId = null
    }

    SectionCard(title = stringResource(R.string.audio_pack_title)) {
        SwitchRow(stringResource(R.string.audio_pack_only), onlyCollections, viewModel::setOfflineCollectionsOnly)
        Hint(stringResource(R.string.audio_pack_only_hint))
        val languagePacks = collections.filter { it.collection.language == language }
        val catalogPacks = catalog.filter { it.language == language }
        languagePacks.forEachIndexed { packIndex, installed ->
            val pack = installed.collection
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (languagePacks.size > 1) "${packIndex + 1}. ${pack.name}" else pack.name,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        stringResource(
                            if (pack.catalogId == null) R.string.audio_pack_imported else R.string.audio_pack_downloaded,
                            Formatter.formatFileSize(context, pack.bytes),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (languagePacks.size > 1) {
                    WithTooltip(stringResource(R.string.action_move_up)) {
                        TextButton(
                            onClick = { viewModel.moveOfflineCollection(pack.id, -1) },
                            enabled = !busy && packIndex > 0,
                        ) { Text("↑") }
                    }
                    WithTooltip(stringResource(R.string.action_move_down)) {
                        TextButton(
                            onClick = { viewModel.moveOfflineCollection(pack.id, 1) },
                            enabled = !busy && packIndex < languagePacks.lastIndex,
                        ) { Text("↓") }
                    }
                }
            }
            if (!installed.available) {
                Text(
                    stringResource(if (pack.catalogId == null) R.string.audio_pack_missing else R.string.audio_pack_missing_download),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            FlowRow {
                val currentRelease = CatalogAudioPack.installed(pack)
                val entry = catalogPacks.firstOrNull { it.id == pack.catalogId && it.revision > (pack.revision ?: 0L) }
                    ?: currentRelease
                if (pack.catalogId == null) {
                    TextButton(enabled = !busy, onClick = {
                        pickerLanguage = pack.language.code
                        replaceId = pack.id
                        picker.launch(arrayOf("*/*"))
                    }) { Text(stringResource(R.string.audio_pack_replace)) }
                } else if (entry != null) {
                    val revision = pack.revision ?: 0L
                    if (entry.revision > revision || (!installed.available && entry.revision == revision)) {
                        TextButton(enabled = !busy && !offline, onClick = {
                            viewModel.downloadOfflineAudio(entry, pack.id)
                        }) {
                            Text(stringResource(if (installed.available) R.string.dictionaries_update else R.string.problems_download_again))
                        }
                    }
                    if (currentRelease != null) {
                        TextButton(onClick = { openUrl(context, currentRelease.creditsUrl) }) {
                            Text(stringResource(R.string.audio_pack_credits))
                        }
                    }
                }
                TextButton(enabled = !busy, onClick = { removing = pack }) {
                    Text(stringResource(R.string.action_delete))
                }
            }
        }
        val installedSubSources = languagePacks.filter { it.available }.flatMap { it.collection.sources }.distinct()
        if (installedSubSources.size >= 2) {
            val orderedSubSources = OfflineAudioOrdering.orderedSubSources(installedSubSources, offlineSubSources)
            val isDefaultSubOrder = OfflineAudioOrdering.isDefaultSubSourceOrder(installedSubSources, offlineSubSources)
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Text(stringResource(R.string.audio_pack_sub_sources_title), style = MaterialTheme.typography.titleSmall)
            Hint(stringResource(R.string.audio_pack_sub_sources_hint))
            orderedSubSources.forEachIndexed { subIndex, subSource ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "${subIndex + 1}. ${OfflineAudioOrdering.subSourceLabel(subSource) ?: subSource}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    WithTooltip(stringResource(R.string.action_move_up)) {
                        TextButton(
                            onClick = { viewModel.moveOfflineSubSource(subIndex, -1) },
                            enabled = subIndex > 0,
                        ) { Text("↑") }
                    }
                    WithTooltip(stringResource(R.string.action_move_down)) {
                        TextButton(
                            onClick = { viewModel.moveOfflineSubSource(subIndex, 1) },
                            enabled = subIndex < orderedSubSources.lastIndex,
                        ) { Text("↓") }
                    }
                }
            }
            if (!isDefaultSubOrder) {
                TextButton(onClick = viewModel::resetOfflineSubSources) {
                    Text(stringResource(R.string.action_reset))
                }
            }
        }
        catalogPacks.filter { entry -> languagePacks.none { it.collection.catalogId == entry.id } }.forEach { entry ->
            Text(entry.name, style = MaterialTheme.typography.bodyLarge)
            Hint(Formatter.formatFileSize(context, entry.bytes))
            FlowRow {
                OutlinedButton(enabled = !busy && !offline, onClick = { viewModel.downloadOfflineAudio(entry, null) }) {
                    Text(stringResource(R.string.dictionaries_download))
                }
                TextButton(onClick = { openUrl(context, entry.creditsUrl) }) {
                    Text(stringResource(R.string.audio_pack_credits))
                }
            }
        }
        if (languagePacks.any { it.collection.catalogId != null }) {
            TextButton(enabled = !busy && !offline && check != AudioCatalogCheck.CHECKING, onClick = viewModel::checkAudioCatalog) {
                Text(stringResource(R.string.dictionaries_check_updates))
            }
            val status = when (check) {
                AudioCatalogCheck.CHECKING -> R.string.dictionaries_checking_updates
                AudioCatalogCheck.FAILED -> R.string.audio_pack_check_error
                AudioCatalogCheck.DONE -> R.string.audio_pack_check_done
                AudioCatalogCheck.IDLE -> null
            }
            status?.let { Hint(stringResource(it)) }
        }
        if (checkingImport && !jobRunning) {
            Text(stringResource(R.string.audio_pack_validating))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (jobRunning) {
            val job = currentForLanguage
            if (job != null) {
                val copied = job.progress.getLong(OfflineAudioWorker.COPIED, 0)
                val total = job.progress.getLong(OfflineAudioWorker.TOTAL, 0)
                val validating = job.progress.getBoolean(OfflineAudioWorker.VALIDATING, false)
                val label = when {
                    validating -> R.string.audio_pack_validating
                    OfflineAudioWorker.DOWNLOAD_TAG in job.tags -> R.string.audio_pack_downloading
                    else -> R.string.audio_pack_importing
                }
                Text(stringResource(label))
                if (total > 0) {
                    Text(stringResource(R.string.audio_pack_progress,
                        Formatter.formatFileSize(context, copied), Formatter.formatFileSize(context, total)))
                }
                if (total > 0 && !validating && copied < total) {
                    LinearProgressIndicator(
                        progress = { (copied.toDouble() / total).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                TextButton(onClick = { viewModel.offlineAudio.cancel(job.id) }) {
                    Text(stringResource(R.string.action_cancel))
                }
            } else {
                current?.let { activeJob ->
                    Hint(stringResource(R.string.audio_pack_other_busy))
                    TextButton(onClick = { viewModel.offlineAudio.cancel(activeJob.id) }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            }
        }
        val error = currentForLanguage?.outputData?.getString(OfflineAudioWorker.ERROR)
        val message = when {
            queueErrorForLanguage?.kind == OfflineAudioQueueError.Kind.DUPLICATE -> R.string.audio_pack_duplicate
            queueErrorForLanguage?.kind == OfflineAudioQueueError.Kind.FILE -> R.string.audio_pack_file_error
            queueErrorForLanguage?.kind == OfflineAudioQueueError.Kind.DOWNLOAD -> R.string.audio_pack_download_error
            error == OfflineAudioWorker.FILE_MISSING -> R.string.audio_pack_file_error
            error == OfflineAudioWorker.DOWNLOAD_ERROR -> R.string.audio_pack_download_error
            error == OfflineAudioWorker.WRONG_LANGUAGE -> R.string.audio_pack_wrong_language
            error == OfflineAudioWorker.DUPLICATE -> R.string.audio_pack_duplicate
            error == OfflineAudioWorker.NO_SPACE -> R.string.audio_pack_storage_error
            error != null -> R.string.audio_pack_invalid
            currentForLanguage?.state == WorkInfo.State.FAILED ->
                if (OfflineAudioWorker.DOWNLOAD_TAG in currentForLanguage.tags) R.string.audio_pack_download_error
                else R.string.audio_pack_invalid
            else -> null
        }
        if (!busy && message != null) {
            Text(stringResource(message), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { viewModel.offlineAudio.dismissFailed(currentForLanguage?.id) }) {
                Text(stringResource(R.string.action_dismiss))
            }
        }
        if (removeFailed) Text(stringResource(R.string.audio_pack_remove_error), color = MaterialTheme.colorScheme.error)
        OutlinedButton(enabled = !busy, onClick = {
            pickerLanguage = language.code
            replaceId = null
            picker.launch(arrayOf("*/*"))
        }) { Text(stringResource(R.string.audio_pack_import)) }
        Hint(stringResource(if (language == Language.JAPANESE) R.string.audio_pack_formats_ja else R.string.audio_pack_formats))
        FlowRow {
            TextButton(onClick = { helpOpen = true }) {
                Text(stringResource(R.string.audio_pack_help_title))
            }
            TextButton(onClick = { openUrl(context, LOCAL_AUDIO_INSTRUCTIONS) }) {
                Text(stringResource(R.string.audio_pack_instructions))
            }
        }
    }

    if (helpOpen) OfflineAudioHelpDialog(language, onDismiss = { helpOpen = false })

    removing?.let { pack ->
        ConfirmDelete(
            title = stringResource(R.string.audio_pack_remove_title),
            text = pack.name,
            onDelete = { viewModel.removeOfflineAudio(pack.id) },
            onDismiss = { removing = null },
        )
    }

    pendingConflict?.takeIf { it.language == language }?.let { conflict ->
        AlertDialog(
            onDismissRequest = viewModel::dismissImportConflict,
            title = { Text(stringResource(R.string.audio_pack_conflict_title)) },
            text = {
                Text(
                    stringResource(R.string.audio_pack_conflict_message, conflict.existing.name),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveImportConflict(replaceExisting = true) }) {
                    Text(stringResource(R.string.audio_pack_conflict_replace))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissImportConflict) {
                    Text(stringResource(R.string.action_cancel))
                }
                TextButton(onClick = { viewModel.resolveImportConflict(replaceExisting = false) }) {
                    Text(stringResource(R.string.audio_pack_conflict_add_separate))
                }
            },
        )
    }
}

private const val LOCAL_AUDIO_INSTRUCTIONS = "https://github.com/yomidevs/local-audio-yomichan#steps"

@Composable
private fun OfflineAudioHelpDialog(language: Language, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val isJapanese = language == Language.JAPANESE
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.audio_pack_help_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (isJapanese) {
                    Text(stringResource(R.string.audio_pack_help_ja))
                    Text(stringResource(R.string.audio_pack_help_general))
                } else {
                    Text(stringResource(R.string.audio_pack_help_general))
                    Text(stringResource(R.string.audio_pack_help_ja_note))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { openUrl(context, LOCAL_AUDIO_INSTRUCTIONS) }) {
                Text(stringResource(R.string.audio_pack_instructions))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}
