package com.slate.tv.data.db

import com.slate.tv.data.sync.SyncLedger
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Live channel columns with the active profile's favorites/recency overlaid from channel_prefs.
 * Every profile-aware channel query selects through this so LiveChannelEntity stays one shape.
 */
private const val CHANNEL_SELECT = """
    c.channelKey, c.playlistId, c.streamId, c.channelNum, c.name, c.categoryId, c.categoryName,
    c.logoUrl, c.epgChannelId, c.streamUrl, c.observedQuality, c.isDead, c.tvArchive, c.tvArchiveDays,
    COALESCE(p.isFavorite, 0) AS isFavorite,
    COALESCE(p.lastWatchedAtMs, 0) AS lastWatchedAtMs,
    COALESCE(p.watchCount, 0) AS watchCount
    FROM live_channels c
    LEFT JOIN channel_prefs p ON p.channelKey = c.channelKey AND p.profileId = :profileId
"""

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY id ASC")
    fun observeAll(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles ORDER BY id ASC")
    suspend fun getAll(): List<ProfileEntity>

    @Query("SELECT * FROM profiles WHERE id = :id LIMIT 1")
    suspend fun get(id: Long): ProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ProfileEntity): Long

    @Query("DELETE FROM profiles WHERE id = :id AND id != 1")
    suspend fun delete(id: Long)
}

@Dao
interface ChannelPrefsDao {
    @Query("SELECT * FROM channel_prefs WHERE profileId = :profileId AND channelKey = :channelKey LIMIT 1")
    suspend fun get(profileId: Long, channelKey: String): ChannelPrefsEntity?

    @Query("SELECT * FROM channel_prefs WHERE profileId = :profileId")
    suspend fun getAll(profileId: Long): List<ChannelPrefsEntity>

    @Query("SELECT * FROM channel_prefs")
    suspend fun getAllEntries(): List<ChannelPrefsEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(prefs: ChannelPrefsEntity)

    @Query("DELETE FROM channel_prefs WHERE profileId = :profileId")
    suspend fun deleteForProfile(profileId: Long)

    @Transaction
    suspend fun setFavorite(profileId: Long, channelKey: String, isFavorite: Boolean) {
        val prev = get(profileId, channelKey) ?: ChannelPrefsEntity(profileId, channelKey)
        // A new favorite goes after the ones put in order; with none placed it stays unplaced like the rest
        val order = when {
            !isFavorite -> 0
            prev.isFavorite -> prev.favoriteOrder
            else -> lastFavoriteOrder(profileId).let { if (it > 0) it + 1 else 0 }
        }
        upsert(prev.copy(isFavorite = isFavorite, favoriteOrder = order))
    }

    @Query("SELECT COALESCE(MAX(favoriteOrder), 0) FROM channel_prefs WHERE profileId = :profileId AND isFavorite = 1")
    suspend fun lastFavoriteOrder(profileId: Long): Int

    @Transaction
    suspend fun recordWatch(profileId: Long, channelKey: String, watchedAtMs: Long) {
        val prev = get(profileId, channelKey) ?: ChannelPrefsEntity(profileId, channelKey)
        upsert(prev.copy(lastWatchedAtMs = watchedAtMs, watchCount = prev.watchCount + 1))
    }
}

@Dao
interface KidsLiveAllowDao {
    @Query("SELECT * FROM kids_live_allow WHERE profileId = :profileId")
    suspend fun getForProfile(profileId: Long): List<KidsLiveAllowEntity>

    @Query("SELECT * FROM kids_live_allow")
    suspend fun getAllEntries(): List<KidsLiveAllowEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: KidsLiveAllowEntity)

    @Query("DELETE FROM kids_live_allow WHERE profileId = :profileId AND kind = :kind AND targetKey = :targetKey")
    suspend fun delete(profileId: Long, kind: String, targetKey: String)

    @Query("DELETE FROM kids_live_allow WHERE profileId = :profileId")
    suspend fun deleteForProfile(profileId: Long)

    @Query("DELETE FROM kids_live_allow WHERE targetKey LIKE :playlistId || ':%'")
    suspend fun deleteForPlaylist(playlistId: Long)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists WHERE isActive = 1 ORDER BY priority DESC, id ASC LIMIT 1")
    fun observeActivePlaylist(): Flow<PlaylistConfigEntity?>

    @Query("SELECT * FROM playlists WHERE isActive = 1 ORDER BY priority DESC, id ASC")
    fun observeActivePlaylists(): Flow<List<PlaylistConfigEntity>>

    @Query("SELECT * FROM playlists ORDER BY priority DESC, id ASC")
    fun observeAll(): Flow<List<PlaylistConfigEntity>>

    @Query("SELECT * FROM playlists WHERE isActive = 1 ORDER BY priority DESC, id ASC LIMIT 1")
    suspend fun getActivePlaylist(): PlaylistConfigEntity?

    @Query("SELECT * FROM playlists WHERE isActive = 1 ORDER BY priority DESC, id ASC")
    suspend fun getActivePlaylists(): List<PlaylistConfigEntity>

    @Query("SELECT * FROM playlists WHERE id = :playlistId LIMIT 1")
    suspend fun getById(playlistId: Long): PlaylistConfigEntity?

    @Query("SELECT * FROM playlists ORDER BY priority DESC, id ASC")
    suspend fun getAll(): List<PlaylistConfigEntity>

    @Query("UPDATE playlists SET isActive = :enabled WHERE id = :playlistId")
    suspend fun setEnabled(playlistId: Long, enabled: Boolean)

    @Query("UPDATE playlists SET priority = :priority WHERE id = :playlistId")
    suspend fun setPriority(playlistId: Long, priority: Int)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deleteById(playlistId: Long)

    @Query("UPDATE playlists SET isActive = 0")
    suspend fun deactivateAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrReplace(playlist: PlaylistConfigEntity): Long

    @Query(
        """
        UPDATE playlists
        SET lastSyncEpochMs = :lastSyncEpochMs,
            vodCount = :vodCount,
            seriesCount = :seriesCount,
            liveCount = :liveCount
        WHERE id = :playlistId
        """,
    )
    suspend fun updateSyncStats(
        playlistId: Long,
        lastSyncEpochMs: Long,
        vodCount: Int,
        seriesCount: Int,
        liveCount: Int,
    )
}

