package com.slate.tv.data.remote

import okhttp3.OkHttpClient
import okhttp3.Request

/** An Emby server's HTTP API: Jellyfin's, signed with Emby's own headers. Emby has no Quick Connect. */
class EmbyClient(
    http: OkHttpClient = XtreamClient.defaultClient(),
    deviceId: String = "slate-tv",
    version: String = "1.0",
) : JellyfinClient(http, deviceId, version) {

    override fun Request.Builder.authorize(token: String?): Request.Builder {
        header("X-Emby-Authorization", "Emby $clientInfo")
        return if (token == null) this else header("X-Emby-Token", token)
    }
}
