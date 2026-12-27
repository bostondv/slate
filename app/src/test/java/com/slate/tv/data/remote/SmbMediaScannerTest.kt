package com.slate.tv.data.remote

import com.slate.tv.domain.DvrSmbConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SmbMediaScannerTest {

    private val config = DvrSmbConfig(host = "nas", share = "media")

    private fun scan(files: FakeSmbFiles, movies: String = "Movies", series: String = "TV") =
        SmbMediaScanner(files).scan(config, movies, series)

    @Test
    fun `film names give a title, year and quality`() {
        assertEquals("Movie Name (2021)", SmbMediaScanner.movieTitle("Movie Name (2021)"))
        assertEquals("The Matrix (1999) 1080p", SmbMediaScanner.movieTitle("The.Matrix.1999.1080p.BluRay.x264"))
        assertEquals("The Matrix (1999)", SmbMediaScanner.movieTitle("The Matrix", "The Matrix (1999)"))
    }

    @Test
    fun `episode names give the show, season and number`() {
        val named = SmbMediaScanner.parseEpisode("Show Name S01E02")!!
        assertEquals(Triple("Show Name", 1, 2), Triple(named.showName, named.season, named.number))
        val dotted = SmbMediaScanner.parseEpisode("Show.Name.2x05")!!
        assertEquals(Triple("Show Name", 2, 5), Triple(dotted.showName, dotted.season, dotted.number))
        assertNull(SmbMediaScanner.parseEpisode("Movie Name (2021)"))
    }

    @Test
    fun `films and seasons are read from their folders with sidecar files`() {
        val library = scan(
            FakeSmbFiles(
                "Movies/Movie Name (2021)/Movie Name (2021).mkv",
                "Movies/Movie Name (2021)/Movie Name (2021).en.srt",
                "Movies/Movie Name (2021)/poster.jpg",
                "Movies/Movie Name (2021)/fanart.jpg",
                "Movies/Movie Name (2021)/sample.mkv",
                "Movies/Clip.ts",
                "Movies/notes.txt",
                "TV/Show Name/poster.jpg",
                "TV/Show Name/Season 01/Show Name S01E02.mkv",
                "TV/Show Name/Season 01/Show Name S01E01.mp4",
                "TV/Show Name/Season 02/Show Name S02E01.avi",
                "Other/Ignored (2000).mkv",
            ),
        )

        assertEquals(listOf("Clip", "Movie Name (2021)"), library.movies.map { it.title }.sorted())
        val movie = library.movies.single { it.title == "Movie Name (2021)" }
        assertEquals("Movies/Movie Name (2021)/poster.jpg", movie.poster)
        assertEquals("Movies/Movie Name (2021)/fanart.jpg", movie.fanart)
        assertEquals(listOf("en"), movie.video.subtitles.map { it.language })
        val show = library.series.single()
        assertEquals("Show Name", show.title)
        assertEquals("TV/Show Name/poster.jpg", show.poster)
        assertEquals(listOf(1 to 1, 1 to 2, 2 to 1), show.episodes.map { it.season to it.number })
    }

    @Test
    fun `with no folders set the whole share is sorted by name`() {
        val library = scan(FakeSmbFiles("A Film (2001).mov", "Stuff/My Show S01E01.m4v"), "", "")

        assertEquals(listOf("A Film (2001)"), library.movies.map { it.title })
        assertEquals(listOf("My Show"), library.series.map { it.title })
    }

    @Test
    fun `a missing folder or one that climbs out fails rather than returning part of the library`() {
        val files = FakeSmbFiles("Movies/A (2001).mkv")
        assertThrows(java.io.IOException::class.java) { scan(files, "Movies", "Gone") }
        assertThrows(java.io.IOException::class.java) { scan(files, "../Movies", "") }
    }
}
