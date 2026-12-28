package com.vpr.screenlate.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.vpr.screenlate.BuildConfig
import com.vpr.screenlate.core.ai.AiSecretStore
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.naminori.InMemoryNaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriStatusCache
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.core.common.language.lookupDictionaryCodes
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
import com.vpr.screenlate.dictionary.api.FrequencySort
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.imports.DictionaryImports
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import com.vpr.screenlate.dictionary.api.registry.StatesUpdate
import com.vpr.screenlate.dictionary.api.registry.keptTermDictionaries
import com.vpr.screenlate.overlay.fonts.FontBackup
import com.vpr.screenlate.overlay.fonts.InstalledFont
import com.vpr.screenlate.overlay.fonts.PopupFonts
import com.vpr.screenlate.settings.EInkSizes
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface BackupState {
    data object Idle : BackupState

    /** @property progress 0..1, or null while the size is unknown. */
    data class Working(val restoring: Boolean, val progress: Float?) : BackupState

    data class Created(val bytes: Long, val dictionaries: Int) : BackupState

    /**
     * A backup chosen for restoring.
     *
     * @property sections what it offers: the manifest's sections, and the fonts of an older backup, which has them
     *   with the popup settings.
     * @property listed the language of each dictionary in its list.
     * @property fonts its fonts, keyed by id.
     * @property dictionaryFiles the dictionaries whose files it holds, keyed by their index in its list.
     * @property languages its languages, keyed by code, with the size of their recognition models.
     */
    data class Loaded(
        val uri: Uri,
        val manifest: BackupManifest,
        val sections: List<BackupSection>,
        val listed: List<String?>,
        val fonts: List<BackupFile>,
        val dictionaryFiles: List<BackupFile>,
        val languages: List<BackupFile>,
        val sectionLanguages: Map<BackupSection, List<BackupFile>> = emptyMap(),
    ) : BackupState

    data class Restored(val summary: RestoreSummary) : BackupState

    data class Failed(
        val reason: BackupFailure,
        val uri: Uri? = null,
        val detectedKind: DetectedFileKind = DetectedFileKind.UNKNOWN,
    ) : BackupState
}

enum class BackupFailure { NOT_BACKUP, NEWER_VERSION, WRITE, READ }

/**
 * A font, dictionary or language a backup can hold.
 *
 * @property key what a [FileChoice] keeps: a font's id, a dictionary's title, its index in a backup's list, or a
 *   language's code.
 * @property bytes null when unknown (dictionaries in backups of older versions); for a language, the size of its
 *   recognition models, null without any.
 * @property languages the codes of the languages whose file it is (a font one script's languages share); empty for one
 *   every language shares.
 */
data class BackupFile(val key: String, val name: String, val bytes: Long?, val languages: List<String> = emptyList())

/**
 * The installed fonts and the dictionaries with files, which a backup can hold, in their order on screen. Those of
 * languages that are not turned on are left out.
 *
 * @property listed the language of each dictionary for the dictionary list.
 * @property languages the turned-on languages, keyed by code, with the size of their recognition models.
 */
data class BackupFiles(
    val fonts: List<BackupFile>,
    val dictionaries: List<BackupFile>,
    val listed: List<String?>,
    val languages: List<BackupFile>,
)

/**
 * @property settings sections restored from the settings file.
 * @property dictionaryFiles dictionaries added or replaced from the files.
 * @property failed dictionaries and recognition models whose files could not be restored.
 * @property missing dictionaries in the list that are neither installed nor in the backup's files.
 * @property models recognition models installed from the backup.
 * @property turnedOn languages the restore turned on.
 */
data class RestoreSummary(
    val settings: List<BackupSection>,
    val fonts: Int?,
    val dictionaryFiles: Int?,
    val failed: List<String>,
    val listApplied: Boolean,
    val missing: List<String>,
    val keptOn: List<String> = emptyList(),
    val models: Int = 0,
    val turnedOn: List<Language> = emptyList(),
)

/**
 * Creates and restores backups of the chosen parts: settings sections, the dictionary list, fonts, and dictionaries
 * in the app's own format, of the chosen languages with their recognition models. Runs in its own scope, so leaving
 * the screen does not stop it.
 */
