// The support library backports fixes the platform class has had since Android 7.1; minSdk is 30.
@file:SuppressLint("ExifInterface")

package com.vpr.screenlate.core.photos.store

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.photos.HistoryEntry
import com.vpr.screenlate.core.photos.HistoryLimits
import com.vpr.screenlate.core.photos.InvalidPhotoException
import com.vpr.screenlate.core.photos.PhotoDocument
import com.vpr.screenlate.core.photos.PhotoDocuments
import com.vpr.screenlate.core.photos.PhotoHistory
import com.vpr.screenlate.core.photos.PhotoThumbnails
import com.vpr.screenlate.core.photos.PhotoOrientation
import com.vpr.screenlate.core.photos.PhotoRecognition
import com.vpr.screenlate.core.photos.PhotoText
import com.vpr.screenlate.core.photos.PhotoAttempt
import com.vpr.screenlate.core.photos.PhotoImage
import com.vpr.screenlate.core.photos.ThumbnailMaker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Photos in `noBackupFilesDir/photos/<uuid>/`: the image as the camera wrote it and the committed recognition, with
 * their metadata in Room. A capture is written in `.staging/` and moved into place with a rename, and a recognition is
 * written next to its photo before the database names it, so an interrupted write leaves the committed photo and text
 * as they were. What an interruption leaves behind is deleted before the first change after a start. A photo in the
 * history also has a thumbnail there.
 */
