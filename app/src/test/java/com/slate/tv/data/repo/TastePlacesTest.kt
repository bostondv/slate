package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.RowEngine
import com.slate.tv.ui.touch.CatalogSort
import com.slate.tv.ui.touch.sortCards
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Taste away from Discover and Home: More like this, a service's page, Search and the Recommended sort. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TastePlacesTest {
    private val h = RepoHarness()
    private val db get() = h.database
    private val repo get() = h.repository
    private val now = System.currentTimeMillis()

    /** 1..4 are one franchise, listed by the first; 5..24 share its genres; 25..40 are comedies. */
    private val movies = (1..40).map { id ->
        VodItemEntity(
            itemKey = key(id), playlistId = 1, mediaType = "MOVIE", tmdbId = id, matchConfidence = 2,
            title = "T$id", normalizedTitle = "t$id", releaseYear = 2020, releaseDate = "2020-01-01",
            latestReleaseDate = "2020-01-01", categoryId = "1", categoryName = "c", posterUrl = "", backdropUrl = "",
            voteAverage = 7.5f, voteCount = 500, popularity = (100 - id).toFloat(), runtime = 100,
            genreIdsCsv = if (id <= 24) "12,14" else "35", providerMask = ProviderBits.NETFLIX, microGenreMask = 0,
            recommendedIdsCsv = if (id == 1) "2,3,4" else "", bestSourceId = "$id", bestQualityLabel = "",
            sourceCount = 1, allSourcesAreCam = false, qualityScore = (100 - id).toFloat(), addedEpochSec = 0,
        )
    }

    private fun key(id: Int) = "MOVIE:tmdb:$id"

    private fun List<MediaCardModel>.ids() = map { it.tmdbId }

    @Before
    fun setUp() = runBlocking {
        db.playlistDao().insertOrReplace(
            PlaylistConfigEntity(id = 1, name = "p", protocol = "M3U", host = "h", username = "", password = ""),
        )
        db.vodDao().insertItems(movies)
    }

    @After
    fun tearDown() = h.close()

    private suspend fun likeComedies() =
        (25..30).forEach { db.savedItemDao().insert(SavedItemEntity(1, key(it), "MOVIE", now - 1000)) }

    private suspend fun watch(id: Int) = db.watchHistoryDao().upsert(
        WatchHistoryEntity(
            profileId = 1, itemKey = key(id), mediaType = "MOVIE", title = "T$id", posterUrl = "", backdropUrl = "",
            positionMs = 100, durationMs = 100,
            progressFraction = 1f, lastWatchedAtMs = now - 1000, completed = true,
        ),
    )

    private suspend fun related() = repo.getTitleDetail(key(1))!!.relatedPlayable

    @Test
    fun `the franchise stays first and whole, whatever was watched or liked`() = runBlocking {
        val before = related()
        assertEquals(listOf<Int?>(2, 3, 4), before.ids())
        val added = repo.moreLikeThis(key(1), before)

        likeComedies()
        listOf(2, 3, 4).forEach { watch(it) }
        val after = related()
        assertEquals(before.ids(), after.ids())
        val addedAfter = repo.moreLikeThis(key(1), after)
        assertEquals(12, addedAfter.size)
        assertTrue(addedAfter.none { it.tmdbId in 1..4 || it.tmdbId!! > 24 })
        assertEquals(added.size, addedAfter.size)
    }

    @Test
    fun `a service picks from its own titles and its other rows ignore the profile`() = runBlocking {
        db.vodDao().insertItems(listOf(movies[39].copy(itemKey = key(99), tmdbId = 99, providerMask = ProviderBits.HULU)))
        val thin = repo.buildServiceFeed(MediaType.MOVIE, ProviderBits.NETFLIX).shelves
        assertTrue(thin.none { it.id.endsWith("_picks") })

        likeComedies()
        val shelves = repo.buildServiceFeed(MediaType.MOVIE, ProviderBits.NETFLIX).shelves
        val picks = shelves.single { it.id.endsWith("_picks") }
        assertTrue(shelves.first() != picks)
        assertTrue(picks.vodItems.none { it.tmdbId == 99 })
        assertEquals(thin, shelves - picks)
    }

    @Test
    fun `search shows picks only with enough to go on`() = runBlocking {
        assertTrue(repo.searchPicks().isEmpty())
        likeComedies()
        assertEquals(listOf("Movie Picks for You"), repo.searchPicks().map { it.title })
    }

    @Test
    fun `recommended leans on taste and a folder keeps the playlist's order`() = runBlocking {
        // A grid long enough for a twentieth of it to be several places
        val own = movies.map { RowEngine.toMediaCard(it) }
        val cards = own.take(24) + (1..160).map { own[0].copy(itemKey = "other:$it") } + own.drop(24)
        assertEquals(cards, repo.recommendedOrder(cards))
        likeComedies()
        val nudged = repo.recommendedOrder(cards)
        assertTrue(nudged != cards)
        assertEquals(cards.toSet(), nudged.toSet())
        // A folder's grid doesn't ask for the nudge: Recommended is the order its titles came in
        assertEquals(cards, sortCards(cards, CatalogSort.PLAYLIST))
    }
}
