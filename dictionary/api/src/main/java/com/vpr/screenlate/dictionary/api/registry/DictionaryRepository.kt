package com.vpr.screenlate.dictionary.api.registry

import android.database.sqlite.SQLiteException
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.settings.preferenceKey
import com.vpr.screenlate.dictionary.api.DictionaryEngine
import com.vpr.screenlate.dictionary.api.DictionaryImportException
import com.vpr.screenlate.dictionary.api.DictionarySet
import com.vpr.screenlate.dictionary.api.FrequencyOrder
import com.vpr.screenlate.dictionary.api.FrequencySort
import com.vpr.screenlate.dictionary.api.LookupOptions
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.imports.DownloadRouteKind
import com.vpr.screenlate.dictionary.api.imports.ReadingIndexBanks
import com.vpr.screenlate.dictionary.api.imports.TagBanks
import com.vpr.screenlate.dictionary.api.imports.TranscriptionTagBanks
import com.vpr.screenlate.dictionary.api.languages.DictionaryLanguageDetector
import com.vpr.screenlate.dictionary.api.languages.DictionarySample
import com.vpr.screenlate.dictionary.api.model.DictionaryTagNotes
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Registry of imported dictionaries and the single place that changes them. Every change reloads the engine
 * with the enabled dictionaries in priority order.
 */
