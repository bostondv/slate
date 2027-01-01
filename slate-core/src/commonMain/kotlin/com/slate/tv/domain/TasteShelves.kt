package com.slate.tv.domain

import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity

enum class TasteKind(
    internal val rowPrefix: String,
    /** Counts toward "never more than two taste shelves in a row". */
    val limited: Boolean,
    /** Finished titles and those in Continue Watching are left out; else they come after the rest. */
    internal val hidesWatched: Boolean,
) {
    PICKS("taste_picks_", limited = true, hidesWatched = true),
    BECAUSE("because_you_watched_", limited = true, hidesWatched = false),
    PERSON("taste_person_", limited = true, hidesWatched = false),
    PAIR("taste_pair_", limited = true, hidesWatched = false),
    EASY_MISS("easy_miss_", limited = false, hidesWatched = true),
    DIFFERENT("different_", limited = false, hidesWatched = true),
    ;

    fun owns(row: ShelfRowModel) = row.id.startsWith(rowPrefix)
    fun rowId(mediaType: MediaType, basisId: Int = 0) =
        rowPrefix + mediaType.name + if (basisId != 0) "_$basisId" else ""
}

/** One built shelf: [ids] in order (catalogue ids), and what it is based on ([basisId] and its name). */
data class SavedTasteShelf(val kind: TasteKind, val basisId: Int, val label: String, val ids: List<Int>)

/** A profile's taste shelves for one media type, as kept on disk and later synced. About 1 KB compressed. */
data class TastePicks(val builtAtMs: Long, val shelves: List<SavedTasteShelf>) {

    /** Rebuilt at most once a day, so rows don't reshuffle on every visit. */
    fun isStale(nowEpochMs: Long) = nowEpochMs - builtAtMs !in 0L until REBUILD_MS

    fun encode(): String = buildString {
        append(VERSION).append('\t').append(builtAtMs)
        for (shelf in shelves) {
            append('\n').append(shelf.kind.name).append('\t').append(shelf.basisId).append('\t')
            append(shelf.label.replace('\t', ' ').replace('\n', ' ')).append('\t')
            shelf.ids.joinTo(this, ",")
        }
    }

    companion object {
        const val REBUILD_MS = 24L * 60 * 60 * 1000
        private const val VERSION = "1"

        /** Null for an empty record or one this version can't read. */
        fun decode(record: String): TastePicks? {
            val lines = record.split('\n')
            val head = lines.first().split('\t')
            if (head.size != 2 || head[0] != VERSION) return null
            val builtAtMs = head[1].toLongOrNull() ?: return null
            val shelves = lines.drop(1).mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size != 4) return@mapNotNull null
                val kind = TasteKind.entries.firstOrNull { it.name == parts[0] } ?: return@mapNotNull null
                SavedTasteShelf(kind, parts[1].toIntOrNull() ?: 0, parts[2], parts[3].split(',').mapNotNull { it.toIntOrNull() })
            }
            return TastePicks(builtAtMs, shelves)
        }
    }
}

object TasteShelves {

    private const val PICKS_KEPT = 40
    private const val SHELF_KEPT = 24
    private const val SHELF_SHOWN = 20
    /** Every fifth pick is from outside the usual. */
    private const val OUTSIDE_EVERY = 5
    private const val GOOD_RATING = 7.2f
    private const val GOOD_VOTES = 100
    private const val EASY_MISS_RATING = 7.4f

