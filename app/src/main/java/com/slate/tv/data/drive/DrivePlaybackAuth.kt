package com.slate.tv.data.drive

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/** Raised when a Drive playback request cannot obtain an access token. */
class DriveDisconnectedException(
    message: String = "Reconnect Google Drive to play this recording.",
) : IOException(message)

/**
 * Adds the Bearer `Authorization` header to Google Drive media playback requests
 * (`files/{id}?alt=media`), preserving HTTP Range headers for seeking and refreshing
 * the access token once on a 401 response.
 */
class DriveAuthInterceptor(
    private val apiBaseUrl: String,
    private val accessToken: suspend (forceRefresh: Boolean) -> String?,
) : Interceptor {
    private val baseUrl = apiBaseUrl.trimEnd('/').toHttpUrlOrNull()

    fun isDriveMediaUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return isDriveMediaRequest(parsed)
    }

    private fun isDriveMediaRequest(url: okhttp3.HttpUrl): Boolean {
        val base = baseUrl ?: return false
        if (url.scheme != base.scheme || url.host != base.host || url.port != base.port) return false
        val baseSegments = base.pathSegments.filter { it.isNotEmpty() }
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        if (segments.size != baseSegments.size + 4) return false
        if (segments.take(baseSegments.size) != baseSegments) return false
        val tail = segments.drop(baseSegments.size)
        return tail[0] == "drive" && tail[1] == "v3" && tail[2] == "files" &&
            url.queryParameter("alt") == "media"
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!isDriveMediaRequest(request.url)) return chain.proceed(request)

        val token = runBlocking { accessToken(false) }
            ?: throw DriveDisconnectedException()
        val response = chain.proceed(
            request.newBuilder()
                .header("Authorization", "Bearer $token")
                .build(),
        )
        if (response.code != 401) return response

        val refreshed = runBlocking { accessToken(true) }
            ?: return response
        response.close()
        return chain.proceed(
            request.newBuilder()
                .header("Authorization", "Bearer $refreshed")
                .build(),
        )
    }
}
