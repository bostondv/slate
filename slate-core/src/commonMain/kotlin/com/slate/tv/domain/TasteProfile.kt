package com.slate.tv.domain

import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow

/** One person's work on one title, from `title_people`. */
data class TasteCredit(val mediaType: String, val tmdbId: Int, val personId: Int, val name: String, val role: String)

/**
 * What one profile likes, worked out from its own watch history, saved titles and thumbs votes: the three things
 * that sync between devices. Nothing here is stored; it is rebuilt from those rows each time.
 */
class TasteProfile internal constructor(
    val signalCount: Int,
    internal val genres: Map<Int, Float>,
    internal val moods: Map<Int, Float>,
    internal val tags: Map<String, Float>,
    internal val people: Map<Int, Float>,
    /** Titles similar to ones the profile has an opinion on, keyed by [titleKey]. */
    internal val links: Map<String, Float>,
    internal val providers: Map<Long, Float>,
    /** Genre pairs of the titles the profile took to, smaller id first. */
    internal val genrePairs: Map<Pair<Int, Int>, Float>,
    internal val peopleByTitle: Map<String, List<Int>>,
) {
    /** Too little to go on: no taste shelves, and nothing else leans on taste. */
    val isThin: Boolean get() = signalCount < MIN_SIGNALS

    companion object {
        const val MIN_SIGNALS = 3

        const val UP = 2f
        const val FINISHED = 1f
        const val SAVED = 0.75f
        const val QUIT_EARLY = -0.5f
        const val DOWN = -2f

        private const val HALF_LIFE_DAYS = 180f
        private const val DAY_MS = 86_400_000L
        private const val QUIT_AFTER_MS = 14 * DAY_MS
        private const val QUIT_BEFORE_FRACTION = 0.2f

        /** Trending and now-playing bits say nothing about mood. */
        private const val NOT_MOODS = MicroGenreBits.TRENDING_WEEK or MicroGenreBits.NOW_PLAYING_OR_AIRING

        val NONE = TasteProfile(0, emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap())

        fun titleKey(mediaType: String, tmdbId: Int) = "$mediaType:$tmdbId"

        fun isFinished(entry: WatchHistoryEntity) = entry.completed ||
            // A series keeps only its latest episode: being past the first says one was finished
            (entry.mediaType == "SERIES" && (entry.seasonNumber > 1 || entry.episodeNumber > 1))

        /** Started, left near the beginning and not gone back to for a couple of weeks. */
        fun isQuitEarly(entry: WatchHistoryEntity, nowEpochMs: Long) = !isFinished(entry) &&
            entry.positionMs > 0L && entry.progressFraction < QUIT_BEFORE_FRACTION &&
            nowEpochMs - entry.lastWatchedAtMs > QUIT_AFTER_MS

        /**
         * [items] are the titles the rows are about; a row whose title isn't there says nothing. [credits] are the
         * people of those titles, with their other work. Rows from at or before [resetAtMs] don't count.
         */
        fun build(
            history: List<WatchHistoryEntity>,
            saved: List<SavedItemEntity>,
            votes: List<TitleVoteEntity>,
            items: List<VodItemEntity>,
            credits: List<TasteCredit> = emptyList(),
            resetAtMs: Long = 0L,
            nowEpochMs: Long,
            isKids: Boolean = false,
        ): TasteProfile {
            val byKey = (if (isKids) items.filter(KidsFilter::isSafeForKids) else items).associateBy { it.itemKey }
            val signals = ArrayList<Pair<VodItemEntity, Float>>()
            var count = 0

            fun signal(itemKey: String, weight: Float, atMs: Long) {
                if (atMs <= resetAtMs) return
                val item = byKey[itemKey] ?: return
                val ageDays = (nowEpochMs - atMs).coerceAtLeast(0L).toFloat() / DAY_MS
                signals.add(item to weight * 0.5f.pow(ageDays / HALF_LIFE_DAYS))
                count++
            }

            votes.forEach { signal(it.itemKey, if (it.vote > 0) UP else DOWN, it.votedAtMs) }
            saved.forEach { signal(it.itemKey, SAVED, it.savedAtMs) }
            history.forEach {
                when {
                    isFinished(it) -> signal(it.itemKey, FINISHED, it.lastWatchedAtMs)
                    isQuitEarly(it, nowEpochMs) -> signal(it.itemKey, QUIT_EARLY, it.lastWatchedAtMs)
                }
            }

            val peopleByTitle = credits.groupBy({ titleKey(it.mediaType, it.tmdbId) }, { it.personId })
                .mapValues { it.value.distinct() }
            val genres = HashMap<Int, Float>()
            val moods = HashMap<Int, Float>()
            val tags = HashMap<String, Float>()
            val people = HashMap<Int, Float>()
            val links = HashMap<String, Float>()
            val providers = HashMap<Long, Float>()
            // One title counts once for a pair, however many things were done with it
            val perTitle = HashMap<String, Pair<VodItemEntity, Float>>()
            for ((item, weight) in signals) {
                genreIds(item).forEach { genres.add(it, weight) }
                moodBits(item).forEach { moods.add(it, weight) }
                tagNames(item).forEach { tags.add(it, weight) }
                ProviderBits.MAJOR_PROVIDERS.forEach { if (item.providerMask and it.bit != 0L) providers.add(it.bit, weight) }
                item.tmdbId?.let { id -> peopleByTitle[titleKey(item.mediaType, id)]?.forEach { people.add(it, weight) } }
                recommendedIds(item).forEach { links.add(titleKey(item.mediaType, it), weight) }
                perTitle[item.itemKey] = item to ((perTitle[item.itemKey]?.second ?: 0f) + weight)
            }
            val pairs = HashMap<Pair<Int, Int>, Float>()
            for ((item, weight) in perTitle.values) {
                if (weight <= 0f) continue
                val ids = genreIds(item).distinct().sorted()
                for (i in ids.indices) for (j in i + 1 until ids.size) pairs.add(ids[i] to ids[j], weight)
            }
            return TasteProfile(count, genres, moods, tags, people, links, providers, pairs, peopleByTitle)
        }

        internal fun genreIds(item: VodItemEntity): List<Int> =
            if (item.genreIdsCsv.isBlank()) emptyList() else item.genreIdsCsv.split(',').mapNotNull { it.trim().toIntOrNull() }

        internal fun recommendedIds(item: VodItemEntity): List<Int> =
            if (item.recommendedIdsCsv.isBlank()) emptyList()
            else item.recommendedIdsCsv.split(',').mapNotNull { it.trim().toIntOrNull() }

        internal fun tagNames(item: VodItemEntity): List<String> =
            if (item.tagsCsv.isBlank()) emptyList()
            else item.tagsCsv.split(',').mapNotNull { it.trim().takeIf(String::isNotEmpty) }

        internal fun moodBits(item: VodItemEntity): List<Int> {
            var mask = item.microGenreMask and NOT_MOODS.inv()
            if (mask == 0L) return emptyList()
            val bits = ArrayList<Int>(4)
            var bit = 0
            while (mask != 0L) {
                if (mask and 1L != 0L) bits.add(bit)
                mask = mask ushr 1
                bit++
            }
            return bits
        }

        private fun <K> MutableMap<K, Float>.add(key: K, value: Float) {
            this[key] = (this[key] ?: 0f) + value
        }
    }
}

