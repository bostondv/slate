package com.slate.tv.domain

import com.slate.tv.data.db.NextEpisodeEntity
import com.slate.tv.data.db.UpcomingTitleEntity
import com.slate.tv.data.db.VodItemEntity
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.Test

class UpcomingShelvesTest {
    private val today = LocalDate.parse("2026-12-24") // a Thursday
    private val utc = TimeZone.of("UTC")

    private fun film(id: Int, date: String, score: Float = 1f, type: String = "MOVIE") = UpcomingTitleEntity(
        mediaType = type, tmdbId = id, title = "T$id", normalizedTitle = "t$id", releaseDate = date,
        releaseYear = date.take(4).toInt(), runtime = 100, genreIdsCsv = "", certification = "", posterUrl = "",
        backdropUrl = "", overview = "About T$id", company = "", score = score,
    )

    private fun show(id: Int, popularity: Float = 100f) = VodItemEntity(
        itemKey = "SERIES:tmdb:$id", playlistId = 1, mediaType = "SERIES", tmdbId = id, matchConfidence = 2,
        title = "S$id", normalizedTitle = "s$id", releaseYear = 2020, releaseDate = "", latestReleaseDate = "",
        categoryId = "1", categoryName = "c", posterUrl = "p$id", backdropUrl = "", voteAverage = 8f, voteCount = 1,
        popularity = popularity, runtime = 50, genreIdsCsv = "", providerMask = 0, microGenreMask = 0,
        recommendedIdsCsv = "", bestSourceId = "", bestQualityLabel = "4K", sourceCount = 3, allSourcesAreCam = false,
        qualityScore = 0f, addedEpochSec = 0,
    )

    private fun episode(id: Int, date: String, season: Int = 3, number: Int = 7, atMs: Long = 0) =
        NextEpisodeEntity(id, season, number, date, atMs, "Ep")

    private fun soon(
        upcoming: List<UpcomingTitleEntity>,
        ownedKeys: Set<String> = emptySet(),
        ownedNames: Set<Pair<String, Int>> = emptySet(),
        type: MediaType = MediaType.MOVIE,
        premieres: List<Pair<VodItemEntity, NextEpisodeEntity>> = emptyList(),
    ) = UpcomingShelves.comingSoon(type, upcoming, ownedKeys, ownedNames, premieres, today, utc)

    private fun ShelfRowModel.titles() = vodItems.map { it.title }

    @Test
    fun `day labels`() {
        fun label(date: String) = UpcomingShelves.dayLabel(LocalDate.parse(date), today)
        assertEquals("Today", label("2026-12-24"))
        assertEquals("Tomorrow", label("2026-12-25"))
        assertEquals("Saturday", label("2026-12-26"))
        assertEquals("Wednesday", label("2026-12-30"))
        assertEquals("December 31", label("2026-12-31"))
        assertEquals("November 18", label("2027-11-18"))
        assertEquals("Dec 18, 2027", label("2027-12-18"))
    }

    @Test
    fun `coming soon keeps the biggest of the next year and orders them by date`() {
        val minor = (1..25).map { film(it, "2027-01-${it.toString().padStart(2, '0')}", score = 1f) }
        val big = film(100, "2027-11-01", score = 99f)
        val row = soon(minor + big + film(101, "2026-12-23", 500f) + film(102, "2028-01-01", 500f))!!
        assertEquals(20, row.vodItems.size)
        assertEquals("T100", row.titles().last())
        assertEquals("November 1", row.vodItems.last().dateLabel)
        assertEquals(row.vodItems.map { it.itemKey }.distinct(), row.vodItems.map { it.itemKey })
        assertEquals("T1", row.titles().first())
        assertEquals("MOVIE:tmdb:1", row.vodItems.first().itemKey)
        assertEquals(0, row.vodItems.first().sourceCount)
    }

    @Test
    fun `coming soon leaves out what the playlist has by key or by name and year`() {
        val films = (1..6).map { film(it, "2027-02-0$it") }
        val row = soon(films, ownedKeys = setOf("MOVIE:tmdb:1"), ownedNames = setOf("t2" to 2027, "t3" to 1990))!!
        assertEquals(listOf("T3", "T4", "T5", "T6"), row.titles())
        assertNull(soon(films.take(4), ownedKeys = setOf("MOVIE:tmdb:1")), "fewer than four is no shelf")
    }

