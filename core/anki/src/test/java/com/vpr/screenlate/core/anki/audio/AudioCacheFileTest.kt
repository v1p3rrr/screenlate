package com.vpr.screenlate.core.anki.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioCacheFileTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun readersSeeThePreviousWholeClipWhileItsReplacementIsWritten() {
        val file = folder.newFile("pronunciation.mp3").apply { writeText("old whole clip") }
        publishAudioCacheFile(file) { staged ->
            staged.writeText("new")
            assertThat(file.readText()).isEqualTo("old whole clip")
            staged.appendText(" whole clip")
        }
        assertThat(file.readText()).isEqualTo("new whole clip")
        assertThat(folder.root.listFiles()!!.toList()).containsExactly(file)
    }
}
