package com.vpr.screenlate.core.media

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Test

class AudioNormalizerTest {

    @Test
    fun quietDialogueWithSilenceGapsBoostsTowardTargetWithoutOverAmplifyingGaps() {
        val sampleRate = 48_000
        // 1 s quiet sine (~0.03 RMS -> peak ~0.042) + 3 s silence (0).
        val speech = sineWavePcm(frames = 48_000, sampleRate = sampleRate, amplitude = 0.042f)
        val silence = ByteArray(48_000 * 3 * 2)
        val combined = speech + silence

        val gain = AudioNormalizer.analyze(ByteArrayInputStream(combined), totalFrames = 48_000L * 4L, sampleRate = sampleRate)

        // Target is -16 dBFS (~0.1585); 0.042 peak sine has RMS ~0.0297, so gain ~5.33.
        assertThat(gain).isWithin(0.4f).of(0.1585f / (0.042f / sqrt(2f)))

        val processed = combined.copyOf()
        AudioNormalizer.applyPcm16(processed, 0, processed.size, gain)
        val boostedPeak = peakAmplitude(processed, frames = 48_000)
        assertThat(boostedPeak).isWithin(0.03f).of(0.1585f * sqrt(2f))
    }

    @Test
    fun isolatedClickSpikeDoesNotSuppressQuietDialogueAndSoftLimiterPreventsClipping() {
        val sampleRate = 48_000
        // 1.5 s quiet speech (0.04 amplitude) + one 50 ms loud pop (0.85 amplitude).
        val speech = sineWavePcm(frames = 72_000, sampleRate = sampleRate, amplitude = 0.04f)
        val pop = sineWavePcm(frames = 2_400, sampleRate = sampleRate, amplitude = 0.85f)
        val combined = speech + pop

        val gain = AudioNormalizer.analyze(
            ByteArrayInputStream(combined),
            totalFrames = (combined.size / 2).toLong(),
            sampleRate = sampleRate,
        )

        // Quiet speech must still receive substantial boost despite the single loud SFX frame.
        assertThat(gain).isGreaterThan(3.0f)

        val processed = combined.copyOf()
        AudioNormalizer.applyPcm16(processed, 0, processed.size, gain)
        val maxPostLimit = peakAmplitude(processed, frames = processed.size / 2)
        // Soft limiter ceiling is -1.0 dBFS (~0.8913). Peak must stay below ceiling without hard wraparound.
        assertThat(maxPostLimit).isLessThan(0.90f)
        assertThat(maxPostLimit).isGreaterThan(0.80f)
    }

    @Test
    fun loudTrackIsAttenuatedDownToTargetLoudness() {
        val sampleRate = 48_000
        val loud = sineWavePcm(frames = 48_000, sampleRate = sampleRate, amplitude = 0.80f)

        val gain = AudioNormalizer.analyze(ByteArrayInputStream(loud), totalFrames = 48_000L, sampleRate = sampleRate)

        // 0.80 / sqrt(2) = 0.5657 RMS -> 0.1585 / 0.5657 ~= 0.28 gain.
        assertThat(gain).isWithin(0.03f).of(0.1585f / (0.80f / sqrt(2f)))
    }

    @Test
    fun digitalSilenceOrNoiseFloorRemainsAtUnityGain() {
        val sampleRate = 48_000
        val nearSilence = sineWavePcm(frames = 48_000, sampleRate = sampleRate, amplitude = 0.0005f)

        val gain = AudioNormalizer.analyze(ByteArrayInputStream(nearSilence), totalFrames = 48_000L, sampleRate = sampleRate)

        assertThat(gain).isEqualTo(1.0f)
    }

    @Test
    fun veryQuietAudibleWhisperRespectsMaxGainCap() {
        val sampleRate = 48_000
        val whisper = sineWavePcm(frames = 48_000, sampleRate = sampleRate, amplitude = 0.005f)

        val gain = AudioNormalizer.analyze(ByteArrayInputStream(whisper), totalFrames = 48_000L, sampleRate = sampleRate)

        // Uncapped ratio would be ~44x; max gain must cap at +18 dB (8.0f).
        assertThat(gain).isEqualTo(8.0f)
    }

    @Test
    fun softLimiterPreventsOverflowAndSignFlipAtExtremeInputs() {
        val extreme = pcmOf(Short.MAX_VALUE, Short.MIN_VALUE, 1000, -1000)
        AudioNormalizer.applyPcm16(extreme, 0, extreme.size, gain = 8.0f)

        val samples = readSamples(extreme)
        assertThat(samples[0]).isGreaterThan(28_000)
        assertThat(samples[0].toInt()).isAtMost(29_250)
        assertThat(samples[1].toInt()).isLessThan(-28_000)
        assertThat(samples[1].toInt()).isAtLeast(-29_250)
        assertThat(samples[2].toInt()).isEqualTo(8_000)
        assertThat(samples[3].toInt()).isEqualTo(-8_000)
    }

    private fun sineWavePcm(frames: Int, sampleRate: Int, amplitude: Float): ByteArray {
        val bytes = ByteArray(frames * 2)
        val freq = 440.0
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * freq * i / sampleRate) * amplitude * 32767.0).roundToInt()
                .coerceIn(-32768, 32767)
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun pcmOf(vararg samples: Short): ByteArray = ByteArray(samples.size * 2).apply {
        samples.forEachIndexed { idx, s ->
            this[idx * 2] = (s.toInt() and 0xFF).toByte()
            this[idx * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
        }
    }

    private fun peakAmplitude(bytes: ByteArray, frames: Int): Float {
        var max = 0f
        for (i in 0 until frames) {
            val s = ((bytes[i * 2].toInt() and 0xFF) or (bytes[i * 2 + 1].toInt() shl 8)).toShort()
            max = maxOf(max, abs(s.toInt()) / 32768f)
        }
        return max
    }

    private fun readSamples(bytes: ByteArray): List<Short> = (0 until bytes.size / 2).map { i ->
        ((bytes[i * 2].toInt() and 0xFF) or (bytes[i * 2 + 1].toInt() shl 8)).toShort()
    }
}
