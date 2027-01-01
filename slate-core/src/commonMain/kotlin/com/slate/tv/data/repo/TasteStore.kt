package com.slate.tv.data.repo

import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TastePicksEntity
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.data.db.writeTransaction
import com.slate.tv.domain.KidsFilter
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.RowEngine
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.TasteCredit
import com.slate.tv.domain.TasteKind
import com.slate.tv.domain.TastePicks
import com.slate.tv.domain.TasteProfile
import com.slate.tv.domain.TasteScorer
import com.slate.tv.domain.TasteShelves
import com.slate.tv.domain.VoteTaste
import com.slate.tv.platform.currentTimeMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a page needs to know about one profile's taste. */
class Taste(val scorer: TasteScorer, val rows: List<ShelfRowModel>, val resetAtMs: Long)

/** One profile's signals and what they add up to. */
private class Signals(
    val history: List<WatchHistoryEntity>,
    val saved: List<SavedItemEntity>,
    val votes: List<TitleVoteEntity>,
    val credits: List<TasteCredit>,
    val profile: TasteProfile,
)

/** Reads a profile's taste and keeps its built shelves, rebuilding them at most once a day. */
class TasteStore(
    private val database: SlateDatabase,
    private val scope: CoroutineScope,
    private val now: () -> Long = ::currentTimeMillis,
    private val syncBeforeRebuild: (suspend () -> Unit)? = null,
) {
    private val dao = database.tasteDao()

    /** Picks built from one service's titles. In memory only: they are not part of the synced record. */
    private val servicePicksLock = Mutex()
    private val servicePicks = HashMap<String, TastePicks>()

    /** [pools] are the playable titles of each type the page shows, already Kids-filtered for a Kids profile. */
    suspend fun load(profileId: Long, isKids: Boolean, pools: Map<MediaType, List<VodItemEntity>>): Taste =
        withContext(Dispatchers.Default) {
            val nowMs = now()
            val stored = dao.getAll(profileId).associateBy { it.mediaType }
            val resetAtMs = stored.values.maxOfOrNull { it.resetAtMs } ?: 0L
            val signals = signals(profileId, isKids, resetAtMs, nowMs)
            val history = signals.history
            val votes = signals.votes
            val profile = signals.profile

            fun build(type: MediaType, pool: List<VodItemEntity>) =
                TasteShelves.build(type, pool, profile, history, signals.saved, votes, signals.credits, resetAtMs, nowMs, isKids)

            val rows = if (profile.isThin) {
                emptyList()
            } else {
                pools.flatMap { (type, pool) ->
                    val kept = stored[type.name]?.let { TastePicks.decode(it.record) }
                    val picks = when {
                        kept == null -> build(type, pool).also { save(profileId, type, resetAtMs, it) }
                        // Show what is kept immediately; check the account before rebuilding so another device's fresh picks win
                        kept.isStale(nowMs) -> kept.also {
                            scope.launch(Dispatchers.Default) {
                                rebuildIfStillDue(profileId, type, resetAtMs, isKids, pool)
                            }
                        }
                        else -> kept
                    }
                    rowsWithLocalFill(type, picks, pool, history, signals.saved, votes, signals.credits, profile, resetAtMs, nowMs, isKids)
                }
            }
            Taste(TasteScorer(profile, pools.values.flatten()), rows, resetAtMs)
        }

    private suspend fun rebuildIfStillDue(
        profileId: Long,
        type: MediaType,
        resetAtMs: Long,
        isKids: Boolean,
        pool: List<VodItemEntity>,
    ) {
        syncBeforeRebuild?.invoke()
        val afterMs = now()
        val currentRows = dao.getAll(profileId)
        val currentResetAt = currentRows.maxOfOrNull { it.resetAtMs } ?: 0L
        if (currentResetAt != resetAtMs) return
        val currentPicks = currentRows.firstOrNull { it.mediaType == type.name }?.let { TastePicks.decode(it.record) }
        if (currentPicks != null && !currentPicks.isStale(afterMs)) return
        val fresh = signals(profileId, isKids, currentResetAt, afterMs)
        if (fresh.profile.isThin) return
        val built = TasteShelves.build(
            type, pool, fresh.profile, fresh.history, fresh.saved, fresh.votes, fresh.credits,
            currentResetAt, afterMs, isKids,
        )
        save(profileId, type, currentResetAt, built)
    }

    /**
     * Shows [picks] with this device's titles. If a synced shelf drops under 4 titles because this device lacks
     * some of its ids, fills it locally for display without writing the fill back to Room or syncing it.
     */
    private fun rowsWithLocalFill(
        type: MediaType,
        picks: TastePicks,
        pool: List<VodItemEntity>,
        history: List<WatchHistoryEntity>,
        saved: List<SavedItemEntity>,
        votes: List<TitleVoteEntity>,
        credits: List<TasteCredit>,
        profile: TasteProfile,
        resetAtMs: Long,
        nowMs: Long,
        isKids: Boolean,
    ): List<ShelfRowModel> {
        val shown = TasteShelves.rows(type, picks, pool, history, votes, isKids)
        if (shown.size >= picks.shelves.size) return shown
        val disliked = VoteTaste.disliked(votes)
        val byId = shown.associateBy { it.id }
        val local by lazy {
            val built = TasteShelves.build(type, pool, profile, history, saved, votes, credits, resetAtMs, nowMs, isKids)
            TasteShelves.rows(type, built, pool, history, votes, isKids)
        }
        return picks.shelves.mapNotNull { shelf ->
            val rowId = shelf.kind.rowId(type, shelf.basisId)
            byId[rowId] ?: run {
                val anchorDisliked = shelf.kind == TasteKind.BECAUSE && "${type.name}:tmdb:${shelf.basisId}" in disliked
                if (anchorDisliked) return@mapNotNull null
                local.firstOrNull { shelf.kind.owns(it) && it.vodItems.size >= RowEngine.MIN_VOD_ROW_ITEMS }
            }
        }
    }

    /** The profile's taste measured against [pool], for ordering titles rather than building shelves. */
    suspend fun scorer(profileId: Long, isKids: Boolean, pool: List<VodItemEntity>): TasteScorer =
        withContext(Dispatchers.Default) {
            TasteScorer(signals(profileId, isKids, resetAt(profileId), now()).profile, pool)
        }

    /** "Picks for You" among one service's [pool], by the same rules as Discover's and rebuilt as often. */
    suspend fun picksFor(
        profileId: Long,
        isKids: Boolean,
        type: MediaType,
        service: String,
        pool: List<VodItemEntity>,
    ): ShelfRowModel? = withContext(Dispatchers.Default) {
        val nowMs = now()
        val resetAtMs = resetAt(profileId)
        val signals = signals(profileId, isKids, resetAtMs, nowMs)
        if (signals.profile.isThin) return@withContext null
        val key = "$profileId:$isKids:${type.name}:$service:$resetAtMs"
        val cached = servicePicksLock.withLock { servicePicks[key]?.takeUnless { it.isStale(nowMs) } }
        val picks = cached
            ?: TasteShelves.build(
                type, pool, signals.profile, signals.history, signals.saved, signals.votes, signals.credits,
                resetAtMs, nowMs, isKids,
            ).also { built ->
                if (built.shelves.isNotEmpty()) {
                    servicePicksLock.withLock { servicePicks[key] = built }
                }
            }
        TasteShelves.rows(type, picks, pool, signals.history, signals.votes, isKids)
            .firstOrNull { TasteKind.PICKS.owns(it) }
    }

    private suspend fun resetAt(profileId: Long): Long = dao.getAll(profileId).maxOfOrNull { it.resetAtMs } ?: 0L

    private suspend fun signals(profileId: Long, isKids: Boolean, resetAtMs: Long, nowMs: Long): Signals {
        val history = database.watchHistoryDao().getAllForProfile(profileId)
        val saved = database.savedItemDao().getAll(profileId)
        val votes = database.titleVoteDao().getAll(profileId)
        val items = (history.map { it.itemKey } + saved.map { it.itemKey } + votes.map { it.itemKey })
            .distinct().chunked(900).flatMap { database.vodDao().getItemsByKeys(it) }
            .filter { !isKids || KidsFilter.isSafeForKids(it) }
        val credits = items.groupBy { it.mediaType }.flatMap { (type, ofType) ->
            ofType.mapNotNull { it.tmdbId }.chunked(900).flatMap { dao.creditsAround(type, it) }
        }.distinct().map { TasteCredit(it.mediaType, it.tmdbId, it.personId, it.name, it.role) }
        val profile = TasteProfile.build(history, saved, votes, items, credits, resetAtMs, nowMs, isKids)
        return Signals(history, saved, votes, credits, profile)
    }

    /** Signals from before now stop counting; history, saves and votes stay. */
    suspend fun reset(profileId: Long) {
        val nowMs = now()
        dao.upsert(listOf(MediaType.MOVIE, MediaType.SERIES).map { TastePicksEntity(profileId, it.name, nowMs, "") })
    }

    private suspend fun save(profileId: Long, type: MediaType, resetAtMs: Long, picks: TastePicks) {
        if (picks.shelves.isEmpty()) return
        database.writeTransaction {
            // A reset, or the profile going, while this was being built wins
            val current = dao.getAll(profileId).maxOfOrNull { it.resetAtMs } ?: 0L
            if (current == resetAtMs && (profileId == ProfileEntity.DEFAULT_ID || database.profileDao().get(profileId) != null)) {
                dao.upsert(listOf(TastePicksEntity(profileId, type.name, resetAtMs, picks.encode())))
            }
        }
    }
}
