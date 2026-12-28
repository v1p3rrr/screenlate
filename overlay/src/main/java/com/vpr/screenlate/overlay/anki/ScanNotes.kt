package com.vpr.screenlate.overlay.anki

/**
 * Notes added during one scan, keyed by term and optional sentence scope (when the first Anki field uses sentence,
 * cloze, or sentence-furigana markers). A note may finish after its scan closed, as docking does not cancel it; its
 * result then stays out of the next scan.
 */
internal class ScanNotes {
    private data class Key(val term: Pair<String, String>, val sentence: String?, val profileId: String)

    private val added = mutableMapOf<Key, List<Long>>()

    /** Changes when the scan closes; a note keeps the value it started with. */
    var scan = 0
        private set

    operator fun get(term: Pair<String, String>, sentence: String? = null, profileId: String = ""): List<Long>? =
        added[Key(term, sentence, profileId)]

    /** Records the notes of [term]; false, recording nothing, when [scan] has closed since. */
    fun add(
        scan: Int,
        term: Pair<String, String>,
        ids: List<Long>,
        sentence: String? = null,
        profileId: String = "",
    ): Boolean {
        if (scan != this.scan) return false
        added[Key(term, sentence, profileId)] = ids
        return true
    }

    fun close() {
        added.clear()
        scan++
    }
}
