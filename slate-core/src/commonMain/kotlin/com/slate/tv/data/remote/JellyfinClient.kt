package com.slate.tv.data.remote

import com.slate.tv.core.HttpUrl
import com.slate.tv.core.HttpUrl.Companion.toHttpUrl
import com.slate.tv.core.HttpUrl.Companion.toHttpUrlOrNull
import com.slate.tv.core.JSONArray
import com.slate.tv.core.JSONObject
import com.slate.tv.core.ioDispatcher
import com.slate.tv.core.platformHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.headers
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HeadersBuilder
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.withContext
import kotlinx.io.IOException

data class JellyfinSession(val token: String, val userId: String, val userName: String, val serverId: String)

data class JellyfinQuickConnect(val code: String, val secret: String)

/**
 * A Jellyfin server's HTTP API. The token travels in a header, so API addresses are safe to fail with;
 * only the player's stream and subtitle addresses carry it.
 * [EmbyClient] speaks the same API and differs only in how it signs its calls.
 */
open class JellyfinClient(
    private val http: HttpClient = platformHttpClient(15_000, 90_000, 240_000),
    protected val deviceId: String = "slate-tv",
    protected val version: String = "1.0",
) {
    suspend fun authenticate(baseUrl: String, username: String, password: String): JellyfinSession =
        session(
            post(baseUrl, null, "Users/AuthenticateByName", JSONObject().put("Username", username).put("Pw", password)),
        )

    suspend fun initiateQuickConnect(baseUrl: String): JellyfinQuickConnect {
        val result = JSONObject(post(baseUrl, null, "QuickConnect/Initiate", null))
        return JellyfinQuickConnect(result.getString("Code"), result.getString("Secret"))
    }

    /** Whether the code has been entered on the server by a signed-in user. */
    suspend fun quickConnectApproved(baseUrl: String, secret: String): Boolean =
        JSONObject(get(baseUrl, null, "QuickConnect/Connect", mapOf("secret" to secret))).optBoolean("Authenticated")

    suspend fun authenticateWithQuickConnect(baseUrl: String, secret: String): JellyfinSession =
        session(post(baseUrl, null, "Users/AuthenticateWithQuickConnect", JSONObject().put("Secret", secret)))

    suspend fun views(baseUrl: String, token: String, userId: String): List<JSONObject> =
        items(get(baseUrl, token, "Users/$userId/Views"))

    /** Every movie and series of a library. Throws rather than return part of it. */
    suspend fun libraryItems(baseUrl: String, token: String, userId: String, viewId: String): List<JSONObject> {
        val all = ArrayList<JSONObject>()
        while (true) {
            val page = JSONObject(
                get(
                    baseUrl,
                    token,
                    "Users/$userId/Items",
                    mapOf(
                        "ParentId" to viewId,
                        "IncludeItemTypes" to "Movie,Series",
                        "Recursive" to "true",
                        "Fields" to "ProviderIds,MediaSources,Overview,Genres,DateCreated",
                        "StartIndex" to all.size.toString(),
                        "Limit" to PAGE_SIZE.toString(),
                    ),
                ),
            )
            val batch = page.optJSONArray("Items").objects()
            all.addAll(batch)
            if (all.size >= page.optInt("TotalRecordCount", all.size)) return all
            if (batch.isEmpty()) throw IOException("The server's library listing ended early")
        }
    }

    suspend fun episodes(baseUrl: String, token: String, userId: String, seriesId: String): List<JSONObject> =
        items(
            get(
                baseUrl,
                token,
                "Shows/$seriesId/Episodes",
                mapOf("userId" to userId, "Fields" to "MediaSources,Overview"),
            ),
        )

    suspend fun item(baseUrl: String, token: String, userId: String, itemId: String): JSONObject =
        JSONObject(get(baseUrl, token, "Users/$userId/Items/$itemId", quick = true))

    /** Empty when the server has no Live TV, or this user may not watch it. */
    suspend fun liveChannels(baseUrl: String, token: String, userId: String): List<JSONObject> =
        try {
            items(get(baseUrl, token, "LiveTv/Channels", mapOf("userId" to userId)))
        } catch (e: ProviderHttpException) {
            if (e.code == 403 || e.code == 404) emptyList() else throw e
        }

    /** Opens a tuner for [channelId]; the answer says where to stream from and what to close. */
    suspend fun openLiveStream(baseUrl: String, token: String, userId: String, channelId: String): JSONObject {
        val profile = JSONObject()
            .put("DirectPlayProfiles", JSONArray().put(JSONObject().put("Type", "Video")))
            .put(
                "TranscodingProfiles",
                JSONArray().put(
                    JSONObject()
                        .put("Type", "Video")
                        .put("Protocol", "hls")
                        .put("Container", "ts")
                        .put("VideoCodec", "h264")
                        .put("AudioCodec", "aac,mp3,ac3"),
                ),
            )
        return JSONObject(
            post(
                baseUrl,
                token,
                "Items/$channelId/PlaybackInfo",
                JSONObject().put("UserId", userId).put("DeviceProfile", profile),
                mapOf("userId" to userId, "AutoOpenLiveStream" to "true", "IsPlayback" to "true"),
            ),
        )
    }

    suspend fun closeLiveStream(baseUrl: String, token: String, liveStreamId: String) {
        post(baseUrl, token, "LiveStreams/Close", null, mapOf("liveStreamId" to liveStreamId))
    }

    /** [event] is "" as playback starts, "Progress" during it and "Stopped" at its end. */
    suspend fun reportPlayback(baseUrl: String, token: String, itemId: String, positionMs: Long, event: String) {
        val path = if (event.isEmpty()) "Sessions/Playing" else "Sessions/Playing/$event"
        val body = JSONObject()
            .put("ItemId", itemId)
            .put("PositionTicks", positionMs * TICKS_PER_MS)
            .put("CanSeek", true)
            .put("PlayMethod", "DirectPlay")
        post(baseUrl, token, path, body)
    }

    suspend fun setPlayed(baseUrl: String, token: String, userId: String, itemId: String, played: Boolean) {
        val path = "Users/$userId/PlayedItems/$itemId"
        call(baseUrl, token, path) {
            if (played) {
                method = HttpMethod.Post
                setBody(ByteArrayContent(ByteArray(0)))
            } else {
                method = HttpMethod.Delete
            }
        }
    }

    /** `/Videos/{id}/stream` as an address the player needs no headers for. */
    fun streamUrl(baseUrl: String, token: String, itemId: String, mediaSourceId: String, liveStreamId: String = ""): String =
        url(baseUrl, "Videos/$itemId/stream").newBuilder()
            .addQueryParameter("static", "true")
            .apply {
                if (mediaSourceId.isNotEmpty()) addQueryParameter("mediaSourceId", mediaSourceId)
                if (liveStreamId.isNotEmpty()) addQueryParameter("liveStreamId", liveStreamId)
            }
            .addQueryParameter("api_key", token)
            .build()
            .toString()

    fun subtitleUrl(
        baseUrl: String,
        token: String,
        itemId: String,
        mediaSourceId: String,
        index: Int,
        format: String,
    ): String = url(baseUrl, "Videos/$itemId/$mediaSourceId/Subtitles/$index/Stream.$format").newBuilder()
        .addQueryParameter("api_key", token)
        .build()
        .toString()

    /** Jellyfin serves artwork without signing in, so no token is stored with it. */
    fun imageUrl(baseUrl: String, itemId: String, type: String, tag: String): String =
        url(baseUrl, "Items/$itemId/Images/$type").newBuilder().addQueryParameter("tag", tag).build().toString()

    private fun url(baseUrl: String, path: String): HttpUrl = "${baseUrl.trimEnd('/')}/$path".toHttpUrl()

    private fun items(body: String): List<JSONObject> = JSONObject(body).optJSONArray("Items").objects()

    private fun session(body: String): JellyfinSession {
        val result = JSONObject(body)
        val user = result.getJSONObject("User")
        return JellyfinSession(
            token = result.getString("AccessToken"),
            userId = user.getString("Id"),
            userName = user.optString("Name"),
            serverId = result.optString("ServerId"),
        )
    }

    private suspend fun get(
        baseUrl: String,
        token: String?,
        path: String,
        query: Map<String, String> = emptyMap(),
        quick: Boolean = false,
    ): String = call(baseUrl, token, path, query) {
        // Watch state is asked for as playback starts, which must not hang on a sleeping server
        if (quick) timeout { requestTimeoutMillis = QUICK_TIMEOUT_MS }
    }

    private suspend fun post(
        baseUrl: String,
        token: String?,
        path: String,
        body: JSONObject?,
        query: Map<String, String> = emptyMap(),
    ): String {
        val payload = body?.let { ByteArrayContent(it.toString().encodeToByteArray(), JSON) }
            ?: ByteArrayContent(ByteArray(0))
        return call(baseUrl, token, path, query) {
            method = HttpMethod.Post
            setBody(payload)
        }
    }

    private suspend fun call(
        baseUrl: String,
        token: String?,
        path: String,
        query: Map<String, String> = emptyMap(),
        configure: HttpRequestBuilder.() -> Unit,
    ): String = withContext(ioDispatcher) {
        val address = url(baseUrl, path).newBuilder()
        query.forEach { (name, value) -> address.addQueryParameter(name, value) }
        val response = http.request(address.build().toString()) {
            header("Accept", "application/json")
            headers { authorize(token) }
            configure()
        }
        if (!response.status.isSuccess()) throw ProviderHttpException(response.status.value)
        response.bodyAsText()
    }

    protected val clientInfo: String
        get() = "Client=\"SLATE\", Device=\"SLATE TV\", DeviceId=\"$deviceId\", Version=\"$version\""

    /** Says who is calling; [token] is null while signing in. */
    protected open fun HeadersBuilder.authorize(token: String?) {
        append("Authorization", "MediaBrowser $clientInfo" + token?.let { ", Token=\"$it\"" }.orEmpty())
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else List(length()) { getJSONObject(it) }

    companion object {
        const val TICKS_PER_MS = 10_000L
        private const val PAGE_SIZE = 500
        private const val QUICK_TIMEOUT_MS = 3_000L
        private const val DEFAULT_PORT = 8096
        private val JSON = ContentType.Application.Json.withParameter("charset", "utf-8")

        /** What a person types, as a server address; a bare host gets Jellyfin's own port. */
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
