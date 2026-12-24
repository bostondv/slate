package com.slate.tv.benchmark

import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import org.json.JSONObject

/** The app under test. Nothing here may ever target `com.slate.tv`. */
const val TARGET = "com.slate.tv.perf"
private const val HOOK = "am broadcast -n $TARGET/com.slate.tv.perf.PerfHookReceiver"

/** Rail order, top to bottom. "profile" stands for the avatar between Library and Settings. */
private val RAIL = listOf("Search", "Home", "Live TV", "Movies", "Series", "Streaming", "Library", "profile", "Settings")

/** Drives the app like a remote. Every key press first checks our app is still in front. */
object Tv {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation).also {
        // Screens with progress animations never go idle; don't stall each lookup for the default 10 s
        Configurator.getInstance().waitForIdleTimeout = 300
    }

    /** Dismisses the screensaver; harmless when already awake. */
    fun wake() {
        device.executeShellCommand("input keyevent KEYCODE_WAKEUP")
        SystemClock.sleep(1500)
    }

    private fun requireForeground() {
        var current = device.currentPackageName
        repeat(10) {
            if (current == TARGET) return
            SystemClock.sleep(200)
            current = device.currentPackageName
        }
        // Someone may have picked up the remote; never type into another app.
        check(false) { "foreground is $current, not $TARGET; aborting" }
    }

    private fun inject(down: Long, action: Int, code: Int, repeat: Int) {
        val event = KeyEvent(
            down, SystemClock.uptimeMillis(), action, code, repeat, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
            KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_DPAD,
        )
        instrumentation.uiAutomation.injectInputEvent(event, false)
    }

    /** One press; returns the uptime it was sent. */
    fun press(code: Int, settleMs: Long = 0): Long {
        requireForeground()
        val down = SystemClock.uptimeMillis()
        inject(down, KeyEvent.ACTION_DOWN, code, 0)
        inject(down, KeyEvent.ACTION_UP, code, 0)
        SystemClock.sleep(settleMs)
        return down
    }

    fun presses(code: Int, times: Int, gapMs: Long) = repeat(times) { press(code, gapMs) }

    /** A held key with the repeat stream a real remote produces (400 ms delay, then every 50 ms). */
    fun hold(code: Int, durationMs: Long, settleMs: Long = 500) {
        requireForeground()
        val down = SystemClock.uptimeMillis()
        inject(down, KeyEvent.ACTION_DOWN, code, 0)
        SystemClock.sleep(400)
        var repeat = 1
        while (SystemClock.uptimeMillis() - down < durationMs) {
            inject(down, KeyEvent.ACTION_DOWN, code, repeat++)
            SystemClock.sleep(50)
        }
        inject(down, KeyEvent.ACTION_UP, code, 0)
        SystemClock.sleep(settleMs)
    }

    private fun labels(node: UiObject2): List<String> =
        listOfNotNull(node.text, node.contentDescription) + node.children.flatMap { labels(it) }

    private fun focused(): UiObject2? {
        // The accessibility cache can answer with where focus was one press ago
        if (Build.VERSION.SDK_INT >= 34) InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        return device.findObject(By.focused(true).pkg(TARGET))
    }

    fun focusedLabels(): List<String> = runCatching { focused()?.let { labels(it) } }.getOrNull().orEmpty()

    /** Presses one direction until [label] has focus. Waits for focus to be seen to move, since reports can lag. */
    fun moveTo(label: String, code: Int, atMost: Int) = repeat(atMost) {
        val before = focusedLabels()
        if (label in before) return@repeat
        press(code, 300)
        val end = SystemClock.uptimeMillis() + 2000
        while (focusedLabels().let { it == before || it.isEmpty() } && SystemClock.uptimeMillis() < end) SystemClock.sleep(100)
    }

    private fun railIndex(): Int? {
        val node = focused() ?: return null
        val inRail = runCatching { node.visibleBounds.left < device.displayWidth * 0.015 }.getOrDefault(false)
        if (!inRail) return null
        val names = labels(node)
        // The avatar is labelled with the profile's name, which may itself be "Home"
        if ("Switch Profile" in names) return RAIL.indexOf("profile")
        val index = RAIL.indexOfFirst { it in names }
        return if (index >= 0) index else RAIL.indexOf("profile")
    }

    private fun railIndexWithin(timeoutMs: Long): Int? {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            railIndex()?.let { return it }
            if (SystemClock.uptimeMillis() > end) return null
            SystemClock.sleep(150)
        }
    }

    private fun openRail(): Int {
        repeat(6) { attempt ->
            // Wait longer after a Back: a second one sent on a stale focus report would exit the app
            railIndexWithin(if (attempt == 0) 500 else 3000)?.let { return it }
            // Back from content (or Detail) walks towards the rail; it is never pressed once there,
            // because Back on Home's rail exits the app.
            press(KeyEvent.KEYCODE_BACK, 900)
        }
        error("could not focus the sidebar")
    }

    /** Selects a sidebar destination and waits for focus to land in its content. */
    fun goTo(destination: String, settleMs: Long = 1500) {
        var at = openRail()
        val want = RAIL.indexOf(destination)
        repeat(12) {
            if (at == want) return@repeat
            press(if (want > at) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP, 300)
            // Accessibility can lag a busy main thread: wait for focus to be seen to move before
            // pressing again, and re-open the rail if it really left
            val end = SystemClock.uptimeMillis() + 2000
            var now = railIndex()
            while ((now == null || now == at) && SystemClock.uptimeMillis() < end) {
                SystemClock.sleep(150)
                now = railIndex()
            }
            at = now ?: openRail()
        }
        check(at == want) { "could not reach $destination: rail index $at, focus ${focusedLabels()}" }
        press(KeyEvent.KEYCODE_DPAD_CENTER, 400)
        // An empty Library has nothing to focus, so focus stays on the sidebar there
        if (destination != "Library") awaitContentFocus()
        SystemClock.sleep(settleMs)
    }

    /** Screens take seconds to load on the Streamer and keep focus on the sidebar until then. */
    private fun awaitContentFocus(timeoutMs: Long = 30_000) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (runCatching { focused() != null && railIndex() == null }.getOrDefault(false)) return
            SystemClock.sleep(200)
        }
        error("content never took focus")
    }

    /** A freshly composed screen: leave it and come back, so scroll and focus start at the top. */
    fun freshScreen(destination: String) {
        // Not through Library: with nothing saved it has nothing to focus
        goTo(if (destination == "Series") "Movies" else "Series", 800)
        goTo(destination)
    }

    fun hook(args: String): JSONObject {
        val output = device.executeShellCommand("$HOOK $args")
        val json = output.substringAfter("data=\"", "").substringBeforeLast("\"")
        check(json.isNotEmpty()) { "perf hook did not answer: $output" }
        return JSONObject(json)
    }

    fun status(): JSONObject = hook("--es cmd status")

    fun waitForSyncIdle(timeoutMs: Long = 480_000) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        SystemClock.sleep(1500)
        while (status().getBoolean("syncing")) {
            check(SystemClock.uptimeMillis() < end) { "sync did not finish" }
            SystemClock.sleep(3000)
        }
    }

    fun startSyncIfIdle() {
        if (!status().getBoolean("syncing")) {
            hook("--es cmd sync")
            SystemClock.sleep(2000)
        }
    }
}
