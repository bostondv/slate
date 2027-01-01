package com.slate.tv.data.remote

import com.slate.tv.core.JSONObject
import com.slate.tv.core.JsonReader
import com.slate.tv.core.JsonToken
import com.slate.tv.core.asSource
import com.slate.tv.core.gunzipIfNeeded
import com.slate.tv.core.platformHttpClient
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.TitleNormalizer
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.io.Source

data class TmdbDetailResult(
    val overview: String,
    val castCsv: String,
    val certification: String,
    val runtime: Int,
)

class TmdbSnapshotClient(
    private val http: HttpClient = platformHttpClient(15_000, 90_000, 240_000),
    private val openAsset: (String) -> Source? = { null },
    private val defaultSnapshotUrl: String = "",
    private val defaultApiKey: String = "",
    private val warn: (String) -> Unit = {},
    private val buildSource: CatalogSource = CatalogSource.TVDB,
) {
    /**
     * Streams gzipped `catalog.json.gz` from the build's snapshot address in 500-row batches.
     * Falls back to the seed bundled in assets if offline or URL is unavailable.
     */
    suspend fun streamCatalogSnapshot(
        snapshotUrl: String = defaultSnapshotUrl,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (List<TmdbCatalogEntity>) -> Unit,
    ): Int {
        if (snapshotUrl.isNotBlank()) {
            try {
                val count = http.prepareGet(snapshotUrl) { header("User-Agent", "SLATE-TV/0.1") }.execute { response ->
                    if (response.status.isSuccess()) {
                        parseSnapshotStream(response.bodyAsChannel().asSource(), batchSize, onBatch)
                    } else {
                        null
                    }
                }
                if (count != null) return count
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warn("Snapshot download failed (${e::class.simpleName}); using bundled seed")
            }
        }

        openSeed(buildSource.seedAsset)?.use { return parseSnapshotStream(it, batchSize, onBatch) }
        warn("No bundled catalog seed in APK; titles cannot be matched")
        return 0
    }

    /** Ratings for this build's catalogue: the hosted file when [url] is given and works, else the bundled one. */
    suspend fun loadRatings(source: CatalogSource = buildSource, url: String = ""): TitleRatings {
        if (source.ratingsAsset.isEmpty()) return TitleRatings.NONE
        if (url.isNotBlank()) {
            try {
                val downloaded = http.prepareGet(url) { header("User-Agent", "SLATE-TV/0.1") }.execute { response ->
                    if (response.status.isSuccess()) {
                        TitleRatings.parse(response.bodyAsChannel().asSource().gunzipIfNeeded())
                    } else {
                        null
                    }
                }
                if (downloaded != null) return downloaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warn("Ratings download failed (${e::class.simpleName}); using the bundled ones")
            }
        }
        return openSeed(source.ratingsAsset)?.use { TitleRatings.parse(it.gunzipIfNeeded()) } ?: TitleRatings.NONE
    }

    /**
     * AAPT decompresses `.gz` assets at build time and drops the suffix, so the packaged name usually ends in
     * `.json`; callers unzip only what is still zipped.
     */
    fun openSeed(asset: String): Source? = openAsset(asset) ?: openAsset(asset.removeSuffix(".gz"))

    suspend fun parseSnapshotStream(
        rawStream: Source,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (List<TmdbCatalogEntity>) -> Unit,
    ): Int {
        var totalCount = 0
        var tagNames: List<String> = emptyList()
        JsonReader(rawStream.gunzipIfNeeded()).use { reader ->
            when (reader.peek()) {
                JsonToken.BEGIN_ARRAY -> {
                    totalCount += readCatalogArray(reader, defaultMediaType = null, tagNames, batchSize, onBatch)
                }
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "tags" -> tagNames = reader.readStringListSafe()
                            "items", "catalog", "entries" -> {
                                totalCount += readCatalogArray(reader, defaultMediaType = null, tagNames, batchSize, onBatch)
                            }
                            "movies" -> {
                                totalCount += readCatalogArray(reader, defaultMediaType = "MOVIE", tagNames, batchSize, onBatch)
                            }
                            "series", "tv" -> {
                                totalCount += readCatalogArray(reader, defaultMediaType = "SERIES", tagNames, batchSize, onBatch)
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                }
                else -> reader.skipValue()
            }
        }
        return totalCount
    }

    /**
     * Lazy detail fetch against TMDB v3 API (supports both v3 api_key and v4 Bearer token).
     */
    suspend fun fetchDetail(
        tmdbId: Int,
        mediaType: String,
        apiKey: String = defaultApiKey,
    ): TmdbDetailResult? {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty() || !CatalogSource.isTmdbId(tmdbId)) return null

        val endpointType = if (mediaType == "SERIES") "tv" else "movie"
        val append = if (mediaType == "SERIES") "credits,content_ratings" else "credits,release_dates"
        val isBearerToken = trimmedKey.contains('.') || trimmedKey.length > 48

        val url = buildString {
            append("https://api.themoviedb.org/3/$endpointType/$tmdbId?append_to_response=$append")
            if (!isBearerToken) {
                append("&api_key=$trimmedKey")
            }
        }

        return try {
            val response = http.prepareGet(url) {
                header("Accept", "application/json")
                if (isBearerToken) header("Authorization", "Bearer $trimmedKey")
            }.execute { response -> if (response.status.isSuccess()) response.bodyAsText() else null }
            response?.let { jsonText ->
                val json = JSONObject(jsonText)

                val overview = json.optString("overview", "").trim()
                val runtime = if (mediaType == "SERIES") {
                    val arr = json.optJSONArray("episode_run_time")
                    if (arr != null && arr.length() > 0) arr.optInt(0, 0) else 0
                } else {
                    json.optInt("runtime", 0)
                }

                val castNames = mutableListOf<String>()
                val castArr = json.optJSONObject("credits")?.optJSONArray("cast")
                if (castArr != null) {
                    val limit = minOf(8, castArr.length())
                    for (i in 0 until limit) {
                        val name = castArr.optJSONObject(i)?.optString("name", "").orEmpty().trim()
                        if (name.isNotEmpty()) castNames.add(name)
                    }
                }

                val certification = if (mediaType == "SERIES") {
                    extractTvCertification(json)
                } else {
                    extractMovieCertification(json)
                }

                TmdbDetailResult(
                    overview = overview,
                    castCsv = castNames.joinToString(", "),
                    certification = certification,
                    runtime = runtime,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun readCatalogArray(
        reader: JsonReader,
        defaultMediaType: String?,
        tagNames: List<String>,
        batchSize: Int,
        onBatch: suspend (List<TmdbCatalogEntity>) -> Unit,
    ): Int {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) {
            reader.skipValue()
            return 0
        }
        val batch = ArrayList<TmdbCatalogEntity>(batchSize)
        var total = 0
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue()
                continue
            }
            val entity = readCatalogObject(reader, defaultMediaType, tagNames)
            if (entity != null) {
                batch.add(entity)
                total++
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
        return total
    }

    private fun readCatalogObject(
        reader: JsonReader,
        defaultMediaType: String?,
        tagNames: List<String>,
    ): TmdbCatalogEntity? {
        var tmdbId = 0
        var mediaType = defaultMediaType ?: "MOVIE"
        var canonicalTitle = ""
        var normalizedTitle = ""
        var releaseDate = ""
        var latestReleaseDate = ""
        var releaseYear = 0
        var runtime = 0
        var popularity = 0f
        var voteAverage = 0f
        var voteCount = 0
        var genreIdsCsv = ""
        var providerMask = 0L
        var microGenreMask = 0L
        var certification = ""
        var posterPath = ""
        var backdropPath = ""
        var recommendedIdsCsv = ""
        var overview = ""
        var castCsv = ""
        var imdbId = ""
        var tagsCsv = ""

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "tmdbId", "tmdb_id", "id" -> tmdbId = reader.readIntSafe()
                "mediaType", "media_type", "type", "t" -> {
                    val raw = reader.readStringSafe().uppercase()
                    mediaType = when (raw) {
                        "TV", "SERIES", "S" -> "SERIES"
                        else -> "MOVIE"
                    }
                }
                "canonicalTitle", "canonical_title", "title", "name", "ti" -> {
                    val v = reader.readStringSafe()
                    if (canonicalTitle.isEmpty()) canonicalTitle = v
                }
                "normalizedTitle", "normalized_title", "nt" -> normalizedTitle = reader.readStringSafe()
                "releaseDate", "release_date", "first_air_date", "rd" -> {
                    val v = reader.readStringSafe()
                    if (releaseDate.isEmpty()) releaseDate = v
                }
                "latestReleaseDate", "latest_release_date", "last_air_date", "ld" -> {
                    val v = reader.readStringSafe()
                    if (latestReleaseDate.isEmpty()) latestReleaseDate = v
                }
                "releaseYear", "release_year", "year", "y" -> releaseYear = reader.readIntSafe()
                "runtime", "rt" -> runtime = reader.readIntSafe()
                "popularity", "p" -> popularity = reader.readFloatSafe()
                "voteAverage", "vote_average", "va" -> voteAverage = reader.readFloatSafe()
                "voteCount", "vote_count", "vc" -> voteCount = reader.readIntSafe()
                "genreIdsCsv", "genre_ids", "genres", "g" -> genreIdsCsv = reader.readIntCsvSafe()
                "providerMask", "provider_mask", "pm" -> providerMask = reader.readLongSafe()
                "microGenreMask", "micro_genre_mask", "mm" -> microGenreMask = reader.readLongSafe()
                "certification", "c" -> certification = reader.readStringSafe()
                "posterPath", "poster_path", "pp" -> posterPath = reader.readStringSafe()
                "backdropPath", "backdrop_path", "bp" -> backdropPath = reader.readStringSafe()
                "recommendedIdsCsv", "recommended_ids", "recommendations", "rec" -> {
                    recommendedIdsCsv = reader.readIntCsvSafe()
                }
                "overview", "ov" -> overview = reader.readStringSafe()
                "ca" -> castCsv = reader.readStringSafe()
                "im" -> imdbId = reader.readStringSafe()
                "tg" -> tagsCsv = reader.readTagCsvSafe(tagNames)
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (tmdbId <= 0 || canonicalTitle.isBlank()) return null

        val resolvedYear = if (releaseYear > 0) {
            releaseYear
        } else if (releaseDate.length >= 4) {
            releaseDate.substring(0, 4).toIntOrNull() ?: 0
        } else {
            0
        }
        val resolvedNorm = normalizedTitle.ifBlank { TitleNormalizer.normalizeTitle(canonicalTitle) }
        val resolvedLatest = latestReleaseDate.ifBlank { releaseDate }

        return TmdbCatalogEntity(
            tmdbId = tmdbId,
            mediaType = mediaType,
            canonicalTitle = canonicalTitle,
            normalizedTitle = resolvedNorm,
            releaseDate = releaseDate,
            latestReleaseDate = resolvedLatest,
            releaseYear = resolvedYear,
            runtime = runtime,
            popularity = popularity,
            voteAverage = voteAverage,
            voteCount = voteCount,
            genreIdsCsv = genreIdsCsv,
            providerMask = providerMask,
            microGenreMask = microGenreMask,
            certification = certification,
            posterPath = posterPath,
            backdropPath = backdropPath,
            recommendedIdsCsv = recommendedIdsCsv,
            overview = overview,
            castCsv = castCsv,
            imdbId = imdbId,
            tagsCsv = tagsCsv,
        )
    }

    private fun extractMovieCertification(json: JSONObject): String {
        val results = json.optJSONObject("release_dates")?.optJSONArray("results") ?: return ""
        var fallback = ""
        for (i in 0 until results.length()) {
            val countryObj = results.optJSONObject(i) ?: continue
            val iso = countryObj.optString("iso_3166_1", "")
            val rels = countryObj.optJSONArray("release_dates") ?: continue
            for (j in 0 until rels.length()) {
                val cert = rels.optJSONObject(j)?.optString("certification", "").orEmpty().trim()
                if (cert.isNotEmpty()) {
                    if (iso == "US") return cert
                    if (fallback.isEmpty()) fallback = cert
                }
            }
        }
        return fallback
    }

    private fun extractTvCertification(json: JSONObject): String {
        val results = json.optJSONObject("content_ratings")?.optJSONArray("results") ?: return ""
        var fallback = ""
        for (i in 0 until results.length()) {
            val obj = results.optJSONObject(i) ?: continue
            val iso = obj.optString("iso_3166_1", "")
            val rating = obj.optString("rating", "").trim()
            if (rating.isNotEmpty()) {
                if (iso == "US") return rating
                if (fallback.isEmpty()) fallback = rating
            }
        }
        return fallback
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 500
    }
}

private fun JsonReader.readStringSafe(): String {
    return when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            ""
        }
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> {
            skipValue()
            ""
        }
    }
}

