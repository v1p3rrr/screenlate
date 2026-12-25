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
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.GZIPInputStream
import kotlin.concurrent.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream

class OfflineAudioSpaceException : IOException("Insufficient space for offline audio")
class OfflineAudioLanguageException : IOException("This archive contains Japanese audio")

/** Writes an imported archive or database directly into the collection's staging file. */
object OfflineAudioImport {
    internal enum class Container { TAR_XZ, TAR_GZ, TAR_BZ2, TAR, ZIP, SQLITE }

    /** Quick magic-header check (reads at most 512 bytes) to reject unsupported files before prompting or queuing. */
    fun isSupportedHeader(input: InputStream): Boolean {
        val header = ByteArray(HEADER_PEEK_BYTES)
        var read = 0
        while (read < header.size) {
            val count = input.read(header, read, header.size - read)
            if (count < 0) break
            read += count
        }
        return detectContainer(header, read) != null
    }

    internal fun detectContainer(header: ByteArray, read: Int): Container? = when {
        read >= 6 && header.copyOf(6).contentEquals(XZ_MAGIC) -> Container.TAR_XZ
        read >= 2 && header[0] == 0x1f.toByte() && header[1] == 0x8b.toByte() -> Container.TAR_GZ
        read >= 4 && header[0] == 'B'.code.toByte() && header[1] == 'Z'.code.toByte() &&
            header[2] == 'h'.code.toByte() && header[3] in '1'.code.toByte()..'9'.code.toByte() -> Container.TAR_BZ2
        read >= 4 && header.copyOf(4).contentEquals(ZIP_MAGIC) -> Container.ZIP
        read >= 16 && header.copyOf(16).decodeToString() == "SQLite format 3\u0000" -> Container.SQLITE
        read >= 263 && isUstarMagic(header) -> Container.TAR
        else -> null
    }

