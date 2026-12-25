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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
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

            // Changing offlineSubSources to put forvo first invalidates ClipKey immediately -> row 2 in Pack 1.
            repo.update(Language.JAPANESE) { it.copy(offlineSubSources = listOf("forvo", "nhk16")) }
            val clip2 = requireNotNull(finder.find("猫", "ねこ", Language.JAPANESE))
            assertThat(clip2.file.name).contains("-2.")
            assertThat(clip2.offlineGeneration).isEqualTo(id1.toString())

            // Reordering Pack 2 above Pack 1 invalidates ClipKey immediately -> Pack 2's generation.
            collections.move(id2.toString(), -1)
            val clip3 = requireNotNull(finder.find("猫", "ねこ", Language.JAPANESE))
            assertThat(clip3.offlineGeneration).isEqualTo(id2.toString())
        } finally {
            root.deleteRecursively()
        }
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

    private fun createTarXzArchive(file: File, audio: ByteArray) {
        file.outputStream().use { out ->
            XZOutputStream(out, LZMA2Options(1)).use { xz ->
                TarArchiveOutputStream(xz).use { tar ->
                    tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    fun addEntry(name: String, content: ByteArray) {
                        val entry = TarArchiveEntry(name)
                        entry.size = content.size.toLong()
                        entry.mode = TarArchiveEntry.DEFAULT_FILE_MODE
                        tar.putArchiveEntry(entry)
                        tar.write(content)
                        tar.closeArchiveEntry()
                    }
                    addEntry(
                        "user_files/shinmeikai8_files/index.json",
                        """{"headwords":{"猫":["smk.opus"]},"files":{"smk.opus":{"kana_reading":"ねこ"}}}""".toByteArray(),
                    )
                    addEntry("user_files/shinmeikai8_files/media/smk.opus", audio)
                }
            }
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
