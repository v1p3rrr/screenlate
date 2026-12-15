package com.vpr.screenlate.core.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class SilenceDetectorTest {

    private val sampleRate = 1000 // 1000 frames per second for simple synthetic fixtures

    @Test
    fun detectLeadingQuietFindsQuietIntervalWhenLongerThanFiveSeconds() {
        // 6 seconds silence + 2 seconds sound (440 Hz at ~0.5 amplitude)
        val silenceFrames = 6000
        val soundFrames = 2000
        val totalFrames = silenceFrames + soundFrames
        val pcm = createTonePcm(totalFrames, soundStart = silenceFrames, soundEnd = totalFrames)

        val quiet = SilenceDetector.detectLeadingQuiet(
            ByteArrayInputStream(pcm),
            AudioRange(0, totalFrames.toLong()),
            sampleRate,
        )

        assertThat(quiet).isNotNull()
        assertThat(quiet!!.start).isEqualTo(0L)
        // Leading quiet should end near 6000 frames (within window resolution of 50 ms = 50 frames)
        assertThat(quiet.endExclusive).isAtLeast(5950L)
        assertThat(quiet.endExclusive).isAtMost(6050L)

        // Refine with InitialSelection
        val initial = AudioRange(0, totalFrames.toLong())
        val refined = InitialSelection.refine(initial, quiet, sampleRate)
        // Refined start should be quiet.endExclusive - 150 ms (150 frames)
        assertThat(refined.start).isWithin(50L).of(5850L)
        assertThat(refined.endExclusive).isEqualTo(totalFrames.toLong())
    }

    @Test
    fun detectLeadingQuietRefinesOnsetToFinePrecision() {
        val rate = 48_000
        // 5.5 s + 46 ms of digital zeros followed by 1.5 s of 220 Hz speech-like tone.
        // Without fine refinement, coarse 50 ms windows would place onset at 5.500 s (46 ms early).
        val soundStart = rate * 5500 / 1000 + rate * 46 / 1000
        val totalFrames = rate * 7
        val pcm = ByteArray(totalFrames * 2)
        writeTone(pcm, soundStart, totalFrames, sampleRate = rate, freqHz = 220.0, rms = 0.20)
        val range = AudioRange(0, totalFrames.toLong())

        val quiet = SilenceDetector.detectLeadingQuiet(
            stream = ByteArrayInputStream(pcm),
            range = range,
            sampleRate = rate,
            readSlice = sliceReader(pcm, baseFrame = 0L),
        )

        assertThat(quiet).isNotNull()
        assertThat(quiet!!.start).isEqualTo(0L)
        assertThat(quiet.endExclusive).isWithin(rate * 2L / 1000L).of(soundStart.toLong())
    }

    @Test
    fun detectLeadingQuietAbstainsWhenShorterThanFiveSeconds() {
        // 4 seconds silence + 4 seconds sound
        val silenceFrames = 4000
        val soundFrames = 4000
        val totalFrames = silenceFrames + soundFrames
        val pcm = createTonePcm(totalFrames, soundStart = silenceFrames, soundEnd = totalFrames)

        val quiet = SilenceDetector.detectLeadingQuiet(
            ByteArrayInputStream(pcm),
            AudioRange(0, totalFrames.toLong()),
            sampleRate,
        )

        assertThat(quiet).isNull()
    }

    @Test
    fun detectLeadingQuietAbstainsWhenEntireAudioIsSilent() {
        val totalFrames = 10000
        val pcm = ByteArray(totalFrames * 2) // all zeros

        val quiet = SilenceDetector.detectLeadingQuiet(
            ByteArrayInputStream(pcm),
            AudioRange(0, totalFrames.toLong()),
            sampleRate,
        )

        assertThat(quiet).isNull()
    }

    @Test
    fun findSilenceCutsUsesZeroMarginForDigitalSilencePause() {
        // 2s sound + 2s digital zeros (paused video) + 2s sound
        // Digital silence automatically omits the 150 ms edge margin.
        val totalFrames = 6000
        val pcm = ByteArray(totalFrames * 2)

        writeTone(pcm, 0, 2000)
        writeTone(pcm, 4000, 6000)

        val cuts = SilenceDetector.findSilenceCuts(
            stream = ByteArrayInputStream(pcm),
            range = AudioRange(100, 100 + totalFrames.toLong()),
            sampleRate = sampleRate,
            minSilenceMillis = 1500,
            edgePaddingMillis = 150,
            readSlice = sliceReader(pcm, baseFrame = 100L),
        )

        assertThat(cuts.size).isEqualTo(1)
        val cut = cuts[0]
        assertThat(cut.start).isWithin(15L).of(2100L)
        assertThat(cut.endExclusive).isWithin(15L).of(4100L)
    }

    @Test
    fun findSilenceCutsRefinesEdgesToFinePrecisionWhenSoundCrossesCoarseWindow() {
        val rate = 48_000
        val totalFrames = rate * 5
        val pcm = ByteArray(totalFrames * 2)
        // Sound stops 2 ms into the 1.000..1.050 s coarse window and resumes 48 ms into the 3.000..3.050 s window.
        val pauseStart = rate * 1002 / 1000
        val pauseEnd = rate * 3048 / 1000
        writeTone(pcm, 0, pauseStart, sampleRate = rate, freqHz = 220.0, rms = 0.20)
        writeTone(pcm, pauseEnd, totalFrames, sampleRate = rate, freqHz = 220.0, rms = 0.20)

        val cuts = SilenceDetector.findSilenceCuts(
            stream = ByteArrayInputStream(pcm),
            range = AudioRange(0, totalFrames.toLong()),
            sampleRate = rate,
            minSilenceMillis = 1500,
            edgePaddingMillis = 150,
            readSlice = sliceReader(pcm, baseFrame = 0L),
        )

        assertThat(cuts).hasSize(1)
        val toleranceFrames = rate * 2L / 1000L // ±2 ms
        assertThat(cuts[0].start).isWithin(toleranceFrames).of(pauseStart.toLong())
        assertThat(cuts[0].endExclusive).isWithin(toleranceFrames).of(pauseEnd.toLong())
    }

    @Test
    fun findSilenceCutsDetectsPauseSlightlyAboveMinimumAcrossCoarseBoundaries() {
        val rate = 48_000
        val totalFrames = rate * 4
        val pcm = ByteArray(totalFrames * 2)
        // Pause is 1530 ms (1005..2535 ms), straddling two 50 ms speech windows so coarse pass sees only 1450 ms.
        val pauseStart = rate * 1005 / 1000
        val pauseEnd = rate * 2535 / 1000
        writeTone(pcm, 0, pauseStart, sampleRate = rate, freqHz = 220.0, rms = 0.20)
        writeTone(pcm, pauseEnd, totalFrames, sampleRate = rate, freqHz = 220.0, rms = 0.20)

        val cuts = SilenceDetector.findSilenceCuts(
            stream = ByteArrayInputStream(pcm),
            range = AudioRange(0, totalFrames.toLong()),
            sampleRate = rate,
            minSilenceMillis = 1500,
            edgePaddingMillis = 150,
            readSlice = sliceReader(pcm, baseFrame = 0L),
        )

        assertThat(cuts).hasSize(1)
        val toleranceFrames = rate * 2L / 1000L
        assertThat(cuts[0].start).isWithin(toleranceFrames).of(pauseStart.toLong())
        assertThat(cuts[0].endExclusive).isWithin(toleranceFrames).of(pauseEnd.toLong())
    }

    @Test
    fun findSilenceCutsHandlesDigitalPauseWithPlayerFadeRamps() {
        val rate = 48_000
        val totalFrames = rate * 5
        val pcm = ByteArray(totalFrames * 2)
        val fadeFrames = rate * 20 / 1000 // 20 ms AudioFlinger-style fade-out/fade-in
        val pauseStart = rate * 1500 / 1000
        val pauseEnd = rate * 3500 / 1000

        writeTone(pcm, 0, pauseStart, sampleRate = rate, freqHz = 220.0, rms = 0.20)
        // Linear fade-out over [pauseStart - fadeFrames, pauseStart)
        for (i in 0 until fadeFrames) {
            val frame = pauseStart - fadeFrames + i
            val scale = (fadeFrames - i).toDouble() / fadeFrames
            val s = (decodePcm16Sample(pcm, frame * 2) * scale).toInt()
            encodePcm16Sample(pcm, frame * 2, s)
        }
        writeTone(pcm, pauseEnd, totalFrames, sampleRate = rate, freqHz = 220.0, rms = 0.20)
        // Linear fade-in over [pauseEnd, pauseEnd + fadeFrames)
        for (i in 0 until fadeFrames) {
            val frame = pauseEnd + i
            val scale = (i + 1).toDouble() / fadeFrames
            val s = (decodePcm16Sample(pcm, frame * 2) * scale).toInt()
            encodePcm16Sample(pcm, frame * 2, s)
        }

        val cuts = SilenceDetector.findSilenceCuts(
            stream = ByteArrayInputStream(pcm),
            range = AudioRange(0, totalFrames.toLong()),
            sampleRate = rate,
            minSilenceMillis = 1500,
            edgePaddingMillis = 150,
            readSlice = sliceReader(pcm, baseFrame = 0L),
        )

        assertThat(cuts).hasSize(1)
        // Cut removes all digital zeros and lands inside the quietest bottom tail of the 20 ms ramps.
        assertThat(cuts[0].start).isAtLeast((pauseStart - fadeFrames).toLong())
        assertThat(cuts[0].start).isAtMost(pauseStart.toLong())
        assertThat(cuts[0].endExclusive).isAtLeast(pauseEnd.toLong())
        assertThat(cuts[0].endExclusive).isAtMost((pauseEnd + fadeFrames).toLong())
    }

    @Test
    fun findSilenceCutsIgnoresShortSilenceBelowMinimum() {
        // 2s sound + 1s silence (< 1.5s) + 2s sound
        val totalFrames = 5000
        val pcm = ByteArray(totalFrames * 2)
        writeTone(pcm, 0, 2000)
        writeTone(pcm, 3000, 5000)

        val cuts = SilenceDetector.findSilenceCuts(
            ByteArrayInputStream(pcm),
            AudioRange(0, totalFrames.toLong()),
            sampleRate,
            minSilenceMillis = 1500,
            edgePaddingMillis = 150,
        )

        assertThat(cuts).isEmpty()
    }

    @Test
    fun findSilenceCutsAbstainsWhenLouderRegionDoesNotClearQuietThreshold() {
        // The review fixture: RMS 0.10 background with one louder second at RMS 0.22.
        // Their 2.2x contrast used to pass, while the 2.5x threshold classified everything as quiet.
        val totalFrames = 5000
        val pcm = ByteArray(totalFrames * 2)
        writeTone(pcm, 0, totalFrames, rms = 0.10)
        writeTone(pcm, 2000, 3000, rms = 0.22)

        val cuts = SilenceDetector.findSilenceCuts(
            ByteArrayInputStream(pcm),
            AudioRange(0, totalFrames.toLong()),
            sampleRate,
        )

        assertThat(cuts).isEmpty()
    }

    @Test
    fun findSilenceCutsAbstainsForUniformlyQuietNonZeroAudio() {
        val totalFrames = 6000
        val pcm = ByteArray(totalFrames * 2)
        writeTone(pcm, 0, totalFrames, rms = 0.01)

        val cuts = SilenceDetector.findSilenceCuts(
            ByteArrayInputStream(pcm),
            AudioRange(0, totalFrames.toLong()),
            sampleRate,
        )

        assertThat(cuts).isEmpty()
    }

    @Test
    fun findSilenceCutsAbstainsForUniformNoise() {
        val totalFrames = 6000
        val pcm = ByteArray(totalFrames * 2)
        val random = java.util.Random(42)
        for (i in 0 until totalFrames) {
            val sample = ((random.nextDouble() * 2.0 - 1.0) * 3276.8).toInt()
            pcm[i * 2] = (sample and 0xFF).toByte()
            pcm[i * 2 + 1] = (sample shr 8).toByte()
        }

        val cuts = SilenceDetector.findSilenceCuts(
            ByteArrayInputStream(pcm),
            AudioRange(0, totalFrames.toLong()),
            sampleRate,
        )

        assertThat(cuts).isEmpty()
    }

    @Test
    fun findSilenceCutsFindsPauseAboveNonZeroBackgroundWithPreservedPadding() {
        val rate = 48_000
        val totalFrames = rate * 6
        val pcm = ByteArray(totalFrames * 2)
        writeTone(pcm, 0, totalFrames, sampleRate = rate, freqHz = 220.0, rms = 0.05)
        writeTone(pcm, 0, rate * 2, sampleRate = rate, freqHz = 220.0, rms = 0.20)
        writeTone(pcm, rate * 4, totalFrames, sampleRate = rate, freqHz = 220.0, rms = 0.20)

        val cuts = SilenceDetector.findSilenceCuts(
            stream = ByteArrayInputStream(pcm),
            range = AudioRange(0, totalFrames.toLong()),
            sampleRate = rate,
            minSilenceMillis = 1500,
            edgePaddingMillis = 150,
            readSlice = sliceReader(pcm, baseFrame = 0L),
        )

        assertThat(cuts.size).isEqualTo(1)
        val toleranceFrames = rate * 5L / 1000L
        assertThat(cuts[0].start).isWithin(toleranceFrames).of(rate * 2150L / 1000L)
        assertThat(cuts[0].endExclusive).isWithin(toleranceFrames).of(rate * 3850L / 1000L)
    }

    @Test
    fun analysisRejectsMoreThanThirtyMinutesBeforeReading() {
        val unread = object : java.io.InputStream() {
            override fun read(): Int = error("Rejected analysis must not read")
        }

        org.junit.Assert.assertThrows(java.io.IOException::class.java) {
            SilenceDetector.findSilenceCuts(unread, AudioRange(0, 1_800_001), sampleRate)
        }
    }

    @Test
    fun findSilenceCutsRejectsNegativeParameters() {
        val pcm = ByteArray(200)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            SilenceDetector.findSilenceCuts(ByteArrayInputStream(pcm), AudioRange(0, 100), sampleRate, minSilenceMillis = -1)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            SilenceDetector.findSilenceCuts(ByteArrayInputStream(pcm), AudioRange(0, 100), sampleRate, edgePaddingMillis = -1)
        }
    }

    @Test
    fun analysisStopsAtItsCancellationCheckpoint() {
        var checks = 0

        org.junit.Assert.assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            SilenceDetector.findSilenceCuts(
                ByteArrayInputStream(ByteArray(2000)), AudioRange(0, 1000), sampleRate,
                checkActive = {
                    checks++
                    if (checks == 2) throw kotlinx.coroutines.CancellationException("Stop analysis")
                },
            )
        }
    }

    private fun sliceReader(pcm: ByteArray, baseFrame: Long): (AudioRange) -> ByteArray {
        return { slice ->
            val from = ((slice.start - baseFrame) * 2L).toInt()
            val to = ((slice.endExclusive - baseFrame) * 2L).toInt()
            pcm.copyOfRange(from, to)
        }
    }

    private fun createTonePcm(totalFrames: Int, soundStart: Int, soundEnd: Int): ByteArray {
        val pcm = ByteArray(totalFrames * 2)
        writeTone(pcm, soundStart, soundEnd)
        return pcm
    }

    private fun writeTone(
        pcm: ByteArray,
        start: Int,
        end: Int,
        rms: Double? = null,
        sampleRate: Int = this.sampleRate,
        freqHz: Double = 10.0,
    ) {
        val amplitude = rms?.let { it * 32768 * sqrt(2.0) } ?: 16000.0
        for (i in start until end) {
            val sample = (sin(2 * PI * freqHz * i / sampleRate) * amplitude).toInt()
            pcm[i * 2] = (sample and 0xFF).toByte()
            pcm[i * 2 + 1] = (sample shr 8).toByte()
        }
    }
}
