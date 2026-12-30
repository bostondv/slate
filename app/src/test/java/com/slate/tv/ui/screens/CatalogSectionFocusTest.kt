package com.slate.tv.ui.screens

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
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

    private val hero = HeroStageModel(
        "hero", MediaType.MOVIE, "Hero", "Netflix", 0, "MOVIE", 8f, 2026, "100m", "", "", "Play", 1, "", "",
    )

    @Before
    fun show() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val repository = object : SlateRepositoryContract by harness.repository {
            override suspend fun buildCatalogSectionFeed(
                mediaType: MediaType,
                subTab: CatalogSubTab,
                genreId: Int?,
                providerBit: Long?,
                categoryId: String?,
            ) = hero to listOf(
                ShelfRowModel(
                    "row", "Row", MediaType.MOVIE, 0, "", ShelfCardStyle.POSTER_2_3, vodItems = listOf(card),
                ),
            )
        }
        compose.setContent {
            SlateTheme {
                CatalogSectionScreen(
                    mediaType = MediaType.MOVIE,
                    repository = repository,
                    syncProgress = SyncProgress(),
                    refreshNonce = 0,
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
}
