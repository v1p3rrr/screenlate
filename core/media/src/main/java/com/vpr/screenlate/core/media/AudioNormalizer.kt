package com.vpr.screenlate.core.media

import java.io.InputStream
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Active-speech RMS loudness normalizer with a C1-continuous soft peak limiter for mono PCM16 audio.
 *
 * Measures active non-silent 50 ms windows across the kept output audio (ignoring pauses and capping
 * isolated transient SFX spikes), scales uniformly toward [TARGET_RMS] (-16 dBFS), and softly
 * compresses peaks above [LIMITER_KNEE] toward [LIMITER_CEILING] (-1 dBFS) to prevent clipping.
 */
internal object AudioNormalizer {
    private const val TARGET_RMS = 0.15848932f // -16 dBFS
    private const val MIN_GAIN = 0.1f // -20 dB
    private const val MAX_GAIN = 8.0f // +18.06 dB
    private const val LIMITER_KNEE = 0.65f // -3.74 dBFS
    private const val LIMITER_CEILING = 0.89125094f // -1.0 dBFS
    private const val SOFT_HEADROOM = LIMITER_CEILING - LIMITER_KNEE
    private const val WINDOW_MILLIS = 50L
    private const val MAX_WINDOWS = 36_000
    private const val MIN_SIGNAL_PEAK = 0.002f // -54 dBFS
    private const val MIN_WINDOW_RMS = 0.0008f // -62 dBFS
    private const val GATE_REF_PERCENTILE = 0.85
    private const val GATE_RELATIVE_RATIO = 0.25f // -12 dB below reference
    private const val SPIKE_CAP_PERCENTILE = 0.90
    private const val SPIKE_CAP_MULTIPLIER = 2.5f
    private const val STREAM_BUFFER_BYTES = 8192

    class Analyzer(sampleRate: Int, totalFrames: Long) {
        private val windowFrames: Long
        private val windows: FloatArray
        private var windowIndex = 0
        private var framesInWindow = 0L
        private var sumSquare = 0.0
        private var maxPeak = 0f

        init {
            require(sampleRate > 0 && totalFrames > 0)
            val baseFrames = maxOf(1L, sampleRate * WINDOW_MILLIS / 1000L)
            val estimatedWindows = 1L + (totalFrames - 1L) / baseFrames
            if (estimatedWindows > MAX_WINDOWS) {
                windowFrames = (totalFrames + MAX_WINDOWS - 1L) / MAX_WINDOWS
                windows = FloatArray(MAX_WINDOWS)
            } else {
                windowFrames = baseFrames
                windows = FloatArray(estimatedWindows.toInt())
            }
        }

        fun feedPcm16(buffer: ByteArray, offset: Int, byteCount: Int) {
            require(offset >= 0 && byteCount >= 0 && byteCount % 2 == 0 && offset + byteCount <= buffer.size)
            var i = offset
            val end = offset + byteCount
            while (i < end) {
                val sample = decodePcm16Sample(buffer, i)
                val norm = sample.toDouble() / 32768.0
                val absNorm = abs(norm).toFloat()
                if (absNorm > maxPeak) maxPeak = absNorm
                sumSquare += norm * norm
                framesInWindow++
                if (framesInWindow == windowFrames) {
                    if (windowIndex < windows.size) {
                        windows[windowIndex++] = sqrt(sumSquare / framesInWindow).toFloat()
                    }
                    framesInWindow = 0L
                    sumSquare = 0.0
                }
                i += 2
            }
        }

        fun finish(): Float {
            if (framesInWindow > 0L && windowIndex < windows.size &&
                (windowIndex == 0 || framesInWindow >= windowFrames / 4L)
            ) {
                windows[windowIndex++] = sqrt(sumSquare / framesInWindow).toFloat()
            }
            if (windowIndex == 0 || maxPeak < MIN_SIGNAL_PEAK) return 1.0f

            val nonSilent = FloatArray(windowIndex)
            var nonSilentCount = 0
            for (i in 0 until windowIndex) {
                val w = windows[i]
                if (w >= MIN_WINDOW_RMS) nonSilent[nonSilentCount++] = w
            }
            if (nonSilentCount == 0) return 1.0f

            val sorted = nonSilent.copyOf(nonSilentCount).also { it.sort() }
            val refIndex = ((nonSilentCount - 1) * GATE_REF_PERCENTILE).toInt().coerceIn(0, nonSilentCount - 1)
            val refRms = sorted[refIndex]
            if (refRms < MIN_WINDOW_RMS) return 1.0f

            val gate = maxOf(MIN_WINDOW_RMS, refRms * GATE_RELATIVE_RATIO)
            var firstActive = 0
            while (firstActive < nonSilentCount && sorted[firstActive] < gate) firstActive++
            val activeCount = nonSilentCount - firstActive
            if (activeCount <= 0) return 1.0f

            val spikeRefIndex = (firstActive + ((activeCount - 1) * SPIKE_CAP_PERCENTILE).toInt())
                .coerceIn(firstActive, nonSilentCount - 1)
            val spikeCap = sorted[spikeRefIndex] * SPIKE_CAP_MULTIPLIER
            var activeSumSquare = 0.0
            for (i in firstActive until nonSilentCount) {
                val capped = minOf(sorted[i], spikeCap)
                activeSumSquare += capped.toDouble() * capped.toDouble()
            }
            val activeRms = sqrt(activeSumSquare / activeCount).toFloat()
            if (activeRms < MIN_WINDOW_RMS) return 1.0f
            return (TARGET_RMS / activeRms).coerceIn(MIN_GAIN, MAX_GAIN)
        }
    }

    fun analyze(
        stream: InputStream,
        totalFrames: Long,
        sampleRate: Int,
        checkActive: () -> Unit = {},
    ): Float {
        val analyzer = Analyzer(sampleRate, totalFrames)
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var remaining = totalFrames
        while (remaining > 0L) {
            val count = (minOf((buffer.size / 2).toLong(), remaining) * 2L).toInt()
            stream.readPcm16(buffer, count, checkActive)
            analyzer.feedPcm16(buffer, 0, count)
            remaining -= count / 2L
        }
        return analyzer.finish()
    }

    fun applyPcm16(buffer: ByteArray, offset: Int, byteCount: Int, gain: Float) {
        require(offset >= 0 && byteCount >= 0 && byteCount % 2 == 0 && offset + byteCount <= buffer.size)
        require(gain.isFinite() && gain >= 0f)
        val scale = gain / 32768f
        var i = offset
        val end = offset + byteCount
        while (i < end) {
            val sample = decodePcm16Sample(buffer, i)
            val scaled = sample * scale
            val absScaled = abs(scaled)
            val limited = if (absScaled <= LIMITER_KNEE) {
                scaled
            } else {
                val excess = (absScaled - LIMITER_KNEE) / SOFT_HEADROOM
                val compressed = LIMITER_KNEE + SOFT_HEADROOM * (excess / (1f + excess))
                if (scaled >= 0f) compressed else -compressed
            }
            encodePcm16Sample(buffer, i, (limited * 32768f).roundToInt())
            i += 2
        }
    }
}
