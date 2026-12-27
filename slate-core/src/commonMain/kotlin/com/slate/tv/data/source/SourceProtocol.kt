package com.slate.tv.data.source

import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.domain.RawProviderVodEntry

/** Values of [PlaylistConfigEntity.protocol]. */
object SourceProtocol {
    const val XTREAM = "XTREAM"
    const val M3U = "M3U"
    const val STALKER = "STALKER"
    const val PLEX = "PLEX"
    const val JELLYFIN = "JELLYFIN"
    const val SMB = "SMB"
    const val EMBY = "EMBY"

    /** The viewer's own media, served through a [MediaSourceAdapter]; in the order setup lists them. */
    val PERSONAL = listOf(PLEX, JELLYFIN, EMBY, SMB)

    fun label(protocol: String): String = when (protocol) {
        PLEX -> "Plex"
        JELLYFIN -> "Jellyfin"
        EMBY -> "Emby"
        SMB -> "Shared Folder (SMB)"
        else -> protocol
    }

    /** Personal copies of a title win over IPTV copies. */
    fun defaultPriority(protocol: String): Int = when (protocol) {
        SMB -> 30
        PLEX, JELLYFIN, EMBY -> 20
        else -> 0
    }
}

/** A priority set on the source itself, else the one its kind has. */
val PlaylistConfigEntity.effectivePriority: Int
    get() = if (priority != 0) priority else SourceProtocol.defaultPriority(protocol)

/**
 * What a source holds, before catalogue matching. Entry ids must be stable between syncs, and a playable
 * entry's stream URL is a [MediaSourceUri].
 */
data class SourceCatalog(
    val movieCategories: List<VodCategoryEntity> = emptyList(),
    val movies: List<RawProviderVodEntry> = emptyList(),
    val seriesCategories: List<VodCategoryEntity> = emptyList(),
    val series: List<RawProviderVodEntry> = emptyList(),
    val liveCategories: List<LiveCategoryEntity> = emptyList(),
    val channels: List<LiveChannelEntity> = emptyList(),
)
