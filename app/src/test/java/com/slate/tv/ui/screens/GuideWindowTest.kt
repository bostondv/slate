package com.slate.tv.ui.screens

import com.slate.tv.domain.GuideProgrammeModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideWindowTest {

    private val hour = 3_600_000L
    private val day = 24 * hour

    private fun show(startMs: Long, endMs: Long) = GuideProgrammeModel("c", "t", "", startMs, endMs)

    @Test
    fun pastReachFollowsTheLongestCatchUpWithinWhatTheGuideKeeps() {
        assertEquals(6 * hour, guidePastMs(listOf(0, 0)))
        assertEquals(2 * day, guidePastMs(listOf(0, 2, 1)))
        assertEquals(4 * day, guidePastMs(listOf(14)))
    }

    @Test
    fun aRowStopsAtItsOwnCatchUpWindow() {
        val now = 10 * day
        assertTrue(inChannelPast(show(now - day + hour, now - day + 2 * hour), catchUpDays = 1, nowMs = now))
        assertFalse(inChannelPast(show(now - 2 * day, now - 2 * day + hour), catchUpDays = 1, nowMs = now))
        // A long show still on is kept however early it began
        assertTrue(inChannelPast(show(now - 2 * day, now + hour), catchUpDays = 1, nowMs = now))
    }

    @Test
    fun nearbyCellsAreComposedAndTheCursorsNeighbours() {
        val starts = (0..19).map { it * hour }
        val ends = starts.map { it + hour }
        assertEquals(setOf(10, 11), cellsToCompose(starts, ends, 10 * hour, 12 * hour, keep = emptyList()))
        assertEquals(setOf(0, 1, 10), cellsToCompose(starts, ends, 10 * hour, 11 * hour, keep = listOf(0, -1)))
    }

    @Test
    fun everyLaneAlwaysCoversTheScreen() {
        for (viewport in listOf(1, 7, 1401, 1500)) for (lane in 0 until GUIDE_LANES) for (scroll in 0..4000 step 13) {
            val (from, to) = composedStretch(scroll, viewport, lane)
            assertTrue("lane $lane at $scroll starts at $from", from <= scroll)
            assertTrue("lane $lane at $scroll ends at $to", to >= scroll + viewport)
        }
    }

    @Test
    fun lanesMoveOnAtDifferentPlaces() {
        val moves = (0 until GUIDE_LANES).map { lane ->
            (1..375).first { composedStretch(it, 1500, lane) != composedStretch(it - 1, 1500, lane) }
        }
        assertEquals(GUIDE_LANES, moves.toSet().size)
    }
}
