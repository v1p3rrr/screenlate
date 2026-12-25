package com.vpr.screenlate.core.anki.audio

import android.database.sqlite.SQLiteDatabase
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import java.io.File
import java.io.FilterInputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Test
import org.junit.runner.RunWith
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

@RunWith(AndroidJUnit4::class)
class OfflineAudioSortingDeviceTest {

    @Test
    fun sortsByReadingRankThenPackOrderThenSubSourceOrderAndRejectsDuplicateSha256() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "offline-audio-sorting-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val opusBytes = InstrumentationRegistry.getInstrumentation().context.assets
                .open("sentence-440.opus").use { it.readBytes() }
            val db1 = File(root, "pack1.db")
            val db2 = File(root, "pack2.db")
            createPackDb(
                file = db1,
                audio = opusBytes,
                entries = listOf(
                    EntryRow("猫", "ねこ", "jpod", "speaker_jpod", "jpod.opus"),
                    EntryRow("猫", "ねこ", "forvo", "speaker_forvo", "forvo.opus"),
                    EntryRow("猫", "ねこ", "nhk16", "", "nhk.opus"),
                    EntryRow("猫", "", "shinmeikai8", "", "smk_noreading.opus"),
                ),
            )
            createPackDb(
                file = db2,
                audio = opusBytes,
                entries = listOf(
                    EntryRow("猫", "ねこ", "shinmeikai8", "pack2_smk", "smk2.opus"),
                    EntryRow("猫", "ねこ", "forvo", "pack2_forvo", "forvo2.opus"),
                ),
            )

            val collections = OfflineAudioCollections(File(root, "installed"), File(root, "cache"))
            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            collections.install("local_audio.tar.xz", Language.JAPANESE, null, id1, sourceSize = { 1000L }, sourceSha256 = { "1".repeat(64) }) {
                db1.copyTo(it)
            }
            assertThat(collections.availableCount(Language.JAPANESE)).isEqualTo(1)
            assertThat(collections.installed.value.single().collection.sources)
                .containsExactly("nhk16", "shinmeikai8", "forvo", "jpod")
                .inOrder()

            // Duplicate SHA-256 is rejected cleanly.
            val dup = runCatching {
                collections.install("copy.tar.xz", Language.JAPANESE, null, UUID.randomUUID(), sourceSize = { 1000L }, sourceSha256 = { "1".repeat(64) }) {
                    db1.copyTo(it)
                }
            }
            assertThat(dup.exceptionOrNull()).isInstanceOf(DuplicateOfflineAudioException::class.java)

            collections.install("extra.db", Language.JAPANESE, null, id2, sourceSize = { 2000L }, sourceSha256 = { "2".repeat(64) }) {
                db2.copyTo(it)
            }
            assertThat(collections.availableCount(Language.JAPANESE)).isEqualTo(2)

            val source = AudioSource(AudioSourceType.OFFLINE_COLLECTION)

            // Default order: rank=0 Pack 1 (nhk16 -> forvo -> jpod), then rank=0 Pack 2 (shinmeikai8 -> forvo), then rank=1 fallback.
            val defaultMatches = collections.matches(0, source, "猫", "ねこ", Language.JAPANESE)
            assertThat(defaultMatches.map { it.name }).containsExactly(
                "NHK 2016",
                "Forvo · speaker_forvo",
                "JapanesePod101 · speaker_jpod",
                "Shinmeikai 8 · pack2_smk",
                "Forvo · pack2_forvo",
                "Shinmeikai 8",
            ).inOrder()

            // Custom sub-source order (forvo first, then jpod) applies within each pack.
            val customSubOrder = collections.matches(
                0,
                source,
                "猫",
                "ねこ",
                Language.JAPANESE,
                preferredSubSources = listOf("forvo", "jpod"),
            )
            assertThat(customSubOrder.map { it.name }).containsExactly(
                "Forvo · speaker_forvo",
                "JapanesePod101 · speaker_jpod",
                "NHK 2016",
                "Forvo · pack2_forvo",
                "Shinmeikai 8 · pack2_smk",
                "Shinmeikai 8",
            ).inOrder()