    @Test
    fun `series coming soon adds returning popular shows the playlist has`() {
        val new = (1..3).map { film(it, "2027-03-0$it", type = "SERIES") }
        val premieres = listOf(
            show(10) to episode(10, "2027-01-14", season = 4, number = 1),
            show(11) to episode(11, "2027-01-15", season = 1, number = 1), // a new show, not a return
            show(12) to episode(12, "2027-03-09", season = 4, number = 2), // mid season
            show(13, popularity = 3f) to episode(13, "2027-01-17", season = 4, number = 1),
            show(14) to episode(14, "2028-06-01", season = 4, number = 1),
        )
        val row = soon(new, type = MediaType.SERIES, premieres = premieres)!!
        assertEquals(listOf("S10", "T1", "T2", "T3", "S12"), row.titles())
        assertEquals("S4 E2 · March 9", row.vodItems.last().dateLabel)
        val card = row.vodItems.first()
        assertEquals("Season 4 · January 14", card.dateLabel)
        assertEquals("SERIES:tmdb:10", card.itemKey)
        assertEquals("", card.qualityBadge)
        assertEquals(0, card.sourceCount)
    }

    @Test
    fun `the shelf sits fourth or last on a short page and never alone`() {
        fun row(id: String) = ShelfRowModel(id, id, MediaType.MOVIE, 0, "", ShelfCardStyle.POSTER_2_3)
        val new = row("soon")
        fun ids(rows: List<ShelfRowModel>) = UpcomingShelves.placeComingSoon(rows, new).map { it.id }
        assertEquals(listOf("a", "b", "c", "soon", "d"), ids("abcd".map { row("$it") }))
        assertEquals(listOf("a", "soon"), ids(listOf(row("a"))))
        assertEquals(emptyList<String>(), ids(emptyList()))
    }

    @Test
    fun `an air time gives the day in the TV's zone`() {
        // 02:00 UTC on the 26th is the evening of the 25th in Toronto
        val atMs = Instant.parse("2026-12-26T02:00:00Z").toEpochMilliseconds()
        val next = episode(1, "2026-12-25", season = 23, atMs = atMs)
        assertEquals("Next episode · S23 E7 · Saturday, December 26", UpcomingShelves.nextEpisodeLabel(next, today, utc))
        assertEquals("Next episode · S23 E7 · Tomorrow", UpcomingShelves.nextEpisodeLabel(next, today, TimeZone.of("America/Toronto")))
        assertEquals("Next episode · S23 E7 · Thursday, January 7", UpcomingShelves.nextEpisodeLabel(episode(1, "2027-01-07", 23), today, utc))
        assertEquals("Next episode · S3 E7 · Today", UpcomingShelves.nextEpisodeLabel(episode(1, "2026-12-24"), today, utc))
        assertEquals("", UpcomingShelves.nextEpisodeLabel(episode(1, "2026-12-23"), today, utc))
    }

    @Test
    fun `a new season is named on the title page and listed a year ahead`() {
        val premiere = episode(1, "2027-05-07", season = 4, number = 1)
        assertEquals("Season 4 · Coming Friday, May 7", UpcomingShelves.nextEpisodeLabel(premiere, today, utc))
        val tomorrow = episode(1, "2026-12-25", season = 4, number = 1)
        assertEquals("Season 4 · Tomorrow", UpcomingShelves.nextEpisodeLabel(tomorrow, today, utc))
        val row = UpcomingShelves.comingUp(listOf(show(1)), listOf(premiere), today, utc)!!
        assertEquals("Season 4 · May 7", row.vodItems.single().dateLabel)
    }

    @Test
    fun `coming up is the next six weeks of followed shows soonest first`() {
        val row = UpcomingShelves.comingUp(
            series = listOf(show(1), show(2), show(3), show(4), show(5)),
            episodes = listOf(
                episode(1, "2027-01-07"),
                episode(2, "2026-12-24"),
                episode(3, "2027-02-07"), // day 45
                episode(4, "2027-02-08"),
                episode(5, "2026-12-23"),
            ),
            today = today,
            zone = utc,
        )!!
        assertEquals(listOf("S2", "S1", "S3"), row.titles())
        assertEquals(listOf("S3 E7 · Today", "S3 E7 · January 7", "S3 E7 · February 7"), row.vodItems.map { it.dateLabel })
        assertNull(UpcomingShelves.comingUp(listOf(show(1)), emptyList(), today, utc))
    }

    @Test
    fun `waiting titles list what is still to come first then what is out`() {
        val row = UpcomingShelves.waiting(
            MediaType.MOVIE,
            listOf(film(1, "2027-05-01"), film(2, "2026-10-01"), film(3, "2026-12-25"), film(4, "2027-01-01", type = "SERIES")),
            today,
        )!!
        assertEquals(listOf("T3", "T1", "T2"), row.titles())
        assertEquals(listOf("Tomorrow", "May 1", "Not added yet"), row.vodItems.map { it.dateLabel })
        assertEquals("Movies coming soon", row.title)
        assertNull(UpcomingShelves.waiting(MediaType.SERIES, emptyList(), today))
    }
}
