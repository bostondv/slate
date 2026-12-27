package com.slate.tv.domain

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.Test

class ThemedShelvesTest {
    private val zone = TimeZone.of("America/Toronto")

    private fun at(month: Month, day: Int, hour: Int = 12): Long =
        LocalDateTime(2026, month, day, hour, 0).toInstant(zone).toEpochMilliseconds()

    private fun featured(epochMs: Long) = ThemedShelves.on(epochMs, zone).filter { it.priority > 70f && it.id != "theme_christmas" }.map { it.id }

    @Test
    fun `three themes lead for the whole local day and change the next day`() {
        assertEquals(3, featured(at(Month.MARCH, 3)).size)
        assertEquals(featured(at(Month.MARCH, 3, 0)), featured(at(Month.MARCH, 3, 23)))
        assertNotEquals(featured(at(Month.MARCH, 3)), featured(at(Month.MARCH, 4)))
    }

    @Test
    fun `every theme gets its turn`() {
        val seen = (1..14).flatMap { featured(at(Month.MARCH, it)) }.toSet()
        assertEquals(ThemedShelves.on(at(Month.MARCH, 1), zone).map { it.id }.toSet(), seen)
    }

    @Test
    fun `christmas shows only in season`() {
        fun has(month: Month, day: Int) = ThemedShelves.on(at(month, day), zone).any { it.id == "theme_christmas" }
        assertFalse(has(Month.NOVEMBER, 24))
        assertTrue(has(Month.NOVEMBER, 25))
        assertTrue(has(Month.DECEMBER, 26))
        assertFalse(has(Month.DECEMBER, 27))
    }

    @Test
    fun `ids are unique`() {
        val ids = ThemedShelves.on(at(Month.DECEMBER, 1), zone).map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }
}