            // Moving Pack 2 above Pack 1 puts Pack 2's exact-reading clips ahead of Pack 1's while keeping rank=1 last.
            collections.move(id2.toString(), -1)
            val reorderedPacks = collections.matches(
                0,
                source,
                "猫",
                "ねこ",
                Language.JAPANESE,
                preferredSubSources = listOf("forvo", "jpod"),
            )
            assertThat(reorderedPacks.map { it.name }).containsExactly(
                "Forvo · pack2_forvo",
                "Shinmeikai 8 · pack2_smk",
                "Forvo · speaker_forvo",
                "JapanesePod101 · speaker_jpod",
                "NHK 2016",
                "Shinmeikai 8",
            ).inOrder()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sqlOrderingPreservesHighPrioritySourcePast32RowLimitAndBreaksCustomTiesAlphabetically() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "offline-audio-limit-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val opusBytes = InstrumentationRegistry.getInstrumentation().context.assets
                .open("sentence-440.opus").use { it.readBytes() }
            val dbFile = File(root, "many.db")
            // Insert 35 lower-priority Forvo rows and 2 custom rows ("zebra" before "alpha") BEFORE nhk16.
            val rows = buildList {
                repeat(35) { i ->
                    add(EntryRow("猫", "ねこ", "forvo", "speaker_$i", "forvo_$i.opus"))
                }
                add(EntryRow("猫", "ねこ", "zebra", "z_speaker", "z.opus"))
                add(EntryRow("猫", "ねこ", "alpha", "a_speaker", "a.opus"))
                add(EntryRow("猫", "ねこ", "nhk16", "", "nhk.opus"))
            }
            createPackDb(dbFile, opusBytes, rows)

            val collections = OfflineAudioCollections(File(root, "installed"), File(root, "cache"))
            collections.install("many.db", Language.JAPANESE, null, UUID.randomUUID()) { dbFile.copyTo(it) }
            val source = AudioSource(AudioSourceType.OFFLINE_COLLECTION)

            // Default order puts nhk16 first despite its high entries.id past row 35.
            val defaultMatches = collections.matches(0, source, "猫", "ねこ", Language.JAPANESE)
            assertThat(defaultMatches.first().name).isEqualTo("NHK 2016")

            // Custom sub-source alphabetical tie-breaker puts "alpha" ahead of "zebra".
            val customFirst = collections.matches(
                0,
                source,
                "猫",
                "ねこ",
                Language.JAPANESE,
                preferredSubSources = listOf("nhk16", "shinmeikai8", "jpod", "jpod_alternate"),
            )
            // With only 32 rows from DB and nhk16 first, verify custom order placing alpha/zebra ahead of forvo:
            val customAboveForvo = collections.matches(
                0,
                source,
                "猫",
                "ねこ",
                Language.JAPANESE,
                preferredSubSources = listOf("alpha", "zebra"),
            )
            assertThat(customAboveForvo.take(2).map { it.name })
                .containsExactly("alpha · a_speaker", "zebra · z_speaker")
                .inOrder()
            assertThat(customFirst.first().name).isEqualTo("NHK 2016")

            // Direct DB check for alphabetical tie-breaker when neither custom source is in preferred list.
            val smallDb = File(root, "custom-tie.db")
            createPackDb(
                smallDb,
                opusBytes,
                listOf(
                    EntryRow("犬", "いぬ", "zebra", "z", "z.opus"),
                    EntryRow("犬", "いぬ", "alpha", "a", "a.opus"),
                ),
            )
            val tieCollections = OfflineAudioCollections(File(root, "installed-tie"), File(root, "cache-tie"))
            tieCollections.install("tie.db", Language.JAPANESE, null, UUID.randomUUID()) { smallDb.copyTo(it) }
            val tieMatches = tieCollections.matches(0, source, "犬", "いぬ", Language.JAPANESE)
            assertThat(tieMatches.map { it.name }).containsExactly("alpha · a", "zebra · z").inOrder()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun tarXzImportWithNonClosingDigestStreamHashesFullArchiveWithoutStreamClosed() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "offline-audio-tarxz-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val opusBytes = InstrumentationRegistry.getInstrumentation().context.assets
                .open("sentence-440.opus").use { it.readBytes() }
            val archive = File(root, "sample.tar.xz")
            createTarXzArchive(archive, opusBytes)
            val expectedSha = MessageDigest.getInstance("SHA-256")
                .digest(archive.readBytes())
                .joinToString("") { "%02x".format(it) }

