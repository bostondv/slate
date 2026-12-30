package com.slate.tv.ui.touch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import com.slate.tv.data.cloud.DirectQrBillingProvider
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PersonDetailModel
import com.slate.tv.domain.PersonModel
import com.slate.tv.domain.PersonRole
import com.slate.tv.domain.SearchResultsModel
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SourceOption
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.player.SlatePlayerManager
import com.slate.tv.ui.SlateViewModel
import com.slate.tv.ui.components.CardMenuController
import com.slate.tv.ui.components.LocalCardMenu
import com.slate.tv.ui.screens.SearchContentState
import com.slate.tv.ui.theme.SlateTheme
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The browsing screens on a phone and a tablet. Pictures land in build/touch-shots. All data is made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = PHONE)
class TouchBrowseScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = RepoHarness()
    private val menu = CardMenuController()
    private var view: View? = null

    private val cards = listOf("Ninth Meridian", "The Lighthouse Ledger", "Copper Season", "Paper Orchard", "Vantablue", "Harbourline")
        .map { card(it) }
    private val continueRow = ShelfRowModel(
        "continue", "Continue Watching Movies", MediaType.MOVIE, 0, "", ShelfCardStyle.CONTINUE_16_9,
        vodItems = cards.take(4).map { it.copy(progressFraction = 0.4f) },
    )
    private val channel = LiveCardModel(
        "c1", "1", 101, "Meridian One", "", "", "", "", false, "The Late Table", "", "Night Desk", "20m", 0.4f, "",
        hasGuide = true, epgChannelId = "e1",
    )
    private val liveRow = ShelfRowModel(
        "on_tv_now", "On TV Right Now", MediaType.LIVE_TV, 0, "", ShelfCardStyle.LIVE_16_9, liveItems = listOf(channel),
    )
    private val hero = HeroStageModel(
        "SERIES:hero", MediaType.SERIES, "Signal House", "", 0, "SERIES", 8.5f, 2026, "", "", "", "Watch Series", 1, "", "",
    )
    private val people = listOf(PersonModel(1, "Ada Fenwick", "", PersonRole.CAST, "Ren"))
    private val series = TitleDetailModel(
        card = card("Northbound", MediaType.SERIES, rating = 8.1f),
        overview = "A freight crew crosses a country that keeps changing the rules at every border.",
        cast = emptyList(), genres = listOf("Drama"), certification = "TV-14", isSaved = false,
        sources = listOf(SourceOption("a", "", "HD", "", "en", "HD", false, true)),
        seasons = mapOf(1 to listOf(episode(1, season = 1)), 2 to (1..7).map { episode(it, done = it < 4, progress = if (it == 4) 0.5f else 0f) }),
        relatedPlayable = cards, resumeEpisodeId = "s2e4", resumePositionMs = 23 * 60_000L, people = people,
        trailerId = "abcdefgh",
    )

    private val repository = object : SlateRepositoryContract by harness.repository {
        override suspend fun buildHomeFeed() = hero to listOf(continueRow, liveRow)
        override suspend fun buildCatalogSectionFeed(
            mediaType: MediaType,
            subTab: CatalogSubTab,
            genreId: Int?,
            providerBit: Long?,
            categoryId: String?,
        ) = (null as HeroStageModel?) to listOf(
            ShelfRowModel("g", "Genre", mediaType, 0, "", ShelfCardStyle.POSTER_2_3, vodItems = cards),
        )
        override suspend fun getVodCount(mediaType: MediaType) = cards.size
        override suspend fun getTitleDetail(itemKey: String) = series
    }

    @After
    fun tearDown() = harness.close()

    private fun env() = TouchEnv(
        SlateViewModel(repository), repository, SlatePlayerManager(RuntimeEnvironment.getApplication()), null,
        DirectQrBillingProvider(), null, null, null,
    )

    private fun show(form: FormFactor, content: @Composable () -> Unit) {
        compose.setContent {
            view = LocalView.current
            SlateTheme {
                CompositionLocalProvider(LocalFormFactor provides form, LocalCardMenu provides menu) {
                    Box(Modifier.fillMaxSize().background(SlateTheme.colors.canvas)) { content() }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun shot(name: String) {
        val file = File("build/touch-shots/$name.png").apply { parentFile?.mkdirs() }
        // Drawn by hand: captureToImage times out waiting for a frame under Robolectric
        val picture = compose.runOnIdle {
            val root = checkNotNull(view)
            Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        }
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun home(form: FormFactor, name: String) {
        val env = env()
        show(form) { TouchHomeScreen(env) }
        waitFor("Signal House")
        compose.onNodeWithText("Continue watching movies").assertExists()
        shot(name)
    }

    @Test
    fun homeOnAPhone() = home(FormFactor.PHONE, "home-phone")

    @Test
    @Config(qualifiers = TABLET)
    fun homeOnATablet() = home(FormFactor.TABLET, "home-tablet")

    @Test
    fun holdingAPosterAsksForItsMenu() {
        val env = env()
        show(FormFactor.PHONE) { TouchHomeScreen(env) }
        waitFor("Signal House")
        compose.onNodeWithContentDescription("Ninth Meridian").performTouchInput { longClick() }
        compose.waitForIdle()
        assertNotNull(menu.requested)
        assertEquals("Ninth Meridian", menu.requested?.card?.title)
    }

    private fun movies(form: FormFactor, name: String) {
        val env = env()
        show(form) { TouchCatalogScreen(env, MediaType.MOVIE) }
        compose.onNodeWithText("Genres").performClick()
        waitFor("6 movies")
        compose.onNodeWithText("Newest first").assertExists()
        shot(name)
    }

    @Test
    fun moviesOnAPhone() = movies(FormFactor.PHONE, "movies-phone")

    @Test
    @Config(qualifiers = TABLET)
    fun moviesOnATablet() = movies(FormFactor.TABLET, "movies-tablet")

    private fun detail(form: FormFactor, name: String) {
        val env = env()
        show(form) { TouchDetailScreen(env, series.card.itemKey, onBack = {}) }
        waitFor("Resume S2 E4 · 23m left")
        compose.onNodeWithText("Season 2").assertExists()
        shot(name)
    }

    @Test
    fun seriesOnAPhone() = detail(FormFactor.PHONE, "detail-phone")

    @Test
    @Config(qualifiers = TABLET)
    fun seriesOnATablet() = detail(FormFactor.TABLET, "detail-tablet")

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-xhdpi")
    fun seriesOnAPhoneOnItsSide() = detail(FormFactor.PHONE, "detail-phone-land")

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port-xhdpi", fontScale = 1.3f)
    fun seriesOnAnUprightTabletWithLargeText() = detail(FormFactor.TABLET, "detail-tablet-port-large")

    @Test
    fun aHeldEpisodeOffersItsMenu() {
        val env = env()
        show(FormFactor.PHONE) { TouchDetailScreen(env, series.card.itemKey, onBack = {}) }
        waitFor("Resume S2 E4 · 23m left")
        compose.onNode(hasText("1. Episode 1", substring = true)).performTouchInput { longClick() }
        waitFor("Mark as not watched from here")
    }

    private fun search(form: FormFactor, name: String) {
        val results = SearchResultsModel(
            "co",
            movies = cards.take(2),
            series = listOf(card("Cold Type", MediaType.SERIES)),
            liveChannels = listOf(channel),
        )
        val query = mutableStateOf("co")
        show(form) {
            androidx.compose.foundation.layout.Column {
                TouchSearchBar(query.value, { query.value = it }, {}, {}, {}, androidx.compose.ui.focus.FocusRequester())
                TouchSearchContent(SearchContentState.Results, results, emptyMap(), listOf("fox", "matchday"), {}, {}, {}, {})
            }
        }
        compose.onNodeWithText("Live TV").assertExists()
        compose.onNodeWithContentDescription("Clear").performClick()
        compose.waitForIdle()
        assertEquals("", query.value)
        shot(name)
    }

    @Test
    fun searchOnAPhone() = search(FormFactor.PHONE, "search-phone")

    @Test
    @Config(qualifiers = TABLET)
    fun searchOnATablet() = search(FormFactor.TABLET, "search-tablet")

    @Test
    fun aPersonsTitles() {
        show(FormFactor.PHONE) {
            TouchPersonPage(PersonDetailModel(1, "Ada Fenwick", "", cards, emptyList()), {}, {})
        }
        compose.onNodeWithText("6 movies").assertExists()
        shot("person-phone")
    }
}

private const val PHONE = "w412dp-h915dp-port-xhdpi"
private const val TABLET = "w1280dp-h800dp-land-xhdpi"
