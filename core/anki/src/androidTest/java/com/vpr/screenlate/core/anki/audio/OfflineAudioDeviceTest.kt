package com.vpr.screenlate.core.anki.audio

import android.database.sqlite.SQLiteDatabase
import android.media.MediaExtractor
import android.media.MediaPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vpr.screenlate.core.anki.AnkiAvailability
import com.vpr.screenlate.core.anki.AnkiDroid
import com.vpr.screenlate.core.common.Language
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

@RunWith(AndroidJUnit4::class)
class OfflineAudioDeviceTest {
    @Test
    fun archiveMakesPlayableClipsAndKeepsTheirSourcesAndReadings() = runBlocking {
        inTestDirectory { root ->
            val input = File(root, "origin.tar.xz")
            makeArchive(input)
            val registry = OfflineAudioCollections(File(root, "installed"), File(root, "cache"))
            registry.install("Test pack", Language.JAPANESE, null, UUID.randomUUID()) { target ->
                input.inputStream().use { OfflineAudioImport.write(it, input.length(), Language.JAPANESE, target) { _, _ -> } }
            }
            assertTrue(input.delete())
            val source = AudioSource(AudioSourceType.OFFLINE_COLLECTION)
            val matches = registry.matches(0, source, "読む", "よむ", Language.JAPANESE)
            assertEquals(2, matches.size)
            assertTrue(matches[0].name.startsWith("Shinmeikai"))
            assertTrue(matches[1].name.contains("Forvo"))
            val clip = requireNotNull(registry.materialize(requireNotNull(matches.first().offline)))
            assertEquals("wav", clip.extension)
            val media = MediaExtractor()
            try {
                media.setDataSource(clip.file.path)
                assertEquals(1, media.trackCount)
            } finally {
                media.release()
            }
            assertEquals(1, registry.matches(0, source, "読む", "よま", Language.JAPANESE).size)
            assertTrue(registry.matches(0, source, "読む", "よむ", Language.ENGLISH).isEmpty())
            assertTrue(registry.matches(0, source, "absent", "", Language.JAPANESE).isEmpty())
        }
    }

    @Test
    fun invalidOrCancelledReplacementKeepsPriorCopyAfterRestart() = runBlocking {
        inTestDirectory { root ->
            val directory = File(root, "installed")
            val cache = File(root, "cache")
            val source = AudioSource(AudioSourceType.OFFLINE_COLLECTION)
            val registry = OfflineAudioCollections(directory, cache)
            val db = File(root, "android.db")
            makeDatabase(db)
            val operation = UUID.randomUUID()
            registry.install("Original", Language.ENGLISH, null, operation) { db.copyTo(it) }
            registry.install("Retry", Language.ENGLISH, null, operation) { error("Already committed") }
            val pack = registry.installed.value.single().collection
            val original = registry.matches(0, source, "read", "reed", Language.ENGLISH).single()
            assertNotNull(registry.materialize(requireNotNull(original.offline)))
            val invalid = runCatching {
                registry.install("Damaged", Language.ENGLISH, pack.id, UUID.randomUUID()) { it.writeText("invalid") }
            }
            assertTrue(invalid.exceptionOrNull() is IOException)
            val corrupt = File(root, "bad-audio.db")
            makeDatabase(corrupt, "RIFF\u0004\u0000\u0000\u0000WAVE".toByteArray())
            val unusableMedia = runCatching {
                registry.install("Only corrupt clips", Language.ENGLISH, pack.id, UUID.randomUUID()) { corrupt.copyTo(it) }
            }
            assertTrue(unusableMedia.exceptionOrNull() is InvalidOfflineAudioException)
            val cancelled = runCatching {
                registry.install("Cancelled", Language.ENGLISH, pack.id, UUID.randomUUID()) {
                    db.copyTo(it)
                    throw CancellationException()
                }
            }
            assertTrue(cancelled.exceptionOrNull() is CancellationException)
            val reopened = OfflineAudioCollections(directory, cache)
            reopened.refresh()
            assertEquals("Original", reopened.installed.value.single().collection.name)
            assertEquals(1, reopened.matches(0, source, "read", "reed", Language.ENGLISH).size)
            assertTrue(File(directory, "${pack.generation}.db").delete())
            reopened.refresh()
            assertFalse(reopened.installed.value.single().available)
            assertTrue(reopened.matches(0, source, "read", "reed", Language.ENGLISH).isEmpty())
        }
    }

