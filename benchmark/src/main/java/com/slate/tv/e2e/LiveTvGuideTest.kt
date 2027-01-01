package com.slate.tv.e2e

import android.view.KeyEvent
import org.junit.Test

/** references/features/live-tv-guide.md. Programme titles move with the clock, so only channels are named. */
class LiveTvGuideTest : E2eTest() {
    @Test
    fun channelListGuideAndWatching() {
        freshHome()
        open("Live TV")
        awaitText("18 channels")
        awaitFocus("Meridian One")
        awaitText("Watch")
        awaitText("Add to favorites")
        shot("all")

        down()
        awaitFocus("Meridian Two")
        right()
        awaitFocus("Watch")
        left()
        awaitFocus("Meridian Two")

        up(2)
        awaitFocus("All")
        moveTo("Guide", KeyEvent.KEYCODE_DPAD_LEFT, 4)
        ok()
        awaitText("102 · Replay 3d")
        down()
        // The header describes the focused programme: its title, then "channel · times · On now"
        await("the first guide cell") { focus().isNotEmpty() && "Guide" !in focus() }
        await("the header for Meridian One") { shows(header("Meridian One")) }
        down()
        await("the header for Meridian Two") { shows(header("Meridian Two")) }
        val programme = focus().first()
        awaitText(programme)
        shot("guide")

        awaitPlayback { ok() }
        shot("playing")
        leavePlayer { "Guide" in focus() || programme in focus() }
        await("focus to return to the guide") { focus().isNotEmpty() }
    }

    private fun header(channel: String) = java.util.regex.Pattern.compile("$channel · .* · On now")
}
