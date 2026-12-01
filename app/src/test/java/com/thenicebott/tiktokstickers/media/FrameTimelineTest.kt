package com.thenicebott.tiktokstickers.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameTimelineTest {
    @Test fun keepsEveryFrameAndBoundsVeryLargeDecoderTimestamps() {
        val result = FrameTimeline.normalize(listOf(0L, 33_333L, 66_666L), 10_000L)
        assertEquals(3, result.size)
        assertEquals(0L, result.first())
        assertTrue(result.zipWithNext().all { (a, b) -> b > a })
        assertTrue(result.last() <= 9_960L)
    }

    @Test fun repairsDuplicateOrNonMonotonicTimestamps() {
        val result = FrameTimeline.normalize(listOf(500L, 500L, 450L), 10_000L)
        assertEquals(listOf(0L, 100L, 200L), result)
    }

    @Test fun preservesShortAnimationTiming() {
        assertEquals(listOf(0L, 80L, 160L), FrameTimeline.normalize(listOf(42L, 122L, 202L), 10_000L))
    }

    @Test fun frameSamplingNeverExceedsLimitAndKeepsEndpoints() {
        val indices = FrameTimeline.sampleIndices(frameCount = 80, maxFrames = 40)
        assertEquals(40, indices.size)
        assertEquals(0, indices.first())
        assertEquals(79, indices.last())
        assertTrue(indices.zipWithNext().all { (a, b) -> b > a })
    }

    @Test fun samplingKeepsAllFramesWhenAlreadyWithinLimit() {
        assertEquals((0 until 25).toList(), FrameTimeline.sampleIndices(frameCount = 25, maxFrames = 40))
    }
}