@Singleton
class DictionaryRepository @Inject constructor(
    private val dao: DictionaryDao,
    private val engine: DictionaryEngine,
    private val storage: DictionaryStorage,
    private val preferences: DataStore<Preferences>,
    private val languageDetector: DictionaryLanguageDetector,
) {
    private val mutex = Mutex()
    private val integrityMutex = Mutex()
    private class LoadedState(val language: Language, val ids: Set<Long>)

    @Volatile
    private var loadedState: LoadedState? = null
    private var sortDictionary: DictionaryEntity? = null
    private var sortAggregateId: Long? = null
    private var frequencyModes: Map<String, String> = emptyMap()
    private var termOrder: List<String> = emptyList()
    private var fallbackTitles: Set<String> = emptySet()
    private val mutableRegistryChanges = MutableStateFlow(0)
    val registryChanges: StateFlow<Int> = mutableRegistryChanges
    private val loadedChanges = AtomicInteger()
    private val mutableIntegrityChanges = MutableStateFlow(0)
    val integrityChanges: StateFlow<Int> = mutableIntegrityChanges

    private class MissingFilesCache(
        val registryGeneration: Int,
        val integrityGeneration: Int,
        val missing: List<DictionaryEntity>,
    )

    @Volatile
    private var missingFilesCache: MissingFilesCache? = null

    /** Changes whenever the registry rows, switches, order, sidecars or files change; unaffected by language switches. */
    val registryGeneration: Int get() = mutableRegistryChanges.value

    /**
     * Changes whenever the engine's loaded dictionary set changes (either a registry change or switching languages).
     * Language-scoped engine state such as CSS styles must key on this generation.
     */
    val loadedGeneration: Int get() = loadedChanges.get()

    /** Alias of [loadedGeneration] kept for callers observing any dictionary or loaded-language change. */
    val generation: Int get() = loadedChanges.get()

    val dictionaries: Flow<List<DictionaryEntity>> = dao.observeAll().onEach { cachedDictionaries = it }

    /** The dictionaries as last read by any screen, for a screen's first frame; null before the first read. */
    @Volatile
    var cachedDictionaries: List<DictionaryEntity>? = null
        private set

    /** The frequency dictionary chosen for sorting [language]'s results; null means the first enabled one. */
    fun sortDictionaryId(language: Language): Flow<Long?> = preferences.data.map { it[sortKey(language)] }

    /** Explicit sort choices from one preferences snapshot. A missing entry uses the language's default. */
    fun sortDictionaryIds(): Flow<Map<Language, Long>> = preferences.data.map { prefs ->
        buildMap {
            for ((language, key) in sortKeys) {
                prefs[key]?.let { put(language, it) }
            }
        }
    }.distinctUntilChanged()

    suspend fun getAll(): List<DictionaryEntity> = dao.getAll()

    suspend fun get(id: Long): DictionaryEntity? = dao.get(id)

    /** Reloads the engine, e.g. after missing files were restored. */
    suspend fun reload() = mutex.withLock { reloadLocked() }

    /**
     * Imports a Yomitan archive. The dictionary [replaces] (an update, whose title may differ) or else one with
     * the same title is replaced and keeps its position and enabled state. Languages come from the matching [catalog]
     * entry, which knows them best (JMdict names none, Wiktionary's merged transcriptions name `all` as the source),
     * then from index.json, then from the replaced dictionary, then from the archive's content
     * ([DictionaryLanguageDetector]), so the dictionary is used for its language only. Frequency and pitch
     * dictionaries keep only a source language. A term dictionary of a language with a reading search gets its
     * [ReadingIndex]. With [formsOnly], or when the replaced dictionary was imported so ([isFormsOnly]), only the
     * archive's inflected forms are kept ([DictionaryEngine.import]). [onRegister] runs after the last check for a
     * cancel, as the dictionary is about to be registered.
     */
    suspend fun import(
        archive: File,
        bundled: Boolean = false,
        replaces: Long? = null,
        catalog: List<CatalogEntry> = emptyList(),
        formsOnly: Boolean = false,
        installRoute: DownloadRouteKind? = null,
        onRegister: suspend () -> Unit = {},
    ): DictionaryEntity {
        val staging = storage.newStagingDirectory()
        try {
            var started = System.currentTimeMillis()
            val onlyForms = formsOnly || replaces?.let { dao.get(it) }?.title?.let(::isFormsOnly) == true
            Log.i(TAG, "Importing an archive of ${archive.length() shr 10} KB (bundled $bundled, replaces $replaces, forms only $onlyForms)")
            val imported = engine.import(archive, staging, onlyForms)
            Log.i(TAG, "Engine import of ${imported.metadata.title} took ${System.currentTimeMillis() - started} ms")
            started = System.currentTimeMillis()
            val tagNotes = runCatching { TagBanks.read(archive) }
                .onFailure { Log.w(TAG, "Reading tag descriptions failed", it) }
                .getOrDefault(emptyMap())
            storage.writeTagNotes(imported.directory, tagNotes)
            if (imported.metadata.pitchCount > 0) {
                runCatching { storage.writeTranscriptionTags(imported.directory, TranscriptionTagBanks.read(archive)) }
                    .onFailure { Log.w(TAG, "Reading or writing transcription tags failed", it) }
            }
            val metadata = imported.metadata
            val kind = DictionaryKind.of(metadata)
            val listed = catalog.firstOrNull { it.kind == kind && it.matches(metadata.indexUrl, metadata.title) }
            val known = replaced(replaces, metadata.title, kind, bundled)
            val source = listed?.sourceLanguage ?: indexSourceLanguage(metadata.sourceLanguage) ?: known?.sourceLanguage
            val indexTarget = indexTargetLanguage(metadata.sourceLanguage, metadata.targetLanguage)
            val target = (listed?.targetLanguage ?: indexTarget ?: known?.targetLanguage).takeIf { kind.hasTarget }
            val detected = if (source == null || (target == null && kind.hasTarget)) {
                runCatching { languageDetector.detect(DictionarySample.of(archive)) }
                    .onFailure { Log.w(TAG, "Detecting the languages failed", it) }
                    .getOrNull()
            } else {
                null
            }
            Log.i(TAG, "Languages of ${metadata.title}: ${source ?: detected?.source} → ${target ?: detected?.target}")
            val support = (source ?: detected?.source).let { Language.of(it) ?: Language.ofDictionaries(it) }?.support
            if (metadata.termCount > 0 && support?.readingSearch == true) {
                val indexStarted = System.currentTimeMillis()
                val readingIndex = runCatching { ReadingIndexBanks.read(archive, support) }
                    .onFailure { Log.w(TAG, "Reading the readings failed", it) }
                    .getOrNull()
                runCatching { storage.writeReadingIndex(imported.directory, readingIndex) }
                    .onFailure { Log.w(TAG, "Writing the reading index failed", it) }
                Log.i(TAG, "Reading index of ${metadata.title} took ${System.currentTimeMillis() - indexStarted} ms")
            }
            if (!engine.verifyStructure(imported.directory)) {
                throw DictionaryImportException("Imported dictionary failed verification")
            }
            storage.writeIntegrityBaseline(imported.directory)
            // The engine's step cannot be stopped; a cancelled import ends here instead of registering its dictionary.
            currentCoroutineContext().ensureActive()
            onRegister()
            var failedAdopted: File? = null
            val (saved, obsoleteDirs) = try {
                mutex.withLock {
                    val existing = replaced(replaces, metadata.title, kind, bundled)
                    val adopted = storage.adopt(imported.directory)
                    var collided: DictionaryEntity? = null
                    var collidedDeleted = false
                    var updatedExisting = false
                    var insertedEntity: DictionaryEntity? = null
                    try {
                        // An update may take the title of another installed dictionary, which it then replaces as well.
                        collided = dao.findByTitle(metadata.title)?.takeIf { it.id != existing?.id }
                        if (collided != null) {
                            dao.delete(collided)
                            collidedDeleted = true
                        }
                        val entity = DictionaryEntity(
                            id = existing?.id ?: 0,
                            title = metadata.title,
                            revision = metadata.revision,
                            kind = kind,
                            sourceLanguage = source ?: detected?.source,
                            targetLanguage = (target ?: detected?.target ?: indexLanguage(metadata.targetLanguage))
                                .takeIf { kind.hasTarget },
                            frequencyMode = metadata.frequencyMode,
                            enabled = existing?.enabled ?: true,
                            priority = existing?.priority ?: (dao.maxPriority() + 1),
                            directory = adopted,
                            termCount = metadata.termCount,
                            frequencyCount = metadata.frequencyCount,
                            pitchCount = metadata.pitchCount,
                            kanjiCount = metadata.kanjiCount,
                            mediaCount = metadata.mediaCount,
                            isUpdatable = metadata.isUpdatable,
                            indexUrl = metadata.indexUrl,
                            downloadUrl = metadata.downloadUrl,
                            author = metadata.author,
                            url = metadata.url,
                            description = metadata.description,
                            attribution = metadata.attribution,
                            bundled = bundled || existing?.bundled == true,
                            importedAt = System.currentTimeMillis(),
                            installRoute = installRoute,
                        )
                        val saved = if (existing == null) {
                            val id = dao.insert(entity)
                            entity.copy(id = id).also { insertedEntity = it }
                        } else {
                            dao.update(entity)
                            updatedExisting = true
                            entity
                        }
                        reloadLocked()
                        // The old files are unmapped only after the reload; delete them outside the lock below.
                        val obsolete = listOfNotNull(existing, collided)
                            .filter { it.directory != saved.directory }
                            .map { storage.directoryOf(it) }
                        Log.i(
                            TAG,
                            "Registered ${saved.title} as ${saved.id} in ${System.currentTimeMillis() - started} ms" +
                                (existing?.let { ", replacing ${it.id} ${it.title}" } ?: "") +
                                (collided?.let { ", removing ${it.id} ${it.title} of the same title" } ?: ""),
                        )
                        saved to obsolete
                    } catch (t: Throwable) {
                        val inserted = insertedEntity
                        val restoredCollided = if (collidedDeleted) collided else null
                        withContext(NonCancellable) {
                            runCatching {
                                when {
                                    inserted != null -> dao.delete(inserted)
                                    updatedExisting && existing != null -> dao.update(existing)
                                }
                                if (restoredCollided != null) {
                                    dao.insert(restoredCollided)
                                }
                            }.onFailure { Log.w(TAG, "Restoring registry state after failed import failed", it) }
                            runCatching { reloadLocked() }
                                .onFailure { Log.w(TAG, "Reloading registry after failed import failed", it) }
                        }
                        failedAdopted = File(storage.root, adopted)
                        throw t
                    }
                }
            } catch (t: Throwable) {
                failedAdopted?.let { dir ->
                    withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
                }
                throw t
            }
            if (obsoleteDirs.isNotEmpty()) {
                withContext(NonCancellable + Dispatchers.IO) {
                    obsoleteDirs.forEach { it.deleteRecursively() }
                }
            }
            return saved
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * The dictionary an import replaces: [replaces], else one with the same title, else the only one of the same
     * [kind] whose title differs just by its revision mark (`Jitendex.org [2026-01-04]` for `[2026-08-11]`), as the
     * collection import lists it as installed ([sameDictionary]).
     */
    private suspend fun replaced(replaces: Long?, title: String, kind: DictionaryKind, bundled: Boolean): DictionaryEntity? =
        replaces?.let { dao.get(it) }
            ?: dao.findByTitle(title)
            ?: sameDictionary(dao.getAll(), title, kind, bundled)

    /**
     * Gives dictionaries that earlier imports registered under index.json's `all` the languages of their catalog entry,
     * or none, so lookups of their language reach them again.
     */
    suspend fun replaceIndexAll(catalog: List<CatalogEntry>) = mutex.withLock {
        var changed = false
        for (dictionary in dao.getAll()) {
            val fixed = withoutIndexAll(dictionary, catalog)
            if (fixed == dictionary) continue
            dao.update(fixed)
            changed = true
            Log.i(TAG, "Replaced the language all of a dictionary: ${dictionary.kind}, source ${fixed.sourceLanguage ?: "unknown"}")
        }
        if (changed) reloadLocked()
    }

    /**
     * Decodes index texts stored raw by earlier versions (a line break as a backslash and `n`), once; see
     * [decodeIndexText].
     */
    suspend fun decodeStoredTexts() = mutex.withLock {
        if (preferences.data.first()[TEXTS_DECODED] == true) return@withLock
        for (dictionary in dao.getAll()) {
            val decoded = dictionary.copy(
                revision = decodeIndexText(dictionary.revision) ?: dictionary.revision,
                author = decodeIndexText(dictionary.author),
                url = decodeIndexText(dictionary.url),
                description = decodeIndexText(dictionary.description),
                attribution = decodeIndexText(dictionary.attribution),
                indexUrl = decodeIndexText(dictionary.indexUrl),
                downloadUrl = decodeIndexText(dictionary.downloadUrl),
            )
            if (decoded != dictionary) dao.update(decoded)
        }
        preferences.edit { it[TEXTS_DECODED] = true }
    }

    /** Sets the languages of a dictionary by hand; null clears one. */
    suspend fun setLanguages(id: Long, source: String?, target: String?) = mutex.withLock {
        val dictionary = dao.get(id) ?: return@withLock
        dao.update(dictionary.copy(sourceLanguage = source, targetLanguage = target.takeIf { dictionary.kind.hasTarget }))
        reloadLocked()
    }

    /** Fills in languages that a dictionary does not have yet, keeping the ones it has. */
    suspend fun fillLanguages(id: Long, source: String?, target: String?) = mutex.withLock {
        val dictionary = dao.get(id) ?: return@withLock
        val filled = dictionary.copy(
            sourceLanguage = dictionary.sourceLanguage ?: source,
            targetLanguage = (dictionary.targetLanguage ?: target).takeIf { dictionary.kind.hasTarget },
        )
        if (filled == dictionary) return@withLock
        dao.update(filled)
        if (filled.sourceLanguage != dictionary.sourceLanguage) reloadLocked()
    }

    suspend fun setEnabled(id: Long, enabled: Boolean) = mutex.withLock {
        val dictionary = dao.get(id) ?: return@withLock
        dao.update(dictionary.copy(enabled = enabled))
        reloadLocked()
    }

    /**
     * Applies a new priority order; [ids] lists every dictionary, highest priority first. [enabled] sets switches in
     * the same step, so the engine reloads once.
     */
    suspend fun reorder(ids: List<Long>, enabled: Map<Long, Boolean> = emptyMap()) = mutex.withLock {
        val byId = dao.getAll().associateBy { it.id }
        dao.update(
            ids.mapNotNull { byId[it] }.mapIndexed { index, dictionary ->
                dictionary.copy(priority = index, enabled = enabled[dictionary.id] ?: dictionary.enabled)
            },
        )
        reloadLocked()
    }

    /**
     * Adds a dictionary from a backup: [files] is a directory in the engine's format (see
     * [DictionaryStorage.newStagingDirectory]) that is moved into storage. One with the same title is replaced and
     * keeps its position and switch; a new one goes last with the switch from [dictionary].
     */
    suspend fun restore(dictionary: DictionaryEntity, files: File): DictionaryEntity {
        val (saved, obsoleteDir) = mutex.withLock {
            val existing = dao.findByTitle(dictionary.title)
            val entity = dictionary.copy(
                id = existing?.id ?: 0,
                enabled = existing?.enabled ?: dictionary.enabled,
                priority = existing?.priority ?: (dao.maxPriority() + 1),
                directory = storage.adopt(files),
            )
            val saved = if (existing == null) {
                entity.copy(id = dao.insert(entity))
            } else {
                dao.update(entity)
                entity
            }
            reloadLocked()
            val obsolete = existing?.takeIf { it.directory != saved.directory }?.let { storage.directoryOf(it) }
            saved to obsolete
        }
        if (obsoleteDir != null) {
            withContext(NonCancellable + Dispatchers.IO) {
                obsoleteDir.deleteRecursively()
            }
        }
        return saved
    }

    /**
     * Saves the order, switches and languages of [dictionaries] (full entries) and the sort dictionaries: a language
     * of [sortDictionaryIds] without a value goes back to the first enabled frequency dictionary.
     */
    suspend fun applyStates(dictionaries: List<DictionaryEntity>, sortDictionaryIds: Map<Language, Long?>) = mutex.withLock {
        dao.update(dictionaries)
        preferences.edit { prefs ->
            for ((language, id) in sortDictionaryIds) {
                if (id != null) prefs[sortKey(language)] = id else prefs.remove(sortKey(language))
            }
        }
        reloadLocked()
    }

    /**
     * Atomically reads the current dictionaries under the registry lock, computes updated entries and sort choices via
     * [transform], persists them, and reloads the engine once.
     */
    suspend fun <T> updateStates(
        transform: (installed: List<DictionaryEntity>) -> Pair<StatesUpdate, T>,
    ): T = mutex.withLock {
        val installed = dao.getAll()
        val (update, result) = transform(installed)
        dao.update(update.dictionaries)
        preferences.edit { prefs ->
            for ((language, id) in update.sortDictionaryIds) {
                if (id != null) prefs[sortKey(language)] = id else prefs.remove(sortKey(language))
            }
        }
        reloadLocked()
        result
    }

    suspend fun delete(id: Long) {
        val dir = mutex.withLock {
            val dictionary = withContext(Dispatchers.IO) { dao.get(id) }
            if (dictionary == null) {
                Log.i(TAG, "Dictionary $id to delete is already gone")
                return@withLock null
            }
            Log.i(TAG, "Deleting $id ${dictionary.title}")
            withContext(Dispatchers.IO) { dao.delete(dictionary) }
            reloadLocked()
            storage.directoryOf(dictionary)
        } ?: return
        withContext(NonCancellable + Dispatchers.IO) {
            if (!dir.deleteRecursively()) Log.w(TAG, "Some files of $id were not deleted")
        }
    }

    /** Deletes every dictionary and forgets the chosen sort dictionary. */
    suspend fun deleteAll() {
        val dirs = mutex.withLock {
            val all = withContext(Dispatchers.IO) { dao.getAll() }
            Log.i(TAG, "Deleting all ${all.size} dictionaries")
            withContext(Dispatchers.IO) { dao.deleteAll() }
            preferences.edit { prefs -> Language.entries.forEach { prefs.remove(sortKey(it)) } }
            reloadLocked()
            all.map { storage.directoryOf(it) }
        }
        if (dirs.isEmpty()) return
        withContext(NonCancellable + Dispatchers.IO) {
            val kept = dirs.count { !it.deleteRecursively() }
            if (kept > 0) Log.w(TAG, "Files of $kept dictionaries were not all deleted")
        }
    }

    /** Lookup inputs for one language. Loading a different engine session does not emit a change. */
    fun lookupInputs(language: Language): Flow<DictionaryLookupInputs> = registryChanges.map {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val candidates = dao.getAll().filter { isLoadedCandidate(it, language) }
                val dictionaries = candidates
                    // Relative order is significant. Unrelated rows can shift absolute priority values.
                    .map { it.copy(priority = 0) }
                val tagNotes = candidates.filter { it.bundled && storage.hasTagNotes(it) }.mapTo(hashSetOf()) { it.id }
                val sortId = preferences.data.first()[sortKey(language)]
                val frequencies = candidates.filter { it.isFor(language) && it.frequencyCount > 0 }
                val modes = frequencies.mapNotNull { dictionary ->
                    dictionary.frequencyMode?.let { dictionary.title to it }
                }.toMap()
                val sortMode = FrequencySort.modeForId(sortId)?.takeIf {
                    frequencies.count { dictionary -> FrequencySort.isRankBased(dictionary.frequencyMode) } >= 2
                }
                DictionaryLookupInputs(dictionaries, sortId, tagNotes, modes, sortMode)
            }
        }
    }.retryWhen { cause, _ ->
        if (cause !is IOException && cause !is SQLiteException) return@retryWhen false
        delay(LOOKUP_INPUT_RETRY_MS)
        true
    }.distinctUntilChanged()

    /** Keeps [language]'s dictionaries loaded and unchanged until [query] finishes. Do not call registry mutations inside it. */
    suspend fun <T> withLookup(language: Language, query: suspend (PreparedLookup) -> T): T = mutex.withLock {
        query(prepareLookupLocked(language))
    }

    private suspend fun prepareLookupLocked(language: Language): PreparedLookup {
        if (loadedState?.language != language) load(language)
        val aggregate = FrequencySort.titleForId(sortAggregateId)
        val sort = sortDictionary
        return PreparedLookup(
            options = LookupOptions(
                frequencyDictionary = aggregate ?: sort?.title,
                frequencyOrder = when {
                    aggregate != null -> FrequencyOrder.ASCENDING
                    sort == null -> FrequencyOrder.DISABLED
                    sort.frequencyMode == "occurrence-based" -> FrequencyOrder.DESCENDING
                    else -> FrequencyOrder.ASCENDING
                },
            ),
            termDictionaries = termOrder,
            fallbackDictionaries = fallbackTitles,
            frequencyModes = frequencyModes,
        )
    }

    /** Active aggregate frequency sort mode (`"harmonic"` or `"average"`) for [language], or null when sorting by one dictionary. */
    suspend fun sortFrequencyMode(language: Language): String? = withContext(Dispatchers.IO) {
        val chosen = preferences.data.first()[sortKey(language)]
        val mode = FrequencySort.modeForId(chosen) ?: return@withContext null
        val rankBasedCount = dao.getAll().count {
            it.frequencyCount > 0 && FrequencySort.isRankBased(it.frequencyMode) && usable(it, language)
        }
        mode.takeIf { rankBasedCount >= 2 }
    }

    suspend fun setSortDictionary(language: Language, id: Long) = mutex.withLock {
        preferences.edit { it[sortKey(language)] = id }
        reloadLocked()
    }

    /** As [setSortDictionary], unless another installed dictionary or aggregate sort was chosen for [language]. */
    suspend fun preferSortDictionary(language: Language, id: Long) = mutex.withLock {
        val chosen = preferences.data.first()[sortKey(language)]
        if (chosen != null && chosen != id && (FrequencySort.isAggregateId(chosen) || dao.getAll().any { it.id == chosen })) {
            return@withLock
        }
        preferences.edit { it[sortKey(language)] = id }
        reloadLocked()
    }

    /**
     * Deletes storage leftovers: directories of no dictionary and the temporary files of imports cut short. Call from
     * the import queue, where no other import runs; [archivesInUse] are kept (see [importLeftovers]).
     */
    suspend fun cleanUp(archivesInUse: Set<String>?) {
        // Listed under the lock, so no import is between moving its directory in and registering it; deleted after it,
        // as a large directory takes a while and lookups wait for the lock.
        val orphans = mutex.withLock { storage.orphans(dao.getAll().map { it.directory }) }
        orphans.forEach { it.deleteRecursively() }
        val leftovers = storage.removeImportLeftovers(archivesInUse)
        Log.i(
            TAG,
            "Cleaned up ${orphans.size} directories of no dictionary and $leftovers import leftovers" +
                (archivesInUse?.let { ", kept ${it.size} queued archives" } ?: ", kept every archive (queued by an older version)"),
        )
    }

    private suspend fun reloadLocked() {
        missingFilesCache = null
        mutableRegistryChanges.update { it + 1 }
        loadedChanges.incrementAndGet()
        loadedState?.language?.let { load(it) }
    }

    /** Tag descriptions of the enabled dictionaries that have any, for the popup. */
    suspend fun tagNotes(): List<DictionaryTagNotes> = withContext(Dispatchers.IO) {
        dao.getAll().filter { it.enabled }.mapNotNull { dictionary ->
            storage.tagNotes(dictionary).takeIf { it.isNotEmpty() }
                ?.let { DictionaryTagNotes(dictionary.title, it, sourceLanguage = dictionary.sourceLanguage) }
        }
    }

    /** The transcription tags of the enabled dictionaries that kept any, by title. */
    suspend fun transcriptionTags(): Map<String, TranscriptionTags> = withContext(Dispatchers.IO) {
        dao.getAll().filter { it.enabled && it.pitchCount > 0 }.mapNotNull { dictionary ->
            storage.transcriptionTags(dictionary)?.let { dictionary.title to it }
        }.toMap()
    }

    /** The reading indexes of [language]'s enabled term dictionaries that have one, highest priority first. */
    suspend fun readingIndexes(language: Language): List<ReadingIndex> = withContext(Dispatchers.IO) {
        dao.getAll().filter { it.termCount > 0 && usable(it, language) }.mapNotNull { storage.readingIndex(it) }
    }

    /**
     * Saves tag descriptions for bundled dictionaries imported before they were kept, reading them from [source]
     * by title; bundled dictionaries it has nothing for are marked as having none, so this runs once.
     */
    suspend fun fillBundledTagNotes(source: suspend (title: String) -> Map<String, String>?) = withContext(Dispatchers.IO) {
        val missing = dao.getAll().filter { it.bundled && storage.hasFiles(it) && !storage.hasTagNotes(it) }
        for (dictionary in missing) {
            val notes = runCatching { source(dictionary.title) }.getOrNull().orEmpty()
            storage.writeTagNotes(storage.directoryOf(dictionary), notes)
        }
        if (missing.isNotEmpty()) mutableRegistryChanges.update { it + 1 }
    }

    /** Whether lookups in [language] search a dictionary with definitions; reads the registry without loading the engine. */
    suspend fun hasTermDictionaries(language: Language): Boolean = withContext(Dispatchers.IO) {
        dao.getAll().any { it.termCount > 0 && usable(it, language) }
    }

    /**
     * Dictionaries whose files are gone, cut short or failed integrity checks (always scans disk and refreshes the cache).
     */
    suspend fun missingFiles(): List<DictionaryEntity> = withContext(Dispatchers.IO) {
        val regGen = mutableRegistryChanges.value
        val intGen = mutableIntegrityChanges.value
        val missing = dao.getAll().filter { !isIntactQuick(it) }.also { found ->
            if (found.isNotEmpty()) Log.w(TAG, "Files missing: ${found.map { "${it.id} ${it.title}" }}")
        }
        if (mutableRegistryChanges.value == regGen && mutableIntegrityChanges.value == intGen) {
            missingFilesCache = MissingFilesCache(regGen, intGen, missing)
        }
        missing
    }

    /** Cached view of [missingFiles] per `(registryGeneration, integrityChanges)` to avoid disk scans on UI tab switches. */
    suspend fun cachedMissingFiles(): List<DictionaryEntity> {
        val regGen = mutableRegistryChanges.value
        val intGen = mutableIntegrityChanges.value
        missingFilesCache?.takeIf { it.registryGeneration == regGen && it.integrityGeneration == intGen }?.let {
            return it.missing
        }
        return missingFiles()
    }

    /**
     * Runs a full manual integrity check over every installed dictionary, comparing SHA-256 checksums against recorded
     * baselines or structurally verifying pre-existing installs (and recording their baseline on success). Newly
     * detected damaged dictionaries are isolated from the active engine session.
     */
    suspend fun verifyIntegrity(): IntegrityScanSummary = withContext(Dispatchers.IO) {
        integrityMutex.withLock {
            var verified = 0
            var legacyBaselined = 0
            val damaged = mutableListOf<DictionaryEntity>()
            var reloaded = false
            var scannedAny = false
            var completed = false
            var availabilityChanged = false
            try {
                for (dictionary in dao.getAll()) {
                    currentCoroutineContext().ensureActive()
                    val directory = storage.directoryOf(dictionary)
                    val wasIntact = dictionary.enabled && isIntactQuick(dictionary)
                    scannedAny = true
                    val status = storage.verifyIntegrity(dictionary) { engine.verifyStructure(directory) }
                    if (dao.get(dictionary.id)?.directory != dictionary.directory) continue
                    if (dictionary.enabled && wasIntact != (status != DictionaryIntegrityStatus.DAMAGED)) {
                        availabilityChanged = true
                    }
                    when (status) {
                        DictionaryIntegrityStatus.VERIFIED -> verified++
                        DictionaryIntegrityStatus.LEGACY_BASELINED -> legacyBaselined++
                        DictionaryIntegrityStatus.DAMAGED -> damaged += dictionary
                    }
                }
                mutex.withLock {
                    val loaded = loadedState
                    if (loaded == null) {
                        if (availabilityChanged) {
                            reloadLocked()
                            reloaded = true
                        }
                    } else {
                        // The engine can switch languages while the files are being verified.
                        val intact = dao.getAll().filter { isLoadedCandidate(it, loaded.language) }.mapTo(hashSetOf()) { it.id }
                        if (intact != loaded.ids) {
                            reloadLocked()
                            reloaded = true
                        }
                    }
                }
                completed = true
            } finally {
                if (scannedAny) {
                    if (!completed) withContext(NonCancellable) {
                        mutex.withLock {
                            // A marker may have changed before a cancelled scan could reload the engine.
                            loadedState = null
                            loadedChanges.incrementAndGet()
                        }
                    }
                    missingFilesCache = null
                    if (!reloaded) mutableRegistryChanges.update { it + 1 }
                    mutableIntegrityChanges.update { it + 1 }
                }
            }
            IntegrityScanSummary(verified, legacyBaselined, damaged)
        }
    }

    private fun isLoadedCandidate(dictionary: DictionaryEntity, language: Language): Boolean =
        usable(dictionary, language) || (dictionary.enabled && !dictionary.isFor(language) && dictionary.isReadBy(language) && isIntactQuick(dictionary))

    private fun isIntactQuick(dictionary: DictionaryEntity): Boolean =
        storage.isQuicklyIntact(dictionary, engine.isComplete(storage.directoryOf(dictionary)))

    /** The bytes the files of each of [dictionaries] take on disk, by id. */
    suspend fun sizes(dictionaries: List<DictionaryEntity>): Map<Long, Long> = withContext(Dispatchers.IO) {
        dictionaries.associate { dictionary ->
            dictionary.id to storage.directoryOf(dictionary).walk().filter(File::isFile).sumOf(File::length)
        }
    }

    private suspend fun load(language: Language) = withContext(Dispatchers.IO) {
        val all = dao.getAll()
        val enabled = all.filter { usable(it, language) }
        // Only definitions (isReadBy): the fallback language's frequencies, transcriptions and characters are not this
        // language's.
        val fallback = all.filter { it.enabled && !it.isFor(language) && it.isReadBy(language) && isIntactQuick(it) }
        val terms = enabled.filter { it.termCount > 0 } + fallback
        fun List<DictionaryEntity>.directories() = map { storage.directoryOf(it) }
        engine.load(
            DictionarySet(
                terms = terms.directories(),
                frequencies = enabled.filter { it.frequencyCount > 0 }.directories(),
                pitches = enabled.filter { it.pitchCount > 0 }.directories(),
                kanji = enabled.filter { it.kanjiCount > 0 }.directories(),
            ),
        )
        val frequencies = enabled.filter { it.frequencyCount > 0 }
        val preferred = preferences.data.first()[sortKey(language)]
        val rankBased = frequencies.filter { FrequencySort.isRankBased(it.frequencyMode) }
        sortAggregateId = preferred?.takeIf { FrequencySort.isAggregateId(it) && rankBased.size >= 2 }
        sortDictionary = if (sortAggregateId != null) {
            null
        } else {
            frequencies.firstOrNull { it.id == preferred } ?: frequencies.firstOrNull()
        }
        frequencyModes = frequencies.mapNotNull { entity -> entity.frequencyMode?.let { entity.title to it } }.toMap()
        termOrder = terms.map { it.title }
        fallbackTitles = fallback.mapTo(HashSet()) { it.title }
        loadedState = LoadedState(language, (enabled + fallback).mapTo(HashSet()) { it.id })
        loadedChanges.incrementAndGet()
    }

    /** Whether lookups in [language] load [dictionary]. */
    private fun usable(dictionary: DictionaryEntity, language: Language): Boolean =
        dictionary.enabled && dictionary.isFor(language) && isIntactQuick(dictionary)
}

