package com.slate.tv.ui.screens

import com.slate.tv.data.db.LiveCategoryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveCategorySelectionTest {

    private val first = LiveCategoryEntity(playlistId = 1L, categoryId = "7", name = "News", sortOrder = 0)
    private val second = LiveCategoryEntity(playlistId = 2L, categoryId = "7", name = "Sports", sortOrder = 0)

    @Test
    fun playlistsSharingACategoryIdStayApart() {
        assertNotEquals(first.key, second.key)
        assertEquals(second, selectedCategory(listOf(first, second), second.key))
    }

    @Test
    fun aMissingChoiceFallsBackToTheFirst() {
        assertEquals(first, selectedCategory(listOf(first, second), "9:7"))
        assertNull(selectedCategory(emptyList(), first.key))
    }
}
