package com.slate.tv.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.slate.tv.player.StillWatchingLimits

/**
 * Debug and benchmark builds only: shortens the "Still watching?" limits so they can be seen.
 *
 * `adb shell am broadcast -a com.slate.tv.STILL_WATCHING -n com.slate.tv/.debug.StillWatchingHookReceiver
 * --ei episodes 1 --el live_ms 20000 --el answer_ms 15000`. Without extras the real limits return.
 * Applies the next time the player opens.
 */
class StillWatchingHookReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val real = StillWatchingLimits()
        StillWatchingLimits.current = StillWatchingLimits(
            episodes = intent.getIntExtra("episodes", real.episodes),
            liveMs = intent.getLongExtra("live_ms", real.liveMs),
            answerMs = intent.getLongExtra("answer_ms", real.answerMs),
        )
    }
}
