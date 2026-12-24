package com.slate.tv.benchmark

import android.os.SystemClock
import android.view.KeyEvent.KEYCODE_BACK
import android.view.KeyEvent.KEYCODE_CHANNEL_DOWN
import android.view.KeyEvent.KEYCODE_CHANNEL_UP
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import android.view.KeyEvent.KEYCODE_DPAD_UP

/**
 * One user journey: [prepare] puts the app at the start (unmeasured), [run] is what gets measured.
 * Also reused by the baseline profile generator and the soak.
 */
class Journey(val prepare: () -> Unit, val run: (MutableList<Long>) -> Unit)

private val LIVE_TABS = setOf("Guide", "Favorites", "Categories", "All")

private fun openChannel() {
    Tv.freshScreen("Live TV")
    // Tabs sit above the list and the full channel list takes seconds to load: step down until a row has focus
    repeat(20) {
        val labels = Tv.focusedLabels()
        if (labels.isNotEmpty() && labels.none { it in LIVE_TABS }) return
        Tv.press(KEYCODE_DPAD_DOWN, 700)
    }
    error("no channel row took focus: ${Tv.focusedLabels()}")
}

/** Waits for the player's next rendered first frame and records the delay since [sentAt]. */
private fun awaitFirstFrame(sentAt: Long, latencies: MutableList<Long>) {
    val end = SystemClock.uptimeMillis() + 15_000
    while (SystemClock.uptimeMillis() < end) {
        val frames = Tv.status().getJSONArray("firstFrames")
        val last = if (frames.length() > 0) frames.getLong(frames.length() - 1) else 0L
        if (last > sentAt) {
            latencies.add(last - sentAt)
            return
        }
        SystemClock.sleep(150)
    }
    latencies.add(-1L) // no frame: recorded as a failure
}

val JOURNEYS: Map<String, Journey> = mapOf(
    "home_vertical" to Journey({ Tv.freshScreen("Home") }) {
        Tv.presses(KEYCODE_DPAD_DOWN, 8, 350)
        Tv.presses(KEYCODE_DPAD_UP, 8, 350)
    },
    "home_vertical_held" to Journey({ Tv.freshScreen("Home") }) {
        Tv.hold(KEYCODE_DPAD_DOWN, 3000)
        Tv.hold(KEYCODE_DPAD_UP, 3000)
    },
    "home_horizontal" to Journey({ Tv.freshScreen("Home"); Tv.press(KEYCODE_DPAD_DOWN, 800) }) {
        Tv.presses(KEYCODE_DPAD_RIGHT, 10, 300)
        Tv.presses(KEYCODE_DPAD_LEFT, 10, 300)
    },
    "home_horizontal_held" to Journey({ Tv.freshScreen("Home"); Tv.press(KEYCODE_DPAD_DOWN, 800) }) {
        Tv.hold(KEYCODE_DPAD_RIGHT, 3000)
        Tv.hold(KEYCODE_DPAD_LEFT, 3000)
    },
    "detail" to Journey({ Tv.freshScreen("Movies"); Tv.presses(KEYCODE_DPAD_DOWN, 2, 600) }) {
        repeat(3) {
            Tv.press(KEYCODE_DPAD_CENTER, 1800)
            Tv.press(KEYCODE_BACK, 1200)
            Tv.press(KEYCODE_DPAD_RIGHT, 400)
        }
    },
    "screens" to Journey({ Tv.freshScreen("Home") }) {
        for (screen in listOf("Live TV", "Movies", "Series", "Streaming", "Library", "Search", "Home")) {
            Tv.goTo(screen, 1500)
        }
    },
    "live_list" to Journey({ openChannel() }) {
        Tv.hold(KEYCODE_DPAD_DOWN, 4000)
        Tv.hold(KEYCODE_DPAD_UP, 4000)
    },
    "guide" to Journey({
        Tv.freshScreen("Live TV")
        // Focus may land on a channel row, where Left leaves for the sidebar: climb to the tabs first
        repeat(30) { if (Tv.focusedLabels().none { it in LIVE_TABS }) Tv.press(KEYCODE_DPAD_UP, 500) }
        // Then walk the tab row left until Guide is focused, open it, and step into the grid
        repeat(6) { if ("Guide" !in Tv.focusedLabels()) Tv.press(KEYCODE_DPAD_LEFT, 400) }
        check("Guide" in Tv.focusedLabels()) { "Guide tab not found: ${Tv.focusedLabels()}" }
        Tv.press(KEYCODE_DPAD_CENTER, 2500)
        Tv.press(KEYCODE_DPAD_DOWN, 800)
    }) {
        Tv.hold(KEYCODE_DPAD_DOWN, 4000)
        Tv.hold(KEYCODE_DPAD_RIGHT, 2000)
        Tv.hold(KEYCODE_DPAD_LEFT, 2000)
        Tv.hold(KEYCODE_DPAD_UP, 4000)
    },
    "player_zap" to Journey({ openChannel() }) { latencies ->
        awaitFirstFrame(Tv.press(KEYCODE_DPAD_CENTER), latencies)
        SystemClock.sleep(2000)
        for (key in listOf(KEYCODE_CHANNEL_UP, KEYCODE_CHANNEL_UP, KEYCODE_CHANNEL_UP, KEYCODE_CHANNEL_DOWN)) {
            awaitFirstFrame(Tv.press(key), latencies)
            SystemClock.sleep(2000)
        }
        // Back hides the OSD first, then leaves the player
        repeat(3) { if (Tv.device.findObject(androidx.test.uiautomator.By.text("All")) == null) Tv.press(KEYCODE_BACK, 1500) }
    },
)
