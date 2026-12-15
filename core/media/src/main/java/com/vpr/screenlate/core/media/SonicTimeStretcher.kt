/*
 * Copyright (C) 2017 The Android Open Source Project
 * Copyright (C) 2010 Bill Cox, Sonic Library
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted for streaming mono PCM16 preview and export in Screenlate.
 */
package com.vpr.screenlate.core.media

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Pitch-preserving mono PCM16 time-stretcher implementing the Sonic AMDF pitch-period overlap-add algorithm
 * (Bill Cox / AndroidX Media3 Sonic, Apache-2.0) for speed factors in [PlaybackSpeeds.MIN]..[PlaybackSpeeds.MAX].
 */
internal class SonicTimeStretcher(
    private val sampleRate: Int,
    speed: Float,
) {
    val speed: Float
    private val isIdentity: Boolean

    private val minPeriod: Int
    private val maxPeriod: Int
    private val maxRequired: Int
    private val downSampleBuffer: ShortArray

    private var inputBuffer: ShortArray
    private var inputFrameCount = 0

    private var outputBuffer: ShortArray
    private var outputFrameCount = 0

    private var prevPeriod = 0
    private var prevMinDiff = 0L
    private var remainingInputToCopyFrameCount = 0
    private var fractionalResidual = 0.0

    var totalInputFrames: Long = 0L
        private set
    var consumedInputFrames: Long = 0L
        private set
    var producedOutputFrames: Long = 0L
        private set

    val availableOutputBytes: Int get() = outputFrameCount * 2

    init {
        require(sampleRate > 0) { "sampleRate must be positive: $sampleRate" }
        require(speed.isFinite() && speed in PlaybackSpeeds.MIN..PlaybackSpeeds.MAX) {
            "Unsupported playback speed: $speed"
        }
        this.speed = speed
        this.isIdentity = PlaybackSpeeds.isIdentity(speed)
        minPeriod = maxOf(1, sampleRate / MAX_PITCH)
        maxPeriod = maxOf(minPeriod + 1, sampleRate / MIN_PITCH)
        maxRequired = 2 * maxPeriod
        downSampleBuffer = ShortArray(maxRequired)
        inputBuffer = ShortArray(maxRequired)
        outputBuffer = ShortArray(maxRequired)
    }

    fun queueBytes(bytes: ByteArray, offset: Int, byteCount: Int) {
        require(offset >= 0 && byteCount >= 0 && byteCount % 2 == 0 && offset + byteCount <= bytes.size)
        val framesToCopy = byteCount / 2
        if (framesToCopy == 0) return
        totalInputFrames += framesToCopy
        if (isIdentity) {
            ensureOutputCapacity(framesToCopy)
            var idx = outputFrameCount
            var b = offset
            val end = offset + byteCount
            while (b < end) {
                outputBuffer[idx++] = decodePcm16Sample(bytes, b)
                b += 2
            }
            outputFrameCount += framesToCopy
            consumedInputFrames += framesToCopy
            producedOutputFrames += framesToCopy
            return
        }
        ensureInputCapacity(framesToCopy)
        var idx = inputFrameCount
        var b = offset
        val end = offset + byteCount
        while (b < end) {
            inputBuffer[idx++] = decodePcm16Sample(bytes, b)
            b += 2
        }
        inputFrameCount += framesToCopy
        processStreamInput()
    }

    fun flush() {
        if (isIdentity) return
        val remaining = inputFrameCount
        if (remaining == 0) {
            remainingInputToCopyFrameCount = 0
            return
        }
        val verbatim = minOf(remaining, remainingInputToCopyFrameCount)
        val toScale = remaining - verbatim
        val deltaFloat = verbatim + toScale / speed.toDouble()
        val expectedFlushDelta = if (producedOutputFrames == 0L && totalInputFrames > 0L) {
            maxOf(1, deltaFloat.roundToInt())
        } else {
            deltaFloat.roundToInt()
        }
        val expectedOutputFrameCount = outputFrameCount + expectedFlushDelta
        val padFrames = maxRequired * 2
        ensureInputCapacity(padFrames)
        inputBuffer.fill(0, remaining, remaining + padFrames)
        inputFrameCount += padFrames
        val fallbackSample = inputBuffer[0]
        val outputBefore = outputFrameCount
        processStreamInput()
        val trimmedOutput = minOf(outputFrameCount, expectedOutputFrameCount)
        val dropped = outputFrameCount - trimmedOutput
        if (dropped > 0) {
            outputFrameCount = trimmedOutput
            producedOutputFrames = (producedOutputFrames - dropped).coerceAtLeast(0L)
        }
        if (outputBefore == outputFrameCount && producedOutputFrames == 0L && totalInputFrames > 0L) {
            ensureOutputCapacity(1)
            outputBuffer[outputFrameCount++] = fallbackSample
            producedOutputFrames = 1L
        }
        inputFrameCount = 0
        remainingInputToCopyFrameCount = 0
        consumedInputFrames = totalInputFrames
    }

    fun readBytes(destination: ByteArray, offset: Int, maxBytes: Int): Int {
        require(offset >= 0 && maxBytes >= 0 && maxBytes % 2 == 0 && offset + maxBytes <= destination.size)
        val framesToRead = minOf(outputFrameCount, maxBytes / 2)
        if (framesToRead == 0) return 0
        var b = offset
        for (i in 0 until framesToRead) {
            encodePcm16Sample(destination, b, outputBuffer[i].toInt())
            b += 2
        }
        val remainingFrames = outputFrameCount - framesToRead
        if (remainingFrames > 0) {
            outputBuffer.copyInto(outputBuffer, destinationOffset = 0, startIndex = framesToRead, endIndex = outputFrameCount)
        }
        outputFrameCount = remainingFrames
        return framesToRead * 2
    }

    private fun processStreamInput() {
        val originalOutputFrames = outputFrameCount
        var position = 0
        while (true) {
            if (remainingInputToCopyFrameCount > 0) {
                val copied = copyInputToOutput(position)
                if (copied == 0) break
                position += copied
            } else {
                if (position + maxRequired > inputFrameCount) break
                val period = findPitchPeriod(position)
                position += if (speed > 1.0f) {
                    skipPitchPeriod(position, period)
                } else {
                    insertPitchPeriod(position, period)
                }
            }
            if (position >= inputFrameCount) break
        }
        removeProcessedInputFrames(position)
        val added = outputFrameCount - originalOutputFrames
        if (added > 0) producedOutputFrames += added
    }

    private fun removeProcessedInputFrames(position: Int) {
        if (position == 0) return
        val remaining = inputFrameCount - position
        if (remaining > 0) {
            inputBuffer.copyInto(inputBuffer, destinationOffset = 0, startIndex = position, endIndex = inputFrameCount)
        }
        inputFrameCount = remaining
        consumedInputFrames += position
    }

    private fun copyInputToOutput(position: Int): Int {
        val available = inputFrameCount - position
        val frameCount = minOf(remainingInputToCopyFrameCount, available)
        if (frameCount <= 0) return 0
        copyToOutput(inputBuffer, position, frameCount)
        remainingInputToCopyFrameCount -= frameCount
        return frameCount
    }

    private fun copyToOutput(samples: ShortArray, offset: Int, frameCount: Int) {
        ensureOutputCapacity(frameCount)
        samples.copyInto(outputBuffer, destinationOffset = outputFrameCount, startIndex = offset, endIndex = offset + frameCount)
        outputFrameCount += frameCount
    }

    private fun skipPitchPeriod(position: Int, period: Int): Int {
        val newFrames: Int
        val consumed: Int
        if (speed >= 2.0f) {
            val exact = period.toDouble() / (speed.toDouble() - 1.0) + fractionalResidual
            newFrames = maxOf(1, floor(exact).toInt())
            // Reset residual when floor(exact) < 1 is clamped up to 1 frame (tiny minPeriod), preventing negative drift.
            fractionalResidual = if (exact < 1.0) 0.0 else exact - newFrames
            ensureOutputCapacity(newFrames)
            overlapAdd(newFrames, outputBuffer, outputFrameCount, inputBuffer, position, inputBuffer, position + period)
            outputFrameCount += newFrames
            consumed = period + newFrames
        } else {
            val exact = period.toDouble() * (2.0 - speed.toDouble()) / (speed.toDouble() - 1.0) + fractionalResidual
            newFrames = maxOf(0, floor(exact).toInt())
            fractionalResidual = exact - newFrames
            ensureOutputCapacity(period)
            overlapAdd(period, outputBuffer, outputFrameCount, inputBuffer, position, inputBuffer, position + period)
            outputFrameCount += period
            remainingInputToCopyFrameCount = newFrames
            consumed = 2 * period
        }
        return consumed
    }

    private fun insertPitchPeriod(position: Int, period: Int): Int {
        val exact = period.toDouble() * speed.toDouble() / (1.0 - speed.toDouble()) + fractionalResidual
        val newFrames = maxOf(period, floor(exact).toInt())
        fractionalResidual = exact - newFrames
        copyToOutput(inputBuffer, position, period)
        ensureOutputCapacity(period)
        overlapAdd(period, outputBuffer, outputFrameCount, inputBuffer, position + period, inputBuffer, position)
        outputFrameCount += period
        remainingInputToCopyFrameCount = newFrames - period
        return period
    }

    private fun findPitchPeriod(position: Int): Int {
        val skip = if (sampleRate > AMDF_FREQ) sampleRate / AMDF_FREQ else 1
        var period: Int
        val minDiff: Long
        val maxDiff: Long
        if (skip == 1) {
            val result = findPitchPeriodInRange(inputBuffer, position, minPeriod, maxPeriod)
            period = result.bestPeriod
            minDiff = result.minDiff
            maxDiff = result.maxDiff
        } else {
            downSampleInput(position, skip)
            val coarse = findPitchPeriodInRange(downSampleBuffer, 0, minPeriod / skip, maxPeriod / skip)
            val center = coarse.bestPeriod * skip
            val minP = maxOf(minPeriod, center - 4 * skip)
            val maxP = minOf(maxPeriod, center + 4 * skip)
            val fine = findPitchPeriodInRange(inputBuffer, position, minP, maxP)
            period = fine.bestPeriod
            minDiff = fine.minDiff
            maxDiff = fine.maxDiff
        }
        val retPeriod = if (shouldKeepPreviousPeriod(minDiff, maxDiff)) prevPeriod else period
        prevMinDiff = minDiff
        prevPeriod = period
        return retPeriod
    }

    private fun shouldKeepPreviousPeriod(minDiff: Long, maxDiff: Long): Boolean {
        if (minDiff == 0L || prevPeriod == 0) return false
        if (maxDiff > minDiff * 3L) return false
        return minDiff * 2L > prevMinDiff * 3L
    }

    private fun downSampleInput(position: Int, skip: Int) {
        val size = maxRequired / skip
        for (i in 0 until size) {
            var sum = 0
            val base = position + i * skip
            for (j in 0 until skip) {
                sum += inputBuffer[base + j].toInt()
            }
            downSampleBuffer[i] = (sum / skip).toShort()
        }
    }

    private data class PeriodResult(val bestPeriod: Int, val minDiff: Long, val maxDiff: Long)

    private fun findPitchPeriodInRange(samples: ShortArray, position: Int, minP: Int, maxP: Int): PeriodResult {
        val boundedMin = maxOf(1, minP)
        val boundedMax = maxOf(boundedMin, maxP)
        var bestPeriod = 0
        var worstPeriod = 255
        var minDiff = Long.MAX_VALUE
        var maxDiff = 0L
        for (period in boundedMin..boundedMax) {
            var diff = 0L
            for (i in 0 until period) {
                diff += abs(samples[position + i].toInt() - samples[position + period + i].toInt())
            }
            if (bestPeriod == 0 || diff * bestPeriod < minDiff * period) {
                minDiff = diff
                bestPeriod = period
            }
            if (diff * worstPeriod > maxDiff * period) {
                maxDiff = diff
                worstPeriod = period
            }
        }
        return PeriodResult(
            bestPeriod = maxOf(1, bestPeriod),
            minDiff = minDiff / maxOf(1, bestPeriod),
            maxDiff = maxDiff / maxOf(1, worstPeriod),
        )
    }

    private fun overlapAdd(
        frameCount: Int,
        out: ShortArray,
        outOffset: Int,
        down: ShortArray,
        downOffset: Int,
        up: ShortArray,
        upOffset: Int,
    ) {
        for (i in 0 until frameCount) {
            val t = i
            val downWeight = frameCount - t
            val blended = (down[downOffset + i].toInt() * downWeight + up[upOffset + i].toInt() * t) / frameCount
            out[outOffset + i] = blended.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun ensureInputCapacity(neededFrames: Int) {
        require(neededFrames >= 0 && neededFrames <= Int.MAX_VALUE - inputFrameCount) {
            "Input buffer size overflow: $inputFrameCount + $neededFrames"
        }
        val required = inputFrameCount + neededFrames
        if (required <= inputBuffer.size) return
        var newSize = maxOf(1, inputBuffer.size)
        while (newSize < required) {
            newSize = if (newSize > Int.MAX_VALUE / 2) required else newSize * 2
        }
        inputBuffer = inputBuffer.copyOf(newSize)
    }

    private fun ensureOutputCapacity(neededFrames: Int) {
        require(neededFrames >= 0 && neededFrames <= Int.MAX_VALUE - outputFrameCount) {
            "Output buffer size overflow: $outputFrameCount + $neededFrames"
        }
        val required = outputFrameCount + neededFrames
        if (required <= outputBuffer.size) return
        var newSize = maxOf(1, outputBuffer.size)
        while (newSize < required) {
            newSize = if (newSize > Int.MAX_VALUE / 2) required else newSize * 2
        }
        outputBuffer = outputBuffer.copyOf(newSize)
    }

    private companion object {
        const val MIN_PITCH = 65
        const val MAX_PITCH = 400
        const val AMDF_FREQ = 4000
    }
}
