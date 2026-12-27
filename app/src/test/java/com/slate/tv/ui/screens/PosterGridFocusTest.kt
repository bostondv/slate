package com.slate.tv.ui.screens

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasRequestFocusAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.ui.theme.SlateTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Five across, twelve titles: rows of 0-4, 5-9 and 10-11, with a stand-in for what is left of the grid. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class PosterGridFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private val cards = List(12) {
        MediaCardModel(
            itemKey = "item$it", mediaType = MediaType.MOVIE, tmdbId = null, title = "Title $it", year = 2000,
            rating = 0f, runtime = 0, posterUrl = "", backdropUrl = "", qualityBadge = "", sourceCount = 1,
        )
    }

    @Before
    fun show() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.setContent {
            SlateTheme {
                Row(Modifier.height(540.dp)) {
                    Box(Modifier.size(60.dp).testTag("rail").focusable())
                    PosterGrid(cards = cards, gridKey = "test", onOpenDetail = {}, modifier = Modifier.width(800.dp))
                }
            }
        }
    }

    private fun poster(index: Int) = compose.onNode(hasText("Title $index") and hasRequestFocusAction())

    private fun focus(index: Int) {
        poster(index).requestFocus()
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun rightAtARowEndGoesToTheNextRow() {
        focus(4)
        press(Key.DirectionRight)
        poster(5).assertIsFocused()
    }

    @Test
    fun leftAtARowStartGoesToTheRowAbove() {
        focus(5)
        press(Key.DirectionLeft)
        poster(4).assertIsFocused()
    }

    @Test
    fun leftReachesARowThatScrolledAway() {
        focus(0)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        poster(10).assertIsFocused()
        press(Key.DirectionLeft)
        poster(9).assertIsFocused()
        press(Key.DirectionRight)
        poster(10).assertIsFocused()
    }

    @Test
    fun leftOnTheFirstPosterLeavesTheGrid() {
        focus(0)
        press(Key.DirectionLeft)
        compose.onNodeWithTag("rail").assertIsFocused()
    }

    @Test
    fun rightOnTheLastPosterStaysPut() {
        focus(11)
        press(Key.DirectionRight)
        poster(11).assertIsFocused()
    }
}
