package com.vpr.screenlate.overlay.sentence

import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.anki.note.SourceSpan
import com.vpr.screenlate.core.common.Language

/**
 * Pure state machine backing [com.vpr.screenlate.overlay.ui.SentenceEditorOverlay].
 *
 * Separates the original auto-extracted OCR sentence, the last saved [initialOverride], and the in-progress draft so
 * reopen, Reset, Back-to-boundaries confirmation, dirty checks, and no-op commits are deterministic and unit-testable.
 */
class SentenceEditorState(
    val session: SentenceSegments.Session,
    val initialOverride: SentenceOverride?,
) {
    enum class Phase { BOUNDARIES, MANUAL }

    data class Validation(
        val charCount: Int,
        val isEmpty: Boolean,
        val isTooLong: Boolean,
        val wordMissing: Boolean,
    ) {
        val canDone: Boolean get() = !isEmpty && !isTooLong
    }

    sealed interface CommitResult {
        data object Invalid : CommitResult
        data object NoOp : CommitResult
        data object ResetToAuto : CommitResult
        data class Apply(val override: SentenceOverride) : CommitResult
    }

    val language: Language get() = session.language

    private val initialPhase: Phase = if (initialOverride is SentenceOverride.Manual) Phase.MANUAL else Phase.BOUNDARIES
    private val openedSpan: SourceSpan = session.currentSpan
    private val openedText: String = (initialOverride as? SentenceOverride.Manual)?.text ?: session.assemble().sentence.text
    private var userMutated: Boolean = false

    var phase: Phase = initialPhase
        private set

    var manualText: String = (initialOverride as? SentenceOverride.Manual)?.text.orEmpty()
        private set

    private var manualOriginText: String = manualText
    private var boundariesBeforeManual: SourceSpan = session.currentSpan

    val canReset: Boolean
        get() = when (phase) {
            Phase.BOUNDARIES -> !session.isAtDefault
            Phase.MANUAL -> true
        }

    /** True when switching back from manual typing to Phase 1 would discard manual differences. */
    val needsBackToBoundariesConfirmation: Boolean
        get() {
            if (phase != Phase.MANUAL) return false
            val normalized = SentenceSegments.normalizeManualText(manualText, language)
            return normalized != session.assemble().sentence.text
        }

    /** True when tapping Reset would discard unsaved manual edits. */
    val needsResetConfirmation: Boolean
        get() = phase == Phase.MANUAL && needsBackToBoundariesConfirmation

    /** True when closing without tapping Done would discard unsaved changes in this editing session. */
    val isDirty: Boolean
        get() {
            if (!userMutated && session.currentSpan == openedSpan &&
                (phase == initialPhase || manualText == openedText)
            ) {
                return false
            }
            if (phase == Phase.BOUNDARIES && initialPhase == Phase.BOUNDARIES && session.currentSpan == openedSpan) {
                return false
            }
            if (phase == Phase.MANUAL && session.currentSpan == openedSpan && manualText == openedText) {
                return false
            }
            return when (commitResult()) {
                CommitResult.NoOp -> false
                CommitResult.Invalid, CommitResult.ResetToAuto, is CommitResult.Apply -> true
            }
        }

    fun validation(): Validation = when (phase) {
        Phase.BOUNDARIES -> {
            val assembled = session.assemble()
            val text = assembled.sentence.text
            Validation(
                charCount = text.length,
                isEmpty = !SentenceSegments.isMeaningfulText(text),
                isTooLong = text.length > SentenceSegments.MAX_SENTENCE_CHARS,
                wordMissing = !assembled.wordFound,
            )
        }
        Phase.MANUAL -> {
            val normalized = SentenceSegments.normalizeManualText(manualText, language)
            val empty = !SentenceSegments.isMeaningfulText(normalized)
            val tooLong = normalized.length > SentenceSegments.MAX_SENTENCE_CHARS
            val wordMissing = if (empty) {
                false
            } else {
                !SentenceSegments.resolveManualSentence(
                    rawInput = normalized,
                    originalBody = session.extracted.sentence.body,
                    expectedOffset = session.extracted.sentence.prefix.length,
                    language = language,
                ).wordFound
            }
            Validation(
                charCount = normalized.length,
                isEmpty = empty,
                isTooLong = tooLong,
                wordMissing = wordMissing,
            )
        }
    }

    fun enterManualMode() {
        if (phase == Phase.MANUAL) return
        boundariesBeforeManual = session.currentSpan
        val assembled = session.assemble().sentence.text
        manualText = assembled
        manualOriginText = assembled
        phase = Phase.MANUAL
    }

    fun updateManualText(text: String) {
        if (phase != Phase.MANUAL) return
        if (text != manualText) userMutated = true
        manualText = text
    }

    /** Discards manual text and returns to Phase 1 using the boundaries from before entering Phase 2 (or auto). */
    fun backToBoundaries() {
        if (phase != Phase.MANUAL) return
        userMutated = true
        // Reopening from a saved manual override sets boundariesBeforeManual to defaultSpan; session is already there.
        if (session.currentSpan != boundariesBeforeManual) {
            session.resetToDefault()
        }
        phase = Phase.BOUNDARIES
        manualText = ""
        manualOriginText = ""
    }

    /** Resets the draft to the auto-extracted OCR sentence (applied only when Done is tapped). */
    fun resetToAuto() {
        userMutated = true
        session.resetToDefault()
        boundariesBeforeManual = session.defaultSpan
        phase = Phase.BOUNDARIES
        manualText = ""
        manualOriginText = ""
    }

    fun commitResult(): CommitResult {
        val check = validation()
        if (!check.canDone) return CommitResult.Invalid
        return when (phase) {
            Phase.BOUNDARIES -> {
                if (session.isAtDefault) {
                    if (initialOverride == null) CommitResult.NoOp else CommitResult.ResetToAuto
                } else {
                    val assembled = session.assemble()
                    val candidate = SentenceOverride.Boundaries(assembled.span, assembled.sentence.text)
                    if (initialOverride == candidate) CommitResult.NoOp else CommitResult.Apply(candidate)
                }
            }
            Phase.MANUAL -> {
                val normalized = SentenceSegments.normalizeManualText(manualText, language)
                val autoNormalized = SentenceSegments.normalizeManualText(session.extracted.sentence.text, language)
                if (normalized == session.extracted.sentence.text || normalized == autoNormalized) {
                    if (initialOverride == null) CommitResult.NoOp else CommitResult.ResetToAuto
                } else if (initialOverride is SentenceOverride.Boundaries && normalized == initialOverride.text) {
                    // Opening manual mode from a saved boundary override and committing without editing keeps Boundaries.
                    CommitResult.NoOp
                } else if (!session.isAtDefault && manualText == manualOriginText && normalized == session.assemble().sentence.text) {
                    val assembled = session.assemble()
                    val candidate = SentenceOverride.Boundaries(assembled.span, assembled.sentence.text)
                    if (initialOverride == candidate) CommitResult.NoOp else CommitResult.Apply(candidate)
                } else {
                    val candidate = SentenceOverride.Manual(normalized)
                    if (initialOverride == candidate) CommitResult.NoOp else CommitResult.Apply(candidate)
                }
            }
        }
    }
}
