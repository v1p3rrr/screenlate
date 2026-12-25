package com.vpr.screenlate.overlay.sentence

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.note.ContextParagraph
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.common.Language
import org.junit.Test

class SentenceEditorStateTest {

    private fun makeState(
        paragraphs: List<String> = listOf("First sentence.", "Second sentence.", "Third sentence."),
        targetIndex: Int = 1,
        word: String = "Second",
        language: Language = Language.ENGLISH,
        initialOverride: SentenceOverride? = null,
    ): SentenceEditorState {
        val text = paragraphs[targetIndex]
        val start = text.indexOf(word)
        val extracted = Sentence.extractWithRanges(text, start, word.length, language)
        val context = paragraphs.mapIndexed { i, p -> ContextParagraph(i, p) }
        val initialSpan = (initialOverride as? SentenceOverride.Boundaries)?.span
        val session = SentenceSegments.Session(context, targetIndex, extracted, language, initialSpan = initialSpan)
        return SentenceEditorState(session, initialOverride)
    }

    @Test
    fun untouchedSessionIsCleanAndCommitsNoOp() {
        val state = makeState()
        assertThat(state.phase).isEqualTo(SentenceEditorState.Phase.BOUNDARIES)
        assertThat(state.isDirty).isFalse()
        assertThat(state.commitResult()).isEqualTo(SentenceEditorState.CommitResult.NoOp)

        // Stepping out and back restores clean state.
        assertThat(state.session.expandStart()).isTrue()
        assertThat(state.isDirty).isTrue()
        assertThat(state.session.shrinkStart()).isTrue()
        assertThat(state.isDirty).isFalse()
        assertThat(state.commitResult()).isEqualTo(SentenceEditorState.CommitResult.NoOp)
    }

    @Test
    fun reopenManualOverrideOpensInPhase2AndSupportsNoOpBackToBoundariesAndReset() {
        val saved = SentenceOverride.Manual("Edited Second sentence.")
        val state = makeState(initialOverride = saved)
        assertThat(state.phase).isEqualTo(SentenceEditorState.Phase.MANUAL)
        assertThat(state.manualText).isEqualTo("Edited Second sentence.")
        assertThat(state.isDirty).isFalse()
        assertThat(state.commitResult()).isEqualTo(SentenceEditorState.CommitResult.NoOp)
        // Switching back to boundaries would discard the saved manual text, so confirmation is required.
        assertThat(state.needsBackToBoundariesConfirmation).isTrue()

        // Confirming Back to boundaries returns to auto boundaries (Phase 1), making draft dirty until Done.
        state.backToBoundaries()
        assertThat(state.phase).isEqualTo(SentenceEditorState.Phase.BOUNDARIES)
        assertThat(state.session.isAtDefault).isTrue()
        assertThat(state.isDirty).isTrue()
        assertThat(state.commitResult()).isEqualTo(SentenceEditorState.CommitResult.ResetToAuto)
    }

    @Test
    fun steppingThenManualEditThenBackToBoundariesReturnsToSteppedBoundaries() {
        val state = makeState()
        assertThat(state.session.expandStart()).isTrue()
        state.enterManualMode()
        assertThat(state.manualText).isEqualTo("First sentence. Second sentence.")
        assertThat(state.needsBackToBoundariesConfirmation).isFalse()

        state.updateManualText("Custom typing")
        assertThat(state.needsBackToBoundariesConfirmation).isTrue()
        assertThat(state.validation().wordMissing).isTrue()
        assertThat(state.validation().canDone).isTrue()

        state.backToBoundaries()
        assertThat(state.phase).isEqualTo(SentenceEditorState.Phase.BOUNDARIES)
        assertThat(state.session.assemble().sentence.text).isEqualTo("First sentence. Second sentence.")

        // Reset restores auto boundaries (still pending Done).
        state.resetToAuto()
        assertThat(state.session.isAtDefault).isTrue()
        assertThat(state.isDirty).isFalse()
        assertThat(state.commitResult()).isEqualTo(SentenceEditorState.CommitResult.NoOp)
    }

    @Test
    fun manualEmptyInvisibleAndOversizeInputDisableDone() {
        val state = makeState()
        state.enterManualMode()

        state.updateManualText("   \u200B\u200E  ")
        assertThat(state.validation().isEmpty).isTrue()
        assertThat(state.validation().canDone).isFalse()
        assertThat(state.commitResult()).isEqualTo(SentenceEditorState.CommitResult.Invalid)
        assertThat(state.isDirty).isTrue()

        state.updateManualText("a".repeat(SentenceSegments.MAX_SENTENCE_CHARS + 1))
        assertThat(state.validation().isTooLong).isTrue()
        assertThat(state.validation().canDone).isFalse()
        assertThat(state.commitResult()).isEqualTo(SentenceEditorState.CommitResult.Invalid)
    }

    @Test
    fun manualEditRestoringAutoTextRemovesOverrideOnDone() {
        val saved = SentenceOverride.Manual("Edited text")
        val state = makeState(initialOverride = saved)
        state.updateManualText("Second sentence.")
        assertThat(state.commitResult()).isEqualTo(SentenceEditorState.CommitResult.ResetToAuto)
    }
}
