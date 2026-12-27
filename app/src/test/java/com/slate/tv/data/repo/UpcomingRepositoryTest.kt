package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.NextEpisodeEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.data.db.UpcomingTitleEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ShelfRowModel
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UpcomingRepositoryTest {
    private val h = RepoHarness()
    private val repo get() = h.repository
    private val db get() = h.database
    private val today = LocalDate.now()
    private val films = (1..8).map { "Film $it" }

    @Before
    fun setUp() = runBlocking {
        h.seedCatalogue()
        db.tmdbCatalogDao().insertBatch(films.mapIndexed { i, name -> catalogue(100 + i, name, "MOVIE") })
        db.tmdbCatalogDao().insertBatch(listOf(catalogue(200, "Long Show", "SERIES")))
        h.provider.account("a").apply {
            movies = films.mapIndexed { i, name -> Triple("${i + 1}", "$name (2025)", "1") }
            series = listOf(Triple("50", "Long Show (2025)", "1"))
        }
        repo.bootstrapInitialState() // the grown-up's profile
        h.addXtream("a")
        repo.syncAll()
        db.extrasDao().insertUpcoming((1..5).map { upcoming(900 + it, "Next $it", today.plusDays(it * 10L)) })
    }

    @After
    fun tearDown() = h.close()

    private fun catalogue(id: Int, name: String, type: String) = TmdbCatalogEntity(
        tmdbId = id, mediaType = type, canonicalTitle = name, normalizedTitle = name.lowercase(),
        releaseDate = "2025-01-01", latestReleaseDate = "2025-01-01", releaseYear = 2025, runtime = 100,
        popularity = 60f, voteAverage = 8f, voteCount = 5000, genreIdsCsv = "18", providerMask = 0, microGenreMask = 0,
        certification = "PG", posterPath = "/p.jpg", backdropPath = "/b.jpg", recommendedIdsCsv = "",
    )

    private fun upcoming(id: Int, name: String, date: LocalDate, type: String = "MOVIE") = UpcomingTitleEntity(
        mediaType = type, tmdbId = id, title = name, normalizedTitle = name.lowercase(), releaseDate = date.toString(),
        releaseYear = date.year, runtime = 110, genreIdsCsv = "28", certification = "PG", posterUrl = "poster$id",
        backdropUrl = "back$id", overview = "About $name", company = "Studio", score = id.toFloat(),
    )

    private suspend fun discover(type: MediaType = MediaType.MOVIE) =
        repo.buildCatalogSectionFeed(type, CatalogSubTab.DISCOVER).second

    private suspend fun comingSoon(): ShelfRowModel? = discover().firstOrNull { it.id == "soon_MOVIE" }
    private suspend fun library(tab: LibrarySubTab) = repo.buildLibraryFeed(tab)
    private suspend fun shelf(tab: LibrarySubTab, id: String) = library(tab).firstOrNull { it.id == id }

    private suspend fun becomeKids() {
        val kids = repo.createProfile("Kid", isKids = true)!!
        assertTrue(repo.switchProfile(kids.id))
    }

    @Test
    fun `Discover shows coming soon a few rows down, and keeps it up to date`() = runBlocking {
        val rows = discover()
        val at = rows.indexOfFirst { it.id == "soon_MOVIE" }
        assertTrue("row order ${rows.map { it.id }}", at >= 1 && at <= 3)
        assertEquals((1..5).map { "Next $it" }, rows[at].vodItems.map { it.title })
        assertEquals(rows, repo.cachedDiscoverFeed(MediaType.MOVIE)?.second)

        // The playlist gets one of them, unmatched: it leaves the shelf
        h.provider.account("a").movies += Triple("90", "Next 2 (${today.plusDays(20).year})", "1")
        repo.syncAll()
        assertEquals(listOf("Next 1", "Next 3", "Next 4", "Next 5"), comingSoon()!!.vodItems.map { it.title })

        becomeKids()
        assertNull(comingSoon())
        assertNull(repo.getTitleDetail("MOVIE:tmdb:901"))
    }

    @Test
    fun `a saved coming title waits in Library and moves to Saved when the playlist adds it`() = runBlocking {
        val detail = repo.getTitleDetail("MOVIE:tmdb:901")!!
        assertEquals(today.plusDays(10).toString(), detail.releaseDate)
        assertTrue(detail.isUpcoming)
        assertTrue(detail.sources.isEmpty())
        assertEquals("Studio", detail.company)
        assertEquals(listOf("Action"), detail.genres)
        assertNull("no such title", repo.getTitleDetail("MOVIE:tmdb:555"))

        assertTrue(repo.toggleSaved("MOVIE:tmdb:901", MediaType.MOVIE))
        assertTrue(repo.getTitleDetail("MOVIE:tmdb:901")!!.isSaved)
        assertEquals("next 1", db.titleLinkDao().getAll().single().name)
        assertEquals(listOf("Next 1"), shelf(LibrarySubTab.SAVED, "lib_waiting_movies")!!.vodItems.map { it.title })
        assertNull(shelf(LibrarySubTab.SAVED, "lib_saved_movies"))

        becomeKids()
        assertTrue(library(LibrarySubTab.SAVED).isEmpty())
        repo.switchProfile(1)

        h.provider.account("a").movies += Triple("90", "Next 1 (${today.plusDays(10).year})", "1")
        repo.syncAll()
        assertNull(shelf(LibrarySubTab.SAVED, "lib_waiting_movies"))
        assertEquals(listOf("Next 1"), shelf(LibrarySubTab.SAVED, "lib_saved_movies")!!.vodItems.map { it.title })
        assertEquals("MOVIE:raw:90", db.savedItemDao().getAll(1).single().itemKey)
    }

    @Test
    fun `unsaving a coming title takes it out of Library`() = runBlocking {
        repo.toggleSaved("MOVIE:tmdb:901", MediaType.MOVIE)
        val menu = repo.getTitleState("MOVIE:tmdb:901")!!
        assertTrue(menu.isUpcoming && menu.isSaved)
        assertFalse(repo.toggleSaved("MOVIE:tmdb:901", MediaType.MOVIE))
        assertTrue(library(LibrarySubTab.SAVED).isEmpty())
    }

    @Test
    fun `a saved title that leaves the daily list stays`() = runBlocking {
        repo.toggleSaved("MOVIE:tmdb:901", MediaType.MOVIE)
        db.extrasDao().clearUnsavedUpcoming()
        assertEquals(listOf(901), db.extrasDao().getUpcoming("MOVIE", "1900-01-01").map { it.tmdbId })

        // Another TV, or a restored one, without the row: the catalogue describes it once it is out
        db.extrasDao().clearUpcoming()
        db.tmdbCatalogDao().insertBatch(listOf(catalogue(901, "Next 1", "MOVIE")))
        val card = shelf(LibrarySubTab.SAVED, "lib_waiting_movies")!!.vodItems.single()
        assertEquals("Not added yet", card.dateLabel)
        assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", card.posterUrl)
        val detail = repo.getTitleDetail("MOVIE:tmdb:901")!!
        assertTrue(detail.isUpcoming)
        assertEquals("", detail.card.dateLabel)
        // Unsaved and unlisted, it is simply not in the playlist
        repo.toggleSaved("MOVIE:tmdb:901", MediaType.MOVIE)
        assertNull(repo.getTitleDetail("MOVIE:tmdb:901"))
    }

    @Test
    fun `a backup carries the name of a coming title`() = runBlocking {
        repo.toggleSaved("MOVIE:tmdb:901", MediaType.MOVIE)
        val backup = repo.exportEncryptedBackup("pass phrase")
        db.savedItemDao().deleteForProfile(1)
        db.titleLinkDao().prune()
        assertTrue(repo.importEncryptedBackup(backup, "pass phrase"))
        assertEquals("next 1", db.titleLinkDao().getAll().single().name)
        assertEquals(1, shelf(LibrarySubTab.SAVED, "lib_waiting_movies")!!.vodItems.size)
    }

    @Test
    fun `coming up lists followed shows and the title page names the next episode`() = runBlocking {
        db.extrasDao().insertNextEpisodes(listOf(NextEpisodeEntity(200, 2, 5, today.plusDays(1).toString(), 0, "")))
        assertNull(shelf(LibrarySubTab.CONTINUE, "lib_coming_up"))
        assertEquals("Next episode · S2 E5 · Tomorrow", repo.getTitleDetail("SERIES:tmdb:200")!!.nextEpisodeLabel)

        db.savedItemDao().insert(SavedItemEntity(1, "SERIES:tmdb:200", "SERIES", 1))
        val card = shelf(LibrarySubTab.CONTINUE, "lib_coming_up")!!.vodItems.single()
        assertEquals("S2 E5 · Tomorrow", card.dateLabel)
        assertEquals("SERIES:tmdb:200", card.itemKey)

        // Watched instead of saved, but long ago
        db.savedItemDao().deleteForProfile(1)
        fun watched(atMs: Long) = WatchHistoryEntity(
            profileId = 1, itemKey = "SERIES:tmdb:200", mediaType = "SERIES", title = "Long Show", posterUrl = "",
            backdropUrl = "", positionMs = 1, durationMs = 100, progressFraction = 0.5f, completed = false,
            lastWatchedAtMs = atMs,
        )
        db.watchHistoryDao().upsert(watched(System.currentTimeMillis() - 200L * 86_400_000L))
        assertNull(shelf(LibrarySubTab.CONTINUE, "lib_coming_up"))
        db.watchHistoryDao().upsert(watched(System.currentTimeMillis()))
        assertNotNull(shelf(LibrarySubTab.CONTINUE, "lib_coming_up"))

        becomeKids()
        assertNull(shelf(LibrarySubTab.CONTINUE, "lib_coming_up"))
    }

    private suspend fun home(id: String) = repo.buildHomeFeed().second.firstOrNull { it.id == id }

    /** The daily list now dates Next 1 in the past. */
    private suspend fun release() = db.extrasDao().insertUpcoming(listOf(upcoming(901, "Next 1", today.minusDays(3))))

    @Test
    fun `a reminder is apart from saving and outlasts its release date`() = runBlocking {
        val key = "MOVIE:tmdb:901"
        assertTrue(repo.toggleReminder(key))
        assertTrue(db.savedItemDao().getAll(1).isEmpty())
        assertTrue(repo.getTitleDetail(key)!!.isReminded)
        assertTrue(comingSoon()!!.vodItems.single { it.itemKey == key }.isReminded)
        assertNull("no news yet", home("reminded_movies"))
        assertEquals(listOf("Next 1"), shelf(LibrarySubTab.SAVED, "reminded_movies")!!.vodItems.map { it.title })

        release()
        assertEquals("Not added yet", home("reminded_movies")!!.vodItems.single().dateLabel)
        db.extrasDao().clearUnsavedUpcoming()
        db.extrasDao().clearUpcoming()
        assertEquals("Next 1", shelf(LibrarySubTab.SAVED, "reminded_movies")!!.vodItems.single().title)
        assertTrue("still opens", repo.getTitleDetail(key)!!.isReminded)

        assertFalse(repo.toggleReminder(key))
        assertNull(home("reminded_movies"))
        assertNull(shelf(LibrarySubTab.SAVED, "reminded_movies"))
    }

    @Test
    fun `a reminded title is available once the playlist has it, until it is started`() = runBlocking {
        repo.toggleReminder("MOVIE:tmdb:901")
        h.provider.account("a").movies += Triple("90", "Next 1 (${today.plusDays(10).year})", "1")
        repo.syncAll()
        val card = home("reminded_movies")!!.vodItems.single()
        assertEquals("MOVIE:raw:90", card.itemKey)
        assertEquals("Now available", card.dateLabel)
        assertTrue(card.isReminded)

        repo.recordVodProgress("MOVIE:raw:90", MediaType.MOVIE, "Next 1", "", "", 5_000, 600_000, 0, 0, "", "")
        assertNull(home("reminded_movies"))
        assertTrue(db.reminderDao().getAllEntries().isEmpty())
    }

    @Test
    fun `a new season's reminder is not spent by watching an earlier one`() = runBlocking {
        val key = "SERIES:tmdb:200"
        db.extrasDao().insertNextEpisodes(listOf(NextEpisodeEntity(200, 2, 1, today.plusDays(5).toString(), 0, "")))
        assertTrue(repo.getTitleDetail(key)!!.canRemind)
        assertTrue(repo.toggleReminder(key))
        assertNull(home("reminded_series"))

        repo.recordVodProgress(key, MediaType.SERIES, "Long Show", "", "", 5_000, 600_000, 1, 3, "e", "")
        assertEquals(1, db.reminderDao().getAllEntries().size)
        repo.recordVodProgress(key, MediaType.SERIES, "Long Show", "", "", 5_000, 600_000, 2, 1, "f", "")
        assertTrue(db.reminderDao().getAllEntries().isEmpty())
    }

    @Test
    fun `a next episode's reminder is spent once that episode is reached`() = runBlocking {
        val key = "SERIES:tmdb:200"
        db.extrasDao().insertNextEpisodes(listOf(NextEpisodeEntity(200, 2, 5, today.plusDays(5).toString(), 0, "")))
        assertTrue(repo.getTitleDetail(key)!!.canRemind)
        assertTrue(repo.toggleReminder(key))
        assertTrue(shelf(LibrarySubTab.SAVED, "reminded_series")!!.vodItems.single().dateLabel.startsWith("S2 E5 · "))

        repo.recordVodProgress(key, MediaType.SERIES, "Long Show", "", "", 5_000, 600_000, 2, 4, "e", "")
        assertEquals(1, db.reminderDao().getAllEntries().size)
        repo.recordVodProgress(key, MediaType.SERIES, "Long Show", "", "", 5_000, 600_000, 2, 5, "f", "")
        assertTrue(db.reminderDao().getAllEntries().isEmpty())
    }

    @Test
    fun `Kids has no reminders, and a backup keeps them`() = runBlocking {
        repo.toggleReminder("MOVIE:tmdb:901")
        val backup = repo.exportEncryptedBackup("pass phrase")
        db.reminderDao().deleteForProfile(1)
        db.titleLinkDao().prune()
        assertTrue(repo.importEncryptedBackup(backup, "pass phrase"))
        assertEquals("next 1", db.titleLinkDao().getAll().single().name)
        assertEquals("MOVIE:tmdb:901", db.reminderDao().getAllEntries().single().itemKey)

        becomeKids()
        assertFalse(repo.toggleReminder("MOVIE:tmdb:902"))
        assertNull(home("reminded_movies"))
        assertNull(shelf(LibrarySubTab.SAVED, "reminded_movies"))
    }
}
