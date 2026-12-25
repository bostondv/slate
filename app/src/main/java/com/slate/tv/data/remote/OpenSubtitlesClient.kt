package com.slate.tv.data.remote

import com.slate.tv.BuildConfig
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ExternalSubtitleResult(
    val fileId: Int,
    val fileName: String,
    val language: String,
    val releaseName: String,
    val downloadCount: Int,
    val hearingImpaired: Boolean,
    val rating: Float,
)

class OpenSubtitlesClient(
    private val okHttpClient: OkHttpClient = defaultClient(),
    private val apiKeyProvider: () -> String = { BuildConfig.OPENSUBTITLES_API_KEY },
    private val tokenProvider: () -> String? = { OpenSubtitlesAccount.current?.token },
) {
    private fun Request.Builder.signedIn() = apply {
        tokenProvider()?.let { header("Authorization", "Bearer $it") }
    }

    suspend fun search(
        tmdbId: Int?,
        query: String,
        mediaType: MediaType,
        seasonNumber: Int = 0,
        episodeNumber: Int = 0,
        language: String = "en",
    ): List<ExternalSubtitleResult> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            throw IllegalStateException("OpenSubtitles API key is not configured.")
        }

        val urlBuilder = SUBTITLES_URL.toHttpUrl().newBuilder()
        if (tmdbId != null && CatalogSource.isTmdbId(tmdbId)) {
            if (mediaType == MediaType.SERIES) {
                urlBuilder.addQueryParameter("parent_tmdb_id", tmdbId.toString())
                if (seasonNumber > 0) urlBuilder.addQueryParameter("season_number", seasonNumber.toString())
                if (episodeNumber > 0) urlBuilder.addQueryParameter("episode_number", episodeNumber.toString())
                if (seasonNumber > 0 && episodeNumber > 0) {
                    urlBuilder.addQueryParameter("type", "episode")
                }
            } else {
                urlBuilder.addQueryParameter("tmdb_id", tmdbId.toString())
                urlBuilder.addQueryParameter("type", "movie")
            }
        } else {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) return@withContext emptyList()
            urlBuilder.addQueryParameter("query", cleanQuery)
            if (mediaType == MediaType.SERIES) {
                if (seasonNumber > 0) urlBuilder.addQueryParameter("season_number", seasonNumber.toString())
                if (episodeNumber > 0) urlBuilder.addQueryParameter("episode_number", episodeNumber.toString())
            }
        }

        val cleanLang = language.trim().lowercase(Locale.US)
        if (cleanLang.isNotEmpty()) {
            urlBuilder.addQueryParameter("languages", cleanLang)
        }
        urlBuilder.addQueryParameter("order_by", "download_count")
        urlBuilder.addQueryParameter("order_direction", "desc")

        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("Api-Key", apiKey)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .signedIn()
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("OpenSubtitles search failed (HTTP ${response.code})")
            }
            val bodyText = response.body?.string().orEmpty()
            parseSearchResponse(bodyText)
        }
    }

    suspend fun downloadToCache(
        fileId: Int,
        fileName: String,
        cacheDir: File,
    ): File = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            throw IllegalStateException("OpenSubtitles API key is not configured.")
        }
        if (fileId <= 0) {
            throw IllegalArgumentException("Invalid OpenSubtitles file ID.")
        }
        // Downloads are counted against a daily limit, so one already here is used again
        val subtitlesDir = File(cacheDir, "subtitles").apply { mkdirs() }
        subtitlesDir.listFiles()?.firstOrNull { it.name.startsWith("${fileId}_") && it.length() > 0L }?.let { return@withContext it }

        val payload = JSONObject().put("file_id", fileId).toString()
        val postReq = Request.Builder()
            .url(DOWNLOAD_URL)
            .header("Api-Key", apiKey)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .signedIn()
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val (downloadLink, resolvedFileName) = okHttpClient.newCall(postReq).execute().use { response ->
            if (response.code == 401) {
                // The token expired; the person signs in again from the phone page
                OpenSubtitlesAccount.current?.signOut()
                throw IOException("Your OpenSubtitles sign-in has expired. Sign in again from your phone.")
            }
            if (!response.isSuccessful) {
                throw IOException("OpenSubtitles download request failed (HTTP ${response.code})")
            }
            val bodyText = response.body?.string().orEmpty()
            val json = JSONObject(bodyText)
            val link = json.optString("link", "").trim()
            if (link.isEmpty()) {
                throw IOException("OpenSubtitles did not return a download link.")
            }
            val remoteName = json.optString("file_name", "").trim()
            link to remoteName.ifBlank { fileName }
        }

        val safeName = sanitizeFileName(fileId, resolvedFileName)
        val targetFile = File(subtitlesDir, safeName)

        val fileReq = Request.Builder()
            .url(downloadLink)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        okHttpClient.newCall(fileReq).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Subtitle file download failed (HTTP ${response.code})")
            }
            val body = response.body ?: throw IOException("Empty subtitle file response.")
            // Under another name until it is whole, so a cut-off download is never reused
            val partial = File(subtitlesDir, "partial_$safeName")
            body.byteStream().use { input ->
                partial.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (!partial.renameTo(targetFile)) throw IOException("The subtitle file could not be saved.")
        }
        targetFile
    }

    companion object {
        private const val SUBTITLES_URL = "https://api.opensubtitles.com/api/v1/subtitles"
        private const val DOWNLOAD_URL = "https://api.opensubtitles.com/api/v1/download"
        private const val MAX_PER_LANGUAGE = 12
        private const val USER_AGENT = "SLATE-TV v1.0"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SAFE_NAME_REGEX = Regex("[^a-zA-Z0-9._-]")

        fun defaultClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        internal fun parseSearchResponse(jsonText: String): List<ExternalSubtitleResult> {
            if (jsonText.isBlank()) return emptyList()
            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
            val data = root.optJSONArray("data") ?: return emptyList()
            val results = ArrayList<ExternalSubtitleResult>(data.length())
            val seenFileIds = HashSet<Int>()

            for (i in 0 until data.length()) {
                val entry = data.optJSONObject(i) ?: continue
                val attrs = entry.optJSONObject("attributes") ?: continue
                val files = attrs.optJSONArray("files") ?: continue
                if (files.length() == 0) continue

                val firstFile = files.optJSONObject(0) ?: continue
                val fileId = firstFile.optInt("file_id", 0)
                if (fileId <= 0 || !seenFileIds.add(fileId)) continue

                val fileName = firstFile.optString("file_name", "").trim()
                    .ifEmpty { "subtitle_$fileId.srt" }
                val language = attrs.optString("language", "en").trim().ifEmpty { "en" }
                val releaseName = attrs.optString("release", "").trim().ifEmpty { fileName }
                val downloadCount = attrs.optInt("download_count", 0).coerceAtLeast(0)
                val hearingImpaired = attrs.optBoolean("hearing_impaired", false)
                val rating = when {
                    attrs.has("ratings") && !attrs.isNull("ratings") -> attrs.optDouble("ratings", 0.0).toFloat()
                    attrs.has("rating") && !attrs.isNull("rating") -> attrs.optDouble("rating", 0.0).toFloat()
                    else -> 0f
                }.coerceAtLeast(0f)

                results.add(
                    ExternalSubtitleResult(
                        fileId = fileId,
                        fileName = fileName,
                        language = language,
                        releaseName = releaseName,
                        downloadCount = downloadCount,
                        hearingImpaired = hearingImpaired,
                        rating = rating,
                    ),
                )
            }

            return results.sortedByDescending { it.downloadCount }.groupBy { it.language }.values.flatMap { it.take(MAX_PER_LANGUAGE) }
        }

        internal fun sanitizeFileName(fileId: Int, rawFileName: String): String {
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
