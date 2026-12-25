package com.slate.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class CalmScrollTest {

    @Test
    fun `nothing moves while the focused item is already in view`() {
        assertEquals(0f, calmScrollDistance(offset = 100f, size = 50f, container = 500f))
        assertEquals(0f, calmScrollDistance(offset = 20f, size = 460f, container = 500f, before = 20f, after = 20f))
    }

    @Test
    fun `an item past an edge moves only as far as it needs, with its margin`() {
        assertEquals(50f, calmScrollDistance(offset = 480f, size = 70f, container = 500f))
        assertEquals(68f, calmScrollDistance(offset = 480f, size = 70f, container = 500f, after = 18f))
        assertEquals(-40f, calmScrollDistance(offset = -30f, size = 70f, container = 500f, before = 10f))
    }

    @Test
    fun `an item taller than the page shows its top`() {
        assertEquals(120f, calmScrollDistance(offset = 120f, size = 900f, container = 500f))
    }

    @Test
    fun `a caption starts at its poster and moves back only to stay on screen`() {
        assertEquals(300, captionX(left = 300, width = 200, min = 108, right = 900))
        assertEquals(700, captionX(left = 850, width = 200, min = 108, right = 900))
        assertEquals("one too wide starts at the page's edge", 108, captionX(left = 850, width = 1000, min = 108, right = 900))
    }
}
