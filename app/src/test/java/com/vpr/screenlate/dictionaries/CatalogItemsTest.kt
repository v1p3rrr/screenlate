package com.vpr.screenlate.dictionaries

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogItemsTest {
    private fun entry(title: String) = CatalogEntry(
        id = title, title = title, installedTitle = title, kind = DictionaryKind.TERM, sourceLanguage = "ja",
        downloadUrl = "https://example.org/$title.zip",
    )

    private fun dictionary(title: String) = DictionaryEntity(
        title = title, revision = "1", kind = DictionaryKind.TERM, sourceLanguage = "ja", targetLanguage = "en",
        frequencyMode = null, enabled = true, priority = 0, directory = "d", termCount = 1, frequencyCount = 0,
        pitchCount = 0, kanjiCount = 0, mediaCount = 0, isUpdatable = false, indexUrl = null, downloadUrl = null,
        author = null, url = null, description = null, attribution = null, bundled = false, importedAt = 0,
    )

    private fun task(name: String, state: ImportTask.State, percent: Int? = null) =
        ImportTask(UUID.randomUUID(), name, state, percent, titles = emptyList(), error = null)

    @Test
    fun `catalog sections reuse unchanged matches while applying current progress and replacement jobs`() {
        val a = entry("A").copy(targetLanguage = "en")
        val b = entry("B").copy(targetLanguage = "ru")
        val first = task("A", ImportTask.State.DOWNLOADING, 10)
        val second = task("B", ImportTask.State.DOWNLOADING, 30)
        val sections = CatalogSections()
        fun show(vararg tasks: ImportTask) =
            sections.show(listOf(a, b), emptyList(), tasks.toList(), Language.JAPANESE).single()
                .sections.associateBy { it.targetLanguage }

        val initial = show(first, second)
        val tick = first.copy(percent = 20)
        val progressed = show(tick, second)
        assertSame(initial.getValue("ru"), progressed.getValue("ru"))
        assertEquals(tick, progressed.getValue("en").items.single().task)

        val replacement = task("A", ImportTask.State.QUEUED)
        assertEquals(replacement, show(second, replacement).getValue("en").items.single().task)
        val done = replacement.copy(state = ImportTask.State.SUCCEEDED)
        assertNull(show(second, done).getValue("en").items.single().task)
    }

    @Test
    fun `an entry gets its unfinished import, finished ones are left out`() {
        val downloading = task("A", ImportTask.State.DOWNLOADING, 40)
        val items = catalogItems(
            entries = listOf(entry("A"), entry("B"), entry("C")),
            dictionaries = listOf(dictionary("B")),
            tasks = listOf(downloading, task("B", ImportTask.State.SUCCEEDED), task("C", ImportTask.State.FAILED)),
        )

        assertEquals(downloading, items[0].task)
        assertFalse(items[0].installed)
        assertNull(items[1].task)
        assertTrue(items[1].installed)
        assertNull(items[2].task)
    }

    @Test
    fun `an update of an installed dictionary shows on its entry too`() {
        // Updates are named after the installed dictionary, whose title differs from the entry's.
        val entry = entry("Wiktionary (ja–en)").copy(installedTitle = "wty-ja-en")
        val update = task("wty-ja-en", ImportTask.State.QUEUED)
        val item = catalogItems(listOf(entry), listOf(dictionary("wty-ja-en")), listOf(update)).single()

        assertTrue(item.installed)
        assertEquals(update, item.task)
    }

    @Test
    fun `an old copy that cannot update itself is offered the current build, the replacement shows on its entry`() {
        val entry = entry("JMdict").copy(installedTitle = "JMdict [", oldTitles = listOf("JMdict"), indexUrl = "https://example.org/i.json")
        val old = dictionary("JMdict")
        val item = catalogItems(listOf(entry), listOf(old), emptyList()).single()

        assertFalse(item.installed)
        assertEquals(old, item.outdated)

        val replacing = task("JMdict", ImportTask.State.DOWNLOADING)
        assertEquals(replacing, catalogItems(listOf(entry), listOf(old), listOf(replacing)).single().task)

        // Next to a current copy the old one is left alone.
        val current = dictionary("JMdict [2026-10-01]").copy(isUpdatable = true, indexUrl = "https://example.org/i.json")
        val both = catalogItems(listOf(entry), listOf(old, current), emptyList()).single()
        assertTrue(both.installed)
        assertNull(both.outdated)
    }

    @Test
    fun `the ring is empty while queued, fills with a known percent and spins otherwise`() {
        assertEquals(0f, ringProgress(task("A", ImportTask.State.QUEUED, 30)))
        assertEquals(0.45f, ringProgress(task("A", ImportTask.State.DOWNLOADING, 45))!!, 0.0001f)
        assertEquals(1f, ringProgress(task("A", ImportTask.State.CONVERTING, 130))!!, 0.0001f)
        assertNull(ringProgress(task("A", ImportTask.State.DOWNLOADING)))
        assertNull(ringProgress(task("A", ImportTask.State.IMPORTING)))
    }

    @Test
    fun `a pinned catalog entry with a newer revision marks the installed copy outdated`() {
        val bkrs = entry("BKRS (zh–ru)").copy(
            installedTitle = "BKRS",
            sourceLanguage = "zh",
            sha256 = "a".repeat(64),
            revision = "2026-12-07",
        )
        val old = dictionary("BKRS").copy(sourceLanguage = "zh", revision = "2026-05-01")
        val outdatedItem = catalogItems(listOf(bkrs), listOf(old), emptyList()).single()

        assertFalse(outdatedItem.installed)
        assertEquals(old, outdatedItem.outdated)

        val replacing = task("BKRS", ImportTask.State.DOWNLOADING)
        assertEquals(replacing, catalogItems(listOf(bkrs), listOf(old), listOf(replacing)).single().task)

        val current = dictionary("BKRS").copy(sourceLanguage = "zh", revision = "2026-12-07")
        val currentItem = catalogItems(listOf(bkrs), listOf(current), emptyList()).single()
        assertTrue(currentItem.installed)
        assertNull(currentItem.outdated)
    }
}
