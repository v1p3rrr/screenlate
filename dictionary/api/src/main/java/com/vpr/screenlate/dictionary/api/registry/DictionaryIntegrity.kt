package com.vpr.screenlate.dictionary.api.registry

import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Per-directory integrity baseline and verification helpers for installed dictionaries.
 *
 * New installations write [INTEGRITY_MANIFEST] containing exact byte sizes and SHA-256 digests of every file in the
 * dictionary directory. Pre-existing legacy installations without a manifest are verified structurally first and
 * receive a recorded baseline once structural verification succeeds.
 */
@Serializable
data class DictionaryIntegrityManifest(
    val version: Int = 1,
    val files: Map<String, RecordedFile>,
)

@Serializable
data class RecordedFile(
    val size: Long,
    val sha256: String,
)

enum class DictionaryIntegrityStatus {
    VERIFIED,
    LEGACY_BASELINED,
    DAMAGED,
}

data class IntegrityScanSummary(
    val verifiedCount: Int,
    val legacyBaselinedCount: Int,
    val damaged: List<DictionaryEntity>,
) {
    val checkedCount: Int get() = verifiedCount + legacyBaselinedCount + damaged.size
}

sealed interface ManifestRead {
    data object Missing : ManifestRead
    data object Corrupt : ManifestRead
    data class Present(val manifest: DictionaryIntegrityManifest) : ManifestRead
}

internal object DictionaryIntegrityFiles {
    const val INTEGRITY_MANIFEST = "integrity.json"
    const val INTEGRITY_FAILED_MARKER = ".integrity_failed"
    internal const val INTEGRITY_TEMP = ".integrity.tmp"
    private const val TAG_NOTES = "tag_notes.json"
    private const val TRANSCRIPTION_TAGS = "transcription_tags.bin"
    private const val READING_INDEX = "reading_index.bin"

    private val NOTES = MapSerializer(String.serializer(), String.serializer())
    private val json = Json { ignoreUnknownKeys = true }
    private val metadataNames = setOf(INTEGRITY_MANIFEST, INTEGRITY_FAILED_MARKER, INTEGRITY_TEMP)

    fun isMetadataFile(name: String): Boolean = name in metadataNames

    fun hasPayloadFiles(directory: File): Boolean =
        directory.isDirectory && directory.list().orEmpty().any { !isMetadataFile(it) }

    fun hasFailedMarker(directory: File): Boolean = File(directory, INTEGRITY_FAILED_MARKER).exists()

    fun markFailed(directory: File) {
        if (directory.isDirectory) {
            runCatching { File(directory, INTEGRITY_FAILED_MARKER).createNewFile() }
        }
    }

    fun clearFailed(directory: File) {
        File(directory, INTEGRITY_FAILED_MARKER).delete()
    }

    fun readManifest(directory: File): ManifestRead {
        val file = File(directory, INTEGRITY_MANIFEST)
        if (!file.exists()) return ManifestRead.Missing
        if (!file.isFile) return ManifestRead.Corrupt
        val manifest = runCatching { json.decodeFromString<DictionaryIntegrityManifest>(file.readText()) }.getOrNull()
            ?: return ManifestRead.Corrupt
        if (manifest.version != 1 || manifest.files.isEmpty()) return ManifestRead.Corrupt
        return ManifestRead.Present(manifest)
    }

