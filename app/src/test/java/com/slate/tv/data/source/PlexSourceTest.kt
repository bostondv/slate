package com.slate.tv.data.source

import android.app.Application
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.remote.PlexClient
import com.slate.tv.data.remote.ProviderHttpException
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.data.repo.SlateRepository
import com.slate.tv.domain.MediaType
import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A tiny Plex Media Server on localhost: one film library with two films, one show library with two episodes. */
private class FakePlex : NanoHTTPD("127.0.0.1", 0) {
    val host get() = "http://127.0.0.1:$listeningPort"

    /** `path?sorted query` of every timeline and (un)scrobble call. */
    val reports = CopyOnWriteArrayList<String>()

    /** Watch state the server holds, by ratingKey: viewOffset to lastViewedAt in seconds. */
    val viewed = HashMap<String, Pair<Long, Long>>()

    override fun serve(session: IHTTPSession): Response {
        if (session.uri != "/identity" && session.headers["x-plex-token"] != TOKEN) {
            return newFixedLengthResponse(Response.Status.UNAUTHORIZED, "text/plain", "no")
        }
        val container = when (val path = session.uri.removePrefix("/")) {
            "identity" -> JSONObject().put("machineIdentifier", "fake-machine")
            "library/sections" -> JSONObject().put(
                "Directory",
                array(section("1", "movie", "Films"), section("2", "show", "Shows"), section("3", "artist", "Music")),
            )
            "library/sections/1/all" -> listing(
                movie("10", "Matrix, The: Remaster", 1999, "tmdb://603"),
                movie("11", "Holiday Video", 2020, null),
            )
            "library/sections/2/all" -> listing(item("20", "Home Show", 2018))
            "library/metadata/20/allLeaves" -> listing(episode("201", 1), episode("202", 2))
            ":/timeline", ":/scrobble", ":/unscrobble" -> {
                val query = session.parameters.filterKeys { it != "identifier" && it != "NanoHttpd.QUERY_STRING" }
                    .toSortedMap().entries.joinToString("&") { "${it.key}=${it.value.first()}" }
                reports.add("$path?$query")
                JSONObject()
            }
            else -> {
                val ratingKey = path.removePrefix("library/metadata/")
                val (offset, viewedAt) = viewed[ratingKey] ?: (0L to 0L)
                listing(item(ratingKey, "Watched", 2000).put("viewOffset", offset).put("lastViewedAt", viewedAt))
            }
        }
        return newFixedLengthResponse(JSONObject().put("MediaContainer", container).toString())
    }

    private fun array(vararg items: JSONObject) = JSONArray(items.toList())

    private fun listing(vararg items: JSONObject) =
        JSONObject().put("totalSize", items.size).put("Metadata", array(*items))

    private fun section(key: String, type: String, title: String) =
        JSONObject().put("key", key).put("type", type).put("title", title)

    private fun item(ratingKey: String, title: String, year: Int) = JSONObject()
        .put("ratingKey", ratingKey)
        .put("title", title)
        .put("year", year)
        .put("thumb", "/library/metadata/$ratingKey/thumb/1")
        .put("art", "/library/metadata/$ratingKey/art/1")

    private fun movie(ratingKey: String, title: String, year: Int, guid: String?) =
        item(ratingKey, title, year).put("Media", media(ratingKey)).apply {
            if (guid != null) put("Guid", array(JSONObject().put("id", guid)))
        }

    private fun episode(ratingKey: String, number: Int) = item(ratingKey, "Part $number", 2018)
        .put("parentIndex", 1)
        .put("index", number)
        .put("duration", 1_800_000)
        .put("Media", media(ratingKey))

    private fun media(ratingKey: String) = array(
        JSONObject().put("videoResolution", "1080").put(
            "Part",
            array(JSONObject().put("key", "/library/parts/$ratingKey/file.mkv").put("container", "mkv")),
        ),
    )

