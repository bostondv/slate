package com.slate.tv.domain

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemedShelvesTest {
    private val zone = TimeZone.getTimeZone("America/Toronto")

    private fun at(month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance(zone).apply { clear(); set(2026, month, day, hour, 0) }.timeInMillis

    private fun featured(epochMs: Long) = ThemedShelves.on(epochMs, zone).filter { it.priority > 70f && it.id != "theme_christmas" }.map { it.id }

    @Test
    fun `three themes lead for the whole local day and change the next day`() {
        assertEquals(3, featured(at(Calendar.MARCH, 3)).size)
        assertEquals(featured(at(Calendar.MARCH, 3, 0)), featured(at(Calendar.MARCH, 3, 23)))
        assertNotEquals(featured(at(Calendar.MARCH, 3)), featured(at(Calendar.MARCH, 4)))
    }

    @Test
    fun `every theme gets its turn`() {
        val seen = (1..14).flatMap { featured(at(Calendar.MARCH, it)) }.toSet()
        assertEquals(ThemedShelves.on(at(Calendar.MARCH, 1), zone).map { it.id }.toSet(), seen)
    }

    @Test
    fun `christmas shows only in season`() {
        fun has(month: Int, day: Int) = ThemedShelves.on(at(month, day), zone).any { it.id == "theme_christmas" }
        assertFalse(has(Calendar.NOVEMBER, 24))
        assertTrue(has(Calendar.NOVEMBER, 25))
        assertTrue(has(Calendar.DECEMBER, 26))
        assertFalse(has(Calendar.DECEMBER, 27))
    }

    @Test
    fun `ids are unique`() {
        val ids = ThemedShelves.on(at(Calendar.DECEMBER, 1), zone).map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }
}
