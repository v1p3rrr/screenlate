package com.vpr.screenlate.overlay

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.NaminoriProfileConfig
import org.junit.Test

class BubbleFlashcardShortcutTest {

    private fun ankiProfile(configured: Boolean = true) = FlashcardProfile(
        id = "anki-1",
        name = "Anki",
        kind = FlashcardProfileKind.ANKI,
        deckId = if (configured) 1L else null,
        deckName = if (configured) "Core" else null,
        modelId = if (configured) 2L else null,
        modelName = if (configured) "Basic" else null,
        fields = if (configured) mapOf("Front" to "{expression}") else emptyMap(),
    )

    private fun naminoriProfile(configured: Boolean = true) = FlashcardProfile(
        id = "naminori-1",
        name = "Naminori",
        kind = FlashcardProfileKind.NAMINORI,
        naminori = NaminoriProfileConfig(
            deckId = if (configured) "deck-1" else null,
            deckName = if (configured) "Core" else null,
            wordTemplate = if (configured) "{expression}" else "",
        ),
    )

    @Test
    fun `active Anki profile shows last Anki note when present and never Naminori`() {
        assertThat(
            resolveBubbleFlashcardShortcut(
                activeProfile = ankiProfile(),
                hasLastAnkiNote = true,
                hasNaminoriToken = true,
                hasNaminoriApp = true,
                offline = false,
            ),
        ).isEqualTo(BubbleFlashcardShortcut.LAST_ANKI_NOTE)

        assertThat(
            resolveBubbleFlashcardShortcut(
                activeProfile = ankiProfile(),
                hasLastAnkiNote = false,
                hasNaminoriToken = true,
                hasNaminoriApp = true,
                offline = false,
            ),
        ).isEqualTo(BubbleFlashcardShortcut.NONE)
    }

    @Test
    fun `active configured Naminori profile with token always shows Naminori shortcut respecting app and offline state`() {
        assertThat(
            resolveBubbleFlashcardShortcut(
                activeProfile = naminoriProfile(configured = true),
                hasLastAnkiNote = true,
                hasNaminoriToken = true,
                hasNaminoriApp = true,
                offline = true,
            ),
        ).isEqualTo(BubbleFlashcardShortcut.OPEN_NAMINORI_APP)

        assertThat(
            resolveBubbleFlashcardShortcut(
                activeProfile = naminoriProfile(configured = true),
                hasLastAnkiNote = false,
                hasNaminoriToken = true,
                hasNaminoriApp = false,
                offline = false,
            ),
        ).isEqualTo(BubbleFlashcardShortcut.OPEN_NAMINORI_WEB)

        assertThat(
            resolveBubbleFlashcardShortcut(
                activeProfile = naminoriProfile(configured = true),
                hasLastAnkiNote = true,
                hasNaminoriToken = true,
                hasNaminoriApp = false,
                offline = true,
            ),
        ).isEqualTo(BubbleFlashcardShortcut.NONE)
    }

    @Test
    fun `tokenless or unconfigured Naminori profile shows no shortcut`() {
        assertThat(
            resolveBubbleFlashcardShortcut(
                activeProfile = FlashcardProfile.newNaminori(),
                hasLastAnkiNote = true,
                hasNaminoriToken = false,
                hasNaminoriApp = true,
                offline = false,
            ),
        ).isEqualTo(BubbleFlashcardShortcut.NONE)

        assertThat(
            resolveBubbleFlashcardShortcut(
                activeProfile = naminoriProfile(configured = false),
                hasLastAnkiNote = true,
                hasNaminoriToken = true,
                hasNaminoriApp = true,
                offline = false,
            ),
        ).isEqualTo(BubbleFlashcardShortcut.NONE)
    }

    @Test
    fun `no active profile falls back to last Anki note only`() {
        assertThat(
            resolveBubbleFlashcardShortcut(
                activeProfile = null,
                hasLastAnkiNote = true,
                hasNaminoriToken = true,
                hasNaminoriApp = true,
                offline = false,
            ),
        ).isEqualTo(BubbleFlashcardShortcut.LAST_ANKI_NOTE)

        assertThat(
            resolveBubbleFlashcardShortcut(
                activeProfile = null,
                hasLastAnkiNote = false,
                hasNaminoriToken = true,
                hasNaminoriApp = true,
                offline = false,
            ),
        ).isEqualTo(BubbleFlashcardShortcut.NONE)
    }
}
