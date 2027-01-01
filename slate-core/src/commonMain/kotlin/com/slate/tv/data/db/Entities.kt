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
    val protocol: String, // "XTREAM", "M3U", "STALKER", "PLEX", "JELLYFIN", "EMBY" or "SMB"; see SourceProtocol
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
    /** Identity of this playlist on every TV of a household; assigned lazily, never shown. */
    @ColumnInfo(defaultValue = "''") val syncId: String = "",
    /**
     * JSON for personal sources: server token and machineId, selected library ids, or the SMB share and
     * subfolder. "" for IPTV.
     */
    @ColumnInfo(defaultValue = "''") val extraConfigJson: String = "",
)

/**
 * Local mirror of the daily pre-baked catalogue snapshot, from TMDB or TheTVDB (see CatalogSource).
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
    val posterPath: String,        // TMDB relative path e.g. "/abc.jpg", or a whole TheTVDB address
    val backdropPath: String,      // as posterPath
    val recommendedIdsCsv: String, // e.g. "123,456,789"
    val overview: String = "",     // optional short overview / lazy-cached full overview
    val castCsv: String = "",      // lazy-cached top cast names
    val detailFetchedAtMs: Long = 0,
    /** From TheTVDB's catalogue, for Skip intro. Empty with TMDB, which is asked for it when needed. */
    @ColumnInfo(defaultValue = "''") val imdbId: String = "",
    /** Comma-separated content tags from TheTVDB's catalogue (empty for TMDB). */
    @ColumnInfo(defaultValue = "''") val tagsCsv: String = "",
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
    /** Comma-separated content tags from TheTVDB's catalogue (empty for TMDB). */
    @ColumnInfo(defaultValue = "''") val tagsCsv: String = "",
)

@Entity(
    tableName = "vod_sources",
    indices = [
        Index(value = ["itemKey", "sourceRank"]),
        Index(value = ["playlistId", "categoryId"]),
    ],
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
    /** Provider category this copy is listed in, so merged titles appear in each playlist's folder. */
    @ColumnInfo(defaultValue = "''") val categoryId: String = "",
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
) {
    /** Unique across playlists: use for lazy-list keys and as the `categoryId` passed to the repository. */
    val key: String get() = CategoryKey.of(playlistId, categoryId)
}

/**
 * Providers number categories independently, so a bare category id is ambiguous with two playlists.
 * A key is `<playlistId>US<categoryId>`; a value without the separator is a bare id from any playlist.
 */
object CategoryKey {
    private const val SEPARATOR = '\u001f'
    fun of(playlistId: Long, categoryId: String) = "$playlistId$SEPARATOR$categoryId"

    /** (playlistId or 0 for any, categoryId) */
    fun parse(value: String): Pair<Long, String> {
        val cut = value.indexOf(SEPARATOR)
        if (cut < 0) return 0L to value
        return (value.substring(0, cut).toLongOrNull() ?: 0L) to value.substring(cut + 1)
    }
}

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
) {
    val key: String get() = CategoryKey.of(playlistId, categoryId)
}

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
    @ColumnInfo(defaultValue = "''") val syncId: String = "",
    /** A kids profile's chosen character, or "" for the one its colour has always given it. */
    @ColumnInfo(defaultValue = "''") val character: String = "",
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
    /** Place among the profile's favorites, from 1. 0 is not placed, and comes after those that are. */
    @ColumnInfo(defaultValue = "0") val favoriteOrder: Int = 0,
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
    /** Set when a finished episode has a successor: the series stays in Continue Watching. */
    @ColumnInfo(defaultValue = "''") val nextEpisodeId: String = "",
    @ColumnInfo(defaultValue = "0") val nextSeasonNumber: Int = 0,
    @ColumnInfo(defaultValue = "0") val nextEpisodeNumber: Int = 0,
    @ColumnInfo(defaultValue = "''") val nextEpisodeTitle: String = "",
    /** When it was taken off Continue Watching. Watching it again, later than this, puts it back. */
    @ColumnInfo(defaultValue = "0") val continueHiddenAtMs: Long = 0,
)

@Entity(tableName = "saved_items", primaryKeys = ["profileId", "itemKey"])
data class SavedItemEntity(
    @ColumnInfo(defaultValue = "1") val profileId: Long = ProfileEntity.DEFAULT_ID,
    val itemKey: String,
    val mediaType: String, // "MOVIE" or "SERIES"
    val savedAtMs: Long,
)

/**
 * A title this profile asked to be reminded of. Separate from saving, and kept past its release date until it is
 * watched or the reminder is turned off. It carries enough to draw its card if every list drops the title.
 */
@Entity(tableName = "reminders", primaryKeys = ["profileId", "itemKey"])
data class ReminderEntity(
    @ColumnInfo(defaultValue = "1") val profileId: Long = ProfileEntity.DEFAULT_ID,
    val itemKey: String,
    val mediaType: String, // "MOVIE" or "SERIES"
    val title: String,
    val posterUrl: String,
    val releaseDate: String, // "YYYY-MM-DD"
    val releaseYear: Int,
    /** The new season waited for, on a show the library has; 0 for a title that isn't out yet. */
    val season: Int,
    val remindedAtMs: Long,
    /** The episode of [season] waited for; 1 or 0 for the whole new season. */
    @ColumnInfo(defaultValue = "0") val episode: Int = 0,
)

/**
 * What a watched or saved title is, in words. Catalogues number titles differently, so this is what finds it again
 * after the catalogue source, its ids or the playlist change.
 */
@Entity(tableName = "title_links", indices = [Index(value = ["itemKey"])])
data class TitleLinkEntity(
    @PrimaryKey val titleKey: String, // the key it was watched or saved under
    val itemKey: String,              // the library title it is now
    val mediaType: String,
    val name: String,                 // normalized title
    val releaseYear: Int,             // 0 when unknown
)

@Entity(tableName = "user_affinity", primaryKeys = ["profileId", "tagKey"])
data class UserAffinityEntity(
    @ColumnInfo(defaultValue = "1") val profileId: Long = ProfileEntity.DEFAULT_ID,
    val tagKey: String, // e.g. "genre:878", "provider:netflix", "live_group:sports"
    val score: Float,
    val updatedAtMs: Long,
)

@Entity(tableName = "search_index")
@Fts4(contentEntity = Any::class)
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

/** What this TV last knew about one synced record. See data/sync. */
@Entity(tableName = "sync_state", primaryKeys = ["collection", "plainKey"])
data class SyncStateEntity(
    val collection: String,
    val plainKey: String,
    /** Primary key of the local row behind the record, "" when there is none yet. */
    val localKey: String,
    val updatedAt: Long,
    val contentHash: String,
    val deleted: Boolean,
    val dirty: Boolean,
    val everSynced: Boolean,
    /** A record from another TV that nothing here matches yet (JSON), retried on each sync. */
    val pending: String? = null,
)

@Entity(tableName = "sync_meta")
data class SyncMetaEntity(
    @PrimaryKey val name: String,
    val value: String,
)

/** Other sync ids under which a local playlist or profile is known (merged duplicates). */
@Entity(tableName = "sync_alias", primaryKeys = ["kind", "syncId"])
data class SyncAliasEntity(
    val kind: String,
    val syncId: String,
    val localId: Long,
)
