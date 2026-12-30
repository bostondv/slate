package com.slate.tv.ui.touch

import com.slate.tv.domain.MediaCardModel

/** How a grid of titles is ordered. [PLAYLIST] leaves the order it arrived in. */
internal enum class CatalogSort(val label: String) {
    NEWEST("Newest first"),
    RATING("Top rated"),
    TITLE("A to Z"),
    PLAYLIST("Recommended"),
}

/** Ties keep the order they arrived in, so titles without a year or rating stay as the playlist has them. */
internal fun sortCards(cards: List<MediaCardModel>, sort: CatalogSort): List<MediaCardModel> = when (sort) {
    CatalogSort.NEWEST -> cards.sortedByDescending { it.year }
    CatalogSort.RATING -> cards.sortedByDescending { it.rating }
    CatalogSort.TITLE -> cards.sortedBy { it.title.lowercase() }
    CatalogSort.PLAYLIST -> cards
}
