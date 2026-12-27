package com.slate.tv.data.remote

import com.slate.tv.core.HttpUrl.Companion.toHttpUrl
import com.slate.tv.core.JSONObject
import com.slate.tv.core.asSource
import com.slate.tv.core.ioDispatcher
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.MediaType
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.Source

data class ExternalSubtitleResult(
    val fileId: Int,
    val fileName: String,
    val language: String,
    val releaseName: String,
    val downloadCount: Int,
    val hearingImpaired: Boolean,
    val rating: Float,
    /** Path served by Slate's cached subtitle proxy (`/subtitle/...`). */
    val downloadPath: String = "",
)

/**
 * Fetches online subtitles through Slate's cached SubDL proxy (`account.getslate.fyi/v1/subtitles`).
 * Requires no user account or API key on the TV.
 */
class SubtitleClient(
    private val http: HttpClient,
    private val proxyHostProvider: () -> String,
) {
    suspend fun search(
        tmdbId: Int?,
        query: String,
        mediaType: MediaType,
        seasonNumber: Int = 0,
        episodeNumber: Int = 0,
        language: String = "en",
    ): List<ExternalSubtitleResult> = withContext(ioDispatcher) {
        val proxyHost = proxyHostProvider().trim().trimEnd('/')
        if (proxyHost.isEmpty()) {
            throw IllegalStateException("Subtitle search is not available in this build.")
        }

        val urlBuilder = "$proxyHost/v1/subtitles/search".toHttpUrl().newBuilder()
        if (tmdbId != null && CatalogSource.isTmdbId(tmdbId)) {
            urlBuilder.addQueryParameter("tmdb_id", tmdbId.toString())
        } else {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) return@withContext emptyList()
            urlBuilder.addQueryParameter("query", cleanQuery)
        }
        urlBuilder.addQueryParameter("type", if (mediaType == MediaType.SERIES) "episode" else "movie")
        if (mediaType == MediaType.SERIES) {
            if (seasonNumber > 0) urlBuilder.addQueryParameter("season", seasonNumber.toString())
            if (episodeNumber > 0) urlBuilder.addQueryParameter("episode", episodeNumber.toString())
        }
        val cleanLang = language.trim().lowercase()
        if (cleanLang.isNotEmpty()) urlBuilder.addQueryParameter("languages", cleanLang)

        http.prepareGet(urlBuilder.build().toString()) {
            header("User-Agent", USER_AGENT)
            header("Accept", "application/json")
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw IOException("Subtitle search failed (HTTP ${response.status.value})")
            }
            parseSearchResponse(response.bodyAsText())
        }
    }

    /** Hands the subtitle file at [downloadPath] to [read]. */
    suspend fun <T> download(downloadPath: String, read: suspend (Source) -> T): T = withContext(ioDispatcher) {
        val proxyHost = proxyHostProvider().trim().trimEnd('/')
        if (proxyHost.isEmpty() || downloadPath.isBlank()) {
            throw IllegalStateException("Subtitle download is not available.")
        }
        val url = "$proxyHost/v1/subtitles/download".toHttpUrl().newBuilder()
            .addQueryParameter("url", downloadPath)
            .build()
        http.prepareGet(url.toString()) { header("User-Agent", USER_AGENT) }.execute { response ->
            if (!response.status.isSuccess()) {
                throw IOException("Subtitle download failed (HTTP ${response.status.value})")
            }
            read(response.bodyAsChannel().asSource())
        }
    }

    companion object {
        private const val MAX_PER_LANGUAGE = 12
        private const val USER_AGENT = "SLATE-TV v1.0"
        private val SAFE_NAME_REGEX = Regex("[^a-zA-Z0-9._-]")

        fun parseSearchResponse(jsonText: String): List<ExternalSubtitleResult> {
            if (jsonText.isBlank()) return emptyList()
            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
            val data = root.optJSONArray("data") ?: return emptyList()
            val results = ArrayList<ExternalSubtitleResult>(data.length())
            val seen = HashSet<Int>()
            for (i in 0 until data.length()) {
                val entry = data.optJSONObject(i) ?: continue
                val fileId = entry.optInt("file_id", 0)
                val url = entry.optString("url", "").trim()
                if (fileId <= 0 || url.isEmpty() || !seen.add(fileId)) continue
                val fileName = entry.optString("file_name", "").trim().ifEmpty { "subtitle_$fileId.srt" }
                results.add(
                    ExternalSubtitleResult(
                        fileId = fileId,
                        fileName = fileName,
                        language = entry.optString("language", "en").trim().ifEmpty { "en" },
                        releaseName = entry.optString("release_name", "").trim().ifEmpty { fileName },
                        downloadCount = entry.optInt("download_count", 0).coerceAtLeast(0),
                        hearingImpaired = entry.optBoolean("hearing_impaired", false),
                        rating = entry.optDouble("rating", 0.0).toFloat().coerceAtLeast(0f),
                        downloadPath = url,
                    ),
                )
            }
            return results.groupBy { it.language }.values.flatMap { it.take(MAX_PER_LANGUAGE) }
        }

        fun sanitizeFileName(fileId: Int, rawFileName: String): String {
            val cleaned = rawFileName.trim().substringAfterLast('/').substringAfterLast('\\')
                .replace(SAFE_NAME_REGEX, "_")
                .ifBlank { "sub_$fileId.srt" }
            val withExt = if (
                cleaned.endsWith(".srt", ignoreCase = true) ||
                cleaned.endsWith(".vtt", ignoreCase = true)
            ) {
                cleaned
            } else {
                "$cleaned.srt"
            }
            return "${fileId}_$withExt"
        }
    }
}
