package com.vpr.screenlate.core.anki.audio

import android.content.Context
import android.database.sqlite.SQLiteException
import android.system.ErrnoException
import android.system.Os
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
@ConsistentCopyVisibility
data class OfflineAudioCollection internal constructor(
    val id: String,
    val name: String,
    val language: Language,
    val bytes: Long,
    internal val generation: String,
    val release: OfflineAudioRelease? = null,
    val sources: List<String> = emptyList(),
    val sourceSha256: String? = null,
    val sourceSize: Long? = null,
) {
    val catalogId: String? get() = release?.id
    val revision: Long? get() = release?.revision
}

class DuplicateOfflineAudioException : IOException("Offline audio collection is already imported")

@Serializable
data class OfflineAudioRelease(
    val id: String,
    val revision: Long,
    val commit: String,
    val file: String,
    val sha256: String,
)

data class InstalledOfflineAudio(val collection: OfflineAudioCollection, val available: Boolean)

class OfflineAudioReference internal constructor(
    internal val generation: String,
    internal val rowId: Long,
    val collectionName: String,
    val readingRank: Int = 0,
)

@Singleton
class OfflineAudioCollections internal constructor(
    private val root: File,
    private val cache: File,
    private val moveFile: (File, File) -> Unit = ::rename,
    private val validateDatabase: suspend (File, Language, OfflineAudioRelease?, Boolean, (ByteArray) -> Boolean) -> Unit = ::validateOfflineAudio,
    private val readSources: (File) -> List<String> = ::readOfflineAudioSources,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        File(context.noBackupFilesDir, "offline-audio"),
        File(context.cacheDir, "audio/local"),
    )

    private class CachedDatabase(val generation: String, val database: OfflineAudioDatabase) {
        var readers: Int = 0
        var retired: Boolean = false
    }

    private val registry = File(root, "collections.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val writer = Mutex()
    private var loaded = false
    private var collections = emptyList<OfflineAudioCollection>()
    private val broken = mutableSetOf<String>()
    private val sourcesChecked = mutableSetOf<String>()
    private val openDatabases = HashMap<String, CachedDatabase>()
    private val _installed = MutableStateFlow<List<InstalledOfflineAudio>>(emptyList())
    val installed = _installed.asStateFlow()

    internal suspend fun ensureLoaded() = withContext(Dispatchers.IO) {
        synchronized(lock) { loadForLookup() }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val needsSources = synchronized(lock) {
            if (!loadForLookup()) return@withContext
            publish()
            collections.filter { it.sources.isEmpty() && it.generation !in sourcesChecked && usable(it) }
        }
        if (needsSources.isEmpty()) return@withContext
        val discovered = needsSources.map { pack ->
            val found = runCatching { readSources(databaseFile(pack.generation)) }.getOrDefault(emptyList())
            pack.generation to found
        }.toMap()
        val emptySources = discovered.filterValues { it.isEmpty() }.keys
        if (emptySources.isNotEmpty()) {
            synchronized(lock) { sourcesChecked.addAll(emptySources) }
        }
        val nonEmpty = discovered.filterValues { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return@withContext
        // Non-blocking lock so lookups never stall behind a long-running import/download.
        if (!writer.tryLock()) return@withContext
        try {
            val next = synchronized(lock) {
                if (!loadForLookup()) return@synchronized null
                var changed = false
                val updated = collections.map { pack ->
                    val found = nonEmpty[pack.generation]
                    if (found != null && pack.sources.isEmpty()) {
                        changed = true
                        pack.copy(sources = found)
                    } else {
                        pack
                    }
                }
                if (changed) {
                    updated
                } else {
                    sourcesChecked.addAll(nonEmpty.keys)
                    null
                }
            }
            if (next != null) {
                runCatching { commitUnderWriter(next) }.onSuccess {
                    synchronized(lock) { sourcesChecked.addAll(nonEmpty.keys) }
                }.onFailure {
                    Log.w(TAG, "Persisting discovered offline audio sources failed", it.redacted())
                }
            }
        } finally {
            writer.unlock()
        }
    }

    /** The caller writes a complete SQLite database into [build]'s staging file. */
    suspend fun install(
        name: String,
        language: Language,
        replaces: String?,
        operationId: UUID,
        release: OfflineAudioRelease? = null,
        sourceSize: () -> Long? = { null },
        sourceSha256: () -> String? = { null },
        runQuickCheck: () -> Boolean = { true },
        build: suspend (File) -> Unit,
    ) = withContext(Dispatchers.IO) {
        writer.withLock {
            synchronized(lock) {
                load()
                if (collections.any { it.generation == operationId.toString() }) return@withLock
                if (release != null && collections.any { installed ->
                        installed.catalogId == release.id && (
                            (installed.revision ?: 0L) > release.revision ||
                                (installed.revision == release.revision && usable(installed))
                            )
                    }
                ) return@withLock
                if (replaces != null && collections.none { it.id == replaces && it.language == language }) {
                    throw IOException("Offline audio collection is no longer installed")
                }
            }
            val generation = operationId.toString()
            val stage = File(root, "$generation.partial")
            val file = databaseFile(generation)
            val probe = File(root, "$generation.probe")
            val job = currentCoroutineContext()
            try {
                build(stage)
                job.ensureActive()
                val resolvedSha256 = sourceSha256()?.lowercase()?.takeIf(String::isNotBlank)
                val resolvedSize = sourceSize()?.takeIf { it > 0L }
                var effectiveReplaces = replaces
                if (resolvedSha256 != null) {
                    synchronized(lock) {
                        val hasUsableDuplicate = collections.any {
                            it.language == language &&
                                it.id != effectiveReplaces &&
                                it.sourceSha256.equals(resolvedSha256, ignoreCase = true) &&
                                usable(it)
                        }
                        if (hasUsableDuplicate) throw DuplicateOfflineAudioException()
                        if (effectiveReplaces == null) {
                            val brokenMatch = collections.firstOrNull {
                                it.language == language &&
                                    it.sourceSha256.equals(resolvedSha256, ignoreCase = true) &&
                                    !usable(it)
                            }
                            if (brokenMatch != null) effectiveReplaces = brokenMatch.id
                        }
                    }
                }
                validateDatabase(stage, language, release, runQuickCheck()) { data ->
                    job.ensureActive()
                    if (offlineAudioExtension(data) == null) {
                        false
                    } else {
                        probe.writeBytes(data)
                        playableAudioFile(probe)
                    }
                }
                job.ensureActive()
                val discoveredSources = readSources(stage)
                FileOutputStream(stage, true).use { it.fd.sync() }
                val id = effectiveReplaces ?: operationId.toString()
                val (next, priorGeneration) = synchronized(lock) {
                    job.ensureActive()
                    if (resolvedSha256 != null) {
                        val hasUsableDuplicate = collections.any {
                            it.language == language &&
                                it.id != id &&
                                it.sourceSha256.equals(resolvedSha256, ignoreCase = true) &&
                                usable(it)
                        }
                        if (hasUsableDuplicate) throw DuplicateOfflineAudioException()
                    }
                    val otherNames = collections
                        .filter { it.language == language && it.id != id }
                        .map { it.name }
                    val finalName = if (release != null) {
                        name.take(120)
                    } else {
                        OfflineAudioOrdering.disambiguateCollectionName(name, otherNames)
                    }
                    val collection = OfflineAudioCollection(
                        id = id,
                        name = finalName,
                        language = language,
                        bytes = stage.length(),
                        generation = generation,
                        release = release,
                        sources = discoveredSources,
                        sourceSha256 = resolvedSha256,
                        sourceSize = resolvedSize,
                    )
                    val prior = collections.firstOrNull { it.id == id }
                    val updated = if (prior == null) collections + collection else collections.map {
                        if (it.id == id) collection else it
                    }
                    updated to prior?.generation
                }
                moveFile(stage, file)
                val retiredDb = commitUnderWriter(next)
                retiredDb.forEach { runCatching { it.close() } }
                priorGeneration?.let { deleteGenerationFiles(it) }
            } finally {
                probe.delete()
                stage.delete()
                File(root, "$generation.partial-journal").delete()
                File(root, "$generation.partial-wal").delete()
                File(root, "$generation.partial-shm").delete()
                File(root, "$generation.partial.zip").delete()
                val shouldDelete = synchronized(lock) { collections.none { it.generation == generation } }
                if (shouldDelete) {
                    retireDatabase(generation)?.let { runCatching { it.close() } }
                    deleteGenerationFiles(generation)
                }
            }
        }
    }

    /** Moves the installed collection with [id] by [delta] (-1 up, +1 down) within its language's priority order. */
    suspend fun move(id: String, delta: Int) = withContext(Dispatchers.IO) {
        if (delta == 0) return@withContext
        writer.withLock {
            val next = synchronized(lock) {
                load()
                val moved = collections.firstOrNull { it.id == id } ?: return@synchronized null
                val sameLanguage = collections.filter { it.language == moved.language }.toMutableList()
                val pos = sameLanguage.indexOfFirst { it.id == id }
                val target = pos + delta
                if (pos < 0 || target !in sameLanguage.indices) return@synchronized null
                val item = sameLanguage.removeAt(pos)
                sameLanguage.add(target, item)
                val reordered = sameLanguage.iterator()
                collections.map { if (it.language == moved.language) reordered.next() else it }
            } ?: return@withLock
            val retired = commitUnderWriter(next)
            retired.forEach { runCatching { it.close() } }
        }
    }

    fun hasMatchingSourceSize(language: Language, size: Long, excludeId: String? = null): Boolean = synchronized(lock) {
        if (size <= 0L || !loadForLookup()) return false
        collections.any {
            it.language == language &&
                it.id != excludeId &&
                usable(it) &&
                it.sourceSize == size &&
                !it.sourceSha256.isNullOrBlank()
        }
    }

    fun hasDuplicateSource(language: Language, sha256: String, excludeId: String? = null): Boolean = synchronized(lock) {
        if (sha256.isBlank() || !loadForLookup()) return false
        collections.any {
            it.language == language &&
                it.id != excludeId &&
                usable(it) &&
                it.sourceSha256.equals(sha256, ignoreCase = true)
        }
    }

    fun availableCount(language: Language): Int = synchronized(lock) {
        if (!loadForLookup()) return 0
        collections.count { it.language == language && usable(it) }
    }

    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        writer.withLock {
            val (next, priorGeneration) = synchronized(lock) {
                load()
                val prior = collections.firstOrNull { it.id == id } ?: return@synchronized null
                collections.filterNot { it.id == id } to prior.generation
            } ?: return@withLock
            val retired = commitUnderWriter(next)
            retired.forEach { runCatching { it.close() } }
            deleteGenerationFiles(priorGeneration)
        }
    }

    internal fun generations(language: Language): List<String> = synchronized(lock) {
        if (!loadForLookup()) return emptyList()
        collections.filter { it.language == language && usable(it) }.map { it.generation }
    }

    internal fun matches(
        index: Int,
        source: AudioSource,
        term: String,
        reading: String,
        language: Language,
        preferredSubSources: List<String> = emptyList(),
    ): List<AudioCandidate> {
        if (source.type == AudioSourceType.OFFLINE_COLLECTION && !source.enabled) return emptyList()
        val languagePacks = synchronized(lock) {
            if (!loadForLookup()) return emptyList()
            if (source.collectionId.isNotEmpty()) {
                collections.filter { it.id == source.collectionId && it.language == language && usable(it) }
            } else {
                collections.filter { it.language == language && usable(it) }
            }
        }
        val subSourceFilter = source.subSource.takeIf(String::isNotBlank)
        val matches = languagePacks.flatMapIndexed { packIndex, collection ->
            read(collection) { database ->
                database.matches(term, reading, language, preferredSubSources, subSourceFilter)
                    .map { Triple(packIndex, collection, it) }
            }.orEmpty()
        }.sortedWith(
            compareBy<Triple<Int, OfflineAudioCollection, OfflineAudioDatabase.Match>>(
                { it.third.rank },
                { it.first },
                { OfflineAudioOrdering.subSourcePriority(it.third.source, preferredSubSources) },
                { it.third.source },
            ),
        )
        return matches.take(64).map { (_, collection, match) ->
            val reference = OfflineAudioReference(collection.generation, match.rowId, collection.name, match.rank)
            AudioCandidate(
                id = "local:${collection.generation}:${match.rowId}",
                sourceIndex = index,
                source = source,
                url = "",
                name = listOfNotNull(
                    OfflineAudioOrdering.subSourceLabel(match.source),
                    match.label.takeIf(String::isNotBlank),
                ).joinToString(" · "),
                language = language,
                offline = reference,
            )
        }
    }

    internal fun materialize(reference: OfflineAudioReference): AudioClip? {
        val collection = synchronized(lock) {
            if (!loadForLookup()) return null
            collections.firstOrNull { it.generation == reference.generation }?.takeIf(::usable)
        } ?: return null
        val data = read(collection) { it.bytes(reference.rowId) } ?: return null
        val extension = offlineAudioExtension(data) ?: return null
        if (!cache.isDirectory && !cache.mkdirs()) return null
        val file = File(cache, "${reference.generation}-${reference.rowId}.$extension")
        if (file.length() != data.size.toLong()) {
            val partial = File.createTempFile("clip-", ".partial", cache)
            try {
                partial.writeBytes(data)
                if (!playableAudioFile(partial)) return null
                moveFile(partial, file)
            } finally {
                partial.delete()
            }
        }
        val stillActive = synchronized(lock) { collections.any { it.generation == reference.generation } }
        if (!stillActive) {
            file.delete()
            return null
        }
        file.setLastModified(System.currentTimeMillis())
        return AudioClip(file, "", extension, reference.generation)
    }

    private fun acquireDatabase(collection: OfflineAudioCollection): CachedDatabase? {
        synchronized(lock) {
            if (!usable(collection)) return null
            openDatabases[collection.generation]?.let { existing ->
                existing.readers++
                return existing
            }
        }
        val opened = try {
            OfflineAudioDatabase(databaseFile(collection.generation))
        } catch (_: SQLiteException) {
            synchronized(lock) {
                if (collections.any { it.generation == collection.generation }) {
                    broken.add(collection.generation)
                    publish()
                }
            }
            return null
        }
        var duplicateToClose: OfflineAudioDatabase? = null
        val acquired = synchronized(lock) {
            val stillActive = collections.any { it.generation == collection.generation } && usable(collection)
            if (!stillActive) {
                duplicateToClose = opened
                null
            } else {
                val existing = openDatabases[collection.generation]
                if (existing != null) {
                    duplicateToClose = opened
                    existing.readers++
                    existing
                } else {
                    CachedDatabase(collection.generation, opened).also {
                        it.readers = 1
                        openDatabases[collection.generation] = it
                    }
                }
            }
        }
        duplicateToClose?.let { runCatching { it.close() } }
        return acquired
    }

    private fun releaseDatabase(entry: CachedDatabase, failed: Boolean) {
        val toClose = synchronized(lock) {
            entry.readers--
            if (failed) {
                if (openDatabases[entry.generation] === entry) {
                    openDatabases.remove(entry.generation)
                }
                entry.retired = true
                if (collections.any { it.generation == entry.generation }) {
                    broken.add(entry.generation)
                    publish()
                }
            }
            entry.database.takeIf { entry.retired && entry.readers == 0 }
        }
        toClose?.let { runCatching { it.close() } }
    }

    private fun retireDatabase(generation: String): OfflineAudioDatabase? = synchronized(lock) {
        val entry = openDatabases.remove(generation) ?: return@synchronized null
        entry.retired = true
        entry.database.takeIf { entry.readers == 0 }
    }

    private fun <T> read(collection: OfflineAudioCollection, read: (OfflineAudioDatabase) -> T): T? {
        val entry = acquireDatabase(collection) ?: return null
        var failed = false
        return try {
            read(entry.database)
        } catch (_: SQLiteException) {
            failed = true
            null
        } finally {
            releaseDatabase(entry, failed)
        }
    }

    private fun usable(collection: OfflineAudioCollection): Boolean {
        val file = databaseFile(collection.generation)
        return collection.generation !in broken && file.isFile && file.length() == collection.bytes
    }

    private fun loadForLookup(): Boolean = try {
        load()
        true
    } catch (_: IOException) {
        false
    } catch (_: SerializationException) {
        false
    }

    private fun load() {
        if (loaded) return
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Cannot create storage for offline audio")
        collections = if (registry.exists()) {
            try {
                json.decodeFromString(registry.readText())
            } catch (e: SerializationException) {
                Log.w(TAG, "Corrupt offline audio registry; resetting", e.redacted())
                registry.delete()
                emptyList()
            }
        } else {
            emptyList()
        }
        loaded = true
        publish()
        val active = collections.map { it.generation }.toSet()
        root.listFiles()?.forEach { file ->
            val name = file.name.substringBefore('.')
            if (name !in active && (name == "registry-next" || runCatching { UUID.fromString(name) }.isSuccess)) {
                file.delete()
            }
        }
        val cutoff = System.currentTimeMillis() - CACHE_LIFETIME_MS
        cache.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    /** Persists [next] outside [lock] (serialized by [writer]), then swaps in-memory state and retires removed DB handles. */
    private fun commitUnderWriter(next: List<OfflineAudioCollection>): List<OfflineAudioDatabase> {
        val stage = File(root, "registry-next.json")
        try {
            FileOutputStream(stage).use {
                it.write(json.encodeToString(next).toByteArray())
                it.fd.sync()
            }
            moveFile(stage, registry)
            return synchronized(lock) {
                collections = next
                val activeGenerations = next.map { it.generation }.toSet()
                broken.retainAll(activeGenerations)
                sourcesChecked.retainAll(activeGenerations)
                val retired = mutableListOf<OfflineAudioDatabase>()
                val iterator = openDatabases.entries.iterator()
                while (iterator.hasNext()) {
                    val (gen, entry) = iterator.next()
                    if (gen !in activeGenerations) {
                        iterator.remove()
                        entry.retired = true
                        if (entry.readers == 0) retired += entry.database
                    }
                }
                publish()
                retired
            }
        } finally {
            stage.delete()
        }
    }

    private fun publish() {
        _installed.value = collections.map { InstalledOfflineAudio(it, usable(it)) }
    }

    private fun databaseFile(generation: String) = File(root, "$generation.db")

    /** Deletes the backing SQLite file, its journal/WAL sidecars, and any materialized cache clips for [generation]. */
    private fun deleteGenerationFiles(generation: String) {
        databaseFile(generation).delete()
        File(root, "$generation.db-journal").delete()
        File(root, "$generation.db-wal").delete()
        File(root, "$generation.db-shm").delete()
        val prefix = "$generation-"
        cache.listFiles()?.forEach { cached ->
            if (cached.name.startsWith(prefix)) cached.delete()
        }
    }

    private companion object {
        const val TAG = "OfflineAudioCollections"
        const val CACHE_LIFETIME_MS = 24 * 60 * 60 * 1000L

        fun rename(source: File, target: File) {
            try {
                Os.rename(source.path, target.path)
            } catch (e: ErrnoException) {
                throw IOException("Cannot activate offline audio file", e)
            }
        }
    }
}

internal fun offlineAudioExtension(bytes: ByteArray): String? {
    fun starts(offset: Int, text: String): Boolean =
        bytes.size >= offset + text.length && text.indices.all { bytes[offset + it].toInt() == text[it].code }

    if (starts(0, "OggS") && bytes.size > 27) {
        val packet = 27 + (bytes[26].toInt() and 0xff)
        if (starts(packet, "OpusHead")) return "opus"
        if (bytes.getOrNull(packet) == 1.toByte() && starts(packet + 1, "vorbis")) return "ogg"
    }
    if (starts(0, "RIFF") && starts(8, "WAVE")) return "wav"
    if (starts(0, "fLaC")) return "flac"
    if (starts(4, "ftyp")) return "m4a"
    if (bytes.size < 4) return null
    if (starts(0, "ID3") && bytes.size >= 10) return "mp3"
    val frame = bytes[1].toInt() and 0xff
    if (bytes[0] == 0xff.toByte() && frame and 0xe0 == 0xe0 && frame and 0x18 != 0x08 && frame and 0x06 != 0) {
        return "mp3"
    }
    return null
}
