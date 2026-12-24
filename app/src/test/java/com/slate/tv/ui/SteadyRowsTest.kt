package com.slate.tv.ui

import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.ui.components.SteadyRows
import org.junit.Assert.assertEquals
import org.junit.Test

class SteadyRowsTest {
    private fun card(key: String, quality: String = "") = MediaCardModel(
        itemKey = key, mediaType = MediaType.MOVIE, tmdbId = null, title = key, year = 0, rating = 0f, runtime = 0,
        posterUrl = "", backdropUrl = "", qualityBadge = quality, sourceCount = 1,
    )

    private fun row(id: String, vararg cards: MediaCardModel) =
        ShelfRowModel(id, id, MediaType.MOVIE, 0L, "", ShelfCardStyle.POSTER_2_3, vodItems = cards.toList())

    private val before = listOf(row("a", card("1"), card("2")), row("b", card("3")))
    private val after = listOf(row("c", card("9")), row("a", card("2", "4K"), card("5")))

    @Test
    fun `an update while a card has focus keeps every card and applies when focus leaves`() {
        val steady = SteadyRows(before)
        steady.update(before, nonce = 1)
        steady.onCardsFocusChanged(true)
        steady.update(after, nonce = 1)
        assertEquals(listOf(row("a", card("1"), card("2", "4K")), row("b", card("3"))), steady.rows)

        steady.onCardsFocusChanged(false)
        assertEquals(after, steady.rows)
    }

    @Test
    fun `an update the viewer caused, or with no card focused, shows at once`() {
        val steady = SteadyRows(before)
        steady.update(before, nonce = 1)
        steady.onCardsFocusChanged(true)
        steady.update(after, nonce = 2)
        assertEquals(after, steady.rows)

        steady.onCardsFocusChanged(false)
        steady.update(before, nonce = 2)
        assertEquals(before, steady.rows)
    }
}
