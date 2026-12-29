package com.slate.tv.data.repo

import com.slate.tv.data.db.writeTransaction
import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.SearchIndexFts
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.VodSourceEntity
import com.slate.tv.data.source.effectivePriority
import com.slate.tv.domain.MatchedVodResult

/** One playlist's freshly fetched movies or series. */
data class VodSection(
    val categories: List<VodCategoryEntity>,
    val matched: MatchedVodResult,
)

/**
 * Catalogue writes. Each batch is its own short transaction and stale rows are removed last, so
 * screens keep reading and progress saves never queue behind a sync.
 */
class CatalogWriter(private val database: SlateDatabase) {
    private val playlistDao = database.playlistDao()
    private val vodDao = database.vodDao()
    private val liveDao = database.liveDao()
    private val searchDao = database.searchDao()
    private val syncDao = database.syncDao()
    private val titles = TitleLinks(database)

    /** Returns channel keys that moved, old to new (M3U ids that changed). */
    suspend fun writeLive(
        playlistId: Long,
        categories: List<LiveCategoryEntity>,
        channels: List<LiveChannelEntity>,
        matchByUrl: Boolean,
    ): Map<String, String> {
        if (playlistDao.getById(playlistId) == null) return emptyMap() // deleted while downloading
        val old = liveDao.getRawChannels(playlistId)
        val newKeys = channels.mapTo(HashSet()) { it.channelKey }
        val moved = HashMap<String, String>()
        if (matchByUrl) {
            val newKeyByUrl = channels.associate { it.streamUrl to it.channelKey }
            for (channel in old) {
                if (channel.channelKey in newKeys) continue
                newKeyByUrl[channel.streamUrl]?.let { moved[channel.channelKey] = it }
            }
        }
        channels.chunked(BATCH).forEach { liveDao.insertChannels(it) }
        old.map { it.channelKey }.filterNot { it in newKeys }.chunked(IN_LIMIT).forEach { liveDao.deleteChannels(it) }
        database.writeTransaction {
            liveDao.deleteCategoriesForPlaylist(playlistId)
            categories.chunked(BATCH).forEach { liveDao.insertCategories(it) }
        }
        return moved
    }

    /**
     * Merges [fresh] with the stored rows of every other playlist and writes the result.
     * Returns item keys that user data has to follow, old to new.
     */
    suspend fun writeVod(mediaType: String, fresh: Map<Long, VodSection>): Map<String, String> {
        if (fresh.isEmpty()) return emptyMap()
        val playlists = playlistDao.getAll().sortedWith(
            compareByDescending<PlaylistConfigEntity> { it.isActive }.thenByDescending { it.effectivePriority }.thenBy { it.id },
        )
        val oldItems = vodDao.getAllByType(mediaType).associateBy { it.itemKey }
        val oldSources = vodDao.getAllSourcesByType(mediaType)
        val oldCategories = vodDao.getAllCategoriesByType(mediaType).groupBy { it.playlistId }
        val oldSourcesByPlaylist = oldSources.groupBy { it.playlistId }
        val oldKeyBySourceId = oldSources.associate { it.sourceId to it.itemKey }

        val items = LinkedHashMap<String, VodItemEntity>()
        val sources = ArrayList<VodSourceEntity>()
        val categories = ArrayList<VodCategoryEntity>()
        val rankOffsets = HashMap<String, Int>()
        for (playlist in playlists) {
            val section = fresh[playlist.id]
                ?.let { VodSection(it.categories, keepUnmatchedKeys(it.matched, oldKeyBySourceId)) }
                ?: stored(
                    playlist.id,
                    oldItems,
                    oldSourcesByPlaylist[playlist.id].orEmpty(),
                    oldCategories[playlist.id].orEmpty(),
                )
            categories.addAll(section.categories)
            merge(playlist.id, section.matched, items, sources, rankOffsets)
        }

        items.values.toList().chunked(BATCH).forEach { vodDao.insertItems(it) }
        sources.chunked(BATCH).forEach { vodDao.insertSources(it) }
        oldItems.keys.filterNot { it in items }.chunked(IN_LIMIT).forEach { vodDao.deleteItems(it) }
        val sourceIds = sources.mapTo(HashSet()) { it.sourceId }
        oldSources.map { it.sourceId }.filterNot { it in sourceIds }.chunked(IN_LIMIT).forEach { vodDao.deleteSources(it) }
        database.writeTransaction {
            vodDao.deleteAllCategoriesByType(mediaType)
            categories.chunked(BATCH).forEach { vodDao.insertCategories(it) }
        }

        // The same stream under a new key: a changed M3U id, or a title the catalogue now knows, no longer knows or
        // knows by another id
        val newBySourceId = sources.associate { it.sourceId to it.itemKey }
        val newTitleBySourceId = sources.associate { it.sourceId to it.rawTitle }
        val newByUrl = sources.associate { (it.playlistId to it.streamUrl) to it.itemKey }
        val moved = HashMap<String, String>()
        for (source in oldSources) {
            val oldKey = source.itemKey
            if (oldKey in items) continue
            // Providers reuse stream ids. A known title only moves with a stream that still has its name
            if (":raw:" !in oldKey && source.rawTitle != newTitleBySourceId[source.sourceId]) continue
            val newKey = newByUrl[source.playlistId to source.streamUrl] ?: newBySourceId[source.sourceId] ?: continue
            // With copies in several places, a matched title is the better home
            if (":raw:" in newKey && moved[oldKey] != null) continue
            moved[oldKey] = newKey
        }
        return moved
    }

