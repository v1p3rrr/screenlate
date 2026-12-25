package com.vpr.screenlate.core.anki.audio

import com.vpr.screenlate.core.common.Language
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipException

/** Reads ZIP metadata and audio by offset with a single reused [Inflater], supporting both Forvo and Japanese Local Audio layouts. */
internal fun readAudioZip(
    archive: File,
    language: Language,
    checkActive: () -> Unit,
    onIndex: (String, InputStream) -> Unit,
    onClip: (source: String, path: String, data: ByteArray) -> Unit,
): Boolean = RandomAccessFile(archive, "r").use { file ->
    val directory = zipDirectory(file)
    val end = directory.offset + directory.size

    // Pass 1: lightweight central-directory metadata scan (zero decompression) to classify layout & reject non-audio ZIPs.
    var sawJapaneseLayout = false
    var sawRootIndexJson = false
    var sawYomitanBank = false
    var scanEntry = directory.offset
    repeat(directory.count.toInt()) {
        checkActive()
        if (scanEntry > end - 46) invalidArchive()
        val entry = file.readLittleEndian(scanEntry, 46)
        if (entry.getInt(0) != 0x02014b50 || entry.unsignedShort(34) != 0) invalidArchive()
        val nameLength = entry.unsignedShort(28)
        val extraLength = entry.unsignedShort(30)
        val commentLength = entry.unsignedShort(32)
        scanEntry += 46L + nameLength + extraLength + commentLength
        if (scanEntry > end) invalidArchive()
        val nameBytes = ByteArray(nameLength).also(file::readFully)
        val rawName = nameBytes.decodeToString(throwOnInvalidSequence = true)
        val norm = rawName.replace('\\', '/').removePrefix("./")
        if (isNonAudioMarker(norm)) invalidArchive()
        if (norm == "index.json") sawRootIndexJson = true
        if (isYomitanBankFile(norm)) sawYomitanBank = true
        val jpPath = japaneseArchivePath(norm)
        if (jpPath != null && (jpPath in LocalAudioArchive.indexPaths || LocalAudioArchive.media(jpPath) != null)) {
            sawJapaneseLayout = true
        }
    }
    if (scanEntry != end) {
        if (scanEntry > end - 6) invalidArchive()
        val signature = file.readLittleEndian(scanEntry, 6)
        if (signature.getInt(0) != 0x05054b50 || scanEntry + 6 + signature.unsignedShort(4) != end) invalidArchive()
    }
    if (sawRootIndexJson && sawYomitanBank) invalidArchive()
    if (sawJapaneseLayout && language != Language.JAPANESE) throw OfflineAudioLanguageException()

    // Pass 2: decompress only matching entries, reusing a single Inflater instance.
    val inflater = Inflater(true)
    try {
        val seenIndexes = mutableSetOf<String>()
        var nextEntry = directory.offset
        var expanded = 0L
        repeat(directory.count.toInt()) {
            checkActive()
            val entry = file.readLittleEndian(nextEntry, 46)
            val nameLength = entry.unsignedShort(28)
            val extraLength = entry.unsignedShort(30)
            val commentLength = entry.unsignedShort(32)
            nextEntry += 46L + nameLength + extraLength + commentLength
            val name = ByteArray(nameLength).also(file::readFully)
            val extra = ByteBuffer.allocate(extraLength).order(ByteOrder.LITTLE_ENDIAN).also { file.readFully(it.array()) }
            val payload = entry.payload(extra)
            if (payload.offset !in 0..directory.offset - 30) invalidArchive()
            val norm = name.decodeToString(throwOnInvalidSequence = true).replace('\\', '/').removePrefix("./")

            val jpPath = if (sawJapaneseLayout) japaneseArchivePath(norm) else null
            val isJpIndex = jpPath != null && jpPath in LocalAudioArchive.indexPaths
            val jpMedia = if (jpPath != null && !isJpIndex) LocalAudioArchive.media(jpPath) else null
            val forvoPath = if (!sawJapaneseLayout) forvoArchivePath(norm) else null
            if (!isJpIndex && jpMedia == null && forvoPath == null) return@repeat

            if (!isJpIndex) {
                if (payload.size !in 1..MAX_CLIP_BYTES) return@repeat
                if (payload.compressed !in 1..MAX_CLIP_BYTES + 65_536) invalidArchive()
            } else {
                if (payload.size !in 1..MAX_INDEX_BYTES || payload.compressed !in 1..MAX_INDEX_BYTES + 65_536) invalidArchive()
            }
            expanded += payload.size
            if (expanded > MAX_EXPANDED_BYTES) invalidArchive()

            val local = file.readLittleEndian(payload.offset, 30)
            val flags = entry.unsignedShort(8)
            val method = entry.unsignedShort(10)
            if (local.getInt(0) != 0x04034b50 || local.unsignedShort(6) != flags || flags and 1 != 0 ||
                local.unsignedShort(8) != method || local.unsignedShort(26) != nameLength
            ) invalidArchive()
            val dataOffset = payload.offset + 30L + nameLength + local.unsignedShort(28)
            if (dataOffset > directory.offset - payload.compressed) invalidArchive()
            if (!ByteArray(nameLength).also(file::readFully).contentEquals(name)) invalidArchive()
            file.seek(dataOffset)

            if (isJpIndex) {
                val indexPath = requireNotNull(jpPath)
                if (!seenIndexes.add(indexPath)) invalidArchive()
                val slice = BoundedFileInputStream(file, payload.compressed)
                val rawStream: InputStream = when (method) {
                    0 -> slice
                    8 -> {
                        inflater.reset()
                        InflaterInputStream(slice, inflater, 64 * 1024)
                    }
                    else -> invalidArchive()
                }
                val verifying = VerifyingEntryInputStream(rawStream, payload.size, entry.unsignedInt(16))
                try {
                    onIndex(indexPath, verifying)
                    verifying.drainAndVerify(checkActive)
                } catch (e: ZipException) {
                    throw InvalidOfflineAudioException(e)
                } catch (e: EOFException) {
                    throw InvalidOfflineAudioException(e)
                }
                if (method == 8 && (!inflater.finished() || inflater.remaining != 0 || slice.remaining != 0L)) {
                    invalidArchive()
                }
            } else {
                val compressed = ByteArray(payload.compressed.toInt()).also(file::readFully)
                val data = when (method) {
                    0 -> compressed
                    8 -> inflate(inflater, compressed, payload.size.toInt())
                    else -> invalidArchive()
                }
                if (data.size.toLong() != payload.size || CRC32().apply { update(data) }.value != entry.unsignedInt(16)) invalidArchive()
                when {
                    jpMedia != null -> onClip(jpMedia.first, jpMedia.second, data)
                    forvoPath != null -> onClip("forvo", forvoPath, data)
                }
            }
        }
    } finally {
        inflater.end()
    }
    sawJapaneseLayout
}

