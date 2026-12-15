package com.vpr.screenlate.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceAudioGuideMotionTest {
    @Test
    fun dragPausesBeforeTheFinalAdjustmentAndSettlesAtTheTarget() {
        assertEquals(0f, guideDrag(0f, 0.1f, 0.9f), 0.0001f)
        assertEquals(guideDrag(0.48f, 0.1f, 0.9f), guideDrag(0.55f, 0.1f, 0.9f), 0.0001f)
        assertTrue(guideDrag(0.78f, 0.1f, 0.9f) > 1f)
        assertEquals(1f, guideDrag(0.95f, 0.1f, 0.9f), 0.0001f)
    }

    @Test
    fun controlsHaveSeparateBeatsInDemonstrationOrder() {
        val expected = listOf(
            GuideControlStep.ZOOM,
            GuideControlStep.PAN,
            GuideControlStep.FOCUS,
            GuideControlStep.SEEK,
            GuideControlStep.FINE_TUNE,
            GuideControlStep.AUTO,
            GuideControlStep.NUDGE,
            GuideControlStep.SPEED,
            GuideControlStep.EXPAND,
            GuideControlStep.COLLAPSE,
            GuideControlStep.DRAG_BAR,
        )
        val sampled = expected.indices.map { index ->
            GuideControlStep.at((index + 0.5f) / expected.size)
        }
        assertEquals(expected, sampled)
        assertEquals(expected.last(), GuideControlStep.at(1f))
    }

    @Test
    fun zoomAnchorsItsMidpointAndPanStartsAtTheSameViewport() {
        val zoomed = guideControlsViewport(GuideControlStep.ZOOM, 1f, focusApplied = false)
        val panStart = guideControlsViewport(GuideControlStep.PAN, 0f, focusApplied = false)
        val panEnd = guideControlsViewport(GuideControlStep.PAN, 1f, focusApplied = false)
        assertEquals(0.5f, (zoomed.start + zoomed.endInclusive) / 2f, 0.0001f)
        assertEquals(zoomed.start, panStart.start, 0.0001f)
        assertEquals(zoomed.endInclusive, panStart.endInclusive, 0.0001f)
        assertEquals(panStart.endInclusive - panStart.start, panEnd.endInclusive - panEnd.start, 0.0001f)
        assertTrue(panEnd.start > panStart.start)
    }
}
