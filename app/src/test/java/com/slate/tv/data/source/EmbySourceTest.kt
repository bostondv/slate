package com.slate.tv.data.source

import android.app.Application
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.remote.ProviderHttpException
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.data.repo.SlateRepository
import com.slate.tv.domain.MediaType
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Emby answers [FakeJellyfin]'s API, but only to calls signed with its own headers. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class EmbySourceTest {

    private val harness = RepoHarness()
    private val emby = FakeJellyfin { headers ->
        headers["x-emby-token"] == FakeJellyfin.TOKEN &&
            headers["x-emby-authorization"].orEmpty().startsWith("Emby Client=\"SLATE\"") &&
            "authorization" !in headers
    }
    private val adapter = EmbySourceAdapter()
    private val repository = SlateRepository(
        harness.context,
        harness.database,
        sources = MediaSourceRegistry(listOf(adapter)),
    )

    @Before
    fun start() {
        emby.start()
        runBlocking { harness.seedCatalogue() }
    }

    @After
    fun close() {
        emby.stop()
        harness.close()
    }

    @Test
    fun `signing in stores an Emby source with a token and no password`() = runBlocking {
        val saved = addEmby()

        assertEquals("EMBY", saved.protocol)
        assertEquals("Emby", saved.name)
        assertEquals(20, saved.priority)
        assertEquals("sam", saved.username)
        assertEquals("", saved.password)
        assertEquals(FakeJellyfin.TOKEN, JSONObject(saved.extraConfigJson).getString("token"))
        assertEquals(saved.id, addEmby().id)
    }

    @Test
    fun `a wrong password is refused and nothing is saved`() = runBlocking {
        val error = runCatching { addEmby(password = "wrong") }.exceptionOrNull()

        assertTrue(error is ProviderHttpException)
        assertTrue(harness.database.playlistDao().getAll().isEmpty())
    }

    @Test
    fun `there is no Quick Connect`() = runBlocking {
        val fields = mapOf(JellyfinSourceAdapter.FIELD_URL to emby.host)

        assertNull(adapter.beginPairing(fields))
        val error = runCatching { adapter.connect(fields) }.exceptionOrNull()
        assertEquals("Enter a username", error?.message)
    }

    @Test
    fun `films match by provider id, outrank IPTV and play from the server`() = runBlocking {
        harness.provider.account("u").movies = listOf(Triple("7", "The Matrix (1999)", "1"))
        harness.addXtream("u")
        val server = addEmby()
        repository.syncAll()

        val matrix = harness.database.vodDao().getAllByType("MOVIE").single { it.tmdbId == 603 }
        assertEquals(server.id, matrix.playlistId)
        assertEquals(2, matrix.sourceCount)
        val request = repository.buildPlaybackRequestForItem(matrix.itemKey)!!
        val stream = request.sources.first().streamUrl
        assertEquals(
            "${emby.host}/Videos/m1/stream?static=true&mediaSourceId=src-m1&api_key=good-token",
            repository.resolveStreamUrl(stream),
        )
        assertEquals(
            listOf("${emby.host}/Videos/m1/src-m1/Subtitles/2/Stream.srt?api_key=good-token"),
            repository.sourceSubtitles(stream).map { it.url },
        )
    }

    @Test
    fun `episodes and Live TV carry Emby's own ids`() = runBlocking {
        val server = addEmby()
        repository.syncAll()
        val show = harness.database.vodDao().getAllByType("SERIES").single()
        val channel = harness.database.liveDao().getRawChannels(server.id).single()

        assertEquals(
            listOf("emby-e1", "emby-e2"),
            repository.getSeriesEpisodes(show.itemKey).getValue(1).map { it.episodeId },
        )
        assertEquals("${server.id}:live:emby-c1", channel.channelKey)
        assertEquals("Emby Live TV", channel.categoryName)

        val address = repository.resolveStreamUrl(channel.streamUrl)
        repository.releaseStreamUrl(address)

        assertEquals(listOf("close tuner-1"), emby.reports.toList())
    }

    @Test
    fun `watch state goes both ways`() = runBlocking {
        addEmby()
        repository.syncAll()
        val film = harness.database.vodDao().getAllByType("MOVIE").single { it.tmdbId == 603 }.itemKey

        repository.recordVodProgress(film, MediaType.MOVIE, "The Matrix", "", "", 60_000, 1_000_000)
        awaitReports(2)
        repository.setWatched(film, null, true)
        awaitReports(3)
        assertEquals(
            listOf("Sessions/Playing m1 600000000", "Sessions/Playing/Progress m1 600000000", "POST m1"),
            emby.reports.toList(),
        )

        emby.userData["m1"] = JSONObject()
            .put("PlaybackPositionTicks", 5_000_000_000L)
            // Emby writes seven decimal places
            .put("LastPlayedDate", Instant.now().plusSeconds(60).toString().substringBefore('.').removeSuffix("Z") + ".0000000Z")
        assertEquals(500_000, repository.buildPlaybackRequestForItem(film)!!.startPositionMs)
    }

    private suspend fun addEmby(password: String = FakeJellyfin.PASSWORD): PlaylistConfigEntity =
        repository.saveSourcePlaylist(
            SourceProtocol.EMBY,
            "",
            mapOf(
                JellyfinSourceAdapter.FIELD_URL to emby.host,
                JellyfinSourceAdapter.FIELD_USERNAME to "sam",
                JellyfinSourceAdapter.FIELD_PASSWORD to password,
            ),
        )

    /** Reports go out on their own after the call that made them returns. */
    private fun awaitReports(count: Int) {
        val deadline = System.currentTimeMillis() + 5_000
        while (emby.reports.size < count && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(emby.reports.toString(), count, emby.reports.size)
    }
}
