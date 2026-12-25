package com.vpr.screenlate.core.anki.audio

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineAudioCollectionsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `corrupt collections json resets cleanly so install and remove succeed`() = runBlocking {
        val root = folder.newFolder("offline-audio")
        val cache = folder.newFolder("audio-cache")
        val registry = File(root, "collections.json")
        registry.writeText("{not valid json!!!")

        val collections = newCollections(root, cache)

        val opId = UUID.randomUUID()
        collections.install(
            name = "Test pack",
            language = Language.JAPANESE,
            replaces = null,
            operationId = opId,
        ) { stage ->
            stage.writeBytes(byteArrayOf(1, 2, 3, 4))
        }

        // Simulate materialized clip & SQLite sidecars for the installed generation.
        val cachedClip = File(cache, "$opId-1.opus").apply { writeBytes(byteArrayOf(9, 9)) }
        val otherClip = File(cache, "other-gen-1.opus").apply { writeBytes(byteArrayOf(8, 8)) }
        val walFile = File(root, "$opId.db-wal").apply { writeBytes(byteArrayOf(7)) }
        val shmFile = File(root, "$opId.db-shm").apply { writeBytes(byteArrayOf(6)) }

        assertThat(collections.installed.value).hasSize(1)
        assertThat(collections.installed.value.single().collection.id).isEqualTo(opId.toString())

        collections.remove(opId.toString())
        assertThat(collections.installed.value).isEmpty()
        assertThat(File(root, "$opId.db").exists()).isFalse()
        assertThat(walFile.exists()).isFalse()
        assertThat(shmFile.exists()).isFalse()
        assertThat(cachedClip.exists()).isFalse()
        assertThat(otherClip.exists()).isTrue()
    }

    @Test
    fun `move reorders packs within the same language without disturbing other languages`() = runBlocking {
        val root = folder.newFolder("offline-move")
        val cache = folder.newFolder("cache-move")
        val collections = newCollections(root, cache)

        val ja1 = UUID.randomUUID()
        val en1 = UUID.randomUUID()
        val ja2 = UUID.randomUUID()
        collections.install("ja-first.db", Language.JAPANESE, null, ja1) { it.writeBytes(byteArrayOf(1)) }
        collections.install("en-pack.db", Language.ENGLISH, null, en1) { it.writeBytes(byteArrayOf(2)) }
        collections.install("ja-second.db", Language.JAPANESE, null, ja2) { it.writeBytes(byteArrayOf(3)) }

        collections.move(ja2.toString(), -1)
        assertThat(collections.installed.value.map { it.collection.name })
            .containsExactly("ja-second.db", "en-pack.db", "ja-first.db")
            .inOrder()

        // Persists across reload.
        val reloaded = newCollections(root, cache)
        reloaded.refresh()
        assertThat(reloaded.installed.value.map { it.collection.name })
            .containsExactly("ja-second.db", "en-pack.db", "ja-first.db")
            .inOrder()
    }

    @Test
    fun `duplicate sourceSha256 is rejected for usable pack and auto-replaces broken pack`() = runBlocking {
        val root = folder.newFolder("offline-dup")
        val cache = folder.newFolder("cache-dup")
        val collections = newCollections(root, cache)
        val sha = "a".repeat(64)

        val firstId = UUID.randomUUID()
        collections.install("android.db", Language.JAPANESE, null, firstId, sourceSize = { 100L }, sourceSha256 = { sha }) {
            it.writeBytes(byteArrayOf(1, 2, 3))
        }
        assertThat(collections.hasMatchingSourceSize(Language.JAPANESE, 100L)).isTrue()
        assertThat(collections.hasMatchingSourceSize(Language.JAPANESE, 100L, excludeId = firstId.toString())).isFalse()
        assertThat(collections.hasDuplicateSource(Language.JAPANESE, sha)).isTrue()
        assertThat(collections.hasDuplicateSource(Language.JAPANESE, sha, excludeId = firstId.toString())).isFalse()
        assertThat(collections.hasDuplicateSource(Language.ENGLISH, sha)).isFalse()

        // Importing the same content again without replaces throws DuplicateOfflineAudioException.
        val duplicateResult = runCatching {
            collections.install("renamed.db", Language.JAPANESE, null, UUID.randomUUID(), sourceSize = { 100L }, sourceSha256 = { sha }) {
                it.writeBytes(byteArrayOf(1, 2, 3))
            }
        }
        assertThat(duplicateResult.exceptionOrNull()).isInstanceOf(DuplicateOfflineAudioException::class.java)
        assertThat(collections.installed.value).hasSize(1)

        // Importing different content with the same filename disambiguates the stored name.
        val secondId = UUID.randomUUID()
        collections.install("android.db", Language.JAPANESE, null, secondId, sourceSize = { 200L }, sourceSha256 = { "b".repeat(64) }) {
            it.writeBytes(byteArrayOf(4, 5, 6, 7))
        }
        assertThat(collections.installed.value.map { it.collection.name })
            .containsExactly("android.db", "android.db (2)")
            .inOrder()

        // Replacing Pack B with Pack A's duplicate SHA-256 is also rejected.
        val crossReplaceDup = runCatching {
            collections.install("packA.db", Language.JAPANESE, secondId.toString(), UUID.randomUUID(), sourceSize = { 100L }, sourceSha256 = { sha }) {
                it.writeBytes(byteArrayOf(1, 2, 3))
            }
        }
        assertThat(crossReplaceDup.exceptionOrNull()).isInstanceOf(DuplicateOfflineAudioException::class.java)
        assertThat(collections.installed.value).hasSize(2)

        // Deleting the first pack's backing DB marks it broken; re-importing the same SHA-256 auto-replaces it cleanly.
        File(root, "$firstId.db").delete()
        collections.refresh()
        assertThat(collections.installed.value.first().available).isFalse()
        collections.install("android.db", Language.JAPANESE, null, UUID.randomUUID(), sourceSize = { 100L }, sourceSha256 = { sha }) {
            it.writeBytes(byteArrayOf(1, 2, 3))
        }
        assertThat(collections.installed.value).hasSize(2)
        assertThat(collections.installed.value.first().available).isTrue()
        assertThat(collections.installed.value.first().collection.id).isEqualTo(firstId.toString())
    }

    @Test
    fun `refresh backfills distinct sub-sources for legacy collections json without sources field`() = runBlocking {
        val root = folder.newFolder("offline-legacy")
        val cache = folder.newFolder("cache-legacy")
        val gen = UUID.randomUUID().toString()
        val db = File(root, "$gen.db").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        File(root, "collections.json").writeText(
            """[{"id":"$gen","name":"legacy.db","language":"JAPANESE","bytes":${db.length()},"generation":"$gen"}]""",
        )

        var reads = 0
        val collections = newCollections(root, cache, readSources = {
            reads++
            listOf("nhk16", "forvo")
        })
        collections.refresh()
        collections.refresh()

        assertThat(reads).isEqualTo(1)
        assertThat(collections.installed.value.single().collection.sources).containsExactly("nhk16", "forvo").inOrder()
        assertThat(collections.availableCount(Language.JAPANESE)).isEqualTo(1)

        // A pack whose readSources returns empty is checked only once, not on every lookup.
        val root2 = folder.newFolder("offline-empty-sources")
        val cache2 = folder.newFolder("cache-empty-sources")
        val gen2 = UUID.randomUUID().toString()
        val db2 = File(root2, "$gen2.db").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        File(root2, "collections.json").writeText(
            """[{"id":"$gen2","name":"empty.db","language":"JAPANESE","bytes":${db2.length()},"generation":"$gen2"}]""",
        )
        var emptyReads = 0
        val emptyCollections = newCollections(root2, cache2, readSources = {
            emptyReads++
            emptyList()
        })
        emptyCollections.refresh()
        emptyCollections.refresh()
        assertThat(emptyReads).isEqualTo(1)
    }

    private fun newCollections(
        root: File,
        cache: File,
        readSources: (File) -> List<String> = { emptyList() },
    ) = OfflineAudioCollections(
        root = root,
        cache = cache,
        moveFile = { src, dst ->
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        },
        validateDatabase = { _, _, _, _, _ -> },
        readSources = readSources,
    )
}
