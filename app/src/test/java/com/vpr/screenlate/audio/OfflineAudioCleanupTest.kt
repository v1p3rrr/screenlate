package com.vpr.screenlate.audio

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Test

class OfflineAudioCleanupTest {
    private val dir: File = Files.createTempDirectory("audio-downloads").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `startup orphan sweep deletes unowned partials and states while keeping active pack files`() {
        val activePartial = File(dir, "ja-active.partial").apply { writeText("partial-data") }
        val activeState = File(dir, "ja-active.state").apply { writeText("state-data") }
        val orphanPartial = File(dir, "ja-orphan.partial").apply { writeText("orphan-data") }
        val orphanState = File(dir, "ja-orphan.state").apply { writeText("orphan-state") }
        val unrelated = File(dir, "readme.txt").apply { writeText("keep") }

        OfflineAudioWorker.cleanupOrphanedDownloads(dir, activePackIds = setOf("ja-active"))

        assertThat(activePartial.exists()).isTrue()
        assertThat(activeState.exists()).isTrue()
        assertThat(orphanPartial.exists()).isFalse()
        assertThat(orphanState.exists()).isFalse()
        assertThat(unrelated.exists()).isTrue()
    }
}