    /**
     * Imports [input] into [target]. Returns `true` when [target] was freshly constructed by [LocalAudioArchive]
     * (so a redundant full-file `PRAGMA quick_check` can be skipped), or `false` when [input] was a raw SQLite DB.
     */
    suspend fun write(
        input: InputStream,
        size: Long?,
        language: Language,
        target: File,
        progress: (Long, Long?) -> Unit,
    ): Boolean {
        val job = currentCoroutineContext()
        val buffered = BufferedInputStream(input, 256 * 1024)
        buffered.mark(HEADER_PEEK_BYTES)
        val header = ByteArray(HEADER_PEEK_BYTES)
        var read = 0
        while (read < header.size) {
            val count = buffered.read(header, read, header.size - read)
            if (count < 0) break
            read += count
        }
        buffered.reset()
        val container = detectContainer(header, read) ?: throw InvalidOfflineAudioException()

        val estimate = size?.takeIf { it in 1..MAX_INPUT_BYTES }?.let {
            when (container) {
                Container.ZIP -> it * 2
                Container.TAR_XZ, Container.TAR_GZ, Container.TAR_BZ2 -> it + it / 3
                Container.TAR, Container.SQLITE -> it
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
        val builtLocally = try {
            when (container) {
                Container.TAR_XZ -> {
                    openXzInputStream(stream).use { xz ->
                        convertTar(xz, language, target, job::ensureActive)
                    }
                    true
                }
                Container.TAR_GZ -> {
                    GZIPInputStream(stream, 128 * 1024).use { gz ->
                        convertTar(gz, language, target, job::ensureActive)
                    }
                    true
                }
                Container.TAR_BZ2 -> {
                    BZip2CompressorInputStream(stream, true).use { bz2 ->
                        convertTar(bz2, language, target, job::ensureActive)
                    }
                    true
                }
                Container.TAR -> {
                    convertTar(stream, language, target, job::ensureActive)
                    true
                }
                Container.ZIP -> {
                    convertZip(stream, language, target, job::ensureActive)
                    true
                }
                Container.SQLITE -> {
                    FileOutputStream(target).use { stream.copyTo(it, 256 * 1024) }
                    false
                }
            }
        } catch (_: SQLiteFullException) {
            throw OfflineAudioSpaceException()
        }
        progress(stream.readBytes, size)
        return builtLocally
    }

    private fun convertTar(
        decompressed: InputStream,
        language: Language,
        target: File,
        checkActive: () -> Unit,
    ) {
        try {
            val bufferedTar = BufferedInputStream(decompressed, 256 * 1024)
            val expanded = object : LimitedAudioInput(bufferedTar, MAX_EXPANDED_BYTES) {
                override fun onRead(total: Long) = checkActive()
            }
            AudioTarInput(expanded).use { tar ->
                val pipeline = ClipWritePipeline(target)
                try {
                    val indexes = mutableSetOf<String>()
                    var sawJapaneseLayout = false
                    var sawRootIndexJson = false
                    var sawYomitanBank = false
                    var count = 0
                    while (true) {
                        val entry = tar.nextEntry ?: break
                        if (++count > MAX_ENTRIES || !entry.isCheckSumOK || entry.isSparse) invalidArchive()
                        if (entry.isDirectory) continue
                        if (!entry.isFile || entry.isLink || entry.isSymbolicLink) continue
                        val norm = entry.name.replace('\\', '/').removePrefix("./")
                        if (isNonAudioMarker(norm)) invalidArchive()
                        if (norm == "index.json") sawRootIndexJson = true
                        if (isYomitanBankFile(norm)) sawYomitanBank = true
                        if (sawRootIndexJson && sawYomitanBank) invalidArchive()

                        val jpPath = japaneseArchivePath(norm)
                        val isJpIndex = jpPath != null && jpPath in LocalAudioArchive.indexPaths
                        val jpMedia = if (jpPath != null && !isJpIndex) LocalAudioArchive.media(jpPath) else null
                        if (isJpIndex || jpMedia != null) {
                            if (language != Language.JAPANESE) throw OfflineAudioLanguageException()
                            sawJapaneseLayout = true
                        }
                        if (isJpIndex) {
                            val indexPath = requireNotNull(jpPath)
                            if (entry.size !in 1..MAX_INDEX_BYTES || !indexes.add(indexPath)) invalidArchive()
                            val recordLimit = indexPath != "jpod_files/index.json" && indexPath != "shinmeikai8_files/index.json"
                            pipeline.runOnWriter(checkActive) { writer ->
                                writer.index(indexPath, AudioIndexInput(tar, recordLimit = recordLimit), checkActive)
                            }
                        } else if (jpMedia != null && entry.size in 1..MAX_CLIP_BYTES) {
                            val data = readExact(tar, entry.size.toInt(), checkActive)
                            pipeline.enqueueClip(jpMedia.first, jpMedia.second, data, Language.JAPANESE, checkActive)
                        } else if (!sawJapaneseLayout && entry.size in 1..MAX_CLIP_BYTES) {
                            val forvoPath = forvoArchivePath(norm) ?: continue
                            val data = readExact(tar, entry.size.toInt(), checkActive)
                            pipeline.enqueueClip("forvo", forvoPath, data, language, checkActive)
                        }
                    }
                    // Consume the remainder so decompressor validates its footer and trailing non-padding bytes.
                    val padding = ByteArray(8192)
                    while (true) {
                        val countRead = expanded.read(padding)
                        if (countRead < 0) break
                        if ((0 until countRead).any { padding[it] != 0.toByte() }) invalidArchive()
                    }
                    checkActive()
                    pipeline.finishAndJoin(withJapaneseIndexes = sawJapaneseLayout, checkActive = checkActive)
                } catch (t: Throwable) {
                    pipeline.abortAndJoin()
                    throw t
                }
            }
        } catch (e: IllegalArgumentException) {
            throw InvalidOfflineAudioException(e)
        } catch (e: IllegalStateException) {
            throw InvalidOfflineAudioException(e)
        }
    }

    private fun convertZip(input: InputStream, language: Language, target: File, checkActive: () -> Unit) {
        val archive = File(target.path + ".zip")
        try {
            FileOutputStream(archive).use { input.copyTo(it, 256 * 1024) }
            LocalAudioArchive(target).use { writer ->
                val japaneseLayout = readAudioZip(
                    archive = archive,
                    language = language,
                    checkActive = checkActive,
                    onIndex = { path, stream ->
                        val recordLimit = path != "jpod_files/index.json" && path != "shinmeikai8_files/index.json"
                        writer.index(path, AudioIndexInput(stream, recordLimit = recordLimit), checkActive)
                    },
                    onClip = { source, path, data ->
                        writer.clip(source, path, data, language)
                    },
                )
                checkActive()
                writer.finish(withJapaneseIndexes = japaneseLayout)
            }
        } catch (e: IllegalArgumentException) {
            throw InvalidOfflineAudioException(e)
        } catch (e: IllegalStateException) {
            throw InvalidOfflineAudioException(e)
        } finally {
            archive.delete()
        }
    }

    private fun isUstarMagic(header: ByteArray): Boolean {
        val u = header[257].toInt().toChar()
        val s = header[258].toInt().toChar()
        val t = header[259].toInt().toChar()
        val a = header[260].toInt().toChar()
        val r = header[261].toInt().toChar()
        val end = header[262].toInt()
        return u == 'u' && s == 's' && t == 't' && a == 'a' && r == 'r' && (end == 0 || end == ' '.code)
    }

    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4b, 3, 4)
    private val XZ_MAGIC = byteArrayOf(0xfd.toByte(), 0x37, 0x7a, 0x58, 0x5a, 0)
    private const val HEADER_PEEK_BYTES = 512
    private const val REPORT_BYTES = 2L * 1024 * 1024
    private const val MAX_INPUT_BYTES = 16L * 1024 * 1024 * 1024
    private const val MAX_EXPANDED_BYTES = 20L * 1024 * 1024 * 1024
    private const val MAX_INDEX_BYTES = 128L * 1024 * 1024
    private const val MAX_ENTRIES = 2_000_000
}

private const val MAX_CLIP_BYTES = 1_048_576L

private fun openXzInputStream(stream: InputStream): InputStream =
    NativeXzInputStream.openOrNull(stream) ?: XZInputStream(stream, 96 * 1024)

/** Reads exactly [size] bytes into a single pre-sized array, avoiding intermediate buffer copies. */
private fun readExact(input: InputStream, size: Int, checkActive: () -> Unit): ByteArray {
    val buffer = ByteArray(size)
    var offset = 0
    while (offset < size) {
        val count = input.read(buffer, offset, size - offset)
        if (count < 0) invalidArchive()
        offset += count
    }
    // Confirm the entry has no unexpected extra bytes.
    if (input.read() >= 0) invalidArchive()
    checkActive()
    return buffer
}

/**
 * Bounded 2-thread pipeline overlapping archive decompression with SQLite BLOB inserts.
 * The dedicated writer thread exclusively owns [LocalAudioArchive] (open, transaction, clip inserts, index parsing,
 * finish, and close) so Android's thread-local `SQLiteSession` never crosses threads.
 */
private class ClipWritePipeline(private val target: File) {
    private sealed interface Op {
        class Clip(val source: String, val path: String, val data: ByteArray, val language: Language) : Op
        class Run(val block: (LocalAudioArchive) -> Unit, val done: CountDownLatch) : Op
        class Finish(val withJapaneseIndexes: Boolean) : Op
        data object Abort : Op
    }

