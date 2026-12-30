package com.vpr.screenlate.dictionaries

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.languageName
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.DownloadSourcePreference
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.core.ocr.model.InstalledOcrModel
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.dictionary.api.FrequencySort
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.imports.BundledDictionaries
import com.vpr.screenlate.dictionary.api.imports.DictionaryImports
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker
import com.vpr.screenlate.dictionary.api.imports.DictionaryRepair
import com.vpr.screenlate.dictionary.api.imports.DictionaryReset
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryUpdate
import com.vpr.screenlate.dictionary.api.registry.DictionaryUpdates
import com.vpr.screenlate.dictionary.api.registry.isFor
import com.vpr.screenlate.dictionary.api.registry.isReadBy
import com.vpr.screenlate.languages.LeftoverModel
import com.vpr.screenlate.languages.ShownLanguage
import com.vpr.screenlate.languages.leftoverCards
import com.vpr.screenlate.overlay.fonts.CssCheck
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.Collator
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A catalog entry with its state relative to the installed dictionaries and running imports; [task] is its queued or
 * running import, e.g. a download from the catalog or an update. [outdated] is an old copy to replace with the current
 * build ([CatalogEntry.outdatedCopy]); the entry does not count as installed then.
 */
data class CatalogItem(
    val entry: CatalogEntry,
    val installed: Boolean,
    val task: ImportTask? = null,
    val outdated: DictionaryEntity? = null,
)

/** Catalog entries with their installed state and the unfinished import named after each, if any. */
internal fun catalogItems(
    entries: List<CatalogEntry>,
    dictionaries: List<DictionaryEntity>,
    tasks: List<ImportTask>,
): List<CatalogItem> {
    val running = tasks.filter { !it.finished }.associateBy { it.name }
    return entries.map { entry ->
        val copies = dictionaries.filter(entry::matches)
        // A download is named after the entry, an update after the installed dictionary it replaces.
        val task = running[entry.title] ?: copies.firstNotNullOfOrNull { running[it.title] }
        val outdated = entry.outdatedCopy(copies)
        CatalogItem(entry, installed = copies.isNotEmpty() && outdated == null, task = task, outdated = outdated)
    }
}

/** A task's card, or the card the tasks that wait for their turn share. */
internal sealed interface TaskItem {
    val key: Any

    data class One(val task: ImportTask) : TaskItem {
        override val key: Any get() = task.id
    }

    data class Waiting(val tasks: List<ImportTask>) : TaskItem {
        override val key: Any get() = "waiting"
    }
}

/**
 * The cards of [tasks], in their order: two or more that wait for their turn share one card in the place of the
 * first. A download waiting for its retry keeps its own card, which tells so.
 */
/** The queued downloads of [tasks] that wait for a network, as none is up ([online]). */
internal fun waitingForNetwork(tasks: List<ImportTask>, online: Boolean): Set<UUID> =
    if (online) emptySet() else tasks.filter { it.state == ImportTask.State.QUEUED && it.needsNetwork }.mapTo(hashSetOf()) { it.id }

internal fun taskItems(tasks: List<ImportTask>): List<TaskItem> {
    val waiting = tasks.filter { it.state == ImportTask.State.QUEUED && it.retries == 0 }
    if (waiting.size < 2) return tasks.map(TaskItem::One)
    val ids = waiting.mapTo(hashSetOf()) { it.id }
    return tasks.mapNotNull { task ->
        when {
            task.id == waiting.first().id -> TaskItem.Waiting(waiting)
            task.id in ids -> null
            else -> TaskItem.One(task)
        }
    }
}

/**
 * Catalog entries of one kind and language pair. [targetLanguage] is set for term dictionaries only; frequency,
 * pitch and kanji dictionaries are grouped by source language alone.
 */
data class CatalogSection(val kind: DictionaryKind, val targetLanguage: String?, val items: List<CatalogItem>)

data class CatalogGroup(val sourceLanguage: String, val sections: List<CatalogSection>)

/** Names a catalog section of [sourceLanguage] for its open or closed state. */
internal fun CatalogSection.key(sourceLanguage: String): String = "$sourceLanguage/$kind/${targetLanguage.orEmpty()}"

/**
 * Whether a catalog section is open before the user opens or closes it: the translations into the interface language
 * ([interfaceLanguage], its code), and a section with a download under way or an update waiting.
 */
internal fun CatalogSection.openByDefault(interfaceLanguage: String): Boolean =
    (kind == DictionaryKind.TERM && targetLanguage == interfaceLanguage) || items.any { it.task != null || it.outdated != null }

