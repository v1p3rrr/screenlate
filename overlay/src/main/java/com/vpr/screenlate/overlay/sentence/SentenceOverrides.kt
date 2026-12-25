package com.vpr.screenlate.overlay.sentence

import com.vpr.screenlate.core.anki.note.ExtractedSentence
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.note.SourceSpan

/** Identifies an auto-extracted sentence within a specific scan and layout version. */
data class SentenceKey(
    val scanId: Int,
    val layoutId: Long,
    val paragraphIndex: Int,
    val originalStart: Int,
    val originalEnd: Int,
)

/** User-edited sentence stored for a [SentenceKey] during the current scan. */
sealed interface SentenceOverride {
    val text: String

    /** Boundary expansion or shrinking stored as stable source endpoints in the layout. */
    data class Boundaries(val span: SourceSpan, override val text: String) : SentenceOverride

    /** Manually edited single-line sentence text. */
    data class Manual(override val text: String) : SentenceOverride
}

/** Resolved sentence for the active lookup view, reflecting any committed override. */
data class EffectiveSentence(
    val key: SentenceKey,
    val extracted: ExtractedSentence,
    val sentence: Sentence,
    val isModified: Boolean,
    val override: SentenceOverride?,
    val wordStartOffset: Int?,
    val wordFound: Boolean,
)

/**
 * In-memory per-scan store of edited sentences. Cleared on scan close, new scan, or language change.
 * Never persisted across process death and never logged.
 */
class SentenceOverrides {
    private val overrides = HashMap<SentenceKey, SentenceOverride>()

    /** Monotonic revision incremented only when a committed edit changes or removes stored state. */
    var revision: Long = 0L
        private set

    operator fun get(key: SentenceKey): SentenceOverride? = overrides[key]

    /** Stores [override] for [key]; returns true only if the stored value changed. */
    fun put(key: SentenceKey, override: SentenceOverride): Boolean {
        if (overrides[key] == override) return false
        overrides[key] = override
        revision++
        return true
    }

    /** Removes any override for [key]; returns true only if an override existed. */
    fun remove(key: SentenceKey): Boolean {
        if (overrides.remove(key) == null) return false
        revision++
        return true
    }

    /** Clears all overrides for the ended scan. */
    fun clear() {
        if (overrides.isNotEmpty()) {
            overrides.clear()
            revision++
        }
    }
}