    @Test
    fun rejectsExcessiveGnuHeadersBeforeParsingTheNextEntry() = runBlocking {
        inTestDirectory { root ->
            val file = File(root, "metadata.tar.xz")
            XZOutputStream(file.outputStream(), LZMA2Options()).use { xz ->
                TarArchiveOutputStream(xz).use { tar ->
                    repeat(48) {
                        val header = TarArchiveEntry("././@LongLink", TarConstants.LF_GNUTYPE_LONGNAME)
                        header.size = 2
                        tar.putArchiveEntry(header)
                        tar.write(byteArrayOf('x'.code.toByte(), 0))
                        tar.closeArchiveEntry()
                    }
                }
            }
            val failure = runCatching {
                file.inputStream().use {
                    OfflineAudioImport.write(it, file.length(), Language.JAPANESE, File(root, "result.db")) { _, _ -> }
                }
            }
            assertTrue(failure.exceptionOrNull() is InvalidOfflineAudioException)
        }
    }

    @Test
    fun languageZipKeepsSpeakersAndRejectsAnIncompleteReplacement() = runBlocking {
        inTestDirectory { root ->
            val file = File(root, "ko.zip")
            val word = "\uae40\uce58\ud1b5"
            val decomposed = Normalizer.normalize(word, Normalizer.Form.NFD)
            ZipOutputStream(file.outputStream()).use { zip ->
                for (path in listOf("ko/voice-one/$decomposed.wav", "ko/voice-two/$word.wav")) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(wave())
                    zip.closeEntry()
                }
            }
            val supplied = InstrumentationRegistry.getArguments().getString("forvoDescriptorZip")
            val plainZip = supplied?.let { File(it).readBytes() } ?: file.readBytes()
            file.writeBytes(asZip64(plainZip))
            val registry = OfflineAudioCollections(File(root, "installed"), File(root, "cache"))
            registry.install("Forvo", Language.KOREAN, null, UUID.randomUUID()) { target ->
                file.inputStream().use { OfflineAudioImport.write(it, file.length(), Language.KOREAN, target) { _, _ -> } }
            }
            val source = AudioSource(AudioSourceType.OFFLINE_COLLECTION)
            val candidates = registry.matches(0, source, word, "", Language.KOREAN)
            assertEquals(2, candidates.size)
            assertTrue(candidates.any { "voice-one" in it.name })
            assertTrue(candidates.any { "voice-two" in it.name })
            assertNotNull(registry.materialize(requireNotNull(candidates[1].offline)))
            assertTrue(registry.matches(0, source, word, "", Language.JAPANESE).isEmpty())
            val before = registry.installed.value.single().collection
            val abbreviated = plainZip.copyOf(plainZip.size - 22)
            val badCentral = plainZip.copyOf()
            val directory = ByteBuffer.wrap(badCentral).order(ByteOrder.LITTLE_ENDIAN)
            val first = directory.getInt(badCentral.size - 6)
            val second = first + 46 + directory.getShort(first + 28) +
                directory.getShort(first + 30) + directory.getShort(first + 32)
            directory.putInt(second, 0)
            for (broken in listOf(abbreviated, badCentral)) {
                val failure = runCatching {
                    registry.install("Broken ZIP", Language.KOREAN, before.id, UUID.randomUUID()) { target ->
                        broken.inputStream().use {
                            OfflineAudioImport.write(it, broken.size.toLong(), Language.KOREAN, target) { _, _ -> }
                        }
                    }
                }
                assertTrue(failure.exceptionOrNull() is IOException)
                assertEquals(before, registry.installed.value.single().collection)
            }
        }
    }

    @Test
    fun productionArchive() = runBlocking {
        val path = InstrumentationRegistry.getArguments().getString("offlineAudioArchive")
        assumeTrue("Full archive is a local acceptance input", path != null)
        inTestDirectory { root ->
            val input = File(requireNotNull(path))
            val registry = OfflineAudioCollections(File(root, "installed"), File(root, "cache"))
            val beginning = System.nanoTime()
            registry.install("Production pack", Language.JAPANESE, null, UUID.randomUUID()) { target ->
                input.inputStream().use { OfflineAudioImport.write(it, input.length(), Language.JAPANESE, target) { _, _ -> } }
            }
            val source = AudioSource(AudioSourceType.OFFLINE_COLLECTION)
            val imported = registry.installed.value.single().collection
            val importedMs = (System.nanoTime() - beginning) / 1_000_000
            val first = System.nanoTime()
            val found = registry.matches(0, source, "読む", "よむ", Language.JAPANESE)
            val coldMs = (System.nanoTime() - first) / 1_000_000
            val warm = System.nanoTime()
            registry.matches(0, source, "読む", "よむ", Language.JAPANESE)
            val warmMs = (System.nanoTime() - warm) / 1_000_000
            assertTrue(found.size >= 3)
            assertTrue(found.any { it.name.startsWith("JapanesePod101") })
            assertTrue(found.any { it.name.startsWith("NHK") })
            assertTrue(found.any { it.name.startsWith("Shinmeikai") })
            val clip = requireNotNull(registry.materialize(requireNotNull(found.first().offline)))
            val media = MediaExtractor()
            try {
                media.setDataSource(clip.file.path)
                assertTrue(media.trackCount > 0)
            } finally {
                media.release()
            }
            println("Offline audio: ${imported.bytes} bytes, import ${importedMs} ms, lookup ${coldMs}/${warmMs} ms")
        }
    }

    @Test
    fun independentAndroidExportPlaysAndCanBeCopiedToAnkiDroid() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val path = args.getString("offlineAudioDatabase")
        assumeTrue("Independent Android export is a local acceptance input", path != null)
        inTestDirectory { root ->
            val input = File(requireNotNull(path))
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val cache = File(context.cacheDir, "audio/local/test-${UUID.randomUUID()}")
            try {
                val registry = OfflineAudioCollections(File(root, "installed"), cache)
                registry.install("Upstream export", Language.JAPANESE, null, UUID.randomUUID()) { target ->
                    input.inputStream().use { OfflineAudioImport.write(it, input.length(), Language.JAPANESE, target) { _, _ -> } }
                }
                val source = AudioSource(AudioSourceType.OFFLINE_COLLECTION)
                val candidates = registry.matches(0, source, "\u8aad\u3080", "\u3088\u3080", Language.JAPANESE)
                assertTrue(candidates.size > 1)
                val clip = requireNotNull(registry.materialize(requireNotNull(candidates[1].offline)))
                val player = MediaPlayer()
                try {
                    player.setDataSource(clip.file.path)
                    player.prepare()
                    assertTrue(player.duration > 0)
                    player.start()
                } finally {
                    player.release()
                }
                if (args.getString("ankiLocalOnly") == "true") {
                    val anki = AnkiDroid(context)
                    assertEquals(AnkiAvailability.READY, anki.availability())
                    assertTrue("The local AnkiDroid collection is accessible", anki.models().isNotEmpty())
                    val markup = requireNotNull(anki.addMedia(clip.file, "screenlate_offline_audio_test", AnkiDroid.MediaKind.AUDIO))
                    assertTrue(markup.startsWith("[sound:"))
                    val deck = anki.decks().firstOrNull { "test" in it.name.lowercase() } ?: anki.decks().first()
                    val model = anki.models().first { anki.fields(it.id).size >= 2 }
                    val fields = List(anki.fields(model.id).size) {
                        when (it) {
                            0 -> "Screenlate offline audio acceptance ${System.currentTimeMillis()}"
                            1 -> markup
                            else -> ""
                        }
                    }
                    assertNotNull(anki.addNote(model.id, deck.id, fields, setOf("screenlate-offline-audio-test")))
                }
            } finally {
                cache.deleteRecursively()
            }
        }
    }

    private suspend fun inTestDirectory(block: suspend (File) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "offline-audio-test-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun asZip64(archive: ByteArray): ByteArray {
        val end = archive.size - 22
        val old = ByteBuffer.wrap(archive, end, 22).slice().order(ByteOrder.LITTLE_ENDIAN)
        val count = old.getShort(10).toLong() and 0xffffL
        val directorySize = old.getInt(12).toLong() and 0xffffffffL
        val directoryOffset = old.getInt(16).toLong() and 0xffffffffL
        val records = ByteBuffer.allocate(98).order(ByteOrder.LITTLE_ENDIAN)
        records.putInt(0x06064b50).putLong(44).putShort(45).putShort(45).putInt(0).putInt(0)
        records.putLong(count).putLong(count).putLong(directorySize).putLong(directoryOffset)
        records.putInt(0x07064b50).putInt(0).putLong(end.toLong()).putInt(1)
        records.putInt(0x06054b50).putShort(0).putShort(0).putShort(-1).putShort(-1)
        records.putInt(-1).putInt(-1).putShort(0)
        return archive.copyOf(end) + records.array()
    }

    private fun makeArchive(file: File) {
        XZOutputStream(file.outputStream(), LZMA2Options()).use { xz ->
            TarArchiveOutputStream(xz, "UTF-8").use { tar ->
                val inputs = mapOf(
                    "forvo_files/voice/読む.wav" to wave(),
                    "shinmeikai8_files/media/shared.wav" to wave(),
                    "shinmeikai8_files/index.json" to
                        """{"headwords":{"読む":["shared.wav","missing.wav"]},"files":{"shared.wav":{"kana_reading":"ヨム","pitch_number":"1"}}}"""
                            .toByteArray(),
                )
                for ((path, bytes) in inputs) {
                    tar.putArchiveEntry(TarArchiveEntry("user_files/$path").apply { size = bytes.size.toLong() })
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
    }

    private fun makeDatabase(file: File, bytes: ByteArray = wave()) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY, expression TEXT, reading TEXT, file TEXT, source TEXT, speaker TEXT, display TEXT)")
            db.execSQL("CREATE INDEX terms ON entries(expression, reading)")
            db.execSQL("CREATE TABLE android(id INTEGER PRIMARY KEY, file TEXT, source TEXT, data BLOB)")
            db.execSQL("CREATE INDEX media ON android(file, source)")
            db.execSQL("INSERT INTO entries VALUES (1, 'read', 'reed', 'same', 'source-a', null, null)")
            db.execSQL("INSERT INTO entries VALUES (2, 'read', 'red', 'same', 'source-b', null, null)")
            db.execSQL("INSERT INTO entries VALUES (3, 'read', 'reed', 'missing', 'source-b', null, null)")
            db.execSQL("INSERT INTO android VALUES (1, 'same', 'source-a', ?)", arrayOf(bytes))
            db.execSQL("INSERT INTO android VALUES (2, 'same', 'source-b', ?)", arrayOf(bytes))
        }
    }

    private fun wave(): ByteArray {
        val pcm = 1600
        return ByteBuffer.allocate(44 + pcm).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + pcm)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(8000)
            putInt(16000)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(pcm)
        }.array()
    }
}
