package com.slate.tv.player

import com.slate.tv.domain.MediaType

/** A restarted live stream that lasted this long has recovered, so its retries start over. */
internal const val LIVE_STABLE_PLAY_MS = 30_000L

/**
 * Which retry to use when a live stream ends cleanly, or null to give up. Counted apart from errors:
 * a feed that serves a few seconds and ends would otherwise look recovered every time and loop.
 */
internal fun liveRestartAttempt(spent: Int, playedMs: Long, limit: Int): Int? {
    val used = if (playedMs >= LIVE_STABLE_PLAY_MS) 0 else spent
    return if (used < limit) used + 1 else null
}

internal data class BackgroundResume(val positionMs: Long, val playWhenReady: Boolean)

/** How to reopen a stream that was released because the app went to the background. */
internal fun resumeAfterBackground(mediaType: MediaType, isCatchUp: Boolean, positionMs: Long): BackgroundResume =
    when {
        isCatchUp -> BackgroundResume(positionMs.coerceAtLeast(0L), playWhenReady = true)
        mediaType == MediaType.LIVE_TV -> BackgroundResume(0L, playWhenReady = true)
        else -> BackgroundResume(positionMs.coerceAtLeast(0L), playWhenReady = false)
    }
