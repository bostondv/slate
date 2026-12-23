package com.slate.tv.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "playlists")
data class PlaylistConfigEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val protocol: String, // "XTREAM" or "M3U"
    val host: String,
    val username: String,
    val password: String,
    val m3uUrl: String = "",
    val xmltvUrl: String = "",
    val preferredLanguage: String = "EN",
    val isActive: Boolean = true,
    val lastSyncEpochMs: Long = 0,
    val vodCount: Int = 0,
    val seriesCount: Int = 0,
    val liveCount: Int = 0,
    /** Higher wins when the same title or channel exists in more than one playlist. */
    @ColumnInfo(defaultValue = "0") val priority: Int = 0,
)

/**
 * Local mirror of the daily pre-baked public TMDB catalog snapshot (~40k worthwhile movies/series).
 * Zero user data; downloaded as a static gzipped JSON artifact.
 */
@Entity(
    tableName = "tmdb_catalog",
    primaryKeys = ["tmdbId", "mediaType"],
    indices = [
        Index(value = ["mediaType", "normalizedTitle", "releaseYear"]),
        Index(value = ["mediaType", "normalizedTitle"]),
        Index(value = ["mediaType", "latestReleaseDate"]),
        Index(value = ["mediaType", "popularity"]),
    ],
)
data class TmdbCatalogEntity(
    val tmdbId: Int,
    val mediaType: String, // "MOVIE" or "SERIES"
    val canonicalTitle: String,
    val normalizedTitle: String,
    val releaseDate: String,       // YYYY-MM-DD
    val latestReleaseDate: String, // YYYY-MM-DD (last_air_date for series, release_date for movies)
    val releaseYear: Int,
    val runtime: Int,              // minutes (0 if unknown)
    val popularity: Float,
    val voteAverage: Float,
    val voteCount: Int,
    val genreIdsCsv: String,       // e.g. "878,12"
    val providerMask: Long,        // 32-bit ProviderBits
    val microGenreMask: Long,      // 64-bit MicroGenreBits
    val certification: String,     // e.g. "PG-13", "TV-MA"
    val posterPath: String,        // TMDB relative path e.g. "/abc.jpg"
    val backdropPath: String,      // TMDB relative path e.g. "/xyz.jpg"
    val recommendedIdsCsv: String, // e.g. "123,456,789"
    val overview: String = "",     // optional short overview / lazy-cached full overview
    val castCsv: String = "",      // lazy-cached top cast names
    val detailFetchedAtMs: Long = 0,
)

/**
 * Unified, deduplicated playable VOD item (1 row per matched TMDB movie/series, or per unmatched item).
 * Multiple provider copies collapse into VodSourceEntity rows linked by `itemKey`.
 */
@Entity(
    tableName = "vod_items",
    indices = [
        Index(value = ["playlistId", "mediaType"]),
        Index(value = ["mediaType", "tmdbId"]),
        Index(value = ["mediaType", "matchConfidence", "qualityScore"]),
        Index(value = ["mediaType", "categoryId"]),
    ],
)
data class VodItemEntity(
    @PrimaryKey val itemKey: String, // "MOVIE:tmdb:693134" or "MOVIE:raw:12345"
    val playlistId: Long,
    val mediaType: String,           // "MOVIE" or "SERIES"
    val tmdbId: Int?,                // null if unmatched
    val matchConfidence: Int,        // 2 = HIGH, 1 = MEDIUM, 0 = UNMATCHED
    val title: String,
    val normalizedTitle: String,
    val releaseYear: Int,
    val releaseDate: String,
    val latestReleaseDate: String,
    val categoryId: String,
    val categoryName: String,
    val posterUrl: String,           // TMDB w342 if matched, else provider stream_icon
    val backdropUrl: String,         // TMDB w1280 if matched, else ""
    val voteAverage: Float,
    val voteCount: Int,
    val popularity: Float,
    val runtime: Int,
    val genreIdsCsv: String,
    val providerMask: Long,
    val microGenreMask: Long,
    val recommendedIdsCsv: String,
    val bestSourceId: String,
    val bestQualityLabel: String,    // e.g. "4K HDR", "1080p"
    val sourceCount: Int,
    val allSourcesAreCam: Boolean,
    val qualityScore: Float,         // precomputed ranking score for fast SQLite ORDER BY
    val addedEpochSec: Long,
    /** US MPAA / TV rating from the TMDB snapshot ("PG-13", "TV-Y"); "" when unknown. */
    @ColumnInfo(defaultValue = "''") val certification: String = "",
)

@Entity(
    tableName = "vod_sources",
    indices = [Index(value = ["itemKey", "sourceRank"])],
)
data class VodSourceEntity(
    @PrimaryKey val sourceId: String, // "${playlistId}:${mediaType}:${streamId}"
    val itemKey: String,
    val playlistId: Long,
    val streamId: String,
    val containerExtension: String,   // "mp4", "mkv", "" for series
    val rawTitle: String,
    val streamUrl: String,            // direct stream URL for movies; seriesId placeholder for series
    val languageTag: String,          // "EN", "MULTI", "ES", etc.
    val qualityLabel: String,         // "4K HDR", "4K", "1080p", "720p", "SD", "CAM"
    val isCam: Boolean,
    val sourceRank: Int,              // lower is better (0 = auto-selected primary)
    val lastErrorCode: Int = 0,
    val lastVerifiedWidth: Int = 0,
    val lastVerifiedHeight: Int = 0,
)