/**
 * A source language's catalog as the page shows it: [main] are the translations into English, into the language
 * itself and into the interface language (and those without a target language), in the catalog's order; [otherTargets]
 * are the other translation languages, under one heading; [kinds] are the frequency, pitch and kanji sections.
 */
internal data class CatalogLayout(
    val main: List<CatalogSection>,
    val otherTargets: List<CatalogSection>,
    val kinds: List<CatalogSection>,
) {
    /** Opens by itself when one of its languages would. */
    fun otherTargetsOpenByDefault(interfaceLanguage: String): Boolean = otherTargets.any { it.openByDefault(interfaceLanguage) }
}

internal fun CatalogGroup.layout(interfaceLanguage: String): CatalogLayout {
    val mainTargets = setOf("en", sourceLanguage, interfaceLanguage)
    val (terms, kinds) = sections.partition { it.kind == DictionaryKind.TERM }
    val (main, others) = terms.partition { it.targetLanguage == null || it.targetLanguage in mainTargets }
    return CatalogLayout(main, others, kinds)
}

/** Names the heading over a source language's [CatalogLayout.otherTargets] for its open or closed state. */
internal fun CatalogGroup.otherTargetsKey(): String = "$sourceLanguage/other-targets"

/** Installed dictionaries of one kind, in priority order. */
data class InstalledSection(val kind: DictionaryKind, val dictionaries: List<DictionaryEntity>)

/**
 * Installed dictionaries and recognition models of a language that is not turned on, or that the app does not support;
 * lookups do not use them. [bytes] is what the dictionaries take, null until their files are measured.
 */
data class OtherLanguage(
    val code: String,
    val dictionaries: List<DictionaryEntity>,
    val bytes: Long?,
    val models: List<LeftoverModel> = emptyList(),
)

data class DictionariesState(
    /** Every installed dictionary, in priority order. */
    val all: List<DictionaryEntity> = emptyList(),
    /** The dictionaries of the [shown] language and those without a language. */
    val installed: List<InstalledSection> = emptyList(),
    val others: List<OtherLanguage> = emptyList(),
    val shown: Language = Language.JAPANESE,
    val tasks: List<ImportTask> = emptyList(),
    /** What the [tasks] are called on their cards, by task id ([ImportTask.shownName]). */
    val taskNames: Map<UUID, String> = emptyMap(),
    /** The [tasks] that wait for a network ([waitingForNetwork]). */
    val waitingForNetwork: Set<UUID> = emptySet(),
    val catalog: List<CatalogGroup> = emptyList(),
    /** The frequency dictionary that sorts the [shown] language's results. */
    val sortDictionaryId: Long? = null,
    /** Website and download links by dictionary id. */
    val links: Map<Long, DictionaryLinks> = emptyMap(),
    /** Hosts that the styles of a switched on dictionary load files from, by dictionary title. */
    val remoteCss: Map<String, List<String>> = emptyMap(),
    /** Ids of the dictionaries whose files are gone. */
    val withoutFiles: Set<Long> = emptySet(),
    /** Subset of [withoutFiles] that can be reinstalled from the app bundle or downloaded again from the catalog. */
    val repairableIds: Set<Long> = emptySet(),
    /** Subset of [withoutFiles] whose repair archive lives inside the app bundle (works offline). */
    val bundledRepairableIds: Set<Long> = emptySet(),
    /** Subset of [withoutFiles] that already have an active bundled or catalog repair import queued/running. */
    val repairingIds: Set<Long> = emptySet(),
    /** Bytes on disk by dictionary id, for the dictionaries in [others]; empty until measured. */
    val sizes: Map<Long, Long> = emptyMap(),
    /** The recognition models in [others], by language code. */
    val otherModels: Map<String, List<LeftoverModel>> = emptyMap(),
    val profiles: LanguageProfilesState = LanguageProfilesState.DEFAULT,
    val offlineMode: Boolean = false,
    val downloadSource: DownloadSourcePreference = DownloadSourcePreference.ORIGINAL_FIRST,
    val loaded: Boolean = false,
) {
    /** The turned-on languages, for which the last dictionary with definitions stays on. */
    val languages: List<Language> get() = profiles.turnedOn
}

/**
 * A newer version of an installed recognition model; [entry] downloads it, the installed one works until then.
 * [languages] are the codes of the languages that read with it, as several titles ("Tesseract, fast") name no language.
 */
data class ModelUpdate(val entry: CatalogEntry, val installedVersion: String, val languages: List<String> = listOf(entry.sourceLanguage))

/** Result of the last update check; [updates] is null while checking, [models] are the recognition models'. */
data class UpdateCheck(val updates: List<DictionaryUpdate>?, val models: List<ModelUpdate> = emptyList())

