package com.slate.tv.ui.touch

import com.slate.tv.player.PanelChoice
import com.slate.tv.player.PanelColumn
import com.slate.tv.player.PanelColumnUi
import com.slate.tv.player.PanelRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchPlayerLogicTest {

    private val locked = PlayerLock().on(LockEvent.LOCK)

    @Test
    fun lockingShowsThePadlockThenHidesItAndATapBringsItBack() {
        assertTrue(locked.locked && locked.hint)
        val hidden = locked.on(LockEvent.HINT_TIMEOUT)
        assertTrue(hidden.locked)
        assertFalse(hidden.hint)
        val tapped = hidden.on(LockEvent.TAP)
        assertTrue(tapped.locked && tapped.hint)
        // Another tap starts the padlock's time over
        assertTrue(tapped.on(LockEvent.TAP).hintNonce > tapped.hintNonce)
    }

    @Test
    fun backDoesNotUnlockItShowsThePadlock() {
        val after = locked.on(LockEvent.HINT_TIMEOUT).on(LockEvent.BACK)
        assertTrue(after.locked && after.hint)
    }

    @Test
    fun onlyAFullHoldOrSomethingThatNeedsAnAnswerUnlocks() {
        assertFalse(locked.on(LockEvent.HOLD_COMPLETE).locked)
        assertFalse(locked.on(LockEvent.NEEDS_ANSWER).locked)
    }

    @Test
    fun anUnlockedPlayerIgnoresLockEvents() {
        LockEvent.entries.filter { it != LockEvent.LOCK }.forEach {
            assertEquals(PlayerLock(), PlayerLock().on(it))
        }
    }

    @Test
    fun holdingFillsOverOneAndAHalfSeconds() {
        assertEquals(0f, holdFraction(0L), 0f)
        assertEquals(0.5f, holdFraction(750L), 0.001f)
        assertEquals(1f, holdFraction(1_500L), 0f)
        assertEquals(1f, holdFraction(9_000L), 0f)
    }

    @Test
    fun doubleTapSkipsByTheSideOfThePictureAndOnlyWhereThereIsSomethingToSkip() {
        assertEquals(-10_000L, doubleTapSkipMs(x = 100f, width = 1000f, seekable = true))
        assertEquals(10_000L, doubleTapSkipMs(x = 900f, width = 1000f, seekable = true))
        assertNull(doubleTapSkipMs(x = 500f, width = 1000f, seekable = true))
        assertNull(doubleTapSkipMs(x = 100f, width = 1000f, seekable = false))
        assertNull(doubleTapSkipMs(x = 0f, width = 0f, seekable = true))
    }

    @Test
    fun scrubbingStaysInsideTheBar() {
        assertEquals(0.25f, scrubFraction(x = 100f, width = 400f), 0.001f)
        assertEquals(0f, scrubFraction(x = -20f, width = 400f), 0f)
        assertEquals(1f, scrubFraction(x = 900f, width = 400f), 0f)
        assertEquals(0f, scrubFraction(x = 10f, width = 0f), 0f)
        assertEquals(30_000L, scrubPositionMs(0.5f, 60_000L))
        assertEquals(0L, scrubPositionMs(0.5f, 0L))
    }

    @Test
    fun pictureInPictureIsForSomethingActuallyPlaying() {
        assertTrue(pipAllowed(supported = true, playing = true, error = null, asking = false))
        assertFalse(pipAllowed(supported = false, playing = true, error = null, asking = false))
        assertFalse(pipAllowed(supported = true, playing = false, error = null, asking = false))
        assertFalse(pipAllowed(supported = true, playing = true, error = "No", asking = false))
        assertFalse(pipAllowed(supported = true, playing = true, error = null, asking = true))
    }

    @Test
    fun bufferingCountsAsPlayingUntilPaused() {
        assertTrue(isUnderWay(isPlaying = true, isBuffering = false, isPaused = false))
        assertTrue(isUnderWay(isPlaying = false, isBuffering = true, isPaused = false))
        assertFalse(isUnderWay(isPlaying = false, isBuffering = true, isPaused = true))
        assertFalse(isUnderWay(isPlaying = false, isBuffering = false, isPaused = false))
    }

    @Test
    fun thePictureInPictureShapeFollowsTheVideoWithinWhatAndroidAllows() {
        assertEquals(16 to 9, pipAspect(0f))
        assertEquals(13333 to 10000, pipAspect(1.3333f))
        assertEquals(23900 to 10000, pipAspect(3.5f))
        assertEquals(4185 to 10000, pipAspect(0.1f))
    }

    @Test
    fun closingPictureInPictureClosesThePlayerButOpeningItUpDoesNot() {
        assertTrue(pipWasClosed(inPip = false, started = false))
        assertFalse(pipWasClosed(inPip = false, started = true))
        assertFalse(pipWasClosed(inPip = true, started = true))
    }

    @Test
    fun aPhoneIsFullScreenOnItsSideAndATabletWhenAskedOrForAFilm() {
        assertTrue(isFullScreen(turnsWithDevice = true, landscape = true, chosen = null, live = true))
        assertFalse(isFullScreen(turnsWithDevice = true, landscape = false, chosen = null, live = false))
        assertFalse(isFullScreen(turnsWithDevice = false, landscape = true, chosen = null, live = true))
        assertTrue(isFullScreen(turnsWithDevice = false, landscape = true, chosen = null, live = false))
        assertTrue(isFullScreen(turnsWithDevice = false, landscape = false, chosen = true, live = true))
        assertFalse(isFullScreen(turnsWithDevice = false, landscape = true, chosen = false, live = false))
    }

    private fun column(column: PanelColumn, title: String, vararg rows: PanelRow) =
        PanelColumnUi(column, title, rows.toList())

    private fun row(label: String, selected: Boolean, detail: String = "") =
        PanelRow(label, detail, selected, PanelChoice.SubtitlesOff)

    private val columns = listOf(
        column(PanelColumn.SUBTITLES, "Subtitles", row("Off", false), row("English", true)),
        column(PanelColumn.SUBTITLE_SIZE, "Size", row("Medium", true)),
        column(PanelColumn.SUBTITLE_TIMING, "Timing", row("In sync", false), row("Later", true, "now +0.5s")),
        column(PanelColumn.AUDIO, "Audio", row("English", true)),
        column(PanelColumn.SOURCE, "Source", row("Source 1", true)),
        column(PanelColumn.SPEED, "Speed", row("Normal", true)),
    )

    @Test
    fun theSubtitleListShowsLanguagesWithItsOtherChoicesUnderThem() {
        val view = touchPanel(columns, TouchPanel.SUBTITLES, drilled = null)
        assertEquals("Subtitles", view.title)
        assertEquals(listOf("Off", "English"), view.rows.map { it.label })
        assertEquals(listOf("Size" to "Medium", "Timing" to "+0.5s"), view.links.map { it.title to it.value })
        assertFalse(view.canGoBack)
    }

    @Test
    fun settingsAreAListOfWhatCanBeChangedAndEachOpensItsOwnChoices() {
        val top = touchPanel(columns, TouchPanel.SETTINGS, drilled = null)
        assertEquals("Settings", top.title)
        assertTrue(top.rows.isEmpty())
        assertEquals(listOf("Source", "Speed"), top.links.map { it.title })

        val speed = touchPanel(columns, TouchPanel.SETTINGS, drilled = PanelColumn.SPEED)
        assertEquals("Speed", speed.title)
        assertEquals(listOf("Normal"), speed.rows.map { it.label })
        assertTrue(speed.canGoBack)
        assertTrue(speed.links.isEmpty())
    }

    @Test
    fun aChoiceThatIsNoLongerOfferedFallsBackToTheTopOfItsList() {
        val view = touchPanel(columns, TouchPanel.SETTINGS, drilled = PanelColumn.PICTURE_SIZE)
        assertEquals("Settings", view.title)
        assertFalse(view.canGoBack)
    }

    @Test
    fun `a drag seeks sideways and sets brightness or volume by half`() {
        assertEquals(Swipe.SEEK, swipeFor(20f, 5f, 100f, 1000f, seekable = true))
        assertEquals(null, swipeFor(20f, 5f, 100f, 1000f, seekable = false))
        assertEquals(Swipe.BRIGHTNESS, swipeFor(5f, -20f, 100f, 1000f, seekable = false))
        assertEquals(Swipe.VOLUME, swipeFor(5f, 20f, 900f, 1000f, seekable = true))
    }

    @Test
    fun `a sideways drag stays inside the video`() {
        assertEquals(90_000L, swipeSeekTargetMs(30_000L, 500f, 1000f, 600_000L))
        assertEquals(0L, swipeSeekTargetMs(30_000L, -1000f, 1000f, 600_000L))
        assertEquals(40_000L, swipeSeekTargetMs(30_000L, 1000f, 1000f, 40_000L))
    }

    @Test
    fun `dragging up raises a level and stops at the ends`() {
        assertEquals(0.75f, swipeLevel(0.5f, -100f, 500f), 0.001f)
        assertEquals(1f, swipeLevel(0.5f, -1000f, 500f), 0.001f)
        assertEquals(0f, swipeLevel(0.5f, 1000f, 500f), 0.001f)
    }
}
