package com.vpr.screenlate.dictionaries

import android.os.SystemClock
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import com.vpr.screenlate.ui.components.Hint
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.languageName
import com.vpr.screenlate.core.common.settings.DownloadSourcePreference
import com.vpr.screenlate.dictionary.api.FrequencySort
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker
import com.vpr.screenlate.dictionary.api.imports.DictionaryReset
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryUpdate
import com.vpr.screenlate.dictionary.api.registry.displayTitle
import com.vpr.screenlate.dictionary.api.registry.formatDictionaryDisplayTitle
import com.vpr.screenlate.dictionary.api.registry.isLastTermDictionary
import com.vpr.screenlate.languages.LanguageCard
import com.vpr.screenlate.languages.dictionaryStrings
import com.vpr.screenlate.ui.components.BackButton
import com.vpr.screenlate.ui.components.ReorderableColumn
import com.vpr.screenlate.ui.components.IconButtonProgress
import com.vpr.screenlate.ui.components.Segments
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.listSeparator
import com.vpr.screenlate.ui.components.ownDirection
import com.vpr.screenlate.ui.theme.AccentDefaults
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.delay

/** Installed dictionaries (order, enable, delete), running imports and the download catalog. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DictionariesScreen(
    onBack: () -> Unit,
    onOpenYomitanImport: () -> Unit,
    onOpenLanguages: () -> Unit,
    viewModel: DictionariesViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val importError by viewModel.importError.collectAsStateWithLifecycle()
    val updateCheck by viewModel.updateState.collectAsStateWithLifecycle()
    val integrityState by viewModel.integrityState.collectAsStateWithLifecycle()
    val resetPhase by viewModel.resetPhase.collectAsStateWithLifecycle()
    val resetError by viewModel.resetError.collectAsStateWithLifecycle()
    val resetGaveUp by viewModel.resetGaveUp.collectAsStateWithLifecycle()
    val deleteError by viewModel.deleteError.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<DictionaryEntity?>(null) }
    var editingLanguages by remember { mutableStateOf<DictionaryEntity?>(null) }
    val askNotifications = rememberImportNotificationsAsk()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            askNotifications()
            viewModel.importFrom(uri)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.dictionaries_title)) },
                navigationIcon = {
                    BackButton(onBack)
                },
                actions = {
                    // No reset button: each dictionary is deleted on its own. A reset an earlier version left
                    // unfinished still completes at start-up and shows here.
                    if (resetPhase != null) IconButtonProgress(stringResource(R.string.reset_dictionaries_busy))
                },
            )
        },
    ) { padding ->
        val interfaceLanguage = LocalConfiguration.current.locales[0].language
        val turnedOn = remember(state.languages) { state.languages.map { it.code } }
        val tasks = remember(state.tasks) { taskItems(state.tasks) }
        val download = remember(askNotifications, viewModel) {
            { item: CatalogItem ->
                askNotifications()
                val outdated = item.outdated
                if (outdated != null) viewModel.replace(item.entry, outdated) else viewModel.download(item.entry)
            }
        }
        val offline = state.offlineMode
        val waitingForNetwork = state.waitingForNetwork
        val card = @Composable { item: CatalogItem ->
            CatalogCard(
                item,
                noNetwork = item.task?.let { it.id in waitingForNetwork } == true,
                offline = offline,
                onDownload = download,
                onCancel = viewModel::cancel,
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            formItem("dictionary-actions") {
                // The installs that follow show as an import task.
                if (resetPhase == DictionaryReset.Phase.DELETING) {
                    Text(stringResource(R.string.reset_dictionaries_running))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AccentDefaults.progress)
                }
                if (resetGaveUp && resetPhase == null) {
                    NoticeCard(stringResource(R.string.reset_dictionaries_gave_up_text), viewModel::dismissResetGaveUp)
                }
                resetError?.let { error ->
                    ErrorCard(stringResource(R.string.reset_dictionaries_failed, error), viewModel::dismissResetError)
                }
                deleteError?.let { error ->
                    ErrorCard(stringResource(R.string.dictionaries_delete_failed, error), viewModel::dismissDeleteError)
                }
                OutlinedButton(onClick = { picker.launch(ARCHIVE_TYPES) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.dictionaries_import_file))
                }

                OutlinedButton(onClick = onOpenYomitanImport, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.dictionaries_import_yomitan_backup), textAlign = TextAlign.Center)
                }
                OutlinedButton(
                    onClick = viewModel::checkUpdates,
                    enabled = !state.offlineMode && (updateCheck?.updates != null || updateCheck == null),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.dictionaries_check_updates), textAlign = TextAlign.Center)
                }
                if (state.offlineMode) {
                    Hint(stringResource(R.string.dictionaries_check_updates_offline))
                }
                updateCheck?.let { check ->
                    UpdatesCard(
                        check,
                        turnedOn = turnedOn,
                        onUpdate = { items, models ->
                            askNotifications()
                            viewModel.update(items, models)
                        },
                    )
                }

                importError?.let { error ->
                    ErrorCard(stringResource(R.string.dictionaries_import_failed, error), viewModel::dismissImportError)
                }
            }
            items(tasks, key = { "task:${it.key}" }, contentType = { if (it is TaskItem.Waiting) "waiting" else "task" }) { item ->
                when (item) {
                    is TaskItem.Waiting -> WaitingTasksCard(
                        item.tasks,
                        state.taskNames,
                        noNetwork = item.tasks.any { it.id in state.waitingForNetwork },
                        onCancel = viewModel::cancel,
                        onCancelAll = { viewModel.cancelAll(item.tasks) },
                    )
                    is TaskItem.One -> TaskCard(
                        item.task,
                        name = state.taskNames[item.task.id] ?: formatDictionaryDisplayTitle(item.task.name),
                        noNetwork = item.task.id in state.waitingForNetwork,
                        onDismiss = { viewModel.dismiss(item.task) },
                        onCancel = { viewModel.cancel(item.task) },
                        onResume = {
                            askNotifications()
                            viewModel.resume(item.task)
                        },
                        onRetryBundled = {
                            askNotifications()
                            viewModel.retryBundledInstall(item.task)
                        },
                    )
                }
            }
            item("import-notifications") { ImportNotificationsCard() }

            // The first opening in a process has no last state: the lists wait in place instead of empty sections.
            if (!state.loaded) {
                item("loading") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = AccentDefaults.progress)
                    }
                }
                return@LazyColumn
            }
            formItem("installed-header") {
                if (state.profiles.several) {
                    LanguageCard(
                        state.profiles,
                        state.shown,
                        viewModel::show,
                        hint = stringResource(R.string.dictionaries_languages_hint),
                    )
                }
                SectionTitle(stringResource(R.string.dictionaries_installed))
                if (state.all.isNotEmpty()) {
                    OutlinedButton(
                        onClick = viewModel::checkIntegrity,
                        enabled = integrityState !is IntegrityCheckState.Checking,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.dictionaries_check_integrity), textAlign = TextAlign.Center)
                    }
                    integrityState?.let { check ->
                        IntegrityCheckCard(
                            state = check,
                            offlineMode = state.offlineMode,
                            repairingIds = state.repairingIds,
                            onRepair = { dictionary ->
                                askNotifications()
                                viewModel.repairDictionary(dictionary)
                            },
                            onRepairAll = { items ->
                                askNotifications()
                                viewModel.repairAll(items)
                            },
                            onDismiss = viewModel::dismissIntegrityCheck,
                        )
                    }
                }
                if (state.installed.isEmpty()) {
                    Text(stringResource(R.string.dictionaries_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(
                        stringResource(R.string.dictionaries_order_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val allDictionaries = state.all
            state.installed.forEach { section ->
                // ReorderableColumn needs the whole section to track the dragged card and its siblings.
                formItem("installed:${section.kind}") {
                    SubsectionTitle(stringResource(sectionLabel(section.kind, state.shown.code)))
                    if (section.kind == DictionaryKind.FREQUENCY) {
                        val missingFiles = state.withoutFiles
                        val rankBasedCount = remember(section.dictionaries, missingFiles) {
                            section.dictionaries.count {
                                it.enabled && it.id !in missingFiles && FrequencySort.isRankBased(it.frequencyMode)
                            }
                        }
                        if (rankBasedCount >= 2) {
                            AggregateFrequencySortCard(
                                selectedId = state.sortDictionaryId,
                                onSelect = viewModel::setSortMode,
                            )
                        }
                    }
                    ReorderableColumn(
                        items = section.dictionaries,
                        key = { it.id },
                        onReorder = viewModel::reorder,
                        spacing = 8.dp,
                    ) { dictionary, handle, dragging ->
                        DictionaryCard(
                            dictionary = dictionary,
                            handle = handle,
                            dragging = dragging,
                            onEnabledChange = { on ->
                                if (!on && dictionary.isLastTermDictionary(allDictionaries, state.languages) { it.id !in state.withoutFiles }) {
                                    Toast.makeText(context, R.string.dictionaries_last_term, Toast.LENGTH_LONG).show()
                                } else {
                                    viewModel.setEnabled(dictionary, on)
                                }
                            },
                            onDelete = {
                                if (dictionary.isLastTermDictionary(allDictionaries, state.languages) { it.id !in state.withoutFiles }) {
                                    Toast.makeText(context, R.string.dictionaries_last_term, Toast.LENGTH_LONG).show()
                                } else {
                                    pendingDelete = dictionary
                                }
                            },
                            onEditLanguages = { editingLanguages = dictionary },
                            links = state.links[dictionary.id],
                            remoteHosts = state.remoteCss[dictionary.title].orEmpty(),
                            damaged = dictionary.id in state.withoutFiles,
                            repairEnabled = dictionary.id !in state.repairingIds && canRepairDictionary(
                                dictionary.id in state.bundledRepairableIds,
                                dictionary.id in state.repairableIds,
                                state.offlineMode,
                            ),
                            repairLabel = if (dictionary.id in state.bundledRepairableIds) {
                                R.string.dictionaries_repair
                            } else {
                                R.string.problems_download_again
                            },
                            onRepair = if (dictionary.id in state.repairableIds) {
                                {
                                    askNotifications()
                                    viewModel.repairDictionary(dictionary)
                                }
                            } else {
                                null
                            },
                            sort = if (section.kind == DictionaryKind.FREQUENCY) {
                                SortChoice(dictionary.id == state.sortDictionaryId) { viewModel.setSortDictionary(dictionary) }
                            } else {
                                null
                            },
                        )
                    }
                }
            }

            if (state.others.isNotEmpty()) item("other-languages") { OtherLanguagesCard(state.others, onOpenLanguages) }

            formItem("catalog-header") {
                SectionTitle(stringResource(R.string.dictionaries_catalog))
                Hint(stringResource(R.string.dictionaries_catalog_third_party))
                if (state.offlineMode) {
                    com.vpr.screenlate.ui.components.OfflineNoticeCard(
                        message = stringResource(R.string.dictionaries_catalog_offline_notice),
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                DownloadSourceSection(
                    selected = state.downloadSource,
                    onSelect = viewModel::setDownloadSource,
                )
            }
            state.catalog.forEach { group ->
                item("catalog-language:${group.sourceLanguage}", contentType = "catalog-language") {
                    SubsectionTitle(titledLanguageName(group.sourceLanguage))
                }
                val layout = group.layout(interfaceLanguage)
                catalogSections(layout.main, group.sourceLanguage, interfaceLanguage, card = card)
                if (layout.otherTargets.isNotEmpty()) {
                    val key = group.otherTargetsKey()
                    val open = catalogOpen[key] ?: layout.otherTargetsOpenByDefault(interfaceLanguage)
                    item("catalog-other:$key", contentType = "catalog-section") {
                        CatalogSectionHeader(
                            stringResource(R.string.dictionaries_catalog_other_targets),
                            layout.otherTargets.size,
                            open,
                        ) { catalogOpen[key] = !open }
                    }
                    if (open) {
                        catalogSections(layout.otherTargets, group.sourceLanguage, interfaceLanguage, indent = 16.dp, card = card)
                    }
                }
                if (layout.kinds.isNotEmpty()) {
                    formItem("catalog-supplementary:${group.sourceLanguage}") {
                        if (layout.main.isNotEmpty() || layout.otherTargets.isNotEmpty()) HorizontalDivider(Modifier.padding(top = 4.dp))
                        Text(
                            stringResource(R.string.dictionaries_catalog_supplementary),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    catalogSections(layout.kinds, group.sourceLanguage, interfaceLanguage, card = card)
                }
            }
        }
    }

    editingLanguages?.let { dictionary ->
        DictionaryLanguagesDialog(
            dictionary = dictionary,
            onSave = { source, target ->
                viewModel.setLanguages(dictionary, source, target)
                editingLanguages = null
            },
            onDismiss = { editingLanguages = null },
        )
    }

    pendingDelete?.let { dictionary ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.dictionaries_delete_title)) },
            text = { Text(stringResource(R.string.dictionaries_delete_message, dictionary.displayTitle())) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(dictionary)
                    pendingDelete = null
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun DownloadSourceSection(
    selected: DownloadSourcePreference,
    onSelect: (DownloadSourcePreference) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.dictionaries_download_source_label), style = MaterialTheme.typography.titleSmall)
        Segments(
            options = DownloadSourcePreference.entries,
            selected = selected,
            label = { option ->
                when (option) {
                    DownloadSourcePreference.ORIGINAL_FIRST -> stringResource(R.string.dictionaries_download_source_original)
                    DownloadSourcePreference.SCREENLATE_FIRST -> stringResource(R.string.dictionaries_download_source_screenlate)
                }
            },
            onSelect = onSelect,
        )
        Hint(
            stringResource(
                when (selected) {
                    DownloadSourcePreference.ORIGINAL_FIRST -> R.string.dictionaries_download_source_hint_original
                    DownloadSourcePreference.SCREENLATE_FIRST -> R.string.dictionaries_download_source_hint_screenlate
                },
            ),
        )
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = modifier.padding(top = 8.dp))
}

private fun LazyListScope.formItem(key: String, content: @Composable () -> Unit) {
    item(key) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/**
 * Catalog sections the user opened or closed, by [CatalogSection.key], while the app's process lives; the others
 * follow [CatalogSection.openByDefault].
 */
