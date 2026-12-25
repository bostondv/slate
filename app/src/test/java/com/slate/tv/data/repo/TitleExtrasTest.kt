package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.PersonEntity
import com.slate.tv.data.db.TitlePersonEntity
import com.slate.tv.data.db.TitleTrailerEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.domain.PersonRole
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TitleExtrasTest {

    private val fx = KidsLiveFixture()
    private val repo get() = fx.repository

    private fun item(
        tmdbId: Int,
        year: Int,
        mediaType: String = "MOVIE",
        certification: String = "PG",
        camOnly: Boolean = false,
    ) = VodItemEntity(
        itemKey = "$mediaType:tmdb:$tmdbId",
        playlistId = fx.playlistId,
        mediaType = mediaType,
        tmdbId = tmdbId,
        matchConfidence = 2,
        title = "Title $tmdbId",
        normalizedTitle = "title $tmdbId",
        releaseYear = year,
        releaseDate = "$year-01-01",
        latestReleaseDate = "",
        categoryId = "1",
        categoryName = "Films",
        posterUrl = "",
        backdropUrl = "",
        voteAverage = 7f,
        voteCount = 10,
        popularity = 1f,
        runtime = 100,
        genreIdsCsv = "",
        providerMask = 0L,
        microGenreMask = 0L,
        recommendedIdsCsv = "",
        bestSourceId = "",
        bestQualityLabel = "1080p",
        sourceCount = 1,
        allSourcesAreCam = camOnly,
        qualityScore = 1f,
        addedEpochSec = 0L,
        certification = certification,
    )

    @Before
    fun setUp() = runBlocking {
        fx.setUp()
        fx.database.vodDao().insertItems(
            listOf(
                item(1, 1999),
                item(2, 2020, certification = "R"),
                item(3, 2022, camOnly = true),
                item(4, 2010, mediaType = "SERIES", certification = "TV-PG"),
            ),
        )
        val dao = fx.database.extrasDao()
        dao.insertPeople(listOf(PersonEntity(7, "Ada Byron", ""), PersonEntity(8, "Grace Hopper", "")))
        fun part(tmdbId: Int, personId: Int, role: String, position: Int, mediaType: String = "MOVIE") =
            TitlePersonEntity(mediaType, tmdbId, role, position, personId, if (role == "CAST") "Ann" else "")
        dao.insertTitlePeople(
            listOf(
                part(1, 8, "DIRECTOR", 0),
                part(1, 7, "CAST", 0),
                part(2, 7, "CAST", 0),
                part(3, 7, "CAST", 0),
                part(4, 7, "CAST", 0, "SERIES"),
                part(99, 7, "CAST", 0), // not in the playlist
            ),
        )
        dao.insertTrailers(listOf(TitleTrailerEntity("MOVIE", 1, "1bq0qff4iF8")))
    }

    @After
    fun tearDown() = fx.close()

    @Test
    fun `a title lists its cast before its director and has its trailer`() = runBlocking {
        val detail = repo.getTitleDetail("MOVIE:tmdb:1")!!
        assertEquals(listOf(7 to PersonRole.CAST, 8 to PersonRole.DIRECTOR), detail.people.map { it.personId to it.role })
        assertEquals("Ann", detail.people.first().character)
        assertEquals("1bq0qff4iF8", detail.trailerId)
        assertEquals("", repo.getTitleDetail("MOVIE:tmdb:2")!!.trailerId)
    }

    @Test
    fun `a person has the playlist's titles, newest first, without camera copies`() = runBlocking {
        val person = repo.getPerson(7)!!
        assertEquals("Ada Byron", person.name)
        assertEquals(listOf(2, 1), person.films.map { it.tmdbId })
        assertEquals(listOf(4), person.series.map { it.tmdbId })
        assertNull(repo.getPerson(404))
    }

    @Test
    fun `Kids see only their titles and no trailers`() = runBlocking {
        assertTrue(repo.switchProfile(fx.kid.id, null))
        val detail = repo.getTitleDetail("MOVIE:tmdb:1")!!
        assertEquals("", detail.trailerId)
        assertEquals(2, detail.people.size)
        assertEquals(listOf(1), repo.getPerson(7)!!.films.map { it.tmdbId })

        fx.database.vodDao().insertItems(listOf(item(1, 1999, certification = "R")))
        assertNull("nothing a child may see", repo.getPerson(8))
    }

    @Test
    fun `an adult still sees someone the playlist has nothing of`() = runBlocking {
        fx.database.extrasDao().insertPeople(listOf(PersonEntity(9, "Alan Turing", "")))
        val person = repo.getPerson(9)!!
        assertTrue(person.films.isEmpty() && person.series.isEmpty())
    }
}
