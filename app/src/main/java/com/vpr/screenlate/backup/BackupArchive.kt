package com.vpr.screenlate.backup

import com.vpr.screenlate.overlay.fonts.FontBackup
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** The zip archive of a backup (see [BackupLayout]); streams only, so it works on any document the user picks. */
object BackupArchive {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * @property fontIndex the list of the fonts in [fonts], stored as [FontBackup.INDEX] before them.
     * @property fonts font files, stored under their own names.
     * @property models the files of each recognition model by id, with the directory they are relative to.
     * @property dictionaryFiles directories of the dictionaries whose files go in, by index in [dictionaries].
     */
    class Contents(
        val manifest: BackupManifest,
        val settings: JsonObject,
        val dictionaries: BackupDictionaryList,
        val fontIndex: String? = null,
        val fonts: List<File> = emptyList(),
        val models: Map<String, Pair<File, List<File>>> = emptyMap(),
        val dictionaryFiles: Map<Int, File> = emptyMap(),
    )

    /**
     * What is read before any dictionary file: enough to offer the sections.
     *
     * @property fontIndex the font list, as [FontBackup.INDEX] holds it; [readHead] only.
     * @property fontSizes the bytes of each font file by name; [readHead] only.
     */
    class Head(
        val manifest: BackupManifest,
        val settings: JsonObject,
        val dictionaries: BackupDictionaryList,
        val fontIndex: String? = null,
        val fontSizes: Map<String, Long> = emptyMap(),
    )

    class NotBackupException : IOException("Not a backup")

    class NewerFormatException : IOException("Backup from a newer version")

    /** Bytes the model and dictionary files of [contents] take, for progress. */
    fun size(contents: Contents): Long =
        contents.models.values.sumOf { (_, files) -> files.sumOf { it.length() } } +
            contents.dictionaryFiles.values.sumOf { directory -> directory.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    /** Writes [contents]; [onProgress] gets the bytes of model and dictionary files written so far. */
    fun write(output: OutputStream, contents: Contents, onProgress: (Long) -> Unit = {}) {
        val manifest = contents.manifest.let {
            // Version 1 readers ignore section language masks and clear all globally selected languages.
            if (it.sectionLanguages.isNotEmpty() && it.format == BackupLayout.LEGACY_FORMAT) {
                it.copy(format = BackupLayout.FORMAT)
            } else {
                it
            }
        }
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putText(BackupLayout.MANIFEST, json.encodeToString(BackupManifest.serializer(), manifest))
            zip.putText(BackupLayout.SETTINGS, contents.settings.toString())
            zip.putText(BackupLayout.DICTIONARIES, json.encodeToString(BackupDictionaryList.serializer(), contents.dictionaries))
            contents.fontIndex?.let { zip.putText(BackupLayout.FONTS + FontBackup.INDEX, it) }
            contents.fonts.forEach { zip.putFile(BackupLayout.FONTS + it.name, it) }
            // Model and dictionary files are large and partly compressed already; speed matters more than size here.
            zip.setLevel(Deflater.BEST_SPEED)
            var written = 0L
            for ((id, model) in contents.models.toSortedMap()) {
                val (directory, files) = model
                files.forEach { file ->
                    zip.putFile("${BackupLayout.MODELS}$id/${file.relativeTo(directory).invariantSeparatorsPath}", file)
                    written += file.length()
                    onProgress(written)
                }
            }
            for ((index, directory) in contents.dictionaryFiles.toSortedMap()) {
                directory.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { file ->
                    val path = file.relativeTo(directory).invariantSeparatorsPath
                    zip.putFile("${BackupLayout.DICTIONARY_FILES}$index/$path", file)
                    written += file.length()
                    onProgress(written)
                }
            }
        }
    }

