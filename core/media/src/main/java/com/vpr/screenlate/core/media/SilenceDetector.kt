package com.vpr.screenlate.core.media

import java.io.IOException
import java.io.InputStream
import kotlin.math.sqrt

/**
 * Energy-based silence detector for sentence audio cuts and leading-quiet refinement.
 *
 * Rules from the binding plan:
 * - Silence action: minimum 1.5 s duration, preserves 150 ms at each edge for ambient pauses and
 *   0 ms for hard digital silence (paused playback). Proposes reversible cuts.
 *   Abstains if signal dynamic range is too narrow or audio is uniformly quiet / noisy.
 * - Initial leading quiet: detected only if the selection starts with > 5.0 s of silence followed by sound.
 */
internal object SilenceDetector {

    const val DEFAULT_MIN_SILENCE_MILLIS = 1500L
    const val DEFAULT_EDGE_PADDING_MILLIS = 150L
    const val LEADING_QUIET_THRESHOLD_MILLIS = 5000L
    private const val WINDOW_MILLIS = 50L
    private const val FINE_WINDOW_MILLIS = 5L
    private const val FINE_HOP_MILLIS = 2L
    private const val MAX_WINDOWS = 36_000 // 30 minutes of 50 ms windows.
    private const val MAX_READ_BYTES = 8192
    private const val MIN_SOUND_RMS = 0.015f
    private const val MIN_CONTRAST_RATIO = 3.0f
    private const val QUIET_THRESHOLD_RATIO = 2.0f
    private const val DIGITAL_SILENCE_RMS = 0.0005f // ~ -66 dBFS (paused playback digital zeros).
    private const val DIGITAL_SILENCE_SAMPLE = 16 // ~ -66 dBFS peak for exact digital-zero edge trimming.

    /**
     * Finds proposed exclusion ranges (internal cuts) within [range] based on energy threshold.
     * Returns empty list if audio dynamic range cannot be separated reliably (abstention).
     *
     * When [readSlice] is provided, candidate pause edges are refined using 5 ms windows (2 ms hop)
     * over only the ±50 ms boundary neighborhoods, keeping peak analysis RAM bounded.
     */
    fun findSilenceCuts(
        stream: InputStream,
        range: AudioRange,
        sampleRate: Int,
        minSilenceMillis: Long = DEFAULT_MIN_SILENCE_MILLIS,
        edgePaddingMillis: Long = DEFAULT_EDGE_PADDING_MILLIS,
        readSlice: ((AudioRange) -> ByteArray?)? = null,
        checkActive: () -> Unit = {},
    ): List<AudioRange> {
        require(range.frames > 0 && sampleRate > 0 && minSilenceMillis >= 0L && edgePaddingMillis >= 0L)
        val windowFrames = windowFrames(sampleRate)
        val windows = computeWindowRms(stream, range.frames, windowFrames, checkActive)
        if (windows.isEmpty()) return emptyList()

        val threshold = separationThreshold(windows) ?: return emptyList()
        val minSilenceFrames = sampleRate * minSilenceMillis / 1000L
        val paddingFrames = sampleRate * edgePaddingMillis / 1000L
        val coarseMinFrames = maxOf(0L, minSilenceFrames - 2L * windowFrames)

        val cuts = mutableListOf<AudioRange>()
        var silenceStartWin: Int? = null

        fun tryAddCut(startWin: Int, endWin: Int) {
            val coarseStart = startWin.toLong() * windowFrames
            val coarseEnd = minOf(range.frames, endWin.toLong() * windowFrames)
            if (coarseEnd - coarseStart < coarseMinFrames) return

            val refinedStart = if (startWin > 0 && readSlice != null) {
                refineLeftBoundary(range, coarseStart, coarseEnd, windowFrames, sampleRate, threshold, readSlice, checkActive)
            } else {
                coarseStart
            }
            val refinedEnd = if (endWin < windows.size && readSlice != null) {
                refineRightBoundary(range, refinedStart, coarseEnd, windowFrames, sampleRate, threshold, readSlice, checkActive)
            } else {
                coarseEnd
            }

            if (refinedEnd - refinedStart < minSilenceFrames) return
            val effectivePadding = if (isDigitalSilence(windows, startWin, endWin)) 0L else paddingFrames
            val cutStart = refinedStart + effectivePadding
            val cutEnd = refinedEnd - effectivePadding
            if (cutEnd > cutStart) {
                cuts.add(AudioRange(range.start + cutStart, range.start + cutEnd))
            }
        }

        for (index in windows.indices) {
            checkActive()
            if (windows[index] < threshold) {
                if (silenceStartWin == null) silenceStartWin = index
            } else {
                silenceStartWin?.let { tryAddCut(it, index) }
                silenceStartWin = null
            }
        }

        silenceStartWin?.let { tryAddCut(it, windows.size) }
        return cuts
    }

