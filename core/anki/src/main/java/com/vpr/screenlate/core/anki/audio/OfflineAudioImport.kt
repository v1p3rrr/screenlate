package com.vpr.screenlate.core.anki.audio

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteStatement
import android.util.JsonReader
import android.util.JsonToken
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.text.Normalizer
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream

class OfflineAudioSpaceException : IOException("Insufficient space for offline audio")
class OfflineAudioLanguageException : IOException("This archive contains Japanese audio")

/** Writes an imported archive or database directly into the collection's staging file. */
object OfflineAudioImport {
    suspend fun write(
        input: InputStream,
        size: Long?,
        language: Language,
        target: File,
        progress: (Long, Long?) -> Unit,
    ) {
        val job = currentCoroutineContext()
        val buffered = BufferedInputStream(input, 128 * 1024)
        buffered.mark(16)
        val header = ByteArray(16)
        var read = 0
        while (read < header.size) {
            val count = buffered.read(header, read, header.size - read)
            if (count < 0) break
            read += count
        }
        buffered.reset()
        val tarXz = read >= 6 && header.copyOf(6).contentEquals(XZ_MAGIC)
        val zip = read >= 4 && header.copyOf(4).contentEquals(ZIP_MAGIC)
        val sqlite = read == 16 && header.decodeToString() == "SQLite format 3\u0000"
        if (!tarXz && !zip && !sqlite) throw InvalidOfflineAudioException()
        if (tarXz && language != Language.JAPANESE) throw OfflineAudioLanguageException()

        val estimate = size?.takeIf { it in 1..MAX_INPUT_BYTES }?.let {
            when {
                zip -> it * 2
                tarXz -> it + it / 3
                else -> it
            }
        }
        if (size != null && size > MAX_INPUT_BYTES) throw InvalidOfflineAudioException()
        if (estimate != null && target.parentFile!!.usableSpace < estimate) throw OfflineAudioSpaceException()
        var publishedAt = -REPORT_BYTES
        val stream = object : LimitedAudioInput(buffered, MAX_INPUT_BYTES) {
            override fun onRead(total: Long) {
                job.ensureActive()
                if (total - publishedAt >= REPORT_BYTES) {
                    publishedAt = total
                    progress(total, size)
                }
            }
        }
        try {
            when {
                tarXz -> convertArchive(stream, target, job::ensureActive)
                zip -> convertZip(stream, target, job::ensureActive)
                else -> FileOutputStream(target).use { stream.copyTo(it, 128 * 1024) }
            }
        } catch (_: SQLiteFullException) {
            throw OfflineAudioSpaceException()
        }
        progress(stream.readBytes, size)
    }

    private fun convertArchive(input: InputStream, target: File, checkActive: () -> Unit) {
        try {
            XZInputStream(input, 96 * 1024).use { xz ->
                val expanded = object : LimitedAudioInput(xz, MAX_EXPANDED_BYTES) {
                    override fun onRead(total: Long) = checkActive()
                }
                AudioTarInput(expanded).use { tar ->
                    LocalAudioArchive(target).use { writer ->
                        val indexes = mutableSetOf<String>()
                        var count = 0
                        while (true) {
                            val entry = tar.nextEntry ?: break
                            if (++count > MAX_ENTRIES || !entry.isCheckSumOK || entry.isSparse) invalidArchive()
                            if (entry.isDirectory) continue
                            if (!entry.isFile || entry.isLink || entry.isSymbolicLink) continue
                            val path = entry.name.removePrefix("./").removePrefix("user_files/")
                            if (path.length > 512 || path.split('/').any { it == ".." || it.isEmpty() }) continue
                            val index = path in LocalAudioArchive.indexPaths
                            if (index) {
                                if (entry.size !in 1..MAX_INDEX_BYTES || !indexes.add(path)) invalidArchive()
                                writer.index(path, AudioIndexInput(tar, recordLimit = path != "jpod_files/index.json" && path != "shinmeikai8_files/index.json"), checkActive)
                            } else if (entry.size in 1..MAX_CLIP_BYTES) {
                                val media = LocalAudioArchive.media(path) ?: continue
                                val data = tar.readBytes()
                                if (data.size.toLong() != entry.size) invalidArchive()
                                writer.clip(media.first, media.second, data)
                            }
                        }
                        // Consume the remainder so XZ validates its footer and any trailing non-padding bytes.
                        val padding = ByteArray(4096)
                        while (true) {
                            val countRead = expanded.read(padding)
                            if (countRead < 0) break
                            if ((0 until countRead).any { padding[it] != 0.toByte() }) invalidArchive()
                        }
                        checkActive()
                        writer.finish()
                    }
                }
            }
        } catch (e: IllegalArgumentException) {
            throw InvalidOfflineAudioException(e)
        } catch (e: IllegalStateException) {
            throw InvalidOfflineAudioException(e)
        }
    }

