package com.slate.tv.domain

import com.slate.tv.data.db.VodItemEntity
import kotlin.math.floor
import kotlin.math.ln

/**
 * Titles that fill out "More like this" after the catalogue's own list: close to one title by shared people,
 * genres, tags and mood, or because they list it as similar. Taste only orders near-ties; it never makes a title similar.
 */
object SimilarTitles {
    const val ROW_SIZE = 15

    private const val LISTS_THIS = 0.5f
    private const val PER_PERSON = 0.2f
    private const val PEOPLE_MAX = 0.4f
    private const val GENRES = 0.4f
    private const val MOODS = 0.2f
    private const val TAGS = 0.4f
    /** Less than this is not "like this": one shared genre or one shared person is not enough on its own. */
    private const val ENOUGH = 0.35f
    /** Similarities this close count as the same, and taste decides between them. */
    private const val NEAR_TIE = 0.05f

    /**
     * What to add after [shown], the titles the row already has, up to [ROW_SIZE] together. [sharedPeople] is how
     * many of [title]'s people each other title has, by catalogue id. Watched titles stay.
     */
    fun added(
        title: VodItemEntity,
        shown: Collection<String>,
        pool: List<VodItemEntity>,
        sharedPeople: Map<Int, Int>,
        disliked: Set<String>,
        scorer: TasteScorer,
        nowEpochMs: Long,
        isKids: Boolean = false,
    ): List<VodItemEntity> {
        val room = ROW_SIZE - shown.size
        if (room <= 0) return emptyList()
        val genres = TasteProfile.genreIds(title).toSet()
        val moods = TasteProfile.moodBits(title).toSet()
        val tags = TasteProfile.tagNames(title).toSet()
        val tagRarity = if (tags.isEmpty()) emptyMap() else computeTagRarity(pool, title.mediaType)
        val taken = shown.toHashSet().apply { add(title.itemKey) }

        fun similarity(item: VodItemEntity): Float {
            var score = 0f
            if (title.tmdbId != null && title.tmdbId in TasteProfile.recommendedIds(item)) score += LISTS_THIS
            score += (PER_PERSON * (sharedPeople[item.tmdbId] ?: 0)).coerceAtMost(PEOPLE_MAX)
            score += GENRES * overlap(genres, TasteProfile.genreIds(item))
            score += MOODS * overlap(moods, TasteProfile.moodBits(item))
            if (tags.isNotEmpty()) score += TAGS * weightedOverlap(tags, TasteProfile.tagNames(item), tagRarity)
            return score
        }

        class Scored(val item: VodItemEntity, val similarity: Float) {
            val band = floor(similarity / NEAR_TIE + 0.001f).toInt()
            val taste = scorer.match(item)
        }

        return pool.asSequence()
            .filter { it.mediaType == title.mediaType && it.itemKey !in taken && it.itemKey !in disliked }
            .filter { it.tmdbId != null && it.tmdbId != title.tmdbId }
            .filter { RankingEngine.passesQualityGate(it, nowEpochMs) && (!isKids || KidsFilter.isSafeForKids(it)) }
            .mapNotNull { item -> similarity(item).takeIf { it >= ENOUGH }?.let { Scored(item, it) } }
            .sortedWith(
                compareByDescending<Scored> { it.band }
                    .thenByDescending { it.taste }
                    .thenByDescending { it.similarity }
                    .thenByDescending { TasteScorer.prior(it.item) }
                    .thenBy { it.item.itemKey },
            )
            .map { it.item }
            .take(room)
            .toList()
    }

    /** Shared over all, counting at least two, so one lone genre in common is not a full match. */
    private fun overlap(mine: Set<Int>, theirs: List<Int>): Float {
        if (mine.isEmpty() || theirs.isEmpty()) return 0f
        val other = theirs.toSet()
        val shared = other.count { it in mine }
        return shared.toFloat() / (mine.size + other.size - shared).coerceAtLeast(2)
    }

    private fun computeTagRarity(pool: List<VodItemEntity>, mediaType: String): Map<String, Float> {
        val counts = HashMap<String, Int>()
        var size = 0
        for (item in pool) {
            if (item.mediaType != mediaType) continue
            size++
            TasteProfile.tagNames(item).distinct().forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        val denom = size.coerceAtLeast(1).toFloat()
        return counts.mapValues { ln(1f + denom / it.value.coerceAtLeast(1)) }
    }

    private fun weightedOverlap(mine: Set<String>, theirs: List<String>, rarity: Map<String, Float>): Float {
        if (mine.isEmpty() || theirs.isEmpty()) return 0f
        val other = theirs.toSet()
        var shared = 0f
        var total = 0f
        for (tag in mine) {
            val weight = rarity[tag] ?: 1f
            total += weight
            if (tag in other) shared += weight
        }
        for (tag in other) {
            if (tag !in mine) total += rarity[tag] ?: 1f
        }
        if (shared <= 0f || total <= 0f) return 0f
        // Like overlap(): one lone shared tag is not a full match.
        return if (mine.size == 1 && other.size == 1) 0.5f else shared / total
    }
}