/**
 * @property termDictionaries titles of the loaded term dictionaries, highest priority first.
 * @property fallbackDictionaries titles of those among [termDictionaries] that are the fallback language's
 *   (`LanguageSupport.fallbackLanguage`), loaded after the language's own; see `DictionaryLookup.preferringOwn`.
 */
data class PreparedLookup(
    val options: LookupOptions,
    val termDictionaries: List<String>,
    val fallbackDictionaries: Set<String> = emptySet(),
    val frequencyModes: Map<String, String> = emptyMap(),
)

/** Registry inputs that affect a lookup or its page assets. */
data class DictionaryLookupInputs internal constructor(
    private val dictionaries: List<DictionaryEntity>,
    private val sortId: Long?,
    private val bundledTagNotes: Set<Long>,
    val frequencyModes: Map<String, String>,
    val sortFrequencyMode: String?,
)

/** Updated dictionary rows and sort-dictionary preferences written atomically by [DictionaryRepository.updateStates]. */
data class StatesUpdate(
    val dictionaries: List<DictionaryEntity>,
    val sortDictionaryIds: Map<Language, Long?>,
)

private val sortKeys = Language.entries.associateWith { longPreferencesKey(it.preferenceKey("sort_dictionary_id")) }

private fun sortKey(language: Language) = sortKeys.getValue(language)