    private fun convertZip(input: InputStream, target: File, checkActive: () -> Unit) {
        val archive = File(target.path + ".zip")
        try {
            FileOutputStream(archive).use { input.copyTo(it, 128 * 1024) }
            val expectedCount = zipDirectoryEntryCount(archive)
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                LocalAudioArchive(target).use { writer ->
                    var count = 0
                    var expanded = 0L
                    val buffer = ByteArray(8192)
                    while (true) {
                        checkActive()
                        val entry = zip.nextEntry ?: break
                        if (++count > expectedCount) invalidArchive()
                        val path = forvoZipPath(entry.name).takeUnless { entry.isDirectory }
                        val limit = if (path == null) MAX_SKIPPED_ZIP_ENTRY else MAX_CLIP_BYTES
                        if (entry.size > limit) invalidArchive()
                        val bytes = object : LimitedAudioInput(zip, limit) {
                            override fun onRead(total: Long) = checkActive()
                        }
                        if (path == null) {
                            while (bytes.read(buffer) != -1) {
                                // Drain the entry so the stream verifies its checksum.
                            }
                        } else {
                            val data = bytes.readBytes()
                            if (data.isEmpty()) invalidArchive()
                            writer.clip("forvo", path, data)
                        }
                        // ZipInputStream validates sizes and CRC when each entry reaches its end.
                        expanded += bytes.readBytes
                        if (expanded > MAX_EXPANDED_BYTES) invalidArchive()
                    }
                    if (count != expectedCount) invalidArchive()
                    checkActive()
                    writer.finish(withJapaneseIndexes = false)
                }
            }
        } catch (e: IllegalArgumentException) {
            throw InvalidOfflineAudioException(e)
        } finally {
            archive.delete()
        }
    }

    /** Reads the end records without allocating or indexing the whole central directory. */
    private fun zipDirectoryEntryCount(archive: File): Int = RandomAccessFile(archive, "r").use { file ->
        val length = file.length()
        val tailSize = minOf(length, 65_557).toInt()
        val tail = file.readLittleEndian(length - tailSize, tailSize)
        val end = (tailSize - 22 downTo 0).firstOrNull {
            tail.getInt(it) == 0x06054b50 && it + 22 + tail.unsignedShort(it + 20) == tailSize
        } ?: invalidArchive()
        if (tail.unsignedShort(end + 4) != 0 || tail.unsignedShort(end + 6) != 0) invalidArchive()
        val endOffset = length - tailSize + end
        val directory = zip64Directory(file, endOffset) ?: ZipDirectory(
            tail.unsignedShort(end + 8).toLong(),
            tail.unsignedShort(end + 10).toLong(),
            tail.getInt(end + 12).toLong() and 0xffffffffL,
            tail.getInt(end + 16).toLong() and 0xffffffffL,
            endOffset,
        )
        with(directory) {
            if (count != countOnDisk || count !in 1..MAX_ENTRIES.toLong() ||
                offset !in 0..boundary || size !in (46 * count)..(boundary - offset)
            ) invalidArchive()
            val first = file.readLittleEndian(offset, 4)
            if (first.getInt(0) != 0x02014b50) invalidArchive()
            count.toInt()
        }
    }

    private fun zip64Directory(file: RandomAccessFile, endOffset: Long): ZipDirectory? {
        if (endOffset < 20) return null
        val locator = file.readLittleEndian(endOffset - 20, 20)
        if (locator.getInt(0) != 0x07064b50) return null
        if (locator.getInt(4) != 0 || locator.getInt(16) != 1) invalidArchive()
        val offset = locator.getLong(8)
        if (offset !in 0..endOffset - 76) invalidArchive()
        val end = file.readLittleEndian(offset, 56)
        if (end.getInt(0) != 0x06064b50 || end.getLong(4) !in 44..(endOffset - 32 - offset) ||
            end.getInt(16) != 0 || end.getInt(20) != 0
        ) invalidArchive()
        return ZipDirectory(end.getLong(24), end.getLong(32), end.getLong(40), end.getLong(48), offset)
    }

    private fun RandomAccessFile.readLittleEndian(offset: Long, length: Int): ByteBuffer {
        seek(offset)
        val bytes = ByteArray(length)
        readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun ByteBuffer.unsignedShort(offset: Int): Int = getShort(offset).toInt() and 0xffff

    private data class ZipDirectory(
        val countOnDisk: Long,
        val count: Long,
        val size: Long,
        val offset: Long,
        val boundary: Long,
    )

    private fun forvoZipPath(name: String): String? {
        val path = name.replace('\\', '/').removePrefix("./")
        if (path.length > 512) return null
        val parts = path.split('/')
        if (parts.size < 2 || parts.any { it.isEmpty() || it.startsWith('.') || it == "__MACOSX" }) return null
        val extension = parts.last().substringAfterLast('.', "").lowercase()
        if (extension !in FORVO_EXTENSIONS) return null
        return parts.joinToString("/")
    }

    private val FORVO_EXTENSIONS = setOf("opus", "ogg", "oga", "mp3", "wav", "flac", "m4a")
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4b, 3, 4)
    private val XZ_MAGIC = byteArrayOf(0xfd.toByte(), 0x37, 0x7a, 0x58, 0x5a, 0)
    private const val REPORT_BYTES = 2L * 1024 * 1024
    private const val MAX_INPUT_BYTES = 16L * 1024 * 1024 * 1024
    private const val MAX_EXPANDED_BYTES = 20L * 1024 * 1024 * 1024
    private const val MAX_INDEX_BYTES = 128L * 1024 * 1024
    private const val MAX_ENTRIES = 2_000_000
    private const val MAX_SKIPPED_ZIP_ENTRY = 8L * 1024 * 1024
}