private val catalogOpen = mutableStateMapOf<String, Boolean>()

/** Each section as a header, with its cards while it is open; [indent] shifts both, under an enclosing header. */
private fun LazyListScope.catalogSections(
    sections: List<CatalogSection>,
    sourceLanguage: String,
    interfaceLanguage: String,
    indent: Dp = 0.dp,
    card: @Composable (CatalogItem) -> Unit,
) {
    sections.forEach { section ->
        val key = section.key(sourceLanguage)
        val open = catalogOpen[key] ?: section.openByDefault(interfaceLanguage)
        item("catalog-section:$key", contentType = "catalog-section") {
            CatalogSectionHeader(
                catalogSectionLabel(section, sourceLanguage),
                section.items.size,
                open,
                Modifier.padding(start = indent),
            ) { catalogOpen[key] = !open }
        }
        if (open) {
            items(section.items, key = { "catalog-entry:$key:${it.entry.id}" }, contentType = { "catalog-entry" }) { item ->
                Box(Modifier.padding(start = indent)) { card(item) }
            }
        }
    }
}

/** A catalog section's [label] with its [count]; a tap opens or closes it. */
@Composable
private fun CatalogSectionHeader(label: String, count: Int, open: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(if (open) R.string.dictionaries_tasks_hide else R.string.dictionaries_tasks_show), onClick = onToggle)
            .padding(vertical = 4.dp),
    ) {
        Text(
            "$label · $count",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painterResource(R.drawable.ic_expand_more),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.rotate(if (open) 180f else 0f),
        )
    }
}