@Singleton
class PhotoStore internal constructor(
    private val root: File,
    private val index: PhotoIndex,
    private val probe: ImageProbe,
    private val thumbnails: ThumbnailMaker,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher,
) : PhotoDocuments, PhotoHistory {

    @Inject
    constructor(@ApplicationContext context: Context, database: PhotoDatabase) : this(
        root = File(context.noBackupFilesDir, ROOT),
        index = RoomPhotoIndex(database.photoDao()),
        probe = BitmapImageProbe,
        thumbnails = PhotoThumbnails,
        clock = System::currentTimeMillis,
        io = Dispatchers.IO,
    )

    private val mutex = Mutex()
    private val staging = File(root, STAGING)
    private var tidied = false
    private val checkpointChanges = MutableStateFlow(0L)
    private var cachedAttempt: Pair<File, PhotoAttempt>? = null
    private var cachedText: Pair<File, PhotoText.Recognized>? = null

    /** Open [PhotoImage]s per photo directory. Guarded by itself, as images close on any thread. */
    private val pins = HashMap<String, Int>()

    /** Pinned directories of deleted photos, deleted when their last image closes; guarded by [pins]. */
    private val deferred = HashSet<String>()

    /** Deletes what a closed image kept, off the thread that closed it, often the main one. */
    private val cleanup = CoroutineScope(SupervisorJob() + io)

    /** No copy: apps may not create hard links, so a deleted photo's directory waits for the image instead. */
    override suspend fun pinImage(documentId: Long): PhotoImage? {
        // A cancelled withContext drops a result its block produced, and an image lost that way never closes.
        val image = withContext(NonCancellable) {
            locked {
                val row = index.get(documentId) ?: return@locked null
                if (!imageOf(row).isFile) return@locked null
                val document = documentOf(row.copy(attemptFile = null), PhotoText.None)
                synchronized(pins) { pins[row.directory] = (pins[row.directory] ?: 0) + 1 }
                PhotoImage(document) { unpin(row.directory) }
            }
        }
        try {
            currentCoroutineContext().ensureActive()
        } catch (e: CancellationException) {
            image?.close()
            throw e
        }
        return image
    }

    private fun unpin(directory: String) {
        val delete = synchronized(pins) {
            val count = pins[directory] ?: return
            if (count > 1) {
                pins[directory] = count - 1
                false
            } else {
                pins -= directory
                deferred.remove(directory)
            }
        }
        // No row names the directory any more, so nothing else touches it.
        if (delete) cleanup.launch { File(root, directory).deleteRecursively() }
    }

    override val current: Flow<PhotoDocument?> = index.observeCurrent()
        .distinctUntilChanged()
        .combine(checkpointChanges) { _, _ ->
            mutex.withLock { index.current()?.let(::load) }
        }
        .distinctUntilChanged()
        .flowOn(io)

    override val currentId: Flow<Long?> = index.observeCurrentId()
        .distinctUntilChanged()
        .flowOn(io)

    override suspend fun newCaptureFile(): File = locked {
        staging.mkdirs()
        File(staging, "${UUID.randomUUID()}$CAPTURE_SUFFIX")
    }

    override suspend fun replaceCurrent(capture: File): PhotoDocument = locked {
        require(isCapture(capture)) { "Not a capture file" }
        val info = probe.probe(capture)
        if (info == null) {
            capture.delete()
            throw InvalidPhotoException()
        }
        sync(capture)
        val name = UUID.randomUUID().toString()
        val directory = File(root, name)
        val image = File(directory, IMAGE)
        if (!directory.mkdirs() || !capture.renameTo(image)) {
            directory.deleteRecursively()
            capture.delete()
            throw IOException("Cannot move the capture into place")
        }
        val previous = index.current()
        val row = PhotoEntity(
            directory = name,
            rawWidth = info.width,
            rawHeight = info.height,
            orientation = info.orientation.exif,
            imageBytes = image.length(),
            createdAt = clock(),
        )
        clearReadCache()
        val id = try {
            index.insertCurrent(row)
        } catch (e: Exception) {
            directory.deleteRecursively()
            throw e
        }
        if (previous != null && !previous.saved) removeClosed(previous)
        Log.i(TAG, "Photo $id is current (${info.width}x${info.height}, orientation ${info.orientation.exif})")
        documentOf(row.copy(id = id), PhotoText.None)
    }

    override suspend fun discard(capture: File) {
        locked { if (isCapture(capture)) capture.delete() }
    }

    override suspend fun clearCurrent() {
        locked {
            val current = index.current() ?: return@locked
            clearReadCache()
            index.clearCurrent()
            if (!current.saved) removeClosed(current)
        }
    }

    override suspend fun saveAttempt(documentId: Long, attempt: PhotoAttempt, replace: Boolean): Boolean = locked {
        val row = index.current()?.takeIf {
            it.id == documentId && it.recognitionRevision == attempt.basedOn
        } ?: return@locked false
        val previous = if (replace) null else {
            attemptOf(row)?.takeIf { it.id == attempt.id } ?: return@locked false
        }
        if (previous == attempt) return@locked true
        val orientation = PhotoOrientation.fromExif(row.orientation)
        val width = if (orientation.swapsAxes) row.rawHeight else row.rawWidth
        val height = if (orientation.swapsAxes) row.rawWidth else row.rawHeight
        require(attempt.tiles.all { it.right <= width && it.bottom <= height })
        val directory = File(root, row.directory)
        val old = row.attemptFile?.let { File(directory, it) }
        if (previous != null && old != null && old.isDirectory && appendCheckpoint(old, previous, attempt)) {
            cachedAttempt = old to attempt
            checkpointChanges.update { it + 1 }
            return@locked true
        }

        // Initial and legacy checkpoints publish a new path only after the base snapshot is ready.
        val name = "attempt-${UUID.randomUUID()}"
        val file = File(directory, name)
        try {
            if (!file.mkdir()) throw IOException("Cannot create photo attempt")
            writeAtomically(File(file, ATTEMPT_BASE), AttemptCodec.encode(attempt), sync = false)
            if (!stored { index.setAttempt(documentId, attempt.basedOn, name) }) {
                file.deleteRecursively()
                return@locked false
            }
        } catch (e: Exception) {
            file.deleteRecursively()
            throw e
        }
        cachedAttempt = file to attempt
        old?.deleteRecursively()
        true
    }

    private fun appendCheckpoint(folder: File, previous: PhotoAttempt, attempt: PhotoAttempt): Boolean {
        if (previous.finished || previous.tiles != attempt.tiles || previous.startedAt != attempt.startedAt ||
            previous.language != attempt.language || previous.settings != attempt.settings
        ) return false
        val count = previous.results.size
        if (attempt.finished && attempt.results == previous.results) {
            writeAtomically(File(folder, ATTEMPT_FINISHED), byteArrayOf(), sync = false)
        } else {
            if (attempt.finished || attempt.results.size != count + 1 || attempt.results.subList(0, count) != previous.results) return false
            val result = attempt.results.last()
            val tile = attempt.copy(tiles = listOf(result.tile), results = listOf(result))
            writeAtomically(File(folder, "$ATTEMPT_TILE$count"), AttemptCodec.encode(tile), sync = false)
        }
        return true
    }

    override suspend fun commitRecognition(documentId: Long, basedOn: Int, recognition: PhotoRecognition): PhotoDocument? = locked {
        val row = index.get(documentId)?.takeIf { it.recognitionRevision == basedOn } ?: return@locked null
        val directory = File(root, row.directory)
        val revision = basedOn + 1
        val name = "$RECOGNITION$revision"
        val file = File(directory, name)
        writeAtomically(file, RecognitionCodec.encode(recognition))
        try {
            if (!stored { index.setRecognition(documentId, basedOn, name, revision, recognition.language.code) }) {
                file.delete()
                return@locked null
            }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        row.recognitionFile?.let { File(directory, it).delete() }
        removeAttempt(row)
        cachedText = file to PhotoText.Recognized(recognition)
        documentOf(row.copy(recognitionFile = name, recognitionRevision = revision, attemptFile = null), PhotoText.Recognized(recognition))
    }

    override suspend fun rotate(documentId: Long): PhotoDocument? = locked {
        val row = index.get(documentId) ?: return@locked null
        val orientation = PhotoOrientation.fromExif(row.orientation).rotateClockwise()
        val directory = File(root, row.directory)
        if (!stored { index.rotate(documentId, orientation.exif) }) return@locked null
        row.recognitionFile?.let {
            val file = File(directory, it)
            if (cachedText?.first == file) cachedText = null
            file.delete()
        }
        removeAttempt(row)
        val updated = row.copy(
            orientation = orientation.exif,
            recognitionFile = null,
            recognitionRevision = row.recognitionRevision + 1,
            attemptFile = null,
        )
        val image = imageOf(row)
        try {
            ExifInterface(image.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.exif.toString())
                saveAttributes()
            }
        } catch (_: Exception) {
            // Non-JPEG/PNG or unwriteable EXIF: the database orientation remains authoritative.
        }
        if (row.saved) {
            val thumbnail = File(directory, THUMBNAIL)
            try {
                writeAtomically(thumbnail, thumbnails.thumbnail(documentOf(updated, PhotoText.None)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Regenerating thumbnail for photo ${row.id} failed: " + e.javaClass.simpleName)
            }
        }
        documentOf(updated, PhotoText.None)
    }

    override val entries: Flow<List<HistoryEntry>> = index.observeHistory()
        .map { rows -> rows.map { it.copy(attemptFile = null) } }
        .distinctUntilChanged()
        .map { rows -> rows.map(::entryOf) }
        .distinctUntilChanged()
        .flowOn(io)

    override suspend fun save(documentId: Long, limits: HistoryLimits): Boolean = locked {
        val row = index.get(documentId) ?: return@locked false
        if (!row.saved) {
            val thumbnail = File(File(root, row.directory), THUMBNAIL)
            try {
                writeAtomically(thumbnail, thumbnails.thumbnail(documentOf(row, PhotoText.None)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The history shows a placeholder instead.
                Log.w(TAG, "No thumbnail for photo ${row.id}: " + e.javaClass.simpleName)
            }
            // A recognition committed before the language was stored names it only in its file.
            val language = row.language
                ?: row.recognitionFile?.let { (textOf(row) as? PhotoText.Recognized)?.recognition?.language?.code }
            // The history lists the latest saved first: with the clock set back, this photo would sort behind older
            // ones, and the limits below could delete it at once.
            val at = maxOf(clock(), (index.history().firstOrNull()?.savedAt ?: 0L) + 1)
            if (!index.save(documentId, at, language)) return@locked false
            Log.i(TAG, "Photo ${row.id} saved to the history")
        }
        trimHistory(limits)
        true
    }

    override suspend fun open(documentId: Long): PhotoDocument? = locked {
        val row = index.get(documentId)?.takeIf { it.saved } ?: return@locked null
        if (!imageOf(row).isFile) {
            Log.w(TAG, "Photo ${row.id} lost its image")
            remove(row)
            return@locked null
        }
        val previous = index.current()
        if (previous?.id != documentId) {
            clearReadCache()
            index.setCurrent(documentId)
            if (previous != null && !previous.saved) removeClosed(previous)
        }
        load(row)
    }

    override suspend fun remove(ids: Set<Long>) {
        locked { ids.forEach { id -> index.get(id)?.takeIf { it.saved }?.let { leaveHistory(it) } } }
    }

    override suspend fun clear() {
        locked { index.history().forEach { leaveHistory(it) } }
    }

    override suspend fun excess(limits: HistoryLimits): Int = locked {
        val rows = index.history()
        rows.size - limits.kept(rows.map(::bytesOf))
    }

    override suspend fun trim(limits: HistoryLimits) {
        locked { trimHistory(limits) }
    }

    private suspend fun trimHistory(limits: HistoryLimits) {
        val rows = index.history()
        val beyond = rows.drop(limits.kept(rows.map(::bytesOf)))
        if (beyond.isEmpty()) return
        beyond.forEach { leaveHistory(it) }
        Log.i(TAG, "${beyond.size} oldest photos left the history")
    }

    /** Deletes the photo; the current one is closed first. */
    private suspend fun leaveHistory(row: PhotoEntity) {
        if (row.id == index.current()?.id) index.clearCurrent()
        remove(row)
    }

    private fun entryOf(row: PhotoEntity) = HistoryEntry(
        id = row.id,
        createdAt = row.createdAt,
        language = Language.of(row.language),
        thumbnail = File(File(root, row.directory), THUMBNAIL).takeIf { it.isFile },
        bytes = bytesOf(row),
    )

    private fun bytesOf(row: PhotoEntity): Long =
        File(root, row.directory).walkTopDown().filter { it.isFile && !it.name.endsWith(TEMP_SUFFIX) }.sumOf(File::length)

    /**
     * Runs an index write that names a new file. A cancelled caller would get no answer from a suspending write that
     * changed the row already, and could neither keep nor delete the file safely.
     */
    private suspend fun stored(write: suspend () -> Boolean): Boolean = withContext(NonCancellable) { write() }

    /** Runs [block] alone, after the leftovers of an interrupted change were deleted once. */
    private suspend fun <T> locked(block: suspend () -> T): T = withContext(io) {
        mutex.withLock {
            if (!tidied) {
                tidy()
                tidied = true
            }
            block()
        }
    }

    /**
     * Deletes captures never committed, directories no photo names, files a photo no longer names, and photos that are
     * neither current nor kept by the history; a photo whose image is gone is dropped as well.
     */
    private suspend fun tidy() {
        staging.deleteRecursively()
        val current = index.current()
        val kept = hashSetOf<String>()
        for (row in index.all()) {
            when {
                !imageOf(row).isFile -> {
                    Log.w(TAG, "Photo ${row.id} lost its image")
                    if (row.id == current?.id) index.clearCurrent()
                    remove(row)
                }
                row.id != current?.id && !row.saved -> remove(row)
                else -> {
                    kept += row.directory
                    File(root, row.directory).listFiles()
                        ?.filter {
                            it.name != IMAGE && it.name != THUMBNAIL && it.name != row.recognitionFile && it.name != row.attemptFile
                        }
                        ?.forEach { it.deleteRecursively() }
                    row.attemptFile?.let { name ->
                        File(File(root, row.directory), name).listFiles()
                            ?.filter { it.name.endsWith(TEMP_SUFFIX) }
                            ?.forEach { it.delete() }
                    }
                }
            }
        }
        root.listFiles()?.filter { it.name !in kept }?.forEach { it.deleteRecursively() }
    }

    /**
     * The row first: files without a row are leftovers that [tidy] deletes, a row without files would be a lost photo.
     * The files of a photo an open [PhotoImage] reads stay until it closes.
     */
    private suspend fun remove(row: PhotoEntity) {
        index.delete(row.id)
        if (cachedAttempt?.first?.parentFile == File(root, row.directory)) cachedAttempt = null
        if (cachedText?.first?.parentFile == File(root, row.directory)) cachedText = null
        synchronized(pins) {
            if (row.directory in pins) {
                deferred += row.directory
                return
            }
        }
        File(root, row.directory).deleteRecursively()
    }

    /**
     * Deletes a photo that was closed or replaced as the current one. That change has happened already, so a failure
     * only leaves the photo to [tidy] at the next start.
     */
    private suspend fun removeClosed(row: PhotoEntity) {
        try {
            remove(row)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cannot delete closed photo ${row.id}: " + e.javaClass.simpleName)
        }
    }

    private fun load(row: PhotoEntity): PhotoDocument? {
        if (!imageOf(row).isFile) {
            Log.w(TAG, "Photo ${row.id} has no image")
            return null
        }
        return documentOf(row, textOf(row))
    }

    private fun textOf(row: PhotoEntity): PhotoText {
        val name = row.recognitionFile ?: return PhotoText.None
        val file = File(File(root, row.directory), name)
        cachedText?.takeIf { it.first == file }?.let { return it.second }
        val bytes = try {
            file.readBytes()
        } catch (e: IOException) {
            Log.w(TAG, "Cannot read the text of photo ${row.id}: " + e.javaClass.simpleName)
            null
        }
        val recognition = bytes?.let(RecognitionCodec::decode)
        if (recognition == null) {
            Log.w(TAG, "The stored text of photo ${row.id} is unreadable")
            return PhotoText.Unreadable
        }
        return PhotoText.Recognized(recognition).also { cachedText = file to it }
    }

    private fun clearReadCache() {
        cachedAttempt = null
        cachedText = null
    }

    private fun removeAttempt(row: PhotoEntity) {
        val name = row.attemptFile ?: return
        val file = File(File(root, row.directory), name)
        if (cachedAttempt?.first == file) cachedAttempt = null
        file.deleteRecursively()
    }

    private fun attemptOf(row: PhotoEntity): PhotoAttempt? {
        val name = row.attemptFile ?: return null
        val file = File(File(root, row.directory), name)
        cachedAttempt?.takeIf { it.first == file }?.let { return it.second }
        return try {
            val attempt = if (file.isDirectory) readCheckpoints(file) else AttemptCodec.decode(file.readBytes())
            attempt?.takeIf { it.basedOn == row.recognitionRevision }?.also { cachedAttempt = file to it }
        } catch (e: IOException) {
            Log.w(TAG, "Cannot read attempt of photo ${row.id}: " + e.javaClass.simpleName)
            null
        }
    }

    /** Only renamed files are visible. An interrupted write leaves the previous complete prefix. */
    private fun readCheckpoints(folder: File): PhotoAttempt? {
        val base = AttemptCodec.decode(File(folder, ATTEMPT_BASE).readBytes()) ?: return null
        val results = base.results.toMutableList()
        for (index in results.size until base.tiles.size) {
            val file = File(folder, "$ATTEMPT_TILE$index")
            if (!file.isFile) break
            val tile = AttemptCodec.decode(file.readBytes()) ?: return null
            if (tile.id != base.id || tile.basedOn != base.basedOn) return null
            results += tile.results.singleOrNull() ?: return null
        }
        return try {
            val finished = base.finished || File(folder, ATTEMPT_FINISHED).isFile
            base.copy(results = results, finished = finished && results.size == base.tiles.size)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun documentOf(row: PhotoEntity, text: PhotoText): PhotoDocument {
        val attempt = attemptOf(row)
        return PhotoDocument(
            id = row.id,
            image = imageOf(row),
            rawWidth = row.rawWidth,
            rawHeight = row.rawHeight,
            orientation = PhotoOrientation.fromExif(row.orientation),
            createdAt = row.createdAt,
            revision = row.recognitionRevision,
            text = text,
            attempt = attempt,
            attemptUnreadable = row.attemptFile != null && attempt == null,
            saved = row.saved,
        )
    }

    private fun imageOf(row: PhotoEntity) = File(File(root, row.directory), IMAGE)

    private fun isCapture(file: File) = file.absoluteFile.parentFile == staging.absoluteFile

    private companion object {
        const val TAG = "PhotoStore"
        const val ROOT = "photos"
        const val STAGING = ".staging"
        const val CAPTURE_SUFFIX = ".capture"
        const val IMAGE = "image"
        const val THUMBNAIL = "thumbnail"
        const val RECOGNITION = "recognition-"
        const val ATTEMPT_BASE = "base"
        const val ATTEMPT_TILE = "tile-"
        const val ATTEMPT_FINISHED = "finished"
        const val TEMP_SUFFIX = ".tmp"

        /** Written under a temporary name, optionally flushed to disk, then renamed: readers see the old file or the new. */
        fun writeAtomically(file: File, bytes: ByteArray, sync: Boolean = true) {
            val temp = File(file.parentFile, file.name + TEMP_SUFFIX)
            try {
                FileOutputStream(temp).use { out ->
                    out.write(bytes)
                    if (sync) out.fd.sync()
                }
                if (!temp.renameTo(file)) {
                    file.delete()
                    if (!temp.renameTo(file)) throw IOException("Cannot store " + file.name)
                }
            } catch (e: Exception) {
                temp.delete()
                throw e
            }
        }

        fun sync(file: File) = RandomAccessFile(file, "rw").use { it.fd.sync() }
    }
}

/** The size and orientation of an image file; null when it is not an image. */
internal fun interface ImageProbe {
    fun probe(file: File): ImageInfo?
}

internal data class ImageInfo(val width: Int, val height: Int, val orientation: PhotoOrientation)

internal object BitmapImageProbe : ImageProbe {
    override fun probe(file: File): ImageInfo? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val exif = try {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        return ImageInfo(options.outWidth, options.outHeight, PhotoOrientation.fromExif(exif))
    }
}
