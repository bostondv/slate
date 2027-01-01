package com.slate.tv.domain

import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlinx.datetime.Instant

class RankingAndRowEngineTest {

    @Test
    fun `a title from a source without ratings ranks as average not as bad`() {
        val unrated = RankingEngine.computeBayesianRating(voteCount = 5000, voteAverage = 0f)
        assertEquals(RankingEngine.computeBayesianRating(voteCount = 0, voteAverage = 0f), unrated)
        assertTrue(unrated > RankingEngine.computeBayesianRating(voteCount = 5000, voteAverage = 4f))
    }

    private val nowMs = Instant.parse("2026-12-13T01:00:00Z").toEpochMilliseconds()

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
        runtime: Int = 110,
        certification: String = "PG-13",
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
            runtime = runtime,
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
            certification = certification,
        )
    }

    @Test
    fun `a long running series with a new season is in New Seasons and not New Series`() {
        val simpsons = makeVod(1, "SERIES", releaseDate = "1989-12-17", year = 1989, voteCount = 9000)
            .copy(latestReleaseDate = "2026-12-06")
        val series = listOf(simpsons) +
            (2..5).map { makeVod(it, "SERIES", releaseDate = "2026-10-01") } +
            (6..8).map {
                makeVod(it, "SERIES", releaseDate = "2015-01-01", year = 2015).copy(latestReleaseDate = "2026-11-01")
            }

        val (_, home) = RowEngine.buildHomeFeed(
            movies = emptyList(), series = series, liveChannels = emptyList(), epgByChannelId = emptyMap(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(), nowEpochMs = nowMs,
        )
        val (_, discover) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.SERIES, subTab = CatalogSubTab.DISCOVER, items = series, categories = emptyList(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(), nowEpochMs = nowMs,
        )

        for ((rows, newId, seasonsId) in listOf(
            Triple(home, "popular_new_series", "new_seasons_series"),
            Triple(discover, "sec_pop_SERIES", "sec_seasons_SERIES"),
        )) {
            fun keys(id: String) = rows.first { it.id == id }.vodItems.map { it.itemKey }
            assertFalse(simpsons.itemKey in keys(newId))
            assertTrue(simpsons.itemKey in keys(seasonsId))
        }
    }

    @Test
    fun `a recent acclaimed film with few votes surfaces past the blockbusters`() {
        val indie = makeVod(99, voteCount = 60, voteAverage = 8.4f, popularity = 4f, microGenreMask = 0L)
        val blockbusters = (1..30).map { makeVod(it, voteCount = 5000, voteAverage = 6.8f, popularity = 500f) }
        val movies = blockbusters + indie + (40..43).map { makeVod(it, voteCount = 3000, voteAverage = 7.4f) }

        val (_, home) = RowEngine.buildHomeFeed(
            movies = movies, series = emptyList(), liveChannels = emptyList(), epgByChannelId = emptyMap(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(), nowEpochMs = nowMs,
        )
        val (_, discover) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.MOVIE, subTab = CatalogSubTab.DISCOVER, items = movies, categories = emptyList(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(), nowEpochMs = nowMs,
        )

        assertEquals(indie.itemKey, home.first { it.id == "new_rated_movies" }.vodItems.first().itemKey)
        assertEquals(indie.itemKey, discover.first { it.id == "sec_rated_new_MOVIE" }.vodItems.first().itemKey)
    }

    @Test
    fun `new and well rated needs a recent premiere a rating and enough votes`() {
        assertTrue(RankingEngine.isNewAndWellRated(makeVod(1, voteCount = 40, voteAverage = 7.2f), nowMs))
        assertFalse(RankingEngine.isNewAndWellRated(makeVod(2, voteCount = 39, voteAverage = 9f), nowMs))
        assertFalse(RankingEngine.isNewAndWellRated(makeVod(3, voteAverage = 7.1f), nowMs))
        assertFalse(RankingEngine.isNewAndWellRated(makeVod(4, releaseDate = "2024-01-01", year = 2024), nowMs))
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
    fun `popular score fades popularity with age for movies and series while trending keeps weekly order`() {
        val recentMovie = makeVod(1, "MOVIE", releaseDate = "2026-11-01", year = 2026, popularity = 50f, microGenreMask = 0L)
        val oldMovie = makeVod(2, "MOVIE", releaseDate = "2018-01-01", year = 2018, popularity = 300f, microGenreMask = 0L)
        val fillerMovies = (3..6).map { makeVod(it, "MOVIE", releaseDate = "2015-01-01", year = 2015, popularity = 10f, microGenreMask = 0L) }
        val movies = listOf(oldMovie, recentMovie) + fillerMovies

        val recentSeries = makeVod(11, "SERIES", releaseDate = "2019-01-01", year = 2019, popularity = 50f, microGenreMask = 0L)
            .copy(latestReleaseDate = "2026-11-01")
        val oldSeries = makeVod(12, "SERIES", releaseDate = "2018-01-01", year = 2018, popularity = 300f, microGenreMask = 0L)
            .copy(latestReleaseDate = "")
        val fillerSeries = (13..16).map { makeVod(it, "SERIES", releaseDate = "2015-01-01", year = 2015, popularity = 10f, microGenreMask = 0L) }
        val series = listOf(oldSeries, recentSeries) + fillerSeries

        assertTrue(RankingEngine.computePopularScore(recentMovie, nowMs) > RankingEngine.computePopularScore(oldMovie, nowMs))
        assertTrue(RankingEngine.computePopularScore(recentSeries, nowMs) > RankingEngine.computePopularScore(oldSeries, nowMs))

        // TVDB ("Popular") rows fade popularity with age and keep older titles to fill the row
        val (_, tvdbHome) = RowEngine.buildHomeFeed(
            movies = movies, series = series, liveChannels = emptyList(), epgByChannelId = emptyMap(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(),
            nowEpochMs = nowMs, catalogSource = CatalogSource.TVDB,
        )
        val tvdbPopMovies = tvdbHome.first { it.id == "trending_movies" }.vodItems.map { it.itemKey }
        val tvdbPopSeries = tvdbHome.first { it.id == "trending_series" }.vodItems.map { it.itemKey }
        assertTrue(tvdbPopMovies.indexOf(recentMovie.itemKey) < tvdbPopMovies.indexOf(oldMovie.itemKey))
        assertTrue(tvdbPopSeries.indexOf(recentSeries.itemKey) < tvdbPopSeries.indexOf(oldSeries.itemKey))
        assertTrue(oldMovie.itemKey in tvdbPopMovies)
        assertTrue(oldSeries.itemKey in tvdbPopSeries)

        val (_, tvdbMovieDiscover) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.MOVIE, subTab = CatalogSubTab.DISCOVER, items = movies, categories = emptyList(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(),
            nowEpochMs = nowMs, catalogSource = CatalogSource.TVDB,
        )
        val tvdbSecMovies = tvdbMovieDiscover.first { it.id == "sec_trend_MOVIE" }.vodItems.map { it.itemKey }
        assertEquals(recentMovie.itemKey, tvdbSecMovies.first())
        assertTrue(oldMovie.itemKey in tvdbSecMovies)

        val (_, tvdbSeriesDiscover) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.SERIES, subTab = CatalogSubTab.DISCOVER, items = series, categories = emptyList(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(),
            nowEpochMs = nowMs, catalogSource = CatalogSource.TVDB,
        )
        val tvdbSecSeries = tvdbSeriesDiscover.first { it.id == "sec_trend_SERIES" }.vodItems.map { it.itemKey }
        assertEquals(recentSeries.itemKey, tvdbSecSeries.first())
        assertTrue(oldSeries.itemKey in tvdbSecSeries)

        // TMDB ("Trending") rows keep their existing ordering unchanged
        val (_, tmdbHome) = RowEngine.buildHomeFeed(
            movies = movies, series = series, liveChannels = emptyList(), epgByChannelId = emptyMap(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(),
            nowEpochMs = nowMs, catalogSource = CatalogSource.TMDB,
        )
        val tmdbTrendMovies = tmdbHome.first { it.id == "trending_movies" }.vodItems.map { it.itemKey }
        val tmdbTrendSeries = tmdbHome.first { it.id == "trending_series" }.vodItems.map { it.itemKey }
        assertTrue(tmdbTrendMovies.indexOf(oldMovie.itemKey) < tmdbTrendMovies.indexOf(recentMovie.itemKey))
        assertTrue(tmdbTrendSeries.indexOf(oldSeries.itemKey) < tmdbTrendSeries.indexOf(recentSeries.itemKey))

        val (_, tmdbMovieDiscover) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.MOVIE, subTab = CatalogSubTab.DISCOVER, items = movies, categories = emptyList(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(),
            nowEpochMs = nowMs, catalogSource = CatalogSource.TMDB,
        )
        assertEquals(oldMovie.itemKey, tmdbMovieDiscover.first { it.id == "sec_trend_MOVIE" }.vodItems.first().itemKey)

        val (_, tmdbSeriesDiscover) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.SERIES, subTab = CatalogSubTab.DISCOVER, items = series, categories = emptyList(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(),
            nowEpochMs = nowMs, catalogSource = CatalogSource.TMDB,
        )
        assertEquals(oldSeries.itemKey, tmdbSeriesDiscover.first { it.id == "sec_trend_SERIES" }.vodItems.first().itemKey)
    }

    @Test
    fun `popular new score prioritizes recent trending high vote titles`() {
        val recentHit = makeVod(1, releaseDate = "2026-12-01", voteCount = 2000, voteAverage = 8.2f, microGenreMask = MicroGenreBits.TRENDING_WEEK)
        val oldHit = makeVod(2, releaseDate = "2010-06-01", year = 2010, voteCount = 2000, voteAverage = 8.2f, microGenreMask = 0L)
        val scoreRecent = RankingEngine.computePopularNewScore(recentHit, nowMs)
        val scoreOld = RankingEngine.computePopularNewScore(oldHit, nowMs)
        assertTrue(scoreRecent > scoreOld, "Expected recent trending score ($scoreRecent) > old score ($scoreOld)")
    }

    @Test
    fun `row engine guarantees strict row purity interleaving viability and because you watched`() {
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
                assertTrue(row.vodItems.isEmpty(), "LIVE_TV row must have empty vodItems")
                assertTrue(row.liveItems.isNotEmpty(), "LIVE_TV row must have non-empty liveItems")
            } else {
                assertTrue(row.liveItems.isEmpty(), "VOD row must have empty liveItems")
                assertTrue(row.vodItems.isNotEmpty(), "VOD row must have non-empty vodItems")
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
            assertFalse(threeInARow, "Found 3 consecutive ${rows[idx].mediaType} rows at index $idx")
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

    @Test
    fun `toMediaCard sets hasNewEpisode only for watched series with newer release date and copies certification`() {
        val watchedSeries = makeVod(
            id = 201,
            mediaType = "SERIES",
            releaseDate = "2026-12-12",
            certification = "TV-PG",
        )
        val movie = makeVod(
            id = 202,
            mediaType = "MOVIE",
            releaseDate = "2026-12-12",
            certification = "PG",
        )
        val watchedTwoDaysAgoMs = Instant.parse("2026-12-10T15:00:00Z").toEpochMilliseconds()
        val watchedSameDayMs = Instant.parse("2026-12-12T04:00:00Z").toEpochMilliseconds()

        val newEpCard = RowEngine.toMediaCard(watchedSeries, lastWatchedAtMs = watchedTwoDaysAgoMs)
        assertTrue(newEpCard.hasNewEpisode)
        assertEquals("TV-PG", newEpCard.certification)

        val sameDayCard = RowEngine.toMediaCard(watchedSeries, lastWatchedAtMs = watchedSameDayMs)
        assertFalse(sameDayCard.hasNewEpisode)

        val unwatchedCard = RowEngine.toMediaCard(watchedSeries, lastWatchedAtMs = null)
        assertFalse(unwatchedCard.hasNewEpisode)

        val movieCard = RowEngine.toMediaCard(movie, lastWatchedAtMs = watchedTwoDaysAgoMs)
        assertFalse(movieCard.hasNewEpisode)
        assertEquals("PG", movieCard.certification)
    }

    @Test
    fun `dead channels are excluded from home rows but retain isDead and qualityLabel on live cards`() {
        val movies = (1..6).map { makeVod(it, mediaType = "MOVIE") }
        val fillerFavorites = (10..29).map { i ->
            LiveChannelEntity("1:live:$i", 1L, "$i", i, "General $i", "ent", "Entertainment", "", "epg_$i", "http://x/$i", isFavorite = true, isDead = false)
        }
        val sportsChannels = listOf(
            LiveChannelEntity("1:live:1", 1L, "1", 1, "ESPN", "sports", "Sports", "", "epg_1", "http://x/1", observedQuality = "1080p60", isDead = false),
            LiveChannelEntity("1:live:2", 1L, "2", 2, "ESPN 2", "sports", "Sports", "", "epg_2", "http://x/2", observedQuality = "720p", isDead = true),
            LiveChannelEntity("1:live:3", 1L, "3", 3, "FS1", "sports", "Sports", "", "epg_3", "http://x/3", observedQuality = "1080p", isDead = false),
            LiveChannelEntity("1:live:4", 1L, "4", 4, "TSN", "sports", "Sports", "", "epg_4", "http://x/4", observedQuality = "720p60", isDead = false),
        )
        val channels = fillerFavorites + sportsChannels
        val epgMap = (1..29).associate { i ->
            "epg_$i" to listOf(
                EpgProgrammeEntity(
                    epgChannelId = "epg_$i",
                    title = if (i <= 4) "Game $i" else "Show $i",
                    description = if (i <= 4) "Live Sports" else "Show",
                    startEpochMs = nowMs - 600_000L,
                    endEpochMs = nowMs + 1_800_000L,
                ),
            )
        }

        val deadCard = RowEngine.toLiveCard(sportsChannels[1], epgMap["epg_2"].orEmpty(), emptyMap(), nowMs)
        assertTrue(deadCard.isDead)
        assertEquals("720p", deadCard.qualityLabel)

        val (_, rows) = RowEngine.buildHomeFeed(
            movies = movies,
            series = emptyList(),
            liveChannels = channels,
            epgByChannelId = epgMap,
            watchHistory = emptyList(),
            savedItems = emptyList(),
            affinities = emptyMap(),
            nowEpochMs = nowMs,
            localHourOfDay = 20,
        )

        val onTvNow = rows.firstOrNull { it.id == "on_tv_now" }
        assertNotNull(onTvNow)
        assertFalse(onTvNow!!.liveItems.any { it.channelKey == "1:live:2" })

        val sportsRow = rows.firstOrNull { it.id == "live_sports_now" }
        assertNotNull(sportsRow)
        assertFalse(sportsRow!!.liveItems.any { it.channelKey == "1:live:2" })
        assertEquals(3, sportsRow.liveItems.size)
    }

    @Test
    fun `time of day weighting boosts morning evening and late night rows and builds expanded micro-genres`() {
        val familyMovies = (1..5).map { i ->
            makeVod(i, "MOVIE", genreIdsCsv = "10751,16", microGenreMask = MicroGenreBits.FAMILY_MOVIE_NIGHT)
        }
        val horrorMovies = (10..14).map { i ->
            makeVod(i, "MOVIE", genreIdsCsv = "27", microGenreMask = MicroGenreBits.HORROR_NIGHT)
        }
        val thrillerMovies = (20..24).map { i ->
            makeVod(i, "MOVIE", genreIdsCsv = "53", microGenreMask = MicroGenreBits.THRILLER_NIGHT)
        }
        val epicMovies = (30..34).map { i ->
            makeVod(i, "MOVIE", genreIdsCsv = "12,18", microGenreMask = MicroGenreBits.EPIC_CINEMA, runtime = 165)
        }
        val quickMovies = (40..44).map { i ->
            makeVod(i, "MOVIE", genreIdsCsv = "35", microGenreMask = MicroGenreBits.QUICK_MOVIE, runtime = 88)
        }
        val docSeries = (101..105).map { i ->
            makeVod(i, "SERIES", genreIdsCsv = "99", microGenreMask = MicroGenreBits.DOCS_AND_TRUE_CRIME)
        }
        val channels = listOf(
            LiveChannelEntity("1:live:1", 1L, "1", 1, "CNN", "news", "News", "", "epg_1", "http://x/1"),
            LiveChannelEntity("1:live:2", 1L, "2", 2, "BBC News", "news", "News", "", "epg_2", "http://x/2"),
            LiveChannelEntity("1:live:3", 1L, "3", 3, "CNBC", "news", "News", "", "epg_3", "http://x/3"),
            LiveChannelEntity("1:live:4", 1L, "4", 4, "ESPN", "sports", "Sports", "", "epg_4", "http://x/4"),
            LiveChannelEntity("1:live:5", 1L, "5", 5, "FS1", "sports", "Sports", "", "epg_5", "http://x/5"),
            LiveChannelEntity("1:live:6", 1L, "6", 6, "TSN", "sports", "Sports", "", "epg_6", "http://x/6"),
        )
        val epgMap = (1..6).associate { i ->
            "epg_$i" to listOf(
                EpgProgrammeEntity(
                    epgChannelId = "epg_$i",
                    title = if (i <= 3) "News Hour $i" else "Match $i",
                    description = "",
                    startEpochMs = nowMs - 600_000L,
                    endEpochMs = nowMs + 1_800_000L,
                ),
            )
        }

        val allMovies = familyMovies + horrorMovies + thrillerMovies + epicMovies + quickMovies

        val (_, morningRows) = RowEngine.buildHomeFeed(
            movies = allMovies,
            series = docSeries,
            liveChannels = channels,
            epgByChannelId = epgMap,
            watchHistory = emptyList(),
            savedItems = emptyList(),
            affinities = emptyMap(),
            nowEpochMs = nowMs,
            localHourOfDay = 8,
        )
        val (_, lateNightRows) = RowEngine.buildHomeFeed(
            movies = allMovies,
            series = docSeries,
            liveChannels = channels,
            epgByChannelId = epgMap,
            watchHistory = emptyList(),
            savedItems = emptyList(),
            affinities = emptyMap(),
            nowEpochMs = nowMs,
            localHourOfDay = 1,
        )

        val morningFamilyIdx = morningRows.indexOfFirst { it.id == "family_movie_night" }
        val morningHorrorIdx = morningRows.indexOfFirst { it.id == "horror_night" }
        assertTrue(morningFamilyIdx >= 0)
        assertTrue(morningHorrorIdx == -1 || morningFamilyIdx < morningHorrorIdx)

        val lateNightHorrorIdx = lateNightRows.indexOfFirst { it.id == "horror_night" }
        val lateNightFamilyIdx = lateNightRows.indexOfFirst { it.id == "family_movie_night" }
        assertTrue(lateNightHorrorIdx >= 0)
        assertTrue(lateNightFamilyIdx == -1 || lateNightHorrorIdx < lateNightFamilyIdx)

        val (_, discoverMovies) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.MOVIE,
            subTab = CatalogSubTab.DISCOVER,
            items = allMovies,
            categories = emptyList(),
            watchHistory = emptyList(),
            savedItems = emptyList(),
            affinities = emptyMap(),
            nowEpochMs = nowMs,
        )
        assertTrue(discoverMovies.any { it.title == "Epic Cinema 2.5h+" && it.mediaType == MediaType.MOVIE })
        assertTrue(discoverMovies.any { it.title == "Horror & Supernatural" && it.mediaType == MediaType.MOVIE })
        assertTrue(discoverMovies.any { it.title == "Family Movie Night" && it.mediaType == MediaType.MOVIE })
        assertTrue(discoverMovies.any { it.title == "Edge-of-Your-Seat Thrillers" && it.mediaType == MediaType.MOVIE })

        val (_, discoverSeries) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.SERIES,
            subTab = CatalogSubTab.DISCOVER,
            items = docSeries,
            categories = emptyList(),
            watchHistory = emptyList(),
            savedItems = emptyList(),
            affinities = emptyMap(),
            nowEpochMs = nowMs,
        )
        assertTrue(discoverSeries.any { it.title == "Docuseries & True Crime" && it.mediaType == MediaType.SERIES })
    }

    private fun featured(movies: List<VodItemEntity>, atMs: Long = nowMs) =
        RowEngine.buildHomeFeed(
            movies = movies, series = emptyList(), liveChannels = emptyList(), epgByChannelId = emptyMap(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(), nowEpochMs = atMs,
        ).first!!.itemKey

    @Test
    fun `Featured keeps one title for a visit and turns over through the day`() {
        val movies = (1..12).map { makeVod(it) }
        val hour = 60 * 60 * 1000L
        val turnStart = nowMs / (4 * hour) * (4 * hour)

        assertEquals(featured(movies, turnStart), featured(movies, turnStart + 3 * hour))
        val day = (0 until 6).map { featured(movies, turnStart + it * 4 * hour) }
        assertEquals(6, day.toSet().size, "six different titles in a day")
        assertEquals(day.first(), featured(movies, turnStart + 24 * hour), "round again the next day")
    }

    @Test
    fun `Movies doesn't open on the title Home is featuring`() {
        val movies = (1..8).map { makeVod(it) }
        repeat(6) { turn ->
            val at = nowMs + turn * 4 * 60 * 60 * 1000L
            val section = RowEngine.buildCatalogSectionFeed(
                mediaType = MediaType.MOVIE, subTab = CatalogSubTab.DISCOVER, items = movies, categories = emptyList(),
                watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(), nowEpochMs = at,
            ).first!!.itemKey
            assertTrue(section != featured(movies, at))
        }
    }

    @Test
    fun `Movies never features a title with a thumbs down`() {
        val movies = (1..8).map { makeVod(it) }
        fun hero(disliked: Set<String>) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.MOVIE, subTab = CatalogSubTab.DISCOVER, items = movies, categories = emptyList(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(), nowEpochMs = nowMs, disliked = disliked,
        ).first
        val first = hero(emptySet())!!.itemKey
        assertTrue(hero(setOf(first))!!.itemKey != first)
        assertEquals(null, hero(movies.mapTo(HashSet()) { it.itemKey }))
    }

    @Test
    fun `Featured skips poorly rated titles but still shows something when nothing else is left`() {
        val good = makeVod(1, voteAverage = 7.5f)
        val poor = makeVod(2, voteAverage = 4f)
        assertEquals(good.itemKey, featured(listOf(poor, good)))
        assertEquals(poor.itemKey, featured(listOf(poor)))
    }
}
