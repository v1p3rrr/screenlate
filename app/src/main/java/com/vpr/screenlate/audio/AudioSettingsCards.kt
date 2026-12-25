package com.vpr.screenlate.audio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.audio.AudioCandidate
import com.vpr.screenlate.core.anki.audio.AudioSettings
import com.vpr.screenlate.core.anki.audio.AudioSource
import com.vpr.screenlate.core.anki.audio.AudioSourceType
import com.vpr.screenlate.core.anki.audio.InstalledOfflineAudio
import com.vpr.screenlate.core.anki.audio.OfflineAudioOrdering
import com.vpr.screenlate.core.anki.label
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.AudioRegion
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.ui.components.ConfirmDelete
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SwitchRow
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.WithTooltip
import com.vpr.screenlate.ui.components.doneClearsFocus
import com.vpr.screenlate.ui.theme.AccentDefaults

/**
 * Auto-play and volume, the audio sources of [language] in priority order, the order of its regions where it has them
 * and Wiktionary recordings or transcriptions use it, and a test of every source with a sample word, as cards of a page.
 */
@Composable
fun AudioSettingsCards(language: Language, viewModel: AudioSettingsViewModel) {
    LaunchedEffect(language) { viewModel.show(language) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val transcriptions by viewModel.hasTranscriptions.collectAsStateWithLifecycle()
    val installedPacks by viewModel.offlineAudio.installed.collectAsStateWithLifecycle()
    val audio = settings ?: return
    val languagePacks = installedPacks.filter { it.collection.language == language }
    val packsById = remember(languagePacks) { languagePacks.associateBy { it.collection.id } }
    val offlinePackCount = languagePacks.size
    var editing by remember { mutableStateOf<Pair<Int?, AudioSource>?>(null) }
    var confirmingReset by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf<Pair<Int, AudioSource>?>(null) }

    SectionCard(title = stringResource(R.string.audio_playback)) {
        SwitchRow(stringResource(R.string.audio_auto_play), audio.autoPlay, viewModel::setAutoPlay)
        VolumeRow(audio.volume, viewModel::setVolume)
    }
    SectionCard(title = stringResource(R.string.audio_sources)) {
        Hint(stringResource(R.string.audio_sources_hint))
        audio.sources.forEachIndexed { index, source ->
            if (index > 0) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            }
            SourceRow(
                index = index,
                source = source,
                pack = if (source.type == AudioSourceType.OFFLINE_COLLECTION) packsById[source.collectionId] else null,
                offlinePackCount = offlinePackCount,
                offlineCollectionsOnly = audio.offlineCollectionsOnly,
                isLast = index == audio.sources.lastIndex,
                onMove = { viewModel.move(index, it) },
                onEdit = { editing = index to source },
                onDelete = {
                    if (source.type.hasUrl && source.url.isNotBlank()) confirmingDelete = index to source
                    else viewModel.remove(index)
                },
                onToggleEnabled = { viewModel.toggleOfflineSource(index) },
            )
        }
        OutlinedButton(
            // A new source starts as the language's first default kind.
            onClick = { editing = null to AudioSource(AudioSettings.defaultSources(language).firstOrNull()?.type ?: AudioSourceType.URL) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.audio_add_source), textAlign = TextAlign.Center) }
        val expectedDefaults = remember(language, installedPacks) {
            AudioSettings.reconcileOfflineSources(
                sources = listOf(AudioSource(AudioSourceType.OFFLINE_COLLECTION)) + AudioSettings.defaultSources(language),
                language = language,
                packs = installedPacks,
            )
        }
        val isDefaultSources = audio.sources == expectedDefaults
        TextButton(
            onClick = { confirmingReset = true },
            enabled = !isDefaultSources,
        ) { Text(stringResource(R.string.audio_reset_sources)) }
    }
    OfflineAudioCard(language, audio.offlineCollectionsOnly, viewModel)
    val regions = AudioRegion.ordered(audio.regions, language.support.audioRegions)
    if (regions.isNotEmpty() && regionsUsed(audio.sources, transcriptions)) {
        SectionCard(title = stringResource(R.string.audio_regions)) {
            Hint(stringResource(R.string.audio_regions_hint))
            regions.forEachIndexed { index, region ->
                RegionRow(index, region, isLast = index == regions.lastIndex, onMove = { viewModel.moveRegion(index, it) })
            }
        }
    }
    SectionCard(title = stringResource(R.string.audio_test_title)) { TestPanel(viewModel, packsById, offlinePackCount) }

    editing?.let { (index, source) ->
        SourceDialog(
            initial = source,
            language = language,
            viewModel = viewModel,
            onDismiss = {
                editing = null
                viewModel.clearDialogTest()
            },
            onSave = {
                viewModel.save(index, it)
                editing = null
                viewModel.clearDialogTest()
            },
        )
    }
    if (confirmingReset) {
        AlertDialog(
            onDismissRequest = { confirmingReset = false },
            title = { Text(stringResource(R.string.audio_reset_sources_title)) },
            text = { Text(stringResource(R.string.audio_reset_sources_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmingReset = false
                    viewModel.resetSources()
                }) { Text(stringResource(R.string.action_reset)) }
            },
            dismissButton = { TextButton(onClick = { confirmingReset = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    confirmingDelete?.let { (index, source) ->
        ConfirmDelete(
            title = stringResource(R.string.audio_delete_source_title),
            text = stringResource(R.string.audio_delete_source_text, source.url),
            onDelete = { viewModel.remove(index) },
            onDismiss = { confirmingDelete = null },
        )
    }
}

@Composable
private fun SourceRow(
    index: Int,
    source: AudioSource,
    pack: InstalledOfflineAudio?,
    offlinePackCount: Int,
    offlineCollectionsOnly: Boolean,
    isLast: Boolean,
    onMove: (Int) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggleEnabled: () -> Unit,
) {
    val isOffline = source.type == AudioSourceType.OFFLINE_COLLECTION
    val skippedOfflineOnly = offlineCollectionsOnly && !isOffline && source.type != AudioSourceType.TEXT_TO_SPEECH
    val offlineUnavailable = isOffline && pack != null && !pack.available
    val dimmed = skippedOfflineOnly || (isOffline && (!source.enabled || offlineUnavailable))
    val defaultOfflineLabel = stringResource(R.string.audio_pack_title)
    val title = if (isOffline) {
        OfflineAudioOrdering.subSourceLabel(source.subSource)
            ?: pack?.collection?.name?.let(OfflineAudioOrdering::cleanCollectionName)?.takeIf(String::isNotBlank)
            ?: defaultOfflineLabel
    } else {
        stringResource(source.type.label)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(if (dimmed) 0.45f else 1f)
                .clickable(enabled = !isOffline, onClick = onEdit),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("${index + 1}. $title", style = MaterialTheme.typography.bodyLarge)
            if (isOffline) {
                val baseSubtitle = pack?.let {
                    OfflineAudioOrdering.offlinePopupSourceLabel(
                        collectionName = it.collection.name,
                        offlinePackCount = offlinePackCount,
                        defaultLabel = defaultOfflineLabel,
                    )
                } ?: defaultOfflineLabel
                val statusSuffix = when {
                    offlineUnavailable -> stringResource(R.string.audio_source_unavailable)
                    !source.enabled -> stringResource(R.string.audio_source_disabled)
                    else -> null
                }
                val subtitle = listOfNotNull(baseSubtitle, statusSuffix).joinToString(" · ")
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (offlineUnavailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (source.type.hasUrl) {
                Text(
                    source.url.ifEmpty { stringResource(R.string.audio_url_missing) },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = if (source.url.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (skippedOfflineOnly) {
                Text(
                    stringResource(R.string.audio_source_skipped_offline_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (source.type == AudioSourceType.TEXT_TO_SPEECH) Hint(stringResource(R.string.audio_tts_hint))
        }
        WithTooltip(stringResource(R.string.action_move_up)) {
            TextButton(onClick = { onMove(-1) }, enabled = index > 0) { Text("↑") }
        }
        WithTooltip(stringResource(R.string.action_move_down)) {
            TextButton(onClick = { onMove(1) }, enabled = !isLast) { Text("↓") }
        }
        if (isOffline) {
            TooltipIconButton(
                if (source.enabled) R.drawable.ic_visibility else R.drawable.ic_visibility_off,
                stringResource(if (source.enabled) R.string.audio_source_disable else R.string.audio_source_enable),
                onClick = onToggleEnabled,
            )
        } else {
            TooltipIconButton(R.drawable.ic_delete, stringResource(R.string.action_delete), onClick = onDelete)
        }
    }
}

@Composable
private fun RegionRow(index: Int, region: AudioRegion, isLast: Boolean, onMove: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${index + 1}. ${regionName(region)}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        WithTooltip(stringResource(R.string.action_move_up)) {
            TextButton(onClick = { onMove(-1) }, enabled = index > 0) { Text("↑") }
        }
        WithTooltip(stringResource(R.string.action_move_down)) {
            TextButton(onClick = { onMove(1) }, enabled = !isLast) { Text("↓") }
        }
    }
}

@Composable
private fun regionName(region: AudioRegion): String = when (region.id) {
    "us" -> stringResource(R.string.audio_region_us)
    "uk" -> stringResource(R.string.audio_region_uk)
    "latam" -> stringResource(R.string.audio_region_latin_america)
    "es" -> stringResource(R.string.audio_region_spain)
    "fr" -> stringResource(R.string.audio_region_france)
    "ca" -> stringResource(R.string.audio_region_canada)
    "de" -> stringResource(R.string.audio_region_germany)
    "at" -> stringResource(R.string.audio_region_austria)
    "ch" -> stringResource(R.string.audio_region_switzerland)
    "br" -> stringResource(R.string.audio_region_brazil)
    "pt" -> stringResource(R.string.audio_region_portugal)
    "cls" -> stringResource(R.string.audio_region_classical)
    "ecc" -> stringResource(R.string.audio_region_ecclesiastical)
    AudioRegion.OTHER.id -> stringResource(R.string.audio_region_other)
    else -> region.id.uppercase()
}

/** Plays what each source has for a sample word. */
@Composable
private fun TestPanel(
    viewModel: AudioSettingsViewModel,
    packsById: Map<String, InstalledOfflineAudio>,
    offlinePackCount: Int,
) {
    val word by viewModel.testWord.collectAsStateWithLifecycle()
    val tests by viewModel.tests.collectAsStateWithLifecycle()
    val played by viewModel.played.collectAsStateWithLifecycle()
    val defaultOfflineLabel = stringResource(R.string.audio_pack_title)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = word,
            onValueChange = { viewModel.testWord.value = it },
            label = { Text(stringResource(R.string.audio_test_word)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = doneClearsFocus(),
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = viewModel::testAll) { Text(stringResource(R.string.audio_test)) }
    }
    tests.forEachIndexed { index, test ->
        Column(modifier = Modifier.padding(top = 4.dp)) {
            val heading = if (test.source.type == AudioSourceType.OFFLINE_COLLECTION) {
                val pack = packsById[test.source.collectionId]
                val subLabel = OfflineAudioOrdering.subSourceLabel(test.source.subSource)
                val collectionLabel = pack?.let {
                    OfflineAudioOrdering.offlinePopupSourceLabel(it.collection.name, offlinePackCount, defaultOfflineLabel)
                } ?: defaultOfflineLabel
                listOfNotNull(subLabel, collectionLabel).joinToString(" · ")
            } else {
                stringResource(test.source.type.label)
            }
            Text(
                "${index + 1}. $heading",
                style = MaterialTheme.typography.bodyMedium,
            )
            when {
                test.loading -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = AccentDefaults.progress)
                test.error != null -> {
                    Text(
                        stringResource(R.string.audio_test_failed, audioErrorText(test.error, test.source)),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (localNetworkMissing(LocalContext.current, test.source.url)) LocalNetworkAllowButton()
                }
                test.candidates.isEmpty() -> Hint(stringResource(R.string.audio_test_none))
                else -> test.candidates.forEach { candidate ->
                    CandidateRow(candidate, played.candidateId == candidate.id && played.sourceIndex == index, played.missing) {
                        viewModel.play(candidate, index)
                    }
                }
            }
        }
    }
}

@Composable
private fun CandidateRow(candidate: AudioCandidate, playedNow: Boolean, missing: Boolean, onPlay: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .padding(vertical = 2.dp),
    ) {
        Text("▶", color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 8.dp))
        Text(
            candidate.name.ifEmpty { hostOf(candidate.url).ifEmpty { stringResource(candidate.source.type.label) } },
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (playedNow && missing) {
            Text(
                stringResource(if (candidate.isSpeech) R.string.audio_test_no_voice else R.string.audio_test_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * Adds or edits a source; "Test" asks the source for the test word and plays its first clip. The kinds offered are
 * those that have [language]'s recordings.
 */
@Composable
private fun SourceDialog(
    initial: AudioSource,
    language: Language,
    viewModel: AudioSettingsViewModel,
    onDismiss: () -> Unit,
    onSave: (AudioSource) -> Unit,
) {
    val askLocalNetwork = rememberLocalNetworkAsk()
    var type by remember { mutableStateOf(initial.type) }
    var url by remember { mutableStateOf(initial.url) }
    var menu by remember { mutableStateOf(false) }
    val test by viewModel.dialogTest.collectAsStateWithLifecycle()
    val played by viewModel.played.collectAsStateWithLifecycle()
    val source = AudioSource(type, if (type.hasUrl) url.trim() else "")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.audio_source_dialog)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(type.label), textAlign = TextAlign.Center)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        AudioSourceType.entries.filter { it != AudioSourceType.OFFLINE_COLLECTION && it.covers(language) }.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(stringResource(option.label)) },
                                onClick = {
                                    menu = false
                                    type = option
                                    viewModel.clearDialogTest()
                                },
                            )
                        }
                    }
                }
                if (type.hasUrl) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text(stringResource(R.string.audio_url_template)) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        keyboardActions = doneClearsFocus(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Hint(
                        stringResource(
                            if (type == AudioSourceType.CUSTOM_JSON) R.string.audio_url_json_hint else R.string.audio_url_hint,
                        ),
                    )
                }
                if (type == AudioSourceType.TEXT_TO_SPEECH) Hint(stringResource(R.string.audio_tts_hint))
                test?.let { result ->
                    Text(
                        when {
                            result.loading -> stringResource(R.string.audio_test_running)
                            result.error != null -> stringResource(R.string.audio_test_failed, audioErrorText(result.error, result.source))
                            result.candidates.isEmpty() -> stringResource(R.string.audio_test_none)
                            played.sourceIndex == -1 && played.missing -> stringResource(
                                if (type == AudioSourceType.TEXT_TO_SPEECH) R.string.audio_test_no_voice else R.string.audio_test_none,
                            )
                            else -> stringResource(R.string.audio_test_found, result.candidates.size)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (result.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(source) }, enabled = !type.hasUrl || url.isNotBlank()) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    askLocalNetwork(source.url)
                    viewModel.testInDialog(source)
                }, enabled = !type.hasUrl || url.isNotBlank()) {
                    Text(stringResource(R.string.audio_test))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

/** The slider moves freely; the setting is written when the finger is lifted. */
@Composable
private fun VolumeRow(volume: Int, onChange: (Int) -> Unit) {
    var value by remember(volume) { mutableStateOf(volume.toFloat()) }
    Column {
        Text(stringResource(R.string.audio_volume, value.toInt()), style = MaterialTheme.typography.labelLarge)
        Slider(
            value = value,
            onValueChange = { value = it },
            onValueChangeFinished = { onChange(value.toInt()) },
            valueRange = 0f..100f,
            colors = AccentDefaults.sliderColors(),
        )
    }
}

private fun hostOf(url: String): String = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()
