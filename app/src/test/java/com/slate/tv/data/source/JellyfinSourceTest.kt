package com.slate.tv.data.source

import android.app.Application
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.data.remote.JellyfinClient
import com.slate.tv.data.remote.LocalQrSetupServer
import com.slate.tv.data.remote.PlaylistSetupSubmission
import com.slate.tv.data.remote.ProviderHttpException
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.data.repo.SlateRepository
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.MediaType
import fi.iki.elonen.NanoHTTPD
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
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

/** A tiny Jellyfin server on localhost: a film library, a show library with two episodes and one Live TV channel. */
internal class FakeJellyfin(
    /** Whether a call's headers carry the token; Emby sends it its own way. */
    private val authorised: (Map<String, String>) -> Boolean = { "Token=\"$TOKEN\"" in it["authorization"].orEmpty() },
) : NanoHTTPD("127.0.0.1", 0) {
    val host get() = "http://127.0.0.1:$listeningPort"

    /** Every call that changes something on the server: method, path and what matters of the body. */
    val reports = CopyOnWriteArrayList<String>()

    /** Watch state the server holds, by item id. */
    val userData = HashMap<String, JSONObject>()

    /** How many Quick Connect polls go unanswered before the code is approved. */
    var pollsBeforeApproval = 1

    override fun serve(session: IHTTPSession): Response {
        val body = HashMap<String, String>().also { if (session.method == Method.POST) session.parseBody(it) }
        val json = body["postData"]?.takeIf { it.startsWith("{") }?.let(::JSONObject)
        val path = session.uri.removePrefix("/")
        when (path) {
            "Users/AuthenticateByName" ->
                return if (json?.optString("Username") == "sam" && json.optString("Pw") == PASSWORD) signedIn() else refused()
            "QuickConnect/Initiate" -> return reply(JSONObject().put("Code", "123456").put("Secret", "shh"))
            "QuickConnect/Connect" -> return reply(JSONObject().put("Authenticated", pollsBeforeApproval-- <= 0))
            "Users/AuthenticateWithQuickConnect" ->
                return if (json?.optString("Secret") == "shh") signedIn() else refused()
        }
        if (!authorised(session.headers)) return refused()
        return when {
            path == "Users/u1/Views" -> listing(view("films", "movies"), view("shows", "tvshows"), view("songs", "music"))
            path == "Users/u1/Items" -> when (session.parameters["ParentId"]?.first()) {
                "films" -> listing(
                    movie("m1", "Neo Film", 1999, "Tmdb" to "603"),
                    movie("m2", "Imdb Only", 2001, "Imdb" to "tt0000002"),
                    movie("m3", "Tvdb Only", 2002, "Tvdb" to "77"),
                    movie("m4", "Holiday Video", 2020),
                )
                "shows" -> listing(item("s1", "Series", "Home Show", 2018))
                else -> refused()
            }
            path == "Shows/s1/Episodes" -> listing(episode("e2", 2), episode("e1", 1))
            path == "LiveTv/Channels" -> listing(
                JSONObject().put("Id", "c1").put("Name", "News").put("ChannelNumber", "4.1")
                    .put("ImageTags", JSONObject().put("Primary", "logo")),
            )
            path == "Items/c1/PlaybackInfo" -> reply(
                JSONObject().put(
                    "MediaSources",
                    array(JSONObject().put("Id", "live-src").put("LiveStreamId", "tuner-1").put("SupportsDirectStream", true)),
                ),
            )
            path == "LiveStreams/Close" -> {
                reports.add("close ${session.parameters["liveStreamId"]?.first()}")
                reply(JSONObject())
            }
            path.startsWith("Sessions/Playing") -> {
                reports.add("$path ${json?.getString("ItemId")} ${json?.getLong("PositionTicks")}")
                reply(JSONObject())
            }
            path.startsWith("Users/u1/PlayedItems/") -> {
                reports.add("${session.method} ${path.substringAfterLast('/')}")
                reply(JSONObject())
            }
            path.startsWith("Users/u1/Items/") -> {
                val id = path.substringAfterLast('/')
                reply(
                    movie(id, "Watched", 2000)
                        .put("UserData", userData[id] ?: JSONObject()),
                )
            }
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "no")
        }
    }

    private fun signedIn() = reply(
        JSONObject()
            .put("AccessToken", TOKEN)
            .put("ServerId", "fake")
            .put("User", JSONObject().put("Id", "u1").put("Name", "sam")),
    )

    private fun refused() = newFixedLengthResponse(Response.Status.UNAUTHORIZED, "text/plain", "no")

    private fun reply(json: JSONObject) = newFixedLengthResponse(json.toString())

    private fun array(vararg items: JSONObject) = JSONArray(items.toList())

    private fun listing(vararg items: JSONObject) =
        reply(JSONObject().put("TotalRecordCount", items.size).put("Items", array(*items)))

    private fun view(id: String, type: String) =
        JSONObject().put("Id", id).put("Name", id).put("CollectionType", type)

    private fun item(id: String, type: String, name: String, year: Int) = JSONObject()
        .put("Id", id)
        .put("Type", type)
        .put("Name", name)
        .put("ProductionYear", year)
        .put("ImageTags", JSONObject().put("Primary", "p-$id"))
        .put("BackdropImageTags", JSONArray().put("b-$id"))

    private fun movie(id: String, name: String, year: Int, providerId: Pair<String, String>? = null) =
        item(id, "Movie", name, year)
            .put("MediaSources", media(id))
            .apply { providerId?.let { put("ProviderIds", JSONObject().put(it.first, it.second)) } }

    private fun episode(id: String, number: Int) = item(id, "Episode", "Part $number", 2018)
        .put("ParentIndexNumber", 1)
        .put("IndexNumber", number)
        .put("RunTimeTicks", 1_800_000L * JellyfinClient.TICKS_PER_MS)
        .put("MediaSources", media(id))

    private fun media(id: String) = array(
        JSONObject().put("Id", "src-$id").put("Container", "mkv").put(
            "MediaStreams",
            array(
                JSONObject().put("Type", "Video").put("Width", 1920),
                subtitle(index = 2, external = true),
                subtitle(index = 3, external = false),
            ),
        ),
    )

    private fun subtitle(index: Int, external: Boolean) = JSONObject()
        .put("Type", "Subtitle")
        .put("Index", index)
        .put("IsExternal", external)
        .put("Codec", "subrip")
        .put("Language", "eng")
        .put("DisplayTitle", "English")

    companion object {
        const val TOKEN = "good-token"
        const val PASSWORD = "hunter2"
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class JellyfinSourceTest {

    private val harness = RepoHarness()
    private val jellyfin = FakeJellyfin()
    private val adapter = JellyfinSourceAdapter(quickConnectPollMs = 5)
    private val repository = SlateRepository(
        harness.context,
        harness.database,
        sources = MediaSourceRegistry(listOf(adapter)),
    )

    @Before
    fun start() {
        jellyfin.start()
        runBlocking {
            harness.seedCatalogue()
            harness.database.tmdbCatalogDao().insertBatch(
                listOf(
                    catalogued(604, "Second Title", 2001, imdbId = "tt0000002"),
                    catalogued(CatalogSource.TVDB_ID_BASE + 77, "Third Title", 2002),
                ),
            )
        }
    }

    @After
    fun close() {
        jellyfin.stop()
        harness.close()
    }

    @Test
    fun `a typed address becomes a server address`() {
        assertEquals("http://192.168.1.50:8096", JellyfinClient.normalizeUrl(" 192.168.1.50/ "))
        assertEquals("http://nas.local:8080", JellyfinClient.normalizeUrl("nas.local:8080"))
        assertEquals("https://jf.example.com", JellyfinClient.normalizeUrl("https://jf.example.com/"))
        assertEquals("", JellyfinClient.normalizeUrl("  "))
    }

    @Test
    fun `a wrong password is refused and nothing is saved`() = runBlocking {
        val error = runCatching { addJellyfin(password = "wrong") }.exceptionOrNull()

        assertTrue(error is ProviderHttpException)
        assertTrue(harness.database.playlistDao().getAll().isEmpty())
    }

    @Test
    fun `adding the same server again updates it and keeps no password`() = runBlocking {
        val first = addJellyfin()
        val again = addJellyfin()

        assertEquals(first.id, again.id)
        assertEquals(20, again.priority)
        assertEquals("sam", again.username)
        assertEquals("", again.password)
        assertEquals(1, harness.database.playlistDao().getAll().size)
    }

    @Test
    fun `quick connect waits for the code to be approved`() = runBlocking {
        jellyfin.pollsBeforeApproval = 2
        val fields = mapOf(JellyfinSourceAdapter.FIELD_URL to jellyfin.host)

        val pairing = adapter.beginPairing(fields)!!
        val saved = repository.saveSourcePlaylist(SourceProtocol.JELLYFIN, "", pairing.fields)

        assertEquals("123456", pairing.code)
        assertEquals("sam", saved.username)
        assertTrue(jellyfin.pollsBeforeApproval < 0)
    }

    @Test
    fun `the phone page shows the quick connect code`() {
        val submissions = mutableListOf<PlaylistSetupSubmission>()
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val server = LocalQrSetupServer(port = port, accessCode = "abc234", sourceAdapters = listOf(adapter)) {
            submissions += it
        }
        server.start()
        try {
            val form = FormBody.Builder()
                .add("mode", SourceProtocol.JELLYFIN)
                .add("${SourceProtocol.JELLYFIN}_${JellyfinSourceAdapter.FIELD_URL}", jellyfin.host)
                .build()
            val request = Request.Builder().url("http://127.0.0.1:$port/abc234/setup").post(form).build()
            val html = OkHttpClient().newCall(request).execute().use { it.body!!.string() }

            assertTrue("123456" in html)
            assertEquals("shh", (submissions.single() as PlaylistSetupSubmission.Source).fields["secret"])
        } finally {
            server.stop()
        }
    }

    @Test
    fun `films match by provider id, outrank IPTV and keep server artwork when unmatched`() = runBlocking {
        harness.provider.account("u").movies = listOf(Triple("7", "The Matrix (1999)", "1"))
        harness.addXtream("u")
        val server = addJellyfin()
        repository.syncAll()

        val movies = harness.database.vodDao().getAllByType("MOVIE")
        assertEquals(
            setOf(603, 604, CatalogSource.TVDB_ID_BASE + 77, null),
            movies.map { it.tmdbId }.toSet(),
        )
        assertEquals(4, movies.size)
        val matrix = movies.single { it.tmdbId == 603 }
        assertEquals(server.id, matrix.playlistId)
        assertEquals(2, matrix.sourceCount)
        assertTrue(matrix.posterUrl.endsWith("/m.jpg"))
        val home = movies.single { it.tmdbId == null }
        assertEquals("${jellyfin.host}/Items/m4/Images/Primary?tag=p-m4", home.posterUrl)
        assertEquals("${jellyfin.host}/Items/m4/Images/Backdrop?tag=b-m4", home.backdropUrl)

        val request = repository.buildPlaybackRequestForItem(matrix.itemKey)!!
        val stream = request.sources.first().streamUrl
        assertEquals(
            "${jellyfin.host}/Videos/m1/stream?static=true&mediaSourceId=src-m1&api_key=good-token",
            repository.resolveStreamUrl(stream),
        )
        assertEquals(
            listOf("${jellyfin.host}/Videos/m1/src-m1/Subtitles/2/Stream.srt?api_key=good-token"),
            repository.sourceSubtitles(stream).map { it.url },
        )
    }

    @Test
    fun `episodes come from the server and play from it`() = runBlocking {
        addJellyfin()
        repository.syncAll()
        val show = harness.database.vodDao().getAllByType("SERIES").single()

        val episodes = repository.getSeriesEpisodes(show.itemKey).getValue(1)

        assertEquals(listOf("jellyfin-e1", "jellyfin-e2"), episodes.map { it.episodeId })
        assertEquals("30m", episodes.first().durationLabel)
        assertEquals(
            "${jellyfin.host}/Videos/e1/stream?static=true&mediaSourceId=src-e1&api_key=good-token",
            repository.resolveStreamUrl(episodes.first().streamUrl),
        )
    }

    @Test
    fun `a live channel opens a tuner and releasing its address closes it`() = runBlocking {
        val server = addJellyfin()
        repository.syncAll()
        val channel = harness.database.liveDao().getRawChannels(server.id).single()

        assertEquals("${server.id}:live:jellyfin-c1", channel.channelKey)
        assertEquals(4, channel.channelNum)

        val address = repository.resolveStreamUrl(channel.streamUrl)
        assertEquals(
            "${jellyfin.host}/Videos/c1/stream?static=true&mediaSourceId=live-src&liveStreamId=tuner-1&api_key=good-token",
            address,
        )
        repository.releaseStreamUrl(address)
        repository.releaseStreamUrl(address)

        assertEquals(listOf("close tuner-1"), jellyfin.reports.toList())
    }

    @Test
    fun `progress and watched marks are sent to the server`() = runBlocking {
        addJellyfin()
        repository.syncAll()
        val film = matrix()

        record(film, positionMs = 60_000)
        awaitReports(2)
        record(film, positionMs = 120_000)
        awaitReports(3)
        record(film, positionMs = 950_000)
        awaitReports(5)
        record(film, positionMs = 990_000)
        repository.setWatched(film, null, false)
        awaitReports(6)

        assertEquals(
            listOf(
                "Sessions/Playing m1 600000000",
                "Sessions/Playing/Progress m1 600000000",
                "Sessions/Playing/Progress m1 1200000000",
                "Sessions/Playing/Stopped m1 9500000000",
                "POST m1",
                "DELETE m1",
            ),
            jellyfin.reports.toList(),
        )
    }

    @Test
    fun `a newer position on the server is where playback resumes`() = runBlocking {
        addJellyfin()
        repository.syncAll()
        val film = matrix()
        record(film, positionMs = 60_000)
        awaitReports(2)

        jellyfin.userData["m1"] = watchedAt(30_000, Instant.ofEpochSecond(1)) // older than what this TV saw
        assertEquals(60_000, repository.buildPlaybackRequestForItem(film)!!.startPositionMs)

        jellyfin.userData["m1"] = watchedAt(500_000, Instant.now().plusSeconds(60))
        assertEquals(500_000, repository.buildPlaybackRequestForItem(film)!!.startPositionMs)
    }

    @Test
    fun `another profile's watching stays off the server`() = runBlocking {
        repository.bootstrapInitialState()
        addJellyfin()
        repository.syncAll()
        val film = matrix()
        val guest = repository.createProfile("Guest", isKids = false, pin = null, accentHex = 0, character = "")!!
        assertTrue(repository.switchProfile(guest.id, null))

        record(film, positionMs = 60_000)
        repository.setWatched(film, null, true)
        Thread.sleep(300)

        assertEquals(emptyList<String>(), jellyfin.reports.toList())
    }

    private fun catalogued(id: Int, title: String, year: Int, imdbId: String = "") = TmdbCatalogEntity(
        tmdbId = id, mediaType = "MOVIE", canonicalTitle = title, normalizedTitle = title.lowercase(),
        releaseDate = "$year-01-01", latestReleaseDate = "$year-01-01", releaseYear = year, runtime = 100,
        popularity = 10f, voteAverage = 7f, voteCount = 100, genreIdsCsv = "", providerMask = 0,
        microGenreMask = 0, certification = "PG", posterPath = "/p$id.jpg", backdropPath = "/b$id.jpg",
        recommendedIdsCsv = "", imdbId = imdbId,
    )

    private fun watchedAt(positionMs: Long, at: Instant) = JSONObject()
        .put("PlaybackPositionTicks", positionMs * JellyfinClient.TICKS_PER_MS)
        .put("LastPlayedDate", at.toString())

    private suspend fun addJellyfin(password: String = FakeJellyfin.PASSWORD): PlaylistConfigEntity =
        repository.saveSourcePlaylist(
            SourceProtocol.JELLYFIN,
            "",
            mapOf(
                JellyfinSourceAdapter.FIELD_URL to jellyfin.host,
                JellyfinSourceAdapter.FIELD_USERNAME to "sam",
                JellyfinSourceAdapter.FIELD_PASSWORD to password,
            ),
        )

    private suspend fun matrix(): String =
        harness.database.vodDao().getAllByType("MOVIE").single { it.tmdbId == 603 }.itemKey

    private suspend fun record(itemKey: String, positionMs: Long) =
        repository.recordVodProgress(itemKey, MediaType.MOVIE, "The Matrix", "", "", positionMs, 1_000_000)

    /** Reports go out on their own after the call that made them returns. */
    private fun awaitReports(count: Int) {
        val deadline = System.currentTimeMillis() + 5_000
        while (jellyfin.reports.size < count && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(jellyfin.reports.toString(), count, jellyfin.reports.size)
    }
}