/**
 * The check after [started] updates were queued. Null once every update has started: the task cards show them, and an
 * empty list would read as "all up to date" while they download.
 */
internal fun UpdateCheck?.without(started: List<DictionaryUpdate>, startedModels: List<ModelUpdate> = emptyList()): UpdateCheck? {
    val updates = this?.updates.orEmpty() - started.toSet()
    val models = this?.models.orEmpty() - startedModels.toSet()
    return if (updates.isEmpty() && models.isEmpty()) null else UpdateCheck(updates, models)
}

/** Installed models whose catalog entry names another version; a model of several entries takes the first one. */
internal fun modelUpdates(entries: List<CatalogEntry>, installed: List<InstalledOcrModel>): List<ModelUpdate> =
    installed.mapNotNull { model ->
        val its = entries.filter { it.isModel && it.model == model.id }
        val entry = its.firstOrNull() ?: return@mapNotNull null
        ModelUpdate(entry, model.version, its.map { it.sourceLanguage }.distinct()).takeIf { entry.version != model.version }
    }

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DictionariesViewModel @Inject constructor(
    private val repository: DictionaryRepository,
    private val imports: DictionaryImports,
    private val dictionaryUpdates: DictionaryUpdates,
    private val bundled: BundledDictionaries,
    private val lookup: DictionaryLookup,
    private val dictionaryRepair: DictionaryRepair,
    private val dictionaryReset: DictionaryReset,
    private val cache: DictionariesStateCache,
    private val catalog: DictionaryCatalog,
    private val profiles: LanguageProfiles,
    private val store: OcrModelStore,
    private val appSettings: AppSettingsRepository,
    savedState: SavedStateHandle,
) : ViewModel() {
    private val shownLanguage = ShownLanguage(profiles, viewModelScope)
        .apply { Language.of(savedState.get<String>(ARG_LANGUAGE))?.let(::show) }
    private val copyError = MutableStateFlow<String?>(null)
    private val mutableDeleteError = MutableStateFlow<String?>(null)
    private val updateCheck = MutableStateFlow<UpdateCheck?>(null)
    private val integrityCheck = MutableStateFlow<IntegrityCheckState?>(null)
    private data class LinksKey(val entries: List<CatalogEntry>, val dictionaries: List<DictionaryEntity>)
    private data class RepairableKey(
        val entries: List<CatalogEntry>,
        val dictionaries: List<DictionaryEntity>,
        val withoutFiles: Set<Long>,
        val bundledRepairable: Set<Long>,
    )

    private val catalogSections = CatalogSections()
    // Confined to DictionariesViewModel's single state flow producer.
    private var cachedLinks: Pair<LinksKey, Map<Long, DictionaryLinks>>? = null
    private var cachedRepairable: Pair<RepairableKey, Set<Long>>? = null

    /** Null until the user checks for updates. */
    val updateState: StateFlow<UpdateCheck?> = updateCheck

    /** Null until the user checks dictionary integrity. */
    val integrityState: StateFlow<IntegrityCheckState?> = integrityCheck

    // Language-scoped remote CSS check: only re-runs when the shown language, dictionaries, or integrity change.
    private val remoteCssChecks = combine(
        repository.dictionaries,
        repository.registryChanges,
        repository.integrityChanges,
        shownLanguage.language,
    ) { _, _, _, shown -> shown }
        .mapLatest { shown -> remoteCss(shown) }
        .onStart { emit(cache.last?.remoteCss ?: emptyMap()) }

    // Language-independent file/size/leftover checks: unaffected by switching the shown language tab.
    private val storageChecks = combine(
        repository.dictionaries,
        profiles.state.map { it.turnedOn }.distinctUntilChanged(),
        store.models,
        repository.registryChanges,
        repository.integrityChanges,
    ) { dictionaries, turnedOn, models, _, _ ->
        StorageCheckInputs(dictionaries, turnedOn, models)
    }
        .mapLatest { (dictionaries, turnedOn, models) ->
            val missing = withoutFilesList()
            val missingIds = missing.mapTo(hashSetOf()) { it.id }
            val bundledRepairable = missing.filter { dictionaryRepair.isRepairableFromBundle(it) }.mapTo(hashSetOf()) { it.id }
            StorageChecks(
                missingIds,
                bundledRepairable,
                sizes(ofOtherLanguages(dictionaries, turnedOn)),
                leftoverCards(turnedOn, catalog.local(), models, Locale.getDefault()),
            )
        }
        .onStart {
            emit(
                cache.last?.let {
                    StorageChecks(it.withoutFiles, it.bundledRepairableIds, it.sizes, it.otherModels)
                } ?: StorageChecks(),
            )
        }

    val state: StateFlow<DictionariesState> = combine(
        repository.dictionaries,
        combine(imports.tasks, imports.online, appSettings.offlineMode, appSettings.downloadSource, ::ImportEnvironment),
        catalog.entries(),
        combine(repository.sortDictionaryIds(), profiles.state, shownLanguage.language, ::Triple),
        // Reading the styles loads the engine and checking files takes a moment; the list does not wait for them.
        combine(remoteCssChecks, storageChecks) { remoteCss, storage ->
            FileChecks(remoteCss, storage.withoutFiles, storage.bundledRepairable, storage.sizes, storage.models)
        },
    ) { dictionaries, env, entries, (sortIds, profileState, shown), checks ->
        val shownDictionaries = dictionaries.filter { it.isReadBy(shown) }
        val damagedDictionaries = checks.withoutFiles.mapNotNull { id -> dictionaries.firstOrNull { it.id == id } }
        DictionariesState(
            all = dictionaries,
            installed = DictionaryKind.entries.mapNotNull { kind ->
                shownDictionaries.filter { it.kind == kind }.takeIf { it.isNotEmpty() }?.let { InstalledSection(kind, it) }
            },
            others = otherLanguages(dictionaries, profileState.turnedOn, checks.sizes, checks.models),
            shown = shown,
            tasks = env.tasks.filter { !it.finished || it.state == ImportTask.State.FAILED },
            taskNames = env.tasks.associate { it.id to it.shownName(entries) },
            waitingForNetwork = waitingForNetwork(env.tasks, env.online),
            offlineMode = env.offlineMode,
            downloadSource = env.downloadSource,
            catalog = catalogSections.show(entries, dictionaries, env.tasks, shown),
            sortDictionaryId = sortDictionaryId(shownDictionaries.filter { it.id !in checks.withoutFiles }, sortIds[shown]),
            links = dictionaryLinks(entries, dictionaries),
            remoteCss = checks.remoteCss,
            withoutFiles = checks.withoutFiles,
            repairableIds = repairableDictionaryIds(entries, dictionaries, checks.withoutFiles, checks.bundledRepairable),
            bundledRepairableIds = checks.bundledRepairable,
            repairingIds = repairingDictionaryIds(damagedDictionaries, checks.bundledRepairable, entries, env.tasks),
            sizes = checks.sizes,
            otherModels = checks.models,
            profiles = profileState,
            loaded = true,
        )
    }
        // Matching the catalog and checking the styles' CSS take milliseconds; the main thread only gets the result.
        .flowOn(Dispatchers.Default)
        .onEach { cache.last = it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), cache.last ?: DictionariesState())

    private fun dictionaryLinks(
        entries: List<CatalogEntry>,
        dictionaries: List<DictionaryEntity>,
    ): Map<Long, DictionaryLinks> {
        val key = LinksKey(entries, dictionaries)
        cachedLinks?.takeIf { it.first == key }?.let { return it.second }
        return dictionaries.associate { dictionary ->
            dictionary.id to DictionaryLinks.of(dictionary, entries.firstOrNull { it.matches(dictionary) })
        }.also { cachedLinks = key to it }
    }

    private fun repairableDictionaryIds(
        entries: List<CatalogEntry>,
        dictionaries: List<DictionaryEntity>,
        withoutFiles: Set<Long>,
        bundledRepairable: Set<Long>,
    ): Set<Long> {
        val key = RepairableKey(entries, dictionaries, withoutFiles, bundledRepairable)
        cachedRepairable?.takeIf { it.first == key }?.let { return it.second }
        return withoutFiles.filterTo(hashSetOf()) { id ->
            val dictionary = dictionaries.firstOrNull { it.id == id }
            dictionary != null && (id in bundledRepairable || entries.any { it.matches(dictionary) })
        }.also { cachedRepairable = key to it }
    }

    /** Only the currently shown language's loaded dictionaries are checked, avoiding engine reloads across all languages. */
    private suspend fun remoteCss(language: Language): Map<String, List<String>> = try {
        lookup.styles(language)
            .associate { style -> style.dictionary to CssCheck.remoteFiles(style.css).map { it.detail }.distinct() }
            .filterValues { it.isNotEmpty() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The ⚠ for remote files is left out until the next registry change; the list itself still shows.
        Log.w(TAG, "Cannot check dictionary styles for remote files", e.redacted())
        emptyMap()
    }

    private suspend fun sizes(dictionaries: List<DictionaryEntity>): Map<Long, Long> = try {
        repository.sizes(dictionaries)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyMap()
    }

    /** Shows the dictionaries and the catalog of a turned-on [language]. */
    fun show(language: Language) = shownLanguage.show(language)

    private suspend fun withoutFilesList(): List<DictionaryEntity> = try {
        repository.cachedMissingFiles()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    /** The step of a running dictionary reset; null when none runs. */
    val resetPhase: StateFlow<DictionaryReset.Phase?> = dictionaryReset.phase

    /** Why the last dictionary reset failed; null when it did not or the message was dismissed. */
    val resetError: StateFlow<String?> = dictionaryReset.error

    fun dismissResetError() = dictionaryReset.dismissError()

    /** Whether a reset was given up after the app died during it twice. */
    val resetGaveUp: StateFlow<Boolean> =
        dictionaryReset.gaveUp.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun dismissResetGaveUp() {
        viewModelScope.launch { dictionaryReset.dismissGaveUp() }
    }

    /** Why the last delete failed; null when it did not or the message was dismissed. */
    val deleteError: StateFlow<String?> = mutableDeleteError

    fun dismissDeleteError() {
        mutableDeleteError.value = null
    }

    /** Error from copying a picked file, before the import is queued. */
    val importError: StateFlow<String?> = copyError

    fun importFrom(uri: Uri) {
        viewModelScope.launch {
            runCatching { imports.importFrom(uri) }.onFailure { copyError.value = it.message ?: it.javaClass.simpleName }
        }
    }

    fun dismissImportError() {
        copyError.value = null
    }

    fun download(entry: CatalogEntry) {
        viewModelScope.launch {
            imports.download(entry.downloadUrl, entry.title, indexUrl = entry.indexUrl.takeIf { entry.resolveLatest }, entry = entry)
        }
    }

    /** Replaces [copy], an old build of [entry], with the current build in its place. */
    fun replace(entry: CatalogEntry, copy: DictionaryEntity) {
        viewModelScope.launch {
            val pinnedOrigin = entry.indexUrl == null && !entry.hasMirror
            imports.download(
                entry.downloadUrl,
                copy.title,
                indexUrl = entry.indexUrl.takeIf { entry.resolveLatest },
                replaces = copy.id,
                entry = entry,
                route = copy.installRoute,
                expectedSha256 = entry.sha256.takeIf { pinnedOrigin },
                expectedSize = entry.downloadSize.takeIf { pinnedOrigin && it > 0 && entry.sha256 != null },
                expectedRevision = entry.revision.takeIf { entry.isPinnedBuild },
            )
        }
    }

    fun setEnabled(dictionary: DictionaryEntity, enabled: Boolean) {
        viewModelScope.launch { repository.setEnabled(dictionary.id, enabled) }
    }

    /** Applies a new order to the dictionaries of one section; every other dictionary keeps its place. */
    fun reorder(ordered: List<DictionaryEntity>) {
        viewModelScope.launch { repository.reorder(reordered(state.value.all, ordered).map { it.id }) }
    }

    fun setLanguages(dictionary: DictionaryEntity, source: String?, target: String?) {
        viewModelScope.launch { repository.setLanguages(dictionary.id, source, target) }
    }

    /**
     * Sorts the results of [dictionary]'s language by it: the shown language's when it reads the dictionary (one without
     * a language, or a Serbo-Croatian one for Croatian or Serbian), else the first language that does.
     */
    fun setSortDictionary(dictionary: DictionaryEntity) {
        val shown = shownLanguage.language.value
        val language = shown.takeIf { dictionary.isFor(it) } ?: Language.ofDictionaries(dictionary.sourceLanguage) ?: shown
        viewModelScope.launch {
            repository.setSortDictionary(language, dictionary.id)
        }
    }

    fun setSortMode(id: Long) {
        val language = shownLanguage.language.value
        viewModelScope.launch {
            repository.setSortDictionary(language, id)
        }
    }

    fun setDownloadSource(source: DownloadSourcePreference) {
        if (state.value.downloadSource != source) updateCheck.value = null
        viewModelScope.launch { appSettings.setDownloadSource(source) }
    }


    fun checkUpdates() {
        updateCheck.value = UpdateCheck(null)
        viewModelScope.launch {
            updateCheck.value = coroutineScope {
                // Fetch once so dictionary and model checks evaluate the same catalog revision.
                val entries = catalog.entries(forceRefresh = true).last()
                val dictionaries = async { dictionaryUpdates.check(entries) }
                val models = async {
                    store.ensureInitialized()
                    modelUpdates(entries, store.models.value)
                }
                UpdateCheck(dictionaries.await(), models.await())
            }
        }
    }

    fun update(items: List<DictionaryUpdate>, models: List<ModelUpdate> = emptyList()) {
        viewModelScope.launch {
            items.forEach { update ->
                imports.download(
                    url = update.downloadUrl,
                    name = update.dictionary.title,
                    indexUrl = update.indexUrl,
                    replaces = update.dictionary.id,
                    entry = update.entry,
                    route = update.route,
                    expectedSha256 = update.expectedSha256,
                    expectedSize = update.expectedSize,
                    expectedRevision = update.revision,
                )
            }
            models.forEach { imports.downloadModel(it.entry) }
        }
        updateCheck.value = updateCheck.value.without(items, models)
    }

    fun checkIntegrity() {
        integrityCheck.value = IntegrityCheckState.Checking
        viewModelScope.launch {
            try {
                val summary = dictionaryRepair.verifyIntegrity()
                val entries = try {
                    catalog.entries().first()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    catalog.local()
                }
                val damaged = summary.damaged.map { dictionary ->
                    DamagedDictionary(
                        dictionary = dictionary,
                        catalogEntry = entries.firstOrNull { it.matches(dictionary) },
                        bundledAvailable = dictionaryRepair.isRepairableFromBundle(dictionary),
                    )
                }
                integrityCheck.value = IntegrityCheckState.Done(
                    verifiedCount = summary.verifiedCount,
                    legacyBaselinedCount = summary.legacyBaselinedCount,
                    damaged = damaged,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Checking dictionary integrity failed", e)
                integrityCheck.value = IntegrityCheckState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun dismissIntegrityCheck() {
        integrityCheck.value = null
    }

    fun repairDictionary(dictionary: DictionaryEntity) {
        viewModelScope.launch {
            if (dictionaryRepair.isRepairableFromBundle(dictionary)) {
                dictionaryRepair.repairBundled(listOf(dictionary))
                removeFromIntegrityCard(setOf(dictionary.id))
            } else {
                if (appSettings.offlineMode.first()) return@launch
                val entries = try {
                    catalog.entries().first()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    catalog.local()
                }
                val entry = entries.firstOrNull { it.matches(dictionary) } ?: return@launch
                imports.download(
                    url = entry.downloadUrl,
                    name = entry.title,
                    indexUrl = entry.indexUrl.takeIf { entry.resolveLatest },
                    replaces = dictionary.id,
                    entry = entry,
                    allowRouteFallback = true,
                )
                removeFromIntegrityCard(setOf(dictionary.id))
            }
        }
    }

    fun repairAll(items: List<DamagedDictionary>) {
        viewModelScope.launch {
            val offline = appSettings.offlineMode.first()
            val autoRepairable = items.filter { canRepairDictionary(it.bundledAvailable, it.catalogEntry != null, offline) }
            if (autoRepairable.isEmpty()) return@launch
            val bundledTargets = autoRepairable.filter { it.bundledAvailable }.map { it.dictionary }
            if (bundledTargets.isNotEmpty()) dictionaryRepair.repairBundled(bundledTargets)
            autoRepairable.filterNot { it.bundledAvailable }.forEach { item ->
                val entry = item.catalogEntry ?: return@forEach
                imports.download(
                    url = entry.downloadUrl,
                    name = entry.title,
                    indexUrl = entry.indexUrl.takeIf { entry.resolveLatest },
                    replaces = item.dictionary.id,
                    entry = entry,
                    allowRouteFallback = true,
                )
            }
            removeFromIntegrityCard(autoRepairable.mapTo(hashSetOf()) { it.dictionary.id })
        }
    }

    private fun removeFromIntegrityCard(repairedIds: Set<Long>) {
        val current = integrityCheck.value ?: return
        integrityCheck.value = current.without(repairedIds)
    }

    fun delete(dictionary: DictionaryEntity) {
        viewModelScope.launch {
            // Leaving the screen must not stop a delete halfway; finding the bundled archive takes a while.
            withContext(NonCancellable) {
                try {
                    if (dictionary.bundled) bundled.markDeleted(dictionary.title)
                    repository.delete(dictionary.id)
                    removeFromIntegrityCard(setOf(dictionary.id))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // E.g. a full storage, where the settings or the registry cannot be written.
                    Log.w(TAG, "Deleting a dictionary failed", e)
                    mutableDeleteError.value = e.message ?: e.javaClass.simpleName
                }
            }
        }
    }

    /** Removes a finished [task] from the list; a stopped download's file is deleted. */
    fun dismiss(task: ImportTask) {
        viewModelScope.launch { imports.dismiss(task.id) }
    }

    /** Queues a stopped download again; see [ImportTask.resumable]. */
    fun resume(task: ImportTask) {
        viewModelScope.launch { imports.resume(task.id) }
    }

    /** Starts the bundled install that stopped after the app died during it twice; see [ImportTask.paused]. */
    fun retryBundledInstall(task: ImportTask) {
        viewModelScope.launch {
            bundled.resumeInstall()
            imports.dismiss(task.id)
            imports.installBundled()
        }
    }

    /** Cancels one queued or running import; the others go on. */
    fun cancel(task: ImportTask) {
        viewModelScope.launch { imports.cancel(task.id) }
    }

    /** Cancels the [tasks] of the waiting card; the others go on. */
    fun cancelAll(tasks: List<ImportTask>) {
        viewModelScope.launch { tasks.forEach { imports.cancel(it.id) } }
    }

    companion object {
        const val ARG_LANGUAGE = "language"
    }
}

private const val TAG = "Dictionaries"

private data class ImportEnvironment(
    val tasks: List<ImportTask>,
    val online: Boolean,
    val offlineMode: Boolean,
    val downloadSource: DownloadSourcePreference,
)

/** Language-independent inputs that trigger [StorageChecks] recalculation. */
private data class StorageCheckInputs(
    val dictionaries: List<DictionaryEntity>,
    val turnedOn: List<Language>,
    val models: List<com.vpr.screenlate.core.ocr.model.InstalledOcrModel>,
)

/** Language-independent disk/model checks, kept across language tab switches. */
private data class StorageChecks(
    val withoutFiles: Set<Long> = emptySet(),
    val bundledRepairable: Set<Long> = emptySet(),
    val sizes: Map<Long, Long> = emptyMap(),
    val models: Map<String, List<LeftoverModel>> = emptyMap(),
)

/** Results of the checks that read files, which the list does not wait for. */
private data class FileChecks(
    val remoteCss: Map<String, List<String>> = emptyMap(),
    val withoutFiles: Set<Long> = emptySet(),
    val bundledRepairable: Set<Long> = emptySet(),
    val sizes: Map<Long, Long> = emptyMap(),
    val models: Map<String, List<LeftoverModel>> = emptyMap(),
)

data class DamagedDictionary(
    val dictionary: DictionaryEntity,
    val catalogEntry: CatalogEntry?,
    val bundledAvailable: Boolean,
)

sealed interface IntegrityCheckState {
    data object Checking : IntegrityCheckState
    data class Failed(val error: String) : IntegrityCheckState
    data class Done(
        val verifiedCount: Int,
        val legacyBaselinedCount: Int,
        val damaged: List<DamagedDictionary>,
    ) : IntegrityCheckState {
        val checkedCount: Int get() = verifiedCount + legacyBaselinedCount + damaged.size
    }

    fun without(repairedIds: Set<Long>): IntegrityCheckState? {
        val done = this as? Done ?: return this
        val remaining = done.damaged.filterNot { it.dictionary.id in repairedIds }
        return if (remaining.isEmpty()) null else done.copy(damaged = remaining)
    }
}

/**
 * [all] with the dictionaries of [ordered] in its order, in the places they held; the others stay where they are, so a
 * new order among one language's dictionaries leaves the other languages' alone.
 */
internal fun reordered(all: List<DictionaryEntity>, ordered: List<DictionaryEntity>): List<DictionaryEntity> {
    val moved = ordered.mapTo(hashSetOf()) { it.id }
    val next = ordered.iterator()
    return all.map { if (it.id in moved && next.hasNext()) next.next() else it }
}

/**
 * The frequency dictionary that sorts a language's results: the [stored] choice while it is among the enabled frequency
 * dictionaries of [dictionaries], otherwise the first of them, as lookups do.
 */
internal fun sortDictionaryId(dictionaries: List<DictionaryEntity>, stored: Long?): Long? {
    val frequencies = dictionaries.filter { it.enabled && it.frequencyCount > 0 }
    val rankBased = frequencies.filter { FrequencySort.isRankBased(it.frequencyMode) }
    if (FrequencySort.isAggregateId(stored) && rankBased.size >= 2) return stored
    return (frequencies.firstOrNull { it.id == stored } ?: frequencies.firstOrNull())?.id
}

/** Dictionaries with a source language that no turned-on language reads ([isReadBy]). */
private fun ofOtherLanguages(dictionaries: List<DictionaryEntity>, turnedOn: List<Language>): List<DictionaryEntity> =
    dictionaries.filter { dictionary -> dictionary.sourceLanguage != null && turnedOn.none { dictionary.isReadBy(it) } }

/**
 * Dictionaries with a source language that is not turned on and the [models] left by such languages, by language,
 * ordered by the language's name.
 */
internal fun otherLanguages(
    dictionaries: List<DictionaryEntity>,
    turnedOn: List<Language>,
    sizes: Map<Long, Long>,
    models: Map<String, List<LeftoverModel>> = emptyMap(),
): List<OtherLanguage> {
    val locale = Locale.getDefault()
    val byLanguage = ofOtherLanguages(dictionaries, turnedOn).groupBy { it.sourceLanguage!! }
    return (byLanguage.keys + models.keys)
        .map { code ->
            val list = byLanguage[code].orEmpty()
            val bytes = list.map { sizes[it.id] }.takeIf { it.all { size -> size != null } }?.sumOf { it!! }
            OtherLanguage(code, list, bytes, models[code].orEmpty())
        }
        .sortedWith(compareBy(Collator.getInstance(locale)) { languageName(it.code, locale) })
}

/** Reuses catalog matching and grouping across updates to the same unfinished jobs. */
internal class CatalogSections {
    private data class Inputs(
        val entries: List<CatalogEntry>,
        val dictionaries: List<DictionaryEntity>,
        val jobs: List<Pair<UUID, String>>,
        val shown: Language,
        val locale: Locale,
    )

    // Confined to DictionariesViewModel's single state flow producer.
    private var cached: Pair<Inputs, List<CatalogGroup>>? = null

    fun show(
        entries: List<CatalogEntry>,
        dictionaries: List<DictionaryEntity>,
        tasks: List<ImportTask>,
        shown: Language,
    ): List<CatalogGroup> {
        val running = tasks.filterNot { it.finished }
        val inputs = Inputs(entries, dictionaries, running.map { it.id to it.name }, shown, Locale.getDefault())
        val groups = cached?.takeIf { it.first == inputs }?.second ?: run {
            val shownEntries = entries.filter { !it.isModel && it.isReadBy(shown) }
            groupCatalog(catalogItems(shownEntries, dictionaries, running), shown, inputs.locale)
                .also { cached = inputs to it }
        }
        if (running.isEmpty()) return groups
        val byId = running.associateBy { it.id }
        return groups.map { group ->
            val sections = group.sections.map { section ->
                if (section.items.none { item -> item.task?.let { byId[it.id] != it } == true }) section
                else section.copy(items = section.items.map { item ->
                    val task = item.task?.let { byId[it.id] }
                    if (task == item.task) item else item.copy(task = task)
                })
            }
            if (sections == group.sections) group else group.copy(sections = sections)
        }
    }
}

/**
 * Source language, then term dictionaries by target language, then the other kinds. The [active] language's
 * dictionaries come first, then those for the interface language.
 */
private fun groupCatalog(items: List<CatalogItem>, active: Language, locale: Locale): List<CatalogGroup> {
    val userLanguage = locale.language
    return items.groupBy { it.entry.sourceLanguage }
        .toSortedMap(compareBy<String> { it != active.dictionaryCode }.thenBy { it != userLanguage }.thenBy { it })
        .map { (source, sourceItems) ->
            val terms = sourceItems.filter { it.entry.kind == DictionaryKind.TERM }
                .groupBy { it.entry.targetLanguage }
                .toSortedMap(catalogTargetOrder(source, locale))
                .map { (target, targetItems) -> CatalogSection(DictionaryKind.TERM, target, targetItems) }
            val others = DictionaryKind.entries.filter { it != DictionaryKind.TERM }.mapNotNull { kind ->
                sourceItems.filter { it.entry.kind == kind }.takeIf { it.isNotEmpty() }?.let { CatalogSection(kind, null, it) }
            }
            CatalogGroup(source, terms + others)
        }
}

/** Whether repairing a damaged dictionary can run under the active [offlineMode] setting. */
internal fun canRepairDictionary(bundledAvailable: Boolean, hasCatalogEntry: Boolean, offlineMode: Boolean): Boolean =
    bundledAvailable || (!offlineMode && hasCatalogEntry)

/** Damaged dictionaries whose repair (bundled install or catalog download) already has an active import task. */
internal fun repairingDictionaryIds(
    damaged: List<DictionaryEntity>,
    bundledRepairableIds: Set<Long>,
    entries: List<CatalogEntry>,
    tasks: List<ImportTask>,
): Set<Long> {
    if (damaged.isEmpty() || tasks.isEmpty()) return emptySet()
    val active = tasks.filterNot { it.finished }
    if (active.isEmpty()) return emptySet()
    val bundledInFlight = active.any { it.source == DictionaryImportWorker.SOURCE_BUNDLED }
    return damaged.mapNotNullTo(hashSetOf()) { dictionary ->
        val inFlight = (dictionary.id in bundledRepairableIds && bundledInFlight) ||
            active.any { task ->
                task.name == dictionary.title ||
                    (task.catalogEntry != null && entries.any { it.id == task.catalogEntry && it.matches(dictionary) })
            }
        dictionary.id.takeIf { inFlight }
    }
}
