package com.vpr.screenlate.overlay.anki

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.media.AudioEdit
import com.vpr.screenlate.core.media.AudioRange
import com.vpr.screenlate.core.media.PreviewMode
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioEditorOperationTest {
    private val source = AudioRange(100, 1_000)
    private val initial = AudioEdit(AudioRange(200, 400))

    @Test
    fun `opening deadline cancels a missing ready reply but never a ready attachment`() = runTest {
        var failures = 0
        val missing = AudioEditorOperation(this, source, initial, opening = true) { _, _ -> null }
        missing.watchOpening(100) { failures++ }
        advanceTimeBy(101)
        assertThat(missing.result.await()).isEqualTo(AudioEditorOperation.Result.Cancelled)
        val ready = AudioEditorOperation(this, source, initial, opening = true) { _, _ -> null }
        try {
            ready.watchOpening(100) { failures++ }
            assertThat(ready.ready(source, initial)).isTrue()
            advanceTimeBy(101)
            assertThat(failures).isEqualTo(1)
            assertThat(ready.result.isCompleted).isFalse()
        } finally {
            ready.cancel()
        }
    }

    @Test
    fun `first refinement applies once to an untouched matching source`() = runTest {
        val operation = AudioEditorOperation(this, source, initial, opening = true) { _, _ -> null }
        try {
            assertThat(operation.ready(AudioRange(100, 1500), initial, commandSequence = 1)).isTrue()
            assertThat(operation.sequence).isEqualTo(1)
            val refined = AudioEdit(AudioRange(300, 400))
            assertThat(operation.refineInitial(1, 1, AudioEdit(AudioRange(400, 400)))).isFalse()
            assertThat(operation.refineInitial(1, 1, refined)).isTrue()
            assertThat(operation.edit).isEqualTo(refined)
            assertThat(operation.refineInitial(1, 1, AudioEdit(AudioRange(350, 400)))).isFalse()
        } finally { operation.cancel() }
    }

    @Test
    fun `delayed refinement cannot replace playback choice manual edits or a refreshed source`() = runTest {
        val played = AudioEditorOperation(this, source, initial, opening = true) { _, _ -> null }
        val edited = AudioEditorOperation(this, source, initial, opening = true) { _, _ -> null }
        val refreshed = AudioEditorOperation(this, source, initial, opening = true) { _, _ -> null }
        try {
            for (operation in listOf(played, edited, refreshed)) operation.ready(AudioRange(100, 1500), initial)
            assertThat(played.accept(1, 1, initial)).isTrue()
            played.play(PreviewMode.RESULT, 200, 1)
            assertThat(played.refineInitial(0, 1, AudioEdit(AudioRange(300, 400)))).isFalse()
            val manual = AudioEdit(AudioRange(250, 400))
            assertThat(edited.accept(1, 1, manual)).isTrue()
            assertThat(edited.refineInitial(1, 1, AudioEdit(AudioRange(300, 400)))).isFalse()
            assertThat(refreshed.append(AudioRange(100, 2000))).isTrue()
            assertThat(refreshed.refineInitial(0, 1, AudioEdit(AudioRange(300, 400)))).isFalse()
            assertThat(played.edit).isEqualTo(initial)
            assertThat(edited.edit).isEqualTo(manual)
            assertThat(refreshed.edit).isEqualTo(initial)
        } finally { played.cancel(); edited.cancel(); refreshed.cancel() }
    }

    @Test
    fun `seek during preparation keeps only the latest cursor mode and accepted edit`() = runTest {
        val release = CompletableDeferred<Unit>()
        val requests = mutableListOf<AudioEditorOperation.Preview>()
        val operation = AudioEditorOperation(this, source, initial, preview = {
            requests += it
            if (requests.size == 1) release.await()
        }) { _, _ -> null }
        operation.play(PreviewMode.RESULT, 200, 1)
        runCurrent()
        val edited = AudioEdit(AudioRange(250, 900), listOf(AudioRange(300, 500)))
        assertThat(operation.accept(2, 0, edited)).isTrue()
        repeat(100) { operation.seek(PreviewMode.ORIGINAL, 600L + it, 3L + it) }
        assertThat(requests.single().isCurrent).isFalse()
        release.complete(Unit)
        runCurrent()
        assertThat(requests).hasSize(2)
        assertThat(requests.last().edit).isEqualTo(edited)
        assertThat(requests.last().mode).isEqualTo(PreviewMode.ORIGINAL)
        assertThat(requests.last().cursor).isEqualTo(699)
        assertThat(requests.last().sequence).isEqualTo(102)
        assertThat(requests.last().isCurrent).isTrue()
        operation.cancel()
        assertThat(requests.last().isCurrent).isFalse()
    }

    @Test
    fun `pause while preparing invalidates output and later seeks cannot restart it`() = runTest {
        val release = CompletableDeferred<Unit>()
        val requests = mutableListOf<AudioEditorOperation.Preview>()
        val operation = AudioEditorOperation(this, source, initial, preview = {
            requests += it
            if (requests.size == 1) release.await()
        }) { _, _ -> null }
        operation.play(PreviewMode.RESULT, 200, 1)
        runCurrent()
        operation.pause(2)
        operation.seek(PreviewMode.ORIGINAL, 300, 3)
        assertThat(requests.single().isCurrent).isFalse()
        release.complete(Unit)
        runCurrent()
        assertThat(requests).hasSize(2)
        assertThat(requests.last().edit).isNull()
        operation.cancel()
    }

    @Test
    fun `opening cannot save or accept edits and duplicate Ready cannot replace user edits`() = runTest {
        var exports = 0
        val operation = AudioEditorOperation(this, source, initial, opening = true) { _, _ -> exports++; null }
        operation.save()
        runCurrent()
        assertThat(exports).isEqualTo(0)
        assertThat(operation.accept(1, 0, AudioEdit(AudioRange(300, 500)))).isFalse()
        assertThat(operation.ready(AudioRange(100, 1_500), initial)).isTrue()
        val edit = AudioEdit(AudioRange(300, 1_200))
        assertThat(operation.accept(2, 1, edit)).isTrue()
        assertThat(operation.ready(AudioRange(100, 2_000), initial)).isFalse()
        assertThat(operation.edit).isEqualTo(edit)
        operation.cancel()
    }

    @Test
    fun `double save exports once and keeps the operation open until export succeeds`() = runTest {
        val exported = CompletableDeferred<File?>()
        var calls = 0
        val operation = AudioEditorOperation(this, source, initial) { _, _ -> calls++; exported.await() }
        operation.save()
        operation.save()
        runCurrent()
        assertThat(calls).isEqualTo(1)
        assertThat(operation.result.isCompleted).isFalse()
        assertThat(operation.phase).isEqualTo(AudioEditorOperation.Phase.EXPORTING)
        val file = File.createTempFile("editor-test", ".opus")
        try {
            exported.complete(file)
            runCurrent()
            assertThat(operation.result.await()).isEqualTo(AudioEditorOperation.Result.Audio(file, initial))
        } finally { file.delete() }
    }

    @Test
    fun `cancelled export cannot finish another operation and removes its late output`() = runTest {
        val exported = CompletableDeferred<File?>()
        val old = AudioEditorOperation(this, source, initial) { _, _ -> withContext(NonCancellable) { exported.await() } }
        old.save()
        runCurrent()
        old.cancel()
        val next = AudioEditorOperation(this, source, initial) { _, _ -> error("No save requested") }
        val lateFile = File.createTempFile("editor-late", ".opus")
        try {
            exported.complete(lateFile)
            runCurrent()
            old.awaitClosed()
            assertThat(old.result.await()).isEqualTo(AudioEditorOperation.Result.Cancelled)
            assertThat(next.result.isCompleted).isFalse()
            assertThat(lateFile.exists()).isFalse()
        } finally { next.cancel(); lateFile.delete() }
    }

    @Test
    fun `failed export keeps edits and supports an explicit retry`() = runTest {
        var calls = 0
        val file = File.createTempFile("editor-retry", ".opus")
        val operation = AudioEditorOperation(this, source, initial) { _, _ -> if (++calls == 1) null else file }
        try {
            val edit = AudioEdit(AudioRange(250, 900), listOf(AudioRange(300, 500)))
            assertThat(operation.accept(1, 0, edit)).isTrue()
            operation.save()
            runCurrent()
            assertThat(operation.phase).isEqualTo(AudioEditorOperation.Phase.FAILED)
            assertThat(operation.result.isCompleted).isFalse()
            assertThat(operation.edit).isEqualTo(edit)
            operation.save()
            runCurrent()
            assertThat(operation.result.await()).isEqualTo(AudioEditorOperation.Result.Audio(file, edit))
        } finally { file.delete() }
    }

    @Test
    fun `source revisions reject delayed edits and refresh preserves the accepted selection`() = runTest {
        val operation = AudioEditorOperation(this, source, initial) { _, _ -> null }
        val edit = AudioEdit(AudioRange(250, 850))
        assertThat(operation.accept(1, 0, edit)).isTrue()
        assertThat(operation.append(AudioRange(100, 1_500))).isTrue()
        assertThat(operation.edit).isEqualTo(edit)
        assertThat(operation.accept(2, 0, initial)).isFalse()
        assertThat(operation.accept(2, 1, AudioEdit(AudioRange(250, 1_400)))).isTrue()
        assertThat(operation.accept(1, 1, initial)).isFalse()
        assertThat(operation.append(AudioRange(200, 2_000))).isFalse()
        operation.cancel()
    }

    @Test
    fun `invalid or out of source edits never become an implicit without audio result`() = runTest {
        val operation = AudioEditorOperation(this, source, initial) { _, _ -> null }
        assertThat(operation.accept(1, 0, AudioEdit(AudioRange(0, 200)))).isFalse()
        assertThat(operation.result.isCompleted).isFalse()
        assertThat(operation.edit).isEqualTo(initial)
        operation.withoutAudio()
        assertThat(operation.result.await()).isEqualTo(AudioEditorOperation.Result.WithoutAudio)
    }

    @Test
    fun `speed changes pass to preview and export while rejecting unsupported values`() = runTest {
        val exportedSpeeds = mutableListOf<Float>()
        val previewSpeeds = mutableListOf<Float>()
        val file = File.createTempFile("editor-speed", ".opus")
        val operation = AudioEditorOperation(
            this,
            source,
            initial,
            preview = { if (it.edit != null) previewSpeeds += it.speed },
        ) { _, speed ->
            exportedSpeeds += speed
            file
        }
        try {
            assertThat(operation.accept(1, 0, initial, speed = 3.0f)).isFalse()
            assertThat(operation.speed).isEqualTo(1.0f)
            assertThat(operation.accept(1, 0, initial, speed = 1.5f)).isTrue()
            assertThat(operation.editRevision).isEqualTo(0L)
            assertThat(operation.speed).isEqualTo(1.5f)
            operation.play(PreviewMode.RESULT, 200, 2, speed = 2.0f)
            runCurrent()
            assertThat(previewSpeeds).containsExactly(2.0f)
            operation.save()
            runCurrent()
            assertThat(exportedSpeeds).containsExactly(2.0f)
            assertThat(operation.result.await()).isEqualTo(AudioEditorOperation.Result.Audio(file, initial))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `speed changes from before a refresh restart the current result with the same edit`() = runTest {
        val requests = mutableListOf<AudioEditorOperation.Preview>()
        val operation = AudioEditorOperation(this, source, initial, preview = { requests += it }) { _, _ -> null }
        operation.play(PreviewMode.RESULT, 200, 1)
        runCurrent()
        assertThat(operation.append(AudioRange(100, 1_500))).isTrue()
        assertThat(operation.accept(2, 0, initial, speed = 2.0f, allowPreviousSourceRevision = true)).isTrue()
        assertThat(operation.seek(PreviewMode.RESULT, 250, 2)).isTrue()
        runCurrent()
        assertThat(requests.map { it.speed }).containsExactly(1.0f, 2.0f).inOrder()
        assertThat(requests.last().edit).isEqualTo(initial)
        assertThat(requests.last().cursor).isEqualTo(250L)
        assertThat(requests.last().sequence).isEqualTo(2L)
        assertThat(operation.editRevision).isEqualTo(0L)
        operation.cancel()
    }

    @Test
    fun `an edit issued before refresh can still be saved from the extended source`() = runTest {
        val edit = AudioEdit(AudioRange(250, 850), listOf(AudioRange(300, 400)))
        val file = File.createTempFile("editor-refresh", ".opus")
        val operation = AudioEditorOperation(this, source, initial) { _, _ -> file }
        try {
            assertThat(operation.append(AudioRange(100, 1_500))).isTrue()
            assertThat(operation.accept(1, 0, edit, allowPreviousSourceRevision = true)).isTrue()
            assertThat(operation.accept(2, 0, AudioEdit(AudioRange(0, 850)), allowPreviousSourceRevision = true)).isFalse()
            assertThat(operation.accept(2, 0, edit, allowPreviousSourceRevision = true)).isTrue()
            operation.save()
            assertThat(operation.result.await()).isEqualTo(AudioEditorOperation.Result.Audio(file, edit))
        } finally {
            operation.cancel()
            file.delete()
        }
    }

    @Test
    fun `seek while paused returns false so controller can notify page that playback ended`() = runTest {
        val operation = AudioEditorOperation(this, source, initial) { _, _ -> null }
        assertThat(operation.seek(PreviewMode.RESULT, 250, 1, speed = 1.5f)).isFalse()
        assertThat(operation.speed).isEqualTo(1.5f)
        operation.play(PreviewMode.RESULT, 250, 2, speed = 1.5f)
        assertThat(operation.seek(PreviewMode.RESULT, 300, 3, speed = 2.0f)).isTrue()
        assertThat(operation.speed).isEqualTo(2.0f)
        operation.cancel()
    }

    @Test
    fun `bounded draft preview forwards endFrame and transient edit without mutating saved edit`() = runTest {
        val requests = mutableListOf<AudioEditorOperation.Preview>()
        val exported = mutableListOf<AudioEdit>()
        val file = File.createTempFile("editor-transient", ".opus")
        val operation = AudioEditorOperation(this, source, initial, preview = { requests += it }) { edit, _ ->
            exported += edit
            file
        }
        try {
            val draftPreviewEdit = AudioEdit(initial.selection, listOf(AudioRange(260, 320)))
            operation.play(
                PreviewMode.RESULT,
                cursor = 220L,
                sequence = 1L,
                endFrame = 360L,
                previewEdit = draftPreviewEdit,
            )
            runCurrent()
            assertThat(requests).hasSize(1)
            assertThat(requests.single().edit).isEqualTo(draftPreviewEdit)
            assertThat(requests.single().endFrame).isEqualTo(360L)
            assertThat(operation.edit).isEqualTo(initial)

            // Seek clears bounded endFrame and reverts preview edit to committed operation.edit
            assertThat(operation.seek(PreviewMode.RESULT, 240L, 2L)).isTrue()
            runCurrent()
            assertThat(requests).hasSize(2)
            assertThat(requests.last().edit).isEqualTo(initial)
            assertThat(requests.last().endFrame).isNull()

            operation.save()
            runCurrent()
            assertThat(exported).containsExactly(initial)
            assertThat(operation.result.await()).isEqualTo(AudioEditorOperation.Result.Audio(file, initial))
        } finally {
            operation.cancel()
            file.delete()
        }
    }

    @Test
    fun `play validates previewEdit and endFrame bounds and pause ignores opening phase`() = runTest {
        val requests = mutableListOf<AudioEditorOperation.Preview>()
        val opening = AudioEditorOperation(this, source, initial, opening = true, preview = { requests += it }) { _, _ -> null }
        opening.pause(5)
        runCurrent()
        assertThat(opening.sequence).isEqualTo(0L)
        assertThat(requests).isEmpty()
        assertThat(opening.ready(source, initial, commandSequence = 1L)).isTrue()

        // Out-of-source previewEdit and out-of-selection endFrame are rejected
        opening.play(PreviewMode.RESULT, 200L, 2L, previewEdit = AudioEdit(AudioRange(0, 500)))
        opening.play(PreviewMode.RESULT, 200L, 3L, endFrame = 950L)
        runCurrent()
        assertThat(requests).isEmpty()

        // Valid play still works
        opening.play(PreviewMode.RESULT, 200L, 4L, endFrame = 350L)
        runCurrent()
        assertThat(requests).hasSize(1)
        assertThat(requests.single().endFrame).isEqualTo(350L)
        opening.cancel()
    }
}