@Composable
private fun SubsectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
}

/** A language's name in the interface language, capitalized for a heading. */
private fun titledLanguageName(code: String): String =
    languageName(code).replaceFirstChar { it.titlecase(Locale.getDefault()) }

@Composable
private fun catalogSectionLabel(section: CatalogSection, sourceLanguage: String): String = when (section.kind) {
    DictionaryKind.TERM -> section.targetLanguage
        ?.let(::titledLanguageName)
        ?: stringResource(R.string.dictionaries_kind_term)
    else -> stringResource(kindLabel(section.kind, sourceLanguage))
}

/** The heading of installed dictionaries of one kind, for the language with [code]. */
private fun sectionLabel(kind: DictionaryKind, code: String): Int =
    if (kind == DictionaryKind.TERM) R.string.dictionaries_section_terms else kindLabel(kind, code)

/** The dictionaries and recognition models of languages that are not turned on, counted; the Languages screen lists them. */
@Composable
private fun OtherLanguagesCard(others: List<OtherLanguage>, onOpenLanguages: () -> Unit) {
    val context = LocalContext.current
    val count = others.sumOf { it.dictionaries.size }
    // A model several such languages list is counted once.
    val models = others.flatMap { it.models }.distinctBy { it.id }
    val bytes = others.map { it.bytes }.takeIf { it.all { size -> size != null } }?.sumOf { it!! }?.plus(models.sumOf { it.bytes })
    val formattedBytes = remember(context, bytes) { bytes?.let { Formatter.formatShortFileSize(context, it) } }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
            Text(stringResource(R.string.dictionaries_other_languages), style = MaterialTheme.typography.titleMedium)
            Text(
                listOfNotNull(
                    others.joinToString(listSeparator()) { languageName(it.code) },
                    pluralStringResource(R.plurals.dictionaries_other_language_count, count, count).takeIf { count > 0 },
                    pluralStringResource(R.plurals.languages_model_count, models.size, models.size).takeIf { models.isNotEmpty() },
                    formattedBytes,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.dictionaries_other_languages_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenLanguages) { Text(stringResource(R.string.languages_open)) }
        }
    }
}