    /** Builds the shelves from the playable [items] of [mediaType]. Empty for a thin profile. */
    fun build(
        mediaType: MediaType,
        items: List<VodItemEntity>,
        profile: TasteProfile,
        history: List<WatchHistoryEntity>,
        saved: List<SavedItemEntity>,
        votes: List<TitleVoteEntity>,
        credits: List<TasteCredit> = emptyList(),
        resetAtMs: Long = 0L,
        nowEpochMs: Long,
        isKids: Boolean = false,
    ): TastePicks {
        val none = TastePicks(nowEpochMs, emptyList())
        if (profile.isThin) return none
        val type = mediaType.name
        val allowed = items.filter { it.mediaType == type && (!isKids || KidsFilter.isSafeForKids(it)) }
        val disliked = VoteTaste.disliked(votes)
        val pool = allowed.filter { RankingEngine.passesQualityGate(it, nowEpochMs) && it.itemKey !in disliked }
        if (pool.isEmpty()) return none
        val scorer = TasteScorer(profile, pool)
        val scores = pool.associate { it.itemKey to 2f * scorer.match(it) + TasteScorer.prior(it) }
        val watched = watchedKeys(history)
        val unwatched = pool.filterNot { it.itemKey in watched }
        fun List<VodItemEntity>.best() = sortedByDescending { scores.getValue(it.itemKey) }
        fun List<VodItemEntity>.unwatchedFirst() = best().sortedBy { it.itemKey in watched }
        val shelves = ArrayList<SavedTasteShelf>()
        fun add(kind: TasteKind, titles: List<VodItemEntity>, basisId: Int = 0, label: String = "", keep: Int = SHELF_KEPT) {
            val ids = titles.mapNotNull { it.tmdbId }.distinct().take(keep)
            if (ids.size >= RowEngine.MIN_VOD_ROW_ITEMS) shelves.add(SavedTasteShelf(kind, basisId, label, ids))
        }

        val wellRated = unwatched.filter { it.voteAverage >= GOOD_RATING && it.voteCount >= GOOD_VOTES }
        val outside = wellRated.filter(scorer::isOutsideUsual).sortedByDescending(TasteScorer::prior)
        val picks = mix(
            usual = unwatched.filterNot(scorer::isOutsideUsual).best(),
            outside = outside,
            size = PICKS_KEPT,
        )
        add(TasteKind.PICKS, picks, keep = PICKS_KEPT)
        val picked = picks.mapTo(HashSet()) { it.itemKey }

        anchor(type, allowed, history, saved, votes, resetAtMs, nowEpochMs)?.let { anchor ->
            val recs = TasteProfile.recommendedIds(anchor).toSet()
            add(
                TasteKind.BECAUSE,
                pool.filter { it.tmdbId in recs && it.itemKey != anchor.itemKey }.unwatchedFirst(),
                basisId = anchor.tmdbId ?: 0,
                label = anchor.title,
            )
        }

        val mine = credits.filter { it.mediaType == type }
        val byId = pool.mapNotNull { v -> v.tmdbId?.let { it to v } }.toMap()
        val person = mine.groupBy { it.personId }
            .filter { scorer.person(it.key) > 0f }
            .entries.sortedWith(compareByDescending<Map.Entry<Int, List<TasteCredit>>> { scorer.person(it.key) }.thenBy { it.key })
            .firstOrNull { entry -> entry.value.mapNotNull { byId[it.tmdbId] }.distinct().size >= RowEngine.MIN_VOD_ROW_ITEMS }
        if (person != null) {
            val made = person.value.any { it.role == "DIRECTOR" || it.role == "CREATOR" }
            add(
                TasteKind.PERSON,
                person.value.mapNotNull { byId[it.tmdbId] }.distinct().unwatchedFirst(),
                basisId = person.key,
                label = "${if (made) "From" else "With"} ${person.value.first().name}",
            )
        }

        val pairs = profile.genrePairs.entries
            .filter { scorer.genre(it.key.first) > 0f && scorer.genre(it.key.second) > 0f }
            .sortedByDescending { it.value * (scorer.genre(it.key.first) + scorer.genre(it.key.second)) }
        for ((pair, _) in pairs) {
            val label = pairLabel(pair.first, pair.second) ?: continue
            val both = pool.filter { item ->
                val ids = TasteProfile.genreIds(item)
                pair.first in ids && pair.second in ids
            }
            if (both.size < RowEngine.MIN_VOD_ROW_ITEMS) continue
            add(TasteKind.PAIR, both.unwatchedFirst(), basisId = pair.first * 100_000 + pair.second, label = label)
            break
        }

        val typical = pool.map { it.popularity }.sorted()[pool.size / 2]
        val easyMiss = unwatched
            .filter { it.itemKey !in picked && it.voteAverage >= EASY_MISS_RATING && it.popularity <= typical }
            .sortedByDescending { TasteScorer.prior(it) + 0.3f * scorer.match(it) }
        add(TasteKind.EASY_MISS, easyMiss)
        val easy = easyMiss.take(SHELF_KEPT).mapTo(HashSet()) { it.itemKey }
        add(TasteKind.DIFFERENT, outside.filter { it.itemKey !in picked && it.itemKey !in easy })

        return TastePicks(nowEpochMs, shelves)
    }