    /**
     * Detects leading quiet interval from the beginning of [range].
     * Returns an [AudioRange] starting at [range.start] up to the first detected sound,
     * or null if the start is not confidently quiet or does not meet the > 5 s threshold.
     */
    fun detectLeadingQuiet(
        stream: InputStream,
        range: AudioRange,
        sampleRate: Int,
        readSlice: ((AudioRange) -> ByteArray?)? = null,
        checkActive: () -> Unit = {},
    ): AudioRange? {
        require(range.frames > 0 && sampleRate > 0)
        val windowFrames = windowFrames(sampleRate)
        val windows = computeWindowRms(stream, range.frames, windowFrames, checkActive)
        if (windows.isEmpty()) return null

        val threshold = separationThreshold(windows) ?: return null
        val minFrames = sampleRate * LEADING_QUIET_THRESHOLD_MILLIS / 1000L
        if (windows[0] >= threshold) return null

        for (index in windows.indices) {
            checkActive()
            if (windows[index] >= threshold) {
                val coarseEnd = minOf(range.frames, index.toLong() * windowFrames)
                val refinedEnd = if (readSlice != null) {
                    refineRightBoundary(range, 0L, coarseEnd, windowFrames, sampleRate, threshold, readSlice, checkActive)
                } else {
                    coarseEnd
                }
                return if (refinedEnd > minFrames) AudioRange(range.start, range.start + refinedEnd) else null
            }
        }
        return null
    }

    /**
     * Classifies a quiet run as digital silence (e.g. paused playback outputting digital zeros)
     * by inspecting its interior coarse windows.
     */
    private fun isDigitalSilence(windows: FloatArray, startWin: Int, endWin: Int): Boolean {
        val count = endWin - startWin
        if (count <= 0) return false
        val innerStart = if (count >= 3) startWin + 1 else startWin
        val innerEnd = if (count >= 3) endWin - 1 else endWin
        val innerCount = innerEnd - innerStart
        val values = FloatArray(innerCount)
        var digitalCount = 0
        for (i in 0 until innerCount) {
            val rms = windows[innerStart + i]
            values[i] = rms
            if (rms <= DIGITAL_SILENCE_RMS) digitalCount++
        }
        values.sort()
        val median = values[innerCount / 2]
        return median <= DIGITAL_SILENCE_RMS && digitalCount * 10 >= innerCount * 9
    }

    private fun refineLeftBoundary(
        range: AudioRange,
        coarseStart: Long,
        coarseEnd: Long,
        windowFrames: Int,
        sampleRate: Int,
        threshold: Float,
        readSlice: (AudioRange) -> ByteArray?,
        checkActive: () -> Unit,
    ): Long {
        checkActive()
        val sliceStart = maxOf(0L, coarseStart - windowFrames)
        val sliceEnd = minOf(coarseEnd, coarseStart + windowFrames)
        if (sliceEnd <= sliceStart) return coarseStart
        val bytes = readSlice(AudioRange(range.start + sliceStart, range.start + sliceEnd)) ?: return coarseStart
        val expectedBytes = Math.multiplyExact(sliceEnd - sliceStart, 2L)
        if (bytes.size.toLong() != expectedBytes) return coarseStart

        val fineWin = fineWindowFrames(sampleRate)
        val fineHop = fineHopFrames(sampleRate)
        val totalFrames = (sliceEnd - sliceStart).toInt()
        var lastSoundEnd = -1
        var pos = 0
        while (pos < totalFrames) {
            checkActive()
            val end = minOf(totalFrames, pos + fineWin)
            if (sliceWindowRms(bytes, pos, end) >= threshold) {
                lastSoundEnd = end
            }
            if (end == totalFrames) break
            pos += fineHop
        }
        if (lastSoundEnd < 0) return coarseStart
        val trimLimit = maxOf(0, lastSoundEnd - fineWin)
        var trimmedEnd = lastSoundEnd
        while (trimmedEnd > trimLimit && kotlin.math.abs(decodePcm16Sample(bytes, (trimmedEnd - 1) * 2).toInt()) <= DIGITAL_SILENCE_SAMPLE) {
            trimmedEnd--
        }
        return minOf(coarseEnd, sliceStart + trimmedEnd)
    }

