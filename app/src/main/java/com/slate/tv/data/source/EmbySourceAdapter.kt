package com.slate.tv.data.source

import com.slate.tv.data.remote.EmbyClient

/** Movies, series and Live TV of an Emby server, signed in by username and password. */
class EmbySourceAdapter(client: EmbyClient = EmbyClient()) : JellyfinSourceAdapter(client) {

    override val protocol = SourceProtocol.EMBY

    override val setupFields = listOf(
        SetupField(FIELD_URL, "Emby Server Address", placeholder = "http://192.168.1.50:8096"),
        SetupField(FIELD_USERNAME, "Username"),
        SetupField(FIELD_PASSWORD, "Password", type = "password", required = false),
    )

    override val missingUsername = "Enter a username"

    /** Emby has no Quick Connect. */
    override suspend fun beginPairing(fields: Map<String, String>): SetupPairing? = null
}
