package com.vpr.screenlate.dictionary.api.registry

import android.content.Context
import android.os.Process
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * File layout of imported dictionaries: `filesDir/dictionaries/<uuid>/` per dictionary, and a staging area on
 * the same file system so a finished import is moved into place with a rename. Archives being downloaded or copied
 * are in `noBackupFilesDir/dictionary-downloads/`, where the system does not delete a stopped download's partial file
 * as it does in the cache.
 */
@Singleton
class DictionaryStorage internal constructor(
    filesDir: File,
    noBackupFilesDir: File,
    cacheDir: File,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        filesDir = context.filesDir,
        noBackupFilesDir = context.noBackupFilesDir,
        cacheDir = context.cacheDir,
    )

    val root: File = File(filesDir, "dictionaries")
    private val staging: File = File(root, ".staging")
    private val downloads: File = File(noBackupFilesDir, "dictionary-downloads")

    /** Where older versions kept archives. */
    private val cachedDownloads: File = File(cacheDir, "dictionary-downloads")

    fun directoryOf(dictionary: DictionaryEntity): File = File(root, dictionary.directory)

    fun hasFiles(dictionary: DictionaryEntity): Boolean = DictionaryIntegrityFiles.hasPayloadFiles(directoryOf(dictionary))

    fun isQuicklyIntact(dictionary: DictionaryEntity, engineComplete: Boolean): Boolean =
        DictionaryIntegrityFiles.checkQuick(directoryOf(dictionary), engineComplete)

    fun writeIntegrityBaseline(directory: File) {
        DictionaryIntegrityFiles.writeBaseline(directory)
    }

    fun hasFailedMarker(directory: File): Boolean = DictionaryIntegrityFiles.hasFailedMarker(directory)

    fun verifyIntegrity(dictionary: DictionaryEntity, verifyStructure: () -> Boolean): DictionaryIntegrityStatus =
        DictionaryIntegrityFiles.verifyFull(directoryOf(dictionary), verifyStructure)

    /** Whether the tag descriptions of [dictionary] were saved, possibly as none (see `TagBanks`). */
    fun hasTagNotes(dictionary: DictionaryEntity): Boolean = File(directoryOf(dictionary), TAG_NOTES).exists()

    /** Tag name to description; empty when the dictionary has none or was imported before they were kept. */
    fun tagNotes(dictionary: DictionaryEntity): Map<String, String> {
        val file = File(directoryOf(dictionary), TAG_NOTES)
        if (!file.exists()) return emptyMap()
        return runCatching { Json.decodeFromString(NOTES, file.readText()) }.getOrDefault(emptyMap())
    }

    /** Saves tag descriptions into a dictionary [directory], also when there are none. */
    fun writeTagNotes(directory: File, notes: Map<String, String>) {
        File(directory, TAG_NOTES).writeText(Json.encodeToString(NOTES, notes))
    }

    /** The tags of the dictionary's phonetic transcriptions; null when they have none or were not kept. */
    fun transcriptionTags(dictionary: DictionaryEntity): TranscriptionTags? {
        val file = File(directoryOf(dictionary), TRANSCRIPTION_TAGS)
        if (!file.exists()) return null
        return runCatching { TranscriptionTags.read(file) }.getOrNull()
    }

    /** Saves the tags of a dictionary's transcriptions into its [directory]; nothing is written for null. */
    fun writeTranscriptionTags(directory: File, tags: TranscriptionTags.Builder?) {
        tags?.write(File(directory, TRANSCRIPTION_TAGS))
    }

    /** The [ReadingIndex] of the dictionary's words; null when its language has none or it was not built. */
    fun readingIndex(dictionary: DictionaryEntity): ReadingIndex? {
        val file = File(directoryOf(dictionary), READING_INDEX)
        if (!file.exists()) return null
        return runCatching { ReadingIndex.read(file) }.getOrNull()
    }

    /** Saves the reading index of a dictionary into its [directory]; nothing is written for null. */
    fun writeReadingIndex(directory: File, index: ReadingIndex.Builder?) {
        index?.write(File(directory, READING_INDEX))
    }

    /** A fresh empty directory for one import; delete it when done. */
    fun newStagingDirectory(): File = File(staging, UUID.randomUUID().toString()).apply { mkdirs() }

    /** A fresh file for a downloaded or copied archive; delete it when done. */
    fun newArchiveFile(): File = downloadFile(newArchiveName())

    /** A fresh name for an archive, which a queued download keeps across its runs; see [downloadFile]. */
    fun newArchiveName(): String = "${UUID.randomUUID()}.zip"

    /** The archive file named [name] ([newArchiveName]). */
    fun downloadFile(name: String): File = File(downloads.apply { mkdirs() }, File(name).name)

    /** The file that keeps the state of a download into [archive] (its validator, whether it finished). */
    fun downloadState(archive: File): File = File(archive.parentFile, archive.name + DOWNLOAD_STATE_SUFFIX)

    /** Moves an imported dictionary directory into the storage root and returns the new directory name. */
    fun adopt(imported: File): String {
        val name = UUID.randomUUID().toString()
        val target = File(root, name)
        root.mkdirs()
        if (!imported.renameTo(target)) {
            imported.copyRecursively(target, overwrite = true)
            imported.deleteRecursively()
        }
        return name
    }

    /** Dictionary directories that no registry entry ([known] directory names) points to. */
    fun orphans(known: Collection<String>): List<File> = orphanDirectories(root, staging, known)

    /**
     * Deletes what imports cut short by the process dying left behind ([importLeftovers]), also in the cache directory
     * older versions kept archives in, and that directory once it is empty; returns how many.
     */
    fun removeImportLeftovers(archivesInUse: Set<String>?): Int {
        val now = System.currentTimeMillis()
        val processStart = now - (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
        val removed = importLeftovers(staging, listOf(downloads, cachedDownloads), archivesInUse, processStart, now)
            .onEach { it.deleteRecursively() }.size
        // Nothing is written there any more; an import queued by an older version may still read a file in it.
        cachedDownloads.delete()
        return removed
    }

    private companion object {
        /** Next to the engine's files, which it does not look at. */
        const val TAG_NOTES = "tag_notes.json"
        const val TRANSCRIPTION_TAGS = "transcription_tags.bin"
        const val READING_INDEX = "reading_index.bin"
        val NOTES = MapSerializer(String.serializer(), String.serializer())
    }
}

