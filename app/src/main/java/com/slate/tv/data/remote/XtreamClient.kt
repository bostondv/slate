package com.slate.tv.data.remote

import android.util.JsonReader
import android.util.JsonToken
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class XtreamCategory(
    val categoryId: String,
    val categoryName: String,
)

data class XtreamLiveStream(
    val streamId: String,
    val num: Int,
    val name: String,
    val streamIcon: String,
    val epgChannelId: String,
    val categoryId: String,
    val streamUrl: String,
    val tvArchive: Boolean = false,
    val tvArchiveDays: Int = 0,
)

data class XtreamVodStream(
    val streamId: String,
    val name: String,
    val containerExtension: String,
    val streamIcon: String,
    val categoryId: String,
    val tmdbId: Int?,
    val addedEpochSec: Long,
    val rating: Float,
    val year: Int?,
    val streamUrl: String,
)

data class XtreamSeriesItem(
    val seriesId: String,
    val name: String,
    val coverUrl: String,
    val categoryId: String,
    val tmdbId: Int?,
    val lastModifiedEpochSec: Long,
    val rating: Float,
    val releaseYear: Int?,
)

data class XtreamEpisodeItem(
    val episodeId: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val overview: String,
    val durationLabel: String,
    val stillUrl: String,
    val containerExtension: String,
    val streamUrl: String,
)

data class XtreamSeriesInfo(
    val tmdbId: Int?,
    val overview: String,
    val castCsv: String,
    val backdropUrl: String,
    val seasons: Map<Int, List<XtreamEpisodeItem>>,
)

data class XtreamVodInfo(
    val tmdbId: Int?,
    val overview: String,
    val castCsv: String,
    val runtimeMinutes: Int,
    val backdropUrl: String,
    val containerExtension: String,
)

data class M3uEntry(
    val streamId: String,
    val title: String,
    val tvgId: String,
    val logoUrl: String,
    val groupTitle: String,
    val streamUrl: String,
    val mediaKind: String, // "LIVE_TV", "MOVIE", "SERIES"
)