private const val LOOKUP_INPUT_RETRY_MS = 1_000L
private val TEXTS_DECODED = booleanPreferencesKey("index_texts_decoded")
private const val TAG = "DictionaryRepository"

/** A language code from index.json; `all`, which Wiktionary's merged dictionaries give, names no single language. */
internal fun indexLanguage(code: String?): String? = code?.takeUnless { it.isBlank() || it == INDEX_ALL }

/**
 * The dictionaries' language an index's source language names: another code of an app language reads as that
 * language's (Wiktionary's Bokmål and Nynorsk dictionaries, nb and nn, as Norwegian's no); a language's own code stays.
 */
internal fun indexSourceLanguage(code: String?): String? =
    indexLanguage(code)?.let { Language.of(it)?.takeIf { language -> language.code != it }?.dictionaryCode ?: it }

/**
 * The definitions' language an index names, or null when detection should decide: an index with a target language
 * but no source one (KRDICT for Yomitan says only "ko" in every gloss language) names the language the dictionary is
 * for. Such a target is still used when detection cannot tell.
 */
internal fun indexTargetLanguage(source: String?, target: String?): String? =
    indexLanguage(target).takeIf { indexLanguage(source) != null }

/** [dictionary] with a language `all` replaced by its [catalog] entry's, or by none. */
internal fun withoutIndexAll(dictionary: DictionaryEntity, catalog: List<CatalogEntry>): DictionaryEntity {
    if (dictionary.sourceLanguage != INDEX_ALL && dictionary.targetLanguage != INDEX_ALL) return dictionary
    val listed = catalog.firstOrNull { it.matches(dictionary) }
    fun fixed(code: String?, listedCode: String?) = if (code == INDEX_ALL) listedCode else code
    return dictionary.copy(
        sourceLanguage = fixed(dictionary.sourceLanguage, listed?.sourceLanguage),
        targetLanguage = fixed(dictionary.targetLanguage, listed?.targetLanguage).takeIf { dictionary.kind.hasTarget },
    )
}

private const val INDEX_ALL = "all"
