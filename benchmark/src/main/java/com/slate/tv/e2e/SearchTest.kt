package com.slate.tv.e2e

import android.view.KeyEvent
import org.junit.Test

/** references/features/search.md */
class SearchTest : E2eTest() {
    @Test
    fun typeWithTheRemoteOpenAResultAndComeBack() {
        freshHome()
        open("Search")
        awaitFocus("Voice search")
        awaitText("Find movies, series and live channels.")
        down()
        awaitFocus("a")

        var at = 'a'
        for (letter in "signal") {
            val code = if (letter >= at) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            moveTo(letter.toString(), code)
            ok()
            at = letter
        }
        awaitText("Signal House")
        awaitText("Series")
        down()
        awaitFocus("Signal House")
        shot("results")

        ok()
        awaitFocus("Play")
        awaitText("Season 1")
        back()
        awaitFocus("Signal House")

        // Back clears the query first; the search stays in history
        back()
        awaitFocus("Voice search")
        awaitText("Clear history")
        awaitText("signal")
        shot("history")
    }
}