class XtreamClient(
    private val okHttpClient: OkHttpClient = defaultClient(),
) {
    suspend fun getLiveCategories(
        host: String,
        username: String,
        password: String,
    ): List<XtreamCategory> {
        return fetchCategories(host, username, password, "get_live_categories")
    }

    suspend fun getVodCategories(
        host: String,
        username: String,
        password: String,
    ): List<XtreamCategory> {
        return fetchCategories(host, username, password, "get_vod_categories")
    }

    suspend fun getSeriesCategories(
        host: String,
        username: String,
        password: String,
    ): List<XtreamCategory> {
        return fetchCategories(host, username, password, "get_series_categories")
    }

    suspend fun streamLiveStreams(
        host: String,
        username: String,
        password: String,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (List<XtreamLiveStream>) -> Unit,
    ) {
        val baseHost = normalizeHost(host)
        val url = buildPlayerApiUrl(baseHost, username, password, "get_live_streams").toString()
        executeStream(url) { inputStream ->
            val reader = JsonReader(BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8)))
            try {
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_ARRAY) {
                    reader.skipValue()
                    return@executeStream
                }
                val batch = ArrayList<XtreamLiveStream>(batchSize)
                reader.beginArray()
                var fallbackNum = 1
                while (reader.hasNext()) {
                    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                        reader.skipValue()
                        continue
                    }
                    val item = readLiveStreamObject(reader, baseHost, username, password, fallbackNum++)
                    if (item != null) {
                        batch.add(item)
                        if (batch.size >= batchSize) {
                            onBatch(batch.toList())
                            batch.clear()
                        }
                    }
                }
                reader.endArray()
                if (batch.isNotEmpty()) {
                    onBatch(batch.toList())
                }
            } finally {
                reader.close()
            }
        }
    }

    suspend fun streamVodStreams(
        host: String,
        username: String,
        password: String,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (List<XtreamVodStream>) -> Unit,
    ) {
        val baseHost = normalizeHost(host)
        val url = buildPlayerApiUrl(baseHost, username, password, "get_vod_streams").toString()
        executeStream(url) { inputStream ->
            val reader = JsonReader(BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8)))
            try {
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_ARRAY) {
                    reader.skipValue()
                    return@executeStream
                }
                val batch = ArrayList<XtreamVodStream>(batchSize)
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                        reader.skipValue()
                        continue
                    }
                    val item = readVodStreamObject(reader, baseHost, username, password)
                    if (item != null) {
                        batch.add(item)
                        if (batch.size >= batchSize) {
                            onBatch(batch.toList())
                            batch.clear()
                        }
                    }
                }
                reader.endArray()
                if (batch.isNotEmpty()) {
                    onBatch(batch.toList())
                }
            } finally {
                reader.close()
            }
        }
    }

    suspend fun streamSeries(
        host: String,
        username: String,
        password: String,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (List<XtreamSeriesItem>) -> Unit,
    ) {
        val baseHost = normalizeHost(host)
        val url = buildPlayerApiUrl(baseHost, username, password, "get_series").toString()
        executeStream(url) { inputStream ->
            val reader = JsonReader(BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8)))
            try {
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_ARRAY) {
                    reader.skipValue()
                    return@executeStream
                }
                val batch = ArrayList<XtreamSeriesItem>(batchSize)
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                        reader.skipValue()
                        continue
                    }
                    val item = readSeriesObject(reader)
                    if (item != null) {
                        batch.add(item)
                        if (batch.size >= batchSize) {
                            onBatch(batch.toList())
                            batch.clear()
                        }
                    }
                }
                reader.endArray()
                if (batch.isNotEmpty()) {
                    onBatch(batch.toList())
                }
            } finally {
                reader.close()
            }
        }
    }

    suspend fun getSeriesInfo(
        host: String,
        username: String,
        password: String,
        seriesId: String,
    ): XtreamSeriesInfo? {
        val baseHost = normalizeHost(host)
        val url = buildPlayerApiUrl(baseHost, username, password, "get_series_info")
            .newBuilder()
            .addQueryParameter("series_id", seriesId)
            .build()
            .toString()

        var result: XtreamSeriesInfo? = null
        executeStream(url) { inputStream ->
            JsonReader(BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8))).use { reader ->
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                    reader.skipValue()
                    return@use
                }
                var tmdbId: Int? = null
                var overview = ""
                var castCsv = ""
                var backdropUrl = ""
                val seasonsMap = sortedMapOf<Int, MutableList<XtreamEpisodeItem>>()

                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "info" -> {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "tmdb_id", "tmdb" -> tmdbId = reader.nextPositiveIntOrNull()
                                        "plot", "description" -> overview = reader.nextStringOrEmpty()
                                        "cast" -> castCsv = reader.nextStringOrEmpty()
                                        "backdrop_path" -> backdropUrl = reader.nextFirstBackdropOrEmpty()
                                        "cover" -> if (backdropUrl.isEmpty()) backdropUrl = reader.nextStringOrEmpty() else reader.skipValue()
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                            } else {
                                reader.skipValue()
                            }
                        }
                        "episodes" -> {
                            when (reader.peek()) {
                                JsonToken.BEGIN_OBJECT -> {
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        val seasonKey = reader.nextName().toIntOrNull() ?: 1
                                        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                            readEpisodesArray(reader, seasonKey, baseHost, username, password, seasonsMap)
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                }
                                JsonToken.BEGIN_ARRAY -> {
                                    reader.beginArray()
                                    var idx = 1
                                    while (reader.hasNext()) {
                                        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                            readEpisodesArray(reader, idx++, baseHost, username, password, seasonsMap)
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    reader.endArray()
                                }
                                else -> reader.skipValue()
                            }
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()

                seasonsMap.values.forEach { eps -> eps.sortBy { it.episodeNumber } }
                result = XtreamSeriesInfo(
                    tmdbId = tmdbId,
                    overview = overview,
                    castCsv = castCsv,
                    backdropUrl = backdropUrl,
                    seasons = seasonsMap,
                )
            }
        }
        return result
    }

    suspend fun getVodInfo(
        host: String,
        username: String,
        password: String,
        vodId: String,
    ): XtreamVodInfo? {
        val baseHost = normalizeHost(host)
        val url = buildPlayerApiUrl(baseHost, username, password, "get_vod_info")
            .newBuilder()
            .addQueryParameter("vod_id", vodId)
            .build()
            .toString()

        var result: XtreamVodInfo? = null
        executeStream(url) { inputStream ->
            JsonReader(BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8))).use { reader ->
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                    reader.skipValue()
                    return@use
                }
                var tmdbId: Int? = null
                var overview = ""
                var castCsv = ""
                var runtimeMin = 0
                var backdropUrl = ""
                var containerExt = ""

                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "info" -> {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "tmdb_id", "tmdb" -> tmdbId = reader.nextPositiveIntOrNull()
                                        "plot", "description" -> overview = reader.nextStringOrEmpty()
                                        "cast", "actors" -> castCsv = reader.nextStringOrEmpty()
                                        "duration_secs" -> {
                                            val secs = reader.nextIntOrZero()
                                            if (secs > 0) runtimeMin = (secs / 60).coerceAtLeast(1)
                                        }
                                        "backdrop_path" -> backdropUrl = reader.nextFirstBackdropOrEmpty()
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                            } else {
                                reader.skipValue()
                            }
                        }
                        "movie_data" -> {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "container_extension" -> containerExt = reader.nextStringOrEmpty()
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                            } else {
                                reader.skipValue()
                            }
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()

                result = XtreamVodInfo(
                    tmdbId = tmdbId,
                    overview = overview,
                    castCsv = castCsv,
                    runtimeMinutes = runtimeMin,
                    backdropUrl = backdropUrl,
                    containerExtension = containerExt,
                )
            }
        }
        return result
    }

    suspend fun streamM3u(
        m3uUrl: String,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (List<M3uEntry>) -> Unit,
    ) {
        executeStream(m3uUrl) { inputStream ->
            streamM3uFromStream(inputStream, batchSize, onBatch)
        }
    }

    suspend fun streamM3uFromStream(
        inputStream: InputStream,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (List<M3uEntry>) -> Unit,
    ) {
        val batch = ArrayList<M3uEntry>(batchSize)
        var pendingExtInf: String? = null
        var indexCounter = 1

        BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8)).use { reader ->
            var line: String? = reader.readLine()
            while (line != null) {
                val trimmed = line.trim()
                if (trimmed.isNotEmpty()) {
                    when {
                        trimmed.startsWith("#EXTINF:", ignoreCase = true) -> {
                            pendingExtInf = trimmed
                        }
                        trimmed.startsWith("#") -> {
                            // Ignore other #EXTM3U / #EXTGRP directives unless #EXTGRP
                        }
                        trimmed.startsWith("http://", ignoreCase = true) ||
                            trimmed.startsWith("https://", ignoreCase = true) ||
                            trimmed.startsWith("rtmp://", ignoreCase = true) -> {
                            val entry = parseM3uEntry(pendingExtInf.orEmpty(), trimmed, indexCounter++)
                            pendingExtInf = null
                            batch.add(entry)
                            if (batch.size >= batchSize) {
                                onBatch(batch.toList())
                                batch.clear()
                            }
                        }
                    }
                }
                line = reader.readLine()
            }
        }
        if (batch.isNotEmpty()) {
            onBatch(batch.toList())
        }
    }

    /**
     * Server timezone from player_api account info (e.g. "Europe/London"). Timeshift URLs are
     * expressed in the server's local time, so catch-up needs this. Null when unavailable.
     */
    suspend fun getServerTimezone(host: String, username: String, password: String): String? {
        val url = (normalizeHost(host) + "/player_api.php").toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("username", username)
            ?.addQueryParameter("password", password)
            ?.build()
            ?.toString() ?: return null
        var timezone: String? = null
        executeStream(url) { input ->
            JsonReader(BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8))).use { reader ->
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_OBJECT) return@use
                reader.beginObject()
                while (reader.hasNext()) {
                    if (reader.nextName() == "server_info" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            if (reader.nextName() == "timezone") timezone = reader.nextStringOrEmpty() else reader.skipValue()
                        }
                        reader.endObject()
                    } else {
                        reader.skipValue()
                    }
                }
                reader.endObject()
            }
        }
        return timezone?.takeIf { it.isNotBlank() }
    }

    private suspend fun fetchCategories(
        host: String,
        username: String,
        password: String,
        action: String,
    ): List<XtreamCategory> {
        val baseHost = normalizeHost(host)
        val url = buildPlayerApiUrl(baseHost, username, password, action).toString()
        val categories = mutableListOf<XtreamCategory>()
        executeStream(url) { inputStream ->
            JsonReader(BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8))).use { reader ->
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_ARRAY) {
                    reader.skipValue()
                    return@use
                }
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                        reader.skipValue()
                        continue
                    }
                    var id = ""
                    var name = ""
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "category_id" -> id = reader.nextStringOrEmpty()
                            "category_name" -> name = reader.nextStringOrEmpty()
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    if (id.isNotEmpty() || name.isNotEmpty()) {
                        categories.add(XtreamCategory(id, name.ifEmpty { "Uncategorized" }))
                    }
                }
                reader.endArray()
            }
        }
        return categories
    }

    private suspend inline fun executeStream(
        url: String,
        crossinline block: suspend (InputStream) -> Unit,
    ) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Xtream request failed (${response.code}) for $url")
            }
            val body = response.body ?: throw IOException("Empty response body for $url")
            block(body.byteStream())
        }
    }

    private fun readLiveStreamObject(
        reader: JsonReader,
        baseHost: String,
        username: String,
        password: String,
        fallbackNum: Int,
    ): XtreamLiveStream? {
        var streamId = ""
        var num = fallbackNum
        var name = ""
        var icon = ""
        var epgChannelId = ""
        var categoryId = ""
        var tvArchive = false
        var tvArchiveDays = 0

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "stream_id" -> streamId = reader.nextStringOrEmpty()
                "num" -> {
                    val n = reader.nextIntOrZero()
                    if (n > 0) num = n
                }
                "name" -> name = reader.nextStringOrEmpty()
                "stream_icon" -> icon = reader.nextStringOrEmpty()
                "epg_channel_id" -> epgChannelId = reader.nextStringOrEmpty()
                "category_id" -> categoryId = reader.nextStringOrEmpty()
                "tv_archive" -> tvArchive = reader.nextIntOrZero() == 1
                "tv_archive_duration" -> tvArchiveDays = reader.nextIntOrZero()
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (streamId.isEmpty() || name.isEmpty()) return null
        return XtreamLiveStream(
            tvArchive = tvArchive,
            tvArchiveDays = tvArchiveDays,
            streamId = streamId,
            num = num,
            name = name,
            streamIcon = icon,
            epgChannelId = epgChannelId,
            categoryId = categoryId,
            streamUrl = buildLiveStreamUrl(baseHost, username, password, streamId),
        )
    }

    private fun readVodStreamObject(
        reader: JsonReader,
        baseHost: String,
        username: String,
        password: String,
    ): XtreamVodStream? {
        var streamId = ""
        var name = ""
        var ext = "mp4"
        var icon = ""
        var categoryId = ""
        var tmdbId: Int? = null
        var addedSec = 0L
        var rating = 0f
        var year: Int? = null

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "stream_id" -> streamId = reader.nextStringOrEmpty()
                "name" -> name = reader.nextStringOrEmpty()
                "container_extension" -> {
                    val v = reader.nextStringOrEmpty()
                    if (v.isNotBlank()) ext = v
                }
                "stream_icon" -> icon = reader.nextStringOrEmpty()
                "category_id" -> categoryId = reader.nextStringOrEmpty()
                "tmdb", "tmdb_id" -> tmdbId = reader.nextPositiveIntOrNull()
                "added" -> addedSec = reader.nextLongOrZero()
                "rating_5based" -> {
                    val r5 = reader.nextFloatOrZero()
                    if (rating == 0f && r5 > 0f) rating = (r5 * 2f).coerceIn(0f, 10f)
                }
                "rating" -> {
                    val r = reader.nextFloatOrZero()
                    if (r > 0f) rating = r.coerceIn(0f, 10f)
                }
                "year" -> year = reader.nextPositiveIntOrNull()
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (streamId.isEmpty() || name.isEmpty()) return null
        return XtreamVodStream(
            streamId = streamId,
            name = name,
            containerExtension = ext,
            streamIcon = icon,
            categoryId = categoryId,
            tmdbId = tmdbId,
            addedEpochSec = addedSec,
            rating = rating,
            year = year,
            streamUrl = buildMovieStreamUrl(baseHost, username, password, streamId, ext),
        )
    }

    private fun readSeriesObject(reader: JsonReader): XtreamSeriesItem? {
        var seriesId = ""
        var name = ""
        var cover = ""
        var categoryId = ""
        var tmdbId: Int? = null
        var lastModified = 0L
        var rating = 0f
        var year: Int? = null

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "series_id" -> seriesId = reader.nextStringOrEmpty()
                "name" -> name = reader.nextStringOrEmpty()
                "cover" -> cover = reader.nextStringOrEmpty()
                "category_id" -> categoryId = reader.nextStringOrEmpty()
                "tmdb", "tmdb_id" -> tmdbId = reader.nextPositiveIntOrNull()
                "last_modified" -> lastModified = reader.nextLongOrZero()
                "rating_5based" -> {
                    val r5 = reader.nextFloatOrZero()
                    if (rating == 0f && r5 > 0f) rating = (r5 * 2f).coerceIn(0f, 10f)
                }
                "rating" -> {
                    val r = reader.nextFloatOrZero()
                    if (r > 0f) rating = r.coerceIn(0f, 10f)
                }
                "releaseDate", "release_date" -> {
                    val str = reader.nextStringOrEmpty()
                    if (year == null && str.length >= 4) {
                        year = str.substring(0, 4).toIntOrNull()
                    }
                }
                "year" -> year = reader.nextPositiveIntOrNull()
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (seriesId.isEmpty() || name.isEmpty()) return null
        return XtreamSeriesItem(
            seriesId = seriesId,
            name = name,
            coverUrl = cover,
            categoryId = categoryId,
            tmdbId = tmdbId,
            lastModifiedEpochSec = lastModified,
            rating = rating,
            releaseYear = year,
        )
    }

    private fun readEpisodesArray(
        reader: JsonReader,
        fallbackSeason: Int,
        baseHost: String,
        username: String,
        password: String,
        seasonsMap: MutableMap<Int, MutableList<XtreamEpisodeItem>>,
    ) {
        reader.beginArray()
        var fallbackEpNum = 1
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue()
                continue
            }
            var epId = ""
            var epNum = fallbackEpNum++
            var seasonNum = fallbackSeason
            var title = ""
            var ext = "mp4"
            var overview = ""
            var durationLabel = ""
            var stillUrl = ""

            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "id" -> epId = reader.nextStringOrEmpty()
                    "episode_num" -> {
                        val n = reader.nextIntOrZero()
                        if (n > 0) epNum = n
                    }
                    "season" -> {
                        val s = reader.nextIntOrZero()
                        if (s > 0) seasonNum = s
                    }
                    "title" -> title = reader.nextStringOrEmpty()
                    "container_extension" -> {
                        val v = reader.nextStringOrEmpty()
                        if (v.isNotBlank()) ext = v
                    }
                    "info" -> {
                        if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "plot", "overview" -> overview = reader.nextStringOrEmpty()
                                    "movie_image" -> stillUrl = reader.nextStringOrEmpty()
                                    "duration" -> durationLabel = reader.nextStringOrEmpty()
                                    "duration_secs" -> {
                                        val secs = reader.nextIntOrZero()
                                        if (durationLabel.isEmpty() && secs > 0) {
                                            durationLabel = "${(secs / 60).coerceAtLeast(1)}m"
                                        }
                                    }
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                        } else {
                            reader.skipValue()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()

            if (epId.isNotEmpty()) {
                val resolvedTitle = title.ifBlank { "Episode $epNum" }
                val episode = XtreamEpisodeItem(
                    episodeId = epId,
                    seasonNumber = seasonNum,
                    episodeNumber = epNum,
                    title = resolvedTitle,
                    overview = overview,
                    durationLabel = durationLabel,
                    stillUrl = stillUrl,
                    containerExtension = ext,
                    streamUrl = buildSeriesStreamUrl(baseHost, username, password, epId, ext),
                )
                seasonsMap.getOrPut(seasonNum) { mutableListOf() }.add(episode)
            }
        }
        reader.endArray()
    }

    private fun parseM3uEntry(extInf: String, url: String, index: Int): M3uEntry {
        val attrs = HashMap<String, String>()
        M3U_ATTR_REGEX.findAll(extInf).forEach { match ->
            attrs[match.groupValues[1].lowercase()] = match.groupValues[2]
        }
        val title = extInf.substringAfterLast(',', "").trim()
            .ifEmpty { attrs["tvg-name"].orEmpty() }
            .ifEmpty { "Stream $index" }
        val tvgId = attrs["tvg-id"].orEmpty()
        val logo = attrs["tvg-logo"].orEmpty()
        val group = attrs["group-title"].orEmpty().ifEmpty { "General" }

        val lowerUrl = url.lowercase()
        val kind = when {
            lowerUrl.contains("/series/") || M3U_SERIES_REGEX.containsMatchIn(title) -> "SERIES"
            lowerUrl.contains("/movie/") ||
                lowerUrl.endsWith(".mp4") ||
                lowerUrl.endsWith(".mkv") ||
                lowerUrl.endsWith(".avi") -> "MOVIE"
            else -> "LIVE_TV"
        }

        val streamId = url.substringAfterLast('/').substringBefore('.').ifBlank { "m3u_$index" }
        return M3uEntry(
            streamId = "${streamId}_$index",
            title = title,
            tvgId = tvgId,
            logoUrl = logo,
            groupTitle = group,
            streamUrl = url,
            mediaKind = kind,
        )
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 500
        private const val USER_AGENT = "SLATE-TV/0.1"
        private val M3U_ATTR_REGEX = Regex("""([a-zA-Z0-9_-]+)\s*=\s*"([^"]*)"""")
        private val M3U_SERIES_REGEX = Regex("""\bS\d{1,2}E\d{1,2}\b""", RegexOption.IGNORE_CASE)

        fun defaultClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS)
                .callTimeout(240, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        fun normalizeHost(host: String): String {
            var clean = host.trim().trimEnd('/')
            if (!clean.startsWith("http://", ignoreCase = true) &&
                !clean.startsWith("https://", ignoreCase = true)
            ) {
                clean = "http://$clean"
            }
            return clean
        }

        fun buildPlayerApiUrl(
            baseHost: String,
            username: String,
            password: String,
            action: String,
        ) = (normalizeHost(baseHost) + "/player_api.php").toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("username", username)
            ?.addQueryParameter("password", password)
            ?.addQueryParameter("action", action)
            ?.build()
            ?: throw IllegalArgumentException("Invalid Xtream host URL: $baseHost")

        fun buildXmltvUrl(host: String, username: String, password: String): String {
            return (normalizeHost(host) + "/xmltv.php").toHttpUrlOrNull()
                ?.newBuilder()
                ?.addQueryParameter("username", username)
                ?.addQueryParameter("password", password)
                ?.build()
                ?.toString()
                ?: throw IllegalArgumentException("Invalid Xtream host URL: $host")
        }

        fun buildLiveStreamUrl(host: String, username: String, password: String, streamId: String): String {
            val h = normalizeHost(host)
            return "$h/live/${enc(username)}/${enc(password)}/${enc(streamId)}.ts"
        }

        /**
         * Xtream catch-up stream: `/timeshift/{user}/{pass}/{minutes}/{yyyy-MM-dd:HH-mm}/{streamId}.ts`,
         * with the start time formatted in the server's timezone.
         */
        fun buildTimeshiftUrl(
            host: String,
            username: String,
            password: String,
            streamId: String,
            startMs: Long,
            durationMinutes: Int,
            serverZone: java.time.ZoneId,
        ): String {
            val h = normalizeHost(host)
            val start = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm")
                .format(java.time.Instant.ofEpochMilli(startMs).atZone(serverZone))
            return "$h/timeshift/${enc(username)}/${enc(password)}/$durationMinutes/$start/${enc(streamId)}.ts"
        }

        fun buildMovieStreamUrl(
            host: String,
            username: String,
            password: String,
            streamId: String,
            ext: String,
        ): String {
            val h = normalizeHost(host)
            val safeExt = ext.trim().trimStart('.').ifEmpty { "mp4" }
            return "$h/movie/${enc(username)}/${enc(password)}/${enc(streamId)}.$safeExt"
        }

        fun buildSeriesStreamUrl(
            host: String,
            username: String,
            password: String,
            episodeId: String,
            ext: String,
        ): String {
            val h = normalizeHost(host)
            val safeExt = ext.trim().trimStart('.').ifEmpty { "mp4" }
            return "$h/series/${enc(username)}/${enc(password)}/${enc(episodeId)}.$safeExt"
        }

        private fun enc(segment: String): String =
            URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")
    }
}

