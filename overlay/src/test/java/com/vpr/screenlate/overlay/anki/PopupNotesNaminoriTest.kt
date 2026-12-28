package com.vpr.screenlate.overlay.anki

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.DuplicateMatchKind
import com.vpr.screenlate.core.anki.R as CoreAnkiR
import com.vpr.screenlate.core.anki.naminori.NaminoriError
import com.vpr.screenlate.core.anki.settings.DuplicateBehavior
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.overlay.R
import org.junit.Test

class PopupNotesNaminoriTest {

    @Test
    fun `naminoriDuplicateUiState maps all DuplicateMatchKind values`() {
        assertThat(naminoriDuplicateUiState(DuplicateMatchKind.NAMINORI_EXISTS)).isEqualTo("duplicate_naminori_exists")
        assertThat(naminoriDuplicateUiState(DuplicateMatchKind.OTHER_DECK_ONLY)).isEqualTo("duplicate_other_deck")
        assertThat(naminoriDuplicateUiState(DuplicateMatchKind.CHECK_FAILED)).isEqualTo("duplicate_error")
        assertThat(naminoriDuplicateUiState(DuplicateMatchKind.NONE)).isEqualTo("")
        assertThat(naminoriDuplicateUiState(DuplicateMatchKind.IN_TARGET_DECK)).isEqualTo("")
    }

    @Test
    fun `naminoriErrorStringRes maps every NaminoriError to an appropriate message resource`() {
        assertThat(naminoriErrorStringRes(NaminoriError.Offline)).isEqualTo(CoreAnkiR.string.anki_problem_naminori_offline)
        assertThat(naminoriErrorStringRes(NaminoriError.NoToken)).isEqualTo(CoreAnkiR.string.anki_problem_naminori_no_token)
        assertThat(naminoriErrorStringRes(NaminoriError.Unauthorized)).isEqualTo(CoreAnkiR.string.anki_problem_naminori_token_invalid)
        assertThat(naminoriErrorStringRes(NaminoriError.DeckNotFound)).isEqualTo(CoreAnkiR.string.anki_problem_naminori_deck_missing)
        assertThat(naminoriErrorStringRes(NaminoriError.RateLimited(5))).isEqualTo(R.string.overlay_naminori_error_rate_limited)
        assertThat(naminoriErrorStringRes(NaminoriError.QuotaExceeded)).isEqualTo(R.string.overlay_naminori_error_quota)
        assertThat(naminoriErrorStringRes(NaminoriError.PayloadTooLarge)).isEqualTo(R.string.overlay_naminori_error_too_large)
        assertThat(naminoriErrorStringRes(NaminoriError.Timeout)).isEqualTo(R.string.overlay_naminori_error_timeout)
        assertThat(naminoriErrorStringRes(NaminoriError.NetworkError)).isEqualTo(R.string.overlay_naminori_error_network)
        assertThat(naminoriErrorStringRes(NaminoriError.ServerError(500))).isEqualTo(R.string.overlay_naminori_error_server)
        assertThat(naminoriErrorStringRes(NaminoriError.BadResponse)).isEqualTo(R.string.overlay_naminori_error_server)
    }

    @Test
    fun `activeProfileNoteFlags uses active Naminori profile flags instead of legacy Anki defaults`() {
        val naminori = FlashcardProfile.newNaminori(name = "Naminori").copy(
            duplicateCheck = true,
            duplicateBehavior = DuplicateBehavior.PREVENT,
            screenshotByDefault = true,
            pronunciationColorsInAnki = true,
        )
        val flags = activeProfileNoteFlags(naminori)
        assertThat(flags.configured).isTrue()
        assertThat(flags.duplicateCheck).isTrue()
        assertThat(flags.screenshotByDefault).isTrue()
        assertThat(flags.pronunciationColorsInAnki).isTrue()

        val disabled = naminori.copy(duplicateCheck = false, screenshotByDefault = false, pronunciationColorsInAnki = false)
        assertThat(activeProfileNoteFlags(disabled)).isEqualTo(
            ActiveProfileNoteFlags(
                configured = true,
                duplicateCheck = false,
                duplicateBehavior = DuplicateBehavior.PREVENT,
                screenshotByDefault = false,
                pronunciationColorsInAnki = false,
            ),
        )
        assertThat(activeProfileNoteFlags(null).configured).isFalse()
    }
}
