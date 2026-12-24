package com.slate.tv.data.remote

import com.slate.tv.domain.TextCleaner
import com.slate.tv.data.db.EpgProgrammeEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.zip.GZIPOutputStream

class XmltvParserTest {

    private val nowMs = Instant.parse("2026-12-13T01:00:00Z").toEpochMilli()

    @Test
    fun `parses timestamps across offsets and utc`() {
        val utc = XmltvParser.parseXmltvTimestamp("20261213010000 +0000")
        assertEquals(nowMs, utc)

        val est = XmltvParser.parseXmltvTimestamp("20261212200000 -0500")
        assertEquals(nowMs, est)

        val bare = XmltvParser.parseXmltvTimestamp("202612130100")
        assertEquals(nowMs, bare)
    }

    @Test
    fun `filters active channels and time window and batches gzipped stream`() = runTest {
        val sampleXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="ch.espn"><display-name>ESPN</display-name></channel>
              <channel id="ch.hbo"><display-name>HBO</display-name></channel>
              <programme start="20261213003000 +0000" stop="20261213023000 +0000" channel="ch.espn">
                <title>NBA Live</title>
                <desc>Regular season basketball</desc>
                <icon src="https://img.example/nba.png" />
              </programme>
              <programme start="20261213010000 +0000" stop="20261213030000 +0000" channel="ch.hbo">
                <title>Dune: Part Two</title>
                <desc>Sci-fi epic</desc>
              </programme>
              <programme start="20261213010000 +0000" stop="20261213020000 +0000" channel="ch.ignored">
                <title>Ignored Channel Show</title>
              </programme>
              <programme start="20261210010000 +0000" stop="20261210020000 +0000" channel="ch.espn">
                <title>Too Old Show</title>
              </programme>
              <programme start="20261220010000 +0000" stop="20261220020000 +0000" channel="ch.espn">
                <title>Too Far Future Show</title>
              </programme>
            </tv>
        """.trimIndent()

        val gzBytes = ByteArrayOutputStream().use { baos ->
            GZIPOutputStream(baos).use { gz ->
                gz.write(sampleXml.toByteArray(StandardCharsets.UTF_8))
            }
            baos.toByteArray()
        }

        val parser = XmltvParser(parserFactory = { KXmlParser() })
        val batches = mutableListOf<List<EpgProgrammeEntity>>()

        val count = parser.parseStream(
            inputStream = ByteArrayInputStream(gzBytes),
            activeChannelIds = setOf("ch.espn", "ch.hbo"),
            nowEpochMs = nowMs,
            batchSize = 1,
            movieMatcher = { title ->
                if (title == "Dune: Part Two") 693134 to "https://image.tmdb.org/t/p/w1280/dune2.jpg" else null
            },
            onBatch = { batch -> batches.add(batch) },
        )

        assertEquals(2, count)
        assertEquals(2, batches.size)

        val items = batches.flatten()
        assertEquals("NBA Live", items[0].title)
        assertEquals("ch.espn", items[0].epgChannelId)
        assertEquals("https://img.example/nba.png", items[0].iconUrl)

        assertEquals("Dune: Part Two", items[1].title)
        assertEquals(693134, items[1].matchedTmdbId)
        assertTrue(items[1].matchedBackdropUrl.endsWith("/dune2.jpg"))
    }

    @Test
    fun `fast text and time paths agree with the full ones`() {
        val random = kotlin.random.Random(7)
        val pieces = listOf(".", ". .", "..", "...", " ", "  ", "\t", "\n", "a", "Match", "é", "Â ", "\u00A0", "¤ Genre: Film", "’", "Ã©", "-", "&")
        repeat(20_000) {
            val text = buildString { repeat(random.nextInt(0, 9)) { append(pieces.random(random)) } }
            assertEquals(TextCleaner.clean(XmltvParser.cleanEpgText(text)), XmltvParser.cleanText(text))
        }
        val format = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss xx")
        repeat(20_000) {
            val zone = java.time.ZoneOffset.ofTotalSeconds(random.nextInt(-14 * 4, 14 * 4 + 1) * 900)
            val time = java.time.Instant.ofEpochSecond(random.nextLong(0, 4_102_444_800L)).atOffset(zone)
            val expected = if (time.year < 1970) time.toInstant().toEpochMilli() else time.toEpochSecond() * 1000
            assertEquals(expected, XmltvParser.parseXmltvTimestamp(format.format(time)))
        }
        // Guides do send Feb 30; it has always read as the month's last day
        assertEquals(XmltvParser.parseXmltvTimestamp("20260228120000 +0000"), XmltvParser.parseXmltvTimestamp("20260230120000 +0000"))
        for (bad in listOf("20261301120000 +0000", "20260101250000 +0000")) {
            assertEquals(bad, 0L, XmltvParser.parseXmltvTimestamp(bad))
        }
    }
}
