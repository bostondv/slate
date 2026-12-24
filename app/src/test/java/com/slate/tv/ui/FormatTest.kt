package com.slate.tv.ui

import com.slate.tv.ui.components.cleanEpisodeLabel
import com.slate.tv.ui.components.cleanSynopsis
import com.slate.tv.ui.components.displayRowTitle
import com.slate.tv.ui.components.formatRuntime
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun runtimeReadsInHoursAndMinutes() {
        assertEquals("2h 46m", formatRuntime(166))
        assertEquals("46m", formatRuntime(46))
        assertEquals("2h", formatRuntime(120))
        assertEquals("", formatRuntime(0))
    }

    @Test
    fun synopsisLosesProviderNotesAndTrailingDots() {
        assertEquals("A heist goes wrong", cleanSynopsis("A heist goes wrong.. ¤ Category: Films"))
        assertEquals("Line one\nLine two", cleanSynopsis("Line one ¤ Year: 2024\nLine two…"))
        assertEquals("Ends once.", cleanSynopsis("Ends once."))
    }

    @Test
    fun episodeLabelsAreShortAndNotDoubled() {
        assertEquals("S1 E5 · Pilot", cleanEpisodeLabel("S01E05 · S01E05 · Pilot"))
        assertEquals("S2 E14", cleanEpisodeLabel("S2 E14"))
        assertEquals("", cleanEpisodeLabel("Movie"))
    }

    @Test
    fun rowTitlesAreSentenceCase() {
        assertEquals("New series on HBO & Max", displayRowTitle("New on HBO & Max · Series"))
        assertEquals("Trending movies", displayRowTitle("Trending Movies"))
        assertEquals("Popular series", displayRowTitle("Popular Series"))
        assertEquals("FR | Films 4K", displayRowTitle("FR | Films 4K"))
    }

    @Test
    fun rowEngineLabelsAreShownInSentenceCaseAndHours() {
        assertEquals("2h 31m", com.slate.tv.ui.components.displayLength("151m"))
        assertEquals("Series", com.slate.tv.ui.components.displayLength("Series"))
        assertEquals("Play", com.slate.tv.ui.components.displayPlayLabel("Play Movie"))
        assertEquals("Because you watched Heat", com.slate.tv.ui.components.displayRowTitle("Because You Watched Heat"))
    }
}
