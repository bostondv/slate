package com.slate.tv.e2e

import org.junit.Test

/** references/features/detail.md, plus playing a film and an episode */
class DetailTest : E2eTest() {
    @Test
    fun filmPlaysAndResumes() {
        freshHome()
        open("Movies")
        awaitFocus("Discover")
        down()
        awaitFocus("Play")
        down()
        await("a poster to take focus") { focus().isNotEmpty() && "Play" !in focus() }
        val film = focus().first()

        ok()
        awaitFocus("Play")
        awaitText(film)
        awaitText("Save")
        awaitText("More like this")
        shot("film")

        awaitPlayback { ok() }
        // Long enough for a resume point to be kept
        android.os.SystemClock.sleep(8_000)
        leavePlayer { focus().any { it.startsWith("Resume") } }
        awaitText("Start over")
        shot("film-resume")

        back()
        awaitFocus(film)
    }

    @Test
    fun episodePlaysFromTheSeasonList() {
        freshHome()
        open("Series")
        awaitFocus("Discover")
        down()
        awaitFocus("Play")
        down()
        await("a poster to take focus") { focus().isNotEmpty() && "Play" !in focus() }
        val series = focus().first()

        ok()
        awaitFocus("Play")
        awaitText(series)
        down()
        awaitFocus("Season 1")
        down()
        awaitFocus("1. Part 1")
        shot("episodes")

        awaitPlayback { ok() }
        leavePlayer { shows("Season 1") || shows("1. Part 1") }
        awaitFocus("1. Part 1")
        shot("episode-after-playing")
        back()
        awaitFocus(series)
    }
}