    fun writeBaseline(directory: File): DictionaryIntegrityManifest {
        val entries = sortedMapOf<String, RecordedFile>()
        directory.walkTopDown()
            .filter { it.isFile && !isMetadataFile(it.name) }
            .forEach { file ->
                val rel = file.relativeTo(directory).invariantSeparatorsPath
                entries[rel] = RecordedFile(size = file.length(), sha256 = sha256Hex(file))
            }
        val manifest = DictionaryIntegrityManifest(version = 1, files = entries)
        val tmp = File(directory, INTEGRITY_TEMP)
        val target = File(directory, INTEGRITY_MANIFEST)
        try {
            tmp.writeText(json.encodeToString(manifest))
            if (!tmp.renameTo(target)) {
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    try {
                        target.writeText(tmp.readText())
                    } catch (t: Throwable) {
                        runCatching { target.delete() }
                        throw t
                    }
                    tmp.delete()
                }
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
        clearFailed(directory)
        return manifest
    }

    /** Fast load/startup check: existence of payload files, absence of failure marker, structure, and recorded sizes. */
    fun checkQuick(directory: File, engineComplete: Boolean): Boolean {
        if (!hasPayloadFiles(directory) || hasFailedMarker(directory) || !engineComplete) return false
        return when (val read = readManifest(directory)) {
            ManifestRead.Missing -> true
            ManifestRead.Corrupt -> false
            is ManifestRead.Present -> {
                val rootCanonical = runCatching { directory.canonicalFile }.getOrNull() ?: return false
                val prefix = rootCanonical.path + File.separator
                read.manifest.files.all { (path, recorded) ->
                    val target = resolveSafe(rootCanonical, prefix, path) ?: return@all false
                    target.isFile && target.length() == recorded.size
                }
            }
        }
    }

    /** Full user-triggered scan: verifies structure, sidecars, and SHA-256 baseline (backfilling legacy installs). */
    fun verifyFull(directory: File, verifyStructure: () -> Boolean): DictionaryIntegrityStatus {
        if (!hasPayloadFiles(directory)) return DictionaryIntegrityStatus.DAMAGED
        if (!verifyStructure() || !isSidecarReadable(directory)) {
            markFailed(directory)
            return DictionaryIntegrityStatus.DAMAGED
        }
        return when (val read = readManifest(directory)) {
            ManifestRead.Corrupt -> {
                markFailed(directory)
                DictionaryIntegrityStatus.DAMAGED
            }
            ManifestRead.Missing -> try {
                writeBaseline(directory)
                DictionaryIntegrityStatus.LEGACY_BASELINED
            } catch (_: Exception) {
                clearFailed(directory)
                DictionaryIntegrityStatus.VERIFIED
            }
            is ManifestRead.Present -> {
                val rootCanonical = runCatching { directory.canonicalFile }.getOrNull()
                val valid = rootCanonical != null && run {
                    val prefix = rootCanonical.path + File.separator
                    read.manifest.files.all { (path, recorded) ->
                        val target = resolveSafe(rootCanonical, prefix, path) ?: return@all false
                        target.isFile && target.length() == recorded.size && sha256Hex(target) == recorded.sha256
                    }
                }
                if (valid) {
                    clearFailed(directory)
                    DictionaryIntegrityStatus.VERIFIED
                } else {
                    markFailed(directory)
                    DictionaryIntegrityStatus.DAMAGED
                }
            }
        }
    }

    internal fun isSidecarReadable(directory: File): Boolean {
        val notes = File(directory, TAG_NOTES)
        if (notes.exists()) {
            if (!notes.isFile) return false
            val ok = runCatching { json.decodeFromString(NOTES, notes.readText()) }.isSuccess
            if (!ok) return false
        }
        val transcription = File(directory, TRANSCRIPTION_TAGS)
        if (transcription.exists()) {
            if (!transcription.isFile) return false
            val ok = runCatching { TranscriptionTags.read(transcription) }.getOrNull() != null
            if (!ok) return false
        }
        val reading = File(directory, READING_INDEX)
        if (reading.exists()) {
            if (!reading.isFile) return false
            val ok = runCatching { ReadingIndex.read(reading) }.getOrNull() != null
            if (!ok) return false
        }
        return true
    }

    private fun resolveSafe(rootCanonical: File, prefix: String, relativePath: String): File? {
        if (relativePath.isBlank()) return null
        val candidate = File(rootCanonical, relativePath)
        val candidateCanonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        return candidateCanonical.takeIf { it.path.startsWith(prefix) }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