    /**
     * [picks] as shelves to show now: titles gone from the playlist or turned down drop out, and what has been
     * watched or started since the build is hidden or moved back, without a rebuild.
     */
    fun rows(
        mediaType: MediaType,
        picks: TastePicks,
        items: List<VodItemEntity>,
        history: List<WatchHistoryEntity>,
        votes: List<TitleVoteEntity>,
        isKids: Boolean = false,
    ): List<ShelfRowModel> {
        if (picks.shelves.isEmpty()) return emptyList()
        val type = mediaType.name
        val disliked = VoteTaste.disliked(votes)
        val liked = votes.filter { it.vote > 0 }.mapTo(HashSet()) { it.itemKey }
        val byId = HashMap<Int, VodItemEntity>()
        for (item in items) {
            if (item.mediaType != type || item.itemKey in disliked) continue
            if (isKids && !KidsFilter.isSafeForKids(item)) continue
            item.tmdbId?.let { byId[it] = item }
        }
        val watched = watchedKeys(history)
        val lastWatched = history.associate { it.itemKey to it.lastWatchedAtMs }
        return picks.shelves.mapNotNull { shelf ->
            val anchorKey = "$type:tmdb:${shelf.basisId}"
            if (shelf.kind == TasteKind.BECAUSE && anchorKey in disliked) return@mapNotNull null
            var titles = shelf.ids.mapNotNull { byId[it] }
            titles = if (shelf.kind.hidesWatched) {
                titles.filterNot { it.itemKey in watched }
            } else {
                titles.sortedBy { it.itemKey in watched }
            }
            if (titles.size < RowEngine.MIN_VOD_ROW_ITEMS) return@mapNotNull null
            val title = when (shelf.kind) {
                TasteKind.PICKS -> "Picks for You"
                TasteKind.BECAUSE -> becauseTitle(shelf.label, anchorKey in liked)
                TasteKind.PERSON, TasteKind.PAIR -> shelf.label
                TasteKind.EASY_MISS -> "Well Rated, Easy to Miss"
                TasteKind.DIFFERENT -> "Something Different"
            }
            ShelfRowModel(
                id = shelf.kind.rowId(mediaType, shelf.basisId),
                title = title,
                mediaType = mediaType,
                accentHex = if (mediaType == MediaType.SERIES) 0xFF8B5CF6L else 0xFF0EA5E9L,
                sortCue = "Recommended For You",
                cardStyle = ShelfCardStyle.POSTER_2_3,
                vodItems = titles.take(SHELF_SHOWN).map { RowEngine.toMediaCard(it, lastWatchedAtMs = lastWatched[it.itemKey]) },
            )
        }
    }

    internal fun becauseTitle(name: String, liked: Boolean) = "Because You ${if (liked) "Liked" else "Watched"} $name"

    /** Finished, or in Continue Watching. */
    internal fun watchedKeys(history: List<WatchHistoryEntity>): Set<String> =
        history.filter { it.completed || RowEngine.isInContinueWatching(it) }.mapTo(HashSet()) { it.itemKey }