    private val lock = ReentrantLock()
    private val notEmpty = lock.newCondition()
    private val notFull = lock.newCondition()
    private val queue = ArrayDeque<Op>(MAX_ITEMS)
    private var queuedBytes = 0L
    private var closed = false
    private val error = AtomicReference<Throwable?>(null)
    @Volatile
    private var joined = false

    private val worker = Thread({
        try {
            LocalAudioArchive(target).use { writer ->
                while (true) {
                    val op = takeOp() ?: break
                    when (op) {
                        is Op.Clip -> writer.clip(op.source, op.path, op.data, op.language)
                        is Op.Run -> {
                            try {
                                op.block(writer)
                            } catch (t: Throwable) {
                                if (t !is InterruptedException) {
                                    error.compareAndSet(null, t)
                                }
                                throw t
                            } finally {
                                op.done.countDown()
                            }
                        }
                        is Op.Finish -> {
                            writer.finish(withJapaneseIndexes = op.withJapaneseIndexes)
                            break
                        }
                        Op.Abort -> break
                    }
                }
            }
        } catch (t: Throwable) {
            if (t !is InterruptedException) {
                error.compareAndSet(null, t)
            }
        } finally {
            lock.withLock {
                closed = true
                queue.clear()
                queuedBytes = 0L
                notFull.signalAll()
            }
        }
    }, "offline-audio-db").apply { start() }

    private fun takeOp(): Op? = lock.withLock {
        while (queue.isEmpty() && !closed) {
            notEmpty.await()
        }
        if (queue.isEmpty()) return null
        val op = queue.removeFirst()
        if (op is Op.Clip) queuedBytes -= op.data.size
        notFull.signalAll()
        op
    }

