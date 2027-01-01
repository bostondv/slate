package com.slate.tv.ui.screens

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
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
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.ServiceFeed
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.theme.SlateTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class ServicePaneFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = RepoHarness()

    private fun card(name: String) = MediaCardModel(
        itemKey = name, mediaType = MediaType.MOVIE, tmdbId = null, title = name, year = 2000,
        rating = 0f, runtime = 0, posterUrl = "", backdropUrl = "", qualityBadge = "", sourceCount = 1,
    )

    private fun shelf(id: String) = ShelfRowModel(
        id, id, MediaType.MOVIE, 0, "", ShelfCardStyle.POSTER_2_3, vodItems = List(3) { card("$id $it") },
    )

    private val feed = ServiceFeed(
        shelves = listOf(shelf("First"), shelf("Second")),
        all = listOf(card("Every one")),
    )

    private val entry = FocusRequester()
    private var entryShown = false
    private var shown by mutableStateOf(feed)
    private var nonce by mutableIntStateOf(0)

    @Before
    fun show() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val repository = object : SlateRepositoryContract by harness.repository {
            override suspend fun buildServiceFeed(mediaType: MediaType, providerBit: Long) = shown
        }
        val service = FocusRequester()
        compose.setContent {
            SlateTheme {
                Row(Modifier.height(540.dp)) {
                    // Two services; the second is the one on show
                    Column(Modifier.focusProperties { enter = { service } }.focusGroup()) {
                        Box(Modifier.size(60.dp).focusable())
                        Box(Modifier.size(60.dp).focusRequester(service).testTag("service").focusable())
                    }
                    Box(Modifier.width(660.dp)) {
                        ServicePane(
                            mediaType = MediaType.MOVIE,
                            provider = ProviderBits.MAJOR_PROVIDERS.first(),
                            repository = repository,
                            syncProgress = SyncProgress(),
                            refreshNonce = nonce,
                            serviceRequester = service,
                            onOpenDetail = {},
                            entry = entry,
                            onEntryShown = { entryShown = it },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @After
    fun tearDown() = harness.close()

    private fun node(text: String) = compose.onNode(hasText(text) and hasRequestFocusAction())

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun startOnService() {
        compose.onNodeWithTag("service").requestFocus()
        compose.waitForIdle()
    }

    @Test
    fun rightFromTheServiceStartsOnTheFirstCardAndLeftComesBack() {
        startOnService()
        press(Key.DirectionRight)
        node("First 0").assertIsFocused()
        press(Key.DirectionLeft)
        compose.onNodeWithTag("service").assertIsFocused()
    }

    @Test
    fun leftFromTheStartOfAShelfGoesToTheService() {
        node("Second 0").requestFocus()
        compose.waitForIdle()
        press(Key.DirectionRight)
        node("Second 1").assertIsFocused()
        press(Key.DirectionLeft)
        node("Second 0").assertIsFocused()
        press(Key.DirectionLeft)
        compose.onNodeWithTag("service").assertIsFocused()
    }

    @Test
    fun browseAllOpensTheGrid() {
        startOnService()
        press(Key.DirectionRight)
        repeat(2) { press(Key.DirectionDown) }
        node("Browse all 1 movie").assertIsFocused()
        press(Key.DirectionCenter)
        node("Every one").assertIsFocused()
    }

    @Test
    fun theTabsEntryIsTheFirstCard() {
        assertTrue(entryShown)
        compose.runOnIdle { entry.requestFocus() }
        compose.waitForIdle()
        node("First 0").assertIsFocused()
    }

    @Test
    fun withNoShelvesRightStartsOnBrowseAll() {
        shown = feed.copy(shelves = emptyList())
        nonce++
        compose.waitForIdle()
        startOnService()
        press(Key.DirectionRight)
        node("Browse all 1 movie").assertIsFocused()
    }
}
