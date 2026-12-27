package com.slate.tv.domain

import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.db.VodItemEntity

/**
 * Rows built from the playlist's own categories, for builds or installs with no TMDB catalogue to
 * match against. Titles, artwork, year and rating are whatever the provider sent.
 */
internal object ProviderShelves {
    private const val MAX_ROWS_PER_TYPE = 14
    private const val MAX_ITEMS = 20

    fun rows(
        mediaType: MediaType,
        items: List<VodItemEntity>,
        categories: List<VodCategoryEntity>,
        lastWatchedByKey: Map<String, Long>,
    ): List<ShelfRowModel> {
        val byCategory = items.filter { it.mediaType == mediaType.name }.groupBy { it.playlistId to it.categoryId }
        return categories.asSequence()
            .filter { it.mediaType == mediaType.name && !LiveCuration.isAdult(it.name) }
            .mapNotNull { category ->
                val inCategory = byCategory[category.playlistId to category.categoryId] ?: return@mapNotNull null
                ShelfRowModel(
                    id = "playlist_${mediaType.name}_${category.key}",
                    title = LiveCuration.cleanCategoryName(category.name),
                    mediaType = mediaType,
                    accentHex = if (mediaType == MediaType.SERIES) 0xFF8B5CF6L else 0xFF0EA5E9L,
                    sortCue = "${inCategory.size} Titles",
                    cardStyle = ShelfCardStyle.POSTER_2_3,
                    vodItems = inCategory
                        .sortedWith(compareByDescending<VodItemEntity> { it.addedEpochSec }.thenByDescending { it.releaseYear })
                        .take(MAX_ITEMS)
                        .map { RowEngine.toMediaCard(it, lastWatchedAtMs = lastWatchedByKey[it.itemKey]) },
                )
            }
            .take(MAX_ROWS_PER_TYPE)
            .toList()
    }
}
