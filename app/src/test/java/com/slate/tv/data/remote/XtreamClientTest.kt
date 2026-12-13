package com.slate.tv.data.remote

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets

class XtreamClientTest {

    private val client = XtreamClient(cursorFactory = { OrgJsonCursor(it) })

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
            inputStream = ByteArrayInputStream(json.toByteArray(StandardCharsets.UTF_8)),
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
            inputStream = ByteArrayInputStream(json.toByteArray(StandardCharsets.UTF_8)),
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
            ByteArrayInputStream(objectMapJson.toByteArray(StandardCharsets.UTF_8)),
        )
        val fromArr = client.parseCategoriesFromStream(
            ByteArrayInputStream(arrayJson.toByteArray(StandardCharsets.UTF_8)),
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

    private class OrgJsonCursor(inputStream: InputStream) : JsonCursor {
        private sealed class Frame
        private class RootFrame(val value: Any?, var consumed: Boolean = false) : Frame()
        private class ArrayFrame(val array: JSONArray, var idx: Int = 0) : Frame()
        private class ObjectFrame(
            val obj: JSONObject,
            val keys: List<String>,
            var idx: Int = 0,
            var expectingValue: Boolean = false,
        ) : Frame()

        private val stack = ArrayDeque<Frame>()

        init {
            val text = inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
            val root = JSONTokener(text).nextValue()
            stack.addLast(RootFrame(root))
        }

        override fun peek(): CursorToken {
            val top = stack.lastOrNull() ?: return CursorToken.END_DOCUMENT
            return when (top) {
                is RootFrame -> if (top.consumed) CursorToken.END_DOCUMENT else tokenOf(top.value)
                is ArrayFrame -> if (top.idx < top.array.length()) tokenOf(top.array.get(top.idx)) else CursorToken.END_ARRAY
                is ObjectFrame -> when {
                    !top.expectingValue -> if (top.idx < top.keys.size) CursorToken.NAME else CursorToken.END_OBJECT
                    else -> tokenOf(top.obj.get(top.keys[top.idx]))
                }
            }
        }

        override fun beginArray() {
            val arr = consumeValue() as JSONArray
            stack.addLast(ArrayFrame(arr))
        }

        override fun endArray() {
            check(stack.removeLast() is ArrayFrame)
        }

        override fun beginObject() {
            val obj = consumeValue() as JSONObject
            val keys = buildList {
                val it = obj.keys()
                while (it.hasNext()) add(it.next())
            }
            stack.addLast(ObjectFrame(obj, keys))
        }

        override fun endObject() {
            check(stack.removeLast() is ObjectFrame)
        }

        override fun hasNext(): Boolean = when (val top = stack.lastOrNull()) {
            is ArrayFrame -> top.idx < top.array.length()
            is ObjectFrame -> top.idx < top.keys.size
            else -> false
        }

        override fun nextName(): String {
            val top = stack.last() as ObjectFrame
            top.expectingValue = true
            return top.keys[top.idx]
        }

        override fun nextString(): String {
            val v = consumeValue()
            return if (v == null || v === JSONObject.NULL) "" else v.toString()
        }

        override fun nextLong(): Long = (consumeValue() as Number).toLong()

        override fun nextDouble(): Double = (consumeValue() as Number).toDouble()

        override fun nextBoolean(): Boolean = consumeValue() as Boolean

        override fun nextNull() {
            consumeValue()
        }

        override fun skipValue() {
            consumeValue()
        }

        override fun close() = Unit

        private fun consumeValue(): Any? {
            return when (val top = stack.last()) {
                is RootFrame -> {
                    top.consumed = true
                    top.value
                }
                is ArrayFrame -> top.array.get(top.idx++)
                is ObjectFrame -> {
                    check(top.expectingValue)
                    top.expectingValue = false
                    top.obj.get(top.keys[top.idx++])
                }
            }
        }

        private fun tokenOf(v: Any?): CursorToken = when {
            v == null || v === JSONObject.NULL -> CursorToken.NULL
            v is JSONArray -> CursorToken.BEGIN_ARRAY
            v is JSONObject -> CursorToken.BEGIN_OBJECT
            v is Boolean -> CursorToken.BOOLEAN
            v is Number -> CursorToken.NUMBER
            else -> CursorToken.STRING
        }
    }
}
