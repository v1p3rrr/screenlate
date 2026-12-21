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

        val collections = OfflineAudioCollections(
            root = root,
            cache = cache,
            moveFile = { src, dst ->
                Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
            },
            validateDatabase = { _, _, _, _ -> },
        )

        val opId = UUID.randomUUID()
        collections.install(
            name = "Test pack",
            language = Language.JAPANESE,
            replaces = null,
            operationId = opId,
        ) { stage ->
            stage.writeBytes(byteArrayOf(1, 2, 3, 4))
        }

        assertThat(collections.installed.value).hasSize(1)
        assertThat(collections.installed.value.single().collection.id).isEqualTo(opId.toString())

        collections.remove(opId.toString())
        assertThat(collections.installed.value).isEmpty()
    }
}
