package com.slate.tv.data.repo

import com.slate.tv.data.db.PlaylistConfigEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistMirrorTest {

    @Test
    fun roundTripsXtreamAndM3uPlaylists() {
        val original = listOf(
            PlaylistConfigEntity(
                id = 1L,
                name = "Primary Xtream",
                protocol = "XTREAM",
                host = "http://tv.example.com:8080",
                username = "alice",
                password = "secret",
                xmltvUrl = "http://tv.example.com:8080/xmltv.php?username=alice&password=secret",
                preferredLanguage = "EN",
                isActive = true,
                priority = 10,
            ),
            PlaylistConfigEntity(
                id = 2L,
                name = "Backup M3U",
                protocol = "M3U",
                host = "",
                username = "",
                password = "",
                m3uUrl = "https://example.com/list.m3u",
                xmltvUrl = "https://example.com/epg.xml",
                preferredLanguage = "FR",
                isActive = false,
                priority = 2,
            ),
        )

        val encoded = SlateRepository.encodePlaylistsMirror(original)
        val decoded = SlateRepository.decodePlaylistsMirror(encoded)

        assertEquals(2, decoded.size)
        assertEquals("Primary Xtream", decoded[0].name)
        assertEquals("XTREAM", decoded[0].protocol)
        assertEquals("http://tv.example.com:8080", decoded[0].host)
        assertEquals("alice", decoded[0].username)
        assertEquals("secret", decoded[0].password)
        assertEquals(true, decoded[0].isActive)
        assertEquals(10, decoded[0].priority)

        assertEquals("Backup M3U", decoded[1].name)
        assertEquals("M3U", decoded[1].protocol)
        assertEquals("https://example.com/list.m3u", decoded[1].m3uUrl)
        assertEquals(false, decoded[1].isActive)
        assertEquals(2, decoded[1].priority)
    }

    @Test
    fun keepsAPersonalSourceThatHasOnlyItsExtraConfig() {
        val share = PlaylistConfigEntity(
            name = "NAS",
            protocol = "SMB",
            host = "",
            username = "",
            password = "",
            extraConfigJson = """{"share":"media"}""",
        )

        val decoded = SlateRepository.decodePlaylistsMirror(SlateRepository.encodePlaylistsMirror(listOf(share)))

        assertEquals(share.extraConfigJson, decoded.single().extraConfigJson)
    }
}
