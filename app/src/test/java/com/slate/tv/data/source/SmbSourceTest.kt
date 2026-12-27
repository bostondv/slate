package com.slate.tv.data.source

import android.app.Application
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.remote.FakeSmbFiles
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.data.repo.SlateRepository
import com.slate.tv.domain.RawProviderVodEntry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A media server holding one copy of The Matrix. */
private class OneFilmServer(override val protocol: String) : MediaSourceAdapter {
    override val setupFields = emptyList<SetupField>()
    override fun isSameSource(existing: PlaylistConfigEntity, fields: Map<String, String>) = false
    override suspend fun connect(fields: Map<String, String>) =
        PlaylistConfigEntity(name = protocol, protocol = protocol, host = protocol, username = "", password = "")

    override suspend fun syncCatalog(source: PlaylistConfigEntity) = SourceCatalog(
        movieCategories = listOf(VodCategoryEntity(source.id, "MOVIE", protocol, protocol, 0)),
        movies = listOf(
            RawProviderVodEntry(
                "$protocol-1", "MOVIE", "The Matrix (1999)", "mkv",
                MediaSourceUri(source.id, "1").toString(), "", protocol, protocol,
            ),
        ),
    )

    override suspend fun resolvePlayback(source: PlaylistConfigEntity, ref: String) = ref
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SmbSourceTest {

    private val harness = RepoHarness()
    private val files = FakeSmbFiles(
        "Movies/The.Matrix.1999.1080p.mkv",
        "Movies/The.Matrix.1999.1080p.en.srt",
        "Movies/Holiday (2020)/Holiday (2020).mp4",
        "Movies/Holiday (2020)/poster.jpg",
        "TV/Home Show/Season 01/Home Show S01E01.mkv",
        "TV/Home Show/Season 01/Home Show S01E02.mkv",
    )
    private val repository = SlateRepository(
        harness.context,
        harness.database,
        sources = MediaSourceRegistry(
            listOf(
                SmbSourceAdapter(files),
                OneFilmServer(SourceProtocol.PLEX),
                OneFilmServer(SourceProtocol.JELLYFIN),
            ),
        ),
    )

    @Before
    fun start() = runBlocking {
        harness.seedCatalogue()
        harness.database.tmdbCatalogDao().insertBatch(
            listOf(
                TmdbCatalogEntity(
                    tmdbId = 900, mediaType = "SERIES", canonicalTitle = "Home Show", normalizedTitle = "home show",
                    releaseDate = "2018-01-01", latestReleaseDate = "2018-01-01", releaseYear = 2018, runtime = 30,
                    popularity = 1f, voteAverage = 7f, voteCount = 10, genreIdsCsv = "35",
                    providerMask = 0, microGenreMask = 0, certification = "", posterPath = "/s.jpg",
                    backdropPath = "/sb.jpg", recommendedIdsCsv = "",
                ),
            ),
        )
    }

    @After
    fun close() = harness.close()

    @Test
    fun `the shared copy outranks Plex, Jellyfin and IPTV`() = runBlocking {
        harness.provider.account("u").movies = listOf(Triple("7", "The Matrix (1999)", "1"))
        harness.addXtream("u")
        repository.saveSourcePlaylist(SourceProtocol.PLEX, "", emptyMap())
        repository.saveSourcePlaylist(SourceProtocol.JELLYFIN, "", emptyMap())
        val share = addShare()
        repository.syncAll()

        assertEquals(30, share.priority)
        val matrix = harness.database.vodDao().getAllByType("MOVIE").single { it.tmdbId == 603 }
        assertEquals(share.id, matrix.playlistId)
        assertEquals(4, matrix.sourceCount)
        assertTrue(matrix.posterUrl.endsWith("/m.jpg"))
        val request = repository.buildPlaybackRequestForItem(matrix.itemKey)!!
        assertEquals(share.id, MediaSourceUri.parse(request.sources.first().streamUrl)!!.sourceId)
    }

    @Test
    fun `an unmatched film keeps the poster beside it`() = runBlocking {
        addShare()
        repository.syncAll()

        val holiday = harness.database.vodDao().getAllByType("MOVIE").single { it.tmdbId == null }
        val art = repository.openSourceImage(holiday.posterUrl)!!.use { it.readBytes() }
        assertEquals("Movies/Holiday (2020)/poster.jpg", String(art))
    }

    @Test
    fun `episodes and subtitles play through the loopback proxy`() = runBlocking {
        addShare()
        repository.syncAll()

        val show = harness.database.vodDao().getAllByType("SERIES").single()
        assertEquals(900, show.tmdbId)
        val episodes = repository.getSeriesEpisodes(show.itemKey).getValue(1)
        assertEquals(listOf(1, 2), episodes.map { it.episodeNumber })
        assertEquals("TV/Home Show/Season 01/Home Show S01E01.mkv", read(repository.resolveStreamUrl(episodes[0].streamUrl)))

        val matrix = harness.database.vodDao().getAllByType("MOVIE").single { it.tmdbId == 603 }
        val stream = repository.buildPlaybackRequestForItem(matrix.itemKey)!!.sources.first().streamUrl
        val subtitle = repository.sourceSubtitles(stream).single()
        assertEquals("en", subtitle.language)
        assertEquals("Movies/The.Matrix.1999.1080p.en.srt", read(subtitle.url))
    }

    @Test
    fun `a folder that isn't there saves nothing`() = runBlocking {
        val error = runCatching { addShare(movies = "Films") }.exceptionOrNull()

        assertTrue(error is java.io.IOException)
        assertTrue(harness.database.playlistDao().getAll().isEmpty())
    }

    @Test
    fun `adding the same share again updates it`() = runBlocking {
        val first = addShare()
        val again = addShare()

        assertEquals(first.id, again.id)
        assertEquals(1, harness.database.playlistDao().getAll().size)
    }

    private fun read(url: String): String = OkHttpClient().newCall(Request.Builder().url(url).build())
        .execute().use { it.body!!.string() }

    private suspend fun addShare(movies: String = "Movies"): PlaylistConfigEntity = repository.saveSourcePlaylist(
        SourceProtocol.SMB,
        "",
        mapOf(
            SmbSourceAdapter.FIELD_HOST to "smb://nas",
            SmbSourceAdapter.FIELD_SHARE to "media",
            SmbSourceAdapter.FIELD_MOVIES to movies,
            SmbSourceAdapter.FIELD_SERIES to "TV",
        ),
    )
}
