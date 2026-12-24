package com.slate.tv.ui.screens

import com.slate.tv.data.db.LiveCategoryEntity

/** The chosen category, or the first one when the choice is gone. */
internal fun selectedCategory(categories: List<LiveCategoryEntity>, key: String?): LiveCategoryEntity? =
    categories.firstOrNull { it.key == key } ?: categories.firstOrNull()