/** Leftovers younger than this may belong to an import still running; used when the archives in use are unknown. */
private const val STALE_MS = 6 * 60 * 60 * 1000L

/** Directories in [root] other than [staging] that are not [known]. */
internal fun orphanDirectories(root: File, staging: File, known: Collection<String>): List<File> =
    root.listFiles().orEmpty().filter { it.isDirectory && it != staging && it.name !in known }

/**
 * Staging directories made before [processStart] (only a running import writes there, and none from an earlier
 * process runs any more), and archives in the [downloads] directories made before it that no queued import reads
 * ([archivesInUse]; when null, only archives older than [STALE_MS] count), with their download state files. Archive
 * names are unique across the directories, so a name in use keeps the file a queued import reads by its path.
 */
internal fun importLeftovers(
    staging: File,
    downloads: List<File>,
    archivesInUse: Set<String>?,
    processStart: Long,
    now: Long,
): List<File> {
    val archivesBefore = if (archivesInUse == null) minOf(processStart, now - STALE_MS) else processStart
    return staging.listFiles().orEmpty().filter { it.lastModified() < processStart } +
        downloads.flatMap { it.listFiles().orEmpty().asList() }.filter {
            it.lastModified() < archivesBefore && it.name.removeSuffix(DOWNLOAD_STATE_SUFFIX) !in archivesInUse.orEmpty()
        }
}

/** The suffix of a download's state file next to its archive; see [DictionaryStorage.downloadState]. */
internal const val DOWNLOAD_STATE_SUFFIX = ".state"
