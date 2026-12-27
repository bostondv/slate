package com.slate.tv.data.remote

import com.slate.tv.core.platformHttpClient
import io.ktor.client.HttpClient
import io.ktor.http.HeadersBuilder

/** An Emby server's HTTP API: Jellyfin's, signed with Emby's own headers. Emby has no Quick Connect. */
class EmbyClient(
    http: HttpClient = platformHttpClient(15_000, 90_000, 240_000),
    deviceId: String = "slate-tv",
    version: String = "1.0",
) : JellyfinClient(http, deviceId, version) {

    override fun HeadersBuilder.authorize(token: String?) {
        append("X-Emby-Authorization", "Emby $clientInfo")
        if (token != null) append("X-Emby-Token", token)
    }
}
