package com.vpr.screenlate.dictionary.api.registry

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.dictionary.api.DictionaryEngine
import com.vpr.screenlate.dictionary.api.DictionaryImportException
import com.vpr.screenlate.dictionary.api.DictionaryMetadata
import com.vpr.screenlate.dictionary.api.DictionarySet
import com.vpr.screenlate.dictionary.api.ImportedDictionary
import com.vpr.screenlate.dictionary.api.LookupOptions
import com.vpr.screenlate.dictionary.api.languages.DictionaryLanguageDetector
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

class DictionaryIntegrityTest {
    private val base: File = Files.createTempDirectory("integrity").toFile()
    private val filesDir = File(base, "files").apply { mkdirs() }
    private val noBackupDir = File(base, "no_backup").apply { mkdirs() }
    private val cacheDir = File(base, "cache").apply { mkdirs() }

    @After
    fun tearDown() {
        base.deleteRecursively()
    }

    @Test
    fun `new import writes baseline and quick check catches missing directory, missing file and truncation`(): Unit = runBlocking {
        val dao = FakeDictionaryDao()
        val engine = FakeEngine()
        val storage = DictionaryStorage(filesDir, noBackupDir, cacheDir)
        val repository = DictionaryRepository(
            dao, engine, storage,
            PreferenceDataStoreFactory.create { File(base, "prefs1.preferences_pb") },
            DictionaryLanguageDetector(null),
        )

        val entity = repository.import(fakeArchive("DictA"))
        val dir = storage.directoryOf(entity)
        assertThat(File(dir, DictionaryIntegrityFiles.INTEGRITY_MANIFEST).exists()).isTrue()
        assertThat(repository.missingFiles()).isEmpty()

        // Truncate payload file -> caught by quick check immediately.
        val blobs = File(dir, "blobs.bin")
        val original = blobs.readBytes()
        blobs.writeBytes(original.copyOf(original.size - 1))
        assertThat(repository.missingFiles().map { it.id }).containsExactly(entity.id)

        // Restore full bytes -> clean; remove one payload file inside nonempty dir -> caught by quick check.
        blobs.writeBytes(original)
        assertThat(repository.missingFiles()).isEmpty()
        File(dir, "hash.table").delete()
        assertThat(repository.missingFiles().map { it.id }).containsExactly(entity.id)

        // Delete entire directory -> caught by quick check.
        dir.deleteRecursively()
        assertThat(repository.missingFiles().map { it.id }).containsExactly(entity.id)
    }

    @Test
    fun `full verification catches same-size tamper, marks directory failed, and isolates it from working dictionaries`(): Unit = runBlocking {
        val dao = FakeDictionaryDao()
        val engine = FakeEngine()
        val storage = DictionaryStorage(filesDir, noBackupDir, cacheDir)
        val repository = DictionaryRepository(
            dao, engine, storage,
            PreferenceDataStoreFactory.create { File(base, "prefs2.preferences_pb") },
            DictionaryLanguageDetector(null),
        )

        val broken = repository.import(fakeArchive("BrokenDict", blobsContent = "abcdef"))
        val healthy = repository.import(fakeArchive("HealthyDict", blobsContent = "123456"))
        repository.hasTermDictionaries(Language.ENGLISH)

        // Same-size 1-byte modification keeps size identical -> quick check skips hashing, full verify catches it.
        val brokenDir = storage.directoryOf(broken)
        File(brokenDir, "blobs.bin").writeBytes("Abcdef".encodeToByteArray())
        assertThat(repository.missingFiles()).isEmpty()

        val summary = repository.verifyIntegrity()
        assertThat(summary.verifiedCount).isEqualTo(1)
        assertThat(summary.legacyBaselinedCount).isEqualTo(0)
        assertThat(summary.damaged.map { it.id }).containsExactly(broken.id)

        // Now quick checks and load() isolate only the broken dictionary while healthy stays loaded.
        assertThat(repository.missingFiles().map { it.id }).containsExactly(broken.id)
        val loadedTerms = repository.withLookup(Language.ENGLISH) { it.termDictionaries }
        assertThat(loadedTerms).containsExactly(healthy.title)
    }

