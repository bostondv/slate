package com.slate.tv.data.remote

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import com.slate.tv.BuildConfig
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.current
import com.slate.tv.domain.TitleNormalizer
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.GZIPInputStream

data class TmdbDetailResult(
    val overview: String,
    val castCsv: String,
    val certification: String,
    val runtime: Int,
)

class TmdbSnapshotClient(
    private val context: Context,
    private val okHttpClient: OkHttpClient = XtreamClient.defaultClient(),
) {
    /**
     * Streams gzipped `catalog.json.gz` from `BuildConfig.SNAPSHOT_URL` in 500-row batches.
     * Falls back to the seed bundled in assets if offline or URL is unavailable.
     */
    suspend fun streamCatalogSnapshot(
        snapshotUrl: String = BuildConfig.SNAPSHOT_URL,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (List<TmdbCatalogEntity>) -> Unit,
    ): Int {
        if (snapshotUrl.isNotBlank()) {
            try {
                val request = Request.Builder()
                    .url(snapshotUrl)
                    .header("User-Agent", "SLATE-TV/0.1")
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body ?: throw IOException("Empty snapshot body")
                        return parseSnapshotStream(body.byteStream(), batchSize, onBatch)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Snapshot download failed (${e.javaClass.simpleName}); using bundled seed")
            }
        }

        openSeed(CatalogSource.current.seedAsset)?.use { return parseSnapshotStream(it, batchSize, onBatch) }
        Log.e(TAG, "No bundled catalog seed in APK; titles cannot be matched")
        return 0
    }

    /** Ratings for this build's catalogue: the hosted file when [url] is given and works, else the bundled one. */
    fun loadRatings(source: CatalogSource = CatalogSource.current, url: String = ""): TitleRatings {
        if (source.ratingsAsset.isEmpty()) return TitleRatings.NONE
        if (url.isNotBlank()) {
            try {
                val request = Request.Builder().url(url).header("User-Agent", "SLATE-TV/0.1").get().build()
                okHttpClient.newCall(request).execute().use { response ->
                    val body = response.body
                    if (response.isSuccessful && body != null) return TitleRatings.parse(unzipped(body.byteStream()))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Ratings download failed (${e.javaClass.simpleName}); using the bundled ones")
            }
        }
        return openSeed(source.ratingsAsset)?.use { TitleRatings.parse(unzipped(it)) } ?: TitleRatings.NONE
    }

    /**
     * AAPT decompresses `.gz` assets at build time and drops the suffix, so the packaged name usually ends in
     * `.json`; [unzipped] copes with either.
     */
    internal fun openSeed(asset: String): InputStream? =
        listOf(asset, asset.removeSuffix(".gz")).firstNotNullOfOrNull { name ->
            try {
                context.assets.open(name)
            } catch (_: FileNotFoundException) {
                null
            }
        }

    internal fun unzipped(rawStream: InputStream): InputStream {
        val buffered = BufferedInputStream(rawStream, 32 * 1024)
        return if (isGzip(buffered)) GZIPInputStream(buffered, 32 * 1024) else buffered
    }

    suspend fun parseSnapshotStream(
        rawStream: InputStream,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onBatch: suspend (List<TmdbCatalogEntity>) -> Unit,
    ): Int {
        var totalCount = 0
        JsonReader(BufferedReader(InputStreamReader(unzipped(rawStream), StandardCharsets.UTF_8))).use { reader ->
            reader.isLenient = true
            when (reader.peek()) {
                JsonToken.BEGIN_ARRAY -> {
                    totalCount += readCatalogArray(reader, defaultMediaType = null, batchSize, onBatch)
                }
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "items", "catalog", "entries" -> {
                                totalCount += readCatalogArray(reader, defaultMediaType = null, batchSize, onBatch)
                            }
                            "movies" -> {
                                totalCount += readCatalogArray(reader, defaultMediaType = "MOVIE", batchSize, onBatch)
                            }
                            "series", "tv" -> {
                                totalCount += readCatalogArray(reader, defaultMediaType = "SERIES", batchSize, onBatch)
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
    fun fetchDetail(
        tmdbId: Int,
        mediaType: String,
        apiKey: String = BuildConfig.TMDB_API_KEY,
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

        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
        if (isBearerToken) {
            reqBuilder.header("Authorization", "Bearer $trimmedKey")
        }

        return try {
            okHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) return null
                val jsonText = response.body?.string() ?: return null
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
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun readCatalogArray(
        reader: JsonReader,
        defaultMediaType: String?,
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
            val entity = readCatalogObject(reader, defaultMediaType)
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

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "tmdbId", "tmdb_id", "id" -> tmdbId = reader.readIntSafe()
                "mediaType", "media_type", "type", "t" -> {
                    val raw = reader.readStringSafe().uppercase(Locale.US)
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

    private fun isGzip(buffered: BufferedInputStream): Boolean {
        buffered.mark(2)
        val b1 = buffered.read()
        val b2 = buffered.read()
        buffered.reset()
        return b1 == 0x1F && b2 == 0x8B
    }

    companion object {
        private const val TAG = "TmdbSnapshotClient"
        const val DEFAULT_BATCH_SIZE = 500
    }
}

private fun JsonReader.readStringSafe(): String {
    return when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            ""
        }
        JsonToken.STRING, JsonToken.NUMBER -> nextString().orEmpty()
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
        JsonToken.STRING -> nextString().orEmpty()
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
