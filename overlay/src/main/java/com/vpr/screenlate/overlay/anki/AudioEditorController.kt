package com.vpr.screenlate.overlay.anki

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.anki.audio.SentenceAudioStaging
import com.vpr.screenlate.core.media.AudioContextId
import com.vpr.screenlate.core.media.AudioEdit
import com.vpr.screenlate.core.media.AudioRange
import com.vpr.screenlate.core.media.AudioTimelineView
import com.vpr.screenlate.core.media.PlaybackSpeeds
import com.vpr.screenlate.core.media.PreviewMode
import com.vpr.screenlate.core.media.RecordingSettings
import com.vpr.screenlate.core.media.RecordingSettingsRepository
import com.vpr.screenlate.core.media.RetentionStage
import com.vpr.screenlate.core.media.RetentionEnd
import com.vpr.screenlate.core.media.SentenceRecorder
import com.vpr.screenlate.core.media.WaveformSummary
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.popup.PopupController
import com.vpr.screenlate.overlay.web.LookupPage
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

sealed interface AudioEditorResult {
    data class WithAudio(val file: File, val contextId: AudioContextId, val edit: AudioEdit) : AudioEditorResult
    data object WithoutAudio : AudioEditorResult
    data object Cancelled : AudioEditorResult
}

private const val MAX_WAVEFORM_SEGMENTS = 32
private const val MIN_SEGMENT_BUCKETS = 4

/**
 * Validates and converts raw `[start, end]` frame pairs from an editor waveform request into
 * non-empty [AudioRange] entries within [source], returning `null` if any entry is invalid or over limit.
 */
internal fun parseWaveformSegments(
    raw: List<List<Long>>,
    source: AudioRange,
    maxSegments: Int = MAX_WAVEFORM_SEGMENTS,
): List<AudioRange>? {
    if (raw.size > maxSegments) return null
    if (raw.isEmpty()) return emptyList()
    return raw.map { row ->
        if (row.size != 2) return null
        val seg = runCatching { AudioRange(row[0], row[1]) }.getOrNull() ?: return null
        if (seg.frames <= 0 || source.intersect(seg) != seg) return null
        seg
    }
}

/** Allocates proportional detail bucket counts (at least [MIN_SEGMENT_BUCKETS] each) across [segments]. */
internal fun allocateSegmentBuckets(segments: List<AudioRange>, totalBuckets: Int): List<Pair<AudioRange, Int>> {
    if (segments.isEmpty()) return emptyList()
    val safeTotalBuckets = totalBuckets.coerceAtLeast(MIN_SEGMENT_BUCKETS)
    val totalFrames = segments.sumOf { it.frames }.coerceAtLeast(1L)
    return segments.map { seg ->
        val segBuckets = ((seg.frames.toDouble() / totalFrames) * safeTotalBuckets)
            .roundToInt()
            .coerceIn(MIN_SEGMENT_BUCKETS, safeTotalBuckets)
        seg to segBuckets
    }
}

private fun AudioRange.toJsonArray() = buildJsonArray {
    add(JsonPrimitive(start))
    add(JsonPrimitive(endExclusive))
}

/** Builds the `waveform` JSON object sent to the editor page for single-span or segmented detail requests. */
internal fun buildWaveformJson(
    request: Int,
    sourceRevision: Long,
    range: AudioRange,
    peaks: FloatArray = FloatArray(0),
    segmentSummaries: List<Pair<AudioRange, WaveformSummary>> = emptyList(),
    overview: WaveformSummary? = null,
): JsonObject = buildJsonObject {
    put("request", request)
    put("sourceRevision", sourceRevision)
    put("range", range.toJsonArray())
    put("peaks", buildJsonArray { peaks.forEach { add(JsonPrimitive(it)) } })
    if (segmentSummaries.isNotEmpty()) {
        put("segments", buildJsonArray {
            segmentSummaries.forEach { (seg, segSummary) ->
                add(buildJsonObject {
                    put("range", seg.toJsonArray())
                    put("peaks", buildJsonArray { segSummary.peaks.forEach { add(JsonPrimitive(it)) } })
                })
            }
        })
    }
    overview?.let { put("overview", buildJsonArray { it.peaks.forEach { add(JsonPrimitive(it)) } }) }
}

@Serializable
internal data class AudioEditorCommand(
    val operation: String,
    val sequence: Long,
    val sourceRevision: Long,
    val action: String,
    val selection: List<Long> = emptyList(),
    val exclusions: List<List<Long>> = emptyList(),
    val cursor: Long = 0,
    val mode: String = "result",
    val speed: Float = PlaybackSpeeds.DEFAULT,
    val restartPreview: Boolean = false,
    val request: Int = 0,
    val range: List<Long> = emptyList(),
    val segments: List<List<Long>> = emptyList(),
    val buckets: Int = 256,
    val minPauseSeconds: Float = 1.5f,
    val edgeMarginMillis: Int = 150,
    val expanded: Boolean = false,
    val collapsed: Boolean = false,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
    val generation: Long = 0L,
    val previewEnd: Long? = null,
    val previewExclusions: List<List<Long>>? = null,
    val fineControlsOpen: Boolean? = null,
    val nudgeStepMillis: Long? = null,
)

