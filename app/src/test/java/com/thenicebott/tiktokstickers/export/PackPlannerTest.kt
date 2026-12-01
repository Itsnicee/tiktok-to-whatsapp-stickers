package com.thenicebott.tiktokstickers.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PackPlannerTest {
    @Test
    fun smallSelectionsRemainDrafts() {
        listOf(0, 1, 2).forEach { count ->
            val ids = (0 until count).map { "s$it" }
            val plan = PackPlanner.plan(ids)
            assertTrue(plan.packs.isEmpty())
            assertEquals(ids, plan.draftStickerIds)
            assertTrue(plan.isLossless)
        }
    }

    @Test
    fun plansBoundaryCountsWithoutLossOrDuplicates() {
        val expected = mapOf(
            3 to listOf(3), 29 to listOf(29), 30 to listOf(30),
            31 to listOf(28, 3), 32 to listOf(29, 3), 59 to listOf(30, 29),
            60 to listOf(30, 30), 61 to listOf(30, 28, 3),
            300 to List(10) { 30 }, 301 to List(9) { 30 } + listOf(28, 3)
        )
        expected.forEach { (count, expectedSizes) ->
            val ids = (0 until count).map { "id-$it" }
            val plan = PackPlanner.plan(ids)
            assertEquals("count=$count", expectedSizes, plan.packs.map { it.size })
            assertTrue(plan.isLossless)
            assertTrue(plan.draftStickerIds.isEmpty())
            assertEquals(ids, plan.packs.flatten())
        }
    }
}
