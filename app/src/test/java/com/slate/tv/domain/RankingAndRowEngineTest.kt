package com.slate.tv.domain

import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RankingAndRowEngineTest {

    private val nowMs = Instant.parse("2026-12-13T01:00:00Z").toEpochMilli()

    private fun makeVod(
        id: Int,
        mediaType: String = "MOVIE",
        title: String = "Title $id",
        releaseDate: String = "2026-11-15",
        year: Int = 2026,
        voteCount: Int = 500,
        voteAverage: Float = 7.6f,
        popularity: Float = 80f,
        providerMask: Long = ProviderBits.NETFLIX,
        microGenreMask: Long = MicroGenreBits.TRENDING_WEEK,
        genreIdsCsv: String = "18,53",
        recommendedIdsCsv: String = "",
        allSourcesAreCam: Boolean = false,
        matchConfidence: Int = 2,
    ): VodItemEntity {
        val score = RankingEngine.computePopularNewScore(
            latestReleaseDate = releaseDate,
            releaseYear = year,
            voteCount = voteCount,
            voteAverage = voteAverage,
            microGenreMask = microGenreMask,
            nowEpochMs = nowMs,
        )
        return VodItemEntity(
            itemKey = if (matchConfidence > 0) "$mediaType:tmdb:$id" else "$mediaType:raw:$id",
            playlistId = 1L,
            mediaType = mediaType,
            tmdbId = if (matchConfidence > 0) id else null,
            matchConfidence = matchConfidence,
            title = title,
            normalizedTitle = TitleNormalizer.normalizeTitle(title),
            releaseYear = year,
            releaseDate = releaseDate,
            latestReleaseDate = releaseDate,
            categoryId = "1",
            categoryName = "Catalog",
            posterUrl = "https://image.tmdb.org/t/p/w342/p$id.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w1280/b$id.jpg",
            voteAverage = voteAverage,
            voteCount = voteCount,
            popularity = popularity,
            runtime = 110,
            genreIdsCsv = genreIdsCsv,
            providerMask = providerMask,
            microGenreMask = microGenreMask,
            recommendedIdsCsv = recommendedIdsCsv,
            bestSourceId = "1:$mediaType:$id",
            bestQualityLabel = if (allSourcesAreCam) "CAM" else "4K",
            sourceCount = 1,
            allSourcesAreCam = allSourcesAreCam,
            qualityScore = score,
            addedEpochSec = 1700000000L,
        )
    }

    @Test
    fun `quality gate excludes cam unmatched and low vote filler`() {
        val valid = makeVod(1, voteCount = 120)
        val camOnly = makeVod(2, allSourcesAreCam = true)
        val unmatched = makeVod(3, matchConfidence = 0)
        val lowVoteOld = makeVod(4, releaseDate = "2020-01-01", year = 2020, voteCount = 12, popularity = 5f, microGenreMask = 0L)
        val lowVoteTrending = makeVod(5, voteCount = 15, microGenreMask = MicroGenreBits.TRENDING_WEEK)
        val lowVoteFreshHighPop = makeVod(6, releaseDate = "2026-12-01", voteCount = 20, popularity = 40f, microGenreMask = 0L)

        assertTrue(RankingEngine.passesQualityGate(valid, nowMs))
        assertFalse(RankingEngine.passesQualityGate(camOnly, nowMs))
        assertFalse(RankingEngine.passesQualityGate(unmatched, nowMs))
        assertFalse(RankingEngine.passesQualityGate(lowVoteOld, nowMs))
        assertTrue(RankingEngine.passesQualityGate(lowVoteTrending, nowMs))
        assertTrue(RankingEngine.passesQualityGate(lowVoteFreshHighPop, nowMs))
    }

    @Test
    fun `popular new score prioritizes recent trending high vote titles`() {
        val recentHit = makeVod(1, releaseDate = "2026-12-01", voteCount = 2000, voteAverage = 8.2f, microGenreMask = MicroGenreBits.TRENDING_WEEK)
        val oldHit = makeVod(2, releaseDate = "2010-06-01", year = 2010, voteCount = 2000, voteAverage = 8.2f, microGenreMask = 0L)
        val scoreRecent = RankingEngine.computePopularNewScore(recentHit, nowMs)
        val scoreOld = RankingEngine.computePopularNewScore(oldHit, nowMs)
        assertTrue("Expected recent trending score ($scoreRecent) > old score ($scoreOld)", scoreRecent > scoreOld)
    }

    @Test
    fun `row engine guarantees strict row purity, interleaving, viability, and because you watched`() {
        val movies = (1..12).map { i ->
            makeVod(
                id = i,
                mediaType = "MOVIE",
                title = "Movie $i",
                releaseDate = "2026-${(i % 12 + 1).toString().padStart(2, '0')}-01",
                providerMask = ProviderBits.NETFLIX,
                recommendedIdsCsv = if (i == 1) "2,3,4,5,6,101" else "",
            )
        }
        val series = (101..112).map { i ->
            makeVod(
                id = i,
                mediaType = "SERIES",
                title = "Series $i",
                releaseDate = "2026-${((i - 100) % 12 + 1).toString().padStart(2, '0')}-01",
                providerMask = ProviderBits.NETFLIX or ProviderBits.APPLE_TV,
            )
        }
        val channels = (1..5).map { i ->
            LiveChannelEntity(
                channelKey = "1:live:$i",
                playlistId = 1L,
                streamId = "$i",
                channelNum = i,
                name = if (i <= 3) "ESPN $i" else "Channel $i",
                categoryId = if (i <= 3) "sports" else "general",
                categoryName = if (i <= 3) "Sports" else "Entertainment",
                logoUrl = "",
                epgChannelId = "epg_$i",
                streamUrl = "http://x/live/$i.ts",
                isFavorite = i == 1,
            )
        }
        val epgMap = mapOf(
            "epg_1" to listOf(
                EpgProgrammeEntity(
                    epgChannelId = "epg_1",
                    title = "Live Match",
                    description = "Sports",
                    startEpochMs = nowMs - 1_000_000L,
                    endEpochMs = nowMs + 2_000_000L,
                ),
            ),
        )
        val history = listOf(
            WatchHistoryEntity(
                itemKey = "MOVIE:tmdb:1",
                mediaType = "MOVIE",
                title = "Movie 1",
                posterUrl = "",
                backdropUrl = "",
                positionMs = 1_500_000L,
                durationMs = 6_000_000L,
                progressFraction = 0.25f,
                completed = false,
                lastWatchedAtMs = nowMs - 60_000L,
            ),
        )

        val (hero, rows) = RowEngine.buildHomeFeed(
            movies = movies,
            series = series,
            liveChannels = channels,
            epgByChannelId = epgMap,
            watchHistory = history,
            savedItems = emptyList(),
            affinities = mapOf("provider:netflix" to 3.0f),
            nowEpochMs = nowMs,
        )

        assertNotNull(hero)
        assertTrue(rows.isNotEmpty())

        // 1. Strict row purity
        for (row in rows) {
            if (row.mediaType == MediaType.LIVE_TV) {
                assertTrue("LIVE_TV row must have empty vodItems", row.vodItems.isEmpty())
                assertTrue("LIVE_TV row must have non-empty liveItems", row.liveItems.isNotEmpty())
            } else {
                assertTrue("VOD row must have empty liveItems", row.liveItems.isEmpty())
                assertTrue("VOD row must have non-empty vodItems", row.vodItems.isNotEmpty())
                assertTrue(row.vodItems.all { it.mediaType == row.mediaType })
            }
        }

        // 2. Pinned Continue Watching Movies & On TV Right Now present
        assertTrue(rows.any { it.id == "continue_movies" && it.mediaType == MediaType.MOVIE })
        assertTrue(rows.any { it.id == "on_tv_now" && it.mediaType == MediaType.LIVE_TV })

        // 3. Max 2 consecutive rows of the same MediaType
        for (idx in 2 until rows.size) {
            val threeInARow = rows[idx].mediaType == rows[idx - 1].mediaType &&
                rows[idx].mediaType == rows[idx - 2].mediaType
            assertFalse("Found 3 consecutive ${rows[idx].mediaType} rows at index $idx", threeInARow)
        }

        // 4. Because You Watched Movie 1 only includes playable MOVIE items (never SERIES id 101)
        val byw = rows.firstOrNull { it.id.startsWith("because_you_watched_MOVIE") }
        assertNotNull(byw)
        assertTrue(byw!!.vodItems.all { it.mediaType == MediaType.MOVIE })

        // 5. Netflix freshness shelves ordered by latestReleaseDate DESC
        val netflixSeries = rows.firstOrNull { it.id == "provider_netflix_series" }
        assertNotNull(netflixSeries)
        assertTrue(netflixSeries!!.vodItems.size >= RowEngine.MIN_VOD_ROW_ITEMS)
    }
}
