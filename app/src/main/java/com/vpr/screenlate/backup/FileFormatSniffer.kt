package com.vpr.screenlate.backup

import android.content.Context
import android.net.Uri
import com.vpr.screenlate.dictionary.api.imports.YomitanExportHeader
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class DetectedFileKind {
    SCREENLATE_BACKUP,
    YOMITAN_SETTINGS,
    YOMITAN_COLLECTION,
    DICTIONARY_ARCHIVE,
    UNKNOWN,
}

/** Identifies only enough of an export to suggest the right importer. Importers still validate the full file. */
object FileFormatSniffer {
    private const val PREFIX_BYTES = 8 * 1024
    private const val JSON_BYTES = 256 * 1024
    private const val ZIP_BYTES = 512 * 1024
    private const val MANIFEST_BYTES = 64 * 1024
    private val dictionaryBank = Regex("(term|term_meta|kanji|kanji_meta|tag)_bank_[0-9]+\\.json")

    fun sniff(context: Context, uri: Uri): DetectedFileKind = sniff { context.contentResolver.openInputStream(uri) }

    fun sniff(openStream: () -> InputStream?): DetectedFileKind = try {
        openStream()?.let { BufferedInputStream(it, PREFIX_BYTES).use(::sniffBuffered) } ?: DetectedFileKind.UNKNOWN
    } catch (_: IOException) {
        DetectedFileKind.UNKNOWN
    } catch (_: SecurityException) {
        DetectedFileKind.UNKNOWN
    } catch (_: SerializationException) {
        DetectedFileKind.UNKNOWN
    } catch (_: IllegalArgumentException) {
        DetectedFileKind.UNKNOWN
    }

    /** Leaves [input] positioned at the start, so a valid settings export can be parsed without reopening it. */
    internal fun sniffSettingsHeader(input: BufferedInputStream): DetectedFileKind {
        input.mark(JSON_BYTES)
        return try {
            val prefix = prefix(input, JSON_BYTES)
            if (isZip(prefix)) DetectedFileKind.DICTIONARY_ARCHIVE
            else readJson(input, prefix)
        } catch (_: IOException) {
            DetectedFileKind.UNKNOWN
        } finally {
            input.reset()
        }
    }

    private fun sniffBuffered(input: BufferedInputStream): DetectedFileKind {
        val prefix = prefix(input, 4)
        return if (isZip(prefix)) {
            ZipInputStream(BoundedInputStream(input, ZIP_BYTES)).use(::readZip)
        } else {
            readJson(input, prefix)
        }
    }

    private fun prefix(input: BufferedInputStream, markLimit: Int): ByteArray {
        input.mark(markLimit)
        val bytes = input.readPrefix(4)
        input.reset()
        return bytes
    }

    private fun isZip(prefix: ByteArray): Boolean = prefix.size == 4 &&
        prefix[0] == 0x50.toByte() && prefix[1] == 0x4b.toByte() &&
        (prefix[2] == 3.toByte() && prefix[3] == 4.toByte() || prefix[2] == 5.toByte() && prefix[3] == 6.toByte())

    private fun readJson(input: InputStream, prefix: ByteArray): DetectedFileKind {
        val bomLength = if (prefix.size >= 3 && prefix[0] == 0xef.toByte() &&
            prefix[1] == 0xbb.toByte() && prefix[2] == 0xbf.toByte()) 3 else 0
        if (bomLength > 0) input.readPrefix(bomLength)
        val header = YomitanExportHeader.read(BoundedInputStream(input, JSON_BYTES - bomLength))
        return when (header) {
            YomitanExportHeader.SETTINGS -> DetectedFileKind.YOMITAN_SETTINGS
            YomitanExportHeader.DICTIONARY_COLLECTION -> DetectedFileKind.YOMITAN_COLLECTION
            null -> DetectedFileKind.UNKNOWN
        }
    }

    private fun readZip(zip: ZipInputStream): DetectedFileKind {
        var skipBudget = MANIFEST_BYTES
        val scratch = ByteArray(PREFIX_BYTES)
        repeat(8) { index ->
            val entry = zip.nextEntry ?: return DetectedFileKind.UNKNOWN
            if (index == 0 && entry.name == BackupLayout.MANIFEST) {
                val bytes = zip.readPrefix(MANIFEST_BYTES + 1)
                if (bytes.size > MANIFEST_BYTES) return DetectedFileKind.UNKNOWN
                val manifest = Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject ?: return DetectedFileKind.UNKNOWN
                return if ((manifest["appVersion"] as? JsonPrimitive)?.isString == true &&
                    manifest.containsKey("createdAt")) DetectedFileKind.SCREENLATE_BACKUP else DetectedFileKind.UNKNOWN
            }
            if (!entry.isDirectory && (entry.name == "index.json" || dictionaryBank.matches(entry.name))) {
                return DetectedFileKind.DICTIONARY_ARCHIVE
            }
            // nextEntry automatically drains the previous entry. Bound inflated data as well as compressed input.
            while (true) {
                val read = zip.read(scratch, 0, minOf(scratch.size, skipBudget + 1))
                if (read < 0) break
                skipBudget -= read
                if (skipBudget < 0) return DetectedFileKind.UNKNOWN
            }
        }
        return DetectedFileKind.UNKNOWN
    }

    private fun InputStream.readPrefix(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = read(bytes, offset, count - offset)
            if (read <= 0) break
            offset += read
        }
        return bytes.copyOf(offset)
    }

    private class BoundedInputStream(input: InputStream, private var remaining: Int) : FilterInputStream(input) {
        override fun read(): Int {
            if (remaining == 0) return -1
            return super.read().also { if (it >= 0) remaining-- }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (remaining == 0) return -1
            return super.read(buffer, offset, minOf(length, remaining)).also { if (it > 0) remaining -= it }
        }
    }
}
