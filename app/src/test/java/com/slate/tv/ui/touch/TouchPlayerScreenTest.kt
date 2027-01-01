package com.slate.tv.ui.touch

import android.media.AudioManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import com.slate.tv.data.repo.KidsLiveFixture
import com.slate.tv.domain.ChannelListRef
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SourceOption
import com.slate.tv.player.SlatePlayerManager
import com.slate.tv.ui.PlayerActions
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A film on a phone held sideways, its stream address never resolving so nothing connects. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w915dp-h412dp-land-xhdpi")
class TouchPlayerScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val fx = KidsLiveFixture()
    private var exits = 0
    private var shown by mutableStateOf(true)
    private val manager by lazy { SlatePlayerManager(fx.context, resolveStreamUrl = { awaitCancellation() }) }

    private val request = PlaybackRequest(
        itemKey = "movie:1",
        title = "A film",
        subtitle = "2026",
        mediaType = MediaType.MOVIE,
        sources = listOf(SourceOption("1", "http://127.0.0.1/a.mp4", "Source 1", "A film", "", "", false, true)),
    )

    private val actions = PlayerActions(
        onExit = { exits++ },
        onSaveProgress = { _, _ -> },
        onPlayNextEpisode = {},
        onZapChannel = {},
        channelList = ChannelListRef(LiveSubTab.ALL, null),
        onChannelList = { _, _ -> },
        onLiveWatchObserved = { _, _ -> },
        onLiveChannelDead = {},
        onPlayLive = {},
        onPlayRequest = {},
        onFavoriteChanged = {},
        onWatchFromBeginningVod = {},
        isRecordingChannel = false,
        recordLocked = false,
        onToggleRecord = null,
        isKidsProfile = false,
    )

    @After
    fun tearDown() {
        manager.stopAndRelease()
        fx.close()
    }

    private fun show() {
        compose.setContent { SlateTheme { if (shown) TouchPlayer(manager, fx.repository, request, actions) } }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun `back leaves the player`() {
        show()
        back()
        assertEquals(1, exits)
    }

    @Test
    fun `locked, back and taps do nothing until the padlock is held`() {
        show()
        compose.onNodeWithContentDescription("Lock screen").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()

        back()
        compose.onRoot().performTouchInput { click(topLeft + androidx.compose.ui.geometry.Offset(40f, 40f)) }
        assertEquals(0, exits)

        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Screen locked").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithContentDescription("Screen locked").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithContentDescription("Lock screen").assertDoesNotExist()

        compose.onNodeWithContentDescription("Screen locked").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_800)
        compose.onNodeWithContentDescription("Lock screen").assertExists()
    }

    @Test
    fun `a screen reader unlocks with the padlock's own action`() {
        show()
        compose.onNodeWithContentDescription("Lock screen").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Screen locked").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Lock screen").assertExists()
    }

    @Test
    fun `dragging up on the left brightens this window, and leaving puts it back`() {
        show()
        val window = compose.activity.window
        val before = window.attributes.screenBrightness
        compose.onRoot().performTouchInput {
            swipe(Offset(width * 0.25f, height * 0.7f), Offset(width * 0.25f, height * 0.2f))
        }
        compose.waitForIdle()
        assertTrue(window.attributes.screenBrightness > 0.5f)
        compose.runOnUiThread { shown = false }
        compose.waitForIdle()
        assertEquals(before, window.attributes.screenBrightness)
    }

    @Test
    fun `dragging on the right sets the media volume, unless the screen is locked`() {
        val audio = compose.activity.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        show()
        fun dragUp() {
            compose.onRoot().performTouchInput {
                swipe(Offset(width * 0.8f, height * 0.7f), Offset(width * 0.8f, height * 0.2f))
            }
            compose.waitForIdle()
        }
        compose.onNodeWithContentDescription("Lock screen").performClick()
        compose.waitForIdle()
        dragUp()
        assertEquals(5, audio.getStreamVolume(AudioManager.STREAM_MUSIC))

        compose.onNodeWithContentDescription("Screen locked").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        dragUp()
        assertTrue(audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 5)
    }
}
