package com.slate.tv.domain

import com.slate.tv.data.db.TmdbCatalogEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogMatcherTest {

    private fun catalogEntry(
        tmdbId: Int,
        mediaType: String = "MOVIE",
        title: String,
        year: Int,
        popularity: Float = 50f,
        voteCount: Int = 500,
    ): TmdbCatalogEntity {
        return TmdbCatalogEntity(
            tmdbId = tmdbId,
            mediaType = mediaType,
            canonicalTitle = title,
            normalizedTitle = TitleNormalizer.normalizeTitle(title),
            releaseDate = "$year-05-01",
            latestReleaseDate = "$year-05-01",
            releaseYear = year,
            runtime = 120,
            popularity = popularity,
            voteAverage = 7.8f,
            voteCount = voteCount,
            genreIdsCsv = "878,12",
            providerMask = ProviderBits.NETFLIX,
            microGenreMask = MicroGenreBits.TRENDING_WEEK,
            certification = "PG-13",
            posterPath = "/poster_$tmdbId.jpg",
            backdropPath = "/backdrop_$tmdbId.jpg",
            recommendedIdsCsv = "",
        )
    }

    @Test
    fun `tiered matching handles high medium unmatched and bad tmdb ids`() {
        val catalog = listOf(
            catalogEntry(693134, "MOVIE", "Dune: Part Two", 2024, popularity = 400f, voteCount = 4500),
            catalogEntry(11, "MOVIE", "Dune", 1984, popularity = 25f, voteCount = 1200),
            catalogEntry(438631, "MOVIE", "Dune", 2021, popularity = 180f, voteCount = 9000),
            catalogEntry(27205, "MOVIE", "Inception", 2010, popularity = 150f, voteCount = 35000),
            catalogEntry(1396, "SERIES", "Breaking Bad", 2008, popularity = 220f, voteCount = 13000),
        )
        val matcher = CatalogMatcher(catalog)

        // HIGH via provider tmdbId + loose token overlap
        val byId = matcher.matchSingle("MOVIE", "EN - Dune Part 2", providerTmdbId = 693134)
        assertEquals(CatalogMatcher.CONFIDENCE_HIGH, byId.confidence)
        assertEquals(693134, byId.catalog?.tmdbId)

        // Reject bogus provider tmdbId (points to Inception, title is Breaking Bad) and match correctly
        val wrongId = matcher.matchSingle("MOVIE", "Dune: Part Two (2024)", providerTmdbId = 27205)
        assertEquals(CatalogMatcher.CONFIDENCE_HIGH, wrongId.confidence)
        assertEquals(693134, wrongId.catalog?.tmdbId)

        // HIGH via exact (normalizedTitle, year) disambiguating 1984 vs 2021 Dune
        val dune1984 = matcher.matchSingle("MOVIE", "Dune (1984)", providerTmdbId = null)
        assertEquals(CatalogMatcher.CONFIDENCE_HIGH, dune1984.confidence)
        assertEquals(11, dune1984.catalog?.tmdbId)

        // MEDIUM via single dominant candidate when year omitted
        val duneDominant = matcher.matchSingle("MOVIE", "Dune 4K")
        assertEquals(CatalogMatcher.CONFIDENCE_MEDIUM, duneDominant.confidence)
        assertEquals(438631, duneDominant.catalog?.tmdbId)

        // MEDIUM for unique series
        val seriesMatch = matcher.matchSingle("SERIES", "Breaking Bad 1080p")
        assertEquals(CatalogMatcher.CONFIDENCE_MEDIUM, seriesMatch.confidence)
        assertEquals(1396, seriesMatch.catalog?.tmdbId)

        // UNMATCHED
        val unmatched = matcher.matchSingle("MOVIE", "Completely Unknown Wedding Video 2024")
        assertEquals(CatalogMatcher.CONFIDENCE_UNMATCHED, unmatched.confidence)
        assertNull(unmatched.catalog)
    }

    @Test
    fun `collapses duplicate provider entries and ranks sources properly`() {
        val catalog = listOf(
            catalogEntry(693134, "MOVIE", "Dune: Part Two", 2024, popularity = 400f, voteCount = 4500),
        )
        val matcher = CatalogMatcher(catalog)

        val entries = listOf(
            RawProviderVodEntry("101", "MOVIE", "FR - Dune: Part Two (2024) 4K HDR", "mkv", "http://x/101.mkv", "", "1", "Movies"),
            RawProviderVodEntry("102", "MOVIE", "EN - Dune: Part Two (2024) CAM", "mp4", "http://x/102.mp4", "", "1", "Movies"),
            RawProviderVodEntry("103", "MOVIE", "EN - Dune: Part Two (2024) 1080p", "mp4", "http://x/103.mp4", "", "1", "Movies"),
            RawProviderVodEntry("104", "MOVIE", "EN - Dune: Part Two (2024) 4K HDR", "mkv", "http://x/104.mkv", "", "1", "Movies"),
            RawProviderVodEntry("105", "MOVIE", "Dune: Part Two (2024) 720p", "mp4", "http://x/105.mp4", "", "1", "Movies"),
        )

        val result = matcher.matchAndCollapse(
            playlistId = 1L,
            entries = entries,
            preferredLanguage = "EN",
        )

        assertEquals(1, result.items.size)
        assertEquals(5, result.sources.size)

        val item = result.items.single()
        assertEquals("MOVIE:tmdb:693134", item.itemKey)
        assertEquals(5, item.sourceCount)
        assertFalse(item.allSourcesAreCam)
        assertEquals("4K HDR", item.bestQualityLabel)
        assertEquals("1:MOVIE:104", item.bestSourceId)
        assertTrue(item.posterUrl.endsWith("/poster_693134.jpg"))
        assertTrue(item.backdropUrl.endsWith("/backdrop_693134.jpg"))

        // Verify exact source rank order: EN 4K HDR -> EN 1080p -> EN CAM -> untagged 720p -> FR 4K HDR
        val rankedIds = result.sources.sortedBy { it.sourceRank }.map { it.streamId }
        assertEquals(listOf("104", "103", "102", "105", "101"), rankedIds)
    }

    @Test
    fun `marks allSourcesAreCam when only cam sources exist`() {
        val catalog = listOf(
            catalogEntry(999, "MOVIE", "Some New Release", 2026),
        )
        val matcher = CatalogMatcher(catalog)
        val result = matcher.matchAndCollapse(
            playlistId = 1L,
            entries = listOf(
                RawProviderVodEntry("1", "MOVIE", "EN - Some New Release (2026) HDCAM", "mp4", "http://x/1.mp4", "", "1", "New"),
                RawProviderVodEntry("2", "MOVIE", "Some New Release (2026) TS", "mp4", "http://x/2.mp4", "", "1", "New"),
            ),
            preferredLanguage = "EN",
        )
        assertTrue(result.items.single().allSourcesAreCam)
    }
}
