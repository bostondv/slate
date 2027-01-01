package com.slate.tv.e2e

import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import com.slate.tv.benchmark.TARGET
import com.slate.tv.benchmark.Tv
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.util.regex.Pattern

/**
 * Base of the end-to-end flows: remote keys in, focus and text out. Run through tools/e2e/run.py.
 * Every flow clears com.slate.tv.perf first, so it refuses to run anywhere but an emulator.
 */
abstract class E2eTest {
    private val arguments = InstrumentationRegistry.getArguments()

    /** The mock provider on the Mac, as the emulator sees it. */
    protected val mockUrl: String get() = requireNotNull(arguments.getString("mockUrl")) { "run through tools/e2e/run.py" }

    @get:Rule
    val onFailure = object : TestWatcher() {
        override fun failed(e: Throwable?, description: Description) {
            shot("FAILED-${description.methodName}")
        }
    }

    @Before
    fun emulatorOnly() {
        check(Build.HARDWARE in listOf("ranchu", "goldfish")) { "end-to-end flows only run on an emulator, not ${Build.MODEL}" }
        Tv.wake()
    }

    // --- app state ---

    protected fun clearApp() {
        Tv.device.executeShellCommand("pm clear $TARGET")
    }

    protected fun launch() {
        Tv.device.executeShellCommand("am force-stop $TARGET")
        Tv.device.executeShellCommand("am start -W -n $TARGET/com.slate.tv.MainActivity")
    }

    /** A clean app with the mock's demo playlist loaded, open on Home with Play focused. */
    protected fun freshHome() {
        clearApp()
        Tv.hook("--es cmd setup --es mock $mockUrl --ez demo true")
        await("first sync") {
            val status = Tv.status()
            check(status.isNull("error")) { "sync failed: ${status.get("error")}" }
            !status.getBoolean("syncing") && status.getLong("lastSyncMs") > 0
        }
        launch()
        awaitFocus("Play")
    }

    // --- remote ---

    protected fun press(code: Int, times: Int = 1) = repeat(times) { Tv.press(code, 500) }

    protected fun up(times: Int = 1) = press(KeyEvent.KEYCODE_DPAD_UP, times)
    protected fun down(times: Int = 1) = press(KeyEvent.KEYCODE_DPAD_DOWN, times)
    protected fun left(times: Int = 1) = press(KeyEvent.KEYCODE_DPAD_LEFT, times)
    protected fun right(times: Int = 1) = press(KeyEvent.KEYCODE_DPAD_RIGHT, times)
    protected fun ok() = press(KeyEvent.KEYCODE_DPAD_CENTER)
    protected fun back() = press(KeyEvent.KEYCODE_BACK)

    /** Presses one direction until a label of the focused element matches. */
    protected fun moveTo(label: String, code: Int, atMost: Int = 30) {
        Tv.moveTo(label, code, atMost)
        awaitFocus(label)
    }

    private fun railFocused(): Boolean {
        clearCache()
        val node = Tv.device.findObject(By.focused(true).pkg(TARGET)) ?: return false
        return runCatching { node.visibleBounds.left < Tv.device.displayWidth * 0.015 }.getOrDefault(false)
    }

    /** Back from content to the sidebar. Never presses Back while there, which would leave the app. */
    protected fun openRail() {
        repeat(6) {
            if (waitFor(2_000) { railFocused() }) return
            back()
        }
        fail("could not focus the sidebar")
    }

    /** Sidebar destinations. Walks from the top, so a profile named like a destination cannot be mistaken for it. */
    protected fun open(destination: String) {
        openRail()
        up(10)
        moveTo(destination, KeyEvent.KEYCODE_DPAD_DOWN, 8)
        ok()
        await("$destination content to take focus") { focus().isNotEmpty() && !railFocused() }
    }

    /** The avatar is the sidebar item above Settings, which is last. */
    protected fun openProfiles() {
        openRail()
        down(10)
        up()
        ok()
        awaitText("WHO’S WATCHING?")
    }

    protected fun openSettingsFromRail() {
        openRail()
        down(10)
        awaitFocus("Settings")
        ok()
    }

    protected fun pin(digits: String) = digits.forEach { press(KeyEvent.KEYCODE_0 + (it - '0')) }

    // --- assertions ---

    protected fun focus(): List<String> = Tv.focusedLabels()

    protected fun awaitFocus(label: String) {
        if (!waitFor { label in focus() }) fail("focus is on ${focus()}, expected \"$label\"")
    }

    protected fun awaitFocusStartingWith(prefix: String) {
        if (!waitFor { focus().any { it.startsWith(prefix) } }) fail("focus is on ${focus()}, expected \"$prefix…\"")
    }

    protected fun clearCache() {
        if (Build.VERSION.SDK_INT >= 34) InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
    }

    /** Text on screen, or the label of an icon or picture. */
    protected fun shows(text: String): Boolean {
        clearCache()
        return Tv.device.hasObject(By.pkg(TARGET).text(text)) || Tv.device.hasObject(By.pkg(TARGET).desc(text))
    }

    protected fun shows(pattern: Pattern): Boolean {
        clearCache()
        return Tv.device.hasObject(By.pkg(TARGET).text(pattern))
    }

    protected fun awaitText(text: String) {
        if (!waitFor { shows(text) }) fail("\"$text\" is not on screen")
    }

    protected fun awaitGone(text: String) {
        if (!waitFor { !shows(text) }) fail("\"$text\" is still on screen")
    }

    protected fun assertNoText(text: String) {
        if (shows(text)) fail("\"$text\" should not be on screen")
    }

    protected fun fail(message: String): Nothing = throw AssertionError("$message (focus: ${focus()})")

    protected fun await(what: String, timeoutMs: Long = 60_000, condition: () -> Boolean) {
        if (!waitFor(timeoutMs, condition)) fail("timed out waiting for $what")
    }

    private fun waitFor(timeoutMs: Long = 15_000, condition: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            if (condition()) return true
            if (SystemClock.uptimeMillis() > end) return false
            SystemClock.sleep(200)
        }
    }

    // --- playback and screenshots ---

    private fun firstFrames(): Int = Tv.status().getJSONArray("firstFrames").length()

    /** Runs [start] and waits for the player to draw a picture. */
    protected fun awaitPlayback(start: () -> Unit) {
        val before = firstFrames()
        start()
        await("video to start") { firstFrames() > before }
    }

    /** Back closes the player's controls first, then the player. */
    protected fun leavePlayer(backOn: () -> Boolean) {
        repeat(4) {
            if (waitFor(3_000, backOn)) return
            back()
        }
        fail("did not leave the player")
    }

    /** Saved for a person to look at; nothing is compared against it. */
    protected fun shot(name: String) {
        val folder = arguments.getString("additionalTestOutputDir") ?: return
        Tv.device.takeScreenshot(File(folder, "${javaClass.simpleName}-$name.png"))
    }
}
