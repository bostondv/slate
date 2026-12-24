package com.slate.tv.player

import com.slate.tv.domain.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackRecoveryTest {

    @Test
    fun aFeedThatKeepsEndingRunsOutOfRetries() {
        var spent = 0
        repeat(3) { spent = liveRestartAttempt(spent, playedMs = 5_000L, limit = 3)!! }
        assertEquals(3, spent)
        assertNull(liveRestartAttempt(spent, playedMs = 5_000L, limit = 3))
    }

    @Test
    fun aStreamThatHeldStartsItsRetriesOver() {
        assertEquals(1, liveRestartAttempt(spent = 3, playedMs = LIVE_STABLE_PLAY_MS, limit = 3))
    }

    @Test
    fun moviesAndEpisodesComeBackPausedWhereTheyWere() {
        for (type in listOf(MediaType.MOVIE, MediaType.SERIES)) {
            assertEquals(BackgroundResume(90_000L, playWhenReady = false), resumeAfterBackground(type, false, 90_000L))
        }
    }

    @Test
    fun liveComesBackPlayingAtTheLiveEdge() {
        assertEquals(BackgroundResume(0L, playWhenReady = true), resumeAfterBackground(MediaType.LIVE_TV, false, 90_000L))
    }

    @Test
    fun catchUpKeepsItsPlace() {
        assertEquals(BackgroundResume(90_000L, playWhenReady = true), resumeAfterBackground(MediaType.LIVE_TV, true, 90_000L))
    }
}
