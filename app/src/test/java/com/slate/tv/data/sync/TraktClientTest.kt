package com.slate.tv.data.sync

import com.slate.tv.domain.MediaType
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktClientTest {

    @Test
    fun `unconfigured client returns TraktStatus with isConfigured false and avoids network`() = runTest {
        var networkCalled = false
        val client = TraktClient(
            okHttpClient = mockClient {
                networkCalled = true
                jsonResponse(it, 500, "{}")
            },
            clientId = "",
            clientSecret = "",
        )

        val status = client.getStatus(accessToken = "tok", username = "alice")
        assertFalse(status.isConfigured)
        assertFalse(status.isLinked)
        assertNull(client.requestDeviceCode())
        assertTrue(client.pollDeviceToken("code").let { it is TraktTokenPollResult.Error })
        assertFalse(client.scrobbleStop("tok", MediaType.MOVIE, 693134, 95f))
        assertTrue(client.getWatchedMovies("tok").isEmpty())
        assertTrue(client.getWatchedShows("tok").isEmpty())
        assertFalse(networkCalled)
    }

    @Test
    fun `device code oauth and scrobble and history endpoints work with runtime credentials`() = runTest {
        val capturedBodies = mutableMapOf<String, String>()
        val okHttp = mockClient { req ->
            val path = req.url.encodedPath
            val bodyBuf = Buffer()
            req.body?.writeTo(bodyBuf)
            capturedBodies[path] = bodyBuf.readUtf8()

            assertEquals("2", req.header("trakt-api-version"))
            assertEquals("runtime-id", req.header("trakt-api-key"))

            when (path) {
                "/oauth/device/code" -> jsonResponse(
                    req,
                    200,
                    """{"device_code":"dev123","user_code":"ABCD-1234","verification_url":"https://trakt.tv/activate","expires_in":600,"interval":5}""",
                )
                "/oauth/device/token" -> {
                    val parsed = JSONObject(capturedBodies[path]!!)
                    if (parsed.getString("code") == "pending") {
                        jsonResponse(req, 400, """{"error":"authorization_pending"}""")
                    } else {
                        assertEquals("runtime-secret", parsed.getString("client_secret"))
                        jsonResponse(
                            req,
                            200,
                            """{"access_token":"acc-xyz","refresh_token":"ref-xyz","expires_in":7776000,"created_at":1700000000,"scope":"public"}""",
                        )
                    }
                }
                "/scrobble/stop" -> {
                    assertEquals("Bearer acc-xyz", req.header("Authorization"))
                    jsonResponse(req, 201, """{"id":1,"action":"scrobble"}""")
                }
                "/sync/history/movies" -> jsonResponse(
                    req,
                    200,
                    """[{"watched_at":"2026-12-13T10:00:00Z","movie":{"title":"Dune: Part Two","year":2024,"ids":{"tmdb":693134}}}]""",
                )
                "/sync/history/shows" -> jsonResponse(
                    req,
                    200,
                    """[{"watched_at":"2026-12-13T11:00:00Z","episode":{"season":2,"number":5},"show":{"title":"Severance","year":2022,"ids":{"tmdb":95396}}}]""",
                )
                else -> jsonResponse(req, 404, "{}")
            }
        }

        val client = TraktClient(
            okHttpClient = okHttp,
            clientId = "runtime-id",
            clientSecret = "runtime-secret",
            baseUrl = "https://trakt.local",
        )

        val code = client.requestDeviceCode()!!
        assertEquals("ABCD-1234", code.userCode)
        assertEquals("https://trakt.tv/activate", code.verificationUrl)

        val pendingStatus = client.getStatus(pendingCode = code)
        assertTrue(pendingStatus.isConfigured)
        assertFalse(pendingStatus.isLinked)
        assertEquals("ABCD-1234", pendingStatus.pendingUserCode)

        assertTrue(client.pollDeviceToken("pending") is TraktTokenPollResult.Pending)
        val authorized = client.pollDeviceToken("dev123") as TraktTokenPollResult.Authorized
        assertEquals("acc-xyz", authorized.token.accessToken)

        assertTrue(client.scrobbleStop("acc-xyz", MediaType.MOVIE, 693134, 92.5f))
        assertTrue(client.scrobbleStop("acc-xyz", MediaType.SERIES, 95396, 98f, seasonNumber = 2, episodeNumber = 5))

        val movies = client.getWatchedMovies("acc-xyz")
        assertEquals(1, movies.size)
        assertEquals(693134, movies[0].tmdbId)
        assertEquals(MediaType.MOVIE, movies[0].mediaType)

        val shows = client.getWatchedShows("acc-xyz")
        assertEquals(1, shows.size)
        assertEquals(95396, shows[0].tmdbId)
        assertEquals(2, shows[0].seasonNumber)
        assertEquals(5, shows[0].episodeNumber)
    }

    private fun mockClient(handler: (okhttp3.Request) -> Response): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()
    }

    private fun jsonResponse(request: okhttp3.Request, code: Int, json: String): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }
}