private fun JsonReader.nextStringOrEmpty(): String {
    return when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            ""
        }
        JsonToken.STRING -> nextString().orEmpty()
        JsonToken.NUMBER -> nextString().orEmpty()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> {
            skipValue()
            ""
        }
    }
}

private fun JsonReader.nextIntOrZero(): Int {
    return when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            0
        }
        JsonToken.NUMBER -> runCatching { nextDouble().toInt() }.getOrDefault(0)
        JsonToken.STRING -> nextString().trim().toDoubleOrNull()?.toInt() ?: 0
        else -> {
            skipValue()
            0
        }
    }
}

private fun JsonReader.nextPositiveIntOrNull(): Int? {
    val v = nextIntOrZero()
    return if (v > 0) v else null
}

private fun JsonReader.nextLongOrZero(): Long {
    return when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            0L
        }
        JsonToken.NUMBER -> runCatching { nextLong() }.getOrDefault(0L)
        JsonToken.STRING -> nextString().trim().toLongOrNull() ?: 0L
        else -> {
            skipValue()
            0L
        }
    }
}

private fun JsonReader.nextFloatOrZero(): Float {
    return when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            0f
        }
        JsonToken.NUMBER -> runCatching { nextDouble().toFloat() }.getOrDefault(0f)
        JsonToken.STRING -> nextString().trim().toFloatOrNull() ?: 0f
        else -> {
            skipValue()
            0f
        }
    }
}

private fun JsonReader.nextFirstBackdropOrEmpty(): String {
    return when (peek()) {
        JsonToken.STRING -> nextString().orEmpty()
        JsonToken.BEGIN_ARRAY -> {
            var first = ""
            beginArray()
            while (hasNext()) {
                val item = nextStringOrEmpty()
                if (first.isEmpty() && item.isNotBlank()) first = item
            }
            endArray()
            first
        }
        else -> {
            skipValue()
            ""
        }
    }
}
