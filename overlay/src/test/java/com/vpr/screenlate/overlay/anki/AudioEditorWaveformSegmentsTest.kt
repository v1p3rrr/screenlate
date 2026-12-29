package com.vpr.screenlate.overlay.anki

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.media.AudioRange
import com.vpr.screenlate.core.media.WaveformSummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class AudioEditorWaveformSegmentsTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val source = AudioRange(1_000L, 20_000L)

    @Test
    fun `parseWaveformSegments validates ranges against source and limit`() {
        assertThat(parseWaveformSegments(emptyList(), source)).isEmpty()
        assertThat(
            parseWaveformSegments(listOf(listOf(1_000L, 4_000L), listOf(10_000L, 20_000L)), source),
        ).containsExactly(AudioRange(1_000L, 4_000L), AudioRange(10_000L, 20_000L)).inOrder()

        assertThat(parseWaveformSegments(listOf(listOf(500L, 4_000L)), source)).isNull()
        assertThat(parseWaveformSegments(listOf(listOf(10_000L, 20_500L)), source)).isNull()
        assertThat(parseWaveformSegments(listOf(listOf(4_000L, 4_000L)), source)).isNull()
        assertThat(parseWaveformSegments(listOf(listOf(5_000L, 4_000L)), source)).isNull()
        assertThat(parseWaveformSegments(listOf(listOf(2_000L)), source)).isNull()
        val overLimit = List(33) { listOf(1_000L + it, 1_100L + it) }
        assertThat(parseWaveformSegments(overLimit, source)).isNull()
    }

    @Test
    fun `allocateSegmentBuckets distributes proportionally and enforces minimum`() {
        val allocated = allocateSegmentBuckets(
            listOf(AudioRange(0L, 100L), AudioRange(1_000L, 10_000L)),
            totalBuckets = 100,
        )
        assertThat(allocated).hasSize(2)
        assertThat(allocated[0].second).isEqualTo(4)
        assertThat(allocated[1].second).isEqualTo(99)
    }

    @Test
    fun `AudioEditorCommand decodes segments when present and defaults empty when omitted`() {
        val withSegments = json.decodeFromString<AudioEditorCommand>(
            """{"operation":"op1","sequence":1,"sourceRevision":2,"action":"waveform","request":3,"range":[1000,20000],"segments":[[1000,4000],[10000,20000]],"buckets":256}""",
        )
        assertThat(withSegments.segments).containsExactly(listOf(1000L, 4000L), listOf(10000L, 20000L)).inOrder()

        val withoutSegments = json.decodeFromString<AudioEditorCommand>(
            """{"operation":"op1","sequence":1,"sourceRevision":2,"action":"waveform","request":3,"range":[1000,20000]}""",
        )
        assertThat(withoutSegments.segments).isEmpty()
    }

    @Test
    fun `buildWaveformJson serializes per-segment detail and overview payloads expected by editor page`() {
        val seg1 = AudioRange(1_000L, 4_000L)
        val seg2 = AudioRange(10_000L, 19_000L)
        val payload = buildWaveformJson(
            request = 5,
            sourceRevision = 2L,
            range = AudioRange(1_000L, 19_000L),
            segmentSummaries = listOf(
                seg1 to WaveformSummary(seg1, 2, floatArrayOf(0.25f, 0.5f)),
                seg2 to WaveformSummary(seg2, 2, floatArrayOf(0.75f, 0.9f)),
            ),
            overview = WaveformSummary(AudioRange(0L, 20_000L), 2, floatArrayOf(0.1f, 0.4f)),
        )
        assertThat(payload["request"]?.jsonPrimitive?.content).isEqualTo("5")
        assertThat(payload["sourceRevision"]?.jsonPrimitive?.content).isEqualTo("2")
        assertThat(payload["range"]?.jsonArray?.map { it.jsonPrimitive.content }).containsExactly("1000", "19000").inOrder()
        assertThat(payload["peaks"]?.jsonArray).isEmpty()
        assertThat(payload["overview"]?.jsonArray?.map { it.jsonPrimitive.content }).containsExactly("0.1", "0.4").inOrder()
        val segmentsJson = payload["segments"]?.jsonArray
        assertThat(segmentsJson).hasSize(2)
        assertThat(segmentsJson!![0].jsonObject["range"]?.jsonArray?.map { it.jsonPrimitive.content }).containsExactly("1000", "4000").inOrder()
        assertThat(segmentsJson[0].jsonObject["peaks"]?.jsonArray?.map { it.jsonPrimitive.content }).containsExactly("0.25", "0.5").inOrder()
        assertThat(segmentsJson[1].jsonObject["range"]?.jsonArray?.map { it.jsonPrimitive.content }).containsExactly("10000", "19000").inOrder()
    }

    @Test
    fun `buildWaveformJson omits overview key when overview is null`() {
        val payload = buildWaveformJson(
            request = 6,
            sourceRevision = 2L,
            range = AudioRange(1_000L, 19_000L),
            peaks = floatArrayOf(0.2f, 0.8f),
            overview = null,
        )
        assertThat(payload["overview"]).isNull()
        assertThat(payload["peaks"]?.jsonArray?.map { it.jsonPrimitive.content }).containsExactly("0.2", "0.8").inOrder()
    }
}
