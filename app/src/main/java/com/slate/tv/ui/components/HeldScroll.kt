package com.slate.tv.ui.components

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * True while a direction key is held down. Cards that fly past then show their title and don't start
 * loading a picture nobody will see; the ones on screen load as soon as the key is released.
 */
object HeldScroll {
    var active by mutableStateOf(false)
        private set

    fun onKey(event: KeyEvent) {
        active = event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0 && event.keyCode in DIRECTIONS
    }

    /** The release never arrives when the window loses focus mid-hold. */
    fun reset() {
        active = false
    }

    private val DIRECTIONS = KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
}
