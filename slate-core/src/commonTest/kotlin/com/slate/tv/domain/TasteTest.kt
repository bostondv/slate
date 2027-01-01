package com.slate.tv.domain

import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.Instant

class TasteTest {

    private val now = Instant.parse("2026-12-13T01:00:00Z").toEpochMilliseconds()
    private val day = 86_400_000L

    private val crime = "80,53"
    private val comedy = "35,10749"
    private val drama = "18,36"

    private fun vod(
        id: Int,
        genres: String,
        type: String = "MOVIE",
        rating: Float = 7.6f,
        votes: Int = 500,
        popularity: Float = 50f,
        released: String = "2026-11-01",
        recs: String = "",
        certification: String = "PG-13",
        mood: Long = 0L,
        tags: String = "",
    ) = VodItemEntity(
        itemKey = "$type:tmdb:$id", playlistId = 1, mediaType = type, tmdbId = id, matchConfidence = 2,
        title = "Title $id", normalizedTitle = "title $id", releaseYear = released.take(4).toInt(),
        releaseDate = released, latestReleaseDate = released, categoryId = "1", categoryName = "Catalog",
        posterUrl = "p", backdropUrl = "b", voteAverage = rating, voteCount = votes, popularity = popularity,
        runtime = 100, genreIdsCsv = genres, providerMask = ProviderBits.NETFLIX, microGenreMask = mood,
        recommendedIdsCsv = recs, bestSourceId = "1:$id", bestQualityLabel = "1080p", sourceCount = 1,
        allSourcesAreCam = false, qualityScore = rating, addedEpochSec = 0, certification = certification,
        tagsCsv = tags,
    )

    /** 30 crime thrillers, 30 comedies, 30 dramas. */
    private val movies = (1..30).map { vod(it, crime) } + (31..60).map { vod(it, comedy) } +
        (61..90).map { vod(it, drama, popularity = it.toFloat(), released = "2019-01-01") }

    private fun up(id: Int, ageDays: Int = 1, type: String = "MOVIE") =
        TitleVoteEntity(1, "$type:tmdb:$id", type, 1, now - ageDays * day)

    private fun down(id: Int, ageDays: Int = 1) = TitleVoteEntity(1, "MOVIE:tmdb:$id", "MOVIE", -1, now - ageDays * day)

    private fun saved(id: Int, ageDays: Int = 1) = SavedItemEntity(1, "MOVIE:tmdb:$id", "MOVIE", now - ageDays * day)

    private fun watched(id: Int, fraction: Float = 1f, ageDays: Int = 1, type: String = "MOVIE") = WatchHistoryEntity(
        itemKey = "$type:tmdb:$id", mediaType = type, title = "Title $id", posterUrl = "", backdropUrl = "",
        positionMs = (fraction * 1000).toLong(), durationMs = 1000, progressFraction = fraction,
        completed = fraction >= 0.92f, lastWatchedAtMs = now - ageDays * day,
    )

    private val likesCrime = listOf(up(1), up(2), up(3))

    private fun profile(
        history: List<WatchHistoryEntity> = emptyList(),
        saves: List<SavedItemEntity> = emptyList(),
        votes: List<TitleVoteEntity> = emptyList(),
        items: List<VodItemEntity> = movies,
        resetAtMs: Long = 0L,
        credits: List<TasteCredit> = emptyList(),
        isKids: Boolean = false,
    ) = TasteProfile.build(history, saves, votes, items, credits, resetAtMs, now, isKids)

    private fun build(
        history: List<WatchHistoryEntity> = emptyList(),
        votes: List<TitleVoteEntity> = likesCrime,
        saves: List<SavedItemEntity> = emptyList(),
        items: List<VodItemEntity> = movies,
        credits: List<TasteCredit> = emptyList(),
        isKids: Boolean = false,
    ) = TasteShelves.build(
        MediaType.MOVIE, items,
        profile(history, saves, votes, items, credits = credits, isKids = isKids),
        history, saves, votes, credits, nowEpochMs = now, isKids = isKids,
    )