/** Android adapter for one owned editor operation; every page command carries its identity and source revision. */
class AudioEditorController(
    private val context: Context,
    private val page: LookupPage,
    private val popupController: PopupController,
    private val sentenceRecorder: SentenceRecorder,
    private val recordingSettings: RecordingSettingsRepository? = null,
    private val onVisibilityChanged: (Boolean) -> Unit = {},
    private val onOpenAnkiSettings: () -> Unit = {},
    private val sentenceAudioStaging: SentenceAudioStaging = SentenceAudioStaging(context),
) : LookupPage.AudioEditorActions {
    private val json = Json { ignoreUnknownKeys = true }
    private var retainedContextId: AudioContextId? = null
    private var lastConfirmed: Pair<AudioContextId, AudioEdit>? = null
    private var active: Session? = null
    private var released = false

    private class Session(val contextId: AudioContextId) {
        val id = UUID.randomUUID().toString()
        lateinit var operation: AudioEditorOperation
        var sampleRate: Int = 48_000
        var refresh: Job? = null
        var analysis: Job? = null
        var silenceSettings: Job? = null
        var nudgeSettings: Job? = null
        var ready: Job? = null
        val waveforms = Channel<AudioEditorCommand>(Channel.CONFLATED)
        var waveformRequest = 0
        var cachedOverview: Pair<Long, WaveformSummary>? = null
        var sentOverviewRevision: Long = -1L
        var transferFailed = false
        var cancelled = false
        var blockedCaptureNotified = false
        fun isReady() = this::operation.isInitialized
    }

    init { page.audioEditorActions = this }

    suspend fun edit(
        audioContextId: AudioContextId,
        term: String,
        reading: String,
        duplicateKeep: Boolean = false,
        prepareAudio: suspend (File) -> Boolean = { true },
    ): AudioEditorResult = withContext(Dispatchers.Main) {
        if (released || active != null) return@withContext AudioEditorResult.Cancelled
        val session = Session(audioContextId)
        retainedContextId = audioContextId
        active = session
        var delivered: File? = null
        var exports: AudioExportPreparation? = null
        var presented = false
        try {
            coroutineScope {
                val timeline = sentenceRecorder.prepareEditor(audioContextId) ?: run {
                    showAudioOpenFailure()
                    return@coroutineScope AudioEditorResult.Cancelled
                }
                if (released || session.cancelled || active !== session) return@coroutineScope AudioEditorResult.Cancelled
                session.sampleRate = timeline.sampleRate
                val source = timeline.source ?: run {
                    showAudioOpenFailure()
                    return@coroutineScope AudioEditorResult.Cancelled
                }
                val previous = lastConfirmed?.takeIf { it.first == audioContextId }?.second
                val initial = previous?.takeIf { source.intersect(it.selection) == it.selection }
                    ?: sentenceRecorder.initialBounds(timeline, timeline.sampleRate)?.let(::AudioEdit)
                    ?: AudioEdit(source)
                val exporter = AudioExportPreparation(
                    encode = { edit, speed -> encode(session, edit, speed) },
                    prepare = { file ->
                        session.transferFailed = true
                        prepareAudio(file).also { if (it) session.transferFailed = false }
                    },
                    cacheKey = { recordingSettings?.settings?.first()?.normalizeAudio ?: true },
                )
                exports = exporter
                session.operation = AudioEditorOperation(this, source, initial, onChanged = {
                    if (active === session) send(session) {
                        put("phase", session.operation.phase.name.lowercase())
                        if (session.operation.phase == AudioEditorOperation.Phase.FAILED) {
                            put("error", context.getString(if (session.transferFailed) R.string.audio_editor_transfer_failed else R.string.audio_editor_export_failed))
                        }
                    }
                }, opening = true, preview = { preview(session, it) }) { edit, speed ->
                    exporter.export(edit, speed)
                }
                session.operation.scope.launch {
                    for (request in session.waveforms) {
                        val operation = session.operation
                        if (request.request != session.waveformRequest || request.sourceRevision != operation.sourceRevision) continue
                        val range = AudioRange(request.range[0], request.range[1])
                        val sourceRevision = operation.sourceRevision
                        val source = operation.source
                        val overviewToSend = if (session.sentOverviewRevision != sourceRevision) {
                            val cached = session.cachedOverview?.takeIf { it.first == sourceRevision }?.second
                            cached ?: sentenceRecorder.waveformSummary(source, 200, audioContextId)?.also {
                                if (operation.sourceRevision == sourceRevision) {
                                    session.cachedOverview = sourceRevision to it
                                }
                            }
                        } else {
                            null
                        }
                        if (released || active !== session || request.request != session.waveformRequest ||
                            operation.sourceRevision != sourceRevision
                        ) continue
                        if (overviewToSend != null && overviewToSend.isDigitalSilence && !session.blockedCaptureNotified) {
                            session.blockedCaptureNotified = true
                            Toast.makeText(context, R.string.audio_editor_blocked_capture_warning, Toast.LENGTH_LONG).show()
                        }

                        suspend fun deliverWaveform(
                            peaks: FloatArray = FloatArray(0),
                            segmentSummaries: List<Pair<AudioRange, WaveformSummary>> = emptyList(),
                        ) {
                            val encoded = withContext(Dispatchers.Default) {
                                buildJsonObject {
                                    put("operation", session.id)
                                    put(
                                        "waveform",
                                        buildWaveformJson(
                                            request = request.request,
                                            sourceRevision = sourceRevision,
                                            range = range,
                                            peaks = peaks,
                                            segmentSummaries = segmentSummaries,
                                            overview = overviewToSend,
                                        ),
                                    )
                                }.toString()
                            }
                            if (!released && active === session && request.request == session.waveformRequest &&
                                operation.sourceRevision == sourceRevision
                            ) {
                                if (overviewToSend != null) session.sentOverviewRevision = sourceRevision
                                page.audioEditorMessage(encoded)
                            }
                        }

                        val segments = parseWaveformSegments(request.segments, source) ?: emptyList()
                        if (segments.isNotEmpty()) {
                            val segmentSummaries = mutableListOf<Pair<AudioRange, WaveformSummary>>()
                            var superseded = false
                            for ((seg, segBuckets) in allocateSegmentBuckets(segments, request.buckets)) {
                                if (active !== session || request.request != session.waveformRequest ||
                                    operation.sourceRevision != sourceRevision
                                ) {
                                    superseded = true
                                    break
                                }
                                val segSummary = sentenceRecorder.waveformSummary(seg, segBuckets, audioContextId)
                                if (segSummary != null) segmentSummaries += seg to segSummary
                            }
                            if (!superseded && active === session && request.request == session.waveformRequest &&
                                operation.sourceRevision == sourceRevision && segmentSummaries.isNotEmpty()
                            ) {
                                deliverWaveform(segmentSummaries = segmentSummaries)
                            }
                        } else {
                            val summary = sentenceRecorder.waveformSummary(range, request.buckets, audioContextId)
                            if (active === session && request.request == session.waveformRequest &&
                                operation.sourceRevision == sourceRevision && summary != null
                            ) {
                                deliverWaveform(peaks = summary.peaks)
                            }
                        }
                    }
                }
                if (!popupController.enterAudioEditor()) {
                    showAudioOpenFailure()
                    session.operation.cancel()
                    return@coroutineScope AudioEditorResult.Cancelled
                }
                page.onEditorBack = { page.cancelAudioEditor(session.id) }
                presented = true
                onVisibilityChanged(true)
                val labels = buildJsonObject {
                    put("audio_editor_recording_active", context.getString(R.string.audio_editor_recording_active))
                    put("audio_editor_recording_stopped", context.getString(R.string.audio_editor_recording_stopped))
                    put("audio_editor_limit_reached", context.getString(R.string.audio_editor_limit_reached))
                    put("audio_editor_remaining", context.getString(R.string.audio_editor_remaining))
                    put("audio_editor_limit_toast", context.getString(R.string.audio_editor_limit_toast))
                    put("audio_editor_refreshed_toast", context.getString(R.string.audio_editor_refreshed_toast))
                    put("audio_editor_no_new_toast", context.getString(R.string.audio_editor_no_new_toast))
                    put("audio_editor_new_sound", context.getString(R.string.audio_editor_new_sound))
                    put("audio_editor_found_pauses", context.getString(R.string.audio_editor_found_pauses))
                    put("audio_editor_cut_draft", context.getString(R.string.audio_editor_cut_draft))
                    put("audio_editor_no_silence", context.getString(R.string.audio_editor_no_silence))
                    put("audio_editor_compact", context.getString(R.string.audio_editor_compact))
                    put("audio_editor_expand", context.getString(R.string.audio_editor_expand))
                    put("audio_editor_listen", context.getString(R.string.audio_editor_listen))
                    put("audio_editor_pause", context.getString(R.string.audio_editor_pause))
                    put("audio_editor_discard_title", context.getString(R.string.audio_editor_discard_title))
                    put("audio_editor_discard_message", context.getString(R.string.audio_editor_discard_message))
                    put("audio_editor_keep_editing", context.getString(R.string.audio_editor_keep_editing))
                    put("audio_editor_discard", context.getString(R.string.audio_editor_discard))
                    put("audio_editor_silence_title", context.getString(R.string.audio_editor_silence_title))
                    put("audio_editor_silence_params", context.getString(R.string.audio_editor_silence_params))
                    put("audio_editor_min_pause", context.getString(R.string.audio_editor_min_pause))
                    put("audio_editor_edge_margin", context.getString(R.string.audio_editor_edge_margin))
                    put("audio_editor_cancel", context.getString(R.string.audio_editor_cancel))
                    put("audio_editor_save", context.getString(R.string.audio_editor_save))
                    put("audio_editor_info_title", context.getString(R.string.audio_editor_info_title))
                    put("audio_editor_info_body", context.getString(R.string.audio_editor_info_body))
                    put("audio_editor_understood", context.getString(R.string.audio_editor_understood))
                    put("audio_editor_title", context.getString(R.string.audio_editor_title))
                    put("audio_editor_retained", context.getString(R.string.audio_editor_retained))
                    put("audio_editor_marker_legend", context.getString(R.string.audio_editor_marker_legend))
                    put("audio_editor_from_scan", context.getString(R.string.audio_editor_from_scan))
                    put("audio_editor_start", context.getString(R.string.audio_editor_start))
                    put("audio_editor_end", context.getString(R.string.audio_editor_end))
                    put("audio_editor_to_card", context.getString(R.string.audio_editor_to_card))
                    put("audio_editor_result", context.getString(R.string.audio_editor_result))
                    put("audio_editor_original", context.getString(R.string.audio_editor_original))
                    put("audio_editor_cut", context.getString(R.string.audio_editor_cut))
                    put("audio_editor_find_silence", context.getString(R.string.audio_editor_find_silence))
                    put("audio_editor_undo", context.getString(R.string.audio_editor_undo))
                    put("audio_editor_refresh", context.getString(R.string.audio_editor_refresh))
                    put("audio_editor_without", context.getString(R.string.audio_editor_without))
                    put("audio_editor_add", context.getString(R.string.audio_editor_add))
                    put("audio_editor_retry", context.getString(R.string.audio_editor_retry))
                    put("audio_editor_apply", context.getString(R.string.audio_editor_apply))
                    put("audio_editor_dismiss", context.getString(R.string.audio_editor_dismiss))
                    put("audio_editor_collapse", context.getString(R.string.audio_editor_collapse))
                    put("audio_editor_zoom_in", context.getString(R.string.audio_editor_zoom_in))
                    put("audio_editor_zoom_out", context.getString(R.string.audio_editor_zoom_out))
                    put("audio_editor_speed", context.getString(R.string.audio_editor_speed))
                    put("audio_editor_remove_cut", context.getString(R.string.audio_editor_remove_cut))
                    put("audio_editor_select_cut", context.getString(R.string.audio_editor_select_cut))
                    put("audio_editor_cut_edge_start", context.getString(R.string.audio_editor_cut_edge_start))
                    put("audio_editor_cut_edge_end", context.getString(R.string.audio_editor_cut_edge_end))
                    put("audio_editor_start_handle", context.getString(R.string.audio_editor_start_handle))
                    put("audio_editor_end_handle", context.getString(R.string.audio_editor_end_handle))
                    put("audio_editor_empty_output", context.getString(R.string.audio_editor_empty_output))
                    put("audio_editor_export_failed", context.getString(R.string.audio_editor_export_failed))
                    put("audio_editor_duplicate_keep_title", context.getString(R.string.audio_editor_duplicate_keep_title))
                    put("audio_editor_duplicate_keep_body", context.getString(R.string.audio_editor_duplicate_keep_body))
                    put("audio_editor_duplicate_keep_continue", context.getString(R.string.audio_editor_duplicate_keep_continue))
                    put("audio_editor_duplicate_keep_change_settings", context.getString(R.string.audio_editor_duplicate_keep_change_settings))
                    put("audio_editor_fine_tune", context.getString(R.string.audio_editor_fine_tune))
                    put("audio_editor_nudge_step", context.getString(R.string.audio_editor_nudge_step))
                    put("audio_editor_nudge_step_dec", context.getString(R.string.audio_editor_nudge_step_dec))
                    put("audio_editor_nudge_step_inc", context.getString(R.string.audio_editor_nudge_step_inc))
                    put("audio_editor_auto_preview", context.getString(R.string.audio_editor_auto_preview))
                    put("audio_editor_auto_preview_tip", context.getString(R.string.audio_editor_auto_preview_tip))
                    put("audio_editor_target_clip", context.getString(R.string.audio_editor_target_clip))
                    put("audio_editor_target_cut", context.getString(R.string.audio_editor_target_cut))
                    put("audio_editor_target_draft", context.getString(R.string.audio_editor_target_draft))
                    put("audio_editor_select_target", context.getString(R.string.audio_editor_select_target))
                    put("audio_editor_nudge_start_earlier", context.getString(R.string.audio_editor_nudge_start_earlier))
                    put("audio_editor_nudge_start_later", context.getString(R.string.audio_editor_nudge_start_later))
                    put("audio_editor_nudge_end_earlier", context.getString(R.string.audio_editor_nudge_end_earlier))
                    put("audio_editor_nudge_end_later", context.getString(R.string.audio_editor_nudge_end_later))
                    put("audio_editor_seconds_short", context.getString(R.string.audio_editor_seconds_short))
                    put("audio_editor_fit_selection", context.getString(R.string.audio_editor_fit_selection))
                }

                val savedSettings = recordingSettings?.settings?.first()
                val openPayload = buildJsonObject {
                    put("operation", session.id)
                    put("phase", "opening")
                    put("sourceRevision", session.operation.sourceRevision)
                    put("duplicateKeep", duplicateKeep)
                    put("rtl", context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL)
                    put("sampleRate", session.sampleRate)
                    put("minPauseSeconds", (savedSettings?.minSilenceMillis ?: 1500) / 1000.0)
                    put("edgeMarginMillis", savedSettings?.silenceMarginMillis ?: 150)
                    put("fineControlsOpen", savedSettings?.fineControlsOpen ?: false)
                    put("nudgeStepMillis", savedSettings?.nudgeStepMillis ?: RecordingSettings.DEFAULT_NUDGE_STEP_MILLIS)
                    put("totalFrames", source.endExclusive)
                    put("scanFrame", timeline.scanFrame)
                    put("sourceStart", source.start)
                    put("sourceEnd", source.endExclusive)
                    put("selection", ranges(listOf(initial.selection)).first())
                    put("cuts", ranges(initial.exclusions))
                    put("mode", "result")
                    put("speed", PlaybackSpeeds.DEFAULT.toDouble())
                    put("recording", sentenceRecorder.isRecording(audioContextId))
                    putRetention(timeline)
                    put("term", term)
                    put("reading", reading)
                    put("labels", labels)
                }
                page.openAudioEditor(openPayload.toString())
                session.operation.watchOpening(5000L, ::showAudioOpenFailure)
                when (val result = session.operation.result.await()) {
                    is AudioEditorOperation.Result.Audio -> {
                        delivered = result.file
                        AudioEditorResult.WithAudio(result.file, audioContextId, result.edit)
                    }
                    AudioEditorOperation.Result.WithoutAudio -> AudioEditorResult.WithoutAudio
                    AudioEditorOperation.Result.Cancelled -> AudioEditorResult.Cancelled
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                if (session.isReady()) {
                    session.operation.cancel()
                    session.operation.awaitClosed()
                }
                exports?.close(keep = delivered)
                if (active === session) {
                    sentenceRecorder.stopPreview()
                    if (!released && presented) {
                        page.onEditorBack = null
                        send(session) { put("closed", true) }
                        popupController.resetAudioEditorPresentation()
                        onVisibilityChanged(false)
                    }
                    active = null
                }
            }
        }
    }

    private fun showAudioOpenFailure() {
        Toast.makeText(context, R.string.anki_sentence_audio_open_failed, Toast.LENGTH_SHORT).show()
    }

    override fun onAudioEditorCommand(payload: String) {
        val session = active ?: return
        if (!session.isReady() || payload.length > 65_536) return
        val command = runCatching { json.decodeFromString<AudioEditorCommand>(payload) }.getOrNull() ?: run {
            val identity = runCatching { json.parseToJsonElement(payload).jsonObject["operation"]?.jsonPrimitive?.content }.getOrNull()
            if (identity == session.id) rejectCommand(session)
            return
        }
        if (command.operation != session.id) return
        val operation = session.operation
        if (command.action == "ready") {
            if (operation.phase != AudioEditorOperation.Phase.OPENING || session.ready?.isActive == true) return
            session.ready = operation.scope.launch {
                val view = sentenceRecorder.openEditor(session.contextId) ?: run {
                    showAudioOpenFailure()
                    operation.cancel()
                    return@launch
                }
                session.sampleRate = view.sampleRate
                val range = view.source ?: operation.source
                val previous = lastConfirmed?.takeIf { it.first == session.contextId }?.second
                val initial = previous?.takeIf { range.intersect(it.selection) == it.selection } ?: run {
                    val bounds = sentenceRecorder.initialBounds(view, view.sampleRate) ?: range
                    AudioEdit(AudioRange(operation.edit.selection.start.coerceIn(bounds.start, bounds.endExclusive), bounds.endExclusive))
                }
                if (active !== session || !operation.ready(range, initial, command.sequence)) return@launch
                val revision = operation.sourceRevision
                val sequence = operation.sequence
                send(session) {
                    put("phase", "editing")
                    put("initialSelection", ranges(listOf(initial.selection)).first())
                    put("initialCuts", ranges(initial.exclusions))
                    put("timeline", buildJsonObject {
                        put("sourceRevision", operation.sourceRevision)
                        put("totalFrames", range.endExclusive)
                        put("sourceStart", range.start)
                        put("sourceEnd", range.endExclusive)
                        putRetention(view)
                        put("recording", sentenceRecorder.isRecording(session.contextId))
                    })
                }
                if (previous == null) {
                    val refined = sentenceRecorder.initialSelection(view, view.sampleRate)
                    if (active === session && refined != null && operation.refineInitial(sequence, revision, refined)) send(session) {
                        put("initialSequence", sequence)
                        put("initialSelection", ranges(listOf(refined.selection)).first())
                        put("initialCuts", ranges(refined.exclusions))
                        put("editRevision", operation.editRevision)
                    }
                }
                var previousStatus: JsonObject? = null
                while (isActive && active === session) {
                    val view = sentenceRecorder.view(session.contextId) ?: break
                    val status = buildJsonObject {
                        putRetention(view)
                        val availableEnd = (view.source?.endExclusive ?: operation.source.endExclusive) + view.newFrames
                        put("newFrames", maxOf(0, availableEnd - operation.source.endExclusive))
                        put("recording", sentenceRecorder.isRecording(session.contextId))
                    }
                    if (status != previousStatus) {
                        previousStatus = status
                        send(session) { put("status", status) }
                    }
                    delay(1000)
                }
            }
            return
        }
        when (command.action) {
            "waveform" -> {
                if (operation.phase !in setOf(AudioEditorOperation.Phase.EDITING, AudioEditorOperation.Phase.FAILED) ||
                    command.sourceRevision != operation.sourceRevision || command.request <= session.waveformRequest ||
                    command.range.size != 2 || command.buckets !in 1..512) return
                val range = runCatching { AudioRange(command.range[0], command.range[1]) }.getOrNull() ?: return
                if (range.frames <= 0 || operation.source.intersect(range) != range) return
                parseWaveformSegments(command.segments, operation.source) ?: return
                session.waveformRequest = command.request
                session.waveforms.trySend(command)
                return
            }
            "expand" -> { popupController.setAudioEditorExpanded(command.expanded); return }
            "collapse" -> { popupController.setAudioEditorCollapsed(command.collapsed); return }
            "drag" -> {
                if (command.dx.isFinite() && command.dy.isFinite()) {
                    val density = context.resources.displayMetrics.density
                    popupController.dragBy(command.dx * density, command.dy * density)
                }
                return
            }
            "fit" -> {
                if (command.width.isFinite() && command.height.isFinite() && command.width > 0f && command.height > 0f) {
                    val density = context.resources.displayMetrics.density
                    popupController.fitAudioEditor(command.generation, command.width * density, command.height * density)
                }
                return
            }
            "nudgeSettings" -> {
                val open = command.fineControlsOpen
                val step = command.nudgeStepMillis?.takeIf { it in RecordingSettings.NUDGE_STEP_OPTIONS }
                if (open != null || step != null) {
                    val previousJob = session.nudgeSettings
                    session.nudgeSettings = operation.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        withContext(NonCancellable) {
                            previousJob?.join()
                            if (open != null) recordingSettings?.setFineControlsOpen(open)
                            if (step != null) recordingSettings?.setNudgeStepMillis(step)
                        }
                    }
                }
                return
            }
        }
        if (command.action in setOf("cancel", "without", "settings")) {
            when (command.action) {
                "cancel" -> operation.cancel()
                "without" -> operation.withoutAudio()
                "settings" -> { operation.cancel(); onOpenAnkiSettings() }
            }
            return
        }
        if (command.action == "pause") {
            operation.pause(command.sequence)
            return
        }
        if (command.selection.size != 2 || command.exclusions.any { it.size != 2 }) { rejectCommand(session, command); return }
        val edit = runCatching {
            AudioEdit(AudioRange(command.selection[0], command.selection[1]),
                command.exclusions.map { AudioRange(it[0], it[1]) })
        }.getOrNull() ?: run { rejectCommand(session, command); return }
        val speed = PlaybackSpeeds.resolve(command.speed) ?: run { rejectCommand(session, command); return }
        val previewEnd = if (command.action == "play" && command.previewEnd != null) {
            val end = command.previewEnd
            if (end !in edit.selection.start..edit.selection.endExclusive) { rejectCommand(session, command); return }
            end
        } else null
        val previewEdit = if (command.action == "play" && command.previewExclusions != null) {
            if (command.previewExclusions.any { it.size != 2 }) { rejectCommand(session, command); return }
            runCatching {
                AudioEdit(edit.selection, command.previewExclusions.map { AudioRange(it[0], it[1]) })
            }.getOrNull() ?: run { rejectCommand(session, command); return }
        } else edit
        val restartForSpeed = command.action == "speed" && command.restartPreview && command.mode == "result"
        val usesExistingFrames = command.action in setOf("edit", "play", "seek", "save", "speed", "silenceSettings")
        if (!operation.accept(
                command.sequence, command.sourceRevision, edit, speed,
                allowPreviousSourceRevision = usesExistingFrames,
            )
        ) {
            // Refresh may have published a new source while this command was in flight.
            send(session) {
                put("phase", operation.phase.name.lowercase())
                if (command.action == "speed") {
                    put("speedSequence", command.sequence)
                    put("speed", operation.speed)
                }
                if (command.action in setOf("play", "seek", "edit") || restartForSpeed) {
                    put("previewSequence", command.sequence)
                    put("playing", sentenceRecorder.isPreviewPlaying)
                }
                put("timeline", buildJsonObject {
                    put("sourceRevision", operation.sourceRevision)
                    put("sourceStart", operation.source.start)
                    put("sourceEnd", operation.source.endExclusive)
                    put("totalFrames", operation.source.endExclusive)
                })
            }
            return
        }
        val revision = operation.editRevision
        val sourceRevision = operation.sourceRevision
        send(session) { put("sequence", command.sequence); put("editRevision", revision) }
        val previewMode = if (command.mode == "original") PreviewMode.ORIGINAL else PreviewMode.RESULT
        when (command.action) {
            "edit" -> {
                session.analysis?.cancel()
                operation.pause(command.sequence)
            }
            "play", "seek", "speed" -> {
                if (command.action == "play") {
                    operation.play(
                        previewMode,
                        command.cursor,
                        command.sequence,
                        speed,
                        endFrame = previewEnd,
                        previewEdit = previewEdit,
                    )
                } else if ((command.action == "seek" || restartForSpeed) &&
                    !operation.seek(previewMode, command.cursor, command.sequence, speed)
                ) {
                    send(session) {
                        put("previewSequence", command.sequence)
                        put("playing", false)
                    }
                }
            }
            "save" -> {
                session.analysis?.cancel()
                session.refresh?.cancel()
                operation.save()
                if (operation.phase != AudioEditorOperation.Phase.EXPORTING &&
                    operation.phase != AudioEditorOperation.Phase.FINISHED
                ) {
                    send(session) {
                        put("phase", operation.phase.name.lowercase())
                        put("error", context.getString(R.string.audio_editor_empty_output))
                    }
                }
            }
            "silence" -> {
                session.analysis?.cancel()
                session.analysis = operation.scope.launch {
                    session.silenceSettings?.join()
                    val settings = recordingSettings?.settings?.first()
                    val cuts = sentenceRecorder.findSilence(edit.selection,
                        sampleRate = session.sampleRate,
                        minSilenceMillis = settings?.minSilenceMillis ?: 1500,
                        edgePaddingMillis = settings?.silenceMarginMillis ?: 150,
                        contextId = session.contextId)
                    if (active === session && operation.editRevision == revision &&
                        operation.sourceRevision == sourceRevision
                    ) send(session) {
                        put("request", command.request); put("proposals", ranges(cuts))
                    }
                }
            }
            "silenceSettings" -> {
                if (command.minPauseSeconds.isFinite()) {
                    val minSilenceMillis = (command.minPauseSeconds * 1000.0).roundToLong()
                    val edgeMarginMillis = command.edgeMarginMillis.toLong()
                    if (minSilenceMillis in RecordingSettings.MIN_SILENCE_RANGE &&
                        edgeMarginMillis in RecordingSettings.SILENCE_MARGIN_RANGE
                    ) {
                        val previousJob = session.silenceSettings
                        session.silenceSettings = operation.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            withContext(NonCancellable) {
                                previousJob?.join()
                                recordingSettings?.setMinSilenceMillis(minSilenceMillis)
                                recordingSettings?.setSilenceMarginMillis(edgeMarginMillis)
                            }
                        }
                    }
                }
            }
            "refresh" -> {
                session.analysis?.cancel()
                if (session.refresh?.isActive == true) return
                session.refresh = operation.scope.launch {
                    val view = sentenceRecorder.refresh(session.contextId) ?: return@launch
                    session.sampleRate = view.sampleRate
                    val range = view.source ?: return@launch
                    val previousEnd = operation.source.endExclusive
                    if (active !== session || !operation.append(range)) return@launch
                    send(session) {
                        put("refresh", buildJsonObject {
                            put("addedFrames", range.endExclusive - previousEnd)
                            put("sealed", view.retention.stage == RetentionStage.SEALED)
                            put("limit", view.retention.reason != null && view.retention.reason != RetentionEnd.CAPTURE_STOPPED)
                        })
                        put("timeline", buildJsonObject {
                            put("sourceRevision", operation.sourceRevision)
                            put("totalFrames", range.endExclusive)
                            put("sourceStart", range.start)
                            put("sourceEnd", range.endExclusive)
                            put("recording", sentenceRecorder.isRecording(session.contextId))
                            putRetention(view)
                        })
                    }
                }
            }
        }
    }

    /** The note, rather than an abandoned export, confirms the reusable edit for this scan. */
    fun confirm(result: AudioEditorResult.WithAudio) {
        if (!released && retainedContextId == result.contextId) lastConfirmed = result.contextId to result.edit
    }

    fun releaseContext(id: AudioContextId, cancelActive: Boolean = true) {
        if (retainedContextId == id) retainedContextId = null
        if (lastConfirmed?.first == id) lastConfirmed = null
        if (cancelActive) active?.takeIf { it.contextId == id }?.let {
            it.cancelled = true
            if (it.isReady()) it.operation.cancel()
        }
    }

    val isActive: Boolean get() = active != null

    fun cancelActive() {
        val session = active ?: return
        session.cancelled = true
        if (session.isReady()) session.operation.cancel()
    }

    val canFinish: Boolean get() = active?.let {
        it.isReady() && it.operation.phase in setOf(AudioEditorOperation.Phase.EDITING,
            AudioEditorOperation.Phase.FAILED, AudioEditorOperation.Phase.EXPORTING)
    } == true

    fun requestSave(): Boolean {
        val session = active?.takeIf { canFinish } ?: return false
        page.saveAudioEditor(session.id)
        return true
    }

    /** Detach callbacks synchronously before the host destroys its WebView. Owned cleanup may finish later. */
    fun release() {
        if (released) return
        released = true
        page.onEditorBack = null
        page.audioEditorActions = null
        active?.let {
            it.cancelled = true
            if (it.isReady()) it.operation.cancel()
        }
        popupController.resetAudioEditorPresentation()
        onVisibilityChanged(false)
        retainedContextId = null
        lastConfirmed = null
    }

    private suspend fun encode(session: Session, edit: AudioEdit, speed: Float): File? {
        session.transferFailed = false
        var file: File? = null
        var transferred = false
        return try {
            val output = withContext(Dispatchers.IO) {
                sentenceAudioStaging.create().also { file = it }
            }
            withContext(Dispatchers.IO) {
                val outcome = sentenceRecorder.export(edit, output, sampleRate = session.sampleRate, contextId = session.contextId, speed = speed)
                if (outcome?.isDigitalSilence == true) withContext(Dispatchers.Main) {
                    if (active === session) {
                        session.blockedCaptureNotified = true
                        Toast.makeText(context, R.string.audio_editor_blocked_capture_warning, Toast.LENGTH_LONG).show()
                    }
                } else if (outcome?.isQuiet == true) withContext(Dispatchers.Main) {
                    if (active === session) Toast.makeText(context, R.string.audio_editor_quiet_warning, Toast.LENGTH_SHORT).show()
                }
                if (outcome == null) null else output
            }.also { transferred = it != null }
        } finally {
            if (!transferred) withContext(NonCancellable + Dispatchers.IO) { file?.delete() }
        }
    }

    private suspend fun preview(session: Session, request: AudioEditorOperation.Preview) {
        fun message(body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
            if (request.isCurrent) send(session) { put("previewSequence", request.sequence); body() }
        }
        var terminalSent = false
        fun finished() {
            if (!terminalSent && session.operation.previewFinished(request)) {
                terminalSent = true
                message { put("playing", false) }
            }
        }
        fun failed() {
            if (request.isCurrent) {
                finished()
                Toast.makeText(context, R.string.audio_editor_preview_failed, Toast.LENGTH_SHORT).show()
            }
        }
        try {
            val edit = request.edit
            if (edit == null) {
                sentenceRecorder.stopPreview()
                message { put("playing", false) }
            } else {
                sentenceRecorder.startPreview(edit, request.mode, request.cursor,
                    onProgress = { frame -> message { put("cursor", frame) } },
                    onComplete = ::finished,
                    onStopped = ::finished,
                    onError = { failure ->
                        Log.w("AudioEditorController", "Audio preview failed: $failure")
                        failed()
                    }, contextId = session.contextId, speed = request.speed, canStart = { request.isCurrent }, endFrame = request.endFrame)
                if (sentenceRecorder.isPreviewPlaying) {
                    message { put("playing", true) }
                } else {
                    finished()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { failed() }
    }

    private fun rejectCommand(session: Session, command: AudioEditorCommand? = null) = send(session) {
        put("phase", session.operation.phase.name.lowercase())
        if (command != null && command.action in setOf("play", "seek", "edit", "speed")) {
            put("previewSequence", command.sequence)
            put("playing", sentenceRecorder.isPreviewPlaying)
        }
        put("error", context.getString(R.string.audio_editor_export_failed))
    }

    private fun send(session: Session, body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        if (released || active !== session) return
        page.audioEditorMessage(buildJsonObject { put("operation", session.id); body() }.toString())
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putRetention(view: AudioTimelineView) {
        put("newFrames", view.newFrames)
        put("limit", view.retention.reason != null && view.retention.reason != RetentionEnd.CAPTURE_STOPPED)
        put("reason", view.retention.reason?.name?.lowercase() ?: "")
        put("remainingMillis", maxOf(0L, view.retention.cutoffMillis - SystemClock.elapsedRealtime()))
    }

    private fun ranges(rows: List<AudioRange>) = buildJsonArray {
        rows.forEach { add(it.toJsonArray()) }
    }
}