    /**
     * Reads the manifest, settings and dictionary list, which come first, and goes through the fonts after them for
     * their list and sizes. Stops at the first model or dictionary file.
     */
    fun readHead(input: InputStream): Head {
        val zip = ZipInputStream(input.buffered())
        var manifest: BackupManifest? = null
        var settings: JsonObject? = null
        var dictionaries: BackupDictionaryList? = null
        var fontIndex: String? = null
        val fontSizes = linkedMapOf<String, Long>()
        while (true) {
            val entry = zip.nextEntry ?: break
            when (entry.name) {
                BackupLayout.MANIFEST -> manifest = decodeManifest(zip.readText(MAX_MANIFEST_BYTES))
                BackupLayout.SETTINGS -> settings = json.parseToJsonElement(zip.readText(MAX_SETTINGS_BYTES)) as? JsonObject
                BackupLayout.DICTIONARIES -> dictionaries = json.decodeFromString(BackupDictionaryList.serializer(), zip.readText(MAX_DICTIONARIES_BYTES))
                else -> {
                    if (manifest == null) throw NotBackupException()
                    val font = BackupLayout.fontFile(entry.name) ?: break
                    if (font == FontBackup.INDEX) fontIndex = zip.readText(MAX_FONT_INDEX_BYTES) else fontSizes[font] = zip.skip(Long.MAX_VALUE)
                }
            }
            if (manifest == null) throw NotBackupException()
        }
        val found = manifest ?: throw NotBackupException()
        if (found.format > BackupLayout.FORMAT) throw NewerFormatException()
        return Head(found, settings ?: JsonObject(emptyMap()), dictionaries ?: BackupDictionaryList(emptyList()), fontIndex, fontSizes)
    }

    /** Receives the files of a backup while it is read. */
    interface Reader {
        suspend fun font(name: String, input: InputStream)

        /** Every file of each model comes before any dictionary file. */
        suspend fun modelFile(id: String, path: String, input: InputStream)

        /** Every file of dictionary [index] comes before the next dictionary's. */
        suspend fun dictionaryFile(index: Int, path: String, input: InputStream)

        /** Called once after the last file of dictionary [index]. */
        suspend fun dictionaryDone(index: Int)
    }

    /**
     * Streams the files to [reader]; [onHead] gets the [Head] before the first file. Without [dictionaryFiles] reading
     * stops where they start, and without [models] too where those start, which saves reading gigabytes when only
     * settings are restored.
     */
    suspend fun read(
        input: InputStream,
        reader: Reader,
        dictionaryFiles: Boolean = true,
        models: Boolean = true,
        onHead: suspend (Head) -> Unit = {},
    ): Head {
        val tail = ZipTail(input)
        return ZipInputStream(tail.buffered()).use { zip ->
            readEntries(zip, tail, reader, dictionaryFiles, models, onHead)
        }
    }

    private suspend fun readEntries(
        zip: ZipInputStream,
        tail: ZipTail,
        reader: Reader,
        dictionaryFiles: Boolean,
        models: Boolean,
        onHead: suspend (Head) -> Unit,
    ): Head {
        var manifest: BackupManifest? = null
        var settings: JsonObject? = null
        var dictionaries: BackupDictionaryList? = null
        var current: Int? = null
        val done = mutableSetOf<Int>()
        var head: Head? = null
        suspend fun head(): Head = head ?: Head(
            manifest ?: throw NotBackupException(),
            settings ?: JsonObject(emptyMap()),
            dictionaries ?: BackupDictionaryList(emptyList()),
        ).also {
            head = it
            onHead(it)
        }
        suspend fun finish() {
            current?.let {
                reader.dictionaryDone(it)
                done += it
            }
            current = null
        }
        var entryCount = 0
        while (true) {
            val entry = zip.nextEntry
            if (entry == null) {
                tail.requireEndRecord(entryCount)
                break
            }
            entryCount++
            if (manifest == null && entry.name != BackupLayout.MANIFEST) throw NotBackupException()
            when (entry.name) {
                BackupLayout.MANIFEST -> {
                    manifest = decodeManifest(zip.readText(MAX_MANIFEST_BYTES))
                    if (manifest.format > BackupLayout.FORMAT) throw NewerFormatException()
                }
                BackupLayout.SETTINGS -> settings = json.parseToJsonElement(zip.readText(MAX_SETTINGS_BYTES)) as? JsonObject
                BackupLayout.DICTIONARIES -> dictionaries = json.decodeFromString(BackupDictionaryList.serializer(), zip.readText(MAX_DICTIONARIES_BYTES))
                else -> {
                    head()
                    if (entry.isDirectory) continue
                    BackupLayout.fontFile(entry.name)?.let { name ->
                        reader.font(name, zip)
                        continue
                    }
                    BackupLayout.modelFile(entry.name)?.let { (id, path) ->
                        if (!models && !dictionaryFiles) break
                        if (models) reader.modelFile(id, path, zip)
                        continue
                    }
                    val (index, path) = BackupLayout.dictionaryFile(entry.name) ?: continue
                    if (!dictionaryFiles) break
                    if (index in done) continue
                    if (index != current) {
                        finish()
                        current = index
                    }
                    reader.dictionaryFile(index, path, zip)
                }
            }
        }
        val found = head()
        finish()
        return found
    }