// `handle` goes on the drag handle, not on the card, so it is not the conventional `modifier` parameter.
@Suppress("ModifierParameter")
@Composable
private fun DictionaryCard(
    dictionary: DictionaryEntity,
    /** Null for a card outside the ordered list, which has no handle. */
    handle: Modifier?,
    dragging: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onEditLanguages: () -> Unit,
    links: DictionaryLinks?,
    remoteHosts: List<String> = emptyList(),
    damaged: Boolean = false,
    repairEnabled: Boolean = true,
    repairLabel: Int = R.string.dictionaries_repair,
    onRepair: (() -> Unit)? = null,
    sort: SortChoice? = null,
) {
    var expanded by rememberSaveable(dictionary.id) { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = if (dragging) 8.dp else 0.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = if (handle == null) 16.dp else 0.dp, end = 4.dp),
        ) {
            if (handle != null) {
                Icon(
                    painterResource(R.drawable.ic_drag_handle),
                    contentDescription = stringResource(R.string.dictionaries_reorder),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = handle.padding(12.dp),
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { expanded = !expanded }
                    .padding(vertical = 12.dp),
            ) {
                Text(dictionary.displayTitle(), style = MaterialTheme.typography.bodyLarge)
                Text(
                    subtitle(dictionary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (remoteHosts.isNotEmpty()) {
                    Text(
                        stringResource(R.string.dictionaries_remote_css, remoteHosts.joinToString(listSeparator())),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (damaged) {
                    Text(
                        stringResource(R.string.dictionaries_damaged_status),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (onRepair != null) {
                        OutlinedButton(onClick = onRepair, enabled = repairEnabled, modifier = Modifier.padding(top = 4.dp)) {
                            Text(stringResource(repairLabel))
                        }
                    } else {
                        Hint(stringResource(R.string.problems_import_again))
                    }
                }
                if (sort != null && dictionary.enabled) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = sort.selected, onClick = sort.onSelect, colors = AccentDefaults.radioButtonColors())
                        Text(stringResource(R.string.dictionaries_sort_by), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Switch(checked = dictionary.enabled, onCheckedChange = onEnabledChange, colors = AccentDefaults.switchColors())
            TooltipIconButton(R.drawable.ic_delete, stringResource(R.string.action_delete), onClick = onDelete)
        }
        if (expanded) {
            Column(
                modifier = Modifier.padding(start = 48.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${stringResource(R.string.dictionaries_languages)}: " +
                            subtitle(dictionary).ifEmpty { stringResource(R.string.dictionaries_language_none) },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onEditLanguages) { Text(stringResource(R.string.dictionaries_languages_edit)) }
                }
                DetailLine(R.string.dictionaries_version, dictionary.revision)
                DetailLine(R.string.dictionaries_author, dictionary.author)
                DetailLine(R.string.dictionaries_counts, counts(dictionary))
                dictionary.description?.let { Text(ownDirection(it), style = MaterialTheme.typography.bodySmall) }
                dictionary.attribution?.let {
                    Text(ownDirection(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (links != null && !links.isEmpty) LinkButtons(links)
            }
        }
    }
}

/** Opens the dictionary's website or its download in the browser. */
@Composable
private fun LinkButtons(links: DictionaryLinks) {
    val uriHandler = LocalUriHandler.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        links.website?.let { url ->
            OutlinedButton(onClick = { runCatching { uriHandler.openUri(url) } }) {
                Text(stringResource(R.string.dictionaries_website))
            }
        }
        links.download?.let { url ->
            OutlinedButton(onClick = { runCatching { uriHandler.openUri(url) } }) {
                Text(stringResource(R.string.dictionaries_download_link))
            }
        }
    }
}

/** The "sort by this dictionary" radio of a frequency dictionary; equal choices let its card skip an update. */
private data class SortChoice(val selected: Boolean, val onSelect: () -> Unit)

/** Aggregate frequency sort choices (harmonic mean and average) shown when 2+ rank-based frequency dictionaries are on. */
@Composable
private fun AggregateFrequencySortCard(selectedId: Long?, onSelect: (Long) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(FrequencySort.HARMONIC_ID) },
            ) {
                RadioButton(
                    selected = selectedId == FrequencySort.HARMONIC_ID,
                    onClick = { onSelect(FrequencySort.HARMONIC_ID) },
                    colors = AccentDefaults.radioButtonColors(),
                )
                Text(stringResource(R.string.dictionaries_sort_harmonic), style = MaterialTheme.typography.bodyMedium)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(FrequencySort.AVERAGE_ID) },
            ) {
                RadioButton(
                    selected = selectedId == FrequencySort.AVERAGE_ID,
                    onClick = { onSelect(FrequencySort.AVERAGE_ID) },
                    colors = AccentDefaults.radioButtonColors(),
                )
                Text(stringResource(R.string.dictionaries_sort_average), style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                stringResource(R.string.dictionaries_sort_aggregate_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun UpdatesCard(check: UpdateCheck, turnedOn: List<String>, onUpdate: (List<DictionaryUpdate>, List<ModelUpdate>) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val updates = check.updates
            when {
                updates == null -> {
                    Text(stringResource(R.string.dictionaries_checking_updates))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AccentDefaults.progress)
                }
                updates.isEmpty() && check.models.isEmpty() -> Text(stringResource(R.string.dictionaries_up_to_date))
                else -> {
                    updates.forEach { update ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(update.dictionary.displayTitle(), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${update.dictionary.revision} → ${update.revision}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { onUpdate(listOf(update), emptyList()) }) {
                                Text(stringResource(R.string.dictionaries_update))
                            }
                        }
                    }
                    check.models.forEach { update ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(update.entry.displayTitle(), style = MaterialTheme.typography.bodyLarge)
                                // Model versions are build hashes; the size says more. A model many languages read with
                                // names the turned-on ones.
                                val languages = update.languages.filter { it in turnedOn }.ifEmpty { update.languages }
                                Text(
                                    (languages.map(::languageName) + Formatter.formatShortFileSize(LocalContext.current, update.entry.downloadBytes))
                                        .joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { onUpdate(emptyList(), listOf(update)) }) {
                                Text(stringResource(R.string.dictionaries_update))
                            }
                        }
                    }
                    if (updates.size + check.models.size > 1) {
                        Button(onClick = { onUpdate(updates, check.models) }, modifier = Modifier.fillMaxWidth(), colors = AccentDefaults.buttonColors()) {
                            Text(stringResource(R.string.dictionaries_update_all), textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IntegrityCheckCard(
    state: IntegrityCheckState,
    offlineMode: Boolean,
    repairingIds: Set<Long>,
    onRepair: (DictionaryEntity) -> Unit,
    onRepairAll: (List<DamagedDictionary>) -> Unit,
    onDismiss: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                IntegrityCheckState.Checking -> {
                    Text(stringResource(R.string.dictionaries_checking_integrity))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AccentDefaults.progress)
                }
                is IntegrityCheckState.Failed -> {
                    Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.action_ok))
                    }
                }
                is IntegrityCheckState.Done -> {
                    if (state.damaged.isEmpty()) {
                        Text(stringResource(R.string.dictionaries_integrity_ok, state.checkedCount))
                    } else {
                        Text(
                            stringResource(R.string.dictionaries_integrity_damaged_title, state.damaged.size),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    if (state.verifiedCount > 0) {
                        Text(
                            stringResource(R.string.dictionaries_integrity_sha_count, state.verifiedCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.legacyBaselinedCount > 0) {
                        Text(
                            stringResource(R.string.dictionaries_integrity_legacy_count, state.legacyBaselinedCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    state.damaged.forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.dictionary.displayTitle(), style = MaterialTheme.typography.bodyLarge)
                                if (!item.bundledAvailable && item.catalogEntry == null) {
                                    Text(
                                        stringResource(R.string.problems_import_again),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (item.bundledAvailable || item.catalogEntry != null) {
                                TextButton(
                                    onClick = { onRepair(item.dictionary) },
                                    enabled = item.dictionary.id !in repairingIds &&
                                        canRepairDictionary(item.bundledAvailable, item.catalogEntry != null, offlineMode),
                                ) {
                                    Text(
                                        stringResource(
                                            if (item.bundledAvailable) R.string.dictionaries_repair else R.string.problems_download_again,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    val repairable = state.damaged.filter {
                        it.dictionary.id !in repairingIds &&
                            canRepairDictionary(it.bundledAvailable, it.catalogEntry != null, offlineMode)
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        if (repairable.size > 1) {
                            Button(
                                onClick = { onRepairAll(repairable) },
                                colors = AccentDefaults.buttonColors(),
                            ) {
                                Text(stringResource(R.string.dictionaries_repair_all))
                            }
                        }
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.action_ok))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailLine(label: Int, value: String?) {
    if (value.isNullOrBlank()) return
    Text("${stringResource(label)}: $value", style = MaterialTheme.typography.bodySmall)
}

private fun subtitle(dictionary: DictionaryEntity): String {
    val languages = listOfNotNull(dictionary.sourceLanguage, dictionary.targetLanguage).joinToString(" → ")
    return languages
}

@Composable
private fun counts(dictionary: DictionaryEntity): String {
    val strings = dictionaryStrings(dictionary.sourceLanguage)
    return listOfNotNull(
        dictionary.termCount.takeIf { it > 0 }?.let { stringResource(R.string.dictionaries_count_terms, it) },
        dictionary.frequencyCount.takeIf { it > 0 }?.let { stringResource(R.string.dictionaries_count_frequencies, it) },
        dictionary.pitchCount.takeIf { it > 0 }?.let { stringResource(strings.pitchCount, it) },
        dictionary.kanjiCount.takeIf { it > 0 }?.let { stringResource(strings.kanjiCount, it) },
        dictionary.mediaCount.takeIf { it > 0 }?.let { stringResource(R.string.dictionaries_count_media, it) },
    ).joinToString(listSeparator())
}

/** The name of a kind of dictionary for the language with [code]: pitch accent or pronunciation, kanji or characters. */
private fun kindLabel(kind: DictionaryKind, code: String?): Int = when (kind) {
    DictionaryKind.TERM -> R.string.dictionaries_kind_term
    DictionaryKind.FREQUENCY -> R.string.dictionaries_kind_frequency
    DictionaryKind.PITCH -> dictionaryStrings(code).pitchKind
    DictionaryKind.KANJI -> dictionaryStrings(code).kanjiKind
}

@Composable
private fun TaskCard(
    task: ImportTask,
    name: String,
    noNetwork: Boolean,
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
    onResume: () -> Unit,
    onRetryBundled: () -> Unit,
) {
    if (task.state == ImportTask.State.FAILED) {
        if (task.paused) {
            ErrorCard(stringResource(R.string.dictionaries_bundled_paused), onDismiss, onRetry = onRetryBundled)
            return
        }
        val shortage = task.shortage
        val message = if (task.interrupted) {
            stringResource(R.string.dictionaries_import_interrupted, name.ifEmpty { stringResource(R.string.dictionaries_bundled) })
        } else if (shortage != null) {
            val context = LocalContext.current
            stringResource(
                R.string.dictionaries_import_no_space,
                name,
                Formatter.formatShortFileSize(context, shortage.neededBytes),
                Formatter.formatShortFileSize(context, shortage.freeBytes),
            )
        } else {
            val shown = name.ifEmpty { stringResource(R.string.dictionaries_bundled) }
            val error = if (task.connectionLost) stringResource(R.string.dictionaries_connection_lost) else task.error
            // The name tells which of several queued imports failed, e.g. after "Update all".
            if (error != null) {
                val text = if (task.downloadStopped) R.string.dictionaries_download_stopped else R.string.dictionaries_import_failed_named
                stringResource(text, shown, error)
            } else {
                stringResource(R.string.dictionaries_import_failed, shown)
            }
        }
        if (task.resumable) {
            // A stopped download: Cancel deletes what it got, Resume continues it.
            ErrorCard(
                message,
                onDismiss = onDismiss,
                onRetry = onResume,
                dismissLabel = stringResource(R.string.action_cancel),
                retryLabel = stringResource(R.string.action_resume),
            )
        } else {
            ErrorCard(message, onDismiss)
        }
        return
    }
    val shown = name.ifEmpty { stringResource(R.string.dictionaries_bundled) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val status = when (task.state) {
                ImportTask.State.QUEUED -> if (task.retries > 0) {
                    stringResource(R.string.dictionaries_task_retrying, shown, task.retries, DictionaryImportWorker.MAX_RETRIES)
                } else if (noNetwork) {
                    stringResource(R.string.dictionaries_task_no_network, shown)
                } else {
                    stringResource(R.string.dictionaries_task_queued, shown)
                }
                ImportTask.State.DOWNLOADING -> stringResource(R.string.dictionaries_task_downloading, shown)
                ImportTask.State.CHECKING_SPACE -> stringResource(R.string.dictionaries_task_checking_space, shown)
                ImportTask.State.CONVERTING -> stringResource(R.string.dictionaries_task_converting, shown)
                else -> stringResource(R.string.dictionaries_task_importing, shown)
            }
            Text(status, style = MaterialTheme.typography.bodyMedium)
            if (noNetwork && task.retries > 0) NoNetworkLine()
            val percent = task.percent
            if (percent != null) {
                LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(), color = AccentDefaults.progress)
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AccentDefaults.progress)
            }
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    }
}

/** Under a waiting card's title: its downloads wait for a network. */
@Composable
private fun NoNetworkLine() {
    Text(
        stringResource(R.string.dictionaries_stage_no_network),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp, end = 8.dp),
    )
}

/** The tasks that wait for their turn, named in one line; the list shows each with its own Cancel. */
@Composable
private fun WaitingTasksCard(
    tasks: List<ImportTask>,
    names: Map<UUID, String>,
    noNetwork: Boolean,
    onCancel: (ImportTask) -> Unit,
    onCancelAll: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val bundled = stringResource(R.string.dictionaries_bundled)
    val shown = tasks.map { (names[it.id] ?: formatDictionaryDisplayTitle(it.name)).ifEmpty { bundled } }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 4.dp)) {
            val title = if (expanded) {
                stringResource(R.string.dictionaries_tasks_waiting_count, tasks.size)
            } else {
                stringResource(R.string.dictionaries_tasks_waiting, tasks.size, shown.joinToString(listSeparator()))
            }
            Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
            if (noNetwork) NoNetworkLine()
            if (expanded) {
                tasks.forEachIndexed { index, task ->
                    key(task.id) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(shown[index], style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onCancel(task) }) { Text(stringResource(R.string.action_cancel)) }
                        }
                    }
                }
            }
            FlowRow(modifier = Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.dictionaries_tasks_hide else R.string.dictionaries_tasks_show))
                }
                TextButton(onClick = onCancelAll) { Text(stringResource(R.string.dictionaries_tasks_cancel_all)) }
            }
        }
    }
}

/** A problem that stays until the user closes it with ✕ or it is resolved. */
@Composable
private fun NoticeCard(message: String, onClose: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(start = 16.dp)) {
            Text(
                message,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp),
            )
            TooltipIconButton(R.drawable.ic_close, stringResource(R.string.action_close), onClick = onClose)
        }
    }
}

/** An error with a dismiss button; with [onRetry], a "Try again" button too, both below the text. */
@Composable
private fun ErrorCard(
    message: String,
    onDismiss: () -> Unit,
    onRetry: (() -> Unit)? = null,
    dismissLabel: String = stringResource(R.string.action_dismiss),
    retryLabel: String = stringResource(R.string.update_retry),
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        if (onRetry == null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
                Text(
                    message,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 12.dp),
                )
                TextButton(onClick = onDismiss) { Text(dismissLabel) }
            }
        } else {
            Column(modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp)) {
                Text(message, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(end = 8.dp))
                FlowRow(modifier = Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(dismissLabel) }
                    TextButton(onClick = onRetry) { Text(retryLabel) }
                }
            }
        }
    }
}

