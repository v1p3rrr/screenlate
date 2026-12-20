package com.vpr.screenlate.overlay.anki

import com.vpr.screenlate.core.media.AudioEdit
import com.vpr.screenlate.core.media.AudioRange
import com.vpr.screenlate.core.media.PlaybackSpeeds
import com.vpr.screenlate.core.media.PreviewMode
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Main-confined owner of one editor result, immutable edits and cancellable work. */
internal class AudioEditorOperation(
    parent: CoroutineScope,
    source: AudioRange,
    initial: AudioEdit,
    private val onChanged: () -> Unit = {},
    opening: Boolean = false,
    private val preview: suspend (Preview) -> Unit = {},
    private val export: suspend (AudioEdit, Float) -> File?,
) {
    enum class Phase { OPENING, EDITING, EXPORTING, FAILED, FINISHED }

    sealed interface Result {
        data class Audio(val file: File, val edit: AudioEdit) : Result
        data object WithoutAudio : Result
        data object Cancelled : Result
    }

    /** A null edit requests Stop. The guard must be checked before starting native output and callbacks. */
    class Preview internal constructor(
        val edit: AudioEdit?,
        val mode: PreviewMode,
        val cursor: Long,
        val speed: Float,
        val sequence: Long,
        private val current: () -> Boolean,
        val endFrame: Long? = null,
    ) {
        val isCurrent: Boolean get() = current()
    }

    private val completion = CompletableDeferred<Result>()
    private val job = SupervisorJob(parent.coroutineContext[Job])
    val scope = CoroutineScope(parent.coroutineContext + job)
    private val previews = Channel<Preview>(Channel.CONFLATED)
    private val previewGeneration = AtomicLong()
    private var wantsPlayback = false
    val result: Deferred<Result> get() = completion
    var phase = if (opening) Phase.OPENING else Phase.EDITING
        private set
    var source = source
        private set
    var sourceRevision = 0L
        private set
    var sequence = 0L
        private set
    var editRevision = 0L
        private set
    var edit = initial
        private set
    var speed = PlaybackSpeeds.DEFAULT
        private set

    init {
        require(contains(initial.selection))
        scope.launch { for (request in previews) if (request.isCurrent) preview(request) }
    }

    fun play(
        mode: PreviewMode,
        cursor: Long,
        sequence: Long,
        speed: Float = this.speed,
        endFrame: Long? = null,
        previewEdit: AudioEdit = this.edit,
    ) {
        if (phase != Phase.EDITING && phase != Phase.FAILED) return
        if (!contains(previewEdit.selection)) return
        if (endFrame != null && endFrame !in previewEdit.selection.start..previewEdit.selection.endExclusive) return
        val resolvedSpeed = PlaybackSpeeds.resolve(speed) ?: return
        this.speed = resolvedSpeed
        wantsPlayback = true
        enqueuePreview(previewEdit, mode, cursor, resolvedSpeed, sequence, endFrame)
    }

    fun seek(mode: PreviewMode, cursor: Long, sequence: Long, speed: Float = this.speed): Boolean {
        val resolvedSpeed = PlaybackSpeeds.resolve(speed) ?: return false
        this.speed = resolvedSpeed
        if (!wantsPlayback) return false
        play(mode, cursor, sequence, resolvedSpeed)
        return true
    }

    fun pause(sequence: Long) {
        if (sequence < this.sequence || phase == Phase.FINISHED || phase == Phase.OPENING) return
        this.sequence = sequence
        wantsPlayback = false
        enqueuePreview(null, PreviewMode.RESULT, 0, speed, sequence)
    }

    fun previewFinished(request: Preview): Boolean {
        if (!request.isCurrent) return false
        wantsPlayback = false
        return true
    }

    private fun enqueuePreview(
        edit: AudioEdit?,
        mode: PreviewMode,
        cursor: Long,
        speed: Float,
        sequence: Long,
        endFrame: Long? = null,
    ) {
        val generation = previewGeneration.incrementAndGet()
        previews.trySend(Preview(edit, mode, cursor, speed, sequence, {
            job.isActive && previewGeneration.get() == generation
        }, endFrame))
    }

    fun accept(
        sequence: Long,
        sourceRevision: Long,
        edit: AudioEdit,
        speed: Float = this.speed,
        allowPreviousSourceRevision: Boolean = false,
    ): Boolean {
        val resolvedSpeed = PlaybackSpeeds.resolve(speed) ?: return false
        // Refresh only appends frames, so commands editing or playing existing ranges remain valid.
        val validSource = sourceRevision == this.sourceRevision ||
            (allowPreviousSourceRevision && sourceRevision in 0 until this.sourceRevision)
        if (phase == Phase.FINISHED || phase == Phase.EXPORTING || phase == Phase.OPENING || sequence <= this.sequence ||
            !validSource || !contains(edit.selection)
        ) return false
        this.sequence = sequence
        this.speed = resolvedSpeed
        if (this.edit != edit) {
            this.edit = edit
            editRevision++
        }
        return true
    }

    fun ready(range: AudioRange, initial: AudioEdit, commandSequence: Long = 0): Boolean {
        if (phase != Phase.OPENING || commandSequence < sequence || initial.selection.start < range.start || initial.selection.endExclusive > range.endExclusive ||
            !append(range)
        ) return false
        sequence = commandSequence
        edit = initial
        phase = Phase.EDITING
        return true
    }

    fun watchOpening(timeoutMillis: Long, onTimeout: () -> Unit) {
        scope.launch {
            delay(timeoutMillis)
            if (phase == Phase.OPENING) {
                onTimeout()
                this@AudioEditorOperation.cancel()
            }
        }
    }

    /** Only an untouched first suggestion can accept analysis from its exact source and command revision. */
    fun refineInitial(sequence: Long, sourceRevision: Long, initial: AudioEdit): Boolean {
        if (phase != Phase.EDITING || this.sequence != sequence || this.sourceRevision != sourceRevision ||
            editRevision != 0L || edit == initial || initial.outputFrames <= 0 || edit.exclusions.isNotEmpty() || initial.exclusions.isNotEmpty() ||
            initial.selection.start < edit.selection.start || initial.selection.endExclusive != edit.selection.endExclusive ||
            !contains(initial.selection)
        ) return false
        edit = initial
        editRevision++
        return true
    }

    /** Only a continuous extension of this source is eligible for Refresh. */
    fun append(range: AudioRange): Boolean {
        if (phase == Phase.EXPORTING || phase == Phase.FINISHED ||
            range.start != source.start || range.endExclusive < source.endExclusive
        ) return false
        if (source != range) {
            source = range
            sourceRevision++
        }
        return true
    }

    fun save() {
        if (phase == Phase.OPENING || phase == Phase.EXPORTING || phase == Phase.FINISHED || edit.outputFrames <= 0) return
        val confirmed = edit
        val confirmedSpeed = speed
        pause(sequence)
        phase = Phase.EXPORTING
        onChanged()
        scope.launch {
            var file: File? = null
            var transferred = false
            try {
                file = export(confirmed, confirmedSpeed)
                if (phase == Phase.FINISHED) return@launch
                if (file == null) {
                    phase = Phase.FAILED
                    onChanged()
                } else {
                    transferred = finish(Result.Audio(file, confirmed))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (phase != Phase.FINISHED) {
                    phase = Phase.FAILED
                    onChanged()
                }
            } finally {
                if (!transferred && file != null) withContext(NonCancellable + Dispatchers.IO) { file.delete() }
            }
        }
    }

    fun withoutAudio() { finish(Result.WithoutAudio) }
    fun cancel() { finish(Result.Cancelled) }

    suspend fun awaitClosed() { job.join() }

    private fun finish(value: Result): Boolean {
        if (phase == Phase.FINISHED) return false
        phase = Phase.FINISHED
        wantsPlayback = false
        previewGeneration.incrementAndGet()
        previews.close()
        completion.complete(value)
        job.cancel()
        onChanged()
        return true
    }

    private fun contains(range: AudioRange): Boolean =
        range.start >= source.start && range.endExclusive <= source.endExclusive
}
