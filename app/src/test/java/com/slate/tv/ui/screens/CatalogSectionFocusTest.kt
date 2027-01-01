package com.slate.tv.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasRequestFocusAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.platform.app.InstrumentationRegistry
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.rememberedTabs
import com.slate.tv.ui.theme.SlateTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class CatalogSectionFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = RepoHarness()

    private val card = MediaCardModel(
        itemKey = "one", mediaType = MediaType.MOVIE, tmdbId = null, title = "One", year = 2000,
        rating = 0f, runtime = 0, posterUrl = "", backdropUrl = "", qualityBadge = "", sourceCount = 1,
    )

    private var history = listOf(card("a"), card("b"))
    private var nonce by mutableIntStateOf(0)

    private fun card(key: String) = card.copy(itemKey = key, title = key.uppercase())

    private val hero = HeroStageModel(
        "hero", MediaType.MOVIE, "Hero", "Netflix", 0, "MOVIE", 8f, 2026, "100m", "", "", "Play", 1, "", "",
    )

    @Before
    fun show() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        rememberedTabs.clear()
        val repository = object : SlateRepositoryContract by harness.repository {
            override suspend fun buildCatalogSectionFeed(
                mediaType: MediaType,
                subTab: CatalogSubTab,
                genreId: Int?,
                providerBit: Long?,
                categoryId: String?,
            ) = hero to listOf(
                ShelfRowModel(
                    "row", "Row", MediaType.MOVIE, 0, "", ShelfCardStyle.POSTER_2_3,
                    vodItems = if (subTab == CatalogSubTab.HISTORY) history else listOf(card),
                ),
            )
        }
        compose.setContent {
            SlateTheme {
                CatalogSectionScreen(
                    mediaType = MediaType.MOVIE,
                    repository = repository,
                    syncProgress = SyncProgress(),
                    refreshNonce = nonce,
                    onOpenDetail = {},
                    onPlayVod = {},
                    onPlayLive = {},
                )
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

    @Test
    fun `down from the Discover tab reaches Featured, and up returns to the tab`() {
        node("Discover").requestFocus()
        compose.waitForIdle()

        press(Key.DirectionDown)
        node("Play").assertIsFocused()

        press(Key.DirectionUp)
        node("Discover").assertIsFocused()
    }

    private fun openHistory() {
        node("Discover").requestFocus()
        compose.waitForIdle()
        repeat(4) { press(Key.DirectionRight) }
        press(Key.DirectionCenter)
    }

    // A poster with no picture is described by the title standing in for it
    private fun poster(title: String) = compose.onNode(hasAnyDescendant(hasText(title)) and hasRequestFocusAction(), useUnmergedTree = true)

    @Test
    fun `down from the History tab reaches the first poster, and up returns to the tab`() {
        openHistory()

        press(Key.DirectionDown)
        poster("A").assertIsFocused()

        press(Key.DirectionUp)
        node("History").assertIsFocused()
    }

    @Test
    fun `an empty History says so and leaves focus on the tab`() {
        history = emptyList()
        openHistory()

        compose.onNode(hasText("Nothing watched yet", substring = true)).assertExists()
        press(Key.DirectionDown)
        node("History").assertIsFocused()
    }

    @Test
    fun `a poster taken out of History hands focus to its neighbour`() {
        openHistory()
        press(Key.DirectionDown)

        history = listOf(card("b"))
        nonce++
        compose.waitForIdle()

        poster("B").assertIsFocused()
    }

    @Test
    fun `a poster that moves to the front of History keeps focus`() {
        history = (1..30).map { card("t$it") }
        openHistory()
        press(Key.DirectionDown)
        repeat(3) { press(Key.DirectionDown) }
        poster("T16").assertIsFocused()

        history = listOf(card("t16")) + history.filter { it.itemKey != "t16" }
        nonce++
        compose.waitForIdle()

        poster("T16").assertIsFocused()
    }
}
