package com.slate.tv.ui.components

import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.TitleState
import com.slate.tv.ui.screens.watchedLabel
import org.junit.Assert.assertEquals
import org.junit.Test

class CardMenuTest {
    private val card = MediaCardModel(
        itemKey = "k", mediaType = MediaType.MOVIE, tmdbId = null, title = "t", year = 2000, rating = 1f, runtime = 1,
        posterUrl = "", backdropUrl = "", qualityBadge = "", sourceCount = 1,
    )
    private val state = TitleState("t", MediaType.MOVIE, isSaved = false, vote = 0, isWatched = false, canResume = true)

    private fun labels(shelf: CardShelf, state: TitleState?) =
        cardActions(CardMenuTarget(card, shelf, false), state, {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}).map { it.label }

    @Test
    fun `menus by shelf, and none of play or watched for a title the playlist lacks`() {
        assertEquals(listOf("Open", "Mark as watched", "Remove from Continue Watching"), labels(CardShelf.CONTINUE, state))
        assertEquals(listOf("Resume", "Save", "Mark as watched", "Thumbs up", "Thumbs down"), labels(CardShelf.OTHER, state))
        assertEquals(listOf("Open"), labels(CardShelf.OTHER, null))
        val coming = state.copy(isUpcoming = true, canRemind = true)
        assertEquals(listOf("Remind me", "Open", "Save"), labels(CardShelf.OTHER, coming))
        assertEquals(listOf("Reminder set", "Open", "Saved"), labels(CardShelf.SAVED, coming.copy(isSaved = true, isReminded = true)))
        assertEquals(listOf("Dismiss reminder", "Open", "Save"), labels(CardShelf.REMINDED, coming.copy(isReminded = true)))
        // A show with a new season on the way
        assertEquals(
            listOf("Resume", "Remind me", "Save", "Mark as watched", "Thumbs up", "Thumbs down"),
            labels(CardShelf.OTHER, state.copy(canRemind = true)),
        )
        assertEquals(listOf("Open", "Remove from Continue Watching"), labels(CardShelf.CONTINUE, coming))
        assertEquals(listOf("Open", "Remove from Continue Watching"), labels(CardShelf.CONTINUE, null))
    }

    @Test
    fun `an episode's mark says what it will do`() {
        fun episodes(vararg watched: Boolean) = watched.mapIndexed { i, done ->
            EpisodeModel("e$i", 1, i + 1, "", "", "", "", "", completed = done)
        }
        fun label(list: List<EpisodeModel>, index: Int) = watchedLabel(list[index], list)
        assertEquals("Mark as watched", label(episodes(true, false, false), 1))
        assertEquals("Mark all up to here as watched", label(episodes(false, false, false), 2))
        assertEquals("Mark as not watched", label(episodes(true, true, false), 1))
        assertEquals("Mark as not watched from here", label(episodes(true, true, true), 1))
    }
}
