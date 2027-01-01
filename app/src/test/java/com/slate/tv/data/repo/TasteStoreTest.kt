package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.TastePicks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Built shelves are kept for a day, and a reset empties them without touching what was saved. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TasteStoreTest {
    private val h = RepoHarness()
    private val db get() = h.database
    private var now = 1_800_000_000_000L
    private val rebuilds = Job()
    private val store by lazy { TasteStore(db, CoroutineScope(rebuilds)) { now } }

    private val movies = (1..8).map { id ->
        VodItemEntity(
            itemKey = "MOVIE:tmdb:$id", playlistId = 1, mediaType = "MOVIE", tmdbId = id, matchConfidence = 2,
            title = "T$id", normalizedTitle = "t$id", releaseYear = 2020, releaseDate = "2020-01-01",
            latestReleaseDate = "2020-01-01", categoryId = "1", categoryName = "c", posterUrl = "", backdropUrl = "",
            voteAverage = 7.5f, voteCount = 500, popularity = 10f, runtime = 100, genreIdsCsv = "80",
            providerMask = 0, microGenreMask = 0, recommendedIdsCsv = "", bestSourceId = "$id",
            bestQualityLabel = "", sourceCount = 1, allSourcesAreCam = false, qualityScore = 1f, addedEpochSec = 0,
        )
    }

    @After
    fun tearDown() = h.close()

    private suspend fun load() = store.load(1, false, mapOf(MediaType.MOVIE to movies))

    private suspend fun builtAt() =
        db.tasteDao().getAll(1).firstNotNullOf { TastePicks.decode(it.record) }.builtAtMs

    @Test
    fun `shelves are rebuilt once a day and emptied by a reset`() = runBlocking {
        db.vodDao().insertItems(movies)
        (1..3).forEach { db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:$it", "MOVIE", now - 1000)) }

        assertTrue(load().rows.isNotEmpty())
        val first = builtAt()

        now += TastePicks.REBUILD_MS - 1
        load()
        rebuilds.children.toList().joinAll()
        assertEquals(first, builtAt())

        now += 1
        load()
        rebuilds.children.toList().joinAll()
        assertEquals(now, builtAt())

        now += 1
        store.reset(1)
        assertTrue(load().rows.isEmpty())
        assertEquals(3, db.savedItemDao().getAll(1).size)
    }
}