    private fun TastePicks.ids(kind: TasteKind) = shelves.firstOrNull { it.kind == kind }?.ids.orEmpty()

    private fun rows(picks: TastePicks, history: List<WatchHistoryEntity> = emptyList(), votes: List<TitleVoteEntity> = likesCrime) =
        TasteShelves.rows(MediaType.MOVIE, picks, movies, history, votes)

    private fun ShelfRowModel.ids() = vodItems.map { it.tmdbId!! }

    @Test
    fun `each signal has its weight`() {
        fun genre(p: TasteProfile) = p.genres.getValue(80)
        val halfDay = 0.01f
        assertEquals(2f, genre(profile(votes = listOf(up(1, 0)))), halfDay)
        assertEquals(-2f, genre(profile(votes = listOf(down(1, 0)))), halfDay)
        assertEquals(1f, genre(profile(history = listOf(watched(1, ageDays = 0)))), halfDay)
        assertEquals(0.75f, genre(profile(saves = listOf(saved(1, 0)))), halfDay)
        assertEquals(-0.5f, genre(profile(history = listOf(watched(1, 0.1f, ageDays = 15)))), 0.05f)
    }

    @Test
    fun `something left early is only a dislike after a couple of weeks`() {
        assertEquals(0, profile(history = listOf(watched(1, 0.1f, ageDays = 1))).signalCount)
        assertEquals(0, profile(history = listOf(watched(1, 0.5f, ageDays = 30))).signalCount)
        assertEquals(1, profile(history = listOf(watched(1, 0.1f, ageDays = 30))).signalCount)
    }

    @Test
    fun `recent signals count more`() {
        val p = profile(votes = listOf(up(1, 0), up(31, 360)))
        assertTrue(p.genres.getValue(80) > 3 * p.genres.getValue(35))
    }

    @Test
    fun `a common genre says less than a rare one`() {
        val pool = (1..50).map { vod(it, "18") } + vod(51, "18,80")
        val scorer = TasteScorer(profile(votes = listOf(up(51), up(1), up(2)), items = pool), pool)
        assertTrue(scorer.genre(80) > 0f)
        // Drama has three times the signals and still doesn't run away with it
        assertTrue(scorer.genre(18) < 3 * scorer.genre(80))
    }

    @Test
    fun `fewer than three signals make no taste shelves and move nothing`() {
        val two = listOf(up(1), up(2))
        assertTrue(profile(votes = two).isThin)
        assertTrue(build(votes = two).shelves.isEmpty())
        assertEquals(0f, TasteScorer(profile(votes = two), movies).match(movies[0]))
        assertFalse(build().shelves.isEmpty())
    }

    @Test
    fun `about one pick in five is from outside the usual and they are spread through the row`() {
        val picks = build().ids(TasteKind.PICKS)
        // The 30 titles in this taste, and one in five from outside it
        assertEquals(37, picks.size)
        val outside = picks.indices.filter { picks[it] > 30 }
        assertEquals((4 until 37 step 5).toList(), outside)
    }