    companion object {
        const val TOKEN = "good-token"
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PlexSourceTest {

    private val harness = RepoHarness()
    private val plex = FakePlex()
    private val repository = SlateRepository(
        harness.context,
        harness.database,
        sources = MediaSourceRegistry(listOf(PlexSourceAdapter())),
    )

    @Before
    fun start() {
        plex.start()
        runBlocking { harness.seedCatalogue() }
    }

    @After
    fun close() {
        plex.stop()
        harness.close()
    }

    @Test
    fun `a typed address becomes a server address`() {
        assertEquals("http://192.168.1.50:32400", PlexClient.normalizeUrl(" 192.168.1.50/ "))
        assertEquals("http://nas.local:8080", PlexClient.normalizeUrl("nas.local:8080"))
        assertEquals("https://plex.example.com", PlexClient.normalizeUrl("https://plex.example.com/"))
        assertEquals("", PlexClient.normalizeUrl("  "))
    }

    @Test
    fun `a wrong token is refused and nothing is saved`() = runBlocking {
        val error = runCatching { addPlex("bad-token") }.exceptionOrNull()

        assertTrue(error is ProviderHttpException)
        assertTrue(harness.database.playlistDao().getAll().isEmpty())
    }

    @Test
    fun `adding the same server again updates it`() = runBlocking {
        val first = addPlex()
        val again = addPlex()

        assertEquals(first.id, again.id)
        assertEquals(20, again.priority)
        assertEquals(1, harness.database.playlistDao().getAll().size)
    }

    @Test
    fun `films merge by guid, outrank IPTV and keep server artwork when unmatched`() = runBlocking {
        harness.provider.account("u").movies = listOf(Triple("7", "The Matrix (1999)", "1"))
        harness.addXtream("u")
        val server = addPlex()
        repository.syncAll()

        val movies = harness.database.vodDao().getAllByType("MOVIE")
        assertEquals(2, movies.size)
        val matrix = movies.single { it.tmdbId == 603 }
        assertEquals(server.id, matrix.playlistId)
        assertEquals(2, matrix.sourceCount)
        assertTrue(matrix.posterUrl.endsWith("/m.jpg"))
        val home = movies.single { it.tmdbId == null }
        assertEquals("${plex.host}/library/metadata/11/thumb/1?X-Plex-Token=good-token", home.posterUrl)
        assertEquals("${plex.host}/library/metadata/11/art/1?X-Plex-Token=good-token", home.backdropUrl)

        val request = repository.buildPlaybackRequestForItem(matrix.itemKey)!!
        assertEquals(
            "${plex.host}/library/parts/10/file.mkv?X-Plex-Token=good-token",
            repository.resolveStreamUrl(request.sources.first().streamUrl),
        )
    }

    @Test
    fun `episodes come from the server and play from it`() = runBlocking {
        addPlex()
        repository.syncAll()
        val show = harness.database.vodDao().getAllByType("SERIES").single()

        val episodes = repository.getSeriesEpisodes(show.itemKey).getValue(1)

        assertEquals(listOf("plex-201", "plex-202"), episodes.map { it.episodeId })
        assertEquals("30m", episodes.first().durationLabel)
        assertEquals(
            "${plex.host}/library/parts/201/file.mkv?X-Plex-Token=good-token",
            repository.resolveStreamUrl(episodes.first().streamUrl),
        )
    }

    @Test
    fun `progress and watched marks are sent to the server`() = runBlocking {
        addPlex()
        repository.syncAll()
        val film = harness.database.vodDao().getAllByType("MOVIE").single { it.tmdbId == 603 }

        record(film.itemKey, positionMs = 60_000)
        awaitReports(1)
        record(film.itemKey, positionMs = 950_000)
        awaitReports(2)
        record(film.itemKey, positionMs = 990_000)
        repository.setWatched(film.itemKey, null, false)
        awaitReports(3)

        assertEquals(
            listOf(
                ":/timeline?duration=1000000&key=/library/metadata/10&ratingKey=10&state=playing&time=60000",
                ":/scrobble?key=10",
                ":/unscrobble?key=10",
            ),
            plex.reports.toList(),
        )
    }

    @Test
    fun `a newer position on the server is where playback resumes`() = runBlocking {
        addPlex()
        repository.syncAll()
        val film = harness.database.vodDao().getAllByType("MOVIE").single { it.tmdbId == 603 }
        record(film.itemKey, positionMs = 60_000)
        awaitReports(1)

        plex.viewed["10"] = 30_000L to 1L // older than what this TV saw
        assertEquals(60_000, repository.buildPlaybackRequestForItem(film.itemKey)!!.startPositionMs)

        plex.viewed["10"] = 500_000L to System.currentTimeMillis() / 1000 + 60
        assertEquals(500_000, repository.buildPlaybackRequestForItem(film.itemKey)!!.startPositionMs)
    }

    private suspend fun addPlex(token: String = FakePlex.TOKEN): PlaylistConfigEntity =
        repository.saveSourcePlaylist(
            SourceProtocol.PLEX,
            "",
            mapOf(PlexSourceAdapter.FIELD_URL to plex.host, PlexSourceAdapter.FIELD_TOKEN to token),
        )

    private suspend fun record(itemKey: String, positionMs: Long) =
        repository.recordVodProgress(itemKey, MediaType.MOVIE, "The Matrix", "", "", positionMs, 1_000_000)

    /** Reports go out on their own after the call that made them returns. */
    private fun awaitReports(count: Int) {
        val deadline = System.currentTimeMillis() + 5_000
        while (plex.reports.size < count && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(count, plex.reports.size)
    }
}
