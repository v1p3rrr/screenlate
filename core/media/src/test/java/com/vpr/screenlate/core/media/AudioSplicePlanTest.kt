package com.vpr.screenlate.core.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class AudioSplicePlanTest {

    private val rate = 48_000

    @Test
    fun phaseAlignmentAlignsAntiPhaseSineWavesWithoutCancellation() {
        val totalFrames = rate * 2
        val pcm = ByteArray(totalFrames * 2)
        val freq = 200.0 // period = 240 frames (5 ms); half-period = 120 frames (2.5 ms)
        val amp = 12_000.0
        val cutStart = rate / 2 // 0.5 s
        val cutEnd = rate // 1.0 s

        // Left side: +sin(2*pi*200*t). Right side: exact anti-phase -sin(2*pi*200*t).
        for (i in 0 until cutStart) {
            encodePcm16Sample(pcm, i * 2, (sin(2.0 * PI * freq * i / rate) * amp).toInt())
        }
        for (i in cutEnd until totalFrames) {
            encodePcm16Sample(pcm, i * 2, (-sin(2.0 * PI * freq * i / rate) * amp).toInt())
        }

        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(cutStart.toLong(), cutEnd.toLong())))
        val plan = AudioSplicePlan.resolve(edit, rate, sliceReader(pcm))

        assertThat(plan.seams).hasSize(1)
        val seam = plan.seams[0]
        assertThat(seam.fadeFrames).isEqualTo(rate * 16 / 1000)
        // tail[0] starts at (24000 - 768) % 240 = 192 (+sin), while head[s] is -sin(s) = +sin(120 + s).
        // Exact constructive phase match is 120 + s ≡ 192 (mod 240) -> s ≡ 72 (mod 240).
        val phaseMod = seam.shiftFrames % 240
        assertThat(phaseMod).isWithin(2).of(72)

        val spliced = AudioEditInputStream(ByteArrayInputStream(pcm), edit, plan).use { it.readBytes() }
        assertThat(spliced.size).isEqualTo((plan.outputFrames * 2L).toInt())

        // Verify the blended seam maintains full wave RMS (~0.366 * 0.707) without anti-phase dip.
        val seamStartFrame = cutStart - seam.fadeFrames
        val seamRms = windowRms(spliced, seamStartFrame, seamStartFrame + seam.fadeFrames)
        val expectedRms = (amp / 32768.0) / sqrt(2.0)
        assertThat(seamRms).isGreaterThan((expectedRms * 0.90).toFloat())

        // Verify smooth sample-to-sample derivative across the entire seam (no step click).
        val maxStep = maxSampleDelta(spliced, seamStartFrame - 10, seamStartFrame + seam.fadeFrames + 10)
        val maxPureSineStep = (2.0 * PI * freq / rate * amp).toInt()
        assertThat(maxStep).isAtMost((maxPureSineStep * 1.4).toInt())
    }

    @Test
    fun fadeOutAndFadeInRampsBlendSmoothlyWithoutZeroDip() {
        val totalFrames = rate * 2
        val pcm = ByteArray(totalFrames * 2)
        val freq = 220.0
        val amp = 14_000.0
        val cutStart = rate / 2
        val cutEnd = rate
        val rampFrames = rate * 20 / 1000 // 20 ms linear AudioFlinger-style ramp

        // Continuous tone with linear fade-out before cutStart and linear fade-in after cutEnd.
        for (i in 0 until cutStart) {
            val scale = if (i >= cutStart - rampFrames) (cutStart - i).toDouble() / rampFrames else 1.0
            encodePcm16Sample(pcm, i * 2, (sin(2.0 * PI * freq * i / rate) * amp * scale).toInt())
        }
        for (i in cutEnd until totalFrames) {
            val offset = i - cutEnd
            val scale = if (offset < rampFrames) (offset + 1).toDouble() / rampFrames else 1.0
            encodePcm16Sample(pcm, i * 2, (sin(2.0 * PI * freq * i / rate) * amp * scale).toInt())
        }

        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(cutStart.toLong(), cutEnd.toLong())))
        val rawButtSplice = AudioEditInputStream(ByteArrayInputStream(pcm), edit).use { it.readBytes() }
        val plan = AudioSplicePlan.resolve(edit, rate, sliceReader(pcm))
        val smoothSplice = AudioEditInputStream(ByteArrayInputStream(pcm), edit, plan).use { it.readBytes() }

        // Measure minimum 5 ms RMS around the splice point: raw butt-splice drops near zero; smooth splice stays strong.
        val win5ms = rate * 5 / 1000
        val rawMinRms = minWindowRms(rawButtSplice, cutStart - rampFrames, cutStart + rampFrames, win5ms)
        val smoothCenter = cutStart - plan.seams[0].fadeFrames / 2
        val smoothMinRms = minWindowRms(smoothSplice, smoothCenter - rampFrames, smoothCenter + rampFrames, win5ms)

        assertThat(rawMinRms).isLessThan(0.05f)
        assertThat(smoothMinRms).isGreaterThan(rawMinRms * 3.0f)
    }

    @Test
    fun quietBoundariesSkipPhaseShift() {
        val totalFrames = rate * 2
        val pcm = ByteArray(totalFrames * 2) // all zeros around the cut
        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(rate / 2L, rate.toLong())))
        val plan = AudioSplicePlan.resolve(edit, rate, sliceReader(pcm))

        assertThat(plan.seams).hasSize(1)
        assertThat(plan.seams[0].fadeFrames).isEqualTo(rate * 16 / 1000)
        assertThat(plan.seams[0].shiftFrames).isEqualTo(0)
    }

    @Test
    fun shortSegmentsSafelyClampWithoutSeamCollisionAndStreamExactOutputFrames() {
        val totalFrames = rate
        val pcm = ByteArray(totalFrames * 2) { (it % 97).toByte() }
        // Multiple short kept segments (10 ms, 12 ms, 10 ms) separated by cuts.
        val edit = AudioEdit(
            selection = AudioRange(0, 3000L),
            exclusions = listOf(AudioRange(500L, 1000L), AudioRange(1600L, 2200L)),
        )
        // Kept: [0, 500) (500f), [1000, 1600) (600f), [2200, 3000) (800f)
        val plan = AudioSplicePlan.resolve(edit, rate, sliceReader(pcm))

        val streamed = AudioEditInputStream(ByteArrayInputStream(pcm.copyOf(6000)), edit, plan).use { it.readBytes() }
        assertThat(streamed.size).isEqualTo((plan.outputFrames * 2L).toInt())

        // Verify sourceFrame is monotonic from 0..outputFrames.
        var prev = -1L
        for (offset in 0L..plan.outputFrames step 17L) {
            val src = plan.sourceFrame(offset)
            assertThat(src).isAtLeast(prev)
            assertThat(src).isAtLeast(edit.selection.start)
            assertThat(src).isAtMost(edit.selection.endExclusive)
            prev = src
        }
        assertThat(plan.sourceFrame(plan.outputFrames)).isEqualTo(edit.selection.endExclusive)
    }

    @Test
    fun slicePreservesPreResolvedPhaseShiftForInnerSeam() {
        val totalFrames = rate * 3
        val pcm = ByteArray(totalFrames * 2)
        val cutStart = rate
        val cutEnd = rate * 2
        for (i in 0 until cutStart) {
            encodePcm16Sample(pcm, i * 2, (sin(2.0 * PI * 200.0 * i / rate) * 12_000.0).toInt())
        }
        for (i in cutEnd until totalFrames) {
            encodePcm16Sample(pcm, i * 2, (-sin(2.0 * PI * 200.0 * i / rate) * 12_000.0).toInt())
        }
        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(cutStart.toLong(), cutEnd.toLong())))
        val full = AudioSplicePlan.resolve(edit, rate, sliceReader(pcm))
        val window = AudioRange((cutStart - rate / 4).toLong(), (cutEnd + rate / 4).toLong())
        val sliced = full.slice(window, rate)

        assertThat(sliced.seams).containsExactlyElementsIn(full.seams)
    }

    @Test
    fun slicePreservesPhaseAlignmentWhenWindowTrimsLeftOfSeam() {
        val totalFrames = rate * 2
        val pcm = ByteArray(totalFrames * 2)
        val freq = 200.0
        val amp = 12_000.0
        val cutStart = rate / 2
        val cutEnd = rate
        for (i in 0 until cutStart) {
            encodePcm16Sample(pcm, i * 2, (sin(2.0 * PI * freq * i / rate) * amp).toInt())
        }
        for (i in cutEnd until totalFrames) {
            encodePcm16Sample(pcm, i * 2, (-sin(2.0 * PI * freq * i / rate) * amp).toInt())
        }
        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(cutStart.toLong(), cutEnd.toLong())))
        val full = AudioSplicePlan.resolve(edit, rate, sliceReader(pcm))
        val orig = full.seams[0]
        // Leave only 1000 frames on the left (availA = 500 < orig.fadeFrames = 768) and full right side.
        val window = AudioRange((cutStart - 1000).toLong(), totalFrames.toLong())
        val sliced = full.slice(window, rate, sliceReader(pcm))
        val seam = sliced.seams[0]
        val delta = orig.fadeFrames - seam.fadeFrames
        assertThat(seam.fadeFrames).isEqualTo(500)
        assertThat(seam.shiftFrames).isEqualTo(orig.shiftFrames + delta)

        // Verify the trimmed splice stays constructively aligned without anti-phase dip.
        val subEdit = AudioEdit(window, edit.exclusions)
        val windowPcm = pcm.copyOfRange((window.start * 2L).toInt(), (window.endExclusive * 2L).toInt())
        val spliced = AudioEditInputStream(ByteArrayInputStream(windowPcm), subEdit, sliced).use { it.readBytes() }
        val seamStartFrame = 1000 - seam.fadeFrames
        val seamRms = windowRms(spliced, seamStartFrame, seamStartFrame + seam.fadeFrames)
        val expectedRms = (amp / 32768.0) / sqrt(2.0)
        assertThat(seamRms).isGreaterThan((expectedRms * 0.90).toFloat())
    }

    @Test
    fun sliceReResolvesPhaseAlignmentWhenWindowTrimsRightOfSeam() {
        val totalFrames = rate * 2
        val pcm = ByteArray(totalFrames * 2)
        val freq = 200.0
        val amp = 12_000.0
        val cutStart = rate / 2
        val cutEnd = rate
        for (i in 0 until cutStart) {
            encodePcm16Sample(pcm, i * 2, (sin(2.0 * PI * freq * i / rate) * amp).toInt())
        }
        for (i in cutEnd until totalFrames) {
            encodePcm16Sample(pcm, i * 2, (-sin(2.0 * PI * freq * i / rate) * amp).toInt())
        }
        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(cutStart.toLong(), cutEnd.toLong())))
        val full = AudioSplicePlan.resolve(edit, rate, sliceReader(pcm))
        // Leave 1200 frames on the right (availB = 600 < orig.fadeFrames + orig.shiftFrames).
        val window = AudioRange(0L, (cutEnd + 1200).toLong())
        val sliced = full.slice(window, rate, sliceReader(pcm))
        val seam = sliced.seams[0]
        assertThat(seam.fadeFrames).isEqualTo(600)
        assertThat(seam.shiftFrames).isEqualTo(0)

        // Leave 1600 frames on the right (availB = 800, fade = 768, maxShift = 32 -> small room;
        // leave 2000 frames -> availB = 1000, fade = 768, maxShift = 232 -> finds constructive shift).
        val window2 = AudioRange(0L, (cutEnd + 2000).toLong())
        val sliced2 = full.slice(window2, rate, sliceReader(pcm))
        val seam2 = sliced2.seams[0]
        assertThat(seam2.fadeFrames).isEqualTo(768)
        assertThat(seam2.shiftFrames % 240).isWithin(2).of(72)
    }

    private fun sliceReader(pcm: ByteArray): (AudioRange) -> ByteArray = { slice ->
        pcm.copyOfRange((slice.start * 2L).toInt(), (slice.endExclusive * 2L).toInt())
    }

    private fun windowRms(pcm: ByteArray, startFrame: Int, endFrame: Int): Float {
        var sum = 0.0
        for (f in startFrame until endFrame) {
            val n = decodePcm16Sample(pcm, f * 2).toDouble() / 32768.0
            sum += n * n
        }
        return sqrt(sum / maxOf(1, endFrame - startFrame)).toFloat()
    }

    private fun minWindowRms(pcm: ByteArray, startFrame: Int, endFrame: Int, winFrames: Int): Float {
        var minRms = Float.MAX_VALUE
        var f = maxOf(0, startFrame)
        val limit = minOf(pcm.size / 2, endFrame)
        while (f + winFrames <= limit) {
            minRms = minOf(minRms, windowRms(pcm, f, f + winFrames))
            f += winFrames / 2
        }
        return minRms
    }

    private fun maxSampleDelta(pcm: ByteArray, startFrame: Int, endFrame: Int): Int {
        var maxDelta = 0
        for (f in maxOf(1, startFrame) until minOf(pcm.size / 2, endFrame)) {
            val prev = decodePcm16Sample(pcm, (f - 1) * 2).toInt()
            val cur = decodePcm16Sample(pcm, f * 2).toInt()
            maxDelta = maxOf(maxDelta, abs(cur - prev))
        }
        return maxDelta
    }
}
