package com.vpr.screenlate.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.webkit.WebViewCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import com.vpr.screenlate.core.ai.AiSettings
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.ai.AiTargetRef
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.AnkiProblem
import com.vpr.screenlate.core.anki.ProfileProblem
import com.vpr.screenlate.core.anki.audio.AudioFinder
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.audio.AudioSource
import com.vpr.screenlate.core.anki.audio.AudioSourceFailure
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.core.ocr.model.InstalledOcrModel
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.imports.BundledDictionaries
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.SOURCE_MODEL
import com.vpr.screenlate.dictionary.api.imports.DictionaryImports
import com.vpr.screenlate.dictionary.api.imports.DictionaryRepair
import com.vpr.screenlate.dictionary.api.imports.DictionaryReset
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.overlay.ai.AiExternalHandoff
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.overlay.install.LanguageInstallation
import com.vpr.screenlate.overlay.install.InstallationStatus
import com.vpr.screenlate.overlay.translate.ExternalTranslatorApps
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DictionarySummary(val installed: Int = 0, val enabled: Int = 0, val importing: Boolean = false)

/** Active profile summary when configured, null otherwise. */
data class AnkiSummary(
    val deck: String,
    val model: String,
    val isNaminori: Boolean = false,
    val profileName: String? = null,
)

/** Files of a downloaded or imported dictionary are gone; [catalogEntry] allows downloading it again. */
data class MissingDictionary(val dictionary: DictionaryEntity, val catalogEntry: CatalogEntry?)

/**
 * The [missing] dictionaries whose catalog entry is not being downloaded: a download queued or running brings their
 * files back, so the card leaves them out until it ends.
 */
internal fun missingNotDownloading(missing: List<MissingDictionary>, tasks: List<ImportTask>): List<MissingDictionary> {
    val downloading = tasks.filter { !it.finished }.mapNotNullTo(hashSetOf()) { it.catalogEntry }
    return missing.filter { it.catalogEntry?.id !in downloading }
}

/** A downloaded recognition model whose files are damaged; [catalogEntry] downloads it again. */
data class DamagedModel(val id: String, val catalogEntry: CatalogEntry?)

/** The [damaged] models with an entry of [entries] that downloads each again; a model downloading again is left out. */
internal fun damagedModels(damaged: List<InstalledOcrModel>, entries: List<CatalogEntry>, tasks: List<ImportTask>): List<DamagedModel> {
    val downloading = tasks.filter { !it.finished }.mapNotNullTo(hashSetOf()) { it.catalogEntry }
    return damaged.mapNotNull { model ->
        val its = entries.filter { it.isModel && it.model == model.id }
        if (its.any { it.id in downloading }) null else DamagedModel(model.id, its.firstOrNull())
    }
}

/**
 * Failures of the configured [sources] in their order; those of sources edited or removed since, or only tested in
 * the source editor, are left out.
 */
internal fun currentFailures(failures: List<AudioSourceFailure>, sources: List<AudioSource>): List<AudioSourceFailure> =
    failures.filter { it.source in sources }.sortedBy { sources.indexOf(it.source) }

/**
 * One card per language with the [currentFailures] of the lookups in it, [sources] in the order the cards come (the
 * active language first); a source several languages share is on the card of each language it failed in. The cards
 * name their language when [several] are turned on.
 */
internal fun audioFailureCards(
    failures: List<AudioSourceFailure>,
    sources: List<Pair<Language, List<AudioSource>>>,
    several: Boolean,
): List<HomeProblem.AudioSources> = sources.mapNotNull { (language, its) ->
    val own = currentFailures(failures.filter { it.language == language }, its)
    own.takeIf { it.isNotEmpty() }?.let { HomeProblem.AudioSources(it, language.takeIf { several }) }
}

/** Strips download progress percentages so summary and repair flows ignore percent-only ticks. */
internal fun semanticImportTasks(tasks: List<ImportTask>): List<ImportTask> =
    tasks.map { if (it.percent == null) it else it.copy(percent = null) }

/** Strips task progress percentages from [status] for percent-free Home problem cards. */
internal fun withoutTaskProgress(status: InstallationStatus): InstallationStatus =
    if (status.tasks.none { it.percent != null }) status else status.copy(tasks = semanticImportTasks(status.tasks))

/** Whether an unfinished task of [tasks] installs dictionaries; a recognition model's download does not. */
internal fun installsDictionaries(tasks: List<ImportTask>): Boolean = tasks.any { !it.finished && it.source != SOURCE_MODEL }

