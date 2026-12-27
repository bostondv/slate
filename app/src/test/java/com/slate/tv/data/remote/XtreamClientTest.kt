package com.slate.tv.data.remote

import kotlinx.io.writeString
import kotlinx.io.Buffer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class XtreamClientTest {

    private val client = XtreamClient()

    @Test
    fun `parses live streams from JSON array with standard fields`() = runTest {
        val json = """
            [
              {
                "num": 10,
                "name": "ESPN HD",
                "stream_id": 101,
                "stream_icon": "https://img.example/espn.png",
                "epg_channel_id": "espn.us",
                "category_id": "5",
                "tv_archive": 1,
                "tv_archive_duration": 3
              }
            ]
        """.trimIndent()

        val items = mutableListOf<XtreamLiveStream>()
        client.streamLiveStreamsFromStream(
            inputStream = Buffer().apply { writeString(json) },
            baseHost = "http://provider.example:8080",
            username = "alice",
            password = "secret",
        ) { batch -> items.addAll(batch) }

        assertEquals(1, items.size)
        val ch = items[0]
        assertEquals("101", ch.streamId)
        assertEquals(10, ch.num)
        assertEquals("ESPN HD", ch.name)
        assertEquals("http://provider.example:8080/live/alice/secret/101.ts", ch.streamUrl)
        assertEquals(true, ch.tvArchive)
        assertEquals(3, ch.tvArchiveDays)
    }

    @Test
    fun `parses live streams from JSON object map with id title and direct_source`() = runTest {
        val json = """
            {
              "0": {
                "id": "555",
                "title": "Cinder Sports 1",
                "direct_source": "https://cdn.cinder.example/live/sports1.m3u8",
                "epg_channel_id": "cinder.sports1",
                "category_id": "12"
              },
              "1": {
                "stream_id": "556",
                "name": "Cinder News",
                "direct_source": "",
                "category_id": "12"
              }
            }
        """.trimIndent()

        val items = mutableListOf<XtreamLiveStream>()
        client.streamLiveStreamsFromStream(
            inputStream = Buffer().apply { writeString(json) },
            baseHost = "https://cinder.example",
            username = "bob",
            password = "pw",
        ) { batch -> items.addAll(batch) }

        assertEquals(2, items.size)
        val byId = items.associateBy { it.streamId }

        val sports = byId.getValue("555")
        assertEquals("Cinder Sports 1", sports.name)
        assertEquals("https://cdn.cinder.example/live/sports1.m3u8", sports.streamUrl)
        assertEquals("cinder.sports1", sports.epgChannelId)

        val news = byId.getValue("556")
        assertEquals("Cinder News", news.name)
        assertEquals("https://cinder.example/live/bob/pw/556.ts", news.streamUrl)
    }

    @Test
    fun `parses categories from both JSON array and JSON object map`() = runTest {
        val objectMapJson = """
            {
              "0": {"category_id": "1", "category_name": "News"},
              "1": {"category_id": "2", "category_name": "Sports"}
            }
        """.trimIndent()
        val arrayJson = """
            [
              {"category_id": "10", "category_name": "Entertainment"}
            ]
        """.trimIndent()

        val fromObj = client.parseCategoriesFromStream(
            Buffer().apply { writeString(objectMapJson) },
        )
        val fromArr = client.parseCategoriesFromStream(
            Buffer().apply { writeString(arrayJson) },
        )

        assertEquals(2, fromObj.size)
        assertEquals(setOf("News", "Sports"), fromObj.map { it.categoryName }.toSet())
        assertEquals(1, fromArr.size)
        assertEquals("Entertainment", fromArr[0].categoryName)
    }

    @Test
    fun `parses M3U with EXTGRP unquoted attrs and prioritizes live URLs over series regex`() = runTest {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id=espn.us tvg-logo="https://img.example/espn.png",ESPN Live S01E01
            #EXTGRP:Sports
            https://host.example/live/user/pass/9001.ts
            #EXTINF:-1 tvg-id=hbo.us group-title=Movies,HBO Live Feed S02E05
            https://cdn.example/hls/hbo.m3u8?token=abc
            #EXTINF:-1 group-title="TV Shows",Breaking Bad S01E01
            https://host.example/series/user/pass/44.mkv
            #EXTINF:-1 group-title="Cinema",Dune Part Two
            https://host.example/movie/user/pass/77.mp4
        """.trimIndent()

        val entries = mutableListOf<M3uEntry>()
        client.streamM3uFromStream(
            inputStream = ByteArrayInputStream(m3u.toByteArray(StandardCharsets.UTF_8)),
        ) { batch -> entries.addAll(batch) }

        assertEquals(4, entries.size)

        assertEquals("LIVE_TV", entries[0].mediaKind)
        assertEquals("espn.us", entries[0].tvgId)
        assertEquals("https://img.example/espn.png", entries[0].logoUrl)
        assertEquals("Sports", entries[0].groupTitle)
        assertEquals("ESPN Live S01E01", entries[0].title)

        assertEquals("LIVE_TV", entries[1].mediaKind)
        assertEquals("hbo.us", entries[1].tvgId)
        assertEquals("Movies", entries[1].groupTitle)

        assertEquals("SERIES", entries[2].mediaKind)
        assertEquals("TV Shows", entries[2].groupTitle)

        assertEquals("MOVIE", entries[3].mediaKind)
        assertEquals("Cinema", entries[3].groupTitle)
    }
}
