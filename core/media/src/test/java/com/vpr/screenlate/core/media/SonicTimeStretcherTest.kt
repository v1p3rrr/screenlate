package com.vpr.screenlate.core.media

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertThrows
import org.junit.Test

class SonicTimeStretcherTest {
    private fun sinePcmBytes(frames: Int, freqHz: Double, sampleRate: Int, amplitude: Int = 12_000): ByteArray {
        val bytes = ByteArray(frames * 2)
        for (i in 0 until frames) {
            val sample = (sin(2.0 * PI * freqHz * i / sampleRate) * amplitude).toInt()
            encodePcm16Sample(bytes, i * 2, sample)
        }
        return bytes
    }

    private fun runStretcher(input: ByteArray, sampleRate: Int, speed: Float, chunkBytes: Int = 2048): Pair<SonicTimeStretcher, ByteArray> {
        val stretcher = SonicTimeStretcher(sampleRate, speed)
        val out = ByteArrayOutputStream()
        val readBuf = ByteArray(4096)
        var offset = 0
        while (offset < input.size) {
            val count = minOf(chunkBytes, input.size - offset)
            stretcher.queueBytes(input, offset, count)
            while (true) {
                val n = stretcher.readBytes(readBuf, 0, readBuf.size)
                if (n == 0) break
                out.write(readBuf, 0, n)
            }
            offset += count
        }
        stretcher.flush()
        while (true) {
            val n = stretcher.readBytes(readBuf, 0, readBuf.size)
            if (n == 0) break
            out.write(readBuf, 0, n)
        }
        return stretcher to out.toByteArray()
    }

    private fun estimateZeroCrossingFrequency(pcmBytes: ByteArray, sampleRate: Int): Double {
        val total = pcmBytes.size / 2
        val start = total / 4
        val end = (total * 3) / 4
        var risingCrossings = 0
        var prev = decodePcm16Sample(pcmBytes, start * 2).toInt()
        for (i in start + 1 until end) {
            val cur = decodePcm16Sample(pcmBytes, i * 2).toInt()
            if (prev <= 0 && cur > 0) risingCrossings++
            prev = cur
        }
        val windowSeconds = (end - start).toDouble() / sampleRate
        return risingCrossings / windowSeconds
    }

    @Test
    fun `identity speed returns byte-identical PCM`() {
        val input = sinePcmBytes(frames = 24_000, freqHz = 220.0, sampleRate = 48_000)
        val (stretcher, output) = runStretcher(input, sampleRate = 48_000, speed = PlaybackSpeeds.DEFAULT, chunkBytes = 1024)
        assertThat(output).isEqualTo(input)
        assertThat(stretcher.consumedInputFrames).isEqualTo(24_000L)
        assertThat(stretcher.producedOutputFrames).isEqualTo(24_000L)
    }

    @Test
    fun `all supported speeds match expected output duration and preserve pitch frequency`() {
        val sampleRate = 48_000
        val inputFrames = 96_000 // 2 seconds
        val freq = 200.0
        val input = sinePcmBytes(inputFrames, freq, sampleRate)

        for (speed in PlaybackSpeeds.SUPPORTED) {
            val (stretcher, output) = runStretcher(input, sampleRate, speed, chunkBytes = 4096)
            val outFrames = output.size / 2
            val expectedFrames = inputFrames / speed.toDouble()
            assertThat(stretcher.consumedInputFrames).isEqualTo(inputFrames.toLong())
            assertThat(stretcher.producedOutputFrames).isEqualTo(outFrames.toLong())
            assertThat(abs(outFrames - expectedFrames) / expectedFrames)
                .isLessThan(0.03)
            val measuredFreq = estimateZeroCrossingFrequency(output, sampleRate)
            assertThat(abs(measuredFreq - freq))
                .isLessThan(15.0)
        }
    }

    @Test
    fun `tiny inputs always produce at least one frame across supported speeds`() {
        for (frames in listOf(1, 2, 17, 120)) {
            val input = sinePcmBytes(frames, freqHz = 180.0, sampleRate = 48_000)
            for (speed in PlaybackSpeeds.SUPPORTED) {
                val (stretcher, output) = runStretcher(input, sampleRate = 48_000, speed = speed, chunkBytes = input.size)
                assertThat(output.size / 2).isAtLeast(1)
                assertThat(stretcher.consumedInputFrames).isEqualTo(frames.toLong())
            }
        }
    }

    @Test
    fun `unsupported speeds are rejected`() {
        assertThat(PlaybackSpeeds.resolve(1.0f)).isEqualTo(1.0f)
        assertThat(PlaybackSpeeds.resolve(2.5f)).isEqualTo(2.5f)
        assertThat(PlaybackSpeeds.resolve(0.25f)).isNull()
        assertThat(PlaybackSpeeds.resolve(Float.NaN)).isNull()
        assertThrows(IllegalArgumentException::class.java) { SonicTimeStretcher(48_000, 0.25f) }
        assertThrows(IllegalArgumentException::class.java) { SonicTimeStretcher(48_000, 3.0f) }
    }

    @Test
    fun `hysteresis retains clean pitch across brief noisy dips and recovers cleanly`() {
        val sampleRate = 48_000
        // 0.6s clean 200Hz sine -> 0.1s noisy burst -> 0.6s clean 200Hz sine
        val frames = sampleRate * 13 / 10
        val input = ByteArray(frames * 2)
        val noiseStart = sampleRate * 6 / 10
        val noiseEnd = sampleRate * 7 / 10
        for (i in 0 until frames) {
            val clean = sin(2.0 * PI * 200.0 * i / sampleRate) * 12_000.0
            val sample = if (i in noiseStart until noiseEnd) {
                (clean * 0.4 + sin(2.0 * PI * 1370.0 * i / sampleRate) * 5_000.0).toInt()
            } else {
                clean.toInt()
            }
            encodePcm16Sample(input, i * 2, sample)
        }
        val (_, output) = runStretcher(input, sampleRate, speed = 1.5f, chunkBytes = 2048)
        // Verify trailing clean region stays locked to 200Hz
        val tailStart = (output.size / 2 * 3 / 4) * 2
        val tailSlice = output.copyOfRange(tailStart, output.size)
        val freq = estimateZeroCrossingFrequency(tailSlice, sampleRate)
        assertThat(abs(freq - 200.0)).isLessThan(15.0)
    }
}
