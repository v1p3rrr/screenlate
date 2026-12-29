package com.vpr.screenlate.core.ocr.model

import android.content.Context
import com.vpr.screenlate.core.common.log.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A model to install: [id] names it in the store (several catalog entries may share one model, such as a text detector
 * used by many languages), [engine] is the [ModelOcrEngine] that reads it, [sha256] the archive's pinned checksum.
 * [file] is the path a download that is not a zip archive is kept under, [OcrModelStore.MODEL_FILE] without it.
 */
data class OcrModelSpec(val id: String, val version: String, val engine: String, val sha256: String, val file: String? = null)

/** An installed model: its files lie in [directory], named as in the downloaded archive. */
data class InstalledOcrModel(
    val id: String,
    val version: String,
    val engine: String,
    val directory: File,
    val generation: Long = 0L,
) {
    fun file(name: String): File = File(directory, name)

    /** Bytes the model takes on disk. */
    val bytes: Long get() = directory.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /** The model's own files, without the store's description of it; what [OcrModelStore.restore] takes back. */
    val files: List<File>
        get() = directory.walkTopDown()
            .filter { it.isFile && it != File(directory, OcrModelStore.MANIFEST) && it != File(directory, OcrModelStore.DELETED) }
            .sortedBy { it.path }
            .toList()
}

/** The downloaded archive is not the file the catalog pinned. */
class ModelChecksumException : IOException("The downloaded model does not match its checksum")

/**
 * Downloaded OCR models, one directory per model under [root]. A download is installed only when its SHA-256 matches
 * the pinned one; a zip archive is unpacked, any other file is kept as it is under its [OcrModelSpec.file] name. A new
 * version replaces the old one.
 *
 * The manifest records each file's size and SHA-256. A model whose files are gone or cut short, or changed when
 * [verify] reads them, is [damaged] and counts as not installed.
 */
