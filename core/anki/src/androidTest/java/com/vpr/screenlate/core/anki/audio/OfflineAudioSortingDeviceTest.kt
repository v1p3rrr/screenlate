package com.vpr.screenlate.core.anki.audio

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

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
            collections.install("local_audio.tar.xz", Language.JAPANESE, null, id1, sourceSize = 1000L, sourceSha256 = { "1".repeat(64) }) {
                db1.copyTo(it)
            }
            assertThat(collections.availableCount(Language.JAPANESE)).isEqualTo(1)
            assertThat(collections.installed.value.single().collection.sources)
                .containsExactly("nhk16", "shinmeikai8", "forvo", "jpod")
                .inOrder()

            // Duplicate SHA-256 is rejected cleanly.
            val dup = runCatching {
                collections.install("copy.tar.xz", Language.JAPANESE, null, UUID.randomUUID(), sourceSize = 1000L, sourceSha256 = { "1".repeat(64) }) {
                    db1.copyTo(it)
                }
            }
            assertThat(dup.exceptionOrNull()).isInstanceOf(DuplicateOfflineAudioException::class.java)

            collections.install("extra.db", Language.JAPANESE, null, id2, sourceSize = 2000L, sourceSha256 = { "2".repeat(64) }) {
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
