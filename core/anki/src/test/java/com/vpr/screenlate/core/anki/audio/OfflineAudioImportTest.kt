package com.vpr.screenlate.core.anki.audio

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import org.junit.Test

class OfflineAudioImportTest {
    @Test
    fun `detectContainer recognizes tar xz, tar gz, tar bz2, plain tar, zip, sqlite and rejects images`() {
        val xz = byteArrayOf(0xfd.toByte(), 0x37, 0x7a, 0x58, 0x5a, 0x00, 0x01)
        val gz = byteArrayOf(0x1f, 0x8b.toByte(), 0x08, 0x00)
        val bz2 = "BZh91AY&SY".toByteArray()
        val zip = byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0x14, 0x00)
        val sqlite = "SQLite format 3\u0000extra".toByteArray()
        val tar = ByteArray(512).also { buf ->
            "ustar\u0000".toByteArray().copyInto(buf, destinationOffset = 257)
        }
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte())
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        val text = "hello world".toByteArray()

        assertThat(OfflineAudioImport.detectContainer(xz, xz.size)).isEqualTo(OfflineAudioImport.Container.TAR_XZ)
        assertThat(OfflineAudioImport.detectContainer(gz, gz.size)).isEqualTo(OfflineAudioImport.Container.TAR_GZ)
        assertThat(OfflineAudioImport.detectContainer(bz2, bz2.size)).isEqualTo(OfflineAudioImport.Container.TAR_BZ2)
        assertThat(OfflineAudioImport.detectContainer(zip, zip.size)).isEqualTo(OfflineAudioImport.Container.ZIP)
        assertThat(OfflineAudioImport.detectContainer(sqlite, sqlite.size)).isEqualTo(OfflineAudioImport.Container.SQLITE)
        assertThat(OfflineAudioImport.detectContainer(tar, tar.size)).isEqualTo(OfflineAudioImport.Container.TAR)

        assertThat(OfflineAudioImport.detectContainer(jpeg, jpeg.size)).isNull()
        assertThat(OfflineAudioImport.detectContainer(png, png.size)).isNull()
        assertThat(OfflineAudioImport.detectContainer(text, text.size)).isNull()
        assertThat(OfflineAudioImport.isSupportedHeader(ByteArrayInputStream(jpeg))).isFalse()
        assertThat(OfflineAudioImport.isSupportedHeader(ByteArrayInputStream(gz))).isTrue()
        assertThat(OfflineAudioImport.isSupportedHeader(ByteArrayInputStream(tar))).isTrue()
    }

    @Test
    fun `japaneseArchivePath normalizes user_files and single wrapper folders`() {
        assertThat(japaneseArchivePath("user_files/nhk16_files/entries.json")).isEqualTo("nhk16_files/entries.json")
        assertThat(japaneseArchivePath("local-audio/user_files/jpod_files/media/a.opus")).isEqualTo("jpod_files/media/a.opus")
        assertThat(japaneseArchivePath("local-audio/shinmeikai8_files/index.json")).isEqualTo("shinmeikai8_files/index.json")
        assertThat(japaneseArchivePath("jmdict_forms.json")).isEqualTo("jmdict_forms.json")
        assertThat(japaneseArchivePath("speaker/hello.opus")).isNull()
        assertThat(japaneseArchivePath("../nhk16_files/entries.json")).isNull()
    }

    @Test
    fun `non-audio archive markers reject APKs, backups, and Yomitan dictionaries`() {
        assertThat(isNonAudioMarker("AndroidManifest.xml")).isTrue()
        assertThat(isNonAudioMarker("manifest.json")).isTrue()
        assertThat(isNonAudioMarker("speaker/word.mp3")).isFalse()

        assertThat(isYomitanBankFile("term_bank_1.json")).isTrue()
        assertThat(isYomitanBankFile("kanji_bank_1.json")).isTrue()
        assertThat(isYomitanBankFile("tag_bank_1.json")).isTrue()
        assertThat(isYomitanBankFile("sub/term_bank_1.json")).isFalse()
        assertThat(isYomitanBankFile("nhk16_files/entries.json")).isFalse()
    }
}