@Singleton
class BackupManager internal constructor(
    private val context: Context,
    private val preferences: DataStore<Preferences>,
    private val dictionaries: DictionaryRepository,
    private val storage: DictionaryStorage,
    private val fonts: PopupFonts,
    private val appSettings: AppSettingsRepository,
    private val eInkSizes: EInkSizes,
    private val profiles: LanguageProfiles,
    private val models: OcrModelStore,
    private val catalog: DictionaryCatalog,
    private val aiService: AiService,
    private val aiSecretStore: AiSecretStore,
    private val naminoriSecretStore: NaminoriSecretStore = InMemoryNaminoriSecretStore(),
    private val naminoriStatusCache: NaminoriStatusCache = NaminoriStatusCache(),
    private val invalidateAnkiNotes: () -> Unit = {},
    private val cancelActiveImports: suspend () -> Unit,
    private val restoreWhileImportsPaused: suspend (suspend () -> RestoreSummary) -> RestoreSummary = { it() },
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        preferences: DataStore<Preferences>,
        dictionaries: DictionaryRepository,
        storage: DictionaryStorage,
        fonts: PopupFonts,
        appSettings: AppSettingsRepository,
        eInkSizes: EInkSizes,
        profiles: LanguageProfiles,
        models: OcrModelStore,
        catalog: DictionaryCatalog,
        aiService: AiService,
        aiSecretStore: AiSecretStore,
        naminoriSecretStore: NaminoriSecretStore,
        naminoriStatusCache: NaminoriStatusCache,
        ankiNotes: AnkiNotes,
        imports: DictionaryImports,
    ) : this(
        context = context,
        preferences = preferences,
        dictionaries = dictionaries,
        storage = storage,
        fonts = fonts,
        appSettings = appSettings,
        eInkSizes = eInkSizes,
        profiles = profiles,
        models = models,
        catalog = catalog,
        aiService = aiService,
        aiSecretStore = aiSecretStore,
        naminoriSecretStore = naminoriSecretStore,
        naminoriStatusCache = naminoriStatusCache,
        invalidateAnkiNotes = ankiNotes::invalidateNaminori,
        cancelActiveImports = { imports.cancelAll() },
        restoreWhileImportsPaused = { block -> imports.withImportsPaused(block) },
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = mutableState
    private val operation = Mutex()
    private var job: Job? = null

    private val busy: Boolean get() = job?.isActive == true

    /** Removes abandoned font staging directories between backup operations. */
    suspend fun cleanupStagedFonts() = runWhenIdle {
        context.cacheDir.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith(FONT_STAGING_PREFIX) }
            .forEach { it.deleteRecursively() }
    }

    /** Runs an operation that needs exclusive access to backup state. */
    suspend fun runWhenIdle(block: suspend () -> Unit) {
        job?.join()
        operation.withLock { block() }
    }

    private fun launchOperation(block: suspend () -> Unit): Job = scope.launch { operation.withLock { block() } }

    fun reset() {
        if (!busy) mutableState.value = BackupState.Idle
    }

    /** The fonts, dictionaries and languages a backup can hold now, with their sizes. */
    suspend fun files(): BackupFiles = withContext(Dispatchers.IO) {
        fonts.ensureLoaded()
        models.ensureInitialized()
        val sizes = fonts.sizes()
        val turnedOn = profiles.current().turnedOn
        val codes = turnedOn.flatMap { listOf(it.code) + it.lookupDictionaryCodes }
        val installed = dictionaries.getAll().filter { it.sourceLanguage == null || it.sourceLanguage in codes }
        val modelLanguages = modelLanguages()
        BackupFiles(
            fonts = fonts.installed.value.map { font ->
                BackupFile(font.id, font.family, sizes[font.id], fontLanguages(font))
            }.filter { font -> font.languages.isEmpty() || font.languages.any { it in codes } },
            dictionaries = installed.filter { storage.hasFiles(it) }.map {
                BackupFile(it.title, it.title, bytesOf(storage.directoryOf(it)), listOfNotNull(it.sourceLanguage))
            },
            listed = installed.map { it.sourceLanguage },
            languages = turnedOn.map { language ->
                val bytes = models.models.value.filter { language.code in modelLanguages(it.id) }.sumOf { it.bytes }
                BackupFile(language.code, language.displayName(), bytes.takeIf { it > 0 })
            },
        )
    }

    /** The codes of the languages whose catalog entries use each recognition model. */
    private fun modelLanguages(): (String) -> List<String> {
        val entries = catalog.localCatalog().entries.filter { it.isModel }
        return { id -> entries.filter { it.model == id }.map { it.sourceLanguage }.distinct() }
    }

    /** The languages a catalog font was made for; none for the user's own fonts and fonts offered by their letters. */
    private fun fontLanguages(font: InstalledFont): List<String> =
        font.catalogId?.let { id -> fonts.catalog.firstOrNull { it.id == id }?.languages }.orEmpty()

    /**
     * Writes a backup of [sections] into the document at [uri], with the fonts [fontIds] and the files of the
     * dictionaries titled [dictionaryTitles]. Only the shared settings and dictionaries and those of the [languages]
     * (codes) go in, with the languages' recognition models. Without the dictionary list, only the dictionaries whose
     * files go in are listed.
     */
    fun create(
        uri: Uri,
        sections: Set<BackupSection>,
        fontIds: Set<String>,
        dictionaryTitles: Set<String>,
        languages: Set<String>,
        sectionLanguages: Map<BackupSection, Set<String>> = emptyMap(),
    ) {
        if (busy) return
        job = launchOperation {
            mutableState.value = BackupState.Working(restoring = false, progress = null)
            val result = runCatching {
                val profile = profiles.current()
                val chosen = profile.turnedOn.filterTo(linkedSetOf()) { it.code in languages }
                val backupLanguages = chosen.map { it.code }
                val resolvedSectionLanguages = sectionLanguages.mapValues { (_, codes) ->
                    chosen.filterTo(linkedSetOf()) { it.code in codes }
                }
                val resourceCodes = backupLanguages.toSet() + chosen.flatMap { it.lookupDictionaryCodes }
                val installed = dictionaries.getAll().filter { it.sourceLanguage == null || it.sourceLanguage in resourceCodes }
                val sortChoices = dictionaries.sortDictionaryIds().first()
                val sortIds = chosen.associateWith { sortChoices[it] }
                fun title(id: Long?) = FrequencySort.titleForId(id) ?: installed.firstOrNull { it.id == id }?.title
                val withFiles = if (BackupSection.DICTIONARY_FILES in sections) {
                    installed.filter { it.title in dictionaryTitles && storage.hasFiles(it) }.map { it.id }.toSet()
                } else {
                    emptySet()
                }
                val withList = BackupSection.DICTIONARY_LIST in sections
                val listed = if (withList) installed else installed.filter { it.id in withFiles }
                val fontFiles = if (BackupSection.FONTS in sections) {
                    fonts.ensureLoaded()
                    fonts.backup(fontIds)
                } else {
                    null
                }
                val included = sections.filterTo(linkedSetOf()) {
                    when (it) {
                        BackupSection.FONTS -> fontFiles != null
                        BackupSection.DICTIONARY_FILES -> withFiles.isNotEmpty()
                        else -> true
                    }
                }
                models.ensureInitialized()
                val modelLanguages = modelLanguages()
                val chosenModels = models.models.value.filter { model -> modelLanguages(model.id).any { it in resourceCodes } }
                val settings = TranslationSettingsRepository.withButton(preferences.data.first()).toMutablePreferences()
                val limited = BackupLanguages.limited(profile, chosen)
                if (limited != null) LanguageProfiles.write(settings, limited) else PROFILE_KEYS.forEach { settings.remove(it) }
                val contents = BackupArchive.Contents(
                    manifest = BackupManifest(
                        appVersion = BuildConfig.VERSION_NAME,
                        createdAt = System.currentTimeMillis(),
                        sections = BackupSection.entries.filter { it in included },
                        languages = backupLanguages,
                        models = chosenModels.map { model ->
                            BackupModel(model.id, model.version, model.engine, modelLanguages(model.id).filter { it in resourceCodes }, model.bytes)
                        },
                        sectionLanguages = resolvedSectionLanguages
                            .filterKeys { it in included }
                            .mapKeys { it.key.name }
                            .mapValues { (_, langs) -> langs.map { it.code } }
                            .filterValues { it != backupLanguages },
                    ),
                    settings = BackupPreferences.encode(settings, included, chosen, resolvedSectionLanguages),
                    dictionaries = BackupDictionaryList(
                        dictionaries = listed.map { dictionary ->
                            val files = dictionary.id in withFiles
                            BackupDictionary.of(dictionary, files, bytes = if (files) bytesOf(storage.directoryOf(dictionary)) else 0)
                        },
                        sortDictionary = if (withList) title(sortIds[Language.JAPANESE]) else null,
                        sortDictionaries = if (withList) {
                            sortIds.mapNotNull { (language, id) -> title(id)?.let { language.code to it } }.toMap()
                        } else {
                            emptyMap()
                        },
                    ),
                    fontIndex = fontFiles?.index,
                    fonts = fontFiles?.files.orEmpty(),
                    models = chosenModels.associate { it.id to (it.directory to it.files) },
                    dictionaryFiles = listed.withIndex()
                        .filter { it.value.id in withFiles }
                        .associate { it.index to storage.directoryOf(it.value) },
                )
                val hold = models.holdModels(chosenModels) ?: error("Recognition models changed while preparing the backup")
                hold.use {
                    val total = BackupArchive.size(contents)
                    if (total > 0) mutableState.value = BackupState.Working(restoring = false, progress = 0f)
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("No output")
                    output.use {
                        BackupArchive.write(it, contents) { written ->
                            if (total > 0) mutableState.value = BackupState.Working(false, written.toFloat() / total)
                        }
                    }
                }
                BackupState.Created(bytes = size(uri) ?: 0, dictionaries = withFiles.size)
            }
            mutableState.value = result.getOrElse { error ->
                Log.w(TAG, "Creating the backup failed", error.redacted())
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                BackupState.Failed(BackupFailure.WRITE)
            }
        }
    }

    /** Starts reading the sections in [uri], or returns false while another backup operation is running. */
    fun open(uri: Uri): Boolean {
        if (busy) return false
        mutableState.value = BackupState.Working(restoring = true, progress = null)
        job = launchOperation {
            mutableState.value = runCatching {
                val head = context.contentResolver.openInputStream(uri)?.use { BackupArchive.readHead(it) } ?: error("No input")
                val backupFonts = head.fontIndex?.let { index ->
                    runCatching { FontBackup.decode(index) }.getOrDefault(emptyList())
                }.orEmpty().filter { font -> font.files.all { it.name in head.fontSizes } }
                val fontFiles = backupFonts.map { font ->
                    BackupFile(font.id, font.family, font.files.sumOf { head.fontSizes[it.name] ?: 0 }, fontLanguages(font))
                }
                val list = head.dictionaries.dictionaries
                val languages = BackupLanguages.of(head.manifest, head.settings, list.map { it.sourceLanguage } + fontFiles.flatMap { it.languages })
                val loadedSectionLanguages = head.manifest.sectionLanguages.mapNotNull { (name, codes) ->
                    val section = BackupSection.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
                    val files = codes.mapNotNull { Language.of(it) }.distinct().map { BackupFile(it.code, it.displayName(), null) }
                    section to files
                }.toMap()
                BackupState.Loaded(
                    uri = uri,
                    manifest = head.manifest,
                    sections = BackupSection.entries.filter {
                        it in head.manifest.sections || (it == BackupSection.FONTS && backupFonts.isNotEmpty())
                    },
                    listed = list.map { it.sourceLanguage },
                    fonts = fontFiles,
                    dictionaryFiles = list.withIndex().filter { it.value.files }.map {
                        BackupFile(it.index.toString(), it.value.title, it.value.bytes.takeIf { bytes -> bytes > 0 }, listOfNotNull(it.value.sourceLanguage))
                    },
                    languages = languages.map { language ->
                        val bytes = head.manifest.models.filter { language.code in it.languages }.sumOf { it.bytes }
                        BackupFile(language.code, language.displayName(), bytes.takeIf { it > 0 })
                    },
                    sectionLanguages = loadedSectionLanguages,
                )
            }.getOrElse { error ->
                Log.w(TAG, "Reading the backup failed", error.redacted())
                val reason = failure(error)
                if (reason == BackupFailure.NOT_BACKUP) {
                    BackupState.Failed(reason, uri, FileFormatSniffer.sniff(context, uri))
                } else {
                    BackupState.Failed(reason)
                }
            }
        }
        return true
    }

    /**
     * Replaces the chosen [sections] with the backup's, for the shared settings and those of the [languages] (codes);
     * of its fonts and dictionaries, [fontIds] and the files of the dictionaries at [dictionaryIndices] in its list are
     * added or replace the same ones. The languages' recognition models are installed unless the same version is.
     * When [cancelImports] is true, active dictionary/model imports are cancelled and awaited idle before restoring.
     */
    fun restore(
        uri: Uri,
        sections: Set<BackupSection>,
        fontIds: Set<String>,
        dictionaryIndices: Set<Int>,
        languages: Set<String>,
        cancelImports: Boolean = false,
        affectsImports: Boolean = false,
        sectionLanguages: Map<BackupSection, Set<String>> = emptyMap(),
    ) {
        if (busy) return
        job = launchOperation {
            mutableState.value = BackupState.Working(restoring = true, progress = null)
            mutableState.value = runCatching {
                if (cancelImports) cancelActiveImports()
                val readBackup: suspend () -> RestoreSummary = {
                    restoreFrom(uri, sections, fontIds, dictionaryIndices, languages, sectionLanguages)
                }
                BackupState.Restored(if (affectsImports) restoreWhileImportsPaused(readBackup) else readBackup())
            }.getOrElse { error ->
                Log.w(TAG, "Restoring the backup failed", error.redacted())
                BackupState.Failed(failure(error))
            }
        }
    }

    private suspend fun restoreFrom(
        uri: Uri,
        sections: Set<BackupSection>,
        fontIds: Set<String>,
        dictionaryIndices: Set<Int>,
        languages: Set<String>,
        sectionLanguages: Map<BackupSection, Set<String>> = emptyMap(),
    ): RestoreSummary {
        val total = size(uri)
        val input = context.contentResolver.openInputStream(uri) ?: error("No input")
        return input.use { restoreFromStream(it, total, sections, fontIds, dictionaryIndices, languages, sectionLanguages) }
    }

    internal suspend fun restoreFromStream(
        input: InputStream,
        total: Long?,
        sections: Set<BackupSection>,
        fontIds: Set<String>,
        dictionaryIndices: Set<Int>,
        languages: Set<String>,
        sectionLanguages: Map<BackupSection, Set<String>> = emptyMap(),
    ): RestoreSummary {
        val chosen = Language.entries.filterTo(linkedSetOf()) { it.code in languages }
        val resolvedSectionLanguages = sectionLanguages.mapValues { (_, codes) ->
            Language.entries.filterTo(linkedSetOf()) { it.code in codes }
        }
        val resourceCodes = languages + chosen.flatMap { it.lookupDictionaryCodes }
        val fontDirectory = File(context.cacheDir, "$FONT_STAGING_PREFIX${UUID.randomUUID()}").apply { mkdirs() }
        val staging = mutableMapOf<Int, File>()
        val completedDictionaries = linkedSetOf<Int>()
        val modelStaging = mutableMapOf<String, File>()
        var wantedModels = emptyMap<String, BackupModel>()
        val restoredFiles = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var fontCount: Int? = null
        try {
            val turnedOnBefore = profiles.current().turnedOn
            // Phase 1: stream fonts, models and dictionaries into staging directories only; no persistent state
            // (Room, DataStore, Keystore, fonts, models) is touched until the archive finishes reading cleanly.
            var list = BackupDictionaryList(emptyList())
            models.ensureInitialized()
            val counted = Counting(input) { read ->
                if (total != null && total > 0) mutableState.value = BackupState.Working(true, read.toFloat() / total)
            }
            val head = BackupArchive.read(
                    counted,
                    dictionaryFiles = BackupSection.DICTIONARY_FILES in sections && dictionaryIndices.isNotEmpty(),
                    models = resourceCodes.isNotEmpty(),
                    reader = object : BackupArchive.Reader {
                        override suspend fun font(name: String, input: InputStream) {
                            if (BackupSection.FONTS !in sections) return
                            File(fontDirectory, name).outputStream().use { input.copyTo(it) }
                        }

                        override suspend fun modelFile(id: String, path: String, input: InputStream) {
                            if (id !in wantedModels) return
                            val directory = modelStaging.getOrPut(id) { models.newStagingDirectory() }
                            val file = File(directory, path)
                            file.parentFile?.mkdirs()
                            file.outputStream().use { input.copyTo(it) }
                        }

                        override suspend fun dictionaryFile(index: Int, path: String, input: InputStream) {
                            if (BackupSection.DICTIONARY_FILES !in sections || index !in dictionaryIndices) return
                            val directory = staging.getOrPut(index) { storage.newStagingDirectory() }
                            val file = File(directory, path)
                            file.parentFile?.mkdirs()
                            file.outputStream().use { input.copyTo(it) }
                        }

                        override suspend fun dictionaryDone(index: Int) {
                            if (index !in staging) return
                            if (list.dictionaries.getOrNull(index) == null) {
                                staging.remove(index)?.deleteRecursively()
                            } else {
                                completedDictionaries += index
                            }
                        }
                    },
                    onHead = { head ->
                        list = head.dictionaries
                        wantedModels = head.manifest.models
                            .filter { model -> model.languages.any { it in resourceCodes } && models.model(model.id)?.version != model.version }
                            .associateBy { it.id }
                    },
            )
            // Phase 2: commit staged assets, dictionary list and settings in order.
            if (BackupSection.FONTS in sections) fontCount = fonts.restore(fontDirectory, fontIds)
            var modelCount = 0
            for ((id, directory) in modelStaging.entries.toList()) {
                val model = wantedModels.getValue(id)
                modelStaging.remove(id)
                runCatching { models.restore(id, model.version, model.engine, directory) }
                    .onSuccess { modelCount++ }
                    .onFailure {
                        Log.w(TAG, "Restoring a recognition model failed", it.redacted())
                        failed += id
                    }
            }
            for (index in completedDictionaries) {
                val directory = staging.remove(index) ?: continue
                val dictionary = list.dictionaries.getOrNull(index)
                if (dictionary == null) {
                    directory.deleteRecursively()
                    continue
                }
                runCatching { dictionaries.restore(dictionary.toEntity(directory = ""), directory) }
                    .onSuccess { restoredFiles += dictionary.title }
                    .onFailure {
                        Log.w(TAG, "Restoring a dictionary failed", it.redacted())
                        failed += dictionary.title
                        directory.deleteRecursively()
                    }
            }
            var missing = emptyList<String>()
            var keptOn = emptyList<String>()
            if (BackupSection.DICTIONARY_LIST in sections) {
                val entries = head.dictionaries.dictionaries.filter { it.sourceLanguage == null || it.sourceLanguage in resourceCodes }
                val turnedOnAfter = if (BackupSection.GENERAL in sections) (turnedOnBefore + chosen).distinct() else turnedOnBefore
                val (listMissing, listKeptOn) = dictionaries.updateStates { installed ->
                    val outcome = BackupDictionaries.applyList(installed, entries)
                    val sortIds = chosen.associateWith { language ->
                        head.dictionaries.sortDictionary(language)?.let {
                            FrequencySort.idForTitle(it) ?: BackupDictionaries.match(outcome.updated, it)?.id
                        }
                    }
                    val kept = keptTermDictionaries(installed, outcome.updated, turnedOnAfter, storage::hasFiles).mapTo(hashSetOf()) { it.id }
                    val updated = outcome.updated.map { if (it.id in kept) it.copy(enabled = true) else it }
                    StatesUpdate(updated, sortIds) to (outcome.missing to outcome.updated.filter { it.id in kept }.map { it.title })
                }
                missing = listMissing
                keptOn = listKeptOn
            }
            restoreSettings(head, sections, chosen, resolvedSectionLanguages)
            return RestoreSummary(
                settings = sections.filter { it in PREFERENCE_SECTIONS && it in head.manifest.sections },
                fonts = fontCount,
                dictionaryFiles = restoredFiles.size.takeIf { BackupSection.DICTIONARY_FILES in sections },
                failed = failed,
                listApplied = BackupSection.DICTIONARY_LIST in sections,
                missing = missing,
                keptOn = keptOn,
                models = modelCount,
                turnedOn = profiles.current().turnedOn - turnedOnBefore.toSet(),
            )
        } finally {
            fontDirectory.deleteRecursively()
            staging.values.forEach { it.deleteRecursively() }
            modelStaging.values.forEach { it.deleteRecursively() }
        }
    }

    private suspend fun restoreSettings(
        head: BackupArchive.Head,
        sections: Set<BackupSection>,
        languages: Set<Language>,
        sectionLanguages: Map<BackupSection, Set<Language>> = emptyMap(),
    ) {
        if (sections.none { it in PREFERENCE_SECTIONS }) return
        val backup = BackupPreferences.decode(head.settings)
        val allowedLanguages = head.manifest.languages
            ?.mapNotNullTo(linkedSetOf()) { Language.of(it) }
            ?.let { languages.intersect(it) }
            ?: languages
        // Intersect each section's requested languages with what the backup actually recorded for that section so
        // restoring a partial backup never deletes existing settings for languages absent from the archive.
        val recordedSectionLanguages = head.manifest.sectionLanguages.mapNotNull { (name, codes) ->
            val section = BackupSection.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
            section to codes.mapNotNull { Language.of(it) }.toSet()
        }.toMap()
        val effectiveSectionLanguages = buildMap {
            for ((section, recorded) in recordedSectionLanguages) {
                val requested = sectionLanguages[section] ?: allowedLanguages
                put(section, requested.intersect(recorded))
            }
            for ((section, requested) in sectionLanguages) {
                if (section !in recordedSectionLanguages) put(section, requested)
            }
        }
        val legacySectionOnlyLanguages = effectiveSectionLanguages.mapNotNull { (section, selected) ->
            val extra = head.manifest.legacySectionOnlyLanguages(section).mapNotNull { Language.of(it) }.toSet()
            val chosen = selected.intersect(extra)
            if (chosen.isEmpty()) null else section to chosen
        }.toMap()
        // E-ink mode turned off by the backup brings back the sizes it enlarged, as the switch does; sizes the backup
        // holds are written after that and win.
        if (BackupSection.GENERAL in sections && !BackupPreferences.eInk(backup) && appSettings.eInk.first()) eInkSizes.restore()
        if (BackupSection.AI in sections) {
            aiSecretStore.clearAll()
            aiService.invalidateCache()
        }
        val ankiScope = (legacySectionOnlyLanguages[BackupSection.ANKI] ?: emptySet()) +
            (effectiveSectionLanguages[BackupSection.ANKI] ?: allowedLanguages)
        val wipesNaminoriSecret = BackupSection.ANKI in sections && Language.JAPANESE in ankiScope
        if (wipesNaminoriSecret) {
            naminoriSecretStore.clearToken()
            naminoriStatusCache.invalidateAll()
            invalidateAnkiNotes()
        }
        preferences.edit {
            BackupPreferences.restore(it, backup, sections, allowedLanguages, effectiveSectionLanguages, legacySectionOnlyLanguages)
        }
        if (BackupSection.AI in sections) {
            aiService.invalidateCache()
        }
        if (wipesNaminoriSecret) {
            naminoriStatusCache.invalidateAll()
            invalidateAnkiNotes()
        }
    }

    private fun failure(error: Throwable): BackupFailure = when (error) {
        is BackupArchive.NotBackupException, is java.util.zip.ZipException -> BackupFailure.NOT_BACKUP
        is BackupArchive.NewerFormatException -> BackupFailure.NEWER_VERSION
        else -> BackupFailure.READ
    }

    private fun bytesOf(directory: File): Long = directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun size(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }
    }.getOrNull()

    /** Reports the bytes read so far. */
    private class Counting(input: InputStream, private val onRead: (Long) -> Unit) : FilterInputStream(input) {
        private var total = 0L
        private var reported = 0L

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it.toLong()) }

        private fun count(bytes: Long) {
            total += bytes
            if (total - reported >= REPORT_STEP) {
                reported = total
                onRead(total)
            }
        }
    }

    companion object {
        private const val TAG = "Backup"
        private const val FONT_STAGING_PREFIX = "backup-fonts-"
        private const val REPORT_STEP = 1L shl 20

        private val PROFILE_KEYS = listOf(LanguageProfiles.TURNED_ON, LanguageProfiles.ACTIVE, LanguageProfiles.STARRED, LanguageProfiles.FLAGS)

        /** Sections kept in the settings file. */
        val PREFERENCE_SECTIONS = setOf(
            BackupSection.GENERAL,
            BackupSection.BUBBLE,
            BackupSection.LOOKUP,
            BackupSection.POPUP,
            BackupSection.ANKI,
            BackupSection.AUDIO,
            BackupSection.TRANSLATION,
            BackupSection.AI,
        )
    }
}