    @Test
    fun `legacy install passes structural verification, records baseline, and fails cleanly when corrupted`(): Unit = runBlocking {
        val dao = FakeDictionaryDao()
        val engine = FakeEngine()
        val storage = DictionaryStorage(filesDir, noBackupDir, cacheDir)
        val repository = DictionaryRepository(
            dao, engine, storage,
            PreferenceDataStoreFactory.create { File(base, "prefs3.preferences_pb") },
            DictionaryLanguageDetector(null),
        )

        val legacyGoodDir = File(storage.root, "legacy-good").apply {
            mkdirs()
            writeCompleteLayout(this, "blobs-ok")
        }
        val legacyBadDir = File(storage.root, "legacy-bad").apply {
            mkdirs()
            File(this, "blobs.bin").writeText("x")
        }
        val goodId = dao.insert(entity("LegacyGood", "legacy-good"))
        val badId = dao.insert(entity("LegacyBad", "legacy-bad"))

        val firstScan = repository.verifyIntegrity()
        assertThat(firstScan.verifiedCount).isEqualTo(0)
        assertThat(firstScan.legacyBaselinedCount).isEqualTo(1)
        assertThat(firstScan.damaged.map { it.id }).containsExactly(badId)
        assertThat(File(legacyGoodDir, DictionaryIntegrityFiles.INTEGRITY_MANIFEST).exists()).isTrue()
        assertThat(File(legacyBadDir, DictionaryIntegrityFiles.INTEGRITY_MANIFEST).exists()).isFalse()

        // Second scan validates the legacy install using the recorded SHA-256 baseline.
        File(legacyGoodDir, "blobs.bin").writeBytes("Blobs-ok".encodeToByteArray())
        val secondScan = repository.verifyIntegrity()
        assertThat(secondScan.verifiedCount).isEqualTo(0)
        assertThat(secondScan.legacyBaselinedCount).isEqualTo(0)
        assertThat(secondScan.damaged.map { it.id }).containsExactly(goodId, badId)
    }

    @Test
    fun `failed replacement retains existing working dictionary copy`(): Unit = runBlocking {
        val dao = FakeDictionaryDao()
        val engine = FakeEngine()
        val storage = DictionaryStorage(filesDir, noBackupDir, cacheDir)
        val repository = DictionaryRepository(
            dao, engine, storage,
            PreferenceDataStoreFactory.create { File(base, "prefs4.preferences_pb") },
            DictionaryLanguageDetector(null),
        )

        val existing = repository.import(fakeArchive("WorkingDict"))
        val oldDir = storage.directoryOf(existing)
        repository.setEnabled(existing.id, enabled = true)

        engine.failVerifyOnNextImport = true
        assertThrows(DictionaryImportException::class.java) {
            runBlocking { repository.import(fakeArchive("WorkingDict"), replaces = existing.id) }
        }

        val stillThere = dao.get(existing.id)
        assertThat(stillThere?.directory).isEqualTo(existing.directory)
        assertThat(oldDir.isDirectory).isTrue()
        assertThat(repository.missingFiles()).isEmpty()
    }

