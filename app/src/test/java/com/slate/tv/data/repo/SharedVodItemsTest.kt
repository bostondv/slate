package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.VodSourceEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SharedVodItemsTest {
    private val h = RepoHarness()
    private val repo get() = h.repository
    private val db get() = h.database
    private val vodDao get() = db.vodDao()

    @Before
    fun setUp() = runBlocking {
        h.seedCatalogue()
        h.provider.account("a").apply {
            movies = listOf(
                Triple("10", "The Matrix (1999)", "1"),
                Triple("11", "Only In A", "1"),
            )
        }
        h.provider.account("b").apply {
            movies = listOf(
                Triple("20", "The Matrix (1999)", "1"),
                Triple("21", "Only In B", "1"),
            )
        }
        Unit
    }

    @After
    fun tearDown() = h.close()

    @Test
    fun `deleteItemsForPlaylist keeps shared items that still have sources and deletes orphans`() = runBlocking {
        val a = h.addXtream("a")
        val b = h.addXtream("b")
        val sharedKey = "MOVIE:tmdb:603"
        val orphanMatchedKey = "MOVIE:tmdb:999"
        val orphanRawKey = "MOVIE:raw:${a.id}:11"

        vodDao.insertItems(
            listOf(
                sampleItem(sharedKey, a.id, "MOVIE", "The Matrix", "${a.id}:MOVIE:10", sourceCount = 2),
                sampleItem(orphanMatchedKey, a.id, "MOVIE", "Only In A", "${a.id}:MOVIE:12", sourceCount = 1),
                sampleItem(orphanRawKey, a.id, "MOVIE", "Raw Only In A", "${a.id}:MOVIE:11", sourceCount = 1, tmdbId = null),
            ),
        )
        vodDao.insertSources(
            listOf(
                sampleSource("${a.id}:MOVIE:10", sharedKey, a.id, "10", sourceRank = 0),
                sampleSource("${b.id}:MOVIE:20", sharedKey, b.id, "20", sourceRank = 1),
                sampleSource("${a.id}:MOVIE:12", orphanMatchedKey, a.id, "12", sourceRank = 0),
                sampleSource("${a.id}:MOVIE:11", orphanRawKey, a.id, "11", sourceRank = 0),
            ),
        )

        vodDao.deleteSourcesForPlaylist(a.id)
        vodDao.deleteItemsForPlaylist(a.id)

        assertNotNull(vodDao.getItem(sharedKey))
        assertEquals(listOf(b.id), vodDao.getSourcesForItem(sharedKey).map { it.playlistId })
        assertNull(vodDao.getItem(orphanMatchedKey))
        assertNull(vodDao.getItem(orphanRawKey))
    }

    @Test
    fun `deleteItemsForPlaylistAndType keeps shared items and leaves other media types intact`() = runBlocking {
        val a = h.addXtream("a")
        val b = h.addXtream("b")
        val sharedMovieKey = "MOVIE:tmdb:603"
        val orphanMovieKey = "MOVIE:tmdb:999"
        val seriesInAKey = "SERIES:tmdb:1399"

        vodDao.insertItems(
            listOf(
                sampleItem(sharedMovieKey, a.id, "MOVIE", "The Matrix", "${a.id}:MOVIE:10", sourceCount = 2),
                sampleItem(orphanMovieKey, a.id, "MOVIE", "Only In A", "${a.id}:MOVIE:12", sourceCount = 1),
                sampleItem(seriesInAKey, a.id, "SERIES", "Show In A", "${a.id}:SERIES:30", sourceCount = 1),
            ),
        )
        vodDao.insertSources(
            listOf(
                sampleSource("${a.id}:MOVIE:10", sharedMovieKey, a.id, "10", sourceRank = 0),
                sampleSource("${b.id}:MOVIE:20", sharedMovieKey, b.id, "20", sourceRank = 1),
                sampleSource("${a.id}:MOVIE:12", orphanMovieKey, a.id, "12", sourceRank = 0),
                sampleSource("${a.id}:SERIES:30", seriesInAKey, a.id, "30", sourceRank = 0),
            ),
        )

        vodDao.deleteSourcesForPlaylistAndType(a.id, "MOVIE")
        vodDao.deleteItemsForPlaylistAndType(a.id, "MOVIE")

        assertNotNull(vodDao.getItem(sharedMovieKey))
        assertNull(vodDao.getItem(orphanMovieKey))
        assertNotNull(vodDao.getItem(seriesInAKey))
    }

    @Test
    fun `deleting owner playlist updates surviving shared item metadata to remaining provider`() = runBlocking {
        val a = h.addXtream("a")
        val b = h.addXtream("b")
        val sharedKey = "MOVIE:tmdb:603"
        val orphanKey = "MOVIE:raw:${a.id}:11"

        vodDao.insertItems(
            listOf(
                sampleItem(
                    sharedKey,
                    a.id,
                    "MOVIE",
                    "The Matrix",
                    "${a.id}:MOVIE:10",
                    bestQualityLabel = "4K",
                    sourceCount = 2,
                    allSourcesAreCam = false,
                ),
                sampleItem(orphanKey, a.id, "MOVIE", "Only In A", "${a.id}:MOVIE:11", sourceCount = 1, tmdbId = null),
            ),
        )
        vodDao.insertSources(
            listOf(
                sampleSource("${a.id}:MOVIE:10", sharedKey, a.id, "10", qualityLabel = "4K", isCam = false, sourceRank = 0),
                sampleSource("${b.id}:MOVIE:20", sharedKey, b.id, "20", qualityLabel = "1080p", isCam = true, sourceRank = 1),
                sampleSource("${a.id}:MOVIE:11", orphanKey, a.id, "11", sourceRank = 0),
            ),
        )

        repo.deletePlaylist(a.id)

        val surviving = vodDao.getItem(sharedKey)!!
        assertEquals(b.id, surviving.playlistId)
        assertEquals("${b.id}:MOVIE:20", surviving.bestSourceId)
        assertEquals("1080p", surviving.bestQualityLabel)
        assertEquals(1, surviving.sourceCount)
        assertTrue(surviving.allSourcesAreCam)
        assertNull(vodDao.getItem(orphanKey))
    }

    @Test
    fun `deleting non-owner playlist refreshes source count and cam flag on surviving owner item`() = runBlocking {
        val a = h.addXtream("a")
        val b = h.addXtream("b")
        val sharedKey = "MOVIE:tmdb:603"

        vodDao.insertItems(
            listOf(
                sampleItem(
                    sharedKey,
                    b.id,
                    "MOVIE",
                    "The Matrix",
                    "${b.id}:MOVIE:20",
                    bestQualityLabel = "1080p",
                    sourceCount = 2,
                    allSourcesAreCam = false,
                ),
            ),
        )
        vodDao.insertSources(
            listOf(
                sampleSource("${b.id}:MOVIE:20", sharedKey, b.id, "20", qualityLabel = "1080p", isCam = false, sourceRank = 0),
                sampleSource("${a.id}:MOVIE:10", sharedKey, a.id, "10", qualityLabel = "CAM", isCam = true, sourceRank = 1),
            ),
        )

        repo.deletePlaylist(a.id)

        val surviving = vodDao.getItem(sharedKey)!!
        assertEquals(b.id, surviving.playlistId)
        assertEquals("${b.id}:MOVIE:20", surviving.bestSourceId)
        assertEquals("1080p", surviving.bestQualityLabel)
        assertEquals(1, surviving.sourceCount)
        assertFalse(surviving.allSourcesAreCam)
    }

    @Test
    fun `deleting owner playlist preserves shared item when the other playlist is disabled`() = runBlocking {
        val a = h.addXtream("a")
        val b = h.addXtream("b")
        repo.syncAll()
        repo.setPlaylistEnabled(b.id, false)

        repo.deletePlaylist(a.id)

        val surviving = vodDao.getItem("MOVIE:tmdb:603")!!
        assertEquals(b.id, surviving.playlistId)
        assertEquals("${b.id}:MOVIE:20", surviving.bestSourceId)
        assertEquals(1, surviving.sourceCount)
        assertNull(vodDao.getItem("MOVIE:raw:${a.id}:11"))

        repo.setPlaylistEnabled(b.id, true)
        val activeTitles = vodDao.getAllActiveItemsByMediaType("MOVIE").map { it.title }.toSet()
        assertEquals(setOf("The Matrix", "Only In B"), activeTitles)
    }

    private fun sampleItem(
        itemKey: String,
        playlistId: Long,
        mediaType: String,
        title: String,
        bestSourceId: String,
        bestQualityLabel: String = "1080p",
        sourceCount: Int = 1,
        allSourcesAreCam: Boolean = false,
        tmdbId: Int? = 603,
    ) = VodItemEntity(
        itemKey = itemKey,
        playlistId = playlistId,
        mediaType = mediaType,
        tmdbId = tmdbId,
        matchConfidence = if (tmdbId != null) 2 else 0,
        title = title,
        normalizedTitle = title.lowercase(),
        releaseYear = 1999,
        releaseDate = "1999-03-31",
        latestReleaseDate = "1999-03-31",
        categoryId = "1",
        categoryName = "Movies",
        posterUrl = "",
        backdropUrl = "",
        voteAverage = 8f,
        voteCount = 1000,
        popularity = 50f,
        runtime = 136,
        genreIdsCsv = "28",
        providerMask = 0L,
        microGenreMask = 0L,
        recommendedIdsCsv = "",
        bestSourceId = bestSourceId,
        bestQualityLabel = bestQualityLabel,
        sourceCount = sourceCount,
        allSourcesAreCam = allSourcesAreCam,
        qualityScore = 80f,
        addedEpochSec = 1L,
    )

    private fun sampleSource(
        sourceId: String,
        itemKey: String,
        playlistId: Long,
        streamId: String,
        qualityLabel: String = "1080p",
        isCam: Boolean = false,
        sourceRank: Int = 0,
    ) = VodSourceEntity(
        sourceId = sourceId,
        itemKey = itemKey,
        playlistId = playlistId,
        streamId = streamId,
        containerExtension = "mkv",
        rawTitle = "The Matrix (1999)",
        streamUrl = "http://source$playlistId/$streamId.mkv",
        languageTag = "EN",
        qualityLabel = qualityLabel,
        isCam = isCam,
        sourceRank = sourceRank,
        categoryId = "1",
    )
}
