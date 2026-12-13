package com.slate.tv.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleNormalizerTest {

    @Test
    fun `strips provider prefixes and extracts language and quality`() {
        val info = TitleNormalizer.parse("EN - Dune: Part Two (2024) [4K HDR]")
        assertEquals("Dune: Part Two", info.cleanTitle)
        assertEquals("dune part 2", info.normalizedTitle)
        assertEquals(2024, info.year)
        assertEquals("4K HDR", info.qualityLabel)
        assertEquals("EN", info.languageTag)
        assertFalse(info.isCam)

        val nf = TitleNormalizer.parse("NF - Stranger Things (2016) 1080p")
        assertEquals("stranger things", nf.normalizedTitle)
        assertEquals(2016, nf.year)
        assertEquals("1080p", nf.qualityLabel)
        assertEquals("", nf.languageTag)

        val piped = TitleNormalizer.parse("US | Oppenheimer (2023) 4K")
        assertEquals("oppenheimer", piped.normalizedTitle)
        assertEquals(2023, piped.year)
        assertEquals("4K", piped.qualityLabel)
        assertEquals("EN", piped.languageTag)

        val colon = TitleNormalizer.parse("UK: Paddington III 2024 720p")
        assertEquals("paddington 3", colon.normalizedTitle)
        assertEquals(2024, colon.year)
        assertEquals("720p", colon.qualityLabel)
        assertEquals("EN", colon.languageTag)

        val multi = TitleNormalizer.parse("Paddington III 2024 [MULTI] 720p")
        assertEquals("paddington 3", multi.normalizedTitle)
        assertEquals("MULTI", multi.languageTag)

        val itColon = TitleNormalizer.parse("It: Chapter Two (2019) 1080p")
        assertEquals("it chapter 2", itColon.normalizedTitle)
        assertEquals(2019, itColon.year)
    }

    @Test
    fun `detects CAM and rip tags accurately`() {
        val variants = listOf(
            "Deadpool & Wolverine (2024) HDCAM",
            "Gladiator II 2024 CAM",
            "Movie Title [HDTS]",
            "Movie Title (2024) TELESYNC",
            "Some Movie 2024 SCREENER",
            "Another Movie (2024) TS",
            "Indie Film [TC]",
        )
        for (raw in variants) {
            val parsed = TitleNormalizer.parse(raw)
            assertTrue("Expected isCam=true for $raw", parsed.isCam)
            assertEquals("CAM", parsed.qualityLabel)
        }

        // Words containing 'cam' or 'ts' inside normal title words must not trigger CAM
        val clean = TitleNormalizer.parse("Camille Claudel (1988) 1080p")
        assertFalse(clean.isCam)
        assertEquals("1080p", clean.qualityLabel)
    }

    @Test
    fun `preserves numeric titles and normalizes roman numerals and punctuation`() {
        val nineteen17 = TitleNormalizer.parse("4K - 1917 (2019) [4K]")
        assertEquals("1917", nineteen17.normalizedTitle)
        assertEquals(2019, nineteen17.year)

        val bare1917 = TitleNormalizer.parse("1917")
        assertEquals("1917", bare1917.normalizedTitle)
        assertNull(bare1917.year)

        val bladeRunner = TitleNormalizer.parse("Blade Runner 2049 (2017) 1080p")
        assertEquals("blade runner 2049", bladeRunner.normalizedTitle)
        assertEquals(2017, bladeRunner.year)

        val us = TitleNormalizer.parse("Us (2019) 1080p")
        assertEquals("us", us.normalizedTitle)
        assertEquals(2019, us.year)

        assertEquals("godfather part 2", TitleNormalizer.normalizeTitle("The Godfather: Part II"))
        assertEquals("walking dead", TitleNormalizer.normalizeTitle("The Walking Dead"))
        assertEquals("simpsons", TitleNormalizer.normalizeTitle("The Simpsons"))
        assertEquals("schindlers list", TitleNormalizer.normalizeTitle("Schindler's List"))
        assertEquals("fast and furious", TitleNormalizer.normalizeTitle("Fast & Furious"))
        assertEquals("amelie", TitleNormalizer.normalizeTitle("Amélie"))
    }
}
