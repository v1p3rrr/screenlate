package com.vpr.screenlate.core.media

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * An [InputStream] that streams only the kept frames of an [AudioEdit] from an underlying stream
 * covering [AudioEdit.selection]. Excluded ranges are skipped in the raw stream, and internal
 * cut seams described by [splicePlan] are raised-cosine crossfaded.
 */
internal class AudioEditInputStream(
    private val rawStream: InputStream,
    private val edit: AudioEdit,
    private val splicePlan: AudioSplicePlan = AudioSplicePlan.none(edit),
) : InputStream() {

    init {
        require(splicePlan.edit == edit) { "Splice plan edit does not match stream edit" }
    }

    private val kept = edit.kept
    private var segmentIndex = 0
    private var sourceByte = 0L
    private val single = ByteArray(1)
    private val skipBuffer = ByteArray(4096)
    private var seamBuffer = ByteArray(0)
    private var seamPos = 0
    private var seamLen = 0
    private var tailScratch = ByteArray(0)
    private var headScratch = ByteArray(0)

    override fun read(): Int = if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xFF

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        require(offset >= 0 && length >= 0 && offset <= buffer.size - length)
        if (length == 0) return 0

        while (true) {
            if (seamPos < seamLen) {
                val count = minOf(length, seamLen - seamPos)
                System.arraycopy(seamBuffer, seamPos, buffer, offset, count)
                seamPos += count
                return count
            }
            if (segmentIndex >= kept.size) return -1

            val range = kept[segmentIndex]
            val leftUsedFrames = if (segmentIndex > 0) splicePlan.seams[segmentIndex - 1].removedFrames else 0L
            val rightFadeFrames = if (segmentIndex < kept.lastIndex) splicePlan.seams[segmentIndex].fadeFrames.toLong() else 0L
            val bodyStart = Math.multiplyExact(range.start - edit.selection.start + leftUsedFrames, 2L)
            val bodyEnd = Math.multiplyExact(range.endExclusive - edit.selection.start - rightFadeFrames, 2L)

            if (sourceByte < bodyStart) {
                skipExact(bodyStart - sourceByte)
                sourceByte = bodyStart
            }

            val bodyRemaining = bodyEnd - sourceByte
            if (bodyRemaining > 0L) {
                val maxBytes = minOf(length.toLong(), bodyRemaining).toInt()
                val bytesRead = rawStream.read(buffer, offset, maxBytes)
                if (bytesRead < 0) throw EOFException("PCM source ended inside a kept range")
                if (bytesRead == 0) throw IOException("PCM source made no progress")
                sourceByte += bytesRead
                return bytesRead
            }

            if (segmentIndex == kept.lastIndex) {
                segmentIndex++
                return -1
            }

            val seam = splicePlan.seams[segmentIndex]
            val nextRange = kept[segmentIndex + 1]
            segmentIndex++
            if (seam.fadeFrames == 0) continue

            val fadeFrames = seam.fadeFrames
            val fadeBytes = fadeFrames * 2
            if (tailScratch.size < fadeBytes) tailScratch = ByteArray(fadeBytes)
            if (headScratch.size < fadeBytes) headScratch = ByteArray(fadeBytes)
            if (seamBuffer.size < fadeBytes) seamBuffer = ByteArray(fadeBytes)

            readExact(tailScratch, fadeBytes, "PCM source ended inside a splice tail")
            sourceByte += fadeBytes

            val headStart = Math.multiplyExact(nextRange.start - edit.selection.start + seam.shiftFrames, 2L)
            if (sourceByte < headStart) {
                skipExact(headStart - sourceByte)
                sourceByte = headStart
            }

            readExact(headScratch, fadeBytes, "PCM source ended inside a splice head")
            sourceByte += fadeBytes

            blendRaisedCosine(tailScratch, headScratch, seamBuffer, fadeFrames)
            seamPos = 0
            seamLen = fadeBytes
        }
    }

    private fun skipExact(bytes: Long) {
        var remaining = bytes
        while (remaining > 0L) {
            val skipped = rawStream.skip(remaining)
            if (skipped > remaining || skipped < 0) throw IOException("Invalid PCM skip count")
            if (skipped <= 0L) {
                val bytesRead = rawStream.read(skipBuffer, 0, minOf(remaining, skipBuffer.size.toLong()).toInt())
                if (bytesRead < 0) throw EOFException("PCM source ended inside an exclusion")
                if (bytesRead == 0) throw IOException("PCM source made no progress")
                remaining -= bytesRead
            } else {
                remaining -= skipped
            }
        }
    }

    private fun readExact(destination: ByteArray, length: Int, eofMessage: String) {
        var filled = 0
        while (filled < length) {
            val bytesRead = rawStream.read(destination, filled, length - filled)
            if (bytesRead < 0) throw EOFException(eofMessage)
            if (bytesRead == 0) throw IOException("PCM source made no progress")
            filled += bytesRead
        }
    }

    override fun close() {
        rawStream.close()
    }

    private companion object {
        fun blendRaisedCosine(tailA: ByteArray, headB: ByteArray, out: ByteArray, fadeFrames: Int) {
            for (j in 0 until fadeFrames) {
                val byteIdx = j * 2
                val a = decodePcm16Sample(tailA, byteIdx).toDouble()
                val b = decodePcm16Sample(headB, byteIdx).toDouble()
                val wIn = 0.5 * (1.0 - cos(PI * (j + 0.5) / fadeFrames))
                val wOut = 1.0 - wIn
                val blended = (a * wOut + b * wIn).roundToInt()
                encodePcm16Sample(out, byteIdx, blended)
            }
        }
    }
}