@Singleton
class OcrModelStore internal constructor(
    private val root: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val cleanupDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    eagerInit: Boolean = true,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        root = File(context.filesDir, DIRECTORY),
        io = Dispatchers.IO,
        cleanupDispatcher = Dispatchers.IO,
        eagerInit = false,
    )

    private val mutex = Mutex()
    private val cleanupScope = CoroutineScope(SupervisorJob() + cleanupDispatcher)
    private val initScope = CoroutineScope(SupervisorJob() + io)
    private val initialized = CompletableDeferred<Unit>()

    /** Serializes acquiring a model with publishing or removing its files. */
    private val lock = Any()
    private val holds = HashMap<InstalledOcrModel, Int>()
    private val retired = HashSet<InstalledOcrModel>()
    private val deleting = HashSet<File>()
    private val installed = MutableStateFlow<List<InstalledOcrModel>>(emptyList())
    private val broken = MutableStateFlow<List<InstalledOcrModel>>(emptyList())
    private var nextGeneration = 1L

    init {
        if (eagerInit) {
            initializeLocked()
            initialized.complete(Unit)
        } else {
            initScope.launch {
                runCatching { ensureInitialized() }
                    .onFailure { Log.w(TAG, "Deferred OCR model store init failed: ${it.javaClass.simpleName}") }
            }
        }
    }

    /** Ensures startup recovery and initial disk scan have completed off the main thread. */
    suspend fun ensureInitialized() {
        if (initialized.isCompleted) return
        withContext(io) {
            mutex.withLock {
                if (!initialized.isCompleted) {
                    initializeLocked()
                    initialized.complete(Unit)
                }
            }
        }
    }

    private fun initializeLocked() {
        // Older versions replaced a directory by renaming it to .old first. Recover it if the swap was interrupted.
        root.listFiles().orEmpty().filter { it.name.startsWith('.') && it.name.endsWith(".old") }.forEach { old ->
            val id = manifest(old)?.getProperty(KEY_ID)
            val target = id?.takeIf { it.isSafeName() && old.name == ".$it.old" }?.let { File(root, it) }
            if (target != null && !target.exists() && !File(old, DELETED).exists()) {
                old.renameTo(target)
            } else {
                old.deleteRecursively()
            }
        }
        root.listFiles().orEmpty().filter { it.name.startsWith(".restore-") || it.name.startsWith('.') && it.name.endsWith(".new") }
            .forEach { it.deleteRecursively() }

        val revisions = revisions()
        nextGeneration = (revisions.maxOfOrNull { it.model.generation } ?: 0L) + 1
        val latest = revisions.latest()
        val latestModels = latest.mapTo(hashSetOf()) { it.model }
        val kept = mutableListOf<Revision>()
        for (rev in revisions) {
            if (rev.model !in latestModels || File(rev.model.directory, DELETED).exists()) {
                rev.model.directory.deleteRecursively()
            } else {
                kept += rev
            }
        }
        synchronized(lock) { scan(kept) }
    }

    /** The installed models. */
    val models: StateFlow<List<InstalledOcrModel>> = installed.asStateFlow()

    /** Models whose files are gone, cut short or changed; downloading one again replaces it. */
    val damaged: StateFlow<List<InstalledOcrModel>> = broken.asStateFlow()

    fun model(id: String): InstalledOcrModel? = installed.value.firstOrNull { it.id == id }

    /** Whether [spec]'s version of the model is installed. */
    fun isInstalled(id: String, version: String): Boolean = model(id)?.version == version

    /** Checks [archive] against [spec] and installs it in place of an installed version; [archive] stays. */
    suspend fun install(spec: OcrModelSpec, archive: File): InstalledOcrModel = withContext(io) {
        require(spec.id.isSafeName()) { "Bad model id" }
        val name = spec.file ?: MODEL_FILE
        require(name.split('/').all { it.isSafeName() }) { "Bad model file name" }
        if (!sha256(archive).equals(spec.sha256, ignoreCase = true)) throw ModelChecksumException()
        ensureInitialized()
        mutex.withLock {
            root.mkdirs()
            val staging = File(root, ".${spec.id}.new").apply { deleteRecursively() }
            try {
                staging.mkdirs()
                if (isZip(archive)) unzip(archive, staging) else archive.copyTo(File(staging, name))
                place(spec.id, spec.version, spec.engine, staging)
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    /** A new empty directory inside the store, for [restore]. Awaits startup sweep so it is never pruned. */
    suspend fun newStagingDirectory(): File {
        ensureInitialized()
        return withContext(io) { File(root, ".restore-${UUID.randomUUID()}").apply { mkdirs() } }
    }

    /**
     * Installs the files in [staging] (from [newStagingDirectory], laid out as [InstalledOcrModel.files] gave them) as
     * the model [id] in place of an installed version. For a backup, which has no checksum to check; [staging] is
     * moved or deleted.
     */
    suspend fun restore(id: String, version: String, engine: String, staging: File): InstalledOcrModel = withContext(io) {
        try {
            require(id.isSafeName()) { "Bad model id" }
            ensureInitialized()
            mutex.withLock { place(id, version, engine, staging) }
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Publishes immutable files in a new directory so an existing hold can still open its original paths. */
    private fun place(id: String, version: String, engine: String, staging: File): InstalledOcrModel {
        val generation = nextGeneration++
        val target = File(root, revisionName(id, generation))
        Properties().apply {
            setProperty(KEY_ID, id)
            setProperty(KEY_VERSION, version)
            setProperty(KEY_ENGINE, engine)
            setProperty(KEY_GENERATION, generation.toString())
            record(staging)
        }.let { manifest -> write(staging, manifest) }
        val toDelete = synchronized(lock) {
            val previous = revisions().filter { it.model.id == id }.map { it.model }
            if (!staging.renameTo(target)) throw IOException("Cannot install the model")
            scan()
            previous.mapNotNull(::retireLocked)
        }
        toDelete.forEach { it.deleteRecursively() }
        Log.i(TAG, "OCR model installed")
        return requireNotNull(model(id))
    }

    /** Keeps the named, currently installed models on disk until the returned handle closes. */
    fun hold(ids: Collection<String>): AutoCloseable? = synchronized(lock) {
        val current = installed.value.associateBy { it.id }
        holdModels(ids.map { current[it] ?: return null })
    }

    /** Acquires the exact revisions selected by a reader, or null if a selection was superseded. */
    fun holdModels(models: List<InstalledOcrModel>): AutoCloseable? = synchronized(lock) {
        if (!installed.value.containsAll(models)) return null
        val revisions = models.toSet()
        revisions.forEach { model -> holds[model] = (holds[model] ?: 0) + 1 }
        val closed = AtomicBoolean(false)
        AutoCloseable { if (closed.compareAndSet(false, true)) release(revisions) }
    }

    private fun release(models: Set<InstalledOcrModel>) {
        val toDelete = synchronized(lock) {
            buildList {
                models.forEach { model ->
                    val left = (holds[model] ?: 1) - 1
                    if (left > 0) {
                        holds[model] = left
                    } else {
                        holds -= model
                        if (retired.remove(model)) {
                            deleting += model.directory
                            add(model.directory)
                        }
                    }
                }
            }
        }
        if (toDelete.isNotEmpty()) {
            cleanupScope.launch {
                for (directory in toDelete) {
                    try {
                        directory.deleteRecursively()
                    } finally {
                        synchronized(lock) { deleting -= directory }
                    }
                }
            }
        }
    }

    /** Returns [model]'s directory if it can be deleted immediately outside [lock], or null if held. */
    private fun retireLocked(model: InstalledOcrModel): File? =
        if (model in holds) {
            // Mark retired revisions so a crash after deleting a newer revision cannot resurrect this older directory.
            runCatching { File(model.directory, DELETED).createNewFile() }
            retired += model
            null
        } else {
            model.directory
        }

    /** Hides [ids] now; their files stay on disk while a scan holds them. */
    suspend fun delete(ids: Collection<String>) = withContext(io) {
        ensureInitialized()
        mutex.withLock {
            val toDelete = synchronized(lock) {
                val removed = revisions().filter { it.model.id in ids }.sortedBy { it.model.generation }
                // Mark older revisions first, so losing the process cannot bring one back after deletion.
                removed.forEach { File(it.model.directory, DELETED).createNewFile() }
                scan()
                removed.mapNotNull { retireLocked(it.model) }
            }
            toDelete.forEach { it.deleteRecursively() }
        }
    }

    /**
     * Checks again whether each model's files are there with their sizes; records the files of a model installed
     * before the store recorded them, as they are now.
     */
    suspend fun recheck() = withContext(io) {
        ensureInitialized()
        mutex.withLock {
            revisions().latest().filterNot { File(it.model.directory, DELETED).exists() }.forEach { (model, properties) ->
                if (recorded(properties).isEmpty()) {
                    properties.record(model.directory)
                    write(model.directory, properties)
                }
            }
            synchronized(lock) { scan() }
        }
    }

    /** Checks the current files of [ids], marking revisions that have changed as damaged. */
    suspend fun verify(ids: Collection<String>): Boolean = withContext(io) {
        ensureInitialized()
        mutex.withLock { verify { it.id in ids } }
    }

    /** A failed engine must never mark a replacement's files as damaged. */
    internal suspend fun verifyModels(models: List<InstalledOcrModel>): Boolean = withContext(io) {
        ensureInitialized()
        mutex.withLock { verify { it in models } }
    }

    private fun verify(matches: (InstalledOcrModel) -> Boolean): Boolean {
        var damaged = false
        revisions().latest().filterNot { File(it.model.directory, DELETED).exists() }.forEach { (model, properties) ->
            if (!matches(model)) return@forEach
            val intact = recorded(properties).all { (path, file) ->
                model.file(path).let { it.isFile && it.length() == file.size && sha256(it).equals(file.sha256, ignoreCase = true) }
            }
            if (!intact) {
                properties.setProperty(KEY_DAMAGED, true.toString())
                write(model.directory, properties)
                Log.w(TAG, "OCR model is damaged")
                damaged = true
            }
        }
        synchronized(lock) { scan() }
        return damaged
    }

    private fun scan(sourceRevisions: List<Revision> = revisions().latest()) {
        val healthy = mutableListOf<InstalledOcrModel>()
        val damaged = mutableListOf<InstalledOcrModel>()
        sourceRevisions.forEach { (model, properties) ->
            if (File(model.directory, DELETED).exists()) return@forEach
            val whole = properties.getProperty(KEY_DAMAGED) != true.toString() &&
                recorded(properties).all { (path, file) -> model.file(path).let { it.isFile && it.length() == file.size } }
            if (whole) healthy += model else damaged += model
        }
        installed.value = healthy.sortedBy { it.id }
        broken.value = damaged.sortedBy { it.id }
    }

    private data class Revision(val model: InstalledOcrModel, val manifest: Properties)

    private fun List<Revision>.latest() = groupBy { it.model.id }.values.map { group -> group.maxBy { it.model.generation } }

    private fun revisions(): List<Revision> {
        val ignored = synchronized(lock) { buildSet { addAll(deleting); retired.forEach { add(it.directory) } } }
        return root.listFiles().orEmpty().filter {
            it.isDirectory && it !in ignored && (!it.name.startsWith('.') || it.name.endsWith(".installed"))
        }
            .mapNotNull { directory ->
                val properties = manifest(directory) ?: return@mapNotNull null
                val id = properties.getProperty(KEY_ID)?.takeIf { it.isSafeName() } ?: return@mapNotNull null
                val generation = properties.getProperty(KEY_GENERATION)?.toLongOrNull() ?: 0L
                val expectedName = if (generation == 0L) id else revisionName(id, generation)
                if (directory.name != expectedName) return@mapNotNull null
                val model = InstalledOcrModel(
                    id,
                    properties.getProperty(KEY_VERSION).orEmpty(),
                    properties.getProperty(KEY_ENGINE).orEmpty(),
                    directory,
                    generation,
                )
                Revision(model, properties)
            }
    }

    private fun revisionName(id: String, generation: Long) = ".$id.$generation.installed"

    private fun manifest(directory: File): Properties? {
        val manifest = File(directory, MANIFEST).takeIf { it.isFile } ?: return null
        return runCatching { Properties().apply { manifest.inputStream().use(::load) } }.getOrNull()
    }

    private fun write(directory: File, properties: Properties) {
        File(directory, MANIFEST).outputStream().use { properties.store(it, null) }
    }

    /** The size and SHA-256 of each file of the model in [directory], under its path inside it. */
    private fun Properties.record(directory: File) {
        directory.walkTopDown().filter { it.isFile && it.name != MANIFEST && it.name != DELETED }.forEach { file ->
            setProperty(FILE_PREFIX + file.relativeTo(directory).invariantSeparatorsPath, "${file.length()}:${sha256(file)}")
        }
    }

    private fun recorded(properties: Properties): Map<String, RecordedFile> =
        properties.stringPropertyNames().filter { it.startsWith(FILE_PREFIX) }.mapNotNull { key ->
            val (size, hash) = properties.getProperty(key).split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            key.removePrefix(FILE_PREFIX) to RecordedFile(size.toLongOrNull() ?: return@mapNotNull null, hash)
        }.toMap()

    private data class RecordedFile(val size: Long, val sha256: String)

    /** Entries go only below [target]: names with `..` or absolute paths are refused. */
    private fun unzip(archive: File, target: File) {
        val base = target.canonicalFile
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val file = File(target, entry.name).canonicalFile
                if (!file.path.startsWith(base.path + File.separator)) throw IOException("Bad entry in the model archive")
                if (entry.isDirectory) {
                    file.mkdirs()
                } else {
                    file.parentFile?.mkdirs()
                    file.outputStream().use { zip.copyTo(it) }
                }
            }
        }
    }

    private fun isZip(file: File): Boolean = file.inputStream().use { input ->
        val head = ByteArray(ZIP_MAGIC.size)
        input.read(head) == head.size && head.contentEquals(ZIP_MAGIC)
    }

    private fun String.isSafeName() = isNotEmpty() && all { it.isLetterOrDigit() || it in "-_." } && !startsWith('.')

    companion object {
        private const val TAG = "OcrModelStore"
        private const val DIRECTORY = "ocr-models"
        internal const val MANIFEST = "model.properties"

        /** The name a model that is not a zip archive gets when its spec names no file. */
        const val MODEL_FILE = "model.bin"

        private const val KEY_ID = "id"
        private const val KEY_VERSION = "version"
        private const val KEY_ENGINE = "engine"
        private const val KEY_DAMAGED = "damaged"
        private const val KEY_GENERATION = "generation"

        /** A file of the model: `file.<path>=<size>:<sha256>`. */
        private const val FILE_PREFIX = "file."

        /** Marks a model deleted while a scan held it; [scan] skips it, the release or the next start deletes it. */
        internal const val DELETED = ".deleted"
        private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 8)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
