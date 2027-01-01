package com.slate.tv.e2e

import android.view.KeyEvent
import androidx.test.uiautomator.By
import com.slate.tv.benchmark.TARGET
import com.slate.tv.benchmark.Tv
import org.junit.Test

/** references/features/profiles-kids-pin.md */
class ProfilesKidsPinTest : E2eTest() {
    @Test
    fun aPinGuardsTheWayOutOfAKidsProfile() {
        freshHome()

        // A PIN on the first profile
        openProfiles()
        moveTo("Manage profiles", KeyEvent.KEYCODE_DPAD_DOWN, 2)
        ok()
        awaitText("MANAGE PROFILES")
        ok()
        moveTo("Set a PIN", KeyEvent.KEYCODE_DPAD_DOWN, 4)
        ok()
        awaitText("Choose a PIN for Home")
        awaitFocus("1")
        shot("choose-pin")
        pin("1234")
        awaitText("Change PIN")
        awaitText("Remove PIN")
        back()
        back()
        awaitText("PIN protected")

        // A Kids profile
        moveToTile("Add", KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        awaitText("Add a profile")
        awaitFocus("Family")
        down()
        moveTo("Kids", KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        ok()
        awaitText("Kids: only titles rated for children")
        moveTo("Create profile", KeyEvent.KEYCODE_DPAD_DOWN, 6)
        shot("new-kids-profile")
        ok()
        awaitText("WHO’S WATCHING?")
        moveToTile("Kids", KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        awaitGone("WHO’S WATCHING?")
        awaitFocus("Play")
        // No channel is allowed until a parent allows one
        assertNoText("On TV now")
        shot("kids-home")

        open("Live TV")
        awaitText("No Channels Yet")
        awaitText("Add Channels")

        // Settings asks for the adult's PIN
        openSettingsFromRail()
        awaitText("Enter Home's PIN")
        awaitFocus("1")
        pin("9999")
        awaitText("That PIN isn't right. Try again.")
        awaitFocus("1")
        shot("wrong-pin")
        back()
        awaitGone("Enter Home's PIN")
        awaitText("No Channels Yet")

        // So does going back to the adult profile
        openProfiles()
        moveToTile("Home", KeyEvent.KEYCODE_DPAD_LEFT)
        ok()
        awaitText("Enter Home's PIN")
        pin("1234")
        awaitGone("Enter Home's PIN")
        awaitGone("WHO’S WATCHING?")
        // Still on Live TV, now with every channel
        awaitText("18 channels")
        awaitFocus("Meridian One")
        shot("adult-again")
    }

    /** A profile's name is drawn under its tile, outside what takes focus, so the two are matched by position. */
    private fun moveToTile(name: String, code: Int) {
        repeat(4) {
            if (focusedTileIs(name)) return
            press(code)
        }
        await("the $name tile to take focus") { focusedTileIs(name) }
    }

    private fun focusedTileIs(name: String): Boolean = runCatching {
        clearCache()
        val label = Tv.device.findObject(By.pkg(TARGET).text(name)).visibleBounds
        val tile = Tv.device.findObject(By.focused(true).pkg(TARGET)).visibleBounds
        label.centerX() in tile.left..tile.right && label.top >= tile.bottom
    }.getOrDefault(false)
}