private data class EntryPayload(val size: Long, val compressed: Long, val offset: Long)

private fun ByteBuffer.payload(extra: ByteBuffer): EntryPayload {
    val size = unsignedInt(24)
    val compressed = unsignedInt(20)
    val offset = unsignedInt(42)
    if (size != 0xffffffffL && compressed != 0xffffffffL && offset != 0xffffffffL) {
        return EntryPayload(size, compressed, offset)
    }
    while (extra.remaining() >= 4) {
        val tag = extra.short.toInt() and 0xffff
        val length = extra.short.toInt() and 0xffff
        if (length > extra.remaining()) invalidArchive()
        if (tag == 1) {
            extra.limit(extra.position() + length)
            fun value(original: Long): Long {
                if (original != 0xffffffffL) return original
                if (extra.remaining() < 8) invalidArchive()
                return extra.long
            }
            return EntryPayload(value(size), value(compressed), value(offset))
        }
        extra.position(extra.position() + length)
    }
    invalidArchive()
}

private fun inflate(inflater: Inflater, compressed: ByteArray, expected: Int): ByteArray {
    inflater.reset()
    try {
        inflater.setInput(compressed)
        val data = ByteArray(expected)
        var written = 0
        while (written < data.size) {
            val count = inflater.inflate(data, written, data.size - written)
            if (count == 0) invalidArchive()
            written += count
        }
        if (!inflater.finished() && inflater.inflate(ByteArray(1)) != 0) invalidArchive()
        if (!inflater.finished() || inflater.remaining != 0) invalidArchive()
        return data
    } catch (e: DataFormatException) {
        throw InvalidOfflineAudioException(e)
    }
}

