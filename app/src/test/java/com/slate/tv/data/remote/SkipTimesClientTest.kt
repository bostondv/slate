package com.slate.tv.data.remote

import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.SkipSegment
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import com.slate.tv.core.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SkipTimesClientTest {
    private val asked = mutableListOf<String>()
    private var times = ""
    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            asked += session.uri + "?" + session.queryParameterString.orEmpty()
            return when {
                session.uri.startsWith("/tv/7/") -> newFixedLengthResponse("""{"imdb_id":"tt0903747"}""")
                session.uri == "/segments" && times.isNotEmpty() -> newFixedLengthResponse(times)
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
            }
        }
    }
    private lateinit var client: SkipTimesClient

    @Before
    fun start() {
        server.start()
        val host = "http://127.0.0.1:${server.listeningPort}/"
        client = SkipTimesClient(OkHttpClient(), "key", host.toHttpUrl(), "${host}segments".toHttpUrl())
    }

    @After
    fun stop() = server.stop()

    @Test
    fun `recap and intro come back in order and the show is looked up once`() = runBlocking {
        times = """{"intro":{"start_ms":60000,"end_ms":95000},"recap":{"start_ms":0,"end_ms":50000},"outro":{"start_ms":9,"end_ms":99999}}"""
        val expected = listOf(SkipSegment("Skip recap", 0, 50_000), SkipSegment("Skip intro", 60_000, 95_000))
        assertEquals(expected, client.segments(7, 1, 2))
        client.segments(7, 1, 3)
        assertEquals(1, asked.count { it.startsWith("/tv/") })
        assertEquals("/segments?imdb_id=tt0903747&season=1&episode=2", asked[1])
    }

    @Test
    fun `an IMDb id from the catalogue saves asking TMDB`() = runBlocking {
        times = """{"intro":{"start_ms":60000,"end_ms":95000}}"""
        assertEquals(1, client.segments(CatalogSource.TVDB_ID_BASE + 5, 1, 2, "tt0903747").size)
        assertEquals(listOf("/segments?imdb_id=tt0903747&season=1&episode=2"), asked)
        assertEquals(emptyList<SkipSegment>(), client.segments(CatalogSource.TVDB_ID_BASE + 5, 1, 2))
        assertEquals(1, asked.size)
    }

    @Test
    fun `unknown, broken and silly answers mean no button`() = runBlocking {
        assertEquals(emptyList<SkipSegment>(), client.segments(7, 1, 1))
        times = "not json"
        assertEquals(emptyList<SkipSegment>(), client.segments(7, 1, 1))
        times = """{"intro":{"start_ms":5000,"end_ms":6000},"recap":null}"""
        assertEquals(emptyList<SkipSegment>(), client.segments(7, 1, 1))
        times = """{"intro":{"start_ms":0,"end_ms":3000000}}"""
        assertEquals(emptyList<SkipSegment>(), client.segments(7, 1, 1))
        assertEquals(emptyList<SkipSegment>(), client.segments(8, 1, 1))
        assertEquals(emptyList<SkipSegment>(), client.segments(7, 0, 1))
    }
}