private const val MAX_CLIP_BYTES = 1_048_576L

private abstract class LimitedAudioInput(input: InputStream, private val limit: Long) : FilterInputStream(input) {
    var readBytes: Long = 0
        private set

    abstract fun onRead(total: Long)

    private fun count(amount: Long) {
        if (amount > 0) {
            readBytes += amount
            if (readBytes > limit) invalidArchive()
            onRead(readBytes)
        }
    }

    override fun read(): Int = super.read().also { if (it >= 0) count(1) }

    override fun read(bytes: ByteArray, offset: Int, size: Int): Int =
        super.read(bytes, offset, size).also { count(it.toLong()) }

    override fun skip(size: Long): Long = super.skip(size).also(::count)
}

private class AudioTarInput(input: InputStream) : TarArchiveInputStream(input, "UTF-8") {
    private var headerDepth = 0

    override fun getNextEntry(): TarArchiveEntry? {
        headerDepth++
        try {
            if (headerDepth > 16) invalidArchive()
            return super.getNextEntry()
        } finally {
            headerDepth--
        }
    }

    override fun readRecord(): ByteArray? {
        val record = super.readRecord() ?: return null
        // Commons Compress reads GNU long names and PAX records before the next ordinary entry becomes visible.
        val type = record[156].toInt().toChar()
        if (type == 'S') invalidArchive()
        if (type in "LKxg") {
            val size = String(record, 124, 12, Charsets.US_ASCII).trim(' ', '\u0000').toLongOrNull(8)
            if (size == null || size !in 0..65_536) invalidArchive()
        }
        return record
    }
}

/** Limits individual metadata tokens before JSON readers reserve memory for a string or nested object. */
private class AudioIndexInput(input: InputStream, private val recordLimit: Boolean) : FilterInputStream(input) {
    private var stringLength = 0
    private var recordBytes = 0
    private var depth = 0
    private var inString = false
    private var escaped = false

    override fun read(): Int = super.read().also { if (it >= 0) checkByte(it) }