/**
 * The categories [status] lacks that none of its unfinished tasks installs; the others show as its install progress.
 * A task without a catalog entry (the bundled install, a file, an update) may install any of them.
 */
internal fun missingNotInstalling(status: InstallationStatus, entries: List<CatalogEntry>): Set<CatalogCategory> {
    if (status.tasks.any { it.catalogEntry == null }) return emptySet()
    val installing = status.tasks.mapNotNullTo(hashSetOf()) { task -> entries.firstOrNull { it.id == task.catalogEntry }?.category }
    return status.missing - installing
}

/** Imports not finished yet: how many, and the running one's name and percent, if known. */
data class InstallProgress(val queued: Int, val current: String?, val percent: Int?)

internal fun installProgress(tasks: List<ImportTask>, entries: List<CatalogEntry> = emptyList()): InstallProgress? {
    val unfinished = tasks.filter { !it.finished }.takeIf { it.isNotEmpty() } ?: return null
    val running = unfinished.firstOrNull { it.state != ImportTask.State.QUEUED }
    return InstallProgress(unfinished.size, running?.shownName(entries)?.takeIf { it.isNotEmpty() }, running?.percent)
}

/** Something that broke without the user changing Screenlate's settings. */
sealed interface HomeProblem {
    /** A broken flashcard profile setup (active or inactive, AnkiDroid or Naminori). */
    data class FlashcardProfile(
        val problem: AnkiProblem,
        val language: Language,
        val profileId: String,
        val profileName: String,
        val kind: FlashcardProfileKind,
        val showProfileName: Boolean,
        val showLanguage: Boolean,
    ) : HomeProblem

    /** Active Naminori profile blocked by Forced Offline Mode. */
    data class NaminoriOffline(
        val language: Language,
        val hasAnkiProfile: Boolean,
    ) : HomeProblem

    /** Downloaded or imported dictionaries whose files are gone, in one card. */
    data class MissingDictionaries(val dictionaries: List<MissingDictionary>) : HomeProblem

    /** Downloaded recognition models whose files are damaged or gone, in one card. */
    data class DamagedModels(val models: List<DamagedModel>) : HomeProblem

    /**
     * Turned-on languages without a dictionary they cannot work without, with the categories they lack (the main one:
     * no enabled dictionary with definitions); [several] languages are turned on.
     */
    data class NoTermDictionaries(
        val languages: Map<Language, Set<CatalogCategory>>,
        val several: Boolean,
    ) : HomeProblem

    /** The audio sources of one language that failed recently; [language] names it while several are turned on. */
    data class AudioSources(val failures: List<AudioSourceFailure>, val language: Language? = null) : HomeProblem

    /** An outdated system WebView (Chrome < 80); the popup dictionary needs modern web features. */
    data class OutdatedWebView(val version: String) : HomeProblem

    /** Video auto-pause is enabled, but notification listener access was revoked or never granted. */
    data object VideoAutoPausePermission : HomeProblem

    /** Keep-alive notification is enabled, but app notifications are blocked or revoked. */
    data object KeepAliveNotifications : HomeProblem

    /** One or more actively used external AI apps are no longer installed. */
    data class MissingExternalAiApps(val labels: List<String>) : HomeProblem

    /** The selected external translator app is no longer installed. */
    data class MissingExternalTranslator(val label: String) : HomeProblem
}

/**
 * Labels of saved external AI apps that are actively used (as the global default target or bound to an enabled
 * scenario) and are no longer installed.
 */
