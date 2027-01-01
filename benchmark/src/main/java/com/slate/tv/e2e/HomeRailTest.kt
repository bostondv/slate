package com.slate.tv.e2e

import org.junit.Test

/** references/features/home-rail.md */
class HomeRailTest : E2eTest() {
    @Test
    fun heroShelvesAndSidebar() {
        freshHome()
        awaitText("Details")
        awaitText("On TV now")
        awaitText("Popular new movies")
        shot("hero")

        right()
        awaitFocus("Details")
        left()
        awaitFocus("Play")

        down()
        awaitFocus("Meridian One")
        right()
        awaitFocus("Meridian Two")

        down()
        await("a poster to take focus") { focus().isNotEmpty() && "Meridian Two" !in focus() }
        // The caption under the shelf names the focused card
        val poster = focus().first()
        awaitText(poster)
        shot("shelf")

        up()
        awaitFocus("Meridian Two")
        up()
        await("a hero action to take focus") { "Play" in focus() || "Details" in focus() }

        back()
        awaitFocus("Home")
        right()
        await("focus back on the hero") { "Play" in focus() || "Details" in focus() }
    }
}
