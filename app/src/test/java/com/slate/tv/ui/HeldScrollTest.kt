package com.slate.tv.ui

import android.view.KeyEvent
import com.slate.tv.ui.components.HeldScroll
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HeldScrollTest {
    private fun send(action: Int, code: Int, repeat: Int = 0): Boolean {
        HeldScroll.onKey(KeyEvent(0L, 0L, action, code, repeat))
        return HeldScroll.active
    }

    @Test
    fun `only a held direction key pauses picture loading`() {
        assertEquals(false, send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(true, send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, 1))
        assertEquals(false, send(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(false, send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 3))

        send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, 2)
        HeldScroll.reset()
        assertEquals(false, HeldScroll.active)
    }
}
