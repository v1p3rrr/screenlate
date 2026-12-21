package com.vpr.screenlate.core.media

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertThrows
import org.junit.Test

class PcmAudioEncoderTest {
    @Test
    fun truncatedInputClosesTheEncoderWithoutQueuingAHalfSample() {
        var writes = 0
        var closes = 0
        val encoder = object : PcmEncoder {
            override fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int {
                writes++
                return length
            }
            override fun drain() = PcmEncoder.Drain.FINISHED
            override fun close() { closes++ }
        }
        assertThrows(IOException::class.java) {
            PcmAudioEncoder.encode(ByteArrayInputStream(byteArrayOf(1)), 1, 1000, { encoder }, { 0 })
        }
        assertThat(writes).isEqualTo(0)
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun overallDeadlineStillBoundsAnEncoderThatMakesSlowContinuousProgress() {
        var time = 0L
        var closes = 0
        val encoder = object : PcmEncoder {
            override fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int {
                time += 1000
                return 2
            }
            override fun drain() = PcmEncoder.Drain.NONE
            override fun close() { closes++ }
        }
        val failure = assertThrows(IOException::class.java) {
            PcmAudioEncoder.encode(ByteArrayInputStream(ByteArray(400)), 200, 1000, { encoder }, { time })
        }
        assertThat(failure.message).contains("deadline")
        assertThat(time).isLessThan(40_000)
        assertThat(closes).isEqualTo(1)
    }
    @Test
    fun lateProgressCannotRenewAnAlreadyExpiredStallDeadline() {
        var time = 0L
        var closes = 0
        val encoder = object : PcmEncoder {
            override fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int? = null
            override fun drain(): PcmEncoder.Drain { time += 11_000; return PcmEncoder.Drain.PROGRESS }
            override fun close() { closes++ }
        }
        val failure = assertThrows(IOException::class.java) {
            PcmAudioEncoder.encode(ByteArrayInputStream(ByteArray(2000)), 1000, 1000, { encoder }, { time })
        }
        assertThat(failure.message).contains("no progress")
        assertThat(time).isEqualTo(11_000)
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun cancellationAfterInputStopsBeforeAnotherNativeCallAndClosesTheEncoder() {
        var cancelled = false
        var drains = 0
        var closes = 0
        val encoder = object : PcmEncoder {
            override fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int {
                cancelled = true
                return length
            }
            override fun drain(): PcmEncoder.Drain { drains++; return PcmEncoder.Drain.FINISHED }
            override fun close() { closes++ }
        }
        assertThrows(CancellationException::class.java) {
            PcmAudioEncoder.encode(ByteArrayInputStream(ByteArray(2)), 1, 1000, { encoder }, { 0 }) {
                if (cancelled) throw CancellationException("Test cancellation")
            }
        }
        assertThat(drains).isEqualTo(0)
        assertThat(closes).isEqualTo(1)
    }
    @Test
    fun shortInputAndSmallCodecBuffersPreserveSamplesAndContinuousTimestamps() {
        val bytes = byteArrayOf(0, 0, 1, 0, 2, 0, 3, 0, 4, 0, 5, 0)
        val input = object : ByteArrayInputStream(bytes) {
            override fun read(buffer: ByteArray, offset: Int, length: Int) = super.read(buffer, offset, minOf(1, length))
        }
        val output = ByteArrayOutputStream()
        val timestamps = mutableListOf<Long>()
        var ended = false
        var closes = 0
        val sink = object : PcmEncoder {
            override fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int {
                val accepted = minOf(4, length)
                output.write(bytes, offset, accepted)
                timestamps += presentationTimeUs
                ended = endOfInput && accepted == length
                return accepted
            }
            override fun drain() = if (ended) PcmEncoder.Drain.FINISHED else PcmEncoder.Drain.NONE
            override fun close() { closes++ }
        }
        PcmAudioEncoder.encode(input, frames = 6, sampleRate = 1000, factory = { sink }, nowMillis = { 0 })
        assertThat(output.toByteArray()).isEqualTo(bytes)
        assertThat(timestamps).containsExactly(0L, 2000L, 4000L).inOrder()
        assertThat(ended).isTrue()
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun progressingLongExportMayTakeMoreThanThirtySeconds() {
        var time = 0L
        var ended = false
        var frames = 0L
        val sink = object : PcmEncoder {
            override fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int {
                time += 50
                frames += length / 2
                ended = endOfInput
                return length
            }
            override fun drain() = if (ended) PcmEncoder.Drain.FINISHED else PcmEncoder.Drain.NONE
            override fun close() = Unit
        }
        val result = PcmAudioEncoder.encode(object : InputStream() {
            override fun read() = 0
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int { buffer.fill(0, offset, offset + length); return length }
        }, frames = 2_880_000, sampleRate = 48000, factory = { sink }, nowMillis = { time })
        assertThat(time).isGreaterThan(30_000)
        assertThat(frames).isEqualTo(2_880_000)
        assertThat(result.isQuiet).isTrue()
        assertThat(result.isDigitalSilence).isTrue()
    }

    @Test
    fun normalizationScalesQuietSpeechAboveQuietThresholdAndFeedsNormalizedBytesToEncoder() {
        // Sample value 328 (~0.01 amplitude < 0.02 quiet threshold), scaled x8 becomes ~2624 (~0.08 amplitude).
        val inputBytes = byteArrayOf(0x48, 0x01, 0x48, 0x01) // 328, 328
        val written = ByteArrayOutputStream()
        var ended = false
        val encoder = object : PcmEncoder {
            override fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int {
                written.write(bytes, offset, length)
                ended = endOfInput
                return length
            }
            override fun drain() = if (ended) PcmEncoder.Drain.FINISHED else PcmEncoder.Drain.NONE
            override fun close() = Unit
        }
        val result = PcmAudioEncoder.encode(
            ByteArrayInputStream(inputBytes),
            frames = 2,
            sampleRate = 48_000,
            factory = { encoder },
            nowMillis = { 0L },
            normalizeGain = 8.0f,
        )
        assertThat(result.isQuiet).isFalse()
        assertThat(result.isDigitalSilence).isFalse()
        val out = written.toByteArray()
        val firstSample = ((out[0].toInt() and 0xFF) or (out[1].toInt() shl 8)).toShort()
        assertThat(firstSample.toInt()).isEqualTo(328 * 8)
    }

    @Test
    fun slowSpeedExtendsDeadlineAndProducesScaledStretchedOutput() {
        val sampleRate = 48_000
        val inputFrames = 48_000L // 1 second -> at 0.5x produces ~2 seconds (~96k frames)
        val inputBytes = ByteArray(inputFrames.toInt() * 2)
        for (i in 0 until inputFrames.toInt()) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 220.0 * i / sampleRate) * 6000).toInt()
            encodePcm16Sample(inputBytes, i * 2, s)
        }
        var ended = false
        var submittedFrames = 0L
        var lastPts = -1L
        val encoder = object : PcmEncoder {
            override fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int {
                assertThat(presentationTimeUs).isGreaterThan(lastPts)
                lastPts = presentationTimeUs
                submittedFrames += length / 2
                ended = endOfInput
                return length
            }
            override fun drain() = if (ended) PcmEncoder.Drain.FINISHED else PcmEncoder.Drain.NONE
            override fun close() = Unit
        }
        val result = PcmAudioEncoder.encode(
            ByteArrayInputStream(inputBytes),
            frames = inputFrames,
            sampleRate = sampleRate,
            factory = { encoder },
            nowMillis = { 0L },
            speed = 0.5f,
        )
        assertThat(result.isQuiet).isFalse()
        assertThat(result.isDigitalSilence).isFalse()
        assertThat(submittedFrames).isAtLeast(93_000L)
        assertThat(submittedFrames).isAtMost(99_000L)
    }

