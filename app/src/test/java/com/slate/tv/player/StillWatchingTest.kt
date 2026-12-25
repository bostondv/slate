package com.slate.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StillWatchingTest {
    private var now = 1_000L
    private val watching = StillWatching({ now }, StillWatchingLimits())

    @Test
    fun `the fourth episode in a row asks instead of starting`() {
        repeat(3) { assertFalse(watching.askBeforeNextEpisode()) }
        assertTrue(watching.askBeforeNextEpisode())
        // Asking again changes nothing
        assertTrue(watching.askBeforeNextEpisode())
    }

    @Test
    fun `a press starts the episode count over`() {
        repeat(3) { watching.askBeforeNextEpisode() }
        watching.pressed()
        repeat(3) { assertFalse(watching.askBeforeNextEpisode()) }
        assertTrue(watching.askBeforeNextEpisode())
    }

    @Test
    fun `live asks after four hours without a press`() {
        now += 4 * 3_600_000L - 1
        assertEquals(1L, watching.liveRemainingMs())
        now += 5_000
        assertEquals(0L, watching.liveRemainingMs())
    }

    @Test
    fun `a press gives live another four hours`() {
        now += 3 * 3_600_000L
        watching.pressed()
        now += 3 * 3_600_000L
        assertEquals(3_600_000L, watching.liveRemainingMs())
    }
}
