package com.slate.tv.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.current
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject

/** A tiny Xtream + M3U + XMLTV provider on localhost. */
class FakeProvider : NanoHTTPD("127.0.0.1", 0) {
    class Account {
        var failing = false
        var movies = listOf<Triple<String, String, String>>() // id, name, category
        var series = listOf<Triple<String, String, String>>()
        var channels = listOf<Triple<String, String, String>>()
        var categories = listOf("1" to "Drama")
        var episodes = 0
        var guide = listOf<String>() // epg channel ids
    }

    val accounts = HashMap<String, Account>()
    var m3u = ""

    val host get() = "http://127.0.0.1:$listeningPort"
    fun account(user: String) = accounts.getOrPut(user) { Account() }

    override fun serve(session: IHTTPSession): Response {
        if (session.uri == "/list.m3u") return newFixedLengthResponse(m3u)
        val user = session.parameters["username"]?.first().orEmpty()
        val account = accounts[user]
        if (account == null || account.failing) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "down")
        }
        if (session.uri == "/xmltv.php") return newFixedLengthResponse(xmltv(account))
        val body: Any = when (session.parameters["action"]?.first()) {
            "get_live_categories", "get_vod_categories", "get_series_categories" -> JSONArray(
                account.categories.map { JSONObject().put("category_id", it.first).put("category_name", it.second) },
            )
            "get_vod_streams" -> list(account.movies) { put("stream_id", it).put("container_extension", "mp4") }
            "get_series" -> list(account.series) { put("series_id", it) }
            "get_live_streams" -> list(account.channels) { put("stream_id", it).put("epg_channel_id", "epg$it") }
            "get_series_info" -> JSONObject().put(
                "episodes",
                JSONObject().put(
                    "1",
                    JSONArray(
                        (1..account.episodes).map {
                            JSONObject().put("id", "e$it").put("episode_num", it).put("season", 1)
                                .put("title", "Part $it").put("container_extension", "mp4")
                        },
                    ),
                ),
            )
            else -> JSONObject()
        }
        return newFixedLengthResponse(body.toString())
    }

    private fun list(rows: List<Triple<String, String, String>>, id: JSONObject.(String) -> JSONObject) = JSONArray(
        rows.map { JSONObject().id(it.first).put("name", it.second).put("category_id", it.third) },
    )

    private fun xmltv(account: Account): String {
        val format = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.US)
        val start = format.format(java.util.Date(System.currentTimeMillis() - 600_000))
        val stop = format.format(java.util.Date(System.currentTimeMillis() + 600_000))
        return "<tv>" + account.guide.joinToString("") {
            """<programme start="$start" stop="$stop" channel="$it"><title>Show $it</title></programme>"""
        } + "</tv>"
    }
}

/** A real repository over an in-memory database, with a catalogue fresh enough not to download one. */
class RepoHarness {
    val context: Context = ApplicationProvider.getApplicationContext()
    val database = Room.inMemoryDatabaseBuilder(context, SlateDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val prefs = context.getSharedPreferences("slate_tv_prefs", Context.MODE_PRIVATE)
    val repository = SlateRepository(context, database)
    val provider = FakeProvider().apply { start() }

    suspend fun seedCatalogue() {
        prefs.edit().putLong(CatalogSyncer.KEY_SNAPSHOT_UPDATED_MS, System.currentTimeMillis())
            .putString(CatalogSyncer.KEY_CATALOG_SOURCE, CatalogSource.current.name).commit()
        database.tmdbCatalogDao().insertBatch(
            listOf(
                TmdbCatalogEntity(
                    tmdbId = 603, mediaType = "MOVIE", canonicalTitle = "The Matrix", normalizedTitle = "matrix",
                    releaseDate = "1999-03-31", latestReleaseDate = "1999-03-31", releaseYear = 1999, runtime = 136,
                    popularity = 80f, voteAverage = 8.2f, voteCount = 20000, genreIdsCsv = "28,878",
                    providerMask = 0, microGenreMask = 0, certification = "R", posterPath = "/m.jpg",
                    backdropPath = "/b.jpg", recommendedIdsCsv = "",
                ),
            ),
        )
    }

    suspend fun addXtream(user: String) =
        repository.saveXtreamPlaylist(user, provider.host, user, "secretpass")

    fun close() {
        provider.stop()
        database.close()
    }
}
