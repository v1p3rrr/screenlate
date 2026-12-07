package com.vpr.screenlate.dictionaries

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ocr.model.InstalledOcrModel
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryUpdate
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckTest {
    private fun update(title: String) = DictionaryUpdate(
        DictionaryEntity(
            title = title, revision = "1", kind = DictionaryKind.TERM, sourceLanguage = "ja", targetLanguage = "en",
            frequencyMode = null, enabled = true, priority = 0, directory = "d", termCount = 1, frequencyCount = 0,
            pitchCount = 0, kanjiCount = 0, mediaCount = 0, isUpdatable = true, indexUrl = null, downloadUrl = null,
            author = null, url = null, description = null, attribution = null, bundled = false, importedAt = 0,
        ),
        revision = "2",
        downloadUrl = "https://example.org/$title.zip",
    )

    private val a = update("A")
    private val b = update("B")

    @Test
    fun `started updates leave the list`() {
        assertEquals(UpdateCheck(listOf(b)), UpdateCheck(listOf(a, b)).without(listOf(a)))
    }

    @Test
    fun `the check closes once every update has started instead of saying all are up to date`() {
        assertNull(UpdateCheck(listOf(a, b)).without(listOf(a, b)))
        assertNull(UpdateCheck(listOf(a)).without(listOf(a)))
    }

    private fun model(id: String, model: String, version: String, language: String = "ru") = CatalogEntry(
        id, id, installedTitle = id, kind = DictionaryKind.TERM, declaredCategory = CatalogCategory.OCR_MODEL,
        sourceLanguage = language, downloadUrl = "https://example.org/$id.zip", model = model, version = version, engine = "paddle", sha256 = "hash",
    )

    @Test
    fun `an installed model whose catalog entry names another version has an update`() {
        val entries = listOf(model("paddle-cyrillic-ru", "paddle-cyrillic", "2"), model("paddle-detector-ru", "paddle-detector", "1"))
        val installed = listOf(
            InstalledOcrModel("paddle-cyrillic", "1", "paddle", File("c")),
            InstalledOcrModel("paddle-detector", "1", "paddle", File("d")),
            InstalledOcrModel("tesseract-fast-rus", "1", "tesseract", File("t")),
        )
        assertThat(modelUpdates(entries, installed)).containsExactly(ModelUpdate(entries[0], "1"))
    }

    @Test
    fun `a model update names every language that reads with it`() {
        val entries = listOf(
            model("paddle-cyrillic-ru", "paddle-cyrillic", "2"),
            model("paddle-cyrillic-uk", "paddle-cyrillic", "2", language = "uk"),
            model("paddle-cyrillic-be", "paddle-cyrillic", "2", language = "be"),
        )
        val installed = listOf(InstalledOcrModel("paddle-cyrillic", "1", "paddle", File("c")))
        assertThat(modelUpdates(entries, installed).single().languages).containsExactly("ru", "uk", "be").inOrder()
    }

    @Test
    fun `started model updates leave the check too`() {
        val update = ModelUpdate(model("paddle-cyrillic-ru", "paddle-cyrillic", "2"), "1")
        assertEquals(UpdateCheck(emptyList(), listOf(update)), UpdateCheck(listOf(a), listOf(update)).without(listOf(a)))
        assertNull(UpdateCheck(listOf(a), listOf(update)).without(listOf(a), listOf(update)))
    }

    @Test
    fun `integrity check card drops repaired dictionaries and closes once none remain`() {
        val bundledItem = DamagedDictionary(a.dictionary.copy(id = 1L), catalogEntry = null, bundledAvailable = true)
        val personalItem = DamagedDictionary(b.dictionary.copy(id = 2L), catalogEntry = null, bundledAvailable = false)
        val state = IntegrityCheckState.Done(verifiedCount = 3, legacyBaselinedCount = 1, damaged = listOf(bundledItem, personalItem))
        assertThat(state.checkedCount).isEqualTo(6)

        val remaining = state.without(setOf(1L)) as IntegrityCheckState.Done
        assertThat(remaining.damaged).containsExactly(personalItem)
        assertNull(remaining.without(setOf(2L)))
    }

    @Test
    fun `offline mode allows bundled repair while disabling catalog repair`() {
        assertThat(canRepairDictionary(bundledAvailable = true, hasCatalogEntry = false, offlineMode = true)).isTrue()
        assertThat(canRepairDictionary(bundledAvailable = true, hasCatalogEntry = true, offlineMode = true)).isTrue()
        assertThat(canRepairDictionary(bundledAvailable = false, hasCatalogEntry = true, offlineMode = true)).isFalse()
        assertThat(canRepairDictionary(bundledAvailable = false, hasCatalogEntry = true, offlineMode = false)).isTrue()
        assertThat(canRepairDictionary(bundledAvailable = false, hasCatalogEntry = false, offlineMode = false)).isFalse()
    }

    @Test
    fun `integrity check failed state ignores repaired ids`() {
        val failed = IntegrityCheckState.Failed("disk error")
        assertThat(failed.without(setOf(1L, 2L))).isSameInstanceAs(failed)
    }

    @Test
    fun `repairingDictionaryIds gates active bundled and catalog repairs while allowing retry after failures`() {
        val bundledEntity = a.dictionary.copy(id = 1L, title = "BundledDict", bundled = true)
        val catalogByEntryEntity = a.dictionary.copy(id = 2L, title = "InstalledTitle", bundled = false)
        val catalogByNameEntity = a.dictionary.copy(id = 3L, title = "Mueller 7 en-ru", bundled = false)
        val damaged = listOf(bundledEntity, catalogByEntryEntity, catalogByNameEntity)

        val catalogEntry = CatalogEntry(
            id = "cat-2",
            title = "Catalog Display Title",
            installedTitle = "InstalledTitle",
            kind = DictionaryKind.TERM,
            declaredCategory = CatalogCategory.MAIN,
            sourceLanguage = "ja",
            targetLanguage = "en",
            downloadUrl = "https://example.org/cat2.zip",
            sha256 = "hash2",
        )
        val activeTasks = listOf(
            ImportTask(
                id = UUID.randomUUID(),
                name = "",
                state = ImportTask.State.IMPORTING,
                percent = null,
                titles = emptyList(),
                error = null,
                source = DictionaryImportWorker.SOURCE_BUNDLED,
            ),
            ImportTask(
                id = UUID.randomUUID(),
                name = "Catalog Display Title",
                state = ImportTask.State.DOWNLOADING,
                percent = 50,
                titles = emptyList(),
                error = null,
                catalogEntry = "cat-2",
            ),
            ImportTask(
                id = UUID.randomUUID(),
                name = "Mueller 7 en-ru",
                state = ImportTask.State.FAILED,
                percent = null,
                titles = emptyList(),
                error = "network error",
            ),
        )

        val repairing = repairingDictionaryIds(
            damaged = damaged,
            bundledRepairableIds = setOf(1L),
            entries = listOf(catalogEntry),
            tasks = activeTasks,
        )
        assertThat(repairing).containsExactly(1L, 2L)

        // Matching a queued/running download by name also disables duplicate repair taps.
        val runningByName = ImportTask(
            id = UUID.randomUUID(),
            name = "Mueller 7 en-ru",
            state = ImportTask.State.QUEUED,
            percent = null,
            titles = emptyList(),
            error = null,
        )
        assertThat(
            repairingDictionaryIds(damaged, bundledRepairableIds = emptySet(), entries = emptyList(), tasks = listOf(runningByName)),
        ).containsExactly(3L)
    }
}