    fun isTaste(row: ShelfRowModel) = TasteKind.entries.any { it.limited && it.owns(row) }

    /** At most two taste shelves in a row: a third waits for the next other shelf, or is left out. */
    fun spaced(rows: List<ShelfRowModel>): List<ShelfRowModel> {
        val out = ArrayList<ShelfRowModel>(rows.size)
        val waiting = ArrayDeque<ShelfRowModel>()
        var run = 0
        for (row in rows) {
            if (isTaste(row)) {
                if (run < 2) {
                    out.add(row)
                    run++
                } else {
                    waiting.add(row)
                }
            } else {
                out.add(row)
                run = 0
                waiting.removeFirstOrNull()?.let {
                    out.add(it)
                    run = 1
                }
            }
        }
        return out
    }

    private fun mix(usual: List<VodItemEntity>, outside: List<VodItemEntity>, size: Int): List<VodItemEntity> {
        val out = ArrayList<VodItemEntity>(size)
        var u = 0
        var o = 0
        while (out.size < size && (u < usual.size || o < outside.size)) {
            val wantsOutside = out.size % OUTSIDE_EVERY == OUTSIDE_EVERY - 1
            when {
                wantsOutside && o < outside.size -> out.add(outside[o++])
                u < usual.size -> out.add(usual[u++])
                // Out of the usual: the row stays about one in five outside rather than filling with it
                else -> break
            }
        }
        return out
    }

    /** The title a "Because" shelf is built on: the latest one liked or watched, else the latest saved. */
    private fun anchor(
        type: String,
        items: List<VodItemEntity>,
        history: List<WatchHistoryEntity>,
        saved: List<SavedItemEntity>,
        votes: List<TitleVoteEntity>,
        resetAtMs: Long,
        nowEpochMs: Long,
    ): VodItemEntity? {
        val byKey = items.associateBy { it.itemKey }
        val disliked = VoteTaste.disliked(votes)
        fun usable(key: String) = byKey[key]?.takeIf { it.recommendedIdsCsv.isNotBlank() && key !in disliked && it.tmdbId != null }
        val opinions = votes.filter { it.vote > 0 && it.mediaType == type }.map { it.itemKey to it.votedAtMs } +
            history.filter { it.mediaType == type && !TasteProfile.isQuitEarly(it, nowEpochMs) }
                .map { it.itemKey to it.lastWatchedAtMs }
        return opinions.filter { it.second > resetAtMs }.sortedByDescending { it.second }.firstNotNullOfOrNull { usable(it.first) }
            ?: saved.filter { it.mediaType == type && it.savedAtMs > resetAtMs }
                .sortedByDescending { it.savedAtMs }.firstNotNullOfOrNull { usable(it.itemKey) }
    }

    /** "Crime Thrillers": the genre that reads as a kind of title goes last. Null when neither does. */
    internal fun pairLabel(first: Int, second: Int): String? {
        val noun = listOf(first, second).filter { it in GENRE_NOUNS }.minByOrNull { GENRE_NOUNS.keys.indexOf(it) }
        val other = if (noun == first) second else first
        val otherName = if (other == 10749) "Romantic" else RowEngine.GENRE_LABELS[other] ?: return null
        if (noun != null) return "$otherName ${GENRE_NOUNS.getValue(noun)}"
        val name = RowEngine.GENRE_LABELS[first] ?: return null
        return "$name & ${RowEngine.GENRE_LABELS[second] ?: return null}"
    }

    // In order of which makes the better last word
    private val GENRE_NOUNS = linkedMapOf(
        53 to "Thrillers",
        35 to "Comedies",
        18 to "Dramas",
        9648 to "Mysteries",
        12 to "Adventures",
        99 to "Documentaries",
        10749 to "Romances",
    )
}
