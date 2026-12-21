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
) {
    val catalogId: String? get() = release?.id
    val revision: Long? get() = release?.revision
}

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
)

@Singleton
class OfflineAudioCollections internal constructor(
    private val root: File,
    private val cache: File,
    private val moveFile: (File, File) -> Unit = ::rename,
    private val validateDatabase: suspend (File, Language, OfflineAudioRelease?, (ByteArray) -> Boolean) -> Unit = ::validateOfflineAudio,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        File(context.noBackupFilesDir, "offline-audio"),
        File(context.cacheDir, "audio/local"),
    )

    private val registry = File(root, "collections.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val writer = Mutex()
    private var loaded = false
    private var collections = emptyList<OfflineAudioCollection>()
    private val broken = mutableSetOf<String>()
    private val _installed = MutableStateFlow<List<InstalledOfflineAudio>>(emptyList())
    val installed = _installed.asStateFlow()

    internal suspend fun ensureLoaded() = withContext(Dispatchers.IO) {
        synchronized(lock) { loadForLookup() }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (loadForLookup()) publish()
        }
    }

    /** The caller writes a complete SQLite database into [build]'s staging file. */
    suspend fun install(
        name: String,
        language: Language,
        replaces: String?,
        operationId: UUID,
        release: OfflineAudioRelease? = null,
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
            val id = replaces ?: operationId.toString()
            val generation = operationId.toString()
            val stage = File(root, "$generation.partial")
            val file = databaseFile(generation)
            val probe = File(root, "$generation.probe")
            val job = currentCoroutineContext()
            try {
                build(stage)
                job.ensureActive()
                validateDatabase(stage, language, release) { data ->
                    job.ensureActive()
                    if (offlineAudioExtension(data) == null) {
                        false
                    } else {
                        probe.writeBytes(data)
                        playableAudioFile(probe)
                    }
                }
                job.ensureActive()
                FileOutputStream(stage, true).use { it.fd.sync() }
                val collection = OfflineAudioCollection(
                    id, name.take(120), language, stage.length(), generation, release,
                )
                synchronized(lock) {
                    job.ensureActive()
                    moveFile(stage, file)
                    val prior = collections.firstOrNull { it.id == id }
                    val next = if (prior == null) collections + collection else collections.map {
                        if (it.id == id) collection else it
                    }
                    commit(next)
                    prior?.let { databaseFile(it.generation).delete() }
                }
            } finally {
                probe.delete()
                stage.delete()
                File(root, "$generation.partial-journal").delete()
                synchronized(lock) {
                    if (collections.none { it.generation == generation }) file.delete()
                }
            }
        }
    }

    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        writer.withLock {
            synchronized(lock) {
                load()
                val prior = collections.firstOrNull { it.id == id } ?: return@synchronized
                commit(collections.filterNot { it.id == id })
                databaseFile(prior.generation).delete()
            }
        }
    }

    internal fun generations(language: Language): List<String> = synchronized(lock) {
        if (!loadForLookup()) return emptyList()
        collections.filter { it.language == language && usable(it) }.map { it.generation }
    }

    internal fun matches(index: Int, source: AudioSource, term: String, reading: String, language: Language):
        List<AudioCandidate> = synchronized(lock) {
        if (!loadForLookup()) return emptyList()
        val matches = collections.filter { it.language == language && usable(it) }.flatMap { collection ->
            read(collection) { database ->
                database.matches(term, reading, language).map { collection to it }
            }.orEmpty()
        }.sortedWith(compareBy({ it.second.rank }, { preferredSource(it.second.source) }))
        matches.take(64).map { (collection, match) ->
            val reference = OfflineAudioReference(collection.generation, match.rowId, collection.name)
            AudioCandidate(
                id = "local:${collection.generation}:${match.rowId}",
                sourceIndex = index,
                source = source,
                url = "",
                name = listOfNotNull(sourceName(match.source), match.label.takeIf(String::isNotBlank)).joinToString(" · "),
                language = language,
                offline = reference,
            )
        }
    }

    internal fun materialize(reference: OfflineAudioReference): AudioClip? = synchronized(lock) {
        if (!loadForLookup()) return null
        val collection = collections.firstOrNull { it.generation == reference.generation } ?: return null
        if (!usable(collection)) return null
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
        file.setLastModified(System.currentTimeMillis())
        AudioClip(file, "", extension, reference.generation)
    }

    private fun <T> read(collection: OfflineAudioCollection, read: (OfflineAudioDatabase) -> T): T? {
        return try {
            OfflineAudioDatabase(databaseFile(collection.generation)).use(read)
        } catch (_: SQLiteException) {
            broken.add(collection.generation)
            publish()
            null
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

    private fun commit(next: List<OfflineAudioCollection>) {
        val stage = File(root, "registry-next.json")
        try {
            FileOutputStream(stage).use {
                it.write(json.encodeToString(next).toByteArray())
                it.fd.sync()
            }
            moveFile(stage, registry)
            collections = next
            broken.retainAll(next.map { it.generation }.toSet())
            publish()
        } finally {
            stage.delete()
        }
    }

    private fun publish() {
        _installed.value = collections.map { InstalledOfflineAudio(it, usable(it)) }
    }

    private fun databaseFile(generation: String) = File(root, "$generation.db")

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

        fun preferredSource(source: String): Int = when (source) {
            "nhk16" -> 0
            "shinmeikai8" -> 1
            "forvo" -> 2
            "jpod" -> 3
            "jpod_alternate" -> 4
            else -> 5
        }

        fun sourceName(source: String): String? = when (source) {
            "nhk16" -> "NHK 2016"
            "shinmeikai8" -> "Shinmeikai 8"
            "forvo" -> "Forvo"
            "jpod" -> "JapanesePod101"
            "jpod_alternate" -> "JapanesePod101 Alt"
            else -> source.takeIf(String::isNotBlank)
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
