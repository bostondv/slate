package com.slate.tv.data.remote

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class PlexSection(val key: String, val type: String, val title: String)

/**
 * A Plex Media Server's HTTP API. The token travels in a header, so API addresses are safe to fail with;
 * only [authenticatedUrl], for the player and image loader, puts it in the address.
 */
class PlexClient(
    private val http: OkHttpClient = XtreamClient.defaultClient(),
    private val clientIdentifier: String = "slate-tv",
) {
    /** Watch state is asked for as playback starts, which must not hang on a sleeping server. */
    private val quickHttp by lazy { http.newBuilder().callTimeout(QUICK_TIMEOUT_MS, TimeUnit.MILLISECONDS).build() }

    suspend fun machineIdentifier(baseUrl: String, token: String): String =
        container(baseUrl, token, "identity").optString("machineIdentifier")

    suspend fun sections(baseUrl: String, token: String): List<PlexSection> =
        container(baseUrl, token, "library/sections").optJSONArray("Directory").objects().map {
            PlexSection(it.getString("key"), it.optString("type"), it.optString("title"))
        }

    /** Every movie or show of a section, with its external ids. Throws rather than return part of it. */
    suspend fun sectionItems(baseUrl: String, token: String, sectionKey: String): List<JSONObject> {
        val items = ArrayList<JSONObject>()
        while (true) {
            val page = container(
                baseUrl,
                token,
                "library/sections/$sectionKey/all",
                mapOf(
                    "includeGuids" to "1",
                    "X-Plex-Container-Start" to items.size.toString(),
                    "X-Plex-Container-Size" to PAGE_SIZE.toString(),
                ),
            )
            val batch = page.optJSONArray("Metadata").objects()
            items.addAll(batch)
            val total = page.optInt("totalSize", items.size)
            if (items.size >= total) return items
            if (batch.isEmpty()) throw IOException("Plex library listing ended early")
        }
    }

    suspend fun episodes(baseUrl: String, token: String, showRatingKey: String): List<JSONObject> =
        container(baseUrl, token, "library/metadata/$showRatingKey/allLeaves").optJSONArray("Metadata").objects()

    suspend fun metadata(baseUrl: String, token: String, ratingKey: String): JSONObject? =
        container(baseUrl, token, "library/metadata/$ratingKey", client = quickHttp)
            .optJSONArray("Metadata").objects().firstOrNull()

    suspend fun timeline(baseUrl: String, token: String, ratingKey: String, positionMs: Long, durationMs: Long) {
        call(
            baseUrl,
            token,
            ":/timeline",
            mapOf(
                "ratingKey" to ratingKey,
                "key" to "/library/metadata/$ratingKey",
                "identifier" to LIBRARY_PLUGIN,
                "state" to "playing",
                "time" to positionMs.toString(),
                "duration" to durationMs.toString(),
            ),
        )
    }

    suspend fun setWatched(baseUrl: String, token: String, ratingKey: String, watched: Boolean) {
        call(
            baseUrl,
            token,
            if (watched) ":/scrobble" else ":/unscrobble",
            mapOf("key" to ratingKey, "identifier" to LIBRARY_PLUGIN),
        )
    }

    /** [path] (a part or artwork key, such as `/library/parts/…`) as an address that needs no headers. */
    fun authenticatedUrl(baseUrl: String, token: String, path: String): String =
        url(baseUrl, path.removePrefix("/")).newBuilder().addQueryParameter("X-Plex-Token", token).build().toString()

    private fun url(baseUrl: String, path: String): HttpUrl = "${baseUrl.trimEnd('/')}/$path".toHttpUrl()

    private suspend fun container(
        baseUrl: String,
        token: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        client: OkHttpClient = http,
    ): JSONObject = JSONObject(call(baseUrl, token, path, query, client)).getJSONObject("MediaContainer")

    private suspend fun call(
        baseUrl: String,
        token: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        client: OkHttpClient = http,
    ): String = withContext(Dispatchers.IO) {
        val address = url(baseUrl, path).newBuilder()
        query.forEach { (name, value) -> address.addQueryParameter(name, value) }
        val request = Request.Builder()
            .url(address.build())
            .header("Accept", "application/json")
            .header("X-Plex-Token", token)
            .header("X-Plex-Client-Identifier", clientIdentifier)
            .header("X-Plex-Product", "SLATE")
            .header("X-Plex-Device-Name", "SLATE TV")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ProviderHttpException(response.code)
            response.body?.string().orEmpty()
        }
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else List(length()) { getJSONObject(it) }

    companion object {
        private const val PAGE_SIZE = 500
        private const val QUICK_TIMEOUT_MS = 3_000L
        private const val LIBRARY_PLUGIN = "com.plexapp.plugins.library"
        private const val DEFAULT_PORT = 32400

        /** What a person types, as a server address; a bare host gets Plex's own port. */
        fun normalizeUrl(input: String): String {
            val typed = input.trim().trimEnd('/')
            if (typed.isEmpty()) return ""
            val bare = "://" !in typed
            val parsed = (if (bare) "http://$typed" else typed).toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Not a server address")
            val portTyped = Regex(""":\d+(/|$)""").containsMatchIn(typed.substringAfter("://"))
            val withPort = if (bare && !portTyped) parsed.newBuilder().port(DEFAULT_PORT).build() else parsed
            return withPort.toString().trimEnd('/')
        }
    }
}