    private fun refineRightBoundary(
        range: AudioRange,
        minStart: Long,
        coarseEnd: Long,
        windowFrames: Int,
        sampleRate: Int,
        threshold: Float,
        readSlice: (AudioRange) -> ByteArray?,
        checkActive: () -> Unit,
    ): Long {
        checkActive()
        val sliceStart = maxOf(minStart, coarseEnd - windowFrames)
        val sliceEnd = minOf(range.frames, coarseEnd + windowFrames)
        if (sliceEnd <= sliceStart) return coarseEnd
        val bytes = readSlice(AudioRange(range.start + sliceStart, range.start + sliceEnd)) ?: return coarseEnd
        val expectedBytes = Math.multiplyExact(sliceEnd - sliceStart, 2L)
        if (bytes.size.toLong() != expectedBytes) return coarseEnd

        val fineWin = fineWindowFrames(sampleRate)
        val fineHop = fineHopFrames(sampleRate)
        val totalFrames = (sliceEnd - sliceStart).toInt()
        var pos = 0
        while (pos < totalFrames) {
            checkActive()
            val end = minOf(totalFrames, pos + fineWin)
            if (sliceWindowRms(bytes, pos, end) >= threshold) {
                val trimLimit = minOf(totalFrames, pos + fineWin)
                var trimmedStart = pos
                while (trimmedStart < trimLimit && kotlin.math.abs(decodePcm16Sample(bytes, trimmedStart * 2).toInt()) <= DIGITAL_SILENCE_SAMPLE) {
                    trimmedStart++
                }
                return maxOf(minStart, sliceStart + trimmedStart)
            }
            if (end == totalFrames) break
            pos += fineHop
        }
        return coarseEnd
    }

    private fun sliceWindowRms(bytes: ByteArray, startFrame: Int, endFrame: Int): Float {
        val count = endFrame - startFrame
        if (count <= 0) return 0f
        var sumSquare = 0.0
        var byteIndex = startFrame * 2
        val endByte = endFrame * 2
        while (byteIndex < endByte) {
            val sample = decodePcm16Sample(bytes, byteIndex)
            val norm = sample.toDouble() / 32768.0
            sumSquare += norm * norm
            byteIndex += 2
        }
        return sqrt(sumSquare / count).toFloat()
    }

    /**
     * Requires sound to clear the quiet threshold by a margin; otherwise the threshold could classify the whole
     * selection as quiet. Primitive arrays avoid one object and one boxed sorting entry per 50 ms window.
     */
    private fun separationThreshold(windows: FloatArray): Float? {
        val sortedRms = windows.copyOf().also { it.sort() }
        val noiseFloor = sortedRms[(sortedRms.size * 0.15).toInt().coerceIn(0, sortedRms.size - 1)]
        val soundLevel = sortedRms[(sortedRms.size * 0.90).toInt().coerceIn(0, sortedRms.size - 1)]
        if (soundLevel < MIN_SOUND_RMS) return null
        if (noiseFloor > 0.0001f && soundLevel / noiseFloor < MIN_CONTRAST_RATIO) return null
        return maxOf(MIN_SOUND_RMS, noiseFloor * QUIET_THRESHOLD_RATIO)
    }

    private fun windowFrames(sampleRate: Int) = maxOf(1, (sampleRate * WINDOW_MILLIS / 1000L).toInt())
    private fun fineWindowFrames(sampleRate: Int) = maxOf(1, (sampleRate * FINE_WINDOW_MILLIS / 1000L).toInt())
    private fun fineHopFrames(sampleRate: Int) = maxOf(1, (sampleRate * FINE_HOP_MILLIS / 1000L).toInt())

    private fun computeWindowRms(
        stream: InputStream,
        totalFrames: Long,
        windowFrames: Int,
        checkActive: () -> Unit,
    ): FloatArray {
        val windowCount = 1 + (totalFrames - 1) / windowFrames
        if (windowCount > MAX_WINDOWS) throw IOException("Audio analysis budget reached")
        val result = FloatArray(windowCount.toInt())
        val buffer = ByteArray(minOf(windowFrames * 2, MAX_READ_BYTES))
        var frameOffset = 0L
        var windowIndex = 0
        var framesInWindow = 0
        var sumSquare = 0.0

        while (frameOffset < totalFrames) {
            val count = (minOf((buffer.size / 2).toLong(), totalFrames - frameOffset) * 2).toInt()
            stream.readPcm16(buffer, count, checkActive)
            for (i in 0 until count step 2) {
                val sample = decodePcm16Sample(buffer, i)
                val norm = sample.toDouble() / 32768.0
                sumSquare += norm * norm
                framesInWindow++
                if (framesInWindow == windowFrames) {
                    result[windowIndex++] = sqrt(sumSquare / framesInWindow).toFloat()
                    framesInWindow = 0
                    sumSquare = 0.0
                }
            }
            frameOffset += count / 2
        }
        if (framesInWindow > 0) result[windowIndex] = sqrt(sumSquare / framesInWindow).toFloat()
        return result
    }
}
