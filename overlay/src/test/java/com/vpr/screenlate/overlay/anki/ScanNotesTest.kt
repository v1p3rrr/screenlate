package com.vpr.screenlate.overlay.anki

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ScanNotesTest {
    private val taberu = "食べる" to "たべる"
    private val notes = ScanNotes()

    @Test
    fun `a note of the open scan is remembered`() {
        assertThat(notes.add(notes.scan, taberu, listOf(1L))).isTrue()
        assertThat(notes[taberu]).containsExactly(1L)
    }

    @Test
    fun `closing forgets the scan's notes`() {
        notes.add(notes.scan, taberu, listOf(1L))
        notes.close()
        assertThat(notes[taberu]).isNull()
    }

    @Test
    fun `a note that finishes after its scan closed stays out of the next one`() {
        val started = notes.scan
        notes.close()
        assertThat(notes.add(started, taberu, listOf(1L))).isFalse()
        assertThat(notes[taberu]).isNull()
    }

    @Test
    fun `sentence-scoped notes isolate the same term across different sentences`() {
        assertThat(notes.add(notes.scan, taberu, listOf(10L), sentence = "林檎を食べる。")).isTrue()
        assertThat(notes[taberu, "林檎を食べる。"]).containsExactly(10L)
        assertThat(notes[taberu, "パンを食べる。"]).isNull()
        assertThat(notes[taberu, null]).isNull()
    }

    @Test
    fun `notes are isolated across flashcard profiles in the same scan`() {
        assertThat(notes.add(notes.scan, taberu, emptyList(), sentence = null, profileId = "naminori")).isTrue()
        assertThat(notes[taberu, null, "naminori"]).isEmpty()
        assertThat(notes[taberu, null, "anki-1"]).isNull()
        assertThat(notes.add(notes.scan, taberu, listOf(42L), sentence = null, profileId = "anki-1")).isTrue()
        assertThat(notes[taberu, null, "anki-1"]).containsExactly(42L)
        assertThat(notes[taberu, null, "naminori"]).isEmpty()
    }
}