/** Reads the end records without allocating or indexing the whole central directory. */
private fun zipDirectory(file: RandomAccessFile): ZipDirectory {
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
        if (count != countOnDisk || count !in 1..MAX_ENTRIES ||
            offset !in 0..boundary || size !in (46 * count)..(boundary - offset)
        ) invalidArchive()
    }
    return directory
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

internal fun isNonAudioMarker(normalizedPath: String): Boolean =
    normalizedPath == "AndroidManifest.xml" || normalizedPath == "manifest.json"

internal fun isYomitanBankFile(normalizedPath: String): Boolean {
    if ('/' in normalizedPath) return false
    return normalizedPath.endsWith(".json") && (
        normalizedPath.startsWith("term_bank_") ||
            normalizedPath.startsWith("kanji_bank_") ||
            normalizedPath.startsWith("tag_bank_") ||
            normalizedPath.startsWith("term_meta_bank_") ||
            normalizedPath.startsWith("kanji_meta_bank_")
        )
}

/** Extracts the Japanese Local Audio relative path (allowing optional `./`, `user_files/`, or one wrapper folder). */
internal fun japaneseArchivePath(normalizedPath: String): String? {
    if (normalizedPath.length > 512) return null
    val parts = normalizedPath.split('/')
    if (parts.any { it == ".." || it.isEmpty() }) return null
    val stripped = when {
        parts.first() == "user_files" && parts.size > 1 -> parts.drop(1)
        parts.size > 2 && parts[1] == "user_files" -> parts.drop(2)
        parts.first() in JAPANESE_ROOTS -> parts
        parts.size > 1 && parts[1] in JAPANESE_ROOTS -> parts.drop(1)
        else -> return null
    }
    return stripped.joinToString("/")
}

internal fun forvoArchivePath(name: String): String? {
    val path = name.replace('\\', '/').removePrefix("./")
    if (path.length > 512) return null
    val parts = path.split('/')
    if (parts.size < 2 || parts.any { it.isEmpty() || it.startsWith('.') || it == "__MACOSX" }) return null
    val extension = parts.last().substringAfterLast('.', "").lowercase()
    if (extension !in FORVO_EXTENSIONS) return null
    return parts.joinToString("/")
}

private fun ByteBuffer.unsignedInt(offset: Int): Long = getInt(offset).toLong() and 0xffffffffL

private fun invalidArchive(): Nothing = throw InvalidOfflineAudioException()

/** Reads at most [remaining] bytes from the current position of [file] without closing [file]. */
private class BoundedFileInputStream(
    private val file: RandomAccessFile,
    length: Long,
) : InputStream() {
    var remaining: Long = length
        private set

    override fun read(): Int {
        if (remaining <= 0L) return -1
        val b = file.read()
        if (b >= 0) remaining--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0L) return -1
        val toRead = minOf(len.toLong(), remaining).toInt()
        val count = file.read(b, off, toRead)
        if (count > 0) remaining -= count
        return count
    }
}

/** Verifies exact uncompressed size and CRC-32 while streaming a ZIP entry without buffering it on heap. */
private class VerifyingEntryInputStream(
    private val delegate: InputStream,
    private val expectedSize: Long,
    private val expectedCrc: Long,
) : InputStream() {
    private val crc = CRC32()
    private var readBytes = 0L

    override fun read(): Int {
        val b = delegate.read()
        if (b >= 0) {
            readBytes++
            if (readBytes > expectedSize) invalidArchive()
            crc.update(b)
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = delegate.read(b, off, len)
        if (count > 0) {
            readBytes += count
            if (readBytes > expectedSize) invalidArchive()
            crc.update(b, off, count)
        }
        return count
    }

    fun drainAndVerify(checkActive: () -> Unit) {
        val scratch = ByteArray(8192)
        while (read(scratch) >= 0) {
            checkActive()
        }
        if (readBytes != expectedSize || crc.value != expectedCrc) invalidArchive()
    }
}

private val JAPANESE_ROOTS = setOf("forvo_files", "jpod_files", "shinmeikai8_files", "nhk16_files", "jmdict_forms.json")
private val FORVO_EXTENSIONS = setOf("opus", "ogg", "oga", "mp3", "wav", "flac", "m4a")
private const val MAX_CLIP_BYTES = 1_048_576L
private const val MAX_INDEX_BYTES = 128L * 1024 * 1024
private const val MAX_EXPANDED_BYTES = 20L * 1024 * 1024 * 1024
private const val MAX_ENTRIES = 2_000_000L
