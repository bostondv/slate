package com.slate.tv.data.remote

import com.slate.tv.BuildConfig
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.SkipSegment
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Where an episode's recap and intro are, from IntroDB (introdb.app, reads need no key). It knows shows by
 * IMDb id, which the catalogue or TMDB supplies. It is told the show and episode number, nothing about the viewer.
 */
class SkipTimesClient(
    client: OkHttpClient,
    private val tmdbKey: String = BuildConfig.TMDB_API_KEY,
    private val tmdb: HttpUrl = "https://api.themoviedb.org/3/".toHttpUrl(),
    private val introDb: HttpUrl = "https://api.introdb.app/segments".toHttpUrl(),
) {
    private val http = client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
    private val imdbIds = ConcurrentHashMap<Int, String>()

    /** Empty when unknown or on any failure: the episode simply plays without the button. */
    suspend fun segments(tmdbId: Int, season: Int, episode: Int, knownImdbId: String = ""): List<SkipSegment> = withContext(Dispatchers.IO) {
        if (season <= 0 || episode <= 0) return@withContext emptyList()
        try {
            val imdbId = knownImdbId.takeIf { IMDB_ID.matches(it) }
                ?: imdbIds[tmdbId]
                ?: imdbId(tmdbId)?.also { imdbIds[tmdbId] = it }
                ?: return@withContext emptyList()
            val url = introDb.newBuilder()
                .addQueryParameter("imdb_id", imdbId)
                .addQueryParameter("season", season.toString())
                .addQueryParameter("episode", episode.toString())
                .build()
            get(Request.Builder().url(url))?.let(::parse).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun imdbId(tmdbId: Int): String? {
        val key = tmdbKey.trim()
        if (key.isEmpty() || !CatalogSource.isTmdbId(tmdbId)) return null
        val bearer = key.contains('.') || key.length > 48
        val url = tmdb.newBuilder().addPathSegments("tv/$tmdbId/external_ids")
            .apply { if (!bearer) addQueryParameter("api_key", key) }
            .build()
        val body = get(Request.Builder().url(url).apply { if (bearer) header("Authorization", "Bearer $key") })
        return body?.optString("imdb_id")?.takeIf { IMDB_ID.matches(it) }
    }

    private fun get(request: Request.Builder): JSONObject? =
        http.newCall(request.header("User-Agent", "Slate").build()).execute().use { response ->
            val source = response.body?.source()
            if (!response.isSuccessful || source == null || source.request(MAX_BYTES + 1)) null else JSONObject(source.readUtf8())
        }

    companion object {
        private const val MAX_BYTES = 65_536L
        private const val MIN_MS = 5_000L
        private const val MAX_MS = 5 * 60_000L
        private val IMDB_ID = Regex("""tt\d{5,12}""")

        /** Drops anything too short to be worth a press or too long to be an intro. */
        internal fun parse(body: JSONObject): List<SkipSegment> = listOf("recap" to "Skip recap", "intro" to "Skip intro")
            .mapNotNull { (name, label) ->
                val part = body.optJSONObject(name) ?: return@mapNotNull null
                val start = part.optLong("start_ms", -1)
                val end = part.optLong("end_ms", -1)
                SkipSegment(label, start, end).takeIf { start >= 0 && end - start in MIN_MS..MAX_MS }
            }
            .sortedBy { it.startMs }
    }
}