internal fun findMissingUsedExternalAiApps(
    settings: AiSettings,
    isInstalled: (String) -> Boolean,
): List<String> {
    val usedAppIds = linkedSetOf<String>()
    (settings.effectiveTarget(AiTargetRef.Default) as? AiTargetRef.ExternalApp)?.let { usedAppIds += it.appId }
    settings.scenarios.forEach { scenario ->
        if (!scenario.enabled) return@forEach
        (settings.effectiveTarget(scenario.target) as? AiTargetRef.ExternalApp)?.let { usedAppIds += it.appId }
    }
    return usedAppIds.mapNotNull { appId ->
        val app = settings.externalApps.firstOrNull { it.id == appId } ?: return@mapNotNull null
        app.label.takeIf { !isInstalled(app.packageName) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: DictionaryRepository,
    private val imports: DictionaryImports,
    private val repair: DictionaryRepair,
    private val bundled: BundledDictionaries,
    private val catalog: DictionaryCatalog,
    private val notes: AnkiNotes,
    private val audio: AudioFinder,
    private val audioSettings: AudioSettingsRepository,
    private val overlaySettings: OverlaySettingsRepository,
    private val dictionaryReset: DictionaryReset,
    private val ankiSettings: AnkiSettingsRepository,
    private val profiles: LanguageProfiles,
    private val installs: LanguageInstallation,
    private val models: OcrModelStore,
    private val appSettings: AppSettingsRepository,
    private val aiSettings: AiSettingsRepository,
    private val translationSettings: TranslationSettingsRepository,
) : ViewModel() {
    val offlineMode: StateFlow<Boolean> = appSettings.offlineMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), appSettings.cachedOfflineMode ?: false)

    private val turnedOnInstallations: StateFlow<Map<Language, InstallationStatus>> = profiles.state
        .map { it.turnedOn }
        .distinctUntilChanged()
        .flatMapLatest { installs.observeAll(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val installation: StateFlow<InstallationStatus?> = combine(profiles.active, turnedOnInstallations) { active, statuses ->
        statuses[active]
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** For the names of catalog downloads; the local catalog, without network access. */
    val catalogEntries: StateFlow<List<CatalogEntry>> = flow { emit(withContext(Dispatchers.IO) { catalog.local() }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val languages: StateFlow<LanguageProfilesState> = profiles.state
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), profiles.cachedState ?: LanguageProfilesState.DEFAULT)

    fun setActive(language: Language) {
        viewModelScope.launch { profiles.setActive(language) }
    }

    private val semanticTasks: Flow<List<ImportTask>> = imports.tasks
        .map(::semanticImportTasks)
        .distinctUntilChanged()

    private val installingDictionaries: Flow<Boolean> = semanticTasks
        .map(::installsDictionaries)
        .distinctUntilChanged()

    private val problemLanguageInstallations = combine(profiles.state, turnedOnInstallations) { languages, statuses ->
        val list = languages.turnedOn.mapNotNull { statuses[it]?.let(::withoutTaskProgress) }
        if (list.size == languages.turnedOn.size) languages to list else null
    }.filterNotNull().distinctUntilChanged()

    /** The active language's active flashcard profile summary. */
    val anki: StateFlow<AnkiSummary?> = profiles.active
        .flatMapLatest { ankiSettings.languageSettings(it) }
        .map(::ankiSummary)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ankiSettings.cachedLanguageSettings(profiles.cachedState?.active ?: Language.JAPANESE)?.let(::ankiSummary),
        )

    val dictionaries: StateFlow<DictionarySummary> =
        combine(repository.dictionaries, installingDictionaries) { dictionaries, importing ->
            DictionarySummary(
                installed = dictionaries.size,
                enabled = dictionaries.count { it.enabled },
                importing = importing,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            repository.cachedDictionaries?.let { DictionarySummary(installed = it.size, enabled = it.count { d -> d.enabled }) }
                ?: DictionarySummary(),
        )

    /** Whether the bubble is set to show; with the service running, that is whether it is on the screen. */
    val bubbleVisible: StateFlow<Boolean> = overlaySettings.settings
        .map { it.bubbleVisible }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), overlaySettings.cachedSettings?.bubbleVisible ?: true)

    val videoAutoPauseEnabled: StateFlow<Boolean> = overlaySettings.settings
        .map { it.videoAutoPause }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), overlaySettings.cachedSettings?.videoAutoPause ?: false)

    val keepAliveEnabled: StateFlow<Boolean> = overlaySettings.settings
        .map { it.keepAlive }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), overlaySettings.cachedSettings?.keepAlive ?: false)

    fun setBubbleVisible(visible: Boolean) {
        viewModelScope.launch { overlaySettings.setBubbleVisible(visible) }
    }

    /** Whether to tell, once, that a dictionary reset was given up after the app died during it twice. */
    val resetGaveUpUntold: StateFlow<Boolean> =
        dictionaryReset.gaveUpUntold.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun markResetGaveUpTold() {
        viewModelScope.launch { dictionaryReset.markGaveUpTold() }
    }

    private val checked = MutableStateFlow<List<HomeProblem>>(emptyList())
    private var refreshJob: Job? = null

    /** Dictionaries downloaded again from the card; their files stay missing until the download ends. */
    private val downloading = mutableMapOf<Long, java.util.UUID>()

    private val mutableRemoveError = MutableStateFlow<String?>(null)

    /** Why removing a dictionary from the missing files card failed; cleared by the next removal or check. */
    val removeError: StateFlow<String?> = mutableRemoveError

    /**
     * Problems found by the last [refresh], damaged recognition models, and each turned-on language's missing
     * mandatory components.
     */
    val problems: StateFlow<List<HomeProblem>> =
        combine(checked, problemLanguageInstallations, models.damaged, catalogEntries, semanticTasks) { found, (languages, statuses), damaged, entries, tasks ->
            val without = statuses.associate { it.language to missingNotInstalling(it, entries) }.filterValues { it.isNotEmpty() }
            val noTerms = HomeProblem.NoTermDictionaries(without, languages.several).takeIf { without.isNotEmpty() }
            val broken = damagedModels(damaged, entries, tasks).takeIf { it.isNotEmpty() }?.let(HomeProblem::DamagedModels)
            found.mapNotNull { problem ->
                when (problem) {
                    is HomeProblem.NoTermDictionaries -> null
                    is HomeProblem.MissingDictionaries ->
                        missingNotDownloading(problem.dictionaries, tasks).takeIf { it.isNotEmpty() }?.let(HomeProblem::MissingDictionaries)
                    else -> problem
                }
            } + listOfNotNull(broken, noTerms)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Checks AnkiDroid, dictionary files and audio sources again; call when the screen is shown. */
    fun refresh() {
        // A check started earlier would otherwise finish last and bring back what a newer one found fixed.
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            mutableRemoveError.value = null
            val found = mutableListOf<HomeProblem>()
            val languages = profiles.current()
            val settingsByLanguage = languages.turnedOn.associateWith { ankiSettings.currentLanguageSettings(it) }
            val profileProblems = notes.allProfileProblems(languages.turnedOn)
            found += collectFlashcardHomeProblems(
                languages = languages,
                settingsByLanguage = settingsByLanguage,
                profileProblems = profileProblems,
                offlineMode = appSettings.blocksRemoteAccess(),
            )
            val activeTaskIds = imports.tasks.first().filterNot { it.finished }.mapTo(hashSetOf()) { it.id }
            downloading.entries.removeAll { (_, taskId) -> taskId !in activeTaskIds }
            val missing = try {
                repair.repair()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Dictionary check failed: ${e.javaClass.simpleName}")
                emptyList()
            }.filterNot { it.id in downloading.keys }
            try {
                models.recheck()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Model check failed: ${e.javaClass.simpleName}")
            }
            if (missing.isNotEmpty()) {
                val entries = try {
                    catalog.entries().first()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
                found += HomeProblem.MissingDictionaries(
                    missing.map { dictionary -> MissingDictionary(dictionary, entries.firstOrNull { it.matches(dictionary) }) },
                )
            }
            val order = listOf(languages.active) + (languages.turnedOn - languages.active)
            found += audioFailureCards(audio.recentFailures(), order.map { it to audioSettings.current(it).wordSources() }, languages.several)
            val currentAi = aiSettings.current()
            val currentTranslation = translationSettings.current()
            val (outdatedWebView, missingAiApps, missingTranslator) = withContext(Dispatchers.IO) {
                val webView = checkWebViewVersion(context)
                val aiMissing = findMissingUsedExternalAiApps(currentAi) { pkg ->
                    AiExternalHandoff.isAppInstalled(context, pkg)
                }
                val extPkg = currentTranslation.externalAppPackage
                val translatorMissing = if (extPkg != null && !AiExternalHandoff.isAppInstalled(context, extPkg)) {
                    ExternalTranslatorApps.displayName(context, extPkg)
                } else {
                    null
                }
                Triple(webView, aiMissing, translatorMissing)
            }
            if (outdatedWebView != null) {
                found += HomeProblem.OutdatedWebView(outdatedWebView)
            }
            if (missingAiApps.isNotEmpty()) {
                found += HomeProblem.MissingExternalAiApps(missingAiApps)
            }
            if (missingTranslator != null) {
                found += HomeProblem.MissingExternalTranslator(missingTranslator)
            }
            checked.value = found
        }
    }

    fun downloadAgain(missing: MissingDictionary) {
        val entry = missing.catalogEntry ?: return
        viewModelScope.launch {
            if (appSettings.offlineMode.first()) return@launch
            val taskId = imports.download(
                entry.downloadUrl,
                entry.title,
                indexUrl = entry.indexUrl.takeIf { entry.resolveLatest },
                replaces = missing.dictionary.id,
                entry = entry,
                allowRouteFallback = true,
            )
            downloading[missing.dictionary.id] = taskId
            resolved(missing)
        }
    }

    fun remove(missing: MissingDictionary) {
        mutableRemoveError.value = null
        viewModelScope.launch {
            // Leaving the screen must not stop a delete halfway; finding the bundled archive takes a while.
            val deleted = withContext(NonCancellable) {
                try {
                    if (missing.dictionary.bundled) bundled.markDeleted(missing.dictionary.title)
                    repository.delete(missing.dictionary.id)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // E.g. a full storage, where the settings or the registry cannot be written; the card stays.
                    Log.w(TAG, "Removing a dictionary failed", e)
                    mutableRemoveError.value = e.message ?: e.javaClass.simpleName
                    false
                }
            }
            if (deleted) resolved(missing)
        }
    }

    fun downloadAgain(model: DamagedModel) {
        val entry = model.catalogEntry ?: return
        viewModelScope.launch {
            if (appSettings.offlineMode.first()) return@launch
            imports.downloadModel(entry)
        }
    }

    fun remove(model: DamagedModel) {
        viewModelScope.launch {
            try {
                withContext(NonCancellable) { models.delete(listOf(model.id)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The card stays while the model is there.
                Log.w(TAG, "Removing a model failed", e)
            }
        }
    }

    private fun resolved(missing: MissingDictionary) {
        checked.value = checked.value.mapNotNull { problem ->
            if (problem !is HomeProblem.MissingDictionaries) return@mapNotNull problem
            HomeProblem.MissingDictionaries(problem.dictionaries - missing).takeIf { it.dictionaries.isNotEmpty() }
        }
    }

    fun switchToConfiguredAnki(language: Language) {
        viewModelScope.launch {
            val current = ankiSettings.currentLanguageSettings(language)
            val target = current.profiles.firstOrNull { it.kind == FlashcardProfileKind.ANKI && it.configured }
                ?: return@launch
            ankiSettings.setActiveProfile(language, target.id)
            refresh()
        }
    }

    fun dismissAudioFailures() {
        audio.clearFailures()
        checked.value = checked.value.filterNot { it is HomeProblem.AudioSources }
    }

    private companion object {
        const val TAG = "Home"
    }
}

internal fun collectFlashcardHomeProblems(
    languages: LanguageProfilesState,
    settingsByLanguage: Map<Language, LanguageFlashcardSettings>,
    profileProblems: List<ProfileProblem>,
    offlineMode: Boolean,
): List<HomeProblem> = buildList {
    val activeOfflineNaminoriLanguages = hashSetOf<Language>()
    if (offlineMode) {
        for (language in languages.turnedOn) {
            val settings = settingsByLanguage[language] ?: continue
            val active = settings.activeProfile ?: continue
            if (active.kind == FlashcardProfileKind.NAMINORI && active.configured) {
                activeOfflineNaminoriLanguages += language
                val hasAnki = settings.profiles.any { it.kind == FlashcardProfileKind.ANKI && it.configured }
                add(HomeProblem.NaminoriOffline(language, hasAnkiProfile = hasAnki))
            }
        }
    }
    for (item in profileProblems) {
        val settings = settingsByLanguage[item.language]
        if (item.problem == AnkiProblem.NAMINORI_OFFLINE && item.language in activeOfflineNaminoriLanguages &&
            settings?.activeProfileId == item.profileId
        ) {
            continue
        }
        val profileCount = settings?.profiles?.count { it.configured || it.id == item.profileId } ?: 1
        add(
            HomeProblem.FlashcardProfile(
                problem = item.problem,
                language = item.language,
                profileId = item.profileId,
                profileName = item.profileName,
                kind = item.kind,
                showProfileName = profileCount > 1,
                showLanguage = languages.several,
            ),
        )
    }
}

private fun ankiSummary(settings: LanguageFlashcardSettings): AnkiSummary? {
    val active = settings.activeProfile ?: return null
    if (!active.configured) return null
    val multipleConfigured = settings.profiles.count { it.configured } > 1
    val profileName = active.displayName().takeIf { multipleConfigured }
    return when (active.kind) {
        FlashcardProfileKind.ANKI -> AnkiSummary(
            deck = active.deckName.orEmpty(),
            model = active.modelName.orEmpty(),
            isNaminori = false,
            profileName = profileName,
        )
        FlashcardProfileKind.NAMINORI -> AnkiSummary(
            deck = active.naminori.deckName.orEmpty(),
            model = "",
            isNaminori = true,
            profileName = profileName,
        )
    }
}

internal fun isOutdatedWebViewVersion(versionName: String?): Boolean {
    val major = versionName?.split('.')?.firstOrNull()?.toIntOrNull() ?: return false
    // Older WebViews lack syntax used by the shared dictionary renderer.
    return major < 69
}

internal fun checkWebViewVersion(context: Context): String? {
    val info = try {
        WebViewCompat.getCurrentWebViewPackage(context)
    } catch (_: Exception) {
        null
    } ?: return null
    val version = info.versionName ?: return null
    return if (isOutdatedWebViewVersion(version)) version else null
}