    override fun read(bytes: ByteArray, offset: Int, size: Int): Int =
        super.read(bytes, offset, size).also { count ->
            for (index in offset until offset + count) checkByte(bytes[index].toInt() and 0xff)
        }

    private fun checkByte(value: Int) {
        val char = value.toChar()
        if (recordLimit && (depth > 1 || inString) && ++recordBytes > 524_288) invalidArchive()
        if (inString) {
            if (++stringLength > 65_536) invalidArchive()
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == '"' -> inString = false
            }
        } else {
            when (char) {
                '"' -> {
                    inString = true
                    stringLength = 0
                }
                '{', '[' -> if (++depth > 64) invalidArchive()
                '}', ']' -> {
                    if (--depth < 0) invalidArchive()
                    if (depth <= 1) recordBytes = 0
                }
            }
        }
    }
}

private fun invalidArchive(): Nothing = throw InvalidOfflineAudioException()

/** SQLite writer for the Japanese collection's indexes and individual Forvo recordings. */
private class LocalAudioArchive(file: File) : AutoCloseable {
    private val db = SQLiteDatabase.openOrCreateDatabase(file, null)
    private val insertClip: SQLiteStatement
    private val insertEntry: SQLiteStatement
    private var clips = 0

    init {
        try {
            db.rawQuery("PRAGMA journal_mode=OFF", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous=OFF")
            db.execSQL("CREATE TABLE android(id INTEGER PRIMARY KEY, file TEXT NOT NULL, source TEXT NOT NULL, data BLOB NOT NULL)")
            db.execSQL(
                """
                CREATE TABLE entries(id INTEGER PRIMARY KEY, expression TEXT NOT NULL, reading TEXT, source TEXT NOT NULL,
                    speaker TEXT, display TEXT, file TEXT NOT NULL)
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TEMP TABLE media_info(source TEXT, file TEXT, reading TEXT, display TEXT, PRIMARY KEY(source, file))
                """.trimIndent(),
            )
            db.execSQL("CREATE TEMP TABLE aliases(group_id INTEGER, term TEXT, reading TEXT, seed INTEGER)")
            db.beginTransactionNonExclusive()
            insertClip = db.compileStatement("INSERT INTO android(file, source, data) VALUES (?, ?, ?)")
            insertEntry = db.compileStatement(
                "INSERT INTO entries(expression, reading, source, speaker, display, file) VALUES (?, ?, ?, ?, ?, ?)",
            )
        } catch (e: Exception) {
            db.close()
            throw e
        }
    }

    fun clip(source: String, path: String, bytes: ByteArray) {
        if (offlineAudioExtension(bytes) == null) return
        insertClip.bindString(1, path)
        insertClip.bindString(2, source)
        insertClip.bindBlob(3, bytes)
        insertClip.executeInsert()
        clips++
        if (source == "forvo") {
            val speaker = path.substringBeforeLast('/', "").substringAfterLast('/')
            val term = Normalizer.normalize(path.substringAfterLast('/').substringBeforeLast('.'), Normalizer.Form.NFC)
            entry(term, null, source, speaker, null, path)
        }
    }

    fun index(path: String, input: InputStream, checkActive: () -> Unit) {
        when (path) {
            "jpod_files/index.json" -> ajtIndex(input, "jpod", checkActive)
            "shinmeikai8_files/index.json" -> ajtIndex(input, "shinmeikai8", checkActive)
            "nhk16_files/entries.json" -> nhkIndex(input, checkActive)
            "jmdict_forms.json" -> aliasIndex(input, checkActive)
        }
    }

    private fun ajtIndex(input: InputStream, source: String, checkActive: () -> Unit) {
        // Closing this reader would close the TAR stream, which owns the next part of the archive.
        val reader = JsonReader(InputStreamReader(input, Charsets.UTF_8))
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "headwords" -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        checkActive()
                        val term = reader.nextName()
                        reader.beginArray()
                        while (reader.hasNext()) entry(term, null, source, null, null, "media/${reader.nextString()}")
                        reader.endArray()
                    }
                    reader.endObject()
                }
                "files" -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        checkActive()
                        val file = reader.nextName()
                        var reading: String? = null
                        var pitch: String? = null
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "kana_reading" -> reading = reader.stringOrNull()
                                "pitch_number" -> pitch = reader.stringOrNull()
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                        if (file.length <= 256) {
                            db.execSQL(
                                "INSERT OR REPLACE INTO media_info VALUES (?, ?, ?, ?)",
                                arrayOf(source, "media/$file", reading?.let(::hiraganaKey), pitch?.takeIf { it != "?" }?.let {
                                    reading?.let { kana -> "$kana [$it]" }
                                }),
                            )
                        }
                    }
                    reader.endObject()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (reader.peek() != JsonToken.END_DOCUMENT) invalidArchive()
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun nhkIndex(input: InputStream, checkActive: () -> Unit) {
        json.decodeToSequence<NhkEntry>(input, DecodeSequenceMode.ARRAY_WRAPPED).forEach { record ->
            checkActive()
            val terms = headwords(record.kanji, '，').filter { term ->
                headwords(record.kanjiNotUsed, '，').none { it in term }
            }.ifEmpty { listOf(record.kana) }
            nhkClips(terms, record.kana, record.accents)
            record.subentries.forEach { subentry ->
                if (subentry.head != null) {
                    headwords(listOf(subentry.head), '，').forEach { term ->
                        nhkClips(listOf(term), term.takeIf(::isJapaneseKana), subentry.accents)
                    }
                } else {
                    val numbers = when (val number = subentry.number) {
                        "何［ナン］" -> listOf("何")
                        else -> number?.toIntOrNull()?.let(::counterNumbers).orEmpty()
                    }
                    val suffix = headwords(record.kanji, '・').ifEmpty { listOf(record.kana.takeUnless { it == "整数" }.orEmpty()) }
                    nhkClips(numbers.flatMap { prefix -> suffix.map { prefix + it } }, null, subentry.accents)
                }
            }
        }
    }

    private fun nhkClips(terms: List<String>, reading: String?, accents: List<NhkAccent>) {
        for (accent in accents) {
            val file = accent.soundFile ?: continue
            val label = accent.accent.joinToString("・") {
                val pattern = it.pitchAccent?.let { downstep -> " [$downstep]" }.orEmpty()
                it.pronunciation + pattern
            }
            terms.forEach { entry(it, reading?.let(::hiraganaKey), "nhk16", null, label, "audio/$file") }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun aliasIndex(input: InputStream, checkActive: () -> Unit) {
        db.compileStatement("INSERT INTO aliases VALUES (?, ?, ?, ?)").use { insert ->
            json.decodeToSequence<AliasGroup>(input, DecodeSequenceMode.ARRAY_WRAPPED).forEachIndexed { index, group ->
                checkActive()
                group.expressions.forEach { alias ->
                    if (alias.kanji.isBlank() || alias.kanji.length > 256) return@forEach
                    insert.bindLong(1, index.toLong())
                    insert.bindString(2, alias.kanji)
                    insert.bindString(3, hiraganaKey(alias.override_reading ?: group.reading))
                    insert.bindLong(4, if (alias.kanji.all { it in '\u3041'..'\u309f' }) 0 else 1)
                    insert.executeInsert()
                }
            }
        }
    }

    private fun entry(term: String, reading: String?, source: String, speaker: String?, display: String?, file: String) {
        if (term.isBlank() || term.length > 256 || file.length > 512) return
        insertEntry.clearBindings()
        insertEntry.bindString(1, term)
        reading?.let { insertEntry.bindString(2, it.take(256)) }
        insertEntry.bindString(3, source)
        speaker?.let { insertEntry.bindString(4, it.take(120)) }
        display?.let { insertEntry.bindString(5, it.take(120)) }
        insertEntry.bindString(6, file)
        insertEntry.executeInsert()
    }

    fun finish(withJapaneseIndexes: Boolean = true) {
        if (clips == 0) invalidArchive()
        db.execSQL("CREATE INDEX terms ON entries(expression, reading)")
        if (withJapaneseIndexes) {
            db.execSQL("CREATE INDEX media ON android(file, source)")
            finishJapaneseIndexes()
        } else {
            db.execSQL("CREATE UNIQUE INDEX media ON android(file, source)")
        }
        db.setTransactionSuccessful()
    }

    private fun finishJapaneseIndexes() {
        db.execSQL(
            """
            UPDATE entries SET reading = (SELECT reading FROM media_info
                WHERE media_info.source = entries.source AND media_info.file = entries.file),
                display = (SELECT display FROM media_info
                    WHERE media_info.source = entries.source AND media_info.file = entries.file)
            WHERE source IN ('jpod', 'shinmeikai8')
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX alias_group ON aliases(group_id)")
        // INSERT ... SELECT reads the original entries as one snapshot; aliases cannot propagate to another group.
        db.execSQL(
            """
            INSERT INTO entries(expression, reading, source, speaker, display, file)
            SELECT DISTINCT target.term, target.reading, e.source, e.speaker, e.display, e.file
            FROM aliases AS seed CROSS JOIN entries AS e ON e.expression = seed.term AND e.reading = seed.reading
            JOIN aliases AS target ON target.group_id = seed.group_id AND target.term <> seed.term
            WHERE seed.seed = 1
              AND NOT EXISTS (
                SELECT 1 FROM entries AS old
                WHERE old.expression = target.term AND old.reading = target.reading
                    AND old.source = e.source AND old.file = e.file
              )
            """.trimIndent(),
        )
    }

    override fun close() {
        try {
            insertClip.close()
            insertEntry.close()
            db.endTransaction()
        } finally {
            db.close()
        }
    }

    companion object {
        val indexPaths = setOf("jpod_files/index.json", "shinmeikai8_files/index.json", "nhk16_files/entries.json", "jmdict_forms.json")
        private val json = Json { ignoreUnknownKeys = true }

        fun media(path: String): Pair<String, String>? {
            val relative = path.substringAfter('/', "")
            val source = when (path.substringBefore('/')) {
                "forvo_files" -> "forvo".takeIf { '/' in relative }
                "jpod_files" -> "jpod".takeIf { relative.startsWith("media/") }
                "shinmeikai8_files" -> "shinmeikai8".takeIf { relative.startsWith("media/") }
                "nhk16_files" -> "nhk16".takeIf { relative.startsWith("audio/") }
                else -> null
            }
            return source?.let { it to relative }
        }
    }
}

private fun JsonReader.stringOrNull(): String? = if (peek() == JsonToken.NULL) {
    nextNull()
    null
} else {
    nextString()
}

private fun headwords(words: List<String>, delimiter: Char): List<String> =
    words.flatMap { it.split(delimiter) }.map(String::trim).filter(String::isNotEmpty)

private fun hiraganaKey(reading: String): String = Language.JAPANESE.support.offlineAudioReadingKey(reading)

private fun isJapaneseKana(term: String): Boolean =
    term.all { it in '\u3041'..'\u309f' || it in '\u30a1'..'\u30ff' }

private fun counterNumbers(number: Int): List<String> {
    val digits = "零一二三四五六七八九"
    val kanji = when (number) {
        in 0..9 -> digits[number].toString()
        in 10..99 -> (if (number < 20) "" else digits[number / 10].toString()) + "十" +
            (if (number % 10 == 0) "" else digits[number % 10].toString())
        100 -> "百"
        1000 -> "千"
        10000 -> "一万"
        else -> return emptyList()
    }
    return if (number > 100) listOf(kanji) else listOf(number.toString().map { it + 0xfee0 }.joinToString(""), kanji)
}

@Serializable
private data class NhkEntry(
    val kana: String,
    val kanji: List<String> = emptyList(),
    val kanjiNotUsed: List<String> = emptyList(),
    val accents: List<NhkAccent> = emptyList(),
    val subentries: List<NhkSubentry> = emptyList(),
)

@Serializable
private data class NhkSubentry(
    val head: String? = null,
    val number: String? = null,
    val accents: List<NhkAccent> = emptyList(),
)

@Serializable
private data class NhkAccent(val soundFile: String? = null, val accent: List<NhkMora> = emptyList())

@Serializable
private data class NhkMora(val pronunciation: String = "", val pitchAccent: Int? = null)

@Serializable
private data class AliasGroup(val reading: String, val expressions: List<AliasExpression>)

@Serializable
private data class AliasExpression(val kanji: String, val override_reading: String? = null)
