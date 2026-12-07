package com.vpr.screenlate.dictionary.api.catalog

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import org.junit.Test

class OutdatedCopiesTest {
    private fun entry(id: String, installedTitle: String, indexUrl: String?, oldTitles: List<String> = emptyList()) =
        CatalogEntry(
            id = id, title = id, installedTitle = installedTitle, oldTitles = oldTitles, kind = DictionaryKind.TERM,
            sourceLanguage = "ja", indexUrl = indexUrl, downloadUrl = "https://example.org/$id.zip",
        )

    private fun installed(title: String, indexUrl: String? = null, updatable: Boolean = indexUrl != null) = DictionaryEntity(
        title = title, revision = "1", kind = DictionaryKind.TERM, sourceLanguage = "ja", targetLanguage = null,
        frequencyMode = null, enabled = true, priority = 0, directory = "d", termCount = 1, frequencyCount = 0,
        pitchCount = 0, kanjiCount = 0, mediaCount = 0, isUpdatable = updatable, indexUrl = indexUrl, downloadUrl = null,
        author = null, url = null, description = null, attribution = null, bundled = false, importedAt = 0,
    )

    private val jmdict = entry("jmdict", "JMdict [", "https://example.org/jmdict.json", oldTitles = listOf("JMdict"))

    @Test
    fun `a copy without an update address is outdated while the entry has one`() {
        val old = installed("JMdict")
        assertThat(outdatedCopies(listOf(jmdict), listOf(old))).containsExactly(old, jmdict)
        // A copy that says it updates but names no index cannot update itself either.
        val noIndex = installed("JMdict [2024-01-01]", updatable = true)
        assertThat(outdatedCopies(listOf(jmdict), listOf(noIndex))).containsExactly(noIndex, jmdict)
    }

    @Test
    fun `nothing is outdated next to a copy that updates itself, or without an address in the catalog`() {
        val current = installed("JMdict [2026-10-01]", "https://example.org/jmdict.json")
        assertThat(outdatedCopies(listOf(jmdict), listOf(installed("JMdict"), current))).isEmpty()
        assertThat(outdatedCopies(listOf(jmdict), listOf(current))).isEmpty()
        val kolobok = entry("kolobok", "Колобок", indexUrl = null)
        assertThat(outdatedCopies(listOf(kolobok), listOf(installed("Колобок 400k")))).isEmpty()
    }

    @Test
    fun `old titles match whole or dated, never as a prefix of another dictionary`() {
        assertThat(jmdict.matches(null, "JMdict")).isTrue()
        assertThat(jmdict.matches(null, "JMdict [2024-01-01]")).isTrue()
        assertThat(jmdict.matches(null, "JMdict (Russian)")).isFalse()
        assertThat(jmdict.matches(null, "JMdictExtra")).isFalse()
    }

    @Test
    fun `pinned catalog entry without indexUrl marks only older non-updatable copies outdated`() {
        val pinned = entry("bkrs-zh-ru", "BKRS", indexUrl = null).copy(
            sourceLanguage = "zh",
            targetLanguage = "ru",
            downloadSize = 68_788_355L,
            sha256 = "a".repeat(64),
            revision = "2026-12-07",
        )
        val old = installed("BKRS").copy(sourceLanguage = "zh", revision = "2026-05-01")
        val opaque = installed("BKRS").copy(sourceLanguage = "zh", revision = "v1")
        val current = installed("BKRS").copy(sourceLanguage = "zh", revision = "2026-12-07")
        val newer = installed("BKRS").copy(sourceLanguage = "zh", revision = "2026-12-20")
        val selfUpdating = installed("BKRS", indexUrl = "https://example.org/bkrs.json").copy(sourceLanguage = "zh", revision = "2026-05-01")

        assertThat(outdatedCopies(listOf(pinned), listOf(old))).containsExactly(old, pinned)
        assertThat(outdatedCopies(listOf(pinned), listOf(opaque))).containsExactly(opaque, pinned)
        assertThat(outdatedCopies(listOf(pinned), listOf(current))).isEmpty()
        assertThat(outdatedCopies(listOf(pinned), listOf(newer))).isEmpty()
        assertThat(outdatedCopies(listOf(pinned), listOf(old, current))).isEmpty()
        assertThat(outdatedCopies(listOf(pinned), listOf(selfUpdating))).isEmpty()
    }

    @Test
    fun `built entries, models, and unverified entries never act as pinned outdated replacements`() {
        val sha = "b".repeat(64)
        val unverified = entry("bkrs-zh-ru", "BKRS", indexUrl = null).copy(sha256 = null, revision = "2026-12-07")
        val blankRev = entry("bkrs-zh-ru", "BKRS", indexUrl = null).copy(sha256 = sha, revision = "  ")
        val wordfreq = entry("ru-freq", "Word frequency", indexUrl = null).copy(
            kind = DictionaryKind.FREQUENCY, build = BUILD_WORDFREQ, sha256 = sha, version = "3.2", revision = "wordfreq-3.2-3",
        )
        val corpus = entry("eo-corpus", "Esperanto corpus", indexUrl = null).copy(
            kind = DictionaryKind.FREQUENCY, build = BUILD_CORPUS_COUNTS, sha256 = sha, version = "abc", revision = "corpus-abc-1",
        )
        val forms = entry("is-forms", "BÍN is", indexUrl = null).copy(
            build = BUILD_FORMS, sha256 = sha, revision = "2026-12-07",
        )
        val model = CatalogEntry(
            id = "zh-ocr", title = "Chinese OCR", declaredCategory = CatalogCategory.OCR_MODEL,
            sourceLanguage = "zh", model = "zh-rec", engine = "paddle", version = "5",
            downloadUrl = "https://example.org/zh.zip", sha256 = sha, revision = "5",
        )

        val mirrored = entry("mirrored-dict", "Mirrored", indexUrl = null).copy(
            sha256 = sha, revision = "2026-12-07", mirrorUrl = "https://example.org/mirror.zip",
        )

        assertThat(outdatedCopies(listOf(unverified), listOf(installed("BKRS").copy(revision = "2026-01-01")))).isEmpty()
        assertThat(outdatedCopies(listOf(blankRev), listOf(installed("BKRS").copy(revision = "2026-01-01")))).isEmpty()
        assertThat(outdatedCopies(listOf(wordfreq), listOf(installed("Word frequency").copy(revision = "wordfreq-3.2-2")))).isEmpty()
        assertThat(outdatedCopies(listOf(corpus), listOf(installed("Esperanto corpus").copy(revision = "corpus-old-1")))).isEmpty()
        assertThat(outdatedCopies(listOf(forms), listOf(installed("BÍN is").copy(revision = "2026-01-01")))).isEmpty()
        assertThat(outdatedCopies(listOf(model), listOf(installed("Chinese OCR").copy(revision = "1")))).isEmpty()
        assertThat(outdatedCopies(listOf(mirrored), listOf(installed("Mirrored").copy(revision = "2026-01-01")))).isEmpty()
    }
}
