package com.slate.tv.data.source

import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.remote.XtreamSeriesInfo
import com.slate.tv.domain.RawProviderVodEntry
import java.io.InputStream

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

/** One input of a source's tab on the phone setup page. */
data class SetupField(
    val name: String,
    val label: String,
    val type: String = "text",
    val required: Boolean = true,
    val placeholder: String = "",
)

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

/** Where the server says a title was left, so watching elsewhere carries over. */
data class SourceWatchState(val positionMs: Long, val watched: Boolean, val updatedAtMs: Long)

/** A subtitle file the server keeps beside a title. */
data class SourceSubtitle(val url: String, val mimeType: String, val language: String, val label: String)

/** A sign-in finished on another device: [code] is shown on the phone and [fields] go on to `connect`. */
data class SetupPairing(val code: String, val instructions: String, val fields: Map<String, String>)

/** A personal media source. IPTV protocols keep their own clients. */
interface MediaSourceAdapter {
    /** One of [SourceProtocol.PERSONAL]. */
    val protocol: String

    /** The inputs its setup tab asks for. */
    val setupFields: List<SetupField>

    /** Whether [fields] describe the source already stored as [existing] (same [protocol]). */
    fun isSameSource(existing: PlaylistConfigEntity, fields: Map<String, String>): Boolean

    /** Whether setup offers to try [fields] before saving them. */
    val canTestConnection: Boolean get() = false

    /** Says what worked; throws with the reason when [fields] can't reach the source. */
    suspend fun testConnection(fields: Map<String, String>): String =
        throw UnsupportedOperationException("This source has no connection test")

    /** The picture behind an artwork [MediaSourceUri.ref] that has no web address. */
    suspend fun openImage(source: PlaylistConfigEntity, ref: String): InputStream? = null

    /** For a sign-in approved elsewhere, what to tell the person before [connect] waits for it. */
    suspend fun beginPairing(fields: Map<String, String>): SetupPairing? = null

    /** Signs in with [fields] and returns the source to store; id, name, language and priority are filled in by the caller. */
    suspend fun connect(fields: Map<String, String>): PlaylistConfigEntity

    /** Everything the source holds. Throws rather than return a partial list, which would drop titles. */
    suspend fun syncCatalog(source: PlaylistConfigEntity): SourceCatalog

    /** The playable address for the [MediaSourceUri.ref] of one of this source's entries. */
    suspend fun resolvePlayback(source: PlaylistConfigEntity, ref: String): String

    suspend fun subtitles(source: PlaylistConfigEntity, ref: String): List<SourceSubtitle> = emptyList()

    /** Frees whatever the server holds open for [playbackUrl], an address [resolvePlayback] returned. */
    suspend fun release(playbackUrl: String) {}

    suspend fun reportProgress(source: PlaylistConfigEntity, streamId: String, positionMs: Long, durationMs: Long) {}

    /** The episodes of the series entry [streamId], each with a [MediaSourceUri]; asked for when a title opens. */
    suspend fun seriesInfo(source: PlaylistConfigEntity, streamId: String): XtreamSeriesInfo? = null

    /** [streamId] is an entry's or an episode's id. */
    suspend fun watchState(source: PlaylistConfigEntity, streamId: String): SourceWatchState? = null

    suspend fun setWatched(source: PlaylistConfigEntity, streamId: String, watched: Boolean) {}
}

/** The adapters this build has; a source's setup tab shows only when its adapter is here. */
class MediaSourceRegistry(adapters: List<MediaSourceAdapter> = emptyList()) {
    private val byProtocol = adapters.associateBy { it.protocol }

    val adapters: List<MediaSourceAdapter> = SourceProtocol.PERSONAL.mapNotNull { byProtocol[it] }

    operator fun get(protocol: String): MediaSourceAdapter? = byProtocol[protocol]
}

/** `slate-source://<sourceId>/<ref>`: a stream only its adapter can turn into an address, just before playback. */
data class MediaSourceUri(val sourceId: Long, val ref: String) {
    override fun toString(): String = "$SCHEME$sourceId/$ref"

    companion object {
        private const val SCHEME = "slate-source://"

        fun parse(url: String): MediaSourceUri? {
            if (!url.startsWith(SCHEME)) return null
            val rest = url.removePrefix(SCHEME)
            val id = rest.substringBefore('/').toLongOrNull() ?: return null
            return MediaSourceUri(id, rest.substringAfter('/', ""))
        }
    }
}
