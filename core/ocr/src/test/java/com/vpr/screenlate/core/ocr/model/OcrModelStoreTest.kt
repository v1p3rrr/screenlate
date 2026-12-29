package com.vpr.screenlate.core.ocr.model

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

class OcrModelStoreTest {
    private val temp: File = Files.createTempDirectory("models").toFile()
    private val root = File(temp, "ocr-models")
    private val store = OcrModelStore(root)

    @After
    fun cleanUp() {
        temp.deleteRecursively()
    }

    private fun file(name: String, text: String) = File(temp, name).apply { writeText(text) }

    private fun zip(name: String, entries: Map<String, String>) = File(temp, name).apply {
        ZipOutputStream(outputStream()).use { zip ->
            entries.forEach { (path, text) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }

    private fun spec(archive: File, version: String = "1", id: String = "det") =
        OcrModelSpec(id = id, version = version, engine = "fake", sha256 = OcrModelStore.sha256(archive))

    @Test
    fun `a single file is kept under the model name`() = runTest {
        val archive = file("det.bin", "weights")
        val model = store.install(spec(archive), archive)
        assertThat(model.file(OcrModelStore.MODEL_FILE).readText()).isEqualTo("weights")
        assertThat(store.isInstalled("det", "1")).isTrue()
        assertThat(archive.exists()).isTrue()
        // A new store reads what an earlier one installed.
        assertThat(OcrModelStore(root).models.value.map { it.id to it.engine }).containsExactly("det" to "fake")
    }

    @Test
    fun `a single file can be kept under its own path`() = runTest {
        val archive = file("rus.traineddata", "lstm")
        val model = store.install(spec(archive, id = "tesseract-fast-rus").copy(file = "tessdata/rus.traineddata"), archive)
        assertThat(model.file("tessdata/rus.traineddata").readText()).isEqualTo("lstm")
        assertThat(model.files.map { it.relativeTo(model.directory).invariantSeparatorsPath }).containsExactly("tessdata/rus.traineddata")

        for (bad in listOf("../rus.traineddata", "/rus.traineddata", "tessdata/../../x", "")) {
            assertThrows(IllegalArgumentException::class.java) {
                kotlinx.coroutines.runBlocking { store.install(spec(archive, id = "other").copy(file = bad), archive) }
            }
        }
    }

    @Test
    fun `a model's files come back from a staged copy`() = runTest {
        val archive = zip("rec.zip", mapOf("rec.onnx" to "net", "dict/labels.txt" to "a\nb"))
        val installed = store.install(spec(archive, id = "rec"), archive)
        assertThat(installed.files.map { it.relativeTo(installed.directory).invariantSeparatorsPath })
            .containsExactly("dict/labels.txt", "rec.onnx").inOrder()

        val staging = store.newStagingDirectory()
        installed.files.forEach { file ->
            val target = File(staging, file.relativeTo(installed.directory).path)
            target.parentFile?.mkdirs()
            file.copyTo(target)
        }
        store.delete(listOf("rec"))
        assertThat(store.models.value).isEmpty()
        val restored = store.restore("rec", "3", "fake", staging)
        assertThat(restored.version).isEqualTo("3")
        assertThat(restored.file("dict/labels.txt").readText()).isEqualTo("a\nb")
        assertThat(staging.exists()).isFalse()
        assertThat(OcrModelStore(root).models.value.map { it.id to it.version }).containsExactly("rec" to "3")
    }

    @Test
    fun `a zip archive is unpacked`() = runTest {
        val archive = zip("rec.zip", mapOf("rec.onnx" to "net", "dict/labels.txt" to "a\nb"))
        val model = store.install(spec(archive, id = "rec"), archive)
        assertThat(model.file("rec.onnx").readText()).isEqualTo("net")
        assertThat(model.file("dict/labels.txt").readText()).isEqualTo("a\nb")
        assertThat(model.bytes).isGreaterThan(0L)
    }

    @Test
    fun `a file that does not match its checksum is not installed`() = runTest {
        val archive = file("det.bin", "weights")
        val wrong = spec(archive).copy(sha256 = "0".repeat(64))
        assertThrows(ModelChecksumException::class.java) { kotlinx.coroutines.runBlocking { store.install(wrong, archive) } }
        assertThat(store.models.value).isEmpty()
    }

    @Test
    fun `entries outside the model directory are refused`() = runTest {
        val archive = zip("evil.zip", mapOf("../evil.txt" to "x"))
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { store.install(spec(archive), archive) } }
        assertThat(File(root, "evil.txt").exists()).isFalse()
        assertThat(store.models.value).isEmpty()
    }

    @Test
    fun `a new version replaces the old one`() = runTest {
        val first = zip("v1.zip", mapOf("old.bin" to "1"))
        store.install(spec(first), first)
        val second = zip("v2.zip", mapOf("new.bin" to "2"))
        val model = store.install(spec(second, version = "2"), second)
        assertThat(store.isInstalled("det", "1")).isFalse()
        assertThat(store.isInstalled("det", "2")).isTrue()
        assertThat(model.file("old.bin").exists()).isFalse()
        assertThat(root.list().orEmpty().toList()).containsExactly(model.directory.name)
    }

    @Test
    fun `delete removes the named models only`() = runTest {
        val archive = file("a.bin", "a")
        store.install(spec(archive, id = "a"), archive)
        store.install(spec(archive, id = "b"), archive)
        store.delete(listOf("a", "missing", "../escape"))
        assertThat(store.models.value.map { it.id }).containsExactly("b")
    }

    @Test
    fun `a model deleted during a scan goes once the scan releases it`() = runTest {
        val archive = file("det.bin", "weights")
        val model = store.install(spec(archive), archive)
        val held = requireNotNull(store.hold(listOf("det")))
        store.delete(listOf("det"))
        assertThat(store.models.value).isEmpty()
        assertThat(model.file(OcrModelStore.MODEL_FILE).exists()).isTrue()
        assertThat(store.hold(listOf("det"))).isNull()
        held.close()
        assertThat(model.directory.exists()).isFalse()
    }

    @Test
    fun `a model left by a scan that never ended goes at the next start`() = runTest {
        val archive = file("det.bin", "weights")
        val model = store.install(spec(archive), archive)
        store.hold(listOf("det"))
        store.delete(listOf("det"))
        assertThat(OcrModelStore(root).models.value).isEmpty()
        assertThat(model.directory.exists()).isFalse()
    }

    @Test
    fun `a hold needs every model and each hold ends once`() = runTest {
        val archive = file("det.bin", "weights")
        val installed = store.install(spec(archive), archive)
        assertThat(store.hold(listOf("det", "rec"))).isNull()
        val first = requireNotNull(store.hold(listOf("det")))
        val second = requireNotNull(store.hold(listOf("det")))
        store.delete(listOf("det"))
        first.close()
        first.close()
        assertThat(installed.directory.exists()).isTrue()
        second.close()
        assertThat(installed.directory.exists()).isFalse()
    }

    @Test
    fun `missing or cut files make a model damaged until it is installed again`() = runTest {
        val archive = zip("rec.zip", mapOf("rec.mnn" to "net", "dict.txt" to "a\nb"))
        val model = store.install(spec(archive, id = "rec"), archive)
        model.file("dict.txt").writeText("a")
        store.recheck()
        assertThat(store.models.value).isEmpty()
        assertThat(store.damaged.value.map { it.id }).containsExactly("rec")
        model.file("rec.mnn").delete()
        assertThat(OcrModelStore(root).damaged.value.map { it.id }).containsExactly("rec")

        store.install(spec(archive, id = "rec"), archive)
        assertThat(store.models.value.map { it.id }).containsExactly("rec")
        assertThat(store.damaged.value).isEmpty()
    }

    @Test
    fun `a file changed in place is found when the model is verified`() = runTest {
        val archive = zip("rec.zip", mapOf("rec.mnn" to "net"))
        val model = store.install(spec(archive, id = "rec"), archive)
        model.file("rec.mnn").writeText("bad")
        store.recheck()
        assertThat(store.models.value.map { it.id }).containsExactly("rec")
        assertThat(store.verify(listOf("rec"))).isTrue()
        assertThat(store.damaged.value.map { it.id }).containsExactly("rec")
        assertThat(OcrModelStore(root).damaged.value.map { it.id }).containsExactly("rec")
        assertThat(store.verify(listOf("other"))).isFalse()
    }

    @Test
    fun `a model installed before its files were recorded is recorded at the next check`() = runTest {
        val archive = zip("rec.zip", mapOf("rec.mnn" to "net"))
        val model = store.install(spec(archive, id = "rec"), archive)
        val manifest = model.file(OcrModelStore.MANIFEST)
        manifest.writeText(manifest.readLines().filterNot { it.startsWith("file.") }.joinToString("\n"))
        model.file("rec.mnn").writeText("changed")
        store.recheck()
        assertThat(store.models.value.map { it.id }).containsExactly("rec")
        model.file("rec.mnn").writeText("cut")
        store.recheck()
        assertThat(store.damaged.value.map { it.id }).containsExactly("rec")
    }

    @Test
    fun `orphaned restore and swap directories are swept on startup while installed models stay intact`() = runTest {
        val archive = zip("rec.zip", mapOf("rec.mnn" to "net"))
        store.install(spec(archive, id = "rec"), archive)
        val orphanRestore = File(root, ".restore-deadbeef").apply { mkdirs(); File(this, "partial.bin").writeText("x") }
        val orphanNew = File(root, ".rec.new").apply { mkdirs(); File(this, "partial.bin").writeText("x") }
        val orphanOld = File(root, ".rec.old").apply { mkdirs(); File(this, "partial.bin").writeText("x") }

        val restarted = OcrModelStore(root)

        assertThat(orphanRestore.exists()).isFalse()
        assertThat(orphanNew.exists()).isFalse()
        assertThat(orphanOld.exists()).isFalse()
        assertThat(restarted.models.value.map { it.id }).containsExactly("rec")
    }

    @Test
    fun `same-version install and restore while held increment generation and defer deleting old files`() = runTest {
        val first = zip("v1a.zip", mapOf("rec.mnn" to "net-1"))
        val second = zip("v1b.zip", mapOf("rec.mnn" to "net-2"))
        val installed = store.install(spec(first, version = "1", id = "rec"), first)
        val initialGeneration = installed.generation

        val hold = requireNotNull(store.hold(listOf("rec")))
        val replaced = store.install(spec(second, version = "1", id = "rec"), second)

        assertThat(replaced.version).isEqualTo("1")
        assertThat(replaced.generation).isGreaterThan(initialGeneration)
        assertThat(replaced.file("rec.mnn").readText()).isEqualTo("net-2")
        assertThat(installed.file("rec.mnn").readText()).isEqualTo("net-1")
        assertThat(store.holdModels(listOf(installed))).isNull()
        val secondHold = requireNotNull(store.holdModels(listOf(replaced)))

        val staging = store.newStagingDirectory()
        File(staging, "rec.mnn").writeText("net-3")
        val restored = store.restore("rec", "1", "fake", staging)
        assertThat(restored.generation).isGreaterThan(replaced.generation)
        assertThat(installed.file("rec.mnn").readText()).isEqualTo("net-1")
        assertThat(replaced.file("rec.mnn").readText()).isEqualTo("net-2")

        hold.close()
        assertThat(installed.directory.exists()).isFalse()
        assertThat(replaced.directory.exists()).isTrue()
        secondHold.close()
        assertThat(replaced.directory.exists()).isFalse()
        assertThat(restored.file("rec.mnn").readText()).isEqualTo("net-3")
        assertThat(OcrModelStore(root).model("rec")).isEqualTo(restored)
    }

    @Test
    fun `startup recovers the legacy directory displaced by an interrupted swap`() {
        val old = File(root, ".rec.old").apply { mkdirs() }
        File(old, OcrModelStore.MANIFEST).writeText("id=rec\nversion=1\nengine=fake\n")
        File(old, "rec.mnn").writeText("legacy")

        val recovered = requireNotNull(OcrModelStore(root).model("rec"))
        assertThat(recovered.file("rec.mnn").readText()).isEqualTo("legacy")
        assertThat(old.exists()).isFalse()
    }

    @Test
    fun `restart discards superseded revisions and retains the most recent committed files`() = runTest {
        val archive = file("det.bin", "weights")
        val first = store.install(spec(archive), archive)
        requireNotNull(store.holdModels(listOf(first)))
        val second = store.install(spec(archive), archive)
        assertThat(first.directory.exists()).isTrue()

        assertThat(OcrModelStore(root).model("det")).isEqualTo(second)
        assertThat(first.directory.exists()).isFalse()
    }

    @Test
    fun `deferred initialization populates models on io and deletes retired holds asynchronously`() = runTest {
        val archive = file("det.bin", "weights")
        val first = store.install(spec(archive), archive)

        val deferred = OcrModelStore(
            root = root,
            io = kotlinx.coroutines.Dispatchers.IO,
            cleanupDispatcher = kotlinx.coroutines.Dispatchers.IO,
            eagerInit = false,
        )
        deferred.ensureInitialized()
        assertThat(deferred.model("det")).isEqualTo(first)

        val held = requireNotNull(deferred.hold(listOf("det")))
        deferred.delete(listOf("det"))
        assertThat(deferred.models.value).isEmpty()
        assertThat(first.directory.exists()).isTrue()
        held.close()
        kotlinx.coroutines.withTimeout(5_000) {
            while (first.directory.exists()) kotlinx.coroutines.delay(10)
        }
        assertThat(first.directory.exists()).isFalse()
    }

    @Test
    fun `delete skips retired revisions currently being cleaned up asynchronously`() = runTest {
        val queued = ArrayDeque<Runnable>()
        val deferredCleanup = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                queued.addLast(block)
            }
        }
        val controlled = OcrModelStore(
            root = root,
            io = kotlinx.coroutines.Dispatchers.IO,
            cleanupDispatcher = deferredCleanup,
            eagerInit = true,
        )
        val archive1 = file("det1.bin", "weights-1")
        val archive2 = file("det2.bin", "weights-2")
        val first = controlled.install(spec(archive1, version = "1"), archive1)
        val hold = requireNotNull(controlled.hold(listOf("det")))
        val second = controlled.install(spec(archive2, version = "2"), archive2)
        hold.close()
        // Gen 1 deletion is now queued in cleanupScope (in-flight in `deleting`).
        assertThat(queued).hasSize(1)

        // Even while gen 1 is in-flight for deletion, delete() must skip it and cleanly remove gen 2 without IOException.
        controlled.delete(listOf("det"))
        assertThat(controlled.models.value).isEmpty()
        assertThat(second.directory.exists()).isFalse()
        // Gen 1 must remain untouched for the queued cleanup task, carry its crash-safety marker, and hide it from backup files.
        assertThat(first.directory.exists()).isTrue()
        assertThat(File(first.directory, OcrModelStore.DELETED).exists()).isTrue()
        assertThat(first.files.map { it.name }).doesNotContain(OcrModelStore.DELETED)

        queued.removeFirst().run()
        assertThat(first.directory.exists()).isFalse()
    }
}
