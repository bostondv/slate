package com.slate.tv.e2e

import android.view.KeyEvent
import com.slate.tv.benchmark.Tv
import org.junit.Test

/** references/features/settings.md */
class SettingsTest : E2eTest() {
    @Test
    fun sectionsAndAChoiceThatSurvivesARestart() {
        freshHome()
        openSettingsFromRail()
        awaitFocus("Sources")
        awaitText("Demo")
        awaitText("Add a source")
        shot("sources")

        moveTo("Playback", KeyEvent.KEYCODE_DPAD_DOWN, 3)
        right()
        moveTo("Still watching?", KeyEvent.KEYCODE_DPAD_DOWN, 5)
        awaitFocus("On")
        ok()
        awaitText("Off")
        moveTo("Off", KeyEvent.KEYCODE_DPAD_DOWN, 2)
        ok()
        awaitFocus("Still watching?")
        awaitFocus("Off")
        shot("changed")
        left()
        awaitFocus("Playback")

        Tv.device.executeShellCommand("am force-stop ${com.slate.tv.benchmark.TARGET}")
        launch()
        awaitFocus("Play")
        openSettingsFromRail()
        awaitFocus("Sources")
        moveTo("Playback", KeyEvent.KEYCODE_DPAD_DOWN, 3)
        right()
        moveTo("Still watching?", KeyEvent.KEYCODE_DPAD_DOWN, 5)
        awaitFocus("Off")
    }
}
