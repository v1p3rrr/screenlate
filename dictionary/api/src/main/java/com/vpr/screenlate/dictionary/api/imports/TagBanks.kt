package com.vpr.screenlate.dictionary.api.imports

import com.vpr.screenlate.dictionary.api.DictionaryImportException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Tag descriptions (Yomitan's `notes`, such as "noun (common) (futsuumeishi)" for `n`) from the `tag_bank_*.json`
 * files of an archive. The engine keeps only tag names, so the descriptions are saved next to the dictionary and the
 * popup shows them when a tag is tapped.
 */
object TagBanks {

    /** Tag name to description; tags without a description are left out. */
    fun read(archive: File): Map<String, String> = ZipFile(archive).use { zip ->
        val notes = mutableMapOf<String, String>()
        zip.entries().asSequence()
            .filter { isTagBank(it.name) }
            .sortedBy { it.name }
            .forEach { entry ->
                if (entry.size > MAX_TAG_BANK_BYTES) throw DictionaryImportException("tag bank exceeds size limit")
                zip.getInputStream(entry).use { parse(it, notes) }
            }
        notes
    }

    /** As [read], for an archive that can only be streamed (an APK asset). */
    fun read(zip: ZipInputStream): Map<String, String> {
        val notes = mutableMapOf<String, String>()
        generateSequence { zip.nextEntry }.filter { isTagBank(it.name) }.forEach { entry ->
            if (entry.size > MAX_TAG_BANK_BYTES) throw DictionaryImportException("tag bank exceeds size limit")
            parse(zip, notes)
        }
        return notes
    }

    internal fun parse(input: InputStream, into: MutableMap<String, String>) {
        val bytes = readBounded(input, MAX_TAG_BANK_BYTES)
        val rows = runCatching { Json.parseToJsonElement(bytes.decodeToString()) }.getOrNull() as? JsonArray
            ?: return
        for (row in rows) {
            val fields = row as? JsonArray ?: continue
            val name = (fields.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: continue
            val notes = (fields.getOrNull(3) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (name.isNotEmpty() && notes.isNotEmpty()) into[name] = notes
        }
    }

    private fun readBounded(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw DictionaryImportException("tag bank exceeds size limit")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun isTagBank(path: String): Boolean = BANK.matches(path.substringAfterLast('/'))

    private val BANK = Regex("""tag_bank_\d+\.json""")
    internal const val MAX_TAG_BANK_BYTES = 16 * 1024 * 1024
}