    fun enqueueClip(source: String, path: String, data: ByteArray, language: Language, checkActive: () -> Unit) {
        val op = Op.Clip(source, path, data, language)
        lock.withLock {
            while (!closed && (queue.size >= MAX_ITEMS || (queue.isNotEmpty() && queuedBytes + data.size > MAX_QUEUED_BYTES))) {
                checkActive()
                rethrowIfFailed()
                notFull.await(100, TimeUnit.MILLISECONDS)
            }
            rethrowIfFailed()
            if (closed) throw error.get() ?: IOException("Offline audio writer stopped")
            queue.addLast(op)
            queuedBytes += data.size
            notEmpty.signal()
        }
    }

    fun runOnWriter(checkActive: () -> Unit, block: (LocalAudioArchive) -> Unit) {
        val done = CountDownLatch(1)
        val op = Op.Run(block, done)
        lock.withLock {
            while (!closed && queue.size >= MAX_ITEMS) {
                checkActive()
                rethrowIfFailed()
                notFull.await(100, TimeUnit.MILLISECONDS)
            }
            rethrowIfFailed()
            if (closed) throw error.get() ?: IOException("Offline audio writer stopped")
            queue.addLast(op)
            notEmpty.signal()
        }
        while (!done.await(100, TimeUnit.MILLISECONDS)) {
            checkActive()
            rethrowIfFailed()
            if (!worker.isAlive) throw error.get() ?: IOException("Offline audio writer stopped")
        }
        rethrowIfFailed()
    }

    fun finishAndJoin(withJapaneseIndexes: Boolean, checkActive: () -> Unit) {
        if (joined) return
        lock.withLock {
            if (!closed) {
                queue.addLast(Op.Finish(withJapaneseIndexes))
                notEmpty.signal()
            }
        }
        while (worker.isAlive) {
            checkActive()
            worker.join(100)
        }
        joined = true
        rethrowIfFailed()
    }

    fun abortAndJoin() {
        if (joined) return
        joined = true
        lock.withLock {
            closed = true
            queue.clear()
            queuedBytes = 0L
            queue.addLast(Op.Abort)
            notEmpty.signalAll()
            notFull.signalAll()
        }
        worker.interrupt()
        worker.join()
    }

    private fun rethrowIfFailed() {
        error.get()?.let { throw it }
    }

    private companion object {
        const val MAX_ITEMS = 16
        const val MAX_QUEUED_BYTES = 4L * 1024 * 1024
    }
}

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
internal class LocalAudioArchive(file: File) : AutoCloseable {
    private val db = SQLiteDatabase.openDatabase(
        file.path,
        null,
        SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
    )
    private val insertClip: SQLiteStatement
    private val insertEntry: SQLiteStatement
    private val insertMediaInfo: SQLiteStatement
    private var clips = 0

    init {
        try {
            // Configure page size before creating any tables to reduce overflow pages for 5-25 KB audio clips.
            db.execSQL("PRAGMA page_size=16384")
            db.rawQuery("PRAGMA journal_mode=OFF", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous=OFF")
            db.execSQL("PRAGMA temp_store=MEMORY")
            db.execSQL("PRAGMA cache_size=-32768")
            db.rawQuery("PRAGMA locking_mode=EXCLUSIVE", null).use { it.moveToFirst() }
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
            insertMediaInfo = db.compileStatement("INSERT OR REPLACE INTO media_info VALUES (?, ?, ?, ?)")
        } catch (e: Exception) {
            db.close()
            throw e
        }
    }

    fun clip(source: String, path: String, bytes: ByteArray, language: Language = Language.JAPANESE) {
        if (offlineAudioExtension(bytes) == null) return
        insertClip.bindString(1, path)
        insertClip.bindString(2, source)
        insertClip.bindBlob(3, bytes)
        insertClip.executeInsert()
        clips++
        if (source == "forvo") {
            val speaker = path.substringBeforeLast('/', "").substringAfterLast('/')
            val term = Normalizer.normalize(path.substringAfterLast('/').substringBeforeLast('.'), Normalizer.Form.NFC)
            val lowered = term.lowercase(Locale.forLanguageTag(language.code))
            entry(term, null, source, speaker, null, path)
            if (lowered != term) entry(lowered, null, source, speaker, null, path)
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
                            insertMediaInfo.clearBindings()
                            insertMediaInfo.bindString(1, source)
                            insertMediaInfo.bindString(2, "media/$file")
                            reading?.let(::hiraganaKey)?.let { insertMediaInfo.bindString(3, it) }
                            val display = pitch?.takeIf { it != "?" }?.let {
                                reading?.let { kana -> "$kana [$it]" }
                            }
                            display?.let { insertMediaInfo.bindString(4, it) }
                            insertMediaInfo.executeInsert()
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
            insertMediaInfo.close()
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