@Dao
interface TmdbCatalogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBatch(items: List<TmdbCatalogEntity>)

    @Query("SELECT COUNT(*) FROM tmdb_catalog")
    suspend fun getCount(): Int

    @Query("SELECT MAX(detailFetchedAtMs) FROM tmdb_catalog")
    suspend fun getLatestDetailTimestamp(): Long?

    @Query("SELECT * FROM tmdb_catalog WHERE mediaType = :mediaType")
    suspend fun getByMediaType(mediaType: String): List<TmdbCatalogEntity>

    @Query("SELECT * FROM tmdb_catalog WHERE tmdbId = :tmdbId AND mediaType = :mediaType LIMIT 1")
    suspend fun getById(tmdbId: Int, mediaType: String): TmdbCatalogEntity?

    @Query(
        """
        UPDATE tmdb_catalog
        SET overview = :overview,
            castCsv = :castCsv,
            certification = CASE WHEN :certification != '' THEN :certification ELSE certification END,
            runtime = CASE WHEN :runtime > 0 THEN :runtime ELSE runtime END,
            detailFetchedAtMs = :detailFetchedAtMs
        WHERE tmdbId = :tmdbId AND mediaType = :mediaType
        """,
    )
    suspend fun updateDetail(
        tmdbId: Int,
        mediaType: String,
        overview: String,
        castCsv: String,
        certification: String,
        runtime: Int,
        detailFetchedAtMs: Long,
    )

    @Query("DELETE FROM tmdb_catalog")
    suspend fun clearAll()
}