    @Test
    fun `watched titles are hidden or moved back as each shelf says`() {
        val items = movies.map { if (it.tmdbId == 1) it.copy(recommendedIdsCsv = "2,3,4,5,6") else it }
        val credits = (2..8).map { TasteCredit("MOVIE", it, 9, "Jane Doe", "DIRECTOR") }
        val history = listOf(watched(1, ageDays = 0), watched(2), watched(5, 0.5f))
        val picks = build(history = history, items = items, credits = credits)
        val shown = TasteShelves.rows(MediaType.MOVIE, picks, items, history, likesCrime)
        fun row(kind: TasteKind) = assertNotNull(shown.firstOrNull { kind.owns(it) }, kind.name).ids()

        assertTrue(listOf(1, 2, 5).none { it in row(TasteKind.PICKS) })
        assertEquals(listOf(3, 4, 6), row(TasteKind.BECAUSE).take(3).sorted())
        assertEquals(setOf(2, 5), row(TasteKind.BECAUSE).drop(3).toSet())
        assertEquals(setOf(2, 5), row(TasteKind.PERSON).takeLast(2).toSet())
        assertTrue(listOf(1, 2, 5).none { it in row(TasteKind.PAIR).take(10) })
        assertEquals("From Jane Doe", shown.first { TasteKind.PERSON.owns(it) }.title)
        assertEquals("Crime Thrillers", shown.first { TasteKind.PAIR.owns(it) }.title)
        assertEquals("Because You Liked Title 1", shown.first { TasteKind.BECAUSE.owns(it) }.title)
        for (kind in listOf(TasteKind.EASY_MISS, TasteKind.DIFFERENT)) {
            assertTrue(listOf(1, 2, 5).none { it in picks.ids(kind) })
        }
        assertTrue(picks.ids(TasteKind.DIFFERENT).all { it > 30 })
    }

    @Test
    fun `watching and turning down apply to kept shelves without a rebuild`() {
        val picks = build()
        val first = rows(picks).first { TasteKind.PICKS.owns(it) }.ids()
        val after = rows(picks, history = listOf(watched(first[0], 0.4f)), votes = likesCrime + down(first[1]))
            .first { TasteKind.PICKS.owns(it) }.ids()
        assertFalse(first[0] in after)
        assertFalse(first[1] in after)
        assertEquals(20, after.size)
    }

    @Test
    fun `thumbs down titles stay out of every shelf`() {
        val picks = build(votes = likesCrime + down(4))
        assertTrue(picks.shelves.none { 4 in it.ids })
    }

    @Test
    fun `never more than two taste shelves in a row`() {
        fun row(id: String) = ShelfRowModel(id, id, MediaType.MOVIE, 0, "", ShelfCardStyle.POSTER_2_3)
        val spaced = TasteShelves.spaced(
            listOf("because_you_watched_a", "taste_person_a", "taste_pair_a", "sec_trend_MOVIE").map(::row),
        )
        assertEquals(
            listOf("because_you_watched_a", "taste_person_a", "sec_trend_MOVIE", "taste_pair_a"),
            spaced.map { it.id },
        )
        val onlyTaste = TasteShelves.spaced(listOf("taste_picks_a", "taste_person_a", "taste_pair_a").map(::row))
        assertEquals(2, onlyTaste.size)
    }

    @Test
    fun `Kids titles are filtered before anything is scored`() {
        val items = movies.map { if (it.tmdbId!! % 2 == 0) it.copy(certification = "R") else it.copy(certification = "PG") }
        val votes = listOf(up(1), up(3), up(5), up(2))
        assertEquals(3, profile(votes = votes, items = items, isKids = true).signalCount)
        val picks = build(votes = votes, items = items, isKids = true)
        assertFalse(picks.shelves.isEmpty())
        assertTrue(picks.shelves.all { shelf -> shelf.ids.all { it % 2 == 1 } })
        val shown = TasteShelves.rows(MediaType.MOVIE, build(votes = votes, items = movies), items, emptyList(), votes, isKids = true)
        assertTrue(shown.all { row -> row.ids().all { it % 2 == 1 } })
    }

    @Test
    fun `signals from before a reset no longer count`() {
        val votes = listOf(up(1, 5), up(2, 5), up(3, 5))
        assertTrue(profile(votes = votes, resetAtMs = now - day).isThin)
        assertEquals(1, profile(votes = votes + up(4, 0), resetAtMs = now - day).signalCount)
    }

    @Test
    fun `kept shelves are rebuilt once a day and survive the round trip`() {
        val picks = build()
        assertFalse(picks.isStale(now + day - 1))
        assertTrue(picks.isStale(now + day))
        assertEquals(picks, TastePicks.decode(picks.encode()))
        assertNull(TastePicks.decode(""))
        assertTrue(picks.encode().length < 2_000)
    }

