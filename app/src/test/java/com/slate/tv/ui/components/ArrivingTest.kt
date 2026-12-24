package com.slate.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ArrivingTest {
    @Test
    fun aNewListGrowsAStepAFrameThenShowsWhole() {
        assertEquals(listOf(1, 2, 3, 4, 40, 40), (0..5).map { arrived(it, step = 1, total = 40) })
        assertEquals(listOf(3, 6, 9, 12, 900), (0..4).map { arrived(it, step = 3, total = 900) })
    }

    @Test
    fun aShortListIsNeverOverrun() {
        assertEquals(listOf(2, 2, 2), (0..2).map { arrived(it, step = 3, total = 2) })
        assertEquals(0, arrived(0, step = 1, total = 0))
    }
}
