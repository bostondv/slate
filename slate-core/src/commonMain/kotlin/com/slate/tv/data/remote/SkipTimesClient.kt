package com.slate.tv.data.remote

import com.slate.tv.core.HttpUrl
import com.slate.tv.core.HttpUrl.Companion.toHttpUrl
import com.slate.tv.core.JSONObject
import com.slate.tv.core.concurrentMap
import com.slate.tv.core.ioDispatcher
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.SkipSegment
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.io.readString

/**
 * Where an episode's recap and intro are, from IntroDB (introdb.app, reads need no key). It knows shows by
 * IMDb id, which the catalogue or TMDB supplies. It is told the show and episode number, nothing about the viewer.
 */
class SkipTimesClient(
    private val http: HttpClient,
    private val tmdbKey: String,
    private val tmdb: HttpUrl = "https://api.themoviedb.org/3/".toHttpUrl(),
    private val introDb: HttpUrl = "https://api.introdb.app/segments".toHttpUrl(),
) {
    private val imdbIds = concurrentMap<Int, String>()

    /** Empty when unknown or on any failure: the episode simply plays without the button. */
    suspend fun segments(tmdbId: Int, season: Int, episode: Int, knownImdbId: String = ""): List<SkipSegment> = withContext(ioDispatcher) {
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
            get(url)?.let(::parse).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun imdbId(tmdbId: Int): String? {
        val key = tmdbKey.trim()
        if (key.isEmpty() || !CatalogSource.isTmdbId(tmdbId)) return null
        val bearer = key.contains('.') || key.length > 48
        val url = tmdb.newBuilder().addPathSegments("tv/$tmdbId/external_ids")
            .apply { if (!bearer) addQueryParameter("api_key", key) }
            .build()
        val body = get(url, if (bearer) "Bearer $key" else null)
        return body?.optString("imdb_id")?.takeIf { IMDB_ID.matches(it) }
    }

    private suspend fun get(url: HttpUrl, authorization: String? = null): JSONObject? =
        http.prepareGet(url.toString()) {
            header("User-Agent", "Slate")
            if (authorization != null) header("Authorization", authorization)
            timeout { requestTimeoutMillis = 10_000 }
        }.execute { response ->
            if (!response.status.isSuccess()) return@execute null
            val body = response.bodyAsChannel().readRemaining(MAX_BYTES + 1).readString()
            if (body.encodeToByteArray().size > MAX_BYTES) null else JSONObject(body)
        }

    companion object {
        private const val MAX_BYTES = 65_536L
        private const val MIN_MS = 5_000L
        private const val MAX_MS = 5 * 60_000L
        private val IMDB_ID = Regex("""tt\d{5,12}""")

        /** Drops anything too short to be worth a press or too long to be an intro. */
        fun parse(body: JSONObject): List<SkipSegment> = listOf("recap" to "Skip recap", "intro" to "Skip intro")
            .mapNotNull { (name, label) ->
                val part = body.optJSONObject(name) ?: return@mapNotNull null
                val start = part.optLong("start_ms", -1)
                val end = part.optLong("end_ms", -1)
                SkipSegment(label, start, end).takeIf { start >= 0 && end - start in MIN_MS..MAX_MS }
            }
            .sortedBy { it.startMs }
    }
}
