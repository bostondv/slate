package com.slate.tv.data.repo

import com.slate.tv.data.remote.FakeStalkerPortal
import com.slate.tv.data.remote.LocalQrSetupServer
import com.slate.tv.data.remote.PlaylistSetupSubmission
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.domain.LiveSubTab
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
class StalkerSyncAndSetupTest {

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    @Test
    fun `QR setup server exposes MAC Portal tab, validates MAC, and emits Stalker submission`() {
        var received: PlaylistSetupSubmission? = null
        val server = LocalQrSetupServer(
            port = freePort(),
            accessCode = "mac123",
            defaultMac = "00:1A:79:11:22:33",
            onCredentialsSubmitted = { received = it },
        )
        server.start()
        val client = OkHttpClient()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}/mac123"
            val html = client.newCall(Request.Builder().url("$base/setup").get().build()).execute().use {
                assertEquals(200, it.code)
                it.body!!.string()
            }
            assertTrue(html.contains("MAC Portal"))
            assertTrue(html.contains("id=\"stalker-fields\""))
            assertTrue(html.contains("value=\"00:1A:79:11:22:33\""))

            // Rejects invalid MAC
            client.newCall(
                Request.Builder()
                    .url("$base/setup")
                    .post(
                        FormBody.Builder()
                            .add("mode", "STALKER")
                            .add("name", "Living Room")
                            .add("portal_url", "http://portal.example.com/c")
                            .add("mac_address", "not-a-mac")
                            .build(),
                    )
                    .build(),
            ).execute().use { resp ->
                assertEquals(400, resp.code)
                assertTrue(resp.body!!.string().contains("valid MAC address"))
            }
            assertNull(received)

            // Accepts valid MAC and normalizes it
            client.newCall(
                Request.Builder()
                    .url("$base/setup")
                    .post(
                        FormBody.Builder()
                            .add("mode", "STALKER")
                            .add("name", "Living Room")
                            .add("portal_url", "portal.example.com/c/")
                            .add("mac_address", "00-1a-79-aa-bb-cc")
                            .add("lang", "EN")
                            .build(),
                    )
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            val sub = received as? PlaylistSetupSubmission.Stalker
            assertNotNull(sub)
            assertEquals("Living Room", sub!!.name)
            assertEquals("http://portal.example.com/c", sub.portalUrl)
            assertEquals("00:1A:79:AA:BB:CC", sub.macAddress)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `Stalker playlist syncs live, EPG, movies, series, resolves links, and unlocks PIN reset`() = runTest {
        val harness = RepoHarness()
        val portal = FakeStalkerPortal().apply { start() }
        try {
            harness.seedCatalogue()
            val saved = harness.repository.saveStalkerPlaylist(
                name = "Test MAC",
                portalUrl = "${portal.origin}/c",
                macAddress = "00:1a:79:12:34:56",
            )
            assertEquals("STALKER", saved.protocol)
            assertEquals("00:1A:79:12:34:56", saved.username)

            harness.repository.syncAll(forceSnapshotRefresh = false)

            val live = harness.repository.getLiveChannels(LiveSubTab.ALL)
            assertEquals(2, live.size)
            val bbc = live.first { it.channelName == "BBC World" }
            assertEquals("Evening News", bbc.nowTitle)

            val liveReq = harness.repository.buildPlaybackRequestForLive(bbc.channelKey)
            assertNotNull(liveReq)
            val rawUri = liveReq!!.sources.single().streamUrl
            assertTrue(rawUri.startsWith("${StalkerClient.SCHEME}://"))
            val resolvedLive = harness.repository.resolveStreamUrl(rawUri)
            assertEquals("http://cdn.example.com/live/101.ts?tok=fresh", resolvedLive)

            // Movies matched against seeded TMDB catalogue ("The Matrix")
            val movies = harness.database.vodDao().getItemsByMediaType(saved.id, "MOVIE")
            assertTrue(movies.any { it.title == "The Matrix" && it.tmdbId == 603 })

            // Series & lazy episodes
            val series = harness.database.vodDao().getItemsByMediaType(saved.id, "SERIES")
            val dark = series.first { it.title == "Dark" }
            val seasons = harness.repository.getSeriesEpisodes(dark.itemKey)
            assertEquals(2, seasons[1]?.size)
            val resolvedEp = harness.repository.resolveStreamUrl(seasons[1]!![1].streamUrl)
            assertEquals("http://cdn.example.com/series/s1/ep2.mp4", resolvedEp)

            // PIN reset accepts MAC address (in any casing/delimiter format)
            val profile = harness.repository.createProfile("Home", isKids = false, pin = "1234", accentHex = 0xFF3B82F6L)!!
            assertNull(harness.repository.resetProfilePin(profile.id, "00-1a-79-12-34-56", "4321"))
        } finally {
            portal.stop()
            harness.close()
        }
    }
}
