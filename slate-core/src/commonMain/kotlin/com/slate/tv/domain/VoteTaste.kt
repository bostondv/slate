package com.slate.tv.domain

import com.slate.tv.data.db.TitleVoteEntity

object VoteTaste {
    /** Titles turned down: not suggested. */
    fun disliked(votes: List<TitleVoteEntity>): Set<String> =
        votes.filter { it.vote < 0 }.mapTo(HashSet()) { it.itemKey }
}

/** Suggestion shelves without the titles turned down. A shelf is never emptied by it. */
fun List<ShelfRowModel>.hiding(disliked: Set<String>): List<ShelfRowModel> =
    if (disliked.isEmpty()) {
        this
    } else {
        map { row ->
            if (row.cardStyle != ShelfCardStyle.POSTER_2_3) return@map row
            row.copy(vodItems = row.vodItems.filterNot { it.itemKey in disliked }.ifEmpty { row.vodItems })
        }
    }
