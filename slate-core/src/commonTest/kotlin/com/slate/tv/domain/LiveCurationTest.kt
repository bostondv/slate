package com.slate.tv.domain

import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.LiveChannelEntity
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlinx.datetime.LocalDate

class LiveCurationTest {

    @Test
    fun `flags adult categories without catching ordinary words`() {
        assertTrue(LiveCuration.isAdult("× ADULT"))
        assertTrue(LiveCuration.isAdult("XXX"))
        assertFalse(LiveCuration.isAdult("› ENTERTAINMENT", "ADULT SWIM"))
        assertFalse(LiveCuration.isAdult("MX › PELICULAS"))
    }

    @Test
    fun `collapses regional feeds to one network key`() {
        assertEquals("abc", LiveCuration.networkKey("ABC EAST"))
        assertEquals("abc", LiveCuration.networkKey("US: ABC (WEST) HD"))
        assertEquals(0, LiveCuration.networkRank("ESPN 4K"))
        assertEquals(Int.MAX_VALUE, LiveCuration.networkRank("PPV EVENT 10"))
    }

    @Test
    fun `cleans decorated category names`() {
        assertEquals("SPORTS", LiveCuration.cleanCategoryName("› SPORTS"))
        assertEquals("LIVE", LiveCuration.cleanCategoryName("☄  LIVE"))
        assertEquals("MX › GENERAL", LiveCuration.cleanCategoryName("MX › GENERAL"))
    }

    @Test
    fun `placeholder guide entries do not count as a programme`() {
        val now = 1_000_000L
        val channel = LiveChannelEntity(
            channelKey = "1:live:1", playlistId = 1, streamId = "1", channelNum = 1,
            name = "4AM • WWE WRESTLEPALOOZA", categoryId = "c", categoryName = "☄  LIVE",
            logoUrl = "", epgChannelId = "ppv1", streamUrl = "http://x",
        )
        val placeholder = EpgProgrammeEntity(
            epgChannelId = "ppv1", title = "📺 PPV EVENT 10",
            description = "⚠️ Channel is assigned to EPG source, but no guide entries found.",
            startEpochMs = now - 60_000, endEpochMs = now + 60_000,
        )
        val card = RowEngine.toLiveCard(channel, listOf(placeholder), emptyMap(), now)
        assertFalse(card.hasGuide)
        assertEquals("4AM • WWE WRESTLEPALOOZA", card.nowTitle)
        assertEquals("", card.nowDescription)
        assertEquals("LIVE", card.categoryName)

        val real = placeholder.copy(title = "Live: College Football", description = "")
        assertTrue(RowEngine.toLiveCard(channel, listOf(real), emptyMap(), now).hasGuide)
    }

    @Test
    fun `episode titles drop the repeated series and code prefix`() {
        assertEquals("Truth", TitleNormalizer.cleanEpisodeTitle("Miraculous: Tales of Ladybug & Cat Noir - S04E01 - Truth", 1))
        assertEquals("Episode 3", TitleNormalizer.cleanEpisodeTitle("Show - S01E03", 3))
        assertEquals("Pilot", TitleNormalizer.cleanEpisodeTitle("Pilot", 1))
    }

    @Test
    fun `epoch day math matches java time`() {
        for (d in listOf("1970-01-01", "1999-09-20", "2000-02-29", "2024-12-31", "2026-03-01")) {
            assertEquals(LocalDate.parse(d).toEpochDays().toLong(), RankingEngine.parseEpochDay(d))
        }
        assertEquals(null, RankingEngine.parseEpochDay("2024"))
        val now = LocalDate.parse("2026-12-13").toEpochDays().toLong() * 86_400_000L + 5_000L
        assertEquals(10L, RankingEngine.daysSinceRelease("2026-12-03", 0, now))
    }
}