private fun JsonReader.readIntSafe(): Int {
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

private fun JsonReader.readLongSafe(): Long {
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

private fun JsonReader.readFloatSafe(): Float {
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

private fun JsonReader.readIntCsvSafe(): String {
    return when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            ""
        }
        JsonToken.STRING -> nextString()
        JsonToken.BEGIN_ARRAY -> {
            val sb = StringBuilder()
            beginArray()
            while (hasNext()) {
                val id = when (peek()) {
                    JsonToken.NUMBER -> runCatching { nextInt().toString() }.getOrDefault("")
                    JsonToken.STRING -> nextString().trim()
                    JsonToken.BEGIN_OBJECT -> {
                        var objId = ""
                        beginObject()
                        while (hasNext()) {
                            if (nextName() == "id") objId = readStringSafe() else skipValue()
                        }
                        endObject()
                        objId
                    }
                    else -> {
                        skipValue()
                        ""
                    }
                }
                if (id.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append(',')
                    sb.append(id)
                }
            }
            endArray()
            sb.toString()
        }
        else -> {
            skipValue()
            ""
        }
    }
}

private fun JsonReader.readStringListSafe(): List<String> {
    if (peek() != JsonToken.BEGIN_ARRAY) {
        skipValue()
        return emptyList()
    }
    val list = ArrayList<String>()
    beginArray()
    while (hasNext()) {
        list.add(readStringSafe())
    }
    endArray()
    return list
}

private fun JsonReader.readTagCsvSafe(tagNames: List<String>): String {
    if (peek() != JsonToken.BEGIN_ARRAY || tagNames.isEmpty()) {
        skipValue()
        return ""
    }
    val sb = StringBuilder()
    beginArray()
    while (hasNext()) {
        val index = when (peek()) {
            JsonToken.NUMBER -> runCatching { nextInt() }.getOrDefault(-1)
            JsonToken.STRING -> nextString().trim().toIntOrNull() ?: -1
            else -> {
                skipValue()
                -1
            }
        }
        val tag = tagNames.getOrNull(index)?.trim().orEmpty()
        if (tag.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append(',')
            sb.append(tag)
        }
    }
    endArray()
    return sb.toString()
}
