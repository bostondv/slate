package com.slate.tv.domain

import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.VodItemEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KidsFilterTest {

    private fun makeVod(
        id: Int = 1,
        matchConfidence: Int = 2,
        certification: String = "G",
    ) = VodItemEntity(
        itemKey = "MOVIE:tmdb:$id",
        playlistId = 1L,
        mediaType = "MOVIE",
        tmdbId = if (matchConfidence > 0) id else null,
        matchConfidence = matchConfidence,
        title = "Item $id",
        normalizedTitle = "item $id",
        releaseYear = 2025,
        releaseDate = "2025-06-01",
        latestReleaseDate = "2025-06-01",
        categoryId = "1",
        categoryName = "Movies",
        posterUrl = "",
        backdropUrl = "",
        voteAverage = 7.5f,
        voteCount = 500,
        popularity = 50f,
        runtime = 95,
        genreIdsCsv = "16,10751",
        providerMask = ProviderBits.DISNEY_PLUS,
        microGenreMask = MicroGenreBits.FAMILY_MOVIE_NIGHT,
        recommendedIdsCsv = "",
        bestSourceId = "1:MOVIE:$id",
        bestQualityLabel = "1080p",
        sourceCount = 1,
        allSourcesAreCam = false,
        qualityScore = 10f,
        addedEpochSec = 1700000000L,
        certification = certification,
    )

    private fun makeChannel(key: String) = LiveChannelEntity(
        channelKey = key,
        playlistId = 1L,
        streamId = key.substringAfterLast(':'),
        channelNum = 1,
        name = "Channel $key",
        categoryId = "kids",
        categoryName = "Kids",
        logoUrl = "",
        epgChannelId = "",
        streamUrl = "http://x/live/$key.ts",
    )

    @Test
    fun `allows only high-confidence items with kid-safe certifications`() {
        for (cert in listOf("G", "PG", "TV-Y", "TV-Y7", "TV-G", "TV-PG", " g ", "tv-pg")) {
            assertTrue("Expected $cert to be allowed", KidsFilter.isSafeForKids(makeVod(matchConfidence = 2, certification = cert)))
        }
    }

    @Test
    fun `blocks unmatched medium-confidence unrated and mature certifications`() {
        assertFalse(KidsFilter.isSafeForKids(makeVod(matchConfidence = 0, certification = "G")))
        assertFalse(KidsFilter.isSafeForKids(makeVod(matchConfidence = 1, certification = "G")))
        assertFalse(KidsFilter.isSafeForKids(makeVod(matchConfidence = 2, certification = "")))
        assertFalse(KidsFilter.isSafeForKids(makeVod(matchConfidence = 2, certification = "   ")))
        for (blocked in listOf("PG-13", "R", "NC-17", "TV-14", "TV-MA", "NR", "UR", "UNRATED")) {
            assertFalse("Expected $blocked to be blocked", KidsFilter.isSafeForKids(makeVod(matchConfidence = 2, certification = blocked)))
        }
    }

    @Test
    fun `live tv in kids mode allows only explicitly approved channel keys`() {
        val disney = makeChannel("1:live:10")
        val news = makeChannel("1:live:20")

        assertFalse(KidsFilter.isSafeLiveForKids(disney, KidsLiveAllowlist()))
        assertTrue(KidsFilter.isSafeLiveForKids(disney, KidsLiveAllowlist(channelKeys = setOf("1:live:10"))))
        assertFalse(KidsFilter.isSafeLiveForKids(news, KidsLiveAllowlist(channelKeys = setOf("1:live:10"))))
    }
}
