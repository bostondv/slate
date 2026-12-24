package com.slate.tv.data.sync

import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.TraktStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TraktDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
)

data class TraktToken(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Int,
    val createdAtSeconds: Long,
    val scope: String = "public",
)

sealed class TraktTokenPollResult {
    data class Authorized(val token: TraktToken) : TraktTokenPollResult()
    data object Pending : TraktTokenPollResult()
    data object SlowDown : TraktTokenPollResult()
    data class ExpiredOrDenied(val httpCode: Int, val reason: String) : TraktTokenPollResult()
    data class Error(val message: String) : TraktTokenPollResult()
}

data class TraktHistoryEntry(
    val mediaType: MediaType,
    val tmdbId: Int,
    val title: String,
    val year: Int = 0,
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    val watchedAtIso: String = "",
)

/**
 * Optional Trakt.tv API v2 client using Device-Code OAuth and two-way scrobble/history sync.
 * Credentials (`clientId`, `clientSecret`) are strictly runtime-supplied and never hardcoded.
 */
class TraktClient(
    private val okHttpClient: OkHttpClient = defaultClient(),
    clientId: String = "",
    clientSecret: String = "",
    baseUrl: String = DEFAULT_BASE_URL,
) {
    private val baseUrlNormalized: String = baseUrl.trimEnd('/')

    @Volatile
    private var runtimeClientId: String = clientId.trim()

    @Volatile
    private var runtimeClientSecret: String = clientSecret.trim()

    val isConfigured: Boolean
        get() = runtimeClientId.isNotBlank() && runtimeClientSecret.isNotBlank()

    /**
     * Updates Trakt OAuth application credentials at runtime.
     */
    fun configure(clientId: String, clientSecret: String) {
        runtimeClientId = clientId.trim()
        runtimeClientSecret = clientSecret.trim()
    }

    /**
     * Builds the UI-facing [TraktStatus] for the current configuration and link state.
     * Always returns `TraktStatus(isConfigured = false)` when runtime keys are empty.
     */
    fun getStatus(
        accessToken: String = "",
        username: String = "",
        pendingCode: TraktDeviceCode? = null,
    ): TraktStatus {
        if (!isConfigured) {
            return TraktStatus(isConfigured = false)
        }
        val linked = accessToken.isNotBlank()
        return TraktStatus(
            isConfigured = true,
            isLinked = linked,
            username = if (linked) username else "",
            pendingUserCode = if (linked) "" else pendingCode?.userCode.orEmpty(),
            verificationUrl = if (linked) "" else pendingCode?.verificationUrl.orEmpty(),
        )
    }

    /**
     * `POST /oauth/device/code` — requests a short user code and verification URL for TV login.
     * Returns `null` when client credentials are not configured or the request fails.
     */
    suspend fun requestDeviceCode(): TraktDeviceCode? = withContext(Dispatchers.IO) {
        val cid = runtimeClientId
        if (!isConfigured) return@withContext null

        val bodyJson = JSONObject().put("client_id", cid).toString()
        val request = baseRequestBuilder("$baseUrlNormalized/oauth/device/code", cid)
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val raw = response.body?.string().orEmpty()
                if (raw.isBlank()) return@use null
                val json = JSONObject(raw)
                val deviceCode = json.optString("device_code", "")
                val userCode = json.optString("user_code", "")
                val verificationUrl = json.optString("verification_url", "")
                if (deviceCode.isBlank() || userCode.isBlank() || verificationUrl.isBlank()) {
                    return@use null
                }
                TraktDeviceCode(
                    deviceCode = deviceCode,
                    userCode = userCode,
                    verificationUrl = verificationUrl,
                    expiresInSeconds = json.optInt("expires_in", 600),
                    intervalSeconds = json.optInt("interval", 5).coerceAtLeast(1),
                )
            }
        }.getOrNull()
    }

    /**
     * `POST /oauth/device/token` — polls Trakt for OAuth access/refresh tokens once the user
     * enters the device code on their phone/browser.
     */
    suspend fun pollDeviceToken(deviceCode: String): TraktTokenPollResult = withContext(Dispatchers.IO) {
        val cid = runtimeClientId
        val secret = runtimeClientSecret
        if (!isConfigured) {
            return@withContext TraktTokenPollResult.Error("Trakt client credentials are not configured.")
        }
        if (deviceCode.isBlank()) {
            return@withContext TraktTokenPollResult.Error("Device code must not be blank.")
        }

        val bodyJson = JSONObject()
            .put("code", deviceCode)
            .put("client_id", cid)
            .put("client_secret", secret)
            .toString()

        val request = baseRequestBuilder("$baseUrlNormalized/oauth/device/token", cid)
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            okHttpClient.newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> {
                        val raw = response.body?.string().orEmpty()
                        val json = JSONObject(raw)
                        val accessToken = json.optString("access_token", "")
                        if (accessToken.isBlank()) {
                            TraktTokenPollResult.Error("Missing access_token in Trakt response.")
                        } else {
                            TraktTokenPollResult.Authorized(
                                TraktToken(
                                    accessToken = accessToken,
                                    refreshToken = json.optString("refresh_token", ""),
                                    expiresInSeconds = json.optInt("expires_in", 0),
                                    createdAtSeconds = json.optLong("created_at", 0L),
                                    scope = json.optString("scope", "public"),
                                ),
                            )
                        }
                    }
                    400 -> TraktTokenPollResult.Pending
                    429 -> TraktTokenPollResult.SlowDown
                    404, 410, 418 -> TraktTokenPollResult.ExpiredOrDenied(
                        httpCode = response.code,
                        reason = when (response.code) {
                            404 -> "Invalid device code"
                            410 -> "Device code expired"
                            else -> "User denied authorization"
                        },
                    )
                    else -> TraktTokenPollResult.Error("HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            TraktTokenPollResult.Error(e.message ?: "Network error polling Trakt token")
        }
    }

    /**
     * `GET /users/me` — retrieves the linked Trakt username for display in Settings.
     */
    suspend fun fetchUsername(accessToken: String): String? = withContext(Dispatchers.IO) {
        val cid = runtimeClientId
        if (!isConfigured || accessToken.isBlank()) return@withContext null

        val request = baseRequestBuilder("$baseUrlNormalized/users/me", cid, accessToken)
            .get()
            .build()

        runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val raw = response.body?.string().orEmpty()
                if (raw.isBlank()) return@use null
                JSONObject(raw).optString("username", "").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    /**
     * `POST /scrobble/stop` — pushes playback progress (`0f..100f`) to Trakt.
     * Progress >= 80% marks the movie or episode as watched on Trakt.
     */
    suspend fun scrobbleStop(
        accessToken: String,
        mediaType: MediaType,
        tmdbId: Int,
        progressPercent: Float,
        seasonNumber: Int = 0,
        episodeNumber: Int = 0,
    ): Boolean = withContext(Dispatchers.IO) {
        val cid = runtimeClientId
        if (!isConfigured || accessToken.isBlank() || !CatalogSource.isTmdbId(tmdbId)) return@withContext false

        val clampedProgress = progressPercent.coerceIn(0f, 100f).toDouble()
        val payload = when (mediaType) {
            MediaType.MOVIE -> JSONObject()
                .put("movie", JSONObject().put("ids", JSONObject().put("tmdb", tmdbId)))
                .put("progress", clampedProgress)
            MediaType.SERIES -> {
                if (seasonNumber <= 0 || episodeNumber <= 0) return@withContext false
                JSONObject()
                    .put("show", JSONObject().put("ids", JSONObject().put("tmdb", tmdbId)))
                    .put(
                        "episode",
                        JSONObject()
                            .put("season", seasonNumber)
                            .put("number", episodeNumber),
                    )
                    .put("progress", clampedProgress)
            }
            MediaType.LIVE_TV -> return@withContext false
        }

        val request = baseRequestBuilder("$baseUrlNormalized/scrobble/stop", cid, accessToken)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        runCatching {
            okHttpClient.newCall(request).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /**
     * `GET /sync/history/movies` — fetches recently watched movies with TMDB IDs.
     */
    suspend fun getWatchedMovies(
        accessToken: String,
        page: Int = 1,
        limit: Int = 100,
    ): List<TraktHistoryEntry> = fetchHistory(
        endpointPath = "sync/history/movies",
        mediaType = MediaType.MOVIE,
        accessToken = accessToken,
        page = page,
        limit = limit,
    )

    /**
     * `GET /sync/history/shows` — fetches recently watched show episodes with show TMDB IDs.
     */
    suspend fun getWatchedShows(
        accessToken: String,
        page: Int = 1,
        limit: Int = 100,
    ): List<TraktHistoryEntry> = fetchHistory(
        endpointPath = "sync/history/shows",
        mediaType = MediaType.SERIES,
        accessToken = accessToken,
        page = page,
        limit = limit,
    )

    private suspend fun fetchHistory(
        endpointPath: String,
        mediaType: MediaType,
        accessToken: String,
        page: Int,
        limit: Int,
    ): List<TraktHistoryEntry> = withContext(Dispatchers.IO) {
        val cid = runtimeClientId
        if (!isConfigured || accessToken.isBlank()) return@withContext emptyList()

        val safePage = page.coerceAtLeast(1)
        val safeLimit = limit.coerceIn(1, 500)
        val url = "$baseUrlNormalized/$endpointPath?page=$safePage&limit=$safeLimit"
        val request = baseRequestBuilder(url, cid, accessToken).get().build()

        runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                val raw = response.body?.string().orEmpty()
                if (raw.isBlank()) return@use emptyList()
                parseHistoryArray(JSONArray(raw), mediaType)
            }
        }.getOrDefault(emptyList())
    }

    private fun parseHistoryArray(array: JSONArray, mediaType: MediaType): List<TraktHistoryEntry> {
        val results = ArrayList<TraktHistoryEntry>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val watchedAt = item.optString("watched_at", "")
            when (mediaType) {
                MediaType.MOVIE -> {
                    val movie = item.optJSONObject("movie") ?: continue
                    val tmdbId = movie.optJSONObject("ids")?.optInt("tmdb", 0) ?: 0
                    if (tmdbId <= 0) continue
                    results.add(
                        TraktHistoryEntry(
                            mediaType = MediaType.MOVIE,
                            tmdbId = tmdbId,
                            title = movie.optString("title", ""),
                            year = movie.optInt("year", 0),
                            watchedAtIso = watchedAt,
                        ),
                    )
                }
                MediaType.SERIES -> {
                    val show = item.optJSONObject("show") ?: continue
                    val tmdbId = show.optJSONObject("ids")?.optInt("tmdb", 0) ?: 0
                    if (tmdbId <= 0) continue
                    val episode = item.optJSONObject("episode")
                    results.add(
                        TraktHistoryEntry(
                            mediaType = MediaType.SERIES,
                            tmdbId = tmdbId,
                            title = show.optString("title", ""),
                            year = show.optInt("year", 0),
                            seasonNumber = episode?.optInt("season", 0) ?: 0,
                            episodeNumber = episode?.optInt("number", 0) ?: 0,
                            watchedAtIso = watchedAt,
                        ),
                    )
                }
                MediaType.LIVE_TV -> Unit
            }
        }
        return results
    }

    private fun baseRequestBuilder(
        url: String,
        clientId: String,
        accessToken: String? = null,
    ): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("trakt-api-version", TRAKT_API_VERSION)
            .header("trakt-api-key", clientId)
        if (!accessToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $accessToken")
        }
        return builder
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.trakt.tv"
        private const val TRAKT_API_VERSION = "2"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
