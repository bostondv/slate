package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.remote.parse
import com.slate.tv.data.remote.parseSnapshotStream
import com.slate.tv.data.db.SavedItemEntity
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
import org.junit.Assert.assertTrue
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
        assertEquals("", matrix.tagsCsv)
    }

    @Test
    fun `content tags resolve from the shared list and stay empty when absent`() = runBlocking {
        val withTags = """
            {"version":1,"tags":["heist","time travel","small town"],"items":[
            {"id":603,"t":"M","ti":"The Matrix","nt":"matrix","rd":"1999-03-31","ld":"1999-03-31","y":1999,"rt":136,"p":30.1,"va":0,"vc":9000,
             "g":[28,878],"pm":0,"mm":0,"c":"R","pp":"$ART/m_t.jpg","bp":"$ART/m.jpg","ov":"A hacker.","ca":"","im":"tt0133093","rec":[604],"tg":[0,2,99]},
            {"id":1000000169,"t":"S","ti":"Little Known","nt":"little known","rd":"2020-01-01","ld":"2021-01-01","y":2020,"rt":50,"p":2,"va":0,"vc":60,
             "g":[18],"pm":0,"mm":0,"c":"","pp":"$ART/l_t.jpg","bp":"","ov":"","ca":"","im":"","rec":[]}]}
        """.trimIndent()
        val rows = ArrayList<TmdbCatalogEntity>()
        TmdbSnapshotClient(h.context).parseSnapshotStream(withTags.byteInputStream()) { rows += it }
        assertEquals(listOf("heist,small town", ""), rows.map { it.tagsCsv })
        val copy = RawProviderVodEntry("1", "MOVIE", "The Matrix (1999)", "mp4", "http://x/1.mp4", "", "1", "Movies", providerRating = 8.2f)
        val matched = CatalogMatcher(rows).matchAndCollapse(playlistId = 1L, entries = listOf(copy), preferredLanguage = "EN").items.single()
        assertEquals("heist,small town", matched.tagsCsv)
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
    fun `hosted ratings are used, and the bundled ones when they fail`() = runBlocking<Unit> {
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
        suspend fun rating(source: CatalogSource, path: String) = TmdbSnapshotClient(h.context)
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
    fun `history and saved titles follow a title whose id changes with the source`() = runBlocking {
        val db = h.database
        val user = h.provider.account("viewer")
        fun title(id: Int, name: String) = read().first().copy(tmdbId = id, canonicalTitle = name, normalizedTitle = name.lowercase())
        suspend fun catalogue(vararg rows: TmdbCatalogEntity) {
            db.tmdbCatalogDao().clearAll()
            db.tmdbCatalogDao().insertBatch(rows.toList())
        }
        h.seedCatalogue()
        user.movies = listOf(Triple("1", "Gone (1999)", "1"), Triple("2", "Renumbered (1999)", "1"), Triple("3", "Replaced (1999)", "1"))
        catalogue(title(11, "Gone"), title(12, "Renumbered"), title(13, "Replaced"))
        h.addXtream("viewer")
        h.repository.syncAll(forceSnapshotRefresh = false)
        for (id in 11..13) {
            db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:$id", "MOVIE", id.toLong()))
        }

        // The provider also gives stream 3 to a different film
        user.movies = user.movies.dropLast(1) + Triple("3", "Another Film (1999)", "1")
        catalogue(title(CatalogSource.TVDB_ID_BASE + 5, "Renumbered"))
        h.repository.syncAll(forceSnapshotRefresh = false)
        assertEquals(
            mapOf("MOVIE:raw:1" to 11L, "MOVIE:tmdb:1000000005" to 12L, "MOVIE:tmdb:13" to 13L),
            db.savedItemDao().getAllEntries().associate { it.itemKey to it.savedAtMs },
        )
    }

    @Test
    fun `a watched title is found again by name after it, its playlist or the whole app was gone`() = runBlocking {
        val db = h.database
        val user = h.provider.account("viewer")
        user.movies = listOf(Triple("1", "The Matrix (1999)", "1"), Triple("2", "Home Film (2020)", "1"))
        h.seedCatalogue()
        h.addXtream("viewer")
        h.repository.syncAll(forceSnapshotRefresh = false)
        db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:603", "MOVIE", 1))
        db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:raw:2", "MOVIE", 2))
        val backup = h.repository.exportEncryptedBackup("pass phrase")
        suspend fun saved() = db.savedItemDao().getAllEntries().associate { it.itemKey to it.savedAtMs }

        // The provider drops the film, then lists it under a new id while the catalogue no longer has it
        user.movies = user.movies.drop(1)
        h.repository.syncAll(forceSnapshotRefresh = false)
        assertEquals(mapOf("MOVIE:tmdb:603" to 1L, "MOVIE:raw:2" to 2L), saved())
        db.tmdbCatalogDao().clearAll()
        db.tmdbCatalogDao().insertBatch(listOf(read().first().copy(tmdbId = 99, canonicalTitle = "Else", normalizedTitle = "else")))
        user.movies = user.movies + Triple("8", "The Matrix (1999) 4K", "1")
        h.repository.syncAll(forceSnapshotRefresh = false)
        assertEquals(mapOf("MOVIE:raw:8" to 1L, "MOVIE:raw:2" to 2L), saved())

        // The playlist is removed and added again with other stream ids
        h.repository.deletePlaylist(db.playlistDao().getAll().single().id)
        user.movies = listOf(Triple("51", "The Matrix (1999)", "1"), Triple("52", "Home Film (2020)", "1"))
        h.addXtream("viewer")
        h.repository.syncAll(forceSnapshotRefresh = false)
        assertEquals(mapOf("MOVIE:raw:51" to 1L, "MOVIE:raw:52" to 2L), saved())

        // A backup made while the film had a catalogue id
        db.savedItemDao().deleteForProfile(1)
        assertTrue(h.repository.importEncryptedBackup(backup, "pass phrase"))
        assertEquals(mapOf("MOVIE:raw:51" to 1L, "MOVIE:raw:52" to 2L), saved())
    }

    @Test
    fun `changing the source starts from an empty catalogue, and only then`() = runBlocking {
        val dao = h.database.tmdbCatalogDao()
        val syncer = CatalogSyncer(
            h.database, XtreamClient(), XmltvParser(), TmdbSnapshotClient(h.context), h.prefs, MutableStateFlow(SyncProgress()), { 0L },
        )
        fun source(name: String?) = h.prefs.edit().putString(CatalogSyncer.KEY_CATALOG_SOURCE, name).commit()
        h.seedCatalogue()
        source(null) // as versions that only knew TMDB left it
        syncer.dropOtherSource(CatalogSource.TMDB)
        assertEquals(1, dao.getCount())
        syncer.dropOtherSource(CatalogSource.TVDB)
        assertEquals(0, dao.getCount())
        assertEquals(0L, h.prefs.getLong(CatalogSyncer.KEY_SNAPSHOT_UPDATED_MS, 0L))
        h.seedCatalogue()
        source("TVDB")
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
