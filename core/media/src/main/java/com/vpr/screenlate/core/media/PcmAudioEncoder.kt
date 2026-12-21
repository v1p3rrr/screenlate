package com.vpr.screenlate.core.media

import java.io.IOException
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.ceil

/** Owns native encoding/container resources. Every call uses a bounded native buffer wait. */
internal interface PcmEncoder : AutoCloseable {
    enum class Drain { NONE, PROGRESS, FINISHED }

    /** Null means unavailable; otherwise consumes an aligned prefix and queues EOS only if all final bytes fit. */
    fun write(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, endOfInput: Boolean): Int?
    fun drain(): Drain
}

/** Streams an exact kept PCM prefix, with bounded scratch space, cancellation and independent progress/deadline limits. */
internal object PcmAudioEncoder {
    private const val STALL_MILLIS = 10_000L
    private const val STARTUP_MILLIS = 30_000L
    private const val QUIET_AMPLITUDE = 0.02f

    data class EncodeResult(val isQuiet: Boolean, val isDigitalSilence: Boolean)

    fun encode(
        input: InputStream,
        frames: Long,
        sampleRate: Int,
        factory: () -> PcmEncoder,
        nowMillis: () -> Long,
        normalizeGain: Float? = null,
        speed: Float = PlaybackSpeeds.DEFAULT,
        checkActive: () -> Unit = {},
    ): EncodeResult {
        require(frames > 0 && sampleRate > 0)
        require(speed.isFinite() && speed in PlaybackSpeeds.MIN..PlaybackSpeeds.MAX) {
            "Unsupported playback speed: $speed"
        }
        val estimatedOutputFrames = if (PlaybackSpeeds.isIdentity(speed)) {
            frames
        } else {
            maxOf(1L, ceil(frames.toDouble() / speed.toDouble()).toLong() + sampleRate)
        }
        val durationMillis = Math.addExact(Math.multiplyExact(estimatedOutputFrames, 1000L), sampleRate - 1L) / sampleRate
        val overallMillis = Math.addExact(STARTUP_MILLIS, Math.multiplyExact(durationMillis, 2L))
        val started = nowMillis()
        var lastProgress = started
        var rawSubmitted = 0L
        var submitted = 0L
        var inputDone = false
        var allBuffered = false
        var flushed = false
        var maxAmplitude = 0f
        val buffer = ByteArray(8192)
        val stretcher = if (PlaybackSpeeds.isIdentity(speed)) null else SonicTimeStretcher(sampleRate, speed)
        val rawBuffer = if (stretcher != null) ByteArray(8192) else buffer
        var pending = 0
        var offset = 0
        fun checkpoint(): Long {
            checkActive()
            val now = nowMillis()
            if (now - started >= overallMillis) throw IOException("Audio export deadline exceeded")
            if (now - lastProgress >= STALL_MILLIS) throw IOException("Audio encoder made no progress")
            return now
        }
        checkActive()
        factory().use { encoder ->
            while (true) {
                checkpoint()
                if (!inputDone) {
                    if (offset == pending) {
                        if (stretcher == null) {
                            pending = (minOf(buffer.size / 2L, frames - rawSubmitted) * 2).toInt()
                            input.readPcm16(buffer, pending) { checkpoint() }
                            rawSubmitted += pending / 2
                            allBuffered = rawSubmitted == frames
                        } else {
                            while (stretcher.availableOutputBytes == 0 && !flushed) {
                                if (rawSubmitted < frames) {
                                    val toRead = (minOf(rawBuffer.size / 2L, frames - rawSubmitted) * 2).toInt()
                                    input.readPcm16(rawBuffer, toRead) { checkpoint() }
                                    rawSubmitted += toRead / 2
                                    stretcher.queueBytes(rawBuffer, 0, toRead)
                                }
                                if (rawSubmitted == frames) {
                                    stretcher.flush()
                                    flushed = true
                                }
                            }
                            pending = stretcher.readBytes(buffer, 0, buffer.size)
                            allBuffered = rawSubmitted == frames && flushed && stretcher.availableOutputBytes == 0
                        }
                        if (normalizeGain != null) {
                            AudioNormalizer.applyPcm16(buffer, 0, pending, normalizeGain)
                        }
                        offset = 0
                        for (i in 0 until pending step 2) {
                            val sample = decodePcm16Sample(buffer, i)
                            maxAmplitude = maxOf(maxAmplitude, abs(sample.toInt()) / 32768f)
                        }
                    }
                    val remaining = pending - offset
                    val final = allBuffered
                    checkpoint()
                    val accepted = encoder.write(buffer, offset, remaining,
                        submitted * 1_000_000L / sampleRate, final)
                    val observed = checkpoint()
                    if (accepted != null) {
                        if (accepted !in 0..remaining || accepted % 2 != 0 || (remaining > 0 && accepted == 0)) {
                            throw IOException("Invalid PCM encoder input progress")
                        }
                        offset += accepted
                        submitted += accepted / 2
                        inputDone = final && offset == pending
                        lastProgress = observed
                    }
                }
                val drained = encoder.drain()
                val observed = checkpoint()
                when (drained) {
                    PcmEncoder.Drain.NONE -> Unit
                    PcmEncoder.Drain.PROGRESS -> lastProgress = observed
                    PcmEncoder.Drain.FINISHED -> {
                        if (!inputDone || rawSubmitted != frames || submitted == 0L) throw IOException("Audio encoder ended before all input")
                        checkActive()
                        return EncodeResult(
                            isQuiet = maxAmplitude < QUIET_AMPLITUDE,
                            isDigitalSilence = maxAmplitude == 0f,
                        )
                    }
                }
            }
        }
    }
}