@Entity(
    tableName = "live_categories",
    primaryKeys = ["playlistId", "categoryId"],
)
data class LiveCategoryEntity(
    val playlistId: Long,
    val categoryId: String,
    val name: String,
    val sortOrder: Int,
)

@Entity(
    tableName = "vod_categories",
    primaryKeys = ["playlistId", "mediaType", "categoryId"],
)
data class VodCategoryEntity(
    val playlistId: Long,
    val mediaType: String, // "MOVIE" or "SERIES"
    val categoryId: String,
    val name: String,
    val sortOrder: Int,
)

@Entity(
    tableName = "live_channels",
    indices = [
        Index(value = ["playlistId", "categoryId"]),
        Index(value = ["epgChannelId"]),
        Index(value = ["isFavorite"]),
    ],
)
data class LiveChannelEntity(
    @PrimaryKey val channelKey: String, // "${playlistId}:live:${streamId}"
    val playlistId: Long,
    val streamId: String,
    val channelNum: Int,
    val name: String,
    val categoryId: String,
    val categoryName: String,
    val logoUrl: String,
    val epgChannelId: String,
    val streamUrl: String,
    val isFavorite: Boolean = false,
    val lastWatchedAtMs: Long = 0,
    val watchCount: Int = 0,
    val observedQuality: String = "", // passively populated on playback, e.g. "1080p60"
    val isDead: Boolean = false,
    /** Xtream tv_archive: provider keeps a catch-up window for this channel. */
    @ColumnInfo(defaultValue = "0") val tvArchive: Boolean = false,
    @ColumnInfo(defaultValue = "0") val tvArchiveDays: Int = 0,
)

@Entity(
    tableName = "epg_programmes",
    indices = [
        Index(value = ["epgChannelId", "startEpochMs", "endEpochMs"]),
        Index(value = ["endEpochMs"]),
    ],
)
data class EpgProgrammeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epgChannelId: String,
    val title: String,
    val description: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val iconUrl: String = "",
    val matchedTmdbId: Int? = null,
    val matchedBackdropUrl: String = "",
)

@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val isKids: Boolean = false,
    /** SHA-256 of the 4-digit PIN, or "" when the profile is unlocked. */
    val pinHash: String = "",
    val accentHex: Long = 0xFF3B82F6L,
    val createdAtMs: Long = 0,
) {
    companion object {
        /** Seeded by the v1→v2 migration and on fresh installs; owns all pre-profile data. */
        const val DEFAULT_ID = 1L
    }
}

/**
 * Per-profile overlay for live channels. Channel rows are replaced on every sync,
 * so favorites and recency live here keyed by the stable channelKey.
 */
@Entity(tableName = "channel_prefs", primaryKeys = ["profileId", "channelKey"])
data class ChannelPrefsEntity(
    val profileId: Long,
    val channelKey: String,
    val isFavorite: Boolean = false,
    val lastWatchedAtMs: Long = 0,
    val watchCount: Int = 0,
)

@Entity(tableName = "watch_history", primaryKeys = ["profileId", "itemKey"])
data class WatchHistoryEntity(
    @ColumnInfo(defaultValue = "1") val profileId: Long = ProfileEntity.DEFAULT_ID,
    val itemKey: String,
    val mediaType: String, // "MOVIE" or "SERIES"
    val title: String,
    val posterUrl: String,
    val backdropUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val progressFraction: Float,
    val completed: Boolean,
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    val episodeId: String = "",
    val episodeTitle: String = "",
    val lastWatchedAtMs: Long,
)

@Entity(tableName = "saved_items", primaryKeys = ["profileId", "itemKey"])
data class SavedItemEntity(
    @ColumnInfo(defaultValue = "1") val profileId: Long = ProfileEntity.DEFAULT_ID,
    val itemKey: String,
    val mediaType: String, // "MOVIE" or "SERIES"
    val savedAtMs: Long,
)

@Entity(tableName = "user_affinity", primaryKeys = ["profileId", "tagKey"])
data class UserAffinityEntity(
    @ColumnInfo(defaultValue = "1") val profileId: Long = ProfileEntity.DEFAULT_ID,
    val tagKey: String, // e.g. "genre:878", "provider:netflix", "live_group:sports"
    val score: Float,
    val updatedAtMs: Long,
)

@Entity(tableName = "search_index")
@Fts4
data class SearchIndexFts(
    val itemKey: String,
    val mediaType: String, // "MOVIE", "SERIES", "LIVE_TV"
    val title: String,
    val subtitle: String,
)

/** One parent allow for a Kids profile: a channel, or a whole playlist category. */
@Entity(tableName = "kids_live_allow", primaryKeys = ["profileId", "kind", "targetKey"])
data class KidsLiveAllowEntity(
    val profileId: Long,
    val kind: String,
    val targetKey: String,
) {
    companion object {
        const val CHANNEL = "CHANNEL"
        const val CATEGORY = "CATEGORY"
    }
}
