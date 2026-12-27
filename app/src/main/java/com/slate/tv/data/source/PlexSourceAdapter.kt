package com.slate.tv.data.source

import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.remote.PlexClient
import com.slate.tv.data.remote.XtreamEpisodeItem
import com.slate.tv.data.remote.XtreamSeriesInfo
import com.slate.tv.domain.ExternalIds
import com.slate.tv.domain.RawProviderVodEntry
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import com.slate.tv.core.JSONObject

/**
 * Movies and shows of a Plex Media Server, reached by its address and an `X-Plex-Token`. Entry and episode
 * ids are `plex-<ratingKey>`, so another provider's numeric id is never reported to the server.
 */
class PlexSourceAdapter(private val client: PlexClient = PlexClient()) : MediaSourceAdapter {

    override val protocol = SourceProtocol.PLEX

    override val setupFields = listOf(
        SetupField(FIELD_URL, "Plex Server Address", placeholder = "http://192.168.1.50:32400"),
        SetupField(FIELD_TOKEN, "X-Plex-Token", type = "password"),
    )

    /** Titles already marked watched, so each progress save after the end doesn't count another play. */
    private val scrobbled: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun isSameSource(existing: PlaylistConfigEntity, fields: Map<String, String>): Boolean =
        runCatching { PlexClient.normalizeUrl(fields[FIELD_URL].orEmpty()) }.getOrNull() == existing.host

    override suspend fun connect(fields: Map<String, String>): PlaylistConfigEntity {
        val url = PlexClient.normalizeUrl(fields[FIELD_URL].orEmpty())
        val token = fields[FIELD_TOKEN].orEmpty().trim()
        require(url.isNotEmpty() && token.isNotEmpty()) { "Enter the server address and token" }
        val machineId = client.machineIdentifier(url, token)
        // /identity answers anyone; the library list is what proves the token
        client.sections(url, token)
        return PlaylistConfigEntity(
            name = SourceProtocol.label(protocol),
            protocol = protocol,
            host = url,
            username = "",
            password = "",
            extraConfigJson = JSONObject().put(FIELD_TOKEN, token).put("machineId", machineId).toString(),
        )
    }

    override suspend fun syncCatalog(source: PlaylistConfigEntity): SourceCatalog {
        val token = token(source)
        val movieCategories = ArrayList<VodCategoryEntity>()
        val movies = ArrayList<RawProviderVodEntry>()
        val seriesCategories = ArrayList<VodCategoryEntity>()
        val series = ArrayList<RawProviderVodEntry>()
        for (section in client.sections(source.host, token)) {
            val isMovie = when (section.type) {
                "movie" -> true
                "show" -> false
                else -> continue
            }
            val categories = if (isMovie) movieCategories else seriesCategories
            val categoryId = ID_PREFIX + section.key
            val mediaType = if (isMovie) "MOVIE" else "SERIES"
            categories.add(VodCategoryEntity(source.id, mediaType, categoryId, section.title, categories.size))
            for (item in client.sectionItems(source.host, token, section.key)) {
                val part = if (isMovie) item.firstPart() ?: continue else null
                val id = ID_PREFIX + item.getString("ratingKey")
                val year = item.optInt("year").takeIf { it > 0 }
                val title = item.optString("title")
                val entry = RawProviderVodEntry(
                    streamId = id,
                    mediaType = mediaType,
                    rawTitle = listOfNotNull(
                        title,
                        year?.takeUnless { "($it)" in title }?.let { "($it)" },
                        item.qualityTag(),
                    ).joinToString(" "),
                    containerExtension = part?.optString("container").orEmpty(),
                    streamUrl = MediaSourceUri(source.id, part?.getString("key")?.removePrefix("/") ?: "series/$id").toString(),
                    streamIcon = artwork(source.host, token, item.optString("thumb")),
                    backdropUrl = artwork(source.host, token, item.optString("art")),
                    categoryId = categoryId,
                    categoryName = section.title,
                    externalIds = item.externalIds(),
                    addedEpochSec = item.optLong("addedAt"),
                    providerRating = item.optDouble("audienceRating", item.optDouble("rating", 0.0)).toFloat(),
                    providerYear = year,
                )
                (if (isMovie) movies else series).add(entry)
            }
        }
        return SourceCatalog(movieCategories, movies, seriesCategories, series)
    }