    @Test
    fun `failed reload during replacement restores registry entity and directory`(): Unit = runBlocking {
        val dao = FakeDictionaryDao()
        val engine = FakeEngine()
        val storage = DictionaryStorage(filesDir, noBackupDir, cacheDir)
        val repository = DictionaryRepository(
            dao, engine, storage,
            PreferenceDataStoreFactory.create { File(base, "prefs5.preferences_pb") },
            DictionaryLanguageDetector(null),
        )

        val existing = repository.import(fakeArchive("WorkingDict", blobsContent = "v1"))
        val collided = repository.import(fakeArchive("CollisionTarget", blobsContent = "collided"))
        val oldDir = storage.directoryOf(existing)
        repository.withLookup(Language.ENGLISH) { }

        engine.failNextLoad = true
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.import(fakeArchive("CollisionTarget", blobsContent = "v2"), replaces = existing.id) }
        }

        assertThat(dao.get(existing.id)?.directory).isEqualTo(existing.directory)
        assertThat(dao.get(existing.id)?.title).isEqualTo(existing.title)
        assertThat(dao.get(collided.id)?.directory).isEqualTo(collided.directory)
        assertThat(oldDir.isDirectory).isTrue()
        assertThat(storage.directoryOf(collided).isDirectory).isTrue()
        assertThat(storage.root.listFiles().orEmpty().filter { it.isDirectory && it.name != ".staging" }.map { it.name })
            .containsExactly(existing.directory, collided.directory)
        assertThat(repository.missingFiles()).isEmpty()
    }

    @Test
    fun `verifyIntegrity reloads recovered dictionaries and skips entries removed mid-scan`(): Unit = runBlocking {
        val dao = FakeDictionaryDao()
        val engine = FakeEngine()
        val storage = DictionaryStorage(filesDir, noBackupDir, cacheDir)
        val repository = DictionaryRepository(
            dao, engine, storage,
            PreferenceDataStoreFactory.create { File(base, "prefs6.preferences_pb") },
            DictionaryLanguageDetector(null),
        )

        val dictA = repository.import(fakeArchive("DictA"))
        val dictB = repository.import(fakeArchive("DictB"))
        repository.hasTermDictionaries(Language.ENGLISH)
        File(storage.directoryOf(dictA), "blobs.bin").writeText("tamper")
        assertThat(repository.verifyIntegrity().damaged.map { it.id }).containsExactly(dictA.id)

        // Restoring DictA's bytes and running verifyIntegrity clears the marker and reloads DictA into the engine.
        File(storage.directoryOf(dictA), "blobs.bin").writeText("payload")
        val initialGen = repository.generation
        val recovered = repository.verifyIntegrity()
        assertThat(recovered.damaged).isEmpty()
        assertThat(repository.generation).isGreaterThan(initialGen)
        assertThat(repository.withLookup(Language.ENGLISH) { it.termDictionaries }).containsExactly("DictA", "DictB")

        // If a dictionary is deleted mid-scan before verification completes, it is skipped rather than flagged damaged.
        engine.onVerify = { dir ->
            if (dir == storage.directoryOf(dictB)) {
                runBlocking { dao.delete(dictB) }
                false
            } else {
                true
            }
        }
        val midDeleteScan = repository.verifyIntegrity()
        assertThat(midDeleteScan.damaged).isEmpty()
        assertThat(dao.getAll().map { it.id }).containsExactly(dictA.id)
    }

    @Test
    fun `legacy baseline write failure does not abort remaining dictionaries and cleans up temp file`(): Unit = runBlocking {
        val dao = FakeDictionaryDao()
        val engine = FakeEngine()
        val storage = DictionaryStorage(filesDir, noBackupDir, cacheDir)
        val repository = DictionaryRepository(
            dao, engine, storage,
            PreferenceDataStoreFactory.create { File(base, "prefs_write_fail.preferences_pb") },
            DictionaryLanguageDetector(null),
        )

        val legacyDir = File(storage.root, "legacy-unwritable").apply {
            mkdirs()
            writeCompleteLayout(this, "legacy-payload")
            File(this, DictionaryIntegrityFiles.INTEGRITY_TEMP).mkdirs()
        }
        val legacy = entity("LegacyNoBaseline", "legacy-unwritable").also { dao.insert(it) }
        val second = repository.import(fakeArchive("SecondDict", blobsContent = "second"))

        val summary = repository.verifyIntegrity()
        assertThat(summary.verifiedCount).isEqualTo(2)
        assertThat(summary.legacyBaselinedCount).isEqualTo(0)
        assertThat(summary.damaged).isEmpty()
        assertThat(File(legacyDir, DictionaryIntegrityFiles.INTEGRITY_TEMP).exists()).isFalse()
        assertThat(File(legacyDir, DictionaryIntegrityFiles.INTEGRITY_FAILED_MARKER).exists()).isFalse()
        assertThat(repository.withLookup(Language.ENGLISH) { it.termDictionaries }).containsExactly(legacy.title, second.title)
    }

    @Test
    fun `verifyIntegrity uses isIntactQuick so repeated missing scans skip reload and corrupt manifest recovery reloads`(): Unit = runBlocking {
        val dao = FakeDictionaryDao()
        var loadCalls = 0
        val baseEngine = FakeEngine()
        val countingEngine = object : DictionaryEngine by baseEngine {
            override suspend fun load(dictionaries: DictionarySet) {
                loadCalls++
                baseEngine.load(dictionaries)
            }
        }
        val storage = DictionaryStorage(filesDir, noBackupDir, cacheDir)
        val repository = DictionaryRepository(
            dao, countingEngine, storage,
            PreferenceDataStoreFactory.create { File(base, "prefs_reload.preferences_pb") },
            DictionaryLanguageDetector(null),
        )

        val dict = repository.import(fakeArchive("DictReload", blobsContent = "payload"))
        repository.withLookup(Language.ENGLISH) {}
        val dir = storage.directoryOf(dict)
        val loadsAfterImport = loadCalls

        // Deleting directory leaves no .integrity_failed marker; first scan reloads, second scan sees wasIntact == false -> no reload.
        dir.deleteRecursively()
        val firstMissingScan = repository.verifyIntegrity()
        assertThat(firstMissingScan.damaged.map { it.id }).containsExactly(dict.id)
        assertThat(loadCalls).isEqualTo(loadsAfterImport + 1)

        val secondMissingScan = repository.verifyIntegrity()
        assertThat(secondMissingScan.damaged.map { it.id }).containsExactly(dict.id)
        assertThat(loadCalls).isEqualTo(loadsAfterImport + 1)

        // Restore files with a valid manifest after a corrupt integrity.json (no .integrity_failed): wasIntact was false -> reload runs.
        dir.mkdirs()
        writeCompleteLayout(dir, "payload")
        File(dir, DictionaryIntegrityFiles.INTEGRITY_MANIFEST).writeText("{corrupt")
        assertThat(repository.verifyIntegrity().damaged.map { it.id }).containsExactly(dict.id)
        val loadsBeforeRestore = loadCalls
        DictionaryIntegrityFiles.clearFailed(dir)
        DictionaryIntegrityFiles.writeBaseline(dir)

        val restoredScan = repository.verifyIntegrity()
        assertThat(restoredScan.verifiedCount).isEqualTo(1)
        assertThat(restoredScan.damaged).isEmpty()
        assertThat(loadCalls).isEqualTo(loadsBeforeRestore + 1)
    }

    @Test
    fun `full single-step repair cycle replaces damaged dictionary, cleans old copy, reloads engine, and rejects corrupt fresh archives`(): Unit = runBlocking {
        val dao = FakeDictionaryDao()
        val engine = FakeEngine()
        val storage = DictionaryStorage(filesDir, noBackupDir, cacheDir)
        val repository = DictionaryRepository(
            dao, engine, storage,
            PreferenceDataStoreFactory.create { File(base, "prefs_full_cycle.preferences_pb") },
            DictionaryLanguageDetector(null),
        )

        // Fresh corrupt archive fails before registering anything in Room or dictionary storage.
        engine.failImportArchivePaths += File(base, "BadFresh.zip").apply { writeText("not a zip") }.absolutePath
        assertThrows(DictionaryImportException::class.java) {
            runBlocking { repository.import(File(base, "BadFresh.zip")) }
        }
        assertThat(dao.getAll()).isEmpty()
        assertThat(File(storage.root, ".staging").listFiles().orEmpty()).isEmpty()

        // Valid install -> failed corrupt replacement leaves existing Room entry untouched -> same-size tamper -> single-step repair.
        val original = repository.import(fakeArchive("RepairDict", blobsContent = "clean-v1"))
        val badReplace = File(base, "BadReplace.zip").apply { writeText("corrupt") }
        engine.failImportArchivePaths += badReplace.absolutePath
        assertThrows(DictionaryImportException::class.java) {
            runBlocking { repository.import(badReplace, replaces = original.id) }
        }
        assertThat(dao.getAll()).containsExactly(original)
        assertThat(File(storage.root, ".staging").listFiles().orEmpty()).isEmpty()

        val brokenDir = storage.directoryOf(original)
        assertThat(repository.withLookup(Language.ENGLISH) { it.termDictionaries }).containsExactly("RepairDict")

        File(brokenDir, "blobs.bin").writeBytes("Xlean-v1".encodeToByteArray())
        val damagedScan = repository.verifyIntegrity()
        assertThat(damagedScan.damaged.map { it.id }).containsExactly(original.id)
        assertThat(repository.missingFiles().map { it.id }).containsExactly(original.id)
        assertThat(repository.withLookup(Language.ENGLISH) { it.termDictionaries }).isEmpty()

        val repaired = repository.import(fakeArchive("RepairDict", blobsContent = "clean-v2"), replaces = original.id)
        val repairedDir = storage.directoryOf(repaired)
        assertThat(repaired.id).isEqualTo(original.id)
        assertThat(brokenDir.exists()).isFalse()
        assertThat(repairedDir.exists()).isTrue()
        assertThat(DictionaryIntegrityFiles.hasFailedMarker(repairedDir)).isFalse()
        assertThat(repository.missingFiles()).isEmpty()
        val postRepairScan = repository.verifyIntegrity()
        assertThat(postRepairScan.verifiedCount).isEqualTo(1)
        assertThat(postRepairScan.damaged).isEmpty()
        assertThat(repository.withLookup(Language.ENGLISH) { it.termDictionaries }).containsExactly("RepairDict")
    }

    private fun fakeArchive(title: String, blobsContent: String = "payload"): File {
        val zip = File(base, "$title.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("index.json"))
            out.write("""{"title":"$title","revision":"1","format":3,"sourceLanguage":"en","targetLanguage":"ru"}""".toByteArray())
            out.closeEntry()
        }
        archivePayloads[zip.absolutePath] = title to blobsContent
        return zip
    }

    private fun writeCompleteLayout(dir: File, blobsContent: String) {
        File(dir, ".hoshidicts_3").writeText("")
        File(dir, "index.json").writeText("""{"title":"legacy"}""")
        File(dir, "hash.table").writeText("ht")
        File(dir, "bloom.filter").writeText("bf")
        File(dir, "blobs.bin").writeText(blobsContent)
    }

    private fun entity(title: String, directory: String) = DictionaryEntity(
        title = title, revision = "1", kind = DictionaryKind.TERM, sourceLanguage = "en", targetLanguage = "ru",
        frequencyMode = null, enabled = true, priority = 0, directory = directory, termCount = 1, frequencyCount = 0,
        pitchCount = 0, kanjiCount = 0, mediaCount = 0, isUpdatable = false, indexUrl = null, downloadUrl = null,
        author = null, url = null, description = null, attribution = null, bundled = false, importedAt = 0,
    )

    private val archivePayloads = mutableMapOf<String, Pair<String, String>>()

    private inner class FakeEngine : DictionaryEngine {
        var failVerifyOnNextImport = false
        var failNextLoad = false
        val failImportArchivePaths = mutableSetOf<String>()
        var onVerify: ((File) -> Boolean)? = null
        var loaded: DictionarySet = DictionarySet()

        override suspend fun import(archive: File, outputDir: File, formsOnly: Boolean): ImportedDictionary {
            if (archive.absolutePath in failImportArchivePaths) {
                throw DictionaryImportException("Corrupt archive")
            }
            val (title, blobsContent) = archivePayloads.getValue(archive.absolutePath)
            val dir = File(outputDir, title).apply {
                mkdirs()
                writeCompleteLayout(this, blobsContent)
            }
            return ImportedDictionary(
                dir,
                DictionaryMetadata(title = title, revision = "1", sourceLanguage = "en", targetLanguage = "ru", termCount = 1),
            )
        }

        override fun isComplete(directory: File): Boolean =
            File(directory, ".hoshidicts_3").isFile &&
                File(directory, "index.json").isFile &&
                File(directory, "hash.table").isFile &&
                File(directory, "bloom.filter").isFile &&
                File(directory, "blobs.bin").isFile

        override fun verifyStructure(directory: File): Boolean {
            if (failVerifyOnNextImport) {
                failVerifyOnNextImport = false
                return false
            }
            onVerify?.let { return it(directory) && isComplete(directory) }
            return isComplete(directory)
        }

        override suspend fun load(dictionaries: DictionarySet) {
            if (failNextLoad) {
                failNextLoad = false
                error("Simulated load failure")
            }
            loaded = dictionaries
        }

        override suspend fun lookup(text: String, options: LookupOptions): List<LookupResult> = emptyList()
        override suspend fun styles(): List<DictionaryStyle> = emptyList()
        override suspend fun media(dictionary: String, path: String): ByteArray? = null
        override suspend fun kanji(character: String): KanjiResult = KanjiResult(character, emptyList())
    }

    private class FakeDictionaryDao : DictionaryDao {
        private val items = linkedMapOf<Long, DictionaryEntity>()
        private val flow = MutableStateFlow<List<DictionaryEntity>>(emptyList())
        private var nextId = 1L

        override fun observeAll(): Flow<List<DictionaryEntity>> = flow
        override suspend fun getAll(): List<DictionaryEntity> = items.values.sortedWith(compareBy({ it.priority }, { it.id }))
        override suspend fun get(id: Long): DictionaryEntity? = items[id]
        override suspend fun findByTitle(title: String): DictionaryEntity? = items.values.firstOrNull { it.title == title }
        override suspend fun maxPriority(): Int = items.values.maxOfOrNull { it.priority } ?: -1

        override suspend fun insert(dictionary: DictionaryEntity): Long {
            val id = if (dictionary.id != 0L) dictionary.id else nextId++
            if (id >= nextId) nextId = id + 1
            items[id] = dictionary.copy(id = id)
            publish()
            return id
        }

        override suspend fun update(dictionary: DictionaryEntity) {
            items[dictionary.id] = dictionary
            publish()
        }

        override suspend fun update(dictionaries: List<DictionaryEntity>) {
            dictionaries.forEach { items[it.id] = it }
            publish()
        }

        override suspend fun delete(dictionary: DictionaryEntity) {
            items.remove(dictionary.id)
            publish()
        }

        private fun publish() {
            flow.value = items.values.sortedWith(compareBy({ it.priority }, { it.id }))
        }
    }
}
