package com.slate.tv.domain

import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.VodItemEntity
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SimilarTitlesTest {
    private val now = Instant.parse("2026-12-01T00:00:00Z").toEpochMilliseconds()

    private fun vod(
        id: Int,
        genres: String = "",
        recs: String = "",
        votes: Int = 500,
        rating: Float = 7f,
        type: String = "MOVIE",
        tags: String = "",
    ) = VodItemEntity(
        itemKey = "$type:tmdb:$id", playlistId = 1, mediaType = type, tmdbId = id, matchConfidence = 2,
        title = "Title $id", normalizedTitle = "title $id", releaseYear = 2015, releaseDate = "2015-01-01",
        latestReleaseDate = "2015-01-01", categoryId = "", categoryName = "", posterUrl = "", backdropUrl = "",
        voteAverage = rating, voteCount = votes, popularity = 10f, runtime = 100, genreIdsCsv = genres,
        providerMask = 0, microGenreMask = 0, recommendedIdsCsv = recs, bestSourceId = "", bestQualityLabel = "",
        sourceCount = 1, allSourcesAreCam = false, qualityScore = 0f, addedEpochSec = 0, tagsCsv = tags,
    )

    private fun scorerFor(liked: List<VodItemEntity>, pool: List<VodItemEntity>) = TasteScorer(
        TasteProfile.build(
            emptyList(), liked.map { SavedItemEntity(1, it.itemKey, it.mediaType, now) }, emptyList(), liked,
            nowEpochMs = now,
        ),
        pool,
    )

    private fun added(
        title: VodItemEntity,
        pool: List<VodItemEntity>,
        shown: List<String> = emptyList(),
        shared: Map<Int, Int> = emptyMap(),
        disliked: Set<String> = emptySet(),
        scorer: TasteScorer = TasteScorer.NONE,
    ) = SimilarTitles.added(title, shown, pool, shared, disliked, scorer, now).map { it.tmdbId }

    @Test
    fun onlySimilarTitlesAreAddedClosestFirst() {
        val title = vod(1, "80,53")
        val pool = listOf(
            title,
            vod(2, "80,53"),
            vod(3, "35"),
            vod(4, recs = "1"),
            vod(5, "80,53", recs = "1"),
            vod(6, "80"),
            vod(7),
            vod(8, "80,53", type = "SERIES"),
        )
        assertEquals(listOf<Int?>(5, 4, 2, 7), added(title, pool, shared = mapOf(7 to 2)))
        // One lone genre, or one person, is not enough; nothing else fills the row
        assertEquals(emptyList<Int?>(), added(title, listOf(vod(6, "80"), vod(9)), shared = mapOf(9 to 1)))
    }

    @Test
    fun whatIsShownOrTurnedDownIsNotAddedAndTheRowStopsAtFifteen() {
        val title = vod(1, "80,53")
        val pool = (2..30).map { vod(it, "80,53") }
        val shown = listOf("MOVIE:tmdb:2", "MOVIE:tmdb:3")
        val ids = added(title, pool, shown = shown, disliked = setOf("MOVIE:tmdb:4"))
        assertEquals(13, ids.size)
        assertTrue(ids.none { it in setOf(2, 3, 4) })
        assertEquals(emptyList<Int?>(), added(title, pool, shown = List(15) { "MOVIE:tmdb:${100 + it}" }))
    }

    @Test
    fun tasteOrdersNearTiesOnly() {
        val title = vod(1, "80,53")
        val western = (20..22).map { vod(it, "37") }
        val closer = vod(2, "80,53", recs = "1")
        val plain = vod(3, "80,53")
        val liked = vod(4, "80,53,37")
        val favourite = vod(5, "80,53", rating = 6f)
        val pool = listOf(closer, plain, favourite) + western
        // Same genres as the title: taste (their catalogue id is listed by a saved one) decides
        val saved = (30..32).map { vod(it, "99", recs = "5") }
        assertEquals(listOf<Int?>(2, 5, 3), added(title, pool, scorer = scorerFor(saved, pool + saved)))
        assertEquals(listOf<Int?>(2, 3, 5), added(title, pool))
        // A favourite genre can't bring in a title that isn't like this one
        val fan = scorerFor(listOf(liked) + western, pool + liked)
        assertTrue(added(title, pool, scorer = fan).none { it in 20..22 })
    }

    @Test
    fun theNudgeIsSmallAndLeavesAThinProfileAlone() {
        val items = (1..100).map { vod(it, if (it % 2 == 0) "80" else "35") }
        assertEquals(items, TasteScorer.NONE.nudged(items) { it })
        val nudged = scorerFor(items.filter { it.genreIdsCsv == "80" }.take(5), items).nudged(items) { it }
        assertEquals(items.toSet(), nudged.toSet())
        assertTrue(nudged != items)
        nudged.forEachIndexed { index, item -> assertTrue(kotlin.math.abs(items.indexOf(item) - index) <= 10) }
    }

    @Test
    fun tagsLiftTheClosestMatchAmongTitlesSharingTheSameGenres() {
        val title = vod(1, "80,53", tags = "heist,small town")
        // Many crime thrillers with higher ratings share only the genres.
        val genericPeers = (2..10).map { vod(it, "80,53", rating = 9f, votes = 5000) }
        val tagMatch = vod(11, "80,53", rating = 6.5f, votes = 300, tags = "heist,small town")
        val partialMatch = vod(12, "80,53", rating = 6.5f, votes = 300, tags = "heist,espionage")
        val pool = listOf(title) + genericPeers + listOf(partialMatch, tagMatch)
        val result = added(title, pool)
        assertEquals(11, result[0])
        assertEquals(12, result[1])
    }
}
