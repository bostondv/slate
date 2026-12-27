package com.slate.tv.domain

import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.VodItemEntity

/**
 * What thumbs up and down say about taste. It is worked out from the votes each time instead of being added to the
 * stored affinities, so taking a vote back takes its whole effect with it, and votes from another TV count at once.
 */
object VoteTaste {
    /** Up is worth four sittings of watching. */
    private const val UP = 4f
    private const val DOWN = -1f
    private const val MAX = 12f
    private const val MIN = -4f

    fun affinities(
        stored: Map<String, Float>,
        votes: List<TitleVoteEntity>,
        items: List<VodItemEntity>,
    ): Map<String, Float> {
        if (votes.isEmpty()) return stored
        val byKey = items.associateBy { it.itemKey }
        val fromVotes = HashMap<String, Float>()
        for (vote in votes) {
            val item = byKey[vote.itemKey] ?: continue
            val weight = if (vote.vote > 0) UP else DOWN
            item.genreIdsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                .forEach { fromVotes.add("genre:$it", weight) }
            // One thumbs down says little about a whole streaming service
            if (vote.vote > 0) {
                ProviderBits.MAJOR_PROVIDERS.filter { item.providerMask and it.bit != 0L }
                    .forEach { fromVotes.add("provider:${it.id}", weight) }
            }
        }
        return HashMap(stored).apply {
            fromVotes.forEach { (tag, score) -> add(tag, score.coerceIn(MIN, MAX)) }
        }
    }

    private fun MutableMap<String, Float>.add(tag: String, score: Float) {
        this[tag] = this[tag]?.plus(score) ?: score
    }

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