@Dao
interface VodDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<VodItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSources(sources: List<VodSourceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(categories: List<VodCategoryEntity>)

    @Query(
        """
        DELETE FROM vod_items
        WHERE playlistId = :playlistId
          AND NOT EXISTS (SELECT 1 FROM vod_sources s WHERE s.itemKey = vod_items.itemKey)
        """,
    )
    suspend fun deleteItemsForPlaylist(playlistId: Long)

    @Query("DELETE FROM vod_sources WHERE playlistId = :playlistId")
    suspend fun deleteSourcesForPlaylist(playlistId: Long)

    @Query("DELETE FROM vod_categories WHERE playlistId = :playlistId")
    suspend fun deleteCategoriesForPlaylist(playlistId: Long)

    @Query(
        """
        DELETE FROM vod_items
        WHERE playlistId = :playlistId
          AND mediaType = :mediaType
          AND NOT EXISTS (SELECT 1 FROM vod_sources s WHERE s.itemKey = vod_items.itemKey)
        """,
    )
    suspend fun deleteItemsForPlaylistAndType(playlistId: Long, mediaType: String)

    @Query(
        """
        DELETE FROM vod_sources
        WHERE playlistId = :playlistId
          AND sourceId LIKE (:playlistId || ':' || :mediaType || ':%')
        """,
    )
    suspend fun deleteSourcesForPlaylistAndType(playlistId: Long, mediaType: String)

    @Query("DELETE FROM vod_categories WHERE playlistId = :playlistId AND mediaType = :mediaType")
    suspend fun deleteCategoriesForPlaylistAndType(playlistId: Long, mediaType: String)

    @Query(
        """
        SELECT * FROM vod_categories
        WHERE playlistId = :playlistId AND mediaType = :mediaType
        ORDER BY sortOrder ASC
        """,
    )
    suspend fun getCategories(playlistId: Long, mediaType: String): List<VodCategoryEntity>

    @Query("SELECT * FROM vod_items WHERE itemKey = :itemKey LIMIT 1")
    suspend fun getItem(itemKey: String): VodItemEntity?

    @Query("SELECT * FROM vod_items WHERE itemKey IN (:keys)")
    suspend fun getItemsByKeys(keys: List<String>): List<VodItemEntity>

    @Query(
        """
        SELECT * FROM vod_items
        WHERE playlistId = :playlistId AND mediaType = :mediaType
        ORDER BY qualityScore DESC
        """,
    )
    suspend fun getItemsByMediaType(playlistId: Long, mediaType: String): List<VodItemEntity>

    @Query(
        """
        SELECT * FROM vod_items
        WHERE playlistId = :playlistId AND mediaType = :mediaType AND matchConfidence > 0
        ORDER BY qualityScore DESC
        """,
    )
    suspend fun getMatchedItemsByMediaType(playlistId: Long, mediaType: String): List<VodItemEntity>

    @Query(
        """
        SELECT * FROM vod_items
        WHERE playlistId = :playlistId AND mediaType = :mediaType AND categoryId = :categoryId
        ORDER BY qualityScore DESC, addedEpochSec DESC
        LIMIT :limit
        """,
    )
    suspend fun getItemsByCategory(
        playlistId: Long,
        mediaType: String,
        categoryId: String,
        limit: Int = 250,
    ): List<VodItemEntity>

    @Query(
        """
        SELECT * FROM vod_items
        WHERE playlistId = :playlistId AND mediaType = :mediaType AND tmdbId IN (:tmdbIds)
        ORDER BY qualityScore DESC
        """,
    )
    suspend fun getMatchedItemsByTmdbIds(
        playlistId: Long,
        mediaType: String,
        tmdbIds: List<Int>,
    ): List<VodItemEntity>

    @Query(
        """
        SELECT c.* FROM vod_categories c
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.isActive = 1 AND c.mediaType = :mediaType
        ORDER BY p.priority DESC, c.sortOrder ASC
        """,
    )
    suspend fun getAllActiveCategories(mediaType: String): List<VodCategoryEntity>

    @Query(
        """
        SELECT c.* FROM vod_categories c
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.isActive = 1 AND c.mediaType = :mediaType
          AND EXISTS (
              SELECT 1 FROM vod_sources s
              INNER JOIN vod_items v ON v.itemKey = s.itemKey
              WHERE v.mediaType = :mediaType
                AND s.playlistId = c.playlistId AND s.categoryId = c.categoryId
          )
        ORDER BY p.priority DESC, c.sortOrder ASC
        """,
    )
    suspend fun getAllActiveNonEmptyCategories(mediaType: String): List<VodCategoryEntity>

    @Query(
        """
        SELECT c.* FROM vod_categories c
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.isActive = 1 AND c.mediaType = :mediaType
          AND EXISTS (
              SELECT 1 FROM vod_sources s
              INNER JOIN vod_items v ON v.itemKey = s.itemKey
              WHERE v.mediaType = :mediaType
                AND s.playlistId = c.playlistId AND s.categoryId = c.categoryId
                AND v.matchConfidence >= 2
                AND UPPER(TRIM(v.certification)) IN ('G', 'PG', 'TV-Y', 'TV-Y7', 'TV-G', 'TV-PG')
          )
        ORDER BY p.priority DESC, c.sortOrder ASC
        """,
    )
    suspend fun getAllActiveKidsCategories(mediaType: String): List<VodCategoryEntity>

    @Query(
        """
        SELECT v.* FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1 AND v.mediaType = :mediaType AND (v.itemKey IN (
                SELECT s.itemKey FROM vod_sources s
                WHERE s.categoryId = :categoryId AND s.playlistId IN (SELECT id FROM playlists WHERE isActive = 1)
                  AND (:playlistId = 0 OR s.playlistId = :playlistId)
            ) OR (v.categoryId = :categoryId AND (:playlistId = 0 OR v.playlistId = :playlistId)))
        ORDER BY v.qualityScore DESC, v.addedEpochSec DESC
        """,
    )
    suspend fun getActiveItemsByCategory(mediaType: String, categoryId: String, playlistId: Long = 0): List<VodItemEntity>

    @Query(
        """
        SELECT v.* FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1
          AND v.mediaType = :mediaType
          AND (v.itemKey IN (
                SELECT s.itemKey FROM vod_sources s
                WHERE s.categoryId = :categoryId AND s.playlistId IN (SELECT id FROM playlists WHERE isActive = 1)
                  AND (:playlistId = 0 OR s.playlistId = :playlistId)
            ) OR (v.categoryId = :categoryId AND (:playlistId = 0 OR v.playlistId = :playlistId)))
          AND v.matchConfidence >= 2
          AND UPPER(TRIM(v.certification)) IN ('G', 'PG', 'TV-Y', 'TV-Y7', 'TV-G', 'TV-PG')
        ORDER BY v.qualityScore DESC, v.addedEpochSec DESC
        """,
    )
    suspend fun getActiveKidsItemsByCategory(mediaType: String, categoryId: String, playlistId: Long = 0): List<VodItemEntity>

    @Query(
        """
        SELECT v.* FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1 AND v.mediaType = :mediaType
        ORDER BY v.qualityScore DESC
        """,
    )
    suspend fun getAllActiveItemsByMediaType(mediaType: String): List<VodItemEntity>

    @Query(
        """
        SELECT COUNT(*) FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1 AND v.mediaType = :mediaType
        """,
    )
    suspend fun countActiveByMediaType(mediaType: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1
          AND v.mediaType = :mediaType
          AND v.matchConfidence >= 2
          AND UPPER(TRIM(v.certification)) IN ('G', 'PG', 'TV-Y', 'TV-Y7', 'TV-G', 'TV-PG')
        """,
    )
    suspend fun countActiveKidsByMediaType(mediaType: String): Int

    @Query(
        """
        SELECT v.* FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1 AND v.mediaType = :mediaType AND v.matchConfidence > 0
        ORDER BY v.qualityScore DESC
        """,
    )
    suspend fun getAllActiveMatchedItemsByMediaType(mediaType: String): List<VodItemEntity>

    @Query(
        """
        SELECT v.* FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1
          AND v.mediaType = :mediaType
          AND v.matchConfidence >= 2
          AND UPPER(TRIM(v.certification)) IN ('G', 'PG', 'TV-Y', 'TV-Y7', 'TV-G', 'TV-PG')
        ORDER BY v.qualityScore DESC
        """,
    )
    suspend fun getAllActiveKidsMatchedItemsByMediaType(mediaType: String): List<VodItemEntity>

    @Query(
        """
        SELECT v.* FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1 AND LOWER(v.title) LIKE :likePattern
        ORDER BY v.popularity DESC, v.qualityScore DESC
        LIMIT :limit
        """,
    )
    suspend fun searchActiveItemsByTitle(likePattern: String, limit: Int = 150): List<VodItemEntity>

    @Query(
        """
        SELECT v.* FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1 AND v.mediaType = :mediaType AND v.tmdbId IN (:tmdbIds)
        ORDER BY v.qualityScore DESC
        """,
    )
    suspend fun getAllActiveMatchedItemsByTmdbIds(
        mediaType: String,
        tmdbIds: List<Int>,
    ): List<VodItemEntity>

    @Query(
        """
        SELECT s.* FROM vod_sources s
        LEFT JOIN playlists p ON p.id = s.playlistId
        WHERE s.itemKey = :itemKey AND (p.id IS NULL OR p.isActive = 1)
        ORDER BY CASE WHEN s.lastErrorCode = 0 THEN 0 ELSE 1 END ASC, COALESCE(p.priority, 0) DESC, s.sourceRank ASC
        """,
    )
    suspend fun getSourcesForItem(itemKey: String): List<VodSourceEntity>

    @Query("UPDATE vod_sources SET lastErrorCode = :errorCode WHERE sourceId = :sourceId")
    suspend fun markSourceError(sourceId: String, errorCode: Int)

    @Query("SELECT COUNT(*) FROM vod_items WHERE playlistId = :playlistId AND matchConfidence > 0")
    suspend fun countMatchedVod(playlistId: Long): Int

    @Query("SELECT COUNT(*) FROM vod_items WHERE playlistId = :playlistId")
    suspend fun countTotalVod(playlistId: Long): Int

    @Query(
        """
        SELECT COUNT(*) FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1 AND v.matchConfidence > 0
        """,
    )
    suspend fun countAllActiveMatchedVod(): Int

    @Query(
        """
        SELECT COUNT(*) FROM vod_items v
        INNER JOIN playlists p ON p.id = v.playlistId
        WHERE p.isActive = 1
        """,
    )
    suspend fun countAllActiveTotalVod(): Int

    @Query("SELECT COUNT(*) FROM vod_items WHERE playlistId = :playlistId AND mediaType = :mediaType")
    suspend fun countByMediaType(playlistId: Long, mediaType: String): Int

    @Query("SELECT * FROM vod_items WHERE mediaType = :mediaType")
    suspend fun getAllByType(mediaType: String): List<VodItemEntity>

    @Query("SELECT s.* FROM vod_sources s INNER JOIN vod_items v ON v.itemKey = s.itemKey WHERE v.mediaType = :mediaType")
    suspend fun getAllSourcesByType(mediaType: String): List<VodSourceEntity>

    @Query("SELECT * FROM vod_categories WHERE mediaType = :mediaType")
    suspend fun getAllCategoriesByType(mediaType: String): List<VodCategoryEntity>

    @Query("SELECT * FROM vod_sources WHERE playlistId = :playlistId")
    suspend fun getSourcesForPlaylist(playlistId: Long): List<VodSourceEntity>

    @Query("SELECT * FROM vod_sources WHERE sourceId = :sourceId LIMIT 1")
    suspend fun getSource(sourceId: String): VodSourceEntity?

    @Query("DELETE FROM vod_categories WHERE mediaType = :mediaType")
    suspend fun deleteAllCategoriesByType(mediaType: String)

    @Query("DELETE FROM vod_items WHERE itemKey IN (:keys)")
    suspend fun deleteItems(keys: List<String>)

    @Query("DELETE FROM vod_sources WHERE sourceId IN (:ids)")
    suspend fun deleteSources(ids: List<String>)

    /** Titles whose owning playlist is gone or disabled. */
    @Query("SELECT * FROM vod_items WHERE playlistId NOT IN (SELECT id FROM playlists WHERE isActive = 1)")
    suspend fun getOrphanedItems(): List<VodItemEntity>

    @Query(
        """
        SELECT s.* FROM vod_sources s
        INNER JOIN playlists p ON p.id = s.playlistId
        WHERE p.isActive = 1 AND s.itemKey IN (:keys)
        ORDER BY p.priority DESC, p.id ASC, s.sourceRank ASC
        """,
    )
    suspend fun getActiveSources(keys: List<String>): List<VodSourceEntity>

    @Query(
        """
        SELECT s.* FROM vod_sources s
        LEFT JOIN playlists p ON p.id = s.playlistId
        WHERE s.itemKey IN (:keys)
        ORDER BY COALESCE(p.isActive, 0) DESC, COALESCE(p.priority, 0) DESC, COALESCE(p.id, s.playlistId) ASC, s.sourceRank ASC
        """,
    )
    suspend fun getAllSourcesForItems(keys: List<String>): List<VodSourceEntity>
}

@Dao
interface LiveDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(categories: List<LiveCategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChannels(channels: List<LiveChannelEntity>)

    @Query("DELETE FROM live_categories WHERE playlistId = :playlistId")
    suspend fun deleteCategoriesForPlaylist(playlistId: Long)

    @Query("DELETE FROM live_channels WHERE playlistId = :playlistId")
    suspend fun deleteChannelsForPlaylist(playlistId: Long)

    @Transaction
    suspend fun replaceLiveData(
        playlistId: Long,
        categories: List<LiveCategoryEntity>,
        channels: List<LiveChannelEntity>,
    ) {
        deleteChannelsForPlaylist(playlistId)
        deleteCategoriesForPlaylist(playlistId)
        categories.chunked(500).forEach { insertCategories(it) }
        channels.chunked(500).forEach { insertChannels(it) }
    }

    @Query("DELETE FROM live_channels WHERE channelKey IN (:keys)")
    suspend fun deleteChannels(keys: List<String>)

    @Query("SELECT channelKey FROM live_channels WHERE playlistId = :playlistId")
    suspend fun getChannelKeys(playlistId: Long): List<String>

    @Query("SELECT * FROM live_categories WHERE playlistId = :playlistId ORDER BY sortOrder ASC")
    suspend fun getCategories(playlistId: Long): List<LiveCategoryEntity>

    @Query(
        """
        SELECT cat.* FROM live_categories cat
        INNER JOIN playlists p ON p.id = cat.playlistId
        WHERE p.isActive = 1
        ORDER BY p.priority DESC, cat.sortOrder ASC
        """,
    )
    suspend fun getAllActiveCategories(): List<LiveCategoryEntity>

    @Query("SELECT $CHANNEL_SELECT WHERE c.playlistId = :playlistId ORDER BY c.channelNum ASC")
    suspend fun getAllChannels(playlistId: Long, profileId: Long): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1
        ORDER BY pl.priority DESC, c.channelNum ASC
        """,
    )
    suspend fun getAllActiveChannels(profileId: Long): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1 AND c.channelNum = :number
        ORDER BY c.isDead ASC, pl.priority DESC
        """,
    )
    suspend fun getActiveChannelsByNumber(number: Int, profileId: Long): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        WHERE c.playlistId = :playlistId AND p.isFavorite = 1
        ORDER BY p.lastWatchedAtMs DESC, c.channelNum ASC
        """,
    )
    suspend fun getFavoriteChannels(playlistId: Long, profileId: Long): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1 AND c.isDead = 0 AND c.channelKey IN (:channelKeys)
        """,
    )
    suspend fun getActiveChannelsByKeys(channelKeys: List<String>, profileId: Long): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1 AND p.isFavorite = 1
        ORDER BY p.lastWatchedAtMs DESC, pl.priority DESC, c.channelNum ASC
        """,
    )
    suspend fun getActiveFavoriteChannels(profileId: Long): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        WHERE c.playlistId = :playlistId AND p.lastWatchedAtMs > 0
        ORDER BY p.lastWatchedAtMs DESC
        LIMIT :limit
        """,
    )
    suspend fun getRecentChannels(playlistId: Long, profileId: Long, limit: Int = 50): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1 AND p.lastWatchedAtMs > 0
        ORDER BY p.lastWatchedAtMs DESC
        LIMIT :limit
        """,
    )
    suspend fun getActiveRecentChannels(profileId: Long, limit: Int = 50): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        WHERE c.playlistId = :playlistId AND c.categoryId = :categoryId
        ORDER BY c.channelNum ASC
        """,
    )
    suspend fun getChannelsByCategory(playlistId: Long, profileId: Long, categoryId: String): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1 AND c.categoryId = :categoryId AND (:playlistId = 0 OR c.playlistId = :playlistId)
        ORDER BY pl.priority DESC, c.channelNum ASC
        """,
    )
    suspend fun getActiveChannelsByCategory(profileId: Long, categoryId: String, playlistId: Long = 0): List<LiveChannelEntity>

    @Query("SELECT $CHANNEL_SELECT WHERE c.channelKey = :channelKey LIMIT 1")
    suspend fun getChannel(channelKey: String, profileId: Long): LiveChannelEntity?

    @Query("SELECT $CHANNEL_SELECT WHERE c.channelKey IN (:keys)")
    suspend fun getChannelsByKeys(keys: List<String>, profileId: Long): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1 AND c.isDead = 0 AND LOWER(c.name) LIKE :likePattern
        ORDER BY COALESCE(p.isFavorite, 0) DESC, pl.priority DESC, c.channelNum ASC
        LIMIT :limit
        """,
    )
    suspend fun searchActiveChannelsByName(
        likePattern: String,
        profileId: Long,
        limit: Int = 80,
    ): List<LiveChannelEntity>

    /** Raw rows without the profile overlay, for sync merges. */
    @Query("SELECT * FROM live_channels WHERE playlistId = :playlistId")
    suspend fun getRawChannels(playlistId: Long): List<LiveChannelEntity>

    @Query(
        """
        SELECT c.* FROM live_channels c
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1
        """,
    )
    suspend fun getAllActiveRawChannels(): List<LiveChannelEntity>

    @Query("SELECT DISTINCT epgChannelId FROM live_channels WHERE playlistId = :playlistId AND epgChannelId != ''")
    suspend fun getActiveEpgChannelIds(playlistId: Long): List<String>

    @Query(
        "SELECT DISTINCT epgChannelId FROM live_channels " +
            "WHERE playlistId = :playlistId AND epgChannelId != '' AND tvArchive = 1",
    )
    suspend fun getCatchUpEpgChannelIds(playlistId: Long): List<String>

    /** Channels that have at least one guide entry, for the Guide grid. */
    @Query(
        """
        SELECT $CHANNEL_SELECT
        WHERE c.playlistId = :playlistId AND c.isDead = 0 AND c.epgChannelId != ''
          AND EXISTS (SELECT 1 FROM epg_programmes e WHERE e.epgChannelId = c.epgChannelId)
        ORDER BY COALESCE(p.isFavorite, 0) DESC, c.channelNum ASC
        """,
    )
    suspend fun getGuideChannels(playlistId: Long, profileId: Long): List<LiveChannelEntity>

    @Query(
        """
        SELECT $CHANNEL_SELECT
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1 AND c.isDead = 0 AND c.epgChannelId != ''
          AND EXISTS (SELECT 1 FROM epg_programmes e WHERE e.epgChannelId = c.epgChannelId)
        ORDER BY COALESCE(p.isFavorite, 0) DESC, pl.priority DESC, c.channelNum ASC
        """,
    )
    suspend fun getActiveGuideChannels(profileId: Long): List<LiveChannelEntity>

    @Query(
        """
        UPDATE live_channels
        SET isDead = 0,
            observedQuality = CASE WHEN :observedQuality != '' THEN :observedQuality ELSE observedQuality END
        WHERE channelKey = :channelKey
        """,
    )
    suspend fun recordObservedQuality(channelKey: String, observedQuality: String)

    @Query("UPDATE live_channels SET isDead = :isDead WHERE channelKey = :channelKey")
    suspend fun markDead(channelKey: String, isDead: Boolean)

    @Query("SELECT COUNT(*) FROM live_channels WHERE playlistId = :playlistId")
    suspend fun countChannels(playlistId: Long): Int

    @Query(
        """
        SELECT COUNT(*) FROM live_channels c
        INNER JOIN playlists pl ON pl.id = c.playlistId
        WHERE pl.isActive = 1
        """,
    )
    suspend fun countAllActiveChannels(): Int
}

@Dao
interface EpgDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBatch(programmes: List<EpgProgrammeEntity>)

    @Query("DELETE FROM epg_programmes WHERE endEpochMs < :cutoffMs")
    suspend fun deleteExpired(cutoffMs: Long)

    @Query("SELECT COALESCE(MAX(id), 0) FROM epg_programmes")
    suspend fun getMaxId(): Long

    /** Drops the previous guide for channels that were just refreshed; other playlists' rows stay. */
    @Query("DELETE FROM epg_programmes WHERE id <= :maxId AND epgChannelId IN (:channelIds)")
    suspend fun deleteUpToId(maxId: Long, channelIds: List<String>)

    /**
     * Programmes overlapping the window for channels the viewer has, in start order per channel.
     * The `+` keeps SQLite off the endEpochMs index, which would visit every future programme;
     * the (epgChannelId, startEpochMs, endEpochMs) index visits only the ones in the window.
     */
    @Query(
        """
        SELECT * FROM epg_programmes
        WHERE epgChannelId IN (SELECT epgChannelId FROM live_channels WHERE epgChannelId != '')
        AND +endEpochMs > :windowStartMs AND startEpochMs <= :windowEndMs
        ORDER BY epgChannelId, startEpochMs
        """,
    )
    suspend fun getProgrammesInWindow(windowStartMs: Long, windowEndMs: Long): List<EpgProgrammeEntity>

    @Query(
        """
        SELECT * FROM epg_programmes
        WHERE epgChannelId IN (:channelIds)
        AND +endEpochMs > :windowStartMs AND startEpochMs <= :windowEndMs
        ORDER BY epgChannelId, startEpochMs
        """,
    )
    suspend fun getProgrammesInWindowFor(channelIds: List<String>, windowStartMs: Long, windowEndMs: Long): List<EpgProgrammeEntity>

    @Query(
        """
        SELECT * FROM epg_programmes
        WHERE epgChannelId IN (:epgChannelIds) AND endEpochMs > :windowStartMs AND startEpochMs < :windowEndMs
        ORDER BY epgChannelId, startEpochMs ASC
        """,
    )
    suspend fun getProgrammesForChannels(
        epgChannelIds: List<String>,
        windowStartMs: Long,
        windowEndMs: Long,
    ): List<EpgProgrammeEntity>

    @Query(
        """
        SELECT * FROM epg_programmes
        WHERE epgChannelId = :epgChannelId AND endEpochMs > :nowMs AND startEpochMs <= :horizonMs
        ORDER BY startEpochMs ASC
        """,
    )
    suspend fun getProgrammesForChannel(
        epgChannelId: String,
        nowMs: Long,
        horizonMs: Long,
    ): List<EpgProgrammeEntity>
}

@Dao
interface WatchHistoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WatchHistoryEntity)

    @Query(
        """
        SELECT * FROM watch_history
        WHERE mediaType = :mediaType
          AND ((completed = 0 AND progressFraction > 0.01 AND progressFraction < 0.92)
              OR (completed = 1 AND nextEpisodeId != ''))
          AND profileId = :profileId
          AND continueHiddenAtMs < lastWatchedAtMs
        ORDER BY lastWatchedAtMs DESC
        LIMIT :limit
        """,
    )
    suspend fun getRecentInProgress(profileId: Long, mediaType: String, limit: Int = 30): List<WatchHistoryEntity>

    @Query("SELECT * FROM watch_history WHERE profileId = :profileId ORDER BY lastWatchedAtMs DESC LIMIT :limit")
    suspend fun getAllHistory(profileId: Long, limit: Int = 80): List<WatchHistoryEntity>

    @Query("SELECT * FROM watch_history WHERE profileId = :profileId AND mediaType = :mediaType ORDER BY lastWatchedAtMs DESC LIMIT :limit")
    suspend fun getHistoryByMediaType(profileId: Long, mediaType: String, limit: Int = 80): List<WatchHistoryEntity>

    @Query("SELECT * FROM watch_history WHERE profileId = :profileId AND itemKey = :itemKey LIMIT 1")
    suspend fun getForItem(profileId: Long, itemKey: String): WatchHistoryEntity?

    @Query("SELECT * FROM watch_history WHERE profileId = :profileId")
    suspend fun getAllForProfile(profileId: Long): List<WatchHistoryEntity>

    @Query("SELECT * FROM watch_history")
    suspend fun getAllEntries(): List<WatchHistoryEntity>

    @Query("DELETE FROM watch_history WHERE profileId = :profileId")
    suspend fun deleteForProfile(profileId: Long)
}

@Dao
interface SavedItemDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: SavedItemEntity)

    @Query("DELETE FROM saved_items WHERE profileId = :profileId AND itemKey = :itemKey")
    suspend fun delete(profileId: Long, itemKey: String)

    @Query("SELECT EXISTS(SELECT 1 FROM saved_items WHERE profileId = :profileId AND itemKey = :itemKey)")
    suspend fun isSaved(profileId: Long, itemKey: String): Boolean

    @Query("SELECT * FROM saved_items WHERE profileId = :profileId ORDER BY savedAtMs DESC")
    suspend fun getAll(profileId: Long): List<SavedItemEntity>

    @Query("SELECT * FROM saved_items WHERE profileId = :profileId AND mediaType = :mediaType ORDER BY savedAtMs DESC")
    suspend fun getByMediaType(profileId: Long, mediaType: String): List<SavedItemEntity>

    @Query("SELECT COUNT(*) FROM saved_items WHERE profileId = :profileId AND mediaType = :mediaType")
    suspend fun countByMediaType(profileId: Long, mediaType: String): Int

    @Query("SELECT * FROM saved_items")
    suspend fun getAllEntries(): List<SavedItemEntity>

    @Query("DELETE FROM saved_items WHERE profileId = :profileId")
    suspend fun deleteForProfile(profileId: Long)
}

@Dao
interface UserAffinityDao {
    @Query("SELECT * FROM user_affinity WHERE profileId = :profileId")
    suspend fun getAll(profileId: Long): List<UserAffinityEntity>

    @Query("SELECT * FROM user_affinity WHERE profileId = :profileId AND tagKey = :tagKey LIMIT 1")
    suspend fun get(profileId: Long, tagKey: String): UserAffinityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserAffinityEntity)

    @Query("SELECT * FROM user_affinity")
    suspend fun getAllEntries(): List<UserAffinityEntity>

    @Query("DELETE FROM user_affinity WHERE profileId = :profileId")
    suspend fun deleteForProfile(profileId: Long)
}

data class SearchRow(
    val rowid: Long,
    val itemKey: String,
    val mediaType: String,
    val title: String,
    val subtitle: String,
)

@Dao
interface SearchDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBatch(entries: List<SearchIndexFts>)

    @Query("DELETE FROM search_index")
    suspend fun clearAll()

    @Query("SELECT rowid, itemKey, mediaType, title, subtitle FROM search_index")
    suspend fun getRows(): List<SearchRow>

    @Query("DELETE FROM search_index WHERE rowid IN (:rowIds)")
    suspend fun deleteRows(rowIds: List<Long>)

    @Query(
        """
        SELECT itemKey, mediaType, title, subtitle
        FROM search_index
        WHERE search_index MATCH :ftsQuery
        LIMIT :limit
        """,
    )
    suspend fun search(ftsQuery: String, limit: Int = 80): List<SearchIndexFts>
}

@Dao
interface TitleLinkDao {
    /** Notes every watched or saved title the library has right now. */
    @Query(
        """
        INSERT OR REPLACE INTO title_links (titleKey, itemKey, mediaType, name, releaseYear)
        SELECT itemKey, itemKey, mediaType, normalizedTitle, releaseYear FROM vod_items
        WHERE itemKey IN (SELECT itemKey FROM watch_history UNION SELECT itemKey FROM saved_items UNION SELECT itemKey FROM title_votes UNION SELECT itemKey FROM reminders)
        """,
    )
    suspend fun remember()

    /** Nothing is kept about a title once its history, saved entry, reminder and vote are gone. */
    @Query(
        "DELETE FROM title_links WHERE itemKey NOT IN " +
            "(SELECT itemKey FROM watch_history UNION SELECT itemKey FROM saved_items UNION SELECT itemKey FROM title_votes UNION SELECT itemKey FROM reminders)",
    )
    suspend fun prune()

    @Query("UPDATE title_links SET itemKey = :new WHERE itemKey = :old")
    suspend fun move(old: String, new: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(link: TitleLinkEntity)

    @Query("SELECT * FROM title_links")
    suspend fun getAll(): List<TitleLinkEntity>

    /** Watched or saved titles the library does not have under the key they are kept by. */
    @Query("SELECT * FROM title_links WHERE itemKey NOT IN (SELECT itemKey FROM vod_items)")
    suspend fun getLost(): List<TitleLinkEntity>

    /** Titles kept under another key than the catalogue id they had, unless the library has that id again. */
    @Query(
        """
        SELECT * FROM title_links
        WHERE titleKey != itemKey AND titleKey LIKE '%:tmdb:%' AND titleKey NOT IN (SELECT itemKey FROM vod_items)
        ORDER BY titleKey
        """,
    )
    suspend fun getMoved(): List<TitleLinkEntity>

    @Query("SELECT * FROM vod_items WHERE mediaType = :mediaType AND normalizedTitle IN (:names)")
    suspend fun getNamed(mediaType: String, names: List<String>): List<VodItemEntity>
}

@Dao
interface SyncDao : SyncLedger {
    @Query("DELETE FROM watch_history WHERE profileId = :profileId AND itemKey = :itemKey")
    suspend fun dropHistoryFor(profileId: Long, itemKey: String)

    /** Before a move onto a title that has history of its own: the later viewing stays. */
    @Query(
        """
        DELETE FROM watch_history WHERE itemKey = :new AND EXISTS (
            SELECT 1 FROM watch_history o
            WHERE o.itemKey = :old AND o.profileId = watch_history.profileId
              AND o.lastWatchedAtMs > watch_history.lastWatchedAtMs
        )
        """,
    )
    suspend fun dropOlderHistory(old: String, new: String)

    @Query("UPDATE OR IGNORE watch_history SET itemKey = :new WHERE itemKey = :old")
    suspend fun moveHistory(old: String, new: String)

    @Query("DELETE FROM watch_history WHERE itemKey = :old")
    suspend fun dropHistory(old: String)

    @Query("UPDATE OR IGNORE saved_items SET itemKey = :new WHERE itemKey = :old")
    suspend fun moveSaved(old: String, new: String)

    @Query("DELETE FROM saved_items WHERE itemKey = :old")
    suspend fun dropSaved(old: String)

    @Query("UPDATE OR IGNORE reminders SET itemKey = :new WHERE itemKey = :old")
    suspend fun moveReminders(old: String, new: String)

    @Query("DELETE FROM reminders WHERE itemKey = :old")
    suspend fun dropReminders(old: String)

    /** As with history: of two votes on what is now one title, the later stays. */
    @Query(
        """
        DELETE FROM title_votes WHERE itemKey = :new AND EXISTS (
            SELECT 1 FROM title_votes o
            WHERE o.itemKey = :old AND o.profileId = title_votes.profileId AND o.votedAtMs > title_votes.votedAtMs
        )
        """,
    )
    suspend fun dropOlderVotes(old: String, new: String)

    @Query("UPDATE OR IGNORE title_votes SET itemKey = :new WHERE itemKey = :old")
    suspend fun moveVotes(old: String, new: String)

    @Query("DELETE FROM title_votes WHERE itemKey = :old")
    suspend fun dropVotes(old: String)

    @Query("UPDATE OR IGNORE channel_prefs SET channelKey = :new WHERE channelKey = :old")
    suspend fun moveChannelPrefs(old: String, new: String)

    @Query("DELETE FROM channel_prefs WHERE channelKey = :old")
    suspend fun dropChannelPrefs(old: String)

    @Query("UPDATE OR IGNORE kids_live_allow SET targetKey = :new WHERE targetKey = :old AND kind = 'CHANNEL'")
    suspend fun moveKidsChannel(old: String, new: String)

    @Query("DELETE FROM kids_live_allow WHERE targetKey = :old AND kind = 'CHANNEL'")
    suspend fun dropKidsChannel(old: String)

    @Query("SELECT * FROM sync_state")
    override suspend fun states(): List<SyncStateEntity>

    @Query("SELECT * FROM sync_state WHERE dirty = 1")
    override suspend fun dirty(): List<SyncStateEntity>

    @Query("SELECT * FROM sync_state WHERE pending IS NOT NULL")
    override suspend fun pending(): List<SyncStateEntity>

    @Query("SELECT * FROM sync_state WHERE collection = :collection AND plainKey = :plainKey")
    override suspend fun state(collection: String, plainKey: String): SyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    override suspend fun put(state: SyncStateEntity)

    @Query("DELETE FROM sync_state WHERE collection = :collection AND plainKey = :plainKey")
    override suspend fun remove(collection: String, plainKey: String)

    @Query("DELETE FROM sync_state")
    override suspend fun clearStates()

    @Query("SELECT value FROM sync_meta WHERE name = :name")
    override suspend fun meta(name: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    override suspend fun putMeta(meta: SyncMetaEntity)

    @Query("DELETE FROM sync_meta")
    override suspend fun clearMeta()

    @Query("SELECT * FROM sync_alias")
    suspend fun aliases(): List<SyncAliasEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAlias(alias: SyncAliasEntity)

    @Query("DELETE FROM sync_alias")
    override suspend fun clearAliases()

    @Query("UPDATE playlists SET syncId = lower(hex(randomblob(16))) WHERE syncId = ''")
    suspend fun assignPlaylistIds()

    /** The first profile exists on every TV, so it shares one identity. */
    @Query("UPDATE profiles SET syncId = CASE WHEN id = 1 THEN 'default' ELSE lower(hex(randomblob(16))) END WHERE syncId = ''")
    suspend fun assignProfileIds()
}
