package com.vpr.screenlate.core.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException

class AudioEditInputStreamTest {

    @Test(expected = EOFException::class)
    fun truncatedExclusionCannotProduceASuccessfulPartialResult() {
        val edit = AudioEdit(AudioRange(0, 5), listOf(AudioRange(1, 4)))
        AudioEditInputStream(ByteArrayInputStream(ByteArray(6)), edit).use { it.readBytes() }
    }

    @Test
    fun singleByteReadsPreserveExactBytesAcrossSeveralCuts() {
        val bytes = ByteArray(20) { it.toByte() }
        val edit = AudioEdit(AudioRange(0, 10), listOf(AudioRange(2, 4), AudioRange(6, 8)))
        AudioEditInputStream(ByteArrayInputStream(bytes), edit).use { input ->
            val actual = generateSequence { input.read().takeIf { it >= 0 } }.toList()
            assertThat(actual).containsExactly(0, 1, 2, 3, 8, 9, 10, 11, 16, 17, 18, 19).inOrder()
        }
    }

    @Test
    fun skipsExclusionsAndYieldsKeptFrames() {
        // Selection: frames 0..10 (20 bytes). Each frame is 2 bytes: [frameIndex, 0].
        val rawBytes = ByteArray(20) { index ->
            if (index % 2 == 0) (index / 2).toByte() else 0
        }
        val rawStream = ByteArrayInputStream(rawBytes)

        // Cut: frames 3..7 (frames 3, 4, 5, 6 excluded). Kept: [0..3, 7..10] -> 3 + 3 = 6 frames = 12 bytes.
        val selection = AudioRange(0, 10)
        val cut = AudioRange(3, 7)
        val edit = AudioEdit(selection, listOf(cut))

        val editStream = AudioEditInputStream(rawStream, edit)
        val output = editStream.readBytes()

        assertThat(output.size).isEqualTo(12)
        val frames = (0 until 6).map { i -> output[i * 2].toInt() }
        assertThat(frames).containsExactly(0, 1, 2, 7, 8, 9).inOrder()
    }

    @Test
    fun selectionWithoutCutsYieldsAllFrames() {
        val rawBytes = ByteArray(10) { it.toByte() }
        val rawStream = ByteArrayInputStream(rawBytes)
        val edit = AudioEdit(AudioRange(0, 5), emptyList())

        val editStream = AudioEditInputStream(rawStream, edit)
        val output = editStream.readBytes()

        assertThat(output).isEqualTo(rawBytes)
    }

    @Test
    fun multipleCutsOmittedInOrder() {
        // Selection: frames 10..20 (10 frames = 20 bytes).
        val rawBytes = ByteArray(20) { index ->
            if (index % 2 == 0) (10 + index / 2).toByte() else 0
        }
        val rawStream = ByteArrayInputStream(rawBytes)

        // Cuts: 11..13, 16..18.
        // Kept: [10..11, 13..16, 18..20] -> 1 + 3 + 2 = 6 frames = 12 bytes.
        val selection = AudioRange(10, 20)
        val cuts = listOf(AudioRange(11, 13), AudioRange(16, 18))
        val edit = AudioEdit(selection, cuts)

        val editStream = AudioEditInputStream(rawStream, edit)
        val output = editStream.readBytes()

        assertThat(output.size).isEqualTo(12)
        val frames = (0 until 6).map { i -> output[i * 2].toInt() }
        assertThat(frames).containsExactly(10, 13, 14, 15, 18, 19).inOrder()
    }

    @Test
    fun splicedSingleByteAndOddReadsMatchBulkReadExactly() {
        val rate = 48_000
        val totalFrames = rate / 2 // 24,000 frames (500 ms)
        val raw = ByteArray(totalFrames * 2)
        for (i in 0 until totalFrames) {
            val value = if (i < 10_000) 8000 else -8000
            encodePcm16Sample(raw, i * 2, value)
        }
        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(10_000L, 14_000L)))
        val plan = AudioSplicePlan.resolve(edit, rate, readSlice = { slice ->
            raw.copyOfRange((slice.start * 2L).toInt(), (slice.endExclusive * 2L).toInt())
        })
        assertThat(plan.seams[0].fadeFrames).isGreaterThan(0)

        val bulk = AudioEditInputStream(ByteArrayInputStream(raw), edit, plan).use { it.readBytes() }
        assertThat(bulk.size).isEqualTo((plan.outputFrames * 2L).toInt())

        val oddChunk = ByteArray(bulk.size)
        AudioEditInputStream(ByteArrayInputStream(raw), edit, plan).use { input ->
            var offset = 0
            while (offset < oddChunk.size) {
                val n = input.read(oddChunk, offset, minOf(17, oddChunk.size - offset))
                assertThat(n).isGreaterThan(0)
                offset += n
            }
            assertThat(input.read()).isEqualTo(-1)
        }
        assertThat(oddChunk).isEqualTo(bulk)

        val singleByte = AudioEditInputStream(ByteArrayInputStream(raw), edit, plan).use { input ->
            generateSequence { input.read().takeIf { it >= 0 }?.toByte() }.toList().toByteArray()
        }
        assertThat(singleByte).isEqualTo(bulk)
    }

    @Test(expected = EOFException::class)
    fun truncatedSpliceHeadThrowsEofException() {
        val rate = 48_000
        val totalFrames = 24_000
        val raw = ByteArray(totalFrames * 2)
        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(10_000L, 14_000L)))
        val plan = AudioSplicePlan.resolve(edit, rate, readSlice = { slice ->
            raw.copyOfRange((slice.start * 2L).toInt(), (slice.endExclusive * 2L).toInt())
        })
        // Truncate inside the second kept segment's seam head.
        val truncated = raw.copyOf(14_100 * 2)
        AudioEditInputStream(ByteArrayInputStream(truncated), edit, plan).use { it.readBytes() }
    }
}
