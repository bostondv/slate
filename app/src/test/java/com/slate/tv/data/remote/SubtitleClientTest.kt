package com.slate.tv.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleClientTest {

    @Test
    fun `parses cached proxy search JSON and deduplicates file IDs`() {
        val json = """
            {
              "data": [
                {
                  "file_id": 777,
                  "file_name": "The.Matrix.1999.srt",
                  "language": "en",
                  "release_name": "The.Matrix.1999.1080p",
                  "download_count": 0,
                  "hearing_impaired": false,
                  "rating": 0,
                  "url": "/subtitle/777-1.zip"
                },
                {
                  "file_id": 777,
                  "file_name": "Duplicate.srt",
                  "language": "en",
                  "release_name": "Duplicate",
                  "download_count": 0,
                  "hearing_impaired": false,
                  "rating": 0,
                  "url": "/subtitle/777-1.zip"
                },
                {
                  "file_id": 888,
                  "file_name": "The.Matrix.1999.HI.srt",
                  "language": "en",
                  "release_name": "The.Matrix.1999.2160p",
                  "download_count": 0,
                  "hearing_impaired": true,
                  "rating": 0,
                  "url": "/subtitle/888-1.zip"
                }
              ]
            }
        """.trimIndent()

        val parsed = SubtitleClient.parseSearchResponse(json)
        assertEquals(2, parsed.size)
        assertEquals(777, parsed[0].fileId)
        assertEquals("/subtitle/777-1.zip", parsed[0].downloadPath)
        assertFalse(parsed[0].hearingImpaired)
        assertEquals(888, parsed[1].fileId)
        assertTrue(parsed[1].hearingImpaired)
    }

    @Test
    fun `returns empty list on blank or malformed response`() {
        assertTrue(SubtitleClient.parseSearchResponse("").isEmpty())
        assertTrue(SubtitleClient.parseSearchResponse("{not-valid-json").isEmpty())
        assertTrue(SubtitleClient.parseSearchResponse("""{"data": []}""").isEmpty())
    }

    @Test
    fun `sanitizes cache filenames and preserves srt or vtt extension`() {
        assertEquals("42_Dune_2024.srt", SubtitleClient.sanitizeFileName(42, "../Dune 2024.srt"))
        assertEquals("7_Episode.vtt", SubtitleClient.sanitizeFileName(7, "Episode.vtt"))
        assertEquals("9_RawSub.srt", SubtitleClient.sanitizeFileName(9, "RawSub"))
    }
}
