package com.slate.tv.domain

import com.slate.tv.data.db.VodItemEntity
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServiceShelvesTest {
    private val now = Instant.parse("2026-12-01T00:00:00Z").toEpochMilliseconds()
    private val netflix = ProviderBits.MAJOR_PROVIDERS.first { it.bit == ProviderBits.NETFLIX }

    private fun vod(
        id: Int,
        type: String = "MOVIE",
        released: String = "2015-01-01",
        latest: String = released,
        genres: String = "",
        votes: Int = 500,
        rating: Float = 7f,
        popularity: Float = 50f,
        mask: Long = ProviderBits.NETFLIX,
        cam: Boolean = false,
    ) = VodItemEntity(
        itemKey = "$type:tmdb:$id", playlistId = 1, mediaType = type, tmdbId = id, matchConfidence = 2,
        title = "Title $id", normalizedTitle = "title $id", releaseYear = released.take(4).toInt(),
        releaseDate = released, latestReleaseDate = latest, categoryId = "", categoryName = "", posterUrl = "",
        backdropUrl = "b$id", voteAverage = rating, voteCount = votes, popularity = popularity, runtime = 100,
        genreIdsCsv = genres, providerMask = mask, microGenreMask = 0, recommendedIdsCsv = "", bestSourceId = "",
        bestQualityLabel = "", sourceCount = 1, allSourcesAreCam = cam, qualityScore = 0f, addedEpochSec = 0,
    )

    private fun build(items: List<VodItemEntity>, type: MediaType = MediaType.MOVIE, comingSoon: ShelfRowModel? = null) =
        ServiceShelves.build(type, netflix, items, now, comingSoon = comingSoon)

    private fun ServiceFeed.shelf(id: String) = shelves.firstOrNull { it.id.endsWith("_$id") }
    private fun ShelfRowModel.ids() = vodItems.map { it.tmdbId }

    @Test
    fun newPremieresAndNewSeasonsAreSeparate() {
        val premieres = (1..3).map { vod(it, "SERIES", released = "2026-0$it-01") }
        val returning = (4..6).map { vod(it, "SERIES", latest = "2026-1${it - 4}-01") }
        val feed = build(premieres + returning, MediaType.SERIES)

        assertEquals(listOf<Int?>(3, 2, 1), feed.shelf("new")!!.ids())
        assertEquals(listOf<Int?>(6, 5, 4), feed.shelf("seasons")!!.ids())
        assertEquals("New seasons on Netflix", feed.shelf("seasons")!!.title)
        assertTrue(feed.shelves.all { it.mediaType == MediaType.SERIES })
    }

    @Test
    fun aShelfWithFewerThanThreeTitlesIsLeftOut() {
        val soon = ShelfRowModel(
            "soon_MOVIE", "Coming soon", MediaType.MOVIE, 0, "", ShelfCardStyle.POSTER_2_3,
            vodItems = listOf(RowEngine.toMediaCard(vod(9)), RowEngine.toMediaCard(vod(10))),
        )
        val items = listOf(vod(1, released = "2026-05-01"), vod(2, released = "2026-06-01"), vod(3, votes = 100))
        val feed = build(items, comingSoon = soon)

        // Two premieres, two with enough votes to rank as top rated, two coming
        assertEquals(listOf("svc_netflix_MOVIE_popular"), feed.shelves.map { it.id })
    }

    @Test
    fun popularFadesPopularityWithAgeForMoviesAndSeries() {
        val recentMovie = vod(1, "MOVIE", released = "2026-10-01", popularity = 50f)
        val oldMovie = vod(2, "MOVIE", released = "2018-01-01", popularity = 300f)
        val lowRatedRecent = vod(3, "MOVIE", released = "2026-11-01", popularity = 500f, rating = 4f, votes = 1000)
        val fillerMovie = vod(4, "MOVIE", released = "2015-01-01", popularity = 10f)
        val moviePop = build(listOf(oldMovie, recentMovie, lowRatedRecent, fillerMovie), MediaType.MOVIE)
            .shelf("popular")!!.ids()
        assertEquals(listOf<Int?>(1, 2, 4), moviePop)

        val recentSeries = vod(11, "SERIES", released = "2019-01-01", latest = "2026-10-01", popularity = 50f)
        val oldSeries = vod(12, "SERIES", released = "2018-01-01", latest = "", popularity = 300f)
        val fillerSeries = vod(13, "SERIES", released = "2015-01-01", latest = "2015-06-01", popularity = 10f)
        val seriesPop = build(listOf(oldSeries, recentSeries, fillerSeries), MediaType.SERIES)
            .shelf("popular")!!.ids()
        assertEquals(listOf<Int?>(11, 12, 13), seriesPop)
    }

    @Test
    fun onlyTheServicesOwnTitlesAndNoCamsOrPoorOnesAreSuggested() {
        val good = (1..3).map { vod(it, popularity = it.toFloat()) }
        val others = listOf(
            vod(4, mask = ProviderBits.HULU), vod(5, "SERIES"), vod(6, cam = true), vod(7, rating = 3f, votes = 1000),
        )
        val feed = build(good + others)

        assertEquals(listOf<Int?>(3, 2, 1), feed.shelf("popular")!!.ids())
        assertEquals(setOf<Int?>(1, 2, 3, 6, 7), feed.all.map { it.tmdbId }.toSet())
    }

    @Test
    fun theThreeRichestGenresWithFiveTitlesGetShelves() {
        var id = 0
        fun genre(genreId: Int, count: Int) = List(count) { vod(++id, genres = "$genreId") }
        val feed = build(genre(18, 8) + genre(35, 7) + genre(878, 6) + genre(99, 5) + genre(27, 4))
        val titles = feed.shelves.filter { "_genre_" in it.id }.map { it.title }

        assertEquals(listOf("Drama on Netflix", "Comedy on Netflix", "Sci-Fi on Netflix"), titles)
        assertNull(build(List(4) { vod(it + 1, genres = "27") }).shelf("genre_27"))
    }

    @Test
    fun browseAllCountsEveryTitle() {
        val items = (1..25).map { vod(it, released = "2026-05-01") } + vod(26, rating = 0f, votes = 0)
        val feed = build(items)

        assertEquals(26, feed.all.size)
        assertEquals(20, feed.shelf("new")!!.vodItems.size)
    }

    @Test
    fun companiesStandForTheirService() {
        assertEquals(ProviderBits.NETFLIX, ProviderBits.ofCompany("Netflix"))
        assertEquals(ProviderBits.PRESTIGE_CABLE, ProviderBits.ofCompany("Showtime (US)"))
        assertEquals(0L, ProviderBits.ofCompany("Some Studio"))
    }

    @Test
    fun picksFollowNewAndLeaveTheOtherShelvesAsTheyWere() {
        val items = (1..6).map { vod(it, released = "2026-05-0$it") }
        val picks = ShelfRowModel(
            "taste_picks_MOVIE", "Picks for You", MediaType.MOVIE, 0, "", ShelfCardStyle.POSTER_2_3,
            vodItems = items.take(4).map { RowEngine.toMediaCard(it) },
        )
        val plain = build(items)
        val own = ServiceShelves.build(MediaType.MOVIE, netflix, items, now, picks = picks)
        assertEquals("Picks for You on Netflix", own.shelves[1].title)
        assertEquals(plain.shelves, own.shelves.filterNot { it.id.endsWith("_picks") })

        // No New shelf: still not the first row, and never the only one
        val old = (1..6).map { vod(it) }
        assertEquals(1, ServiceShelves.build(MediaType.MOVIE, netflix, old, now, picks = picks).shelves
            .indexOfFirst { it.id.endsWith("_picks") })
        assertTrue(ServiceShelves.build(MediaType.MOVIE, netflix, old.take(1), now, picks = picks).shelves.isEmpty())
    }
}