    /** Favourites, own groups, history, saved titles and Kids approvals follow their channel or title. */
    suspend fun moveUserData(items: Map<String, String>, channels: Map<String, String>) {
        if (items.isEmpty() && channels.isEmpty()) return
        database.writeTransaction {
            items.forEach { (old, new) ->
                titles.move(old, new)
                database.downloadDao().moveItem(old, new)
            }
            channels.forEach { (old, new) ->
                syncDao.moveChannelPrefs(old, new)
                syncDao.dropChannelPrefs(old)
                syncDao.moveKidsChannel(old, new)
                syncDao.dropKidsChannel(old)
                database.customGroupDao().moveChannel(old, new)
                database.customGroupDao().dropChannel(old)
            }
        }
    }

    suspend fun writeSearchIndex(entries: List<SearchIndexFts>) {
        val wanted = entries.associateByTo(LinkedHashMap()) { it }
        val stale = ArrayList<Long>()
        for (row in searchDao.getRows()) {
            // Removing a match means the row is already indexed; anything else is stale or a duplicate
            if (wanted.remove(SearchIndexFts(row.itemKey, row.mediaType, row.title, row.subtitle)) == null) {
                stale.add(row.rowid)
            }
        }
        stale.chunked(IN_LIMIT).forEach { searchDao.deleteRows(it) }
        wanted.keys.chunked(BATCH).forEach { searchDao.insertBatch(it) }
    }

    /** An unmatched title keeps the key it already had, whatever the playlists' order is now. */
    private fun keepUnmatchedKeys(matched: MatchedVodResult, oldKeyBySourceId: Map<String, String>): MatchedVodResult {
        val renamed = HashMap<String, String>()
        val items = matched.items.map { item ->
            val old = oldKeyBySourceId[item.bestSourceId]
            if (item.tmdbId == null && old != null && old != item.itemKey && old.startsWith("${item.mediaType}:raw:")) {
                renamed[item.itemKey] = old
                item.copy(itemKey = old)
            } else {
                item
            }
        }
        if (renamed.isEmpty()) return matched
        return MatchedVodResult(items, matched.sources.map { s -> renamed[s.itemKey]?.let { s.copy(itemKey = it) } ?: s })
    }

    /** Rebuilds what one playlist contributed, from the merged rows. */
    private fun stored(
        playlistId: Long,
        items: Map<String, VodItemEntity>,
        sources: List<VodSourceEntity>,
        categories: List<VodCategoryEntity>,
    ): VodSection {
        val names = categories.associate { it.categoryId to it.name }
        val outItems = ArrayList<VodItemEntity>()
        val outSources = ArrayList<VodSourceEntity>()
        for ((key, group) in sources.groupBy { it.itemKey }) {
            val item = items[key] ?: continue
            val ranked = group.sortedBy { it.sourceRank }.mapIndexed { rank, s -> s.copy(sourceRank = rank) }
            val best = ranked.first()
            val categoryId = best.categoryId.ifBlank { item.categoryId }
            outSources.addAll(ranked.map { if (it.categoryId.isBlank()) it.copy(categoryId = categoryId) else it })
            outItems.add(
                item.copy(
                    playlistId = playlistId,
                    categoryId = categoryId,
                    categoryName = names[categoryId] ?: item.categoryName,
                    bestSourceId = best.sourceId,
                    bestQualityLabel = best.qualityLabel,
                    sourceCount = ranked.size,
                    allSourcesAreCam = ranked.all { it.isCam },
                ),
            )
        }
        return VodSection(categories, MatchedVodResult(outItems, outSources))
    }

    private fun merge(
        playlistId: Long,
        matched: MatchedVodResult,
        items: MutableMap<String, VodItemEntity>,
        sources: MutableList<VodSourceEntity>,
        rankOffsets: MutableMap<String, Int>,
    ) {
        val renamed = HashMap<String, String>()
        val offsets = HashMap<String, Int>()
        for (item in matched.items) {
            var key = item.itemKey
            val existing = items[key]
            if (existing != null && existing.tmdbId == null) {
                // Unmatched titles from different playlists are unrelated even when stream ids collide
                key = "${item.mediaType}:raw:$playlistId:${item.bestSourceId.substringAfterLast(':')}"
                renamed[item.itemKey] = key
            }
            val owner = items[key]
            if (owner == null) {
                items[key] = if (key == item.itemKey) item else item.copy(itemKey = key)
            } else {
                // The earlier (higher priority, enabled) playlist keeps ownership
                items[key] = owner.copy(
                    sourceCount = owner.sourceCount + item.sourceCount,
                    allSourcesAreCam = owner.allSourcesAreCam && item.allSourcesAreCam,
                    addedEpochSec = maxOf(owner.addedEpochSec, item.addedEpochSec),
                )
            }
            offsets[key] = rankOffsets[key] ?: 0
            rankOffsets[key] = (rankOffsets[key] ?: 0) + item.sourceCount
        }
        for (source in matched.sources) {
            val key = renamed[source.itemKey] ?: source.itemKey
            sources.add(source.copy(itemKey = key, sourceRank = source.sourceRank + (offsets[key] ?: 0)))
        }
    }

    private companion object {
        const val BATCH = 500
        const val IN_LIMIT = 900
    }
}
