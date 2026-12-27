package com.slate.tv.data.source

import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.remote.JellyfinClient
import com.slate.tv.data.remote.JellyfinClient.Companion.TICKS_PER_MS
import com.slate.tv.data.remote.JellyfinSession
import com.slate.tv.data.remote.ProviderHttpException
import com.slate.tv.data.remote.XtreamEpisodeItem
import com.slate.tv.data.remote.XtreamSeriesInfo
import com.slate.tv.domain.ExternalIds
import com.slate.tv.domain.RawProviderVodEntry
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import com.slate.tv.core.JSONArray
import com.slate.tv.core.JSONObject

/**
 * Movies, series and Live TV of a Jellyfin server, signed in by username and password or by Quick Connect.
 * Entry, episode and channel ids are `jellyfin-<itemId>`, so another provider's id is never reported.
 * [EmbySourceAdapter] is the same source for Emby, with ids and names of its own.
 */
open class JellyfinSourceAdapter(
    private val client: JellyfinClient = JellyfinClient(),
    private val quickConnectPollMs: Long = 2_000L,
    private val quickConnectTimeoutMs: Long = 10 * 60_000L,
) : MediaSourceAdapter {

    override val protocol = SourceProtocol.JELLYFIN

    override val setupFields = listOf(
        SetupField(FIELD_URL, "Jellyfin Server Address", placeholder = "http://192.168.1.50:8096"),
        SetupField(FIELD_USERNAME, "Username, or leave empty for Quick Connect", required = false),
        SetupField(FIELD_PASSWORD, "Password", type = "password", required = false),
    )

    private val label get() = SourceProtocol.label(protocol)

    private val idPrefix get() = "${protocol.lowercase()}-"

    /** Titles already marked played, so later saves past the end don't count another play. */
    private val played: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** When each title being watched was last reported; a gap means the server has ended its session. */
    private val reportedAt = ConcurrentHashMap<String, Long>()

    private class LiveStream(val source: PlaylistConfigEntity, val id: String)

    /** Tuners this TV holds open, by the address handed to whoever is streaming. */
    private val liveStreams = ConcurrentHashMap<String, LiveStream>()

    override fun isSameSource(existing: PlaylistConfigEntity, fields: Map<String, String>): Boolean {
        val url = runCatching { JellyfinClient.normalizeUrl(fields[FIELD_URL].orEmpty()) }.getOrNull()
        val username = fields[FIELD_USERNAME].orEmpty().trim()
        return url == existing.host && (username.isEmpty() || username.equals(existing.username, ignoreCase = true))
    }

    override suspend fun beginPairing(fields: Map<String, String>): SetupPairing? {
        if (fields[FIELD_USERNAME].orEmpty().isNotBlank()) return null
        val url = JellyfinClient.normalizeUrl(fields[FIELD_URL].orEmpty())
        val quickConnect = try {
            client.initiateQuickConnect(url)
        } catch (e: ProviderHttpException) {
            throw IOException("Quick Connect is turned off on this server. Enter a username instead.", e)
        }
        return SetupPairing(
            code = quickConnect.code,
            instructions = "In Jellyfin, open your user menu, choose Quick Connect and enter this code. " +
                "Your TV connects on its own.",
            fields = fields + (FIELD_SECRET to quickConnect.secret),
        )
    }

    protected open val missingUsername = "Enter a username or use Quick Connect"

    override suspend fun connect(fields: Map<String, String>): PlaylistConfigEntity {
        val url = JellyfinClient.normalizeUrl(fields[FIELD_URL].orEmpty())
        require(url.isNotEmpty()) { "Enter the server address" }
        val username = fields[FIELD_USERNAME].orEmpty().trim()
        val secret = fields[FIELD_SECRET].orEmpty()
        val session = when {
            secret.isNotEmpty() -> awaitQuickConnect(url, secret)
            username.isNotEmpty() -> client.authenticate(url, username, fields[FIELD_PASSWORD].orEmpty())
            else -> throw IllegalArgumentException(missingUsername)
        }
        return PlaylistConfigEntity(
            name = SourceProtocol.label(protocol),
            protocol = protocol,
            host = url,
            username = session.userName,
            password = "",
            extraConfigJson = JSONObject()
                .put(EXTRA_TOKEN, session.token)
                .put(EXTRA_USER_ID, session.userId)
                .put("serverId", session.serverId)
                .toString(),
        )
    }

    private suspend fun awaitQuickConnect(url: String, secret: String): JellyfinSession {
        var waited = 0L
        while (!client.quickConnectApproved(url, secret)) {
            if (waited >= quickConnectTimeoutMs) throw IOException("The Quick Connect code expired")
            delay(quickConnectPollMs)
            waited += quickConnectPollMs
        }
        return client.authenticateWithQuickConnect(url, secret)
    }

    override suspend fun syncCatalog(source: PlaylistConfigEntity): SourceCatalog {
        val (token, userId) = credentials(source)
        val movieCategories = ArrayList<VodCategoryEntity>()
        val movies = ArrayList<RawProviderVodEntry>()
        val seriesCategories = ArrayList<VodCategoryEntity>()
        val series = ArrayList<RawProviderVodEntry>()
        val seen = HashSet<String>()
        for (view in client.views(source.host, token, userId)) {
            if (view.optString("CollectionType") !in VIDEO_LIBRARIES) continue
            val viewId = view.getString("Id")
            val categoryId = idPrefix + viewId
            val name = view.optString("Name")
            for (item in client.libraryItems(source.host, token, userId, viewId)) {
                val isMovie = when (item.optString("Type")) {
                    "Movie" -> true
                    "Series" -> false
                    else -> continue
                }
                val media = if (isMovie) item.media() ?: continue else null
                val itemId = item.getString("Id")
                if (!seen.add(itemId)) continue
                val id = idPrefix + itemId
                val year = item.optInt("ProductionYear").takeIf { it > 0 }
                val title = item.optString("Name")
                val mediaType = if (isMovie) "MOVIE" else "SERIES"
                val categories = if (isMovie) movieCategories else seriesCategories
                if (categories.none { it.categoryId == categoryId }) {
                    categories.add(VodCategoryEntity(source.id, mediaType, categoryId, name, categories.size))
                }
                val entry = RawProviderVodEntry(
                    streamId = id,
                    mediaType = mediaType,
                    rawTitle = listOfNotNull(
                        title,
                        year?.takeUnless { "($it)" in title }?.let { "($it)" },
                        media?.qualityTag(),
                    ).joinToString(" "),
                    containerExtension = media?.container().orEmpty(),
                    streamUrl = MediaSourceUri(
                        source.id,
                        media?.let { "videos/$itemId/${it.optString("Id")}" } ?: "series/$itemId",
                    ).toString(),
                    streamIcon = primaryImage(source.host, item),
                    backdropUrl = item.optJSONArray("BackdropImageTags")?.optString(0).orEmpty()
                        .takeIf { it.isNotEmpty() }
                        ?.let { client.imageUrl(source.host, itemId, "Backdrop", it) }.orEmpty(),
                    categoryId = categoryId,
                    categoryName = name,
                    externalIds = item.externalIds(),
                    addedEpochSec = epochMs(item.optString("DateCreated")) / 1000,
                    providerRating = item.optDouble("CommunityRating", 0.0).toFloat(),
                    providerYear = year,
                )
                (if (isMovie) movies else series).add(entry)
            }
        }
        val liveCategoryId = "${idPrefix}live"
        val liveCategoryName = "$label Live TV"
        val channels = client.liveChannels(source.host, token, userId).mapIndexed { index, channel ->
            val itemId = channel.getString("Id")
            val id = idPrefix + itemId
            LiveChannelEntity(
                channelKey = "${source.id}:live:$id",
                playlistId = source.id,
                streamId = id,
                channelNum = channel.optString("ChannelNumber").toDoubleOrNull()?.toInt() ?: (index + 1),
                name = channel.optString("Name"),
                categoryId = liveCategoryId,
                categoryName = liveCategoryName,
                logoUrl = primaryImage(source.host, channel),
                epgChannelId = "",
                streamUrl = MediaSourceUri(source.id, "live/$itemId").toString(),
            )
        }
        val liveCategories = if (channels.isEmpty()) {
            emptyList()
        } else {
            listOf(LiveCategoryEntity(source.id, liveCategoryId, liveCategoryName, 0))
        }
        return SourceCatalog(movieCategories, movies, seriesCategories, series, liveCategories, channels)
    }

    override suspend fun seriesInfo(source: PlaylistConfigEntity, streamId: String): XtreamSeriesInfo? {
        val seriesId = itemId(streamId) ?: return null
        val (token, userId) = credentials(source)
        val episodes = client.episodes(source.host, token, userId, seriesId).mapNotNull { item ->
            val media = item.media() ?: return@mapNotNull null
            val id = item.getString("Id")
            val minutes = item.optLong("RunTimeTicks") / TICKS_PER_MS / 60_000
            XtreamEpisodeItem(
                episodeId = idPrefix + id,
                seasonNumber = item.optInt("ParentIndexNumber"),
                episodeNumber = item.optInt("IndexNumber"),
                title = item.optString("Name"),
                overview = item.optString("Overview"),
                durationLabel = if (minutes > 0) "${minutes}m" else "",
                stillUrl = primaryImage(source.host, item),
                containerExtension = media.container(),
                streamUrl = MediaSourceUri(source.id, "videos/$id/${media.optString("Id")}").toString(),
            )
        }
        return XtreamSeriesInfo(
            tmdbId = null,
            overview = "",
            castCsv = "",
            backdropUrl = "",
            seasons = episodes.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber })).groupBy { it.seasonNumber },
        )
    }

    override suspend fun resolvePlayback(source: PlaylistConfigEntity, ref: String): String {
        val token = credentials(source).first
        val parts = ref.split('/')
        return when {
            parts[0] == "videos" && parts.size == 3 -> client.streamUrl(source.host, token, parts[1], parts[2])
            parts[0] == "live" && parts.size == 2 -> openLive(source, parts[1])
            else -> throw IOException("Nothing to play for this $label title")
        }
    }

    private suspend fun openLive(source: PlaylistConfigEntity, channelId: String): String {
        val (token, userId) = credentials(source)
        val media = client.openLiveStream(source.host, token, userId, channelId)
            .optJSONArray("MediaSources")?.optJSONObject(0)
            ?: throw IOException("$label has no stream for this channel")
        val liveStreamId = media.optString("LiveStreamId")
        val transcoding = media.optString("TranscodingUrl")
        val address = if (!media.optBoolean("SupportsDirectStream", true) && transcoding.startsWith("/")) {
            source.host.trimEnd('/') + transcoding
        } else {
            client.streamUrl(source.host, token, channelId, media.optString("Id"), liveStreamId)
        }
        if (liveStreamId.isNotEmpty()) liveStreams[address] = LiveStream(source, liveStreamId)
        return address
    }

    override suspend fun release(playbackUrl: String) {
        val stream = liveStreams.remove(playbackUrl) ?: return
        client.closeLiveStream(stream.source.host, credentials(stream.source).first, stream.id)
    }

    override suspend fun subtitles(source: PlaylistConfigEntity, ref: String): List<SourceSubtitle> {
        val parts = ref.split('/')
        if (parts[0] != "videos" || parts.size != 3) return emptyList()
        val (_, itemId, mediaSourceId) = parts
        val (token, userId) = credentials(source)
        val media = client.item(source.host, token, userId, itemId).optJSONArray("MediaSources").objects()
            .firstOrNull { it.optString("Id") == mediaSourceId } ?: return emptyList()
        return media.optJSONArray("MediaStreams").objects()
            // Embedded tracks arrive with the stream itself
            .filter { it.optString("Type") == "Subtitle" && it.optBoolean("IsExternal") }
            .mapNotNull { stream ->
                val (format, mimeType) = when (stream.optString("Codec").lowercase()) {
                    "srt", "subrip" -> "srt" to "application/x-subrip"
                    "vtt", "webvtt" -> "vtt" to "text/vtt"
                    "ass", "ssa" -> "ass" to "text/x-ssa"
                    else -> return@mapNotNull null
                }
                SourceSubtitle(
                    url = client.subtitleUrl(source.host, token, itemId, mediaSourceId, stream.getInt("Index"), format),
                    mimeType = mimeType,
                    language = stream.optString("Language"),
                    label = stream.optString("DisplayTitle"),
                )
            }
    }

    override suspend fun reportProgress(
        source: PlaylistConfigEntity,
        streamId: String,
        positionMs: Long,
        durationMs: Long,
    ) {
        val itemId = itemId(streamId) ?: return
        if (durationMs <= 0) return
        val (token, userId) = credentials(source)
        val key = "${source.id}/$itemId"
        if (positionMs.toFloat() / durationMs >= WATCHED_FRACTION) {
            if (!played.add(key)) return
            try {
                if (reportedAt.remove(key) != null) {
                    client.reportPlayback(source.host, token, itemId, positionMs, "Stopped")
                }
                client.setPlayed(source.host, token, userId, itemId, true)
            } catch (e: IOException) {
                played.remove(key)
                throw e
            }
        } else {
            played.remove(key)
            val now = System.currentTimeMillis()
            if (now - (reportedAt[key] ?: 0L) > SESSION_IDLE_MS) {
                client.reportPlayback(source.host, token, itemId, positionMs, "")
            }
            client.reportPlayback(source.host, token, itemId, positionMs, "Progress")
            reportedAt[key] = now
        }
    }

    override suspend fun setWatched(source: PlaylistConfigEntity, streamId: String, watched: Boolean) {
        val itemId = itemId(streamId) ?: return
        val (token, userId) = credentials(source)
        client.setPlayed(source.host, token, userId, itemId, watched)
        val key = "${source.id}/$itemId"
        if (watched) played.add(key) else played.remove(key)
    }

    override suspend fun watchState(source: PlaylistConfigEntity, streamId: String): SourceWatchState? {
        val itemId = itemId(streamId) ?: return null
        val (token, userId) = credentials(source)
        val data = client.item(source.host, token, userId, itemId).optJSONObject("UserData") ?: return null
        val playedAtMs = epochMs(data.optString("LastPlayedDate"))
        if (playedAtMs <= 0) return null
        val position = data.optLong("PlaybackPositionTicks") / TICKS_PER_MS
        return SourceWatchState(
            positionMs = position,
            watched = position == 0L && data.optBoolean("Played"),
            updatedAtMs = playedAtMs,
        )
    }

    /** The access token and user id from [connect]. */
    private fun credentials(source: PlaylistConfigEntity): Pair<String, String> =
        runCatching {
            val extra = JSONObject(source.extraConfigJson)
            extra.getString(EXTRA_TOKEN) to extra.getString(EXTRA_USER_ID)
        }.getOrNull() ?: throw IOException("The $label source is not signed in")

    private fun itemId(streamId: String): String? =
        streamId.takeIf { it.startsWith(idPrefix) }?.removePrefix(idPrefix)

    private fun epochMs(date: String): Long = runCatching { Instant.parse(date).toEpochMilli() }.getOrDefault(0L)

    private fun primaryImage(baseUrl: String, item: JSONObject): String {
        val tag = item.optJSONObject("ImageTags")?.optString("Primary").orEmpty()
        return if (tag.isEmpty()) "" else client.imageUrl(baseUrl, item.getString("Id"), "Primary", tag)
    }

    /** The first version of a title that there is a file for. */
    private fun JSONObject.media(): JSONObject? =
        if (optString("LocationType") == "Virtual") {
            null
        } else {
            optJSONArray("MediaSources")?.optJSONObject(0)?.takeIf { it.optString("Id").isNotEmpty() }
        }

    /** Jellyfin lists every alias of a container, such as `mov,mp4,m4a`. */
    private fun JSONObject.container(): String = optString("Container").substringBefore(',')

    private fun JSONObject.qualityTag(): String? {
        val video = optJSONArray("MediaStreams").objects().firstOrNull { it.optString("Type") == "Video" } ?: return null
        return when {
            video.optInt("Width") >= 3800 -> "4K"
            video.optInt("Width") >= 1900 -> "1080p"
            else -> null
        }
    }

    /** `ProviderIds: {Tmdb: "438631", Tvdb: "…", Imdb: "tt1160419"}` */
    private fun JSONObject.externalIds(): ExternalIds? {
        val providers = optJSONObject("ProviderIds") ?: return null
        // Servers differ in how they capitalise these (Imdb, IMDB)
        val ids = JSONObject()
        providers.keys().forEach { ids.put(it.lowercase(), providers.optString(it)) }
        return ExternalIds(
            tmdbId = ids.optString("tmdb").toIntOrNull(),
            tvdbId = ids.optString("tvdb").toIntOrNull(),
            imdbId = ids.optString("imdb"),
        )
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else List(length()) { getJSONObject(it) }

    companion object {
        const val FIELD_URL = "url"
        const val FIELD_USERNAME = "username"
        const val FIELD_PASSWORD = "password"
        private const val FIELD_SECRET = "secret"
        private const val EXTRA_TOKEN = "token"
        private const val EXTRA_USER_ID = "userId"

        /** Mixed libraries have no type. */
        private val VIDEO_LIBRARIES = setOf("movies", "tvshows", "mixed", "")

        /** As far in as Slate itself calls a title watched. */
        private const val WATCHED_FRACTION = 0.92f
        private const val SESSION_IDLE_MS = 5 * 60_000L
    }
}
