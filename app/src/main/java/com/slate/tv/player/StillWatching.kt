package com.slate.tv.player

/** When "Still watching?" is asked. A var so the debug build's test hook can shorten it. */
internal data class StillWatchingLimits(
    /** Episodes that may start by themselves in a row. */
    val episodes: Int = 3,
    /** Live TV or catch-up without a press. */
    val liveMs: Long = 4 * 3_600_000L,
    /** How long live keeps playing behind the question. */
    val answerMs: Long = 2 * 60_000L,
) {
    companion object {
        @Volatile
        var current = StillWatchingLimits()
    }
}

/** Tracks one playback session: what has happened since the last press on the remote. */
internal class StillWatching(
    private val now: () -> Long,
    val limits: StillWatchingLimits = StillWatchingLimits.current,
) {
    private var episodes = 0
    private var lastPressMs = now()

    fun pressed() {
        episodes = 0
        lastPressMs = now()
    }

    /** Call as the next episode is about to start by itself; true means ask instead of starting it. */
    fun askBeforeNextEpisode(): Boolean {
        if (episodes >= limits.episodes) return true
        episodes++
        return false
    }

    fun liveRemainingMs(): Long = (limits.liveMs - (now() - lastPressMs)).coerceAtLeast(0L)
}
