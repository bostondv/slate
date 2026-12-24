package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.data.remote.TitleRatings
import com.slate.tv.data.remote.TmdbSnapshotClient
import com.slate.tv.data.remote.XmltvParser
import com.slate.tv.data.remote.XtreamClient
import com.slate.tv.domain.CatalogMatcher
import com.slate.tv.domain.CatalogSource
import com.slate.tv.domain.RawProviderVodEntry
import com.slate.tv.domain.SyncProgress
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** The catalogue written by snapshot-builder/build_tvdb_snapshot.py, read the way the app reads it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TvdbCatalogueTest {
    private val h = RepoHarness()

    @After
    fun close() = h.close()

    private val file = """
        {"version":1,"items":[
        {"id":603,"t":"M","ti":"The Matrix","nt":"matrix","rd":"1999-03-31","ld":"1999-03-31","y":1999,"rt":136,"p":30.1,"va":0,"vc":9000,
         "g":[28,878],"pm":0,"mm":0,"c":"R","pp":"$ART/m_t.jpg","bp":"$ART/m.jpg","ov":"A hacker.","ca":"Keanu Reeves, Carrie-Anne Moss","im":"tt0133093","rec":[604]},
        {"id":1000000169,"t":"S","ti":"Little Known","nt":"little known","rd":"2020-01-01","ld":"2021-01-01","y":2020,"rt":50,"p":2,"va":0,"vc":60,
         "g":[18],"pm":0,"mm":0,"c":"","pp":"$ART/l_t.jpg","bp":"","ov":"","ca":"","im":"","rec":[]}]}
    """.trimIndent()

    private fun read(): List<TmdbCatalogEntity> = runBlocking {
        val rows = ArrayList<TmdbCatalogEntity>()
        TmdbSnapshotClient(h.context).parseSnapshotStream(file.byteInputStream()) { rows += it }
        rows
    }

    @Test
    fun `cast and IMDb id come from the file`() {
        val matrix = read().first()
        assertEquals("Keanu Reeves, Carrie-Anne Moss", matrix.castCsv)
        assertEquals("tt0133093", matrix.imdbId)
    }

    @Test
    fun `artwork keeps its own address and the rating shown is the playlist's`() {
        fun match(vararg entries: RawProviderVodEntry) =
            CatalogMatcher(read()).matchAndCollapse(playlistId = 1L, entries = entries.toList(), preferredLanguage = "EN").items
        val copy = RawProviderVodEntry("1", "MOVIE", "The Matrix (1999)", "mp4", "http://x/1.mp4", "", "1", "Movies", providerRating = 8.2f)
        val matrix = match(copy).single()
        assertEquals("MOVIE:tmdb:603", matrix.itemKey)
        assertEquals("$ART/m_t.jpg", matrix.posterUrl)
        assertEquals("$ART/m.jpg", matrix.backdropUrl)
        assertEquals(8.2f, matrix.voteAverage)
        assertEquals(0f, match(copy.copy(providerRating = 0f)).single().voteAverage)
        assertEquals("SERIES:tmdb:1000000169", match(copy.copy(mediaType = "SERIES", rawTitle = "Little Known")).single().itemKey)
    }

    @Test
    fun `ratings join by IMDb id and beat the playlist's`() {
        val file = """{"version":1,"films":{"tt0133093":7.6},"series":{"tt0133093":9.9,"tt1":8.1}}"""
        val rows = TitleRatings.parse(file.byteInputStream()).addTo(read())
        assertEquals(listOf(7.6f, 0f), rows.map { it.voteAverage })
        val copy = RawProviderVodEntry("1", "MOVIE", "The Matrix (1999)", "mp4", "http://x/1.mp4", "", "1", "Movies", providerRating = 2f)
        val items = CatalogMatcher(rows).matchAndCollapse(playlistId = 1L, entries = listOf(copy), preferredLanguage = "EN").items
        assertEquals(7.6f, items.single().voteAverage)
    }

    @Test
    fun `hosted ratings are used, and the bundled ones when they fail`() {
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response = when (session.uri) {
                "/good" -> {
                    val zipped = ByteArrayOutputStream()
                    GZIPOutputStream(zipped).use { it.write("""{"films":{"tt0133093":7.6},"series":{"tt1":8.1}}""".toByteArray()) }
                    newFixedLengthResponse(Response.Status.OK, "application/gzip", zipped.toByteArray().inputStream(), zipped.size().toLong())
                }
                "/broken" -> newFixedLengthResponse("{\"films\":{")
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
            }
        }.apply { start() }
        fun rating(source: CatalogSource, path: String) = TmdbSnapshotClient(h.context)
            .loadRatings(source, "http://127.0.0.1:${server.listeningPort}/$path").addTo(read()).first().voteAverage
        try {
            assertEquals(7.6f, rating(CatalogSource.TVDB, "good"))
            assertEquals(0f, rating(CatalogSource.TMDB, "good"))
            val bundled = TmdbSnapshotClient(h.context).loadRatings(CatalogSource.TVDB).addTo(read()).first().voteAverage
            assertEquals(listOf(bundled, bundled), listOf("broken", "missing").map { rating(CatalogSource.TVDB, it) })
        } finally {
            server.stop()
        }
    }

    @Test
    fun `changing the source starts from an empty catalogue, and only then`() = runBlocking {
        val dao = h.database.tmdbCatalogDao()
        val syncer = CatalogSyncer(
            h.database, XtreamClient(), XmltvParser(), TmdbSnapshotClient(h.context), h.prefs, MutableStateFlow(SyncProgress()), { 0L },
        )
        h.seedCatalogue()
        syncer.dropOtherSource(CatalogSource.TMDB)
        assertEquals(1, dao.getCount())
        syncer.dropOtherSource(CatalogSource.TVDB)
        assertEquals(0, dao.getCount())
        assertEquals(0L, h.prefs.getLong(CatalogSyncer.KEY_SNAPSHOT_UPDATED_MS, 0L))
        h.seedCatalogue()
        syncer.dropOtherSource(CatalogSource.TVDB)
        assertEquals(1, dao.getCount())
    }

    @Test
    fun `only real TMDB ids are sent to other services`() {
        assertEquals(listOf(false, true, false), listOf(0, 603, 1_000_000_169).map(CatalogSource::isTmdbId))
        assertEquals("https://t/p/a.jpg", CatalogSource.imageUrl("https://t/p", "/a.jpg"))
        assertEquals("", CatalogSource.imageUrl("https://t/p", ""))
    }

    private companion object {
        const val ART = "https://artworks.thetvdb.com/banners"
    }
}
