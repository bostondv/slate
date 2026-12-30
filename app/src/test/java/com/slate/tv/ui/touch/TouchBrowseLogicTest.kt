package com.slate.tv.ui.touch

import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.ui.screens.episodeActions
import com.slate.tv.ui.screens.playLabel
import com.slate.tv.ui.screens.startSeason
import com.slate.tv.ui.screens.titleFacts
import org.junit.Assert.assertEquals
import org.junit.Test

internal fun card(
    title: String,
    type: MediaType = MediaType.MOVIE,
    year: Int = 2024,
    rating: Float = 7.5f,
    runtime: Int = 100,
    progress: Float = 0f,
    episodeLabel: String = "",
) = MediaCardModel(
    itemKey = "$type:$title", mediaType = type, tmdbId = null, title = title, year = year, rating = rating,
    runtime = runtime, posterUrl = "", backdropUrl = "", qualityBadge = "", sourceCount = 1,
    progressFraction = progress, episodeLabel = episodeLabel,
)

internal fun episode(number: Int, season: Int = 2, progress: Float = 0f, done: Boolean = false) = EpisodeModel(
    "s${season}e$number", season, number, "Episode $number", "", "46m", "", "", progress, done,
)

class TouchBrowseLogicTest {

    @Test
    fun aContinueCardSaysTheEpisodeAndWhatIsLeft() {
        val series = card("Show", MediaType.SERIES, runtime = 46, progress = 0.5f, episodeLabel = "S02 E04 · Cold Axle")
        assertEquals("S2 E4" to "23m left", continueCaption(series))
        assertEquals("Next · S2 E5" to null, continueCaption(series.copy(episodeLabel = "Next · S2 E5 · Yard", runtime = 0)))
        assertEquals("Movie" to "50m left", continueCaption(card("Film", progress = 0.5f)))
        assertEquals("Movie" to null, continueCaption(card("Film", runtime = 0)))
    }

    @Test
    fun gridsSortByYearRatingOrName() {
        val cards = listOf(card("b", year = 2020, rating = 9f), card("C", year = 2024, rating = 5f), card("a", year = 2024, rating = 7f))
        fun titles(sort: CatalogSort) = sortCards(cards, sort).map { it.title }
        assertEquals(listOf("C", "a", "b"), titles(CatalogSort.NEWEST))
        assertEquals(listOf("b", "a", "C"), titles(CatalogSort.RATING))
        assertEquals(listOf("a", "b", "C"), titles(CatalogSort.TITLE))
        assertEquals(listOf("b", "C", "a"), titles(CatalogSort.PLAYLIST))
    }

    @Test
    fun anEpisodeSaysWhetherItWasWatchedAndWhereItsDownloadIs() {
        assertEquals("46m", episodeLine(episode(1), null))
        assertEquals("Watched", episodeLine(episode(1, done = true), null))
        assertEquals("23m left", episodeLine(episode(1, progress = 0.5f), null))
        val saving = DownloadEntity(
            itemKey = "k", mediaType = "SERIES", playlistId = 1, streamId = "1", streamUrl = "", title = "",
            storageId = "", fileName = "", bytesDownloaded = 62, totalBytes = 100, state = "DOWNLOADING", createdAtMs = 0,
        )
        assertEquals("46m · Downloading 62%", episodeLine(episode(1), saving))
        assertEquals("46m", episodeLine(episode(1), saving.copy(state = "DOWNLOADED")))
        assertEquals("Downloading", downloadActionLabel(saving))
        assertEquals("Retry", downloadActionLabel(saving.copy(state = "FAILED")))
        assertEquals("Download", downloadActionLabel(null))
    }

    @Test
    fun aTitlePageSaysWhatPlayWillDo() {
        val model = TitleDetailModel(
            card = card("Show", MediaType.SERIES), overview = "", cast = emptyList(), genres = listOf("Drama"),
            certification = "TV-14", isSaved = false, sources = emptyList(),
            seasons = mapOf(1 to listOf(episode(1, season = 1)), 2 to listOf(episode(4, progress = 0.5f))),
            resumeEpisodeId = "s2e4", resumePositionMs = 23 * 60_000L,
        )
        val resume = model.seasons.getValue(2).first()
        assertEquals(2, startSeason(model))
        assertEquals("Resume S2 E4 · 23m left", playLabel(model, resume))
        assertEquals("2024 · 2 seasons · TV-14 · Drama", titleFacts(model))
        assertEquals("Play", playLabel(model.copy(resumePositionMs = 0, resumeEpisodeId = ""), null))
    }

    @Test
    fun anEpisodeMenuPlaysMarksAndDownloads() {
        val rows = episodeActions(episode(1), listOf(episode(1)), {}, {}, emptyList())
        assertEquals(listOf("Play", "Mark as watched"), rows.map { it.label })
    }
}