@Composable
private fun CatalogCard(
    item: CatalogItem,
    noNetwork: Boolean,
    offline: Boolean = false,
    onDownload: (CatalogItem) -> Unit,
    onCancel: (ImportTask) -> Unit,
) {
    val entry = item.entry
    val task = item.task
    // The ring replaces Download at the tap, before the queued task shows up, so a double tap cannot queue it twice.
    var requested by remember { mutableStateOf(false) }
    LaunchedEffect(requested, task != null) {
        if (task != null) {
            requested = false
        } else if (requested) {
            delay(REQUEST_SHOWN_MS)
            requested = false
        }
    }
    // ✕ takes the place of Download, so the second tap of a double tap would cancel at once; it waits a moment first.
    var cancelFrom by remember { mutableLongStateOf(0L) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp)) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(entry.displayTitle(), style = MaterialTheme.typography.bodyLarge)
                val context = LocalContext.current
                val languages = listOfNotNull(entry.sourceLanguage, entry.targetLanguage).joinToString(" → ")
                val downloadSize = remember(context, entry.downloadBytes) {
                    Formatter.formatShortFileSize(context, entry.downloadBytes)
                }
                Text(
                    listOf(languages, downloadSize, entry.license)
                        .filter { it.isNotEmpty() }
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(ownDirection(entry.description()), style = MaterialTheme.typography.bodySmall)
                val outdated = item.outdated
                if (outdated != null && task == null && !requested) {
                    Text(
                        stringResource(R.string.dictionaries_outdated_copy, outdated.revision.ifBlank { outdated.displayTitle() }),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (task != null || requested) {
                    Text(taskStage(task, noNetwork), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            when {
                task != null || requested -> TaskRing(
                    task,
                    onCancel = { if (task != null && SystemClock.uptimeMillis() >= cancelFrom) onCancel(task) },
                )
                item.installed -> Icon(
                    painterResource(R.drawable.ic_check),
                    contentDescription = stringResource(R.string.dictionaries_installed_mark),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(12.dp),
                )
                else -> TooltipIconButton(
                    if (item.outdated != null) R.drawable.ic_update else R.drawable.ic_download,
                    stringResource(if (item.outdated != null) R.string.dictionaries_update else R.string.dictionaries_download),
                    enabled = !offline,
                    onClick = {
                        cancelFrom = SystemClock.uptimeMillis() + CANCEL_GUARD_MS
                        requested = true
                        onDownload(item)
                    },
                )
            }
        }
    }
}

/** Taps on a catalog card's ✕ within this time after its Download was tapped are ignored. */
private const val CANCEL_GUARD_MS = 1_000L

/** How long a tapped Download shows the ring while its task has not shown up; then Download comes back. */
private const val REQUEST_SHOWN_MS = 5_000L

/** What a catalog card's import is doing, with the percent when it is known; null is a download just requested. */
@Composable
private fun taskStage(task: ImportTask?, noNetwork: Boolean): String {
    if (task == null) return stringResource(R.string.dictionaries_stage_queued)
    val stage = stringResource(
        when (task.state) {
            ImportTask.State.QUEUED -> if (noNetwork) R.string.dictionaries_stage_no_network else R.string.dictionaries_stage_queued
            ImportTask.State.DOWNLOADING -> R.string.dictionaries_stage_downloading
            ImportTask.State.CHECKING_SPACE -> R.string.dictionaries_stage_checking_space
            ImportTask.State.CONVERTING -> R.string.dictionaries_stage_converting
            else -> R.string.dictionaries_stage_importing
        },
    )
    val percent = task.percent
    return if (percent != null && task.state != ImportTask.State.QUEUED) {
        stringResource(R.string.dictionaries_stage_percent, stage, percent)
    } else {
        stage
    }
}

/** The import's progress around a ✕ that cancels it; see [ringProgress]. Empty for a download just requested. */
@Composable
private fun TaskRing(task: ImportTask?, onCancel: () -> Unit) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
        val progress = if (task == null) 0f else ringProgress(task)
        val ring = Modifier.size(40.dp)
        val track = MaterialTheme.colorScheme.outlineVariant
        if (progress != null) {
            CircularProgressIndicator(progress = { progress }, modifier = ring, strokeWidth = 3.dp, trackColor = track, color = AccentDefaults.progress)
        } else {
            CircularProgressIndicator(modifier = ring, strokeWidth = 3.dp, trackColor = track, color = AccentDefaults.progress)
        }
        TooltipIconButton(stringResource(R.string.action_cancel), onClick = onCancel) {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_cancel), modifier = Modifier.size(18.dp))
        }
    }
}

/** The filled part of an import's ring: empty while queued, the percent when known, null (spinning) otherwise. */
internal fun ringProgress(task: ImportTask): Float? =
    if (task.state == ImportTask.State.QUEUED) 0f else task.percent?.let { it.coerceIn(0, 100) / 100f }

private val ARCHIVE_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