    override suspend fun seriesInfo(source: PlaylistConfigEntity, streamId: String): XtreamSeriesInfo? {
        val show = ratingKey(streamId) ?: return null
        val token = token(source)
        val episodes = client.episodes(source.host, token, show).mapNotNull { item ->
            val part = item.firstPart() ?: return@mapNotNull null
            val minutes = item.optLong("duration") / 60_000
            XtreamEpisodeItem(
                episodeId = ID_PREFIX + item.getString("ratingKey"),
                seasonNumber = item.optInt("parentIndex"),
                episodeNumber = item.optInt("index"),
                title = item.optString("title"),
                overview = item.optString("summary"),
                durationLabel = if (minutes > 0) "${minutes}m" else "",
                stillUrl = artwork(source.host, token, item.optString("thumb")),
                containerExtension = part.optString("container"),
                streamUrl = MediaSourceUri(source.id, part.getString("key").removePrefix("/")).toString(),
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
        if (!ref.startsWith("library/")) throw IOException("Nothing to play for this Plex title")
        return client.authenticatedUrl(source.host, token(source), ref)
    }

    override suspend fun reportProgress(
        source: PlaylistConfigEntity,
        streamId: String,
        positionMs: Long,
        durationMs: Long,
    ) {
        val ratingKey = ratingKey(streamId) ?: return
        if (durationMs <= 0) return
        val token = token(source)
        val key = "${source.id}/$ratingKey"
        if (positionMs.toFloat() / durationMs >= WATCHED_FRACTION) {
            if (scrobbled.add(key)) {
                try {
                    client.setWatched(source.host, token, ratingKey, true)
                } catch (e: IOException) {
                    scrobbled.remove(key)
                    throw e
                }
            }
        } else {
            scrobbled.remove(key)
            client.timeline(source.host, token, ratingKey, positionMs, durationMs)
        }
    }

    override suspend fun setWatched(source: PlaylistConfigEntity, streamId: String, watched: Boolean) {
        val ratingKey = ratingKey(streamId) ?: return
        client.setWatched(source.host, token(source), ratingKey, watched)
        val key = "${source.id}/$ratingKey"
        if (watched) scrobbled.add(key) else scrobbled.remove(key)
    }

    override suspend fun watchState(source: PlaylistConfigEntity, streamId: String): SourceWatchState? {
        val ratingKey = ratingKey(streamId) ?: return null
        val item = client.metadata(source.host, token(source), ratingKey) ?: return null
        val viewedAtSec = item.optLong("lastViewedAt")
        if (viewedAtSec <= 0) return null
        val position = item.optLong("viewOffset")
        return SourceWatchState(
            positionMs = position,
            watched = position == 0L && item.optInt("viewCount") > 0,
            updatedAtMs = viewedAtSec * 1000,
        )
    }

    private fun token(source: PlaylistConfigEntity): String =
        runCatching { JSONObject(source.extraConfigJson).getString(FIELD_TOKEN) }.getOrNull()
            ?: throw IOException("The Plex source has no token")

    private fun ratingKey(streamId: String): String? =
        streamId.takeIf { it.startsWith(ID_PREFIX) }?.removePrefix(ID_PREFIX)

    private fun artwork(baseUrl: String, token: String, path: String): String =
        if (path.startsWith("/")) client.authenticatedUrl(baseUrl, token, path) else ""

    private fun JSONObject.firstPart(): JSONObject? =
        optJSONArray("Media")?.optJSONObject(0)?.optJSONArray("Part")?.optJSONObject(0)
            ?.takeIf { it.optString("key").isNotEmpty() }

    private fun JSONObject.qualityTag(): String? =
        when (optJSONArray("Media")?.optJSONObject(0)?.optString("videoResolution")?.lowercase()) {
            "4k" -> "4K"
            "1080" -> "1080p"
            else -> null
        }

    /** `Guid: [{id: "tmdb://438631"}, {id: "imdb://tt1160419"}, …]` */
    private fun JSONObject.externalIds(): ExternalIds? {
        val guids = optJSONArray("Guid") ?: return null
        val byScheme = (0 until guids.length()).associate { index ->
            val id = guids.getJSONObject(index).optString("id")
            id.substringBefore("://") to id.substringAfter("://", "")
        }
        return ExternalIds(
            tmdbId = byScheme["tmdb"]?.toIntOrNull(),
            tvdbId = byScheme["tvdb"]?.toIntOrNull(),
            imdbId = byScheme["imdb"].orEmpty(),
        )
    }

    companion object {
        const val FIELD_URL = "url"
        const val FIELD_TOKEN = "token"
        private const val ID_PREFIX = "plex-"

        /** As far in as Slate itself calls a title watched. */
        private const val WATCHED_FRACTION = 0.92f
    }
}
