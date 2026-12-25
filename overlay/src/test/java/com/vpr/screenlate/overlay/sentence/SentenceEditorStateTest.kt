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

    @Test
    fun reopeningBoundariesAndEnteringManualWithoutTypingIsCleanNoOp() {
        val initial = makeState()
        assertThat(initial.session.expandStart()).isTrue()
        val saved = (initial.commitResult() as SentenceEditorState.CommitResult.Apply).override as SentenceOverride.Boundaries

        val reopened = makeState(initialOverride = saved)
        assertThat(reopened.phase).isEqualTo(SentenceEditorState.Phase.BOUNDARIES)
        assertThat(reopened.canReset).isTrue()
        reopened.enterManualMode()
        assertThat(reopened.isDirty).isFalse()
        assertThat(reopened.commitResult()).isEqualTo(SentenceEditorState.CommitResult.NoOp)

        // Reset in Phase 1 disables canReset once back at default boundaries.
        reopened.backToBoundaries()
        reopened.resetToAuto()
        assertThat(reopened.canReset).isFalse()
        assertThat(reopened.commitResult()).isEqualTo(SentenceEditorState.CommitResult.ResetToAuto)
    }

    @Test
    fun expandingBoundariesThenEnteringManualWithoutTypingKeepsBoundariesOverride() {
        val state = makeState()
        assertThat(state.session.expandStart()).isTrue()
        state.enterManualMode()
        val result = state.commitResult()
        assertThat(result).isInstanceOf(SentenceEditorState.CommitResult.Apply::class.java)
        val applied = (result as SentenceEditorState.CommitResult.Apply).override
        assertThat(applied).isInstanceOf(SentenceOverride.Boundaries::class.java)
        assertThat(applied.text).isEqualTo("First sentence. Second sentence.")
    }

    @Test
    fun reopeningShrunkBoundariesOnDifferentWordInSameSentenceIsNotDirtyOnOpen() {
        val para = "朝、昼、夜。"
        val morning = makeState(paragraphs = listOf(para), targetIndex = 0, word = "朝", language = Language.JAPANESE)
        assertThat(morning.session.shrinkEnd()).isTrue()
        assertThat(morning.session.shrinkEnd()).isTrue()
        val shrunk = (morning.commitResult() as SentenceEditorState.CommitResult.Apply).override as SentenceOverride.Boundaries
        assertThat(shrunk.text).isEqualTo("朝、")

        // Moving aim to 夜 snaps preview to include 夜 without falsely marking the untouched dialog dirty.
        val night = makeState(
            paragraphs = listOf(para),
            targetIndex = 0,
            word = "夜",
            language = Language.JAPANESE,
            initialOverride = shrunk,
        )
        assertThat(night.isDirty).isFalse()
    }

    @Test
    fun oversizedAutoSentenceEnteringPhase2WithoutTypingIsNotDirty() {
        val huge = "word " + "a".repeat(SentenceSegments.MAX_SENTENCE_CHARS + 50)
        val state = makeState(paragraphs = listOf(huge), targetIndex = 0, word = "word", language = Language.ENGLISH)
        assertThat(state.validation().isTooLong).isTrue()
        assertThat(state.isDirty).isFalse()
        state.enterManualMode()
        assertThat(state.isDirty).isFalse()
    }

    @Test
    fun autoLoadOnEdgeExpandDirectSegmentToggleAndCaseInsensitiveManualCloze() {
        val paragraphs = listOf("Far before.", "Near before.", "Before one.", "Target word here.", "After one.", "Near after.", "Far after.")
        val state = makeState(paragraphs = paragraphs, targetIndex = 3, word = "word")
        // Initial radius is ±2 (indices 1..5). Expanding start 3 times auto-loads paragraph 0.
        assertThat(state.session.loadedStartListIndex).isEqualTo(1)
        assertThat(state.session.expandStartOrLoad()).isTrue() // includes para 2
        assertThat(state.session.expandStartOrLoad()).isTrue() // includes para 1
        assertThat(state.session.canExpandStart).isFalse()
        assertThat(state.session.canExpandStartOrLoad).isTrue()
        assertThat(state.session.expandStartOrLoad()).isTrue() // auto-loads para 0 and includes it!
        assertThat(state.session.loadedStartListIndex).isEqualTo(0)
        assertThat(state.session.assemble().sentence.text).startsWith("Far before.")

        // Direct segment tap shrinks outer edge and expands to tapped segment.
        val beforeStart = state.session.selectedStartSeg
        assertThat(state.session.toggleSegment(beforeStart)).isTrue()
        assertThat(state.session.selectedStartSeg).isEqualTo(beforeStart + 1)

        // Manual mode Reset confirmation and case-insensitive cloze matching on capitalization edit.
        state.enterManualMode()
        assertThat(state.needsResetConfirmation).isFalse()
        state.updateManualText("Word here.")
        assertThat(state.needsResetConfirmation).isTrue()
        assertThat(state.validation().wordMissing).isFalse()
        val resolved = SentenceSegments.resolveManualSentence("Word here.", "word", 7, Language.ENGLISH)
        assertThat(resolved.wordFound).isTrue()
        assertThat(resolved.sentence.body).isEqualTo("Word")
        assertThat(resolved.sentence.text).isEqualTo("Word here.")
    }

    @Test
    fun hugeParagraphOnOneSideDoesNotBlockLoadingOppositeSide() {
        val paragraphs = listOf(
            "Tiny far before.",
            "Near before 1.",
            "Near before 2.",
            "Target word.",
            "x".repeat(SentenceSegments.MAX_PREVIEW_CHARS + 500),
        )
        val state = makeState(paragraphs = paragraphs, targetIndex = 3, word = "word")
        // Right side exceeds MAX_PREVIEW_CHARS, yet left side can still load paragraph 0!
        assertThat(state.session.canLoadMoreBefore).isTrue()
        assertThat(state.session.loadMoreBefore()).isTrue()
        assertThat(state.session.loadedStartListIndex).isEqualTo(0)
    }

    @Test
    fun nbspOnlyNeighborIsSkippedDuringAutoLoadExpand() {
        val paragraphs = listOf(
            "Far before.",
            "\u00A0\u200B",
            "Near before.",
            "Target word.",
            "Near after.",
            "\u00A0",
            "Far after.",
        )
        val state = makeState(paragraphs = paragraphs, targetIndex = 3, word = "word")
        assertThat(state.session.expandStartOrLoad()).isTrue() // Near before.
        assertThat(state.session.expandStartOrLoad()).isTrue() // skips NBSP-only index 1 and loads Far before.
        assertThat(state.session.assemble().sentence.text).startsWith("Far before.")

        assertThat(state.session.expandEndOrLoad()).isTrue() // Near after.
        assertThat(state.session.expandEndOrLoad()).isTrue() // skips NBSP-only index 5 and loads Far after.
        assertThat(state.session.assemble().sentence.text).endsWith("Far after.")
    }

    @Test
    fun oversizedAutoSentenceEditedAndRevertedIsClean() {
        val huge = "word " + "a".repeat(SentenceSegments.MAX_SENTENCE_CHARS + 50)
        val state = makeState(paragraphs = listOf(huge), targetIndex = 0, word = "word", language = Language.ENGLISH)
        state.enterManualMode()
        state.updateManualText("$huge!")
        assertThat(state.isDirty).isTrue()
        state.updateManualText(huge)
        assertThat(state.isDirty).isFalse()
        state.backToBoundaries()
        assertThat(state.isDirty).isFalse()
    }

    @Test
    fun resettingSavedManualOverrideAndReenteringTextTabRemainsDirty() {
        val saved = SentenceOverride.Manual("Edited Second sentence.")
        val state = makeState(initialOverride = saved)
        assertThat(state.isDirty).isFalse()

        state.resetToAuto()
        assertThat(state.phase).isEqualTo(SentenceEditorState.Phase.BOUNDARIES)
        assertThat(state.isDirty).isTrue()

        // Returning to Text tab now holds the reset auto text, which differs from the saved manual override.
        state.enterManualMode()
        assertThat(state.manualText).isEqualTo("Second sentence.")
        assertThat(state.commitResult()).isEqualTo(SentenceEditorState.CommitResult.ResetToAuto)
        assertThat(state.isDirty).isTrue()
    }
}
