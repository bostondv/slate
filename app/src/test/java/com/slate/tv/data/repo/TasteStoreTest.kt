package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.TastePicksEntity
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.RowEngine
import com.slate.tv.domain.SavedTasteShelf
import com.slate.tv.domain.TasteKind
import com.slate.tv.domain.TastePicks
import kotlinx.coroutines.CompletableDeferred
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
    private var syncHook: (suspend () -> Unit)? = null
    private val store by lazy { TasteStore(db, CoroutineScope(rebuilds), { now }, { syncHook?.invoke() }) }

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

    @Test
    fun `syncs before rebuilding when stale and skips rebuild if fresh picks arrived`() = runBlocking {
        db.vodDao().insertItems(movies)
        (1..3).forEach { db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:$it", "MOVIE", now - 1000)) }

        val stale = TastePicks(now - TastePicks.REBUILD_MS - 1, listOf(SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(1, 2, 3, 4))))
        db.tasteDao().upsert(listOf(TastePicksEntity(1, "MOVIE", 0L, stale.encode())))

        val freshFromOtherTv = TastePicks(now - 500, listOf(SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(5, 6, 7, 8))))
        var synced = false
        syncHook = {
            synced = true
            db.tasteDao().upsert(listOf(TastePicksEntity(1, "MOVIE", 0L, freshFromOtherTv.encode())))
        }

        // Load returns saved picks immediately without waiting for sync
        val loaded = load()
        assertTrue(loaded.rows.isNotEmpty())
        rebuilds.children.toList().joinAll()

        assertTrue(synced)
        assertEquals(freshFromOtherTv, TastePicks.decode(db.tasteDao().get(1, "MOVIE")!!.record))
    }

    @Test
    fun `slow or offline sync still returns saved picks immediately`() = runBlocking {
        db.vodDao().insertItems(movies)
        (1..3).forEach { db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:$it", "MOVIE", now - 1000)) }

        val stale = TastePicks(now - TastePicks.REBUILD_MS - 1, listOf(SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(1, 2, 3, 4))))
        db.tasteDao().upsert(listOf(TastePicksEntity(1, "MOVIE", 0L, stale.encode())))

        val gate = CompletableDeferred<Unit>()
        syncHook = { gate.await() }

        // Must return immediately with stale picks even while syncHook is blocked
        val loaded = load()
        assertEquals(listOf(1, 2, 3, 4), loaded.rows.single { TasteKind.PICKS.owns(it) }.vodItems.map { it.itemKey.substringAfterLast(':').toInt() })
        gate.complete(Unit)
        rebuilds.children.toList().joinAll()
    }

    @Test
    fun `missing titles fill under-four rows locally without writing back`() = runBlocking {
        db.vodDao().insertItems(movies)
        (1..3).forEach { db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:$it", "MOVIE", now - 1000)) }

        // Only 2 of these ids (1 and 2) exist in `movies`
        val syncedWithMissing = TastePicks(
            now,
            listOf(SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(101, 102, 1, 2))),
        )
        db.tasteDao().upsert(listOf(TastePicksEntity(1, "MOVIE", 0L, syncedWithMissing.encode())))

        val loaded = load()
        val picksRow = loaded.rows.first { TasteKind.PICKS.owns(it) }
        assertTrue(picksRow.vodItems.size >= RowEngine.MIN_VOD_ROW_ITEMS)
        // Stored row must remain untouched (no write-back / no sync)
        assertEquals(syncedWithMissing, TastePicks.decode(db.tasteDao().get(1, "MOVIE")!!.record))
    }

    @Test
    fun `ordinary watch save and vote activity does not rewrite fresh taste_picks`() = runBlocking {
        db.vodDao().insertItems(movies)
        (1..3).forEach { db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:$it", "MOVIE", now - 1000)) }

        load()
        val original = db.tasteDao().get(1, "MOVIE")!!

        // Simulate ordinary activity
        now += 60_000
        db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:4", "MOVIE", now))
        db.watchHistoryDao().upsert(
            WatchHistoryEntity(
                profileId = 1, itemKey = "MOVIE:tmdb:5", mediaType = "MOVIE", title = "T5", posterUrl = "", backdropUrl = "",
                positionMs = 500, durationMs = 1000, progressFraction = 0.5f, completed = false, lastWatchedAtMs = now,
            ),
        )
        db.titleVoteDao().upsert(TitleVoteEntity(1, "MOVIE:tmdb:6", "MOVIE", -1, now))

        val loaded = load()
        assertTrue(loaded.rows.isNotEmpty())
        assertEquals(original, db.tasteDao().get(1, "MOVIE")!!)
    }
}
