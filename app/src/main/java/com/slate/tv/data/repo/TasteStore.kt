package com.slate.tv.data.repo

import androidx.room.withTransaction
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TastePicksEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.domain.KidsFilter
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.TasteCredit
import com.slate.tv.domain.TastePicks
import com.slate.tv.domain.TasteProfile
import com.slate.tv.domain.TasteScorer
import com.slate.tv.domain.TasteShelves
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a page needs to know about one profile's taste. */
internal class Taste(val scorer: TasteScorer, val rows: List<ShelfRowModel>, val resetAtMs: Long)

/** Reads a profile's taste and keeps its built shelves, rebuilding them at most once a day. */
internal class TasteStore(
    private val database: SlateDatabase,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = database.tasteDao()

    /** [pools] are the playable titles of each type the page shows, already Kids-filtered for a Kids profile. */
    suspend fun load(profileId: Long, isKids: Boolean, pools: Map<MediaType, List<VodItemEntity>>): Taste =
        withContext(Dispatchers.Default) {
            val nowMs = now()
            val stored = dao.getAll(profileId).associateBy { it.mediaType }
            val resetAtMs = stored.values.maxOfOrNull { it.resetAtMs } ?: 0L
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

            fun build(type: MediaType, pool: List<VodItemEntity>) =
                TasteShelves.build(type, pool, profile, history, saved, votes, credits, resetAtMs, nowMs, isKids)

            val rows = if (profile.isThin) {
                emptyList()
            } else {
                pools.flatMap { (type, pool) ->
                    val kept = stored[type.name]?.let { TastePicks.decode(it.record) }
                    val picks = when {
                        kept == null -> build(type, pool).also { save(profileId, type, resetAtMs, it) }
                        // Show what is kept, and have the new shelves ready for the next visit
                        kept.isStale(nowMs) -> kept.also {
                            scope.launch(Dispatchers.Default) { save(profileId, type, resetAtMs, build(type, pool)) }
                        }
                        else -> kept
                    }
                    TasteShelves.rows(type, picks, pool, history, votes, isKids)
                }
            }
            Taste(TasteScorer(profile, pools.values.flatten()), rows, resetAtMs)
        }

    /** Signals from before now stop counting; history, saves and votes stay. */
    suspend fun reset(profileId: Long) {
        val nowMs = now()
        dao.upsert(listOf(MediaType.MOVIE, MediaType.SERIES).map { TastePicksEntity(profileId, it.name, nowMs, "") })
    }

    private suspend fun save(profileId: Long, type: MediaType, resetAtMs: Long, picks: TastePicks) {
        if (picks.shelves.isEmpty()) return
        database.withTransaction {
            // A reset, or the profile going, while this was being built wins
            val current = dao.getAll(profileId).maxOfOrNull { it.resetAtMs } ?: 0L
            if (current == resetAtMs && (profileId == ProfileEntity.DEFAULT_ID || database.profileDao().get(profileId) != null)) {
                dao.upsert(listOf(TastePicksEntity(profileId, type.name, resetAtMs, picks.encode())))
            }
        }
    }
}
