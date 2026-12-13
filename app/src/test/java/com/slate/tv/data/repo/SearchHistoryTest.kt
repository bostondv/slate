package com.slate.tv.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHistoryTest {

    @Test
    fun mergeIgnoresQueriesShorterThanTwoChars() {
        val existing = listOf("Dune", "Heat")

        assertEquals(existing, SlateRepository.mergeSearchHistory(existing, ""))
        assertEquals(existing, SlateRepository.mergeSearchHistory(existing, "   "))
        assertEquals(existing, SlateRepository.mergeSearchHistory(existing, "a"))
        assertEquals(existing, SlateRepository.mergeSearchHistory(existing, "  x "))
    }

    @Test
    fun mergeTrimsAndDeduplicatesCaseInsensitivelyMovingLatestToFront() {
        val existing = listOf("Dune", "The Matrix", "Blade Runner")

        val updated = SlateRepository.mergeSearchHistory(existing, "  the matrix  ")

        assertEquals(listOf("the matrix", "Dune", "Blade Runner"), updated)
    }

    @Test
    fun mergeCapsAtTwelveItems() {
        var history = emptyList<String>()
        for (i in 1..15) {
            history = SlateRepository.mergeSearchHistory(history, "Query $i")
        }

        assertEquals(SlateRepository.MAX_SEARCH_HISTORY, history.size)
        assertEquals("Query 15", history.first())
        assertEquals("Query 4", history.last())
    }

    @Test
    fun jsonRoundTripPreservesOrderAndContent() {
        val original = listOf("Dune: Part Two", "ESPN HD", "Twin Peaks")

        val encoded = SlateRepository.encodeSearchHistory(original)
        val decoded = SlateRepository.decodeSearchHistory(encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun decodeHandlesBlankAndCorruptJsonGracefully() {
        assertTrue(SlateRepository.decodeSearchHistory(null).isEmpty())
        assertTrue(SlateRepository.decodeSearchHistory("").isEmpty())
        assertTrue(SlateRepository.decodeSearchHistory("   ").isEmpty())
        assertTrue(SlateRepository.decodeSearchHistory("{not an array").isEmpty())
        assertTrue(SlateRepository.decodeSearchHistory("{\"query\":\"Dune\"}").isEmpty())
        assertEquals(
            listOf("Dune"),
            SlateRepository.decodeSearchHistory("""["", "a", "  Dune  "]"""),
        )
    }
}