            val target = File(root, "out.db")
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            archive.inputStream().use { raw ->
                val hashing = DigestInputStream(raw, digest)
                val nonClosing = object : FilterInputStream(hashing) {
                    override fun read(): Int = super.read().also { if (it >= 0) totalBytes++ }
                    override fun read(b: ByteArray, off: Int, len: Int): Int =
                        super.read(b, off, len).also { if (it > 0) totalBytes += it }
                    override fun close() = Unit
                }
                OfflineAudioImport.write(nonClosing, archive.length(), Language.JAPANESE, target) { _, _ -> }
                val tail = ByteArray(8192)
                while (nonClosing.read(tail) >= 0) {
                    // Drain remainder after XZInputStream.close()
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            assertThat(actualSha).isEqualTo(expectedSha)
            assertThat(totalBytes).isEqualTo(archive.length())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun audioFinderInvalidatesClipCacheWhenSubSourceOrderOrPackOrderChanges() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "offline-audio-finder-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val opus1 = InstrumentationRegistry.getInstrumentation().context.assets
                .open("sentence-440.opus").use { it.readBytes() }
            val opus2 = InstrumentationRegistry.getInstrumentation().context.assets
                .open("sentence-660.opus").use { it.readBytes() }
            val db1 = File(root, "p1.db")
            val db2 = File(root, "p2.db")
            createPackDb(
                db1,
                opus1,
                listOf(
                    EntryRow("猫", "ねこ", "nhk16", "", "nhk.opus"),
                    EntryRow("猫", "ねこ", "forvo", "s", "forvo.opus"),
                ),
            )
            createPackDb(db2, opus2, listOf(EntryRow("猫", "ねこ", "nhk16", "", "nhk2.opus")))

            val collections = OfflineAudioCollections(File(root, "installed"), File(root, "cache"))
            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            collections.install("p1.db", Language.JAPANESE, null, id1) { db1.copyTo(it) }
            collections.install("p2.db", Language.JAPANESE, null, id2) { db2.copyTo(it) }

            val store = InMemoryPrefsStore()
            val repo = AudioSettingsRepository(store, collections)
            val finder = AudioFinder(
                directory = File(root, "audio-cache"),
                client = OkHttpClient(),
                settings = repo,
                offlineCollections = collections,
            )

            // Default: Pack 1 nhk16 (row 1).
            val clip1 = requireNotNull(finder.find("猫", "ねこ", Language.JAPANESE))
            assertThat(clip1.file.name).contains("-1.")
            assertThat(clip1.offlineGeneration).isEqualTo(id1.toString())

            // Unified source order: move Pack 1 forvo ahead of Pack 1 nhk16 -> row 2 in Pack 1.
            repo.update(Language.JAPANESE) { current ->
                val reordered = current.sources.toMutableList()
                val forvoIdx = reordered.indexOfFirst { it.collectionId == id1.toString() && it.subSource == "forvo" }
                val moved = reordered.removeAt(forvoIdx)
                reordered.add(0, moved)
                current.copy(sources = reordered)
            }
            val clip2 = requireNotNull(finder.find("猫", "ねこ", Language.JAPANESE))
            assertThat(clip2.file.name).contains("-2.")
            assertThat(clip2.offlineGeneration).isEqualTo(id1.toString())

            // Disable Pack 1 forvo and move Pack 2 nhk16 to the top -> Pack 2's generation.
            repo.update(Language.JAPANESE) { current ->
                val updated = current.sources.map {
                    if (it.collectionId == id1.toString() && it.subSource == "forvo") it.copy(enabled = false) else it
                }.toMutableList()
                val p2Idx = updated.indexOfFirst { it.collectionId == id2.toString() && it.subSource == "nhk16" }
                val moved = updated.removeAt(p2Idx)
                updated.add(0, moved)
                current.copy(sources = updated)
            }
            val clip3 = requireNotNull(finder.find("猫", "ねこ", Language.JAPANESE))
            assertThat(clip3.offlineGeneration).isEqualTo(id2.toString())

            // Disabled Pack 1 forvo is omitted from findCandidates as well.
            val offlineCandidates = finder.candidates("猫", "ねこ", Language.JAPANESE).filter { it.offline != null }
            assertThat(offlineCandidates.map { it.source.subSource to it.source.collectionId })
                .containsExactly("nhk16" to id2.toString(), "nhk16" to id1.toString())
                .inOrder()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun universalContainersTarGzTarBz2TarAndJapaneseZipImportWith16KbPagesAndRejectNonAudioZips() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "offline-audio-containers-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val opusBytes = InstrumentationRegistry.getInstrumentation().context.assets
                .open("sentence-440.opus").use { it.readBytes() }

            // 1. Japanese Local Audio in .tar.gz, .tar.bz2, plain .tar, and .zip
            val tarGz = File(root, "ja.tar.gz").also { createTarGzArchive(it, opusBytes) }
            val tarBz2 = File(root, "ja.tar.bz2").also { createTarBz2Archive(it, opusBytes) }
            val plainTar = File(root, "ja.tar").also { createPlainTarArchive(it, opusBytes) }
            val jpZip = File(root, "ja.zip").also { createJapaneseZipArchive(it, opusBytes) }

            for (archive in listOf(tarGz, tarBz2, plainTar, jpZip)) {
                val outDb = File(root, "${archive.name}.db")
                val builtLocally = archive.inputStream().use {
                    OfflineAudioImport.write(it, archive.length(), Language.JAPANESE, outDb) { _, _ -> }
                }
                assertThat(builtLocally).isTrue()
                // Verify PRAGMA page_size = 16384 took effect on Android SQLite.
                SQLiteDatabase.openDatabase(outDb.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    val pageSize = db.rawQuery("PRAGMA page_size", null).use { c ->
                        c.moveToFirst(); c.getInt(0)
                    }
                    assertThat(pageSize).isEqualTo(16384)
                }
                OfflineAudioDatabase(outDb).use { db ->
                    val matches = db.matches("猫", "ねこ", Language.JAPANESE)
                    assertThat(matches).isNotEmpty()
                    assertThat(matches.first().source).isEqualTo("shinmeikai8")
                }
            }

            // 2. Forvo archive in .tar.gz works for non-Japanese languages (e.g. English).
            val forvoTarGz = File(root, "en-forvo.tar.gz").also { createForvoTarGzArchive(it, opusBytes) }
            val enDb = File(root, "en.db")
            forvoTarGz.inputStream().use {
                OfflineAudioImport.write(it, forvoTarGz.length(), Language.ENGLISH, enDb) { _, _ -> }
            }
            OfflineAudioDatabase(enDb).use { db ->
                val matches = db.matches("hello", "", Language.ENGLISH)
                assertThat(matches).hasSize(1)
                assertThat(matches.first().source).isEqualTo("forvo")
                assertThat(matches.first().label).isEqualTo("alice")
            }

            // 3. Non-audio ZIPs (APK with audio, Yomitan dictionary with audio) are rejected.
            val fakeApk = File(root, "fake.apk").also { file ->
                ZipOutputStream(file.outputStream()).use { z ->
                    z.putNextEntry(ZipEntry("AndroidManifest.xml")); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
                    z.putNextEntry(ZipEntry("res/raw/beep.opus")); z.write(opusBytes); z.closeEntry()
                }
            }
            val fakeYomitan = File(root, "dict.zip").also { file ->
                ZipOutputStream(file.outputStream()).use { z ->
                    z.putNextEntry(ZipEntry("index.json")); z.write("""{"title":"Dict"}""".toByteArray()); z.closeEntry()
                    z.putNextEntry(ZipEntry("term_bank_1.json")); z.write("[]".toByteArray()); z.closeEntry()
                    z.putNextEntry(ZipEntry("media/clip.opus")); z.write(opusBytes); z.closeEntry()
                }
            }
            for (bad in listOf(fakeApk, fakeYomitan)) {
                val out = File(root, "${bad.name}.db")
                val err = runCatching {
                    bad.inputStream().use { OfflineAudioImport.write(it, bad.length(), Language.JAPANESE, out) { _, _ -> } }
                }.exceptionOrNull()
                assertThat(err).isInstanceOf(InvalidOfflineAudioException::class.java)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun nativeLiblzmaMultiBlockConcatenatedAndErrorCasesWorkOnDevice() {
        assertThat(NativeXzInputStream.isAvailable).isTrue()

        // 1. Multi-block XZ stream WITH explicit block sizes in headers (flags=0xC0) so liblzma's
        //    multi-threaded pthread worker pool (SEQ_BLOCK_THR_INIT / worker_decoder) actually runs,
        //    followed by a concatenated second XZ stream (tests LZMA_CONCATENATED).
        val chunks = List(4) { blockIndex ->
            ByteArray(256 * 1024) { i -> (((i * 31) xor (i ushr 7)) + blockIndex * 13).toByte() }
        }
        val mtStream = buildMultiBlockXzWithSizes(chunks)
        val part2 = ByteArray(128 * 1024) { ((it * 17) + 5).toByte() }
        val stream2 = java.io.ByteArrayOutputStream().apply {
            org.tukaani.xz.XZOutputStream(this, org.tukaani.xz.LZMA2Options(1)).use { it.write(part2) }
        }.toByteArray()
        val combined = mtStream + stream2

        val expected = chunks.fold(ByteArray(0)) { acc, bytes -> acc + bytes } + part2
        // Wrap upstream to occasionally return 0 bytes (non-EOF) to verify NativeXzInputStream handles zero reads.
        val zeroReadUpstream = object : FilterInputStream(combined.inputStream()) {
            private var calls = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (calls++ % 3 == 0) return 0
                return super.read(b, off, minOf(len, 16 * 1024))
            }
        }
        val decoded = NativeXzInputStream.openOrNull(zeroReadUpstream)!!.use { xz ->
            val out = xz.readBytes()
            xz.close() // Verify double close is idempotent and safe.
            out
        }
        assertThat(decoded).isEqualTo(expected)

        // 2. Mid-stream close while multi-threaded worker pool is active must exit cleanly without hang/crash.
        NativeXzInputStream.openOrNull(mtStream.inputStream())!!.use { xz ->
            val head = ByteArray(4096)
            val n = xz.read(head)
            assertThat(n).isGreaterThan(0)
            assertThat(head.copyOf(n)).isEqualTo(chunks.first().copyOf(n))
        }

        // 3. Corrupted byte inside an active multi-threaded block must fail under LZMA_FAIL_FAST.
        val corrupted = mtStream.copyOf()
        corrupted[corrupted.size / 2] = (corrupted[corrupted.size / 2].toInt() xor 0xFF).toByte()
        val corruptErr = runCatching {
            NativeXzInputStream.openOrNull(corrupted.inputStream())!!.use { it.readBytes() }
        }.exceptionOrNull()
        assertThat(corruptErr).isInstanceOf(java.io.IOException::class.java)

        // 4. Truncated XZ stream must fail with IOException.
        val truncated = combined.copyOf(combined.size - 16)
        val truncErr = runCatching {
            NativeXzInputStream.openOrNull(truncated.inputStream())!!.use { it.readBytes() }
        }.exceptionOrNull()
        assertThat(truncErr).isInstanceOf(java.io.IOException::class.java)

        // 5. Trailing non-zero garbage after valid XZ stream must fail with IOException.
        val withGarbage = combined + byteArrayOf(0x12, 0x34, 0x56, 0x78)
        val garbageErr = runCatching {
            NativeXzInputStream.openOrNull(withGarbage.inputStream())!!.use { it.readBytes() }
        }.exceptionOrNull()
        assertThat(garbageErr).isInstanceOf(java.io.IOException::class.java)
    }

    /**
     * Builds a spec-compliant multi-block XZ stream where every Block Header carries explicit Compressed Size
     * and Uncompressed Size (`flags = 0xC0`), activating `liblzma`'s multi-threaded block decoder pool.
     */
    private fun buildMultiBlockXzWithSizes(blocks: List<ByteArray>): ByteArray {
        fun encodeVli(value: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var v = value
            while (v >= 0x80L) {
                out.write(((v and 0x7FL) or 0x80L).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
            return out.toByteArray()
        }

        fun decodeVli(data: ByteArray, start: Int): Pair<Long, Int> {
            var v = 0L
            var shift = 0
            var pos = start
            while (true) {
                val b = data[pos++].toInt() and 0xFF
                v = v or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return v to pos
                shift += 7
            }
        }

        fun crc32Le(bytes: ByteArray, off: Int = 0, len: Int = bytes.size): ByteArray {
            val crc = java.util.zip.CRC32().apply { update(bytes, off, len) }.value
            return byteArrayOf(
                (crc and 0xFF).toByte(),
                ((crc ushr 8) and 0xFF).toByte(),
                ((crc ushr 16) and 0xFF).toByte(),
                ((crc ushr 24) and 0xFF).toByte(),
            )
        }

        val out = java.io.ByteArrayOutputStream()
        var streamHeader: ByteArray? = null
        val indexRecords = mutableListOf<Pair<Long, Long>>()
        for (chunk in blocks) {
            val single = java.io.ByteArrayOutputStream().apply {
                org.tukaani.xz.XZOutputStream(this, org.tukaani.xz.LZMA2Options(1), org.tukaani.xz.XZ.CHECK_CRC64)
                    .use { it.write(chunk) }
            }.toByteArray()
            if (streamHeader == null) {
                streamHeader = single.copyOfRange(0, 12)
                out.write(streamHeader)
            }
            val oldBhSize = ((single[12].toInt() and 0xFF) + 1) * 4
            val backwardSize = (
                ((single[single.size - 8].toInt() and 0xFF)) or
                    ((single[single.size - 7].toInt() and 0xFF) shl 8) or
                    ((single[single.size - 6].toInt() and 0xFF) shl 16) or
                    ((single[single.size - 5].toInt() and 0xFF) shl 24) + 1
                ) * 4
            val indexStart = single.size - 12 - backwardSize
            val (numRecs, p1) = decodeVli(single, indexStart + 1)
            require(numRecs == 1L)
            val (oldUnpadded, p2) = decodeVli(single, p1)
            val (uncompSize, _) = decodeVli(single, p2)
            val compSize = oldUnpadded - oldBhSize - 8L // CRC64 check is 8 bytes.
            val dictProp = single[16] // Stream Header(12) + bhSize(1) + flags(1) + filterId 0x21(1) + propSize 0x01(1)
            require(single[14] == 0x21.toByte() && single[15] == 0x01.toByte())

            val bhBody = java.io.ByteArrayOutputStream().apply {
                write(0) // Placeholder for encoded header size
                write(0xC0) // 1 filter + compressed size present + uncompressed size present
                write(encodeVli(compSize))
                write(encodeVli(uncompSize))
                write(byteArrayOf(0x21, 0x01, dictProp))
                while ((size() + 4) % 4 != 0) write(0)
            }.toByteArray()
            val newBhSize = bhBody.size + 4
            bhBody[0] = ((newBhSize / 4) - 1).toByte()
            out.write(bhBody)
            out.write(crc32Le(bhBody))
            // Copy compressed data + block padding + 8-byte CRC64 unchanged.
            out.write(single, 12 + oldBhSize, indexStart - (12 + oldBhSize))
            indexRecords += (newBhSize.toLong() + compSize + 8L) to uncompSize
        }

        val indexBody = java.io.ByteArrayOutputStream().apply {
            write(0x00)
            write(encodeVli(indexRecords.size.toLong()))
            for ((unpadded, uncomp) in indexRecords) {
                write(encodeVli(unpadded))
                write(encodeVli(uncomp))
            }
            while ((size() + 4) % 4 != 0) write(0)
        }.toByteArray()
        out.write(indexBody)
        out.write(crc32Le(indexBody))

        val indexTotalBytes = indexBody.size + 4
        val backwardField = (indexTotalBytes / 4) - 1
        val footerCore = byteArrayOf(
            (backwardField and 0xFF).toByte(),
            ((backwardField ushr 8) and 0xFF).toByte(),
            ((backwardField ushr 16) and 0xFF).toByte(),
            ((backwardField ushr 24) and 0xFF).toByte(),
            0x00,
            0x04, // CRC64
        )
        out.write(crc32Le(footerCore))
        out.write(footerCore)
        out.write(byteArrayOf('Y'.code.toByte(), 'Z'.code.toByte()))
        return out.toByteArray()
    }

    private class InMemoryPrefsStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }

    private fun writeJapaneseTarEntries(tar: TarArchiveOutputStream, audio: ByteArray) {
        tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
        fun addEntry(name: String, content: ByteArray) {
            val entry = TarArchiveEntry(name)
            entry.size = content.size.toLong()
            entry.mode = TarArchiveEntry.DEFAULT_FILE_MODE
            tar.putArchiveEntry(entry)
            tar.write(content)
            tar.closeArchiveEntry()
        }
        addEntry("user_files/README.txt", "skipped readme".toByteArray())
        addEntry(
            "user_files/shinmeikai8_files/index.json",
            """{"headwords":{"猫":["smk.opus"]},"files":{"smk.opus":{"kana_reading":"ねこ"}}}""".toByteArray(),
        )
        addEntry("user_files/shinmeikai8_files/media/smk.opus", audio)
    }

    private fun createTarXzArchive(file: File, audio: ByteArray) {
        file.outputStream().use { out ->
            XZOutputStream(out, LZMA2Options(1)).use { xz ->
                TarArchiveOutputStream(xz).use { writeJapaneseTarEntries(it, audio) }
            }
        }
    }

    private fun createTarGzArchive(file: File, audio: ByteArray) {
        file.outputStream().use { out ->
            GZIPOutputStream(out).use { gz ->
                TarArchiveOutputStream(gz).use { writeJapaneseTarEntries(it, audio) }
            }
        }
    }

    private fun createTarBz2Archive(file: File, audio: ByteArray) {
        file.outputStream().use { out ->
            BZip2CompressorOutputStream(out, 1).use { bz2 ->
                TarArchiveOutputStream(bz2).use { writeJapaneseTarEntries(it, audio) }
            }
        }
    }

    private fun createPlainTarArchive(file: File, audio: ByteArray) {
        file.outputStream().use { out ->
            TarArchiveOutputStream(out).use { writeJapaneseTarEntries(it, audio) }
        }
    }

    private fun createForvoTarGzArchive(file: File, audio: ByteArray) {
        file.outputStream().use { out ->
            GZIPOutputStream(out).use { gz ->
                TarArchiveOutputStream(gz).use { tar ->
                    tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    val entry = TarArchiveEntry("alice/hello.opus")
                    entry.size = audio.size.toLong()
                    entry.mode = TarArchiveEntry.DEFAULT_FILE_MODE
                    tar.putArchiveEntry(entry)
                    tar.write(audio)
                    tar.closeArchiveEntry()
                }
            }
        }
    }

    private fun createJapaneseZipArchive(file: File, audio: ByteArray) {
        ZipOutputStream(file.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("user_files/shinmeikai8_files/index.json"))
            z.write("""{"headwords":{"猫":["smk.opus"]},"files":{"smk.opus":{"kana_reading":"ねこ"}}}""".toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("user_files/shinmeikai8_files/media/smk.opus"))
            z.write(audio)
            z.closeEntry()
        }
    }

    private data class EntryRow(
        val expression: String,
        val reading: String,
        val source: String,
        val speaker: String,
        val file: String,
    )

    private fun createPackDb(file: File, audio: ByteArray, entries: List<EntryRow>) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE entries (id INTEGER PRIMARY KEY, expression TEXT, reading TEXT, file TEXT, source TEXT, speaker TEXT, display TEXT)",
            )
            db.execSQL(
                "CREATE TABLE android (id INTEGER PRIMARY KEY, file TEXT, source TEXT, data BLOB)",
            )
            db.execSQL("CREATE INDEX idx_entries_expression ON entries (expression)")
            db.execSQL("CREATE INDEX idx_android_file_source ON android (file, source)")
            entries.forEachIndexed { index, row ->
                val id = index + 1L
                db.execSQL(
                    "INSERT INTO entries (id, expression, reading, file, source, speaker, display) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any>(id, row.expression, row.reading, row.file, row.source, row.speaker, ""),
                )
                db.execSQL(
                    "INSERT INTO android (id, file, source, data) VALUES (?, ?, ?, ?)",
                    arrayOf<Any>(id, row.file, row.source, audio),
                )
            }
        }
    }
}