    @Test
    fun `generic shelves are the same for any profile and Home keeps two taste shelves at most`() {
        val catalogue = movies + (101..140).map { vod(it, if (it % 2 == 0) crime else comedy, "SERIES", recs = "101,103,105,107,109") }
        val films = catalogue.filter { it.mediaType == "MOVIE" }
        val series = catalogue.filter { it.mediaType == "SERIES" }
        val votes = likesCrime + listOf(up(102, type = "SERIES"), up(104, type = "SERIES"), down(29))
        val strong = profile(votes = votes, items = catalogue)
        val tasteRows = listOf(MediaType.MOVIE to films, MediaType.SERIES to series).flatMap { (type, pool) ->
            val picks = TasteShelves.build(type, pool, strong, emptyList(), emptyList(), votes, nowEpochMs = now)
            TasteShelves.rows(type, picks, pool, emptyList(), votes)
        }
        val generic = Regex("popular_new_.*|new_rated_.*|new_seasons_.*|trending_.*|top_rated_.*|provider_.*|sec_.*")

        fun candidates(scorer: TasteScorer) = RowEngine.homeCandidates(
            gatedMovies = films, gatedSeries = series, vodByKey = catalogue.associateBy { it.itemKey },
            onAirCards = emptyList(), watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(),
            nowEpochMs = now, taste = scorer,
        ).map { it.row }.filter { generic.matches(it.id) }.associate { it.id to it.vodItems.map { card -> card.itemKey } }

        assertEquals(candidates(TasteScorer.NONE), candidates(TasteScorer(strong, catalogue)))
        assertTrue(candidates(TasteScorer.NONE).size > 5)

        fun discover(scorer: TasteScorer, shelves: List<ShelfRowModel>) = RowEngine.buildCatalogSectionFeed(
            mediaType = MediaType.MOVIE, subTab = CatalogSubTab.DISCOVER, items = films, categories = emptyList(),
            watchHistory = emptyList(), savedItems = emptyList(), nowEpochMs = now,
            taste = scorer, tasteRows = shelves,
        ).second
        val plain = discover(TasteScorer.NONE, emptyList())
        val tasted = discover(TasteScorer(strong, films), tasteRows)
        for (row in plain.filter { generic.matches(it.id) }) {
            assertEquals(row.vodItems, tasted.first { it.id == row.id }.vodItems, row.id)
        }
        assertTrue(tasted.first().id.startsWith("taste_picks_"))
        assertNoThreeTaste(tasted)

        val (_, home) = RowEngine.buildHomeFeed(
            movies = films, series = series, liveChannels = emptyList(), epgByChannelId = emptyMap(),
            watchHistory = emptyList(), savedItems = emptyList(), affinities = emptyMap(), nowEpochMs = now,
            taste = TasteScorer(strong, catalogue), tasteRows = tasteRows,
        )
        assertEquals(2, home.count { TasteKind.PICKS.owns(it) })
        assertNoThreeTaste(home)
    }

    private fun assertNoThreeTaste(rows: List<ShelfRowModel>) =
        assertTrue(rows.windowed(3).none { three -> three.all(TasteShelves::isTaste) }, rows.map { it.id }.toString())

    @Test
    fun `rare content tags outweigh common ones in the taste profile`() {
        val pool = (1..30).map { vod(it, "18", tags = "common") } +
            vod(31, "18", tags = "common,heist") +
            vod(32, "18", tags = "common,heist") +
            vod(33, "18", tags = "heist")
        val scorer = TasteScorer(profile(votes = listOf(up(31), up(32), up(1)), items = pool), pool)
        assertTrue(scorer.tag("heist") > scorer.tag("common"))
        assertTrue(scorer.match(pool[32]) > scorer.match(pool[0]))
    }
}