/**
 * A profile's taste measured against one catalogue [pool]: a genre or mood that half the catalogue has says less
 * about someone than a rare one. A thin profile scores everything 0.
 */
class TasteScorer(val profile: TasteProfile, pool: List<VodItemEntity>) {
    private val genres: Map<Int, Float>
    private val moods: Map<Int, Float>
    private val tags: Map<String, Float>
    private val people = profile.people.scaled()
    private val links = profile.links.scaled()
    private val providers = profile.providers.scaled()

    /** The profile's three strongest genres. A title with none of them among its first two is outside the usual. */
    val strongGenres: Set<Int>

    init {
        if (profile.isThin) {
            genres = emptyMap()
            moods = emptyMap()
            tags = emptyMap()
        } else {
            val genreCount = HashMap<Int, Int>()
            val moodCount = HashMap<Int, Int>()
            val tagCount = if (profile.tags.isEmpty()) null else HashMap<String, Int>()
            for (item in pool) {
                TasteProfile.genreIds(item).forEach { genreCount[it] = (genreCount[it] ?: 0) + 1 }
                TasteProfile.moodBits(item).forEach { moodCount[it] = (moodCount[it] ?: 0) + 1 }
                if (tagCount != null) {
                    TasteProfile.tagNames(item).forEach { tagCount[it] = (tagCount[it] ?: 0) + 1 }
                }
            }
            fun rarity(count: Int) = ln(1f + pool.size.coerceAtLeast(1).toFloat() / count.coerceAtLeast(1))
            genres = profile.genres.mapValues { it.value * rarity(genreCount[it.key] ?: 0) }.scaled()
            moods = profile.moods.mapValues { it.value * rarity(moodCount[it.key] ?: 0) }.scaled()
            tags = if (tagCount == null) emptyMap()
            else profile.tags.mapValues { it.value * rarity(tagCount[it.key] ?: 0) }.scaled()
        }
        strongGenres = genres.entries.filter { it.value > 0f }.sortedByDescending { it.value }
            .take(STRONG_GENRES).mapTo(HashSet()) { it.key }
    }

