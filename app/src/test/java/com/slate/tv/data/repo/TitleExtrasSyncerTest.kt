package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.NextEpisodeEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.TitlePersonEntity
import com.slate.tv.data.db.TitlePersonRow
import com.slate.tv.data.remote.TmdbSnapshotClient
import com.slate.tv.data.remote.XmltvParser
import com.slate.tv.data.remote.XtreamClient
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.SyncProgress
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** The files written by snapshot-builder/tvdb_extras.py and build_episodes.py, downloaded and loaded. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TitleExtrasSyncerTest {
    private val h = RepoHarness()
    private val dao = h.database.extrasDao()

    /** What the host serves at each path; a missing path is a 404. */
    private val files = HashMap<String, ByteArray>()
    private val asked = ArrayList<Pair<String, String?>>()

    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val etag = session.headers["if-none-match"]
            asked += session.uri to etag
            val body = files[session.uri] ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
            val tag = "\"${body.contentHashCode()}\""
            if (etag == tag) return newFixedLengthResponse(Response.Status.NOT_MODIFIED, "text/plain", "")
            return newFixedLengthResponse(Response.Status.OK, "application/gzip", body.inputStream(), body.size.toLong())
                .apply { addHeader("ETag", tag) }
        }
    }.apply { start() }

    @After
    fun close() {
        server.stop()
        h.close()
    }

    private fun syncer(source: CatalogSource = CatalogSource.NONE, appUpdatedMs: () -> Long = { 0L }) = TitleExtrasSyncer(
        h.context, h.database, OkHttpClient(), h.prefs, appUpdatedMs, source,
        extrasUrl = "http://127.0.0.1:${server.listeningPort}/extras",
        episodesUrl = "http://127.0.0.1:${server.listeningPort}/episodes",
    )

    private fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
        return out.toByteArray()
    }

    private val extras = """
        {"v":1,"people":[[1,"Keanu Reeves","/banners/person/1.jpg"],[2,"Carrie-Anne Moss",""],[-7,"Lana Wachowski",""]],
         "titles":[{"id":603,"t":"M","tr":"abcdefghijk","ca":[[1,"Neo"],[2,"Trinity"]],"di":[-7]},{"id":1396,"t":"S","cr":[-7]}],
         "soon":[{"id":99,"t":"M","ti":"Next One","nt":"next one","rt":0,"g":[28,878],"c":"","pp":"https://p","bp":"https://b",
                  "ov":"Soon.","rd":"2027-06-01","y":2027,"co":"Marvel Studios","score":94.2,"tr":"zyxwvutsrqp","ca":[[1,""]]}]}
    """.trimIndent()

    private val episodes = """{"v":1,"credit":"TVmaze","shows":[[1396,6,1,"2027-01-08",1799438400,"Back"],[12,1,2,"2027-02-01",0,""]]}"""

    private fun host(extrasText: String = extras, episodesText: String = episodes) {
        files["/extras"] = gzip(extrasText)
        files["/episodes"] = gzip(episodesText)
    }

    private fun expire() = h.prefs.edit().putLong("extras_updated_ms", 1).putLong("episodes_updated_ms", 1).commit()

    @Test
    fun `both files load into their tables`() = runBlocking {
        host()
        assertEquals(true, syncer().refresh(force = false))
        assertEquals(
            setOf(
                TitlePersonRow(1, "Keanu Reeves", "https://artworks.thetvdb.com/banners/person/1.jpg", TitlePersonEntity.CAST, "Neo"),
                TitlePersonRow(-7, "Lana Wachowski", "", TitlePersonEntity.DIRECTOR, ""),
                TitlePersonRow(2, "Carrie-Anne Moss", "", TitlePersonEntity.CAST, "Trinity"),
            ),
            dao.getPeople("MOVIE", 603).toSet(),
        )
        assertEquals(TitlePersonEntity.CREATOR, dao.getPeople("SERIES", 1396).single().role)
        assertEquals("abcdefghijk", dao.getTrailer("MOVIE", 603))
        assertEquals("zyxwvutsrqp", dao.getTrailer("MOVIE", 99))
        assertEquals(3, dao.getTitlesOf(1).size + dao.getTitlesOf(2).size)
        val soon = dao.getUpcoming("MOVIE", "2026-12-24").single()
        assertEquals(
            listOf("Next One", "next one", "2027-06-01", "28,878", "Marvel Studios", "https://b"),
            listOf(soon.title, soon.normalizedTitle, soon.releaseDate, soon.genreIdsCsv, soon.company, soon.backdropUrl),
        )
        assertEquals(NextEpisodeEntity(1396, 6, 1, "2027-01-08", 1_799_438_400_000, "Back"), dao.getNextEpisode(1396))
        assertEquals(0L, dao.getNextEpisode(12)?.airsAtMs)
    }

    @Test
    fun `a saved coming title outlives the daily list it was on`() = runBlocking {
        host()
        syncer().refresh(force = false)
        h.database.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:99", "MOVIE", 1))
        host(extrasText = extras.substringBefore(",\n         \"soon\"") + "}")
        syncer().refresh(force = true)
        assertEquals(99, dao.getUpcoming("MOVIE", "2026-12-24").single().tmdbId)
    }

    @Test
    fun `a fresh copy isn't asked for, an unchanged one isn't loaded, and a new one replaces the old`() = runBlocking {
        host()
        syncer().refresh(force = false)
        asked.clear()
        assertEquals(false, syncer().refresh(force = false))
        assertEquals(emptyList<Pair<String, String?>>(), asked)

        expire()
        assertEquals(false, syncer().refresh(force = false))
        assertEquals(listOf(true, true), asked.map { it.second != null })

        expire()
        host(
            extras.replace(""""ca":[[1,"Neo"],[2,"Trinity"]]""", """"ca":[[2,"Trinity"]]""").replace(""""tr":"abcdefghijk",""", ""),
            """{"shows":[[12,1,3,"2027-03-01",0,""]]}""",
        )
        assertEquals(true, syncer().refresh(force = false))
        assertEquals(listOf("Carrie-Anne Moss", "Lana Wachowski"), dao.getPeople("MOVIE", 603).map { it.name }.sorted())
        assertNull(dao.getTrailer("MOVIE", 603))
        assertNull(dao.getNextEpisode(1396))
        assertEquals(3, dao.getNextEpisode(12)?.episodeNumber)

        asked.clear()
        assertEquals(true, syncer().refresh(force = true))
        assertEquals(listOf(null, null), asked.map { it.second })
    }

    @Test
    fun `a missing, cut off or wrong file leaves the old rows, and the other file still loads`() = runBlocking {
        host()
        syncer().refresh(force = false)
        val cutInside = gzip(extras.substringBefore(""","soon""""))
        val cutZip = gzip(extras).let { it.copyOf(it.size / 2) }
        val wrong = gzip("""{"v":1,"people":[],"titles":[]}""")
        for (bad in listOf(cutInside, cutZip, wrong, "<html>".toByteArray(), null)) {
            if (bad == null) files.remove("/extras") else files["/extras"] = bad
            expire()
            assertEquals(false, syncer().refresh(force = false))
            assertEquals(3, dao.countPeople())
            assertEquals(3, dao.getPeople("MOVIE", 603).size)
            assertEquals("Next One", dao.getUpcomingTitle("MOVIE", 99)?.title)
        }
        files["/episodes"] = gzip("""{"shows":[[12,9,9,"2027-03-01",0,""]]}""")
        expire()
        assertEquals(true, syncer().refresh(force = false))
        assertEquals(9, dao.getNextEpisode(12)?.seasonNumber)
    }

    @Test
    fun `an app update asks again, and a build without extras does nothing`() = runBlocking {
        host()
        syncer().refresh(force = false)
        asked.clear()
        syncer(appUpdatedMs = { Long.MAX_VALUE }).refresh(force = false)
        assertEquals(2, asked.size)

        asked.clear()
        val none = TitleExtrasSyncer(h.context, h.database, OkHttpClient(), h.prefs, { 0L }, CatalogSource.TMDB, "", "")
        assertEquals(false, none.refresh(force = true))
        assertEquals(emptyList<Pair<String, String?>>(), asked)
    }

    @Test
    fun `changing the catalogue source empties the tables`() = runBlocking {
        host()
        syncer().refresh(force = false)
        h.prefs.edit().putString(CatalogSyncer.KEY_CATALOG_SOURCE, "TVDB").commit()
        CatalogSyncer(
            h.database, XtreamClient(), XmltvParser(), TmdbSnapshotClient(h.context), h.prefs, MutableStateFlow(SyncProgress()), { 0L },
        ).dropOtherSource(CatalogSource.TMDB)
        assertEquals(0, dao.countPeople() + dao.countNextEpisodes() + dao.getTitlesOf(1).size)
        assertNull(dao.getTrailer("MOVIE", 603))
        assertNull(dao.getUpcomingTitle("MOVIE", 99))
        assertEquals(0L, h.prefs.getLong("extras_updated_ms", 0L))
    }
}
