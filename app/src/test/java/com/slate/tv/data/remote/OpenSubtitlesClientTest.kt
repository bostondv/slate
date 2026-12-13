package com.slate.tv.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenSubtitlesClientTest {

    @Test
    fun `parses OpenSubtitles search JSON sorted by download count and deduplicated`() {
        val json = """
            {
              "total_pages": 1,
              "total_count": 3,
              "data": [
                {
                  "id": "1",
                  "type": "subtitle",
                  "attributes": {
                    "language": "en",
                    "download_count": 420,
                    "hearing_impaired": true,
                    "release": "Dune.Part.Two.2024.1080p.WEB-DL",
                    "ratings": 8.5,
                    "files": [
                      {
                        "file_id": 1001,
                        "file_name": "Dune.Part.Two.2024.HI.srt"
                      }
                    ]
                  }
                },
                {
                  "id": "2",
                  "type": "subtitle",
                  "attributes": {
                    "language": "en",
                    "download_count": 9500,
                    "hearing_impaired": false,
                    "release": "Dune.Part.Two.2024.2160p.REMUX",
                    "ratings": 9.8,
                    "files": [
                      {
                        "file_id": 2002,
                        "file_name": "Dune.Part.Two.2024.srt"
                      }
                    ]
                  }
                },
                {
                  "id": "3",
                  "type": "subtitle",
                  "attributes": {
                    "language": "en",
                    "download_count": 100,
                    "hearing_impaired": false,
                    "release": "Duplicate.FileId",
                    "ratings": 5.0,
                    "files": [
                      {
                        "file_id": 2002,
                        "file_name": "Dune.Part.Two.2024.srt"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val results = OpenSubtitlesClient.parseSearchResponse(json)
        assertEquals(2, results.size)

        assertEquals(2002, results[0].fileId)
        assertEquals("Dune.Part.Two.2024.srt", results[0].fileName)
        assertEquals("en", results[0].language)
        assertEquals("Dune.Part.Two.2024.2160p.REMUX", results[0].releaseName)
        assertEquals(9500, results[0].downloadCount)
        assertFalse(results[0].hearingImpaired)
        assertEquals(9.8f, results[0].rating, 0.01f)

        assertEquals(1001, results[1].fileId)
        assertTrue(results[1].hearingImpaired)
        assertEquals(420, results[1].downloadCount)
    }

    @Test
    fun `returns empty list on blank or malformed response`() {
        assertTrue(OpenSubtitlesClient.parseSearchResponse("").isEmpty())
        assertTrue(OpenSubtitlesClient.parseSearchResponse("{not-valid-json").isEmpty())
        assertTrue(OpenSubtitlesClient.parseSearchResponse("""{"data": []}""").isEmpty())
    }

    @Test
    fun `sanitizes cache filenames and preserves srt or vtt extension`() {
        assertEquals(
            "42_Dune_2024.srt",
            OpenSubtitlesClient.sanitizeFileName(42, "../Dune 2024.srt"),
        )
        assertEquals(
            "7_Episode.vtt",
            OpenSubtitlesClient.sanitizeFileName(7, "Episode.vtt"),
        )
        assertEquals(
            "9_RawSub.srt",
            OpenSubtitlesClient.sanitizeFileName(9, "RawSub"),
        )
    }
}
