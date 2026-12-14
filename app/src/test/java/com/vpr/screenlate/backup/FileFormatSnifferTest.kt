package com.vpr.screenlate.backup

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Base64
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Test

class FileFormatSnifferTest {
    @Test
    fun `finds Screenlate's first entry and recognizes dictionary banks at the archive root`() {
        val manifest = """{"appVersion":"1.2","createdAt":0}"""
        assertThat(sniff(zip(BackupLayout.MANIFEST to manifest))).isEqualTo(DetectedFileKind.SCREENLATE_BACKUP)
        assertThat(sniff(zip("README" to "license", "term_bank_1.json" to "[]"))).isEqualTo(DetectedFileKind.DICTIONARY_ARCHIVE)
        assertThat(sniff(zip("nested/index.json" to "{}"))).isEqualTo(DetectedFileKind.UNKNOWN)
        assertThat(sniff(zip(BackupLayout.MANIFEST to """{"appVersion":"1.2"}"""))).isEqualTo(DetectedFileKind.UNKNOWN)
    }

    @Test
    fun `finds settings after BOM and collection headers before their rows`() {
        assertThat(sniff("\uFEFF  \n{\"options\":{\"version\":1,\"profiles\":[]}}".toByteArray()))
            .isEqualTo(DetectedFileKind.YOMITAN_SETTINGS)
        assertThat(sniff("""{"data":{"databaseName":"dict","rows":[""".toByteArray()))
            .isEqualTo(DetectedFileKind.YOMITAN_COLLECTION)
        assertThat(sniff("""{"options":{"profiles":"not an array"}}""".toByteArray()))
            .isEqualTo(DetectedFileKind.UNKNOWN)
    }

    @Test
    fun `fast fails on a collection over 16 MiB and keeps the settings stream at the start`() {
        val prefix = """{"formatName":"dexie","data":{"rows":[""".toByteArray()
        val large = java.io.SequenceInputStream(prefix.inputStream(), object : InputStream() {
            private var remaining = 20 * 1024 * 1024
            override fun read(): Int {
                if (remaining <= 0) return -1
                check(remaining-- >= 19 * 1024 * 1024) { "Read far beyond the collection header" }
                return ' '.code
            }
        }).buffered()
        assertThat(FileFormatSniffer.sniffSettingsHeader(large)).isEqualTo(DetectedFileKind.YOMITAN_COLLECTION)
        assertThat(large.read()).isEqualTo('{'.code)
    }

    @Test
    fun `finds a dictionary index after a stylesheet within the compressed scan budget`() {
        val archive = zip(
            "styles.css" to ".word { font-weight: bold; }\n".repeat(4_000),
            "index.json" to """{"title":"Test","revision":"1","format":3}""",
            "term_bank_1.json" to """[["word","word","","",0,["meaning"],0,""]]""",
        )
        assertThat(archive.size).isLessThan(512 * 1024)
        assertThat(sniff(archive)).isEqualTo(DetectedFileKind.DICTIONARY_ARCHIVE)
    }

    @Test
    fun `rejects empty or unsupported inputs and bounds ZIP entry scanning`() {
        assertThat(FileFormatSniffer.sniff { null }).isEqualTo(DetectedFileKind.UNKNOWN)
        assertThat(sniff(byteArrayOf())).isEqualTo(DetectedFileKind.UNKNOWN)
        assertThat(sniff("unrelated file".toByteArray())).isEqualTo(DetectedFileKind.UNKNOWN)
        val leading = List(8) { "file-$it" to "" }.toTypedArray()
        assertThat(sniff(zip(*leading, "index.json" to "{}"))).isEqualTo(DetectedFileKind.UNKNOWN)
    }

    @Test
    fun `does not scan beyond the compressed ZIP budget`() {
        val bytes = ByteArray(600 * 1024).also(Random(19)::nextBytes)
        val archive = zip("unrelated" to Base64.getEncoder().encodeToString(bytes), "index.json" to "{}")
        assertThat(archive.size).isGreaterThan(512 * 1024)
        assertThat(sniff(archive)).isEqualTo(DetectedFileKind.UNKNOWN)
    }

    private fun sniff(bytes: ByteArray) = FileFormatSniffer.sniff { bytes.inputStream() }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val result = ByteArrayOutputStream()
        ZipOutputStream(result).use { zip ->
            entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data.toByteArray())
                zip.closeEntry()
            }
        }
        return result.toByteArray()
    }
}