    @Test
    fun combinedSpeedAndNormalizationScalesAndLimitsPostStretchOutput() {
        val sampleRate = 48_000
        val inputFrames = 48_000L
        val inputBytes = ByteArray(inputFrames.toInt() * 2)
        for (i in 0 until inputFrames.toInt()) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 220.0 * i / sampleRate) * 2000).toInt()
            encodePcm16Sample(inputBytes, i * 2, s)
        }
        val written = ByteArrayOutputStream()
        var ended = false
        val encoder = object : PcmEncoder {
            override fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int {
                written.write(bytes, offset, length)
                ended = endOfInput
                return length
            }
            override fun drain() = if (ended) PcmEncoder.Drain.FINISHED else PcmEncoder.Drain.NONE
            override fun close() = Unit
        }
        val result = PcmAudioEncoder.encode(
            ByteArrayInputStream(inputBytes),
            frames = inputFrames,
            sampleRate = sampleRate,
            factory = { encoder },
            nowMillis = { 0L },
            normalizeGain = 8.0f,
            speed = 0.5f,
        )
        assertThat(result.isQuiet).isFalse()
        assertThat(result.isDigitalSilence).isFalse()
        val out = written.toByteArray()
        val outFrames = out.size / 2
        assertThat(outFrames.toLong()).isAtLeast(93_000L)
        assertThat(outFrames.toLong()).isAtMost(99_000L)
        var peak = 0
        for (i in 0 until outFrames) {
            val sample = ((out[i * 2].toInt() and 0xFF) or (out[i * 2 + 1].toInt() shl 8)).toShort().toInt()
            peak = maxOf(peak, kotlin.math.abs(sample))
        }
        // Amplitude 2000 * gain 8.0 = ~16000 (well above unnormalized ~2000, safely <= 32767).
        assertThat(peak).isAtLeast(14_000)
        assertThat(peak).isAtMost(32_767)
    }
}
