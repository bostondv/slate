package com.slate.tv.data.remote

import kotlinx.coroutines.runBlocking
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class StalkerClientTest {

    @Test
    fun `normalizes and validates MAC addresses`() {
        assertEquals("00:1A:79:AB:CD:EF", StalkerClient.normalizeMac("00:1a:79:ab:cd:ef"))
        assertEquals("00:1A:79:AB:CD:EF", StalkerClient.normalizeMac("00-1a-79-ab-cd-ef"))
        assertEquals("00:1A:79:AB:CD:EF", StalkerClient.normalizeMac("001a79abcdef"))
        assertTrue(StalkerClient.isValidMac("00:1A:79:01:02:03"))
        assertFalse(StalkerClient.isValidMac("00:1A:79:ZZ:02:03"))
        assertFalse(StalkerClient.isValidMac("00:1A:79"))

        val mac1 = StalkerClient.defaultVirtualMac("tv-device-42")
        val mac2 = StalkerClient.defaultVirtualMac("tv-device-42")
        assertEquals(mac1, mac2)
        assertTrue(mac1.startsWith("00:1A:79:"))
        assertTrue(StalkerClient.isValidMac(mac1))
    }

    @Test
    fun `discovers candidate endpoints and cleans playback commands`() {
        val fromC = StalkerClient.candidateEndpoints("portal.example.com/c/")
        assertEquals("http://portal.example.com/portal.php", fromC.first())
        assertTrue(fromC.contains("http://portal.example.com/server/load.php"))

        val fromStalker = StalkerClient.candidateEndpoints("http://portal.example.com:8080/stalker_portal/c")
        assertTrue(fromStalker.contains("http://portal.example.com:8080/stalker_portal/portal.php"))
        assertTrue(fromStalker.contains("http://portal.example.com:8080/stalker_portal/server/load.php"))

        assertEquals(
            "http://stream.example.com/live/123.ts",
            StalkerClient.cleanPlayableUrl("ffmpeg http://stream.example.com/live/123.ts"),
        )
        assertEquals(
            "http://stream.example.com/vod/456.mp4",
            StalkerClient.cleanPlayableUrl("ffrt2 http://stream.example.com/vod/456.mp4"),
        )
    }

    @Test
    fun `encodes and parses stalker stream URIs`() {
        val uri = StalkerClient.encodeStreamUri(7L, "vod", "ffmpeg http://localhost/ch/99", episode = 4)
        val parsed = StalkerClient.parseStreamUri(uri)
        assertNotNull(parsed)
        assertEquals(7L, parsed!!.playlistId)
        assertEquals("vod", parsed.type)
        assertEquals("ffmpeg http://localhost/ch/99", parsed.cmd)
        assertEquals(4, parsed.episode)
    }

    @Test
    fun `handshake, token refresh, live, EPG, VOD, series, and create_link work against mock portal`() = runBlocking<Unit> {
        val server = FakeStalkerPortal().apply { start() }
        try {
            val client = StalkerClient(minRequestIntervalMs = 0L, retryBaseDelayMs = 0L)
            val portal = "${server.origin}/c"
            val mac = "00:1a:79:12:34:56"

            // Live categories & channels
            val liveCats = client.getLiveCategories(portal, mac)
            assertEquals(1, liveCats.size)
            assertEquals("News", liveCats[0].categoryName)

            val channels = ArrayList<XtreamLiveStream>()
            client.streamLiveChannels(1L, portal, mac) { channels.addAll(it) }
            assertEquals(2, channels.size)
            assertEquals("BBC World", channels[0].name)
            assertTrue(channels[0].streamUrl.startsWith("stalker://1/itv?cmd="))
            assertEquals("${server.origin}/logos/bbc.png", channels[0].streamIcon)

            // Expire token on server and verify automatic re-handshake on next call
            server.expireCurrentToken()
            val epg = client.fetchBuiltInEpg(
                playlistId = 1L,
                portalUrl = portal,
                mac = mac,
                epgIdByChannelId = channels.associate { it.streamId to it.epgChannelId },
            )
            assertEquals(1, epg.size)
            assertEquals("Evening News", epg[0].title)
            assertTrue("Expected re-handshake after expiry", server.handshakes.get() >= 2)

            // Movies (paginated, excludes is_series=1)
            val vodCats = client.getVodCategories(portal, mac)
            assertEquals("Sci-Fi", vodCats.single().categoryName)
            val movies = ArrayList<XtreamVodStream>()
            client.streamVodStreams(1L, portal, mac, maxPages = 5) { movies.addAll(it) }
            assertEquals(2, movies.size)
            assertEquals("The Matrix", movies[0].name)
            assertEquals("Inception", movies[1].name)

            // Series & inline episode array + child season layout
            val series = ArrayList<XtreamSeriesItem>()
            client.streamSeries(portal, mac) { series.addAll(it) }
            assertEquals(2, series.size)

            val inlineInfo = client.getSeriesInfo(1L, portal, mac, "s1")
            assertNotNull(inlineInfo)
            assertEquals(listOf(1, 2), inlineInfo!!.seasons[1]!!.map { it.episodeNumber })

            val nestedInfo = client.getSeriesInfo(1L, portal, mac, "s2")
            assertNotNull(nestedInfo)
            assertEquals("Pilot", nestedInfo!!.seasons[1]!!.single().title)

            // Just-in-time create_link for live and series episode
            val parsedLive = StalkerClient.parseStreamUri(channels[0].streamUrl)!!
            val livePlayUrl = client.createLink(portal, mac, parsedLive.type, parsedLive.cmd)
            assertEquals("http://cdn.example.com/live/101.ts?tok=fresh", livePlayUrl)

            val parsedEp = StalkerClient.parseStreamUri(inlineInfo.seasons[1]!![1].streamUrl)!!
            val epPlayUrl = client.createLink(portal, mac, parsedEp.type, parsedEp.cmd, parsedEp.episode)
            assertEquals("http://cdn.example.com/series/s1/ep2.mp4", epPlayUrl)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `retries transient 429 and preserves fetched pages when pagination hits persistent 429`() = runBlocking<Unit> {
        val server = FakeStalkerPortal().apply {
            transient429Count.set(1)
            start()
        }
        try {
            val client = StalkerClient(minRequestIntervalMs = 0L, retryBaseDelayMs = 0L)
            val portal = "${server.origin}/c"
            val mac = "00:1A:79:12:34:56"

            // First request hits 429 once, retries, and succeeds
            val cats = client.getLiveCategories(portal, mac)
            assertEquals(1, cats.size)
            assertEquals(0, server.transient429Count.get())

            // Persistent 429 on VOD page 2 preserves page 1 instead of failing the section
            server.rateLimitVodPage2 = true
            val movies = ArrayList<XtreamVodStream>()
            client.streamVodStreams(1L, portal, mac, maxPages = 5) { movies.addAll(it) }
            assertEquals(1, movies.size)
            assertEquals("The Matrix", movies.single().name)
        } finally {
            server.stop()
        }
    }
}

/** Minimal Stalker / Ministra portal server on 127.0.0.1 for unit & repository tests. */
internal class FakeStalkerPortal : NanoHTTPD("127.0.0.1", 0) {
    val origin: String get() = "http://127.0.0.1:$listeningPort"
    val handshakes = AtomicInteger(0)
    val transient429Count = AtomicInteger(0)

    @Volatile
    var rateLimitVodPage2: Boolean = false

    @Volatile
    private var activeToken: String = ""

    fun expireCurrentToken() {
        activeToken = "expired_${System.nanoTime()}"
    }

    override fun serve(session: IHTTPSession): Response {
        if (session.uri != "/portal.php") {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "not found")
        }
        if (transient429Count.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) {
            return newFixedLengthResponse(Response.Status.TOO_MANY_REQUESTS, "text/plain", "rate limited")
        }
        val params = session.parameters
        val type = params["type"]?.firstOrNull().orEmpty()
        val action = params["action"]?.firstOrNull().orEmpty()

        if (type == "stb" && action == "handshake") {
            val tok = "tok_${handshakes.incrementAndGet()}"
            activeToken = tok
            return jsonOk(JSONObject().put("js", JSONObject().put("token", tok)))
        }

        val auth = session.headers["authorization"].orEmpty()
        if (activeToken.isEmpty() || auth != "Bearer $activeToken") {
            return newFixedLengthResponse(Response.Status.OK, "text/plain", "Authorization failed.")
        }

        if (type == "stb" && action == "get_profile") {
            return jsonOk(JSONObject().put("js", JSONObject().put("id", "1")))
        }

        val nowSec = System.currentTimeMillis() / 1000L
        return when ("$type:$action") {
            "itv:get_genres" -> jsonOk(
                JSONObject().put(
                    "js",
                    JSONArray()
                        .put(JSONObject().put("id", "*").put("title", "All"))
                        .put(JSONObject().put("id", "10").put("title", "News")),
                ),
            )
            "itv:get_all_channels" -> jsonOk(
                JSONObject().put(
                    "js",
                    JSONObject().put(
                        "data",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("id", "101")
                                    .put("number", "1")
                                    .put("name", "BBC World")
                                    .put("tv_genre_id", "10")
                                    .put("logo", "/logos/bbc.png")
                                    .put("cmd", "ffrt http://origin/ch/101"),
                            )
                            .put(
                                JSONObject()
                                    .put("id", "102")
                                    .put("number", "2")
                                    .put("name", "CNN")
                                    .put("tv_genre_id", "10")
                                    .put("cmd", "ffrt http://origin/ch/102"),
                            ),
                    ),
                ),
            )
            "itv:get_epg_info" -> jsonOk(
                JSONObject().put(
                    "js",
                    JSONObject().put(
                        "data",
                        JSONObject().put(
                            "101",
                            JSONArray().put(
                                JSONObject()
                                    .put("name", "Evening News")
                                    .put("descr", "Top headlines")
                                    .put("start_timestamp", nowSec - 600)
                                    .put("stop_timestamp", nowSec + 1800),
                            ),
                        ),
                    ),
                ),
            )
            "itv:create_link" -> jsonOk(
                JSONObject().put("js", JSONObject().put("cmd", "ffmpeg http://cdn.example.com/live/101.ts?tok=fresh")),
            )
            "vod:get_categories" -> jsonOk(
                JSONObject().put("js", JSONArray().put(JSONObject().put("id", "20").put("title", "Sci-Fi"))),
            )
            "vod:get_ordered_list" -> {
                val page = params["p"]?.firstOrNull()?.toIntOrNull() ?: 1
                if (page == 2 && rateLimitVodPage2) {
                    return newFixedLengthResponse(Response.Status.TOO_MANY_REQUESTS, "text/plain", "rate limited")
                }
                val items = if (page == 1) {
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("id", "m1")
                                .put("name", "The Matrix")
                                .put("year", "1999")
                                .put("category_id", "20")
                                .put("cmd", "/media/m1.mkv"),
                        )
                        .put(
                            JSONObject()
                                .put("id", "embedded_s")
                                .put("name", "Ignored Series In Vod")
                                .put("is_series", 1)
                                .put("category_id", "20")
                                .put("cmd", "/media/s.mkv"),
                        )
                } else {
                    JSONArray().put(
                        JSONObject()
                            .put("id", "m2")
                            .put("name", "Inception")
                            .put("year", "2010")
                            .put("category_id", "20")
                            .put("cmd", "/media/m2.mkv"),
                    )
                }
                jsonOk(
                    JSONObject().put(
                        "js",
                        JSONObject()
                            .put("total_items", 3)
                            .put("max_page_items", 2)
                            .put("data", items),
                    ),
                )
            }
            "vod:create_link" -> {
                val ep = params["series"]?.firstOrNull().orEmpty()
                val url = if (ep.isNotBlank()) {
                    "ffmpeg http://cdn.example.com/series/s1/ep$ep.mp4"
                } else {
                    "ffmpeg http://cdn.example.com/vod/movie.mp4"
                }
                jsonOk(JSONObject().put("js", JSONObject().put("cmd", url)))
            }
            "series:get_categories" -> jsonOk(
                JSONObject().put("js", JSONArray().put(JSONObject().put("id", "30").put("title", "Drama"))),
            )
            "series:get_ordered_list" -> {
                val movieId = params["movie_id"]?.firstOrNull().orEmpty()
                val seasonId = params["season_id"]?.firstOrNull().orEmpty()
                when {
                    movieId.isEmpty() -> jsonOk(
                        JSONObject().put(
                            "js",
                            JSONObject()
                                .put("total_items", 2)
                                .put("max_page_items", 10)
                                .put(
                                    "data",
                                    JSONArray()
                                        .put(JSONObject().put("id", "s1").put("name", "Dark").put("category_id", "30"))
                                        .put(JSONObject().put("id", "s2").put("name", "Severance").put("category_id", "30")),
                                ),
                        ),
                    )
                    movieId == "s1" && seasonId == "0" -> jsonOk(
                        JSONObject().put(
                            "js",
                            JSONObject()
                                .put("total_items", 1)
                                .put("max_page_items", 10)
                                .put(
                                    "data",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("id", "s1_1")
                                            .put("name", "Season 1")
                                            .put("season_number", "1")
                                            .put("cmd", "/series/s1/s1")
                                            .put("series", JSONArray().put(1).put(2)),
                                    ),
                                ),
                        ),
                    )
                    movieId == "s2" && seasonId == "0" -> jsonOk(
                        JSONObject().put(
                            "js",
                            JSONObject()
                                .put("total_items", 1)
                                .put("max_page_items", 10)
                                .put(
                                    "data",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("id", "s2_season1")
                                            .put("name", "Season 1")
                                            .put("season_number", "1"),
                                    ),
                                ),
                        ),
                    )
                    movieId == "s2" && seasonId == "s2_season1" -> jsonOk(
                        JSONObject().put(
                            "js",
                            JSONObject()
                                .put("total_items", 1)
                                .put("max_page_items", 10)
                                .put(
                                    "data",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("id", "ep_pilot")
                                            .put("series_number", "1")
                                            .put("name", "Pilot")
                                            .put("cmd", "/series/s2/e1.mkv"),
                                    ),
                                ),
                        ),
                    )
                    else -> jsonOk(JSONObject().put("js", JSONObject().put("data", JSONArray())))
                }
            }
            else -> jsonOk(JSONObject().put("js", JSONObject()))
        }
    }

    private fun jsonOk(obj: JSONObject): Response =
        newFixedLengthResponse(Response.Status.OK, "application/json", obj.toString())
}
