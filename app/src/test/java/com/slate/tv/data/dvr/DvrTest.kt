package com.slate.tv.data.dvr

import com.slate.tv.domain.DvrFormatting
import com.slate.tv.domain.DvrRecurrence
import com.slate.tv.domain.DvrRepeatRule
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.DvrSmbConfig
import com.slate.tv.domain.GuideProgrammeModel
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DvrTest {

    @Test
    fun `sanitizeFileName strips unsafe characters and appends timestamp`() {
        val name = DvrFormatting.sanitizeFileName("NBA: Celtics/Knicks *Live*?", 1700000000000L)
        assertEquals("NBA_CelticsKnicks_Live_1700000000000.ts", name)
    }

    @Test
    fun `formatEstimatedHours respects 300MB floor`() {
        assertEquals("Full", DvrFormatting.formatEstimatedHours(200L * 1024 * 1024))
        assertEquals("~1h free", DvrFormatting.formatEstimatedHours(DvrSettings.MIN_FREE_SPACE_BYTES + DvrSettings.ESTIMATED_BYTES_PER_HOUR))
    }

    @Test
    fun `smb displayPath formats cleanly`() {
        assertEquals("Not configured", DvrSmbConfig().displayPath)
        assertEquals("//192.168.1.50/Recordings/SLATE", DvrSmbConfig(host = "192.168.1.50", share = "Recordings", folder = "/SLATE/").displayPath)
    }

    @Test
    fun `recurrence ONCE returns null`() {
        assertNull(
            DvrRecurrence.nextWindow(
                title = "News",
                currentStartMs = 1_000_000L,
                currentEndMs = 4_600_000L,
                repeatRule = DvrRepeatRule.ONCE,
                afterMs = 4_600_000L,
            ),
        )
    }

    @Test
    fun `recurrence WEEKDAYS skips Saturday and Sunday`() {
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.DECEMBER, 25, 18, 0, 0) // Friday Dec 25, 2026
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        val end = start + 3_600_000L
        val next = DvrRecurrence.nextWindow("Evening News", start, end, DvrRepeatRule.WEEKDAYS, end)
        assertNotNull(next)
        val nextCal = Calendar.getInstance(TimeZone.getDefault()).apply { timeInMillis = next!!.first }
        assertEquals(Calendar.MONDAY, nextCal.get(Calendar.DAY_OF_WEEK))
        assertEquals(3_600_000L, next!!.second - next.first)
    }

    @Test
    fun `recurrence SERIES matches normalized EPG title`() {
        val start = 1_000_000_000L
        val end = start + 3_600_000L
        val upcoming = listOf(
            GuideProgrammeModel("ch1", "Other Show", "", end + 3_600_000L, end + 7_200_000L),
            GuideProgrammeModel("ch1", "The Late Show!", "", end + 86_400_000L, end + 90_000_000L),
        )
        val next = DvrRecurrence.nextWindow("the late show", start, end, DvrRepeatRule.SERIES, end, upcoming)
        assertEquals(end + 86_400_000L to end + 90_000_000L, next)
    }

    @Test
    fun `HLS master playlist picks highest bandwidth variant`() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5500000,RESOLUTION=1920x1080
            high/index.m3u8
        """.trimIndent()
        val picked = DvrStreamCapturer.resolveVariantUrl("https://tv.example.com/live/master.m3u8", master)
        assertEquals("https://tv.example.com/live/high/index.m3u8", picked)
    }

    @Test
    fun `HLS media playlist parses target duration and resolves relative segments`() {
        val media = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.0,
            seg001.ts
            #EXTINF:6.0,
            seg002.ts
        """.trimIndent()
        val parsed = DvrStreamCapturer.parseMediaPlaylist("https://tv.example.com/live/high/index.m3u8", media)
        assertEquals(6, parsed.targetDurationSec)
        assertEquals(
            listOf("https://tv.example.com/live/high/seg001.ts", "https://tv.example.com/live/high/seg002.ts"),
            parsed.segments,
        )
    }

    @Test
    fun `capturer stops immediately when free space is below floor`() = runTest {
        val capturer = DvrStreamCapturer(OkHttpClient(), clock = { 10_000L })
        val fakeSink = object : RecordingSink {
            override var bytesWritten: Long = 0L
            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                bytesWritten += length
            }
            override fun flush() = Unit
            override fun freeBytes(): Long = 100L * 1024 * 1024 // below 300MB floor
            override fun close() = Unit
        }
        val result = capturer.capture(
            streamUrl = "http://127.0.0.1:1/live.ts",
            resolveStreamUrl = { it },
            sink = fakeSink,
            endAtMs = 60_000L,
        )
        assertEquals(CaptureStopReason.LOW_STORAGE, result.reason)
        assertEquals(0L, result.bytesWritten)
        assertFalse(result.errorMessage.isBlank())
    }

    @Test
    fun `recordingIdFromItemKey parses DVR keys and ignores others`() {
        assertEquals(42L, DvrRepository.recordingIdFromItemKey("DVR:42"))
        assertNull(DvrRepository.recordingIdFromItemKey("MOVIE:42"))
        assertTrue(DvrStreamCapturer.isHlsUrl("https://host/stream.m3u8?token=abc"))
        assertFalse(DvrStreamCapturer.isHlsUrl("https://host/stream.ts"))
    }
}