    /** How close a title is to the profile, about -1..1. */
    fun match(item: VodItemEntity): Float {
        if (profile.isThin) return 0f
        val genre = TasteProfile.genreIds(item).averageOf { genres[it] }
        val mood = TasteProfile.moodBits(item).averageOf { moods[it] }
        val key = item.tmdbId?.let { TasteProfile.titleKey(item.mediaType, it) }
        var person = 0f
        profile.peopleByTitle[key]?.forEach { person += people[it] ?: 0f }
        val link = links[key] ?: 0f
        // When the catalogue has no tags (e.g. TMDB), keep the BOZ-271 weights unchanged.
        if (tags.isEmpty()) {
            return 0.5f * genre + 0.2f * mood + 0.15f * person.coerceIn(-1f, 1f) + 0.15f * link
        }
        val tag = TasteProfile.tagNames(item).averageOf { tags[it] }
        return 0.4f * genre + 0.2f * tag + 0.15f * mood + 0.125f * person.coerceIn(-1f, 1f) + 0.125f * link
    }

    fun isOutsideUsual(item: VodItemEntity): Boolean =
        strongGenres.isNotEmpty() && TasteProfile.genreIds(item).take(2).none { it in strongGenres }

    /**
     * [list] in the order it came, moved a little by taste: two titles swap only when they start within about a
     * tenth of the list of each other. A thin profile, or a title [itemOf] doesn't know, changes nothing.
     */
    fun <T> nudged(list: List<T>, itemOf: (T) -> VodItemEntity?): List<T> {
        if (profile.isThin) return list
        val reach = NUDGE * list.size
        return list.withIndex()
            .map { (index, value) -> value to index - reach * (itemOf(value)?.let(::match) ?: 0f).coerceIn(-1f, 1f) }
            .sortedBy { it.second }
            .map { it.first }
    }

    fun genre(id: Int): Float = genres[id] ?: 0f

    fun provider(bit: Long): Float = if (profile.isThin) 0f else providers[bit] ?: 0f

    fun person(id: Int): Float = if (profile.isThin) 0f else people[id] ?: 0f

    fun tag(name: String): Float = if (profile.isThin) 0f else tags[name] ?: 0f

    private inline fun <T> List<T>.averageOf(value: (T) -> Float?): Float {
        if (isEmpty()) return 0f
        var sum = 0f
        forEach { sum += value(it) ?: 0f }
        return sum / size
    }

    private fun <K> Map<K, Float>.scaled(): Map<K, Float> {
        val top = values.maxOfOrNull { abs(it) } ?: return this
        return if (top <= 0f) this else mapValues { it.value / top }
    }

    companion object {
        private const val STRONG_GENRES = 3
        private const val NUDGE = 0.05f

        val NONE = TasteScorer(TasteProfile.NONE, emptyList())

        /** How good and how well known a title is, whoever is asking; about 0..1. */
        fun prior(item: VodItemEntity): Float {
            val rating = ((RankingEngine.computeBayesianRating(item.voteCount, item.voteAverage) - 5f) / 4f).coerceIn(0f, 1f)
            val known = (log10((item.voteCount.coerceAtLeast(0) + 10).toFloat()) / 4f).coerceIn(0f, 1f)
            return 0.6f * rating + 0.4f * known
        }
    }
}