    /** ZipInputStream accepts EOF at a local entry boundary. A full restore must also reach the ZIP end record. */
    private class ZipTail(input: InputStream) : FilterInputStream(input) {
        private val bytes = ByteArray(22 + 0xffff)
        private var next = 0
        private var size = 0

        // The archive reader releases its inflater. The caller still owns the input stream.
        override fun close() = Unit

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) {
                bytes[next] = value.toByte()
                next = (next + 1) % bytes.size
                size = minOf(size + 1, bytes.size)
            }
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read <= 0) return read
            val kept = minOf(read, bytes.size)
            val start = offset + read - kept
            val beforeWrap = minOf(kept, bytes.size - next)
            buffer.copyInto(bytes, next, start, start + beforeWrap)
            buffer.copyInto(bytes, 0, start + beforeWrap, start + kept)
            next = (next + kept) % bytes.size
            size = minOf(size + kept, bytes.size)
            return read
        }

        fun requireEndRecord(entryCount: Int) {
            // Buffered and inflater read-ahead already went through this stream.
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (read(buffer) >= 0) {
                // Drain the central directory without keeping it in memory.
            }
            val start = (next + bytes.size - size) % bytes.size
            fun byte(index: Int): Int = bytes[(start + index) % bytes.size].toInt() and 0xff
            fun short(index: Int): Int = byte(index) or (byte(index + 1) shl 8)
            for (record in size - 22 downTo 0) {
                if (byte(record) == 0x50 && byte(record + 1) == 0x4b &&
                    byte(record + 2) == 0x05 && byte(record + 3) == 0x06 &&
                    record + 22 + short(record + 20) == size &&
                    short(record + 10) == minOf(entryCount, 0xffff)
                ) return
            }
            throw NotBackupException()
        }
    }

    /** Sections this version does not know (a newer version's) are left out rather than refusing the backup. */
    private fun decodeManifest(text: String): BackupManifest {
        val stored = runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw NotBackupException() }
        stored["format"]?.let { formatElement ->
            val format = (formatElement as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                ?: throw NotBackupException()
            if (format > BackupLayout.FORMAT) throw NewerFormatException()
            if (format < BackupLayout.LEGACY_FORMAT) throw NotBackupException()
        }
        return runCatching {
            val known = BackupSection.entries.map { it.name }.toSet()
            val sections = stored["sections"]?.jsonArray?.filter { (it as? JsonPrimitive)?.content in known }
            json.decodeFromJsonElement(
                BackupManifest.serializer(),
                if (sections == null) stored else JsonObject(stored + ("sections" to JsonArray(sections))),
            )
        }.getOrElse { throw NotBackupException() }
    }

    private fun ZipOutputStream.putText(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray())
        closeEntry()
    }

    private fun ZipOutputStream.putFile(name: String, file: File) {
        putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }

    private fun ZipInputStream.readText(maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw NotBackupException()
            out.write(buffer, 0, read)
        }
        return out.toByteArray().decodeToString()
    }

    internal const val MAX_MANIFEST_BYTES = 1 * 1024 * 1024
    internal const val MAX_SETTINGS_BYTES = 4 * 1024 * 1024
    internal const val MAX_DICTIONARIES_BYTES = 8 * 1024 * 1024
    internal const val MAX_FONT_INDEX_BYTES = 1 * 1024 * 1024
}
