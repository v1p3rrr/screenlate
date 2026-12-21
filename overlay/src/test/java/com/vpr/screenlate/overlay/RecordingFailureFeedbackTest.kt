package com.vpr.screenlate.overlay

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.media.AudioRange
import com.vpr.screenlate.core.media.PcmCoordinatorFailure
import com.vpr.screenlate.core.media.SentenceRecordingState
import com.vpr.screenlate.core.media.WaveformSummary
import com.vpr.screenlate.overlay.capture.CaptureConsent
import com.vpr.screenlate.overlay.capture.CaptureException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test

class RecordingFailureFeedbackTest {
    @Test
    fun `every PcmCoordinatorFailure maps to a distinct string resource`() {
        val resources = PcmCoordinatorFailure.entries.map { it.messageRes() }
        assertThat(resources.distinct()).hasSize(PcmCoordinatorFailure.entries.size)
    }

    @Test
    fun `RecordingFailureTracker notifies once per Failed transition`() {
        val tracker = RecordingFailureTracker()
        val first = SentenceRecordingState.Failed(PcmCoordinatorFailure.STORAGE_QUOTA_EXCEEDED)

        assertThat(tracker.messageFor(SentenceRecordingState.Idle)).isNull()
        assertThat(tracker.messageFor(first)).isEqualTo(R.string.overlay_recording_failed_storage_quota)
        // Re-collecting the same Failed instance must not fire a duplicate Toast.
        assertThat(tracker.messageFor(first)).isNull()

        // Returning to a non-failed state resets so a future failure notifies again.
        assertThat(tracker.messageFor(SentenceRecordingState.Recording(1L))).isNull()
        val second = SentenceRecordingState.Failed(PcmCoordinatorFailure.STORAGE_QUOTA_EXCEEDED)
        assertThat(tracker.messageFor(second)).isEqualTo(R.string.overlay_recording_failed_storage_quota)
    }

    @Test
    fun `WaveformSummary distinguishes exact digital silence from quiet audio`() {
        val silent = WaveformSummary(AudioRange(0, 48000), 4, floatArrayOf(0f, 0f, 0f, 0f))
        val quiet = WaveformSummary(AudioRange(0, 48000), 4, floatArrayOf(0f, 0.005f, 0f, 0f))

        assertThat(silent.isDigitalSilence).isTrue()
        assertThat(quiet.isDigitalSilence).isFalse()
    }

    @Test
    fun `CaptureConsent propagates AudioPermissionBlocked when rationale is false`() {
        val consent = CaptureConsent<String>()
        assertThrows(CaptureException.AudioPermissionBlocked::class.java) {
            runBlocking {
                consent.request(timeoutMillis = 1000L) { id ->
                    consent.attach(id) {}
                    consent.fail(id, CaptureException.AudioPermissionBlocked())
                }
            }
        }
    }
}
