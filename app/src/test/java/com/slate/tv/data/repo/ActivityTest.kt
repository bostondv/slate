package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.hiding
import com.slate.tv.domain.MediaCardModel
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

/** Removing from Continue Watching, marking as watched and thumbs, through the real repository. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ActivityTest {
    private val h = RepoHarness()
    private val repo get() = h.repository
    private val db get() = h.database
    private val film = "MOVIE:tmdb:603"
    private lateinit var series: String

    @Before
    fun setUp() = runBlocking {
        db.profileDao().upsert(
            ProfileEntity(id = 1, name = "Home", isKids = false, pinHash = "", accentHex = 1, createdAtMs = 1),
        )
        h.seedCatalogue()
        h.provider.account("a").apply {
            movies = listOf(Triple("10", "The Matrix (1999)", "1"))
            this.series = listOf(Triple("30", "Some Show", "1"))
            episodes = 3
        }
        h.addXtream("a")
        repo.syncAll()
        series = db.vodDao().getAllActiveItemsByMediaType("SERIES").single().itemKey
    }

    @After
    fun tearDown() = h.close()

    private suspend fun watch(key: String, position: Long, episode: EpisodeModel? = null) = repo.recordVodProgress(
        key, if (episode == null) MediaType.MOVIE else MediaType.SERIES, "t", "", "", position, 1000L,
        episode?.seasonNumber ?: 0, episode?.episodeNumber ?: 0, episode?.episodeId.orEmpty(), episode?.title.orEmpty(),
    )

    private suspend fun continuing(): List<String> =
        repo.buildLibraryFeed(LibrarySubTab.CONTINUE).flatMap { row -> row.vodItems.map { it.itemKey } }

    private suspend fun history(): List<String> =
        listOf(MediaType.SERIES, MediaType.MOVIE).flatMap { type ->
            repo.buildCatalogSectionFeed(type, CatalogSubTab.HISTORY).second.flatMap { row -> row.vodItems.map { it.itemKey } }
        }

    private suspend fun episodes() = repo.getTitleDetail(series)!!.seasons.getValue(1)

    private fun homeContinue() = repo.cachedHomeFeed?.second.orEmpty()
        .filter { it.cardStyle == ShelfCardStyle.CONTINUE_16_9 }.flatMap { row -> row.vodItems.map { it.itemKey } }

    private suspend fun historyTab(type: MediaType) =
        repo.buildCatalogSectionFeed(type, CatalogSubTab.HISTORY).second.flatMap { it.vodItems }

    private suspend fun row(key: String, type: MediaType, atMs: Long, profile: Long = 1, fraction: Float = 0.5f) =
        db.watchHistoryDao().upsert(
            WatchHistoryEntity(
                profileId = profile, itemKey = key, mediaType = type.name, title = key, posterUrl = "",
                backdropUrl = "", positionMs = 1, durationMs = 2, progressFraction = fraction,
                completed = fraction >= 0.92f, seasonNumber = 0, episodeNumber = 0, episodeId = "",
                episodeTitle = "", lastWatchedAtMs = atMs,
            ),
        )

    @Test
    fun `History lists one media type, newest first, with a progress line only while unfinished`() = runBlocking {
        row("MOVIE:raw:old", MediaType.MOVIE, 100, fraction = 1f)
        row(film, MediaType.MOVIE, 300)
        row(series, MediaType.SERIES, 400)
        // Past the cap the other tabs read
        repeat(100) { row("MOVIE:raw:$it", MediaType.MOVIE, 200L + it / 100) }

        val films = historyTab(MediaType.MOVIE)
        assertEquals(102, films.size)
        assertEquals(film, films.first().itemKey)
        assertEquals("MOVIE:raw:old", films.last().itemKey)
        assertEquals(0.5f, films.first().progressFraction)
        assertEquals(0f, films.last().progressFraction)
        assertEquals(listOf(series), historyTab(MediaType.SERIES).map { it.itemKey })
    }

    @Test
    fun `a show is one History poster, placed by its latest episode`() = runBlocking {
        val all = episodes()
        watch(series, 500, all[0])
        row("SERIES:raw:other", MediaType.SERIES, System.currentTimeMillis() + 1)
        Thread.sleep(5)
        watch(series, 500, all[1])

        val shows = historyTab(MediaType.SERIES)
        assertEquals(listOf(series, "SERIES:raw:other"), shows.map { it.itemKey })
        assertEquals("S1 E2", shows.first().episodeLabel)
    }

    @Test
    fun `History is the active profile's, and a Kids profile sees only what it may`() = runBlocking {
        watch(film, 500)
        val other = repo.createProfile("Other", false, null, 1L)!!
        repo.switchProfile(other.id, null)
        assertEquals(emptyList<String>(), historyTab(MediaType.MOVIE).map { it.itemKey })

        val kid = repo.createProfile("Kid", true, null, 1L)!!
        repo.switchProfile(kid.id, null)
        // The Matrix is rated R
        row(film, MediaType.MOVIE, 1, profile = kid.id)
        assertEquals(emptyList<String>(), historyTab(MediaType.MOVIE).map { it.itemKey })

        repo.switchProfile(1, null)
        assertEquals(listOf(film), historyTab(MediaType.MOVIE).map { it.itemKey })
    }

    @Test
    fun `a removed title leaves Continue Watching, stays in history and returns when watched again`() = runBlocking {
        watch(film, 500)
        repo.buildHomeFeed()
        assertEquals(listOf(film), homeContinue())

        repo.removeFromContinueWatching(film)
        assertEquals(emptyList<String>(), homeContinue())
        assertEquals(emptyList<String>(), continuing())
        assertTrue(db.watchHistoryDao().getRecentInProgress(1, "MOVIE").isEmpty())
        assertEquals(listOf(film), history())
        repo.getTitleDetail(film)!!.let {
            assertEquals(500L, it.resumePositionMs)
            assertFalse(it.inContinueWatching)
        }
        repo.buildHomeFeed()
        assertEquals(emptyList<String>(), homeContinue())

        Thread.sleep(2)
        watch(film, 600)
        assertEquals(listOf(film), continuing())
    }

    @Test
    fun `the saved Home leaves out a title removed since it was written`() = runBlocking {
        watch(film, 500)
        repo.buildHomeFeed()
        val row = db.watchHistoryDao().getForItem(1, film)!!
        db.watchHistoryDao().upsert(row.copy(continueHiddenAtMs = row.lastWatchedAtMs))
        val saved = repo.loadSavedHomeFeed()
        assertFalse(saved?.second.orEmpty().any { it.cardStyle == ShelfCardStyle.CONTINUE_16_9 })
    }

    @Test
    fun `a film marked watched leaves Continue and undoing it leaves no trace`() = runBlocking {
        watch(film, 500)
        repo.setWatched(film, null, true)
        assertEquals(emptyList<String>(), continuing())
        assertEquals(listOf(film), history())
        repo.getTitleDetail(film)!!.let {
            assertTrue(it.isWatched)
            assertEquals(0L, it.resumePositionMs)
        }
        assertTrue(db.userAffinityDao().getAll(1).isNotEmpty())
        assertEquals(0L, repo.buildPlaybackRequestForItem(film)!!.startPositionMs)

        repo.setWatched(film, null, false)
        assertEquals(emptyList<String>(), history())
        assertFalse(repo.getTitleState(film)!!.isWatched)
    }

    @Test
    fun `marking episodes moves the one place history keeps`() = runBlocking {
        val all = episodes()
        repo.setWatched(series, all[1], true)
        assertEquals(listOf(true, true, false), episodes().map { it.completed })
        assertEquals("e3", repo.getTitleDetail(series)!!.resumeEpisodeId)
        assertEquals(listOf(series), continuing())

        repo.setWatched(series, all[1], false)
        assertEquals(listOf(true, false, false), episodes().map { it.completed })
        assertEquals("e2", repo.getTitleState(series)!!.resumeEpisode!!.episodeId)

        // Nothing before the first: the series is as if never started
        repo.setWatched(series, all[0], false)
        assertNull(db.watchHistoryDao().getForItem(1, series))
    }

    @Test
    fun `finishing the episode Continue Watching shows keeps the card in its place`() = runBlocking {
        val all = episodes()
        watch(series, 500, all[0])
        val before = db.watchHistoryDao().getForItem(1, series)!!.lastWatchedAtMs
        Thread.sleep(2)
        repo.setWatched(series, repo.getTitleState(series)!!.resumeEpisode, true)
        val row = db.watchHistoryDao().getForItem(1, series)!!
        assertEquals(before, row.lastWatchedAtMs)
        assertEquals("e2", row.nextEpisodeId)
        repo.buildLibraryFeed(LibrarySubTab.CONTINUE).single().vodItems.single().let {
            assertEquals("Next · S1 E2 · Part 2", it.episodeLabel)
        }
    }

    @Test
    fun `a whole series marked watched offers Play from the start`() = runBlocking {
        repo.setWatched(series, null, true)
        assertEquals(emptyList<String>(), continuing())
        val detail = repo.getTitleDetail(series)!!
        assertTrue(detail.isWatched)
        assertEquals("", detail.resumeEpisodeId)
        assertEquals(listOf(true, true, true), detail.seasons.getValue(1).map { it.completed })
        assertEquals("e1", repo.buildPlaybackRequestForItem(series)!!.episodeId)

        repo.setWatched(series, null, false)
        assertEquals(listOf(false, false, false), episodes().map { it.completed })
    }

    @Test
    fun `a thumbs down is kept off suggestions only, and a second press clears it`() = runBlocking {
        repo.toggleSaved(film, MediaType.MOVIE)
        repo.setVote(film, MediaType.MOVIE, -1)
        assertEquals(-1, repo.getTitleDetail(film)!!.vote)
        assertEquals(-1, repo.getTitleState(film)!!.vote)
        val saved = repo.buildLibraryFeed(LibrarySubTab.SAVED).flatMap { it.vodItems }
        assertEquals(listOf(film), saved.map { it.itemKey })
        val all = repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.GENRES).second.flatMap { it.vodItems }
        assertTrue(all.all { it.itemKey == film })

        repo.setVote(film, MediaType.MOVIE, 0)
        assertEquals(0, repo.getTitleDetail(film)!!.vote)
    }

    @Test
    fun `hiding never empties a shelf and leaves Continue alone`() {
        fun card(key: String) = MediaCardModel(
            itemKey = key, mediaType = MediaType.MOVIE, tmdbId = null, title = key, year = 2000, rating = 1f, runtime = 1,
            posterUrl = "", backdropUrl = "", qualityBadge = "", sourceCount = 1,
        )
        fun row(style: ShelfCardStyle, vararg keys: String) =
            ShelfRowModel("r", "r", MediaType.MOVIE, 0, "", style, vodItems = keys.map(::card))
        fun keys(row: ShelfRowModel, vararg down: String) = listOf(row).hiding(down.toSet()).single().vodItems.map { it.itemKey }

        assertEquals(listOf("b"), keys(row(ShelfCardStyle.POSTER_2_3, "a", "b"), "a"))
        assertEquals(listOf("a"), keys(row(ShelfCardStyle.POSTER_2_3, "a"), "a"))
        assertEquals(listOf("a", "b"), keys(row(ShelfCardStyle.CONTINUE_16_9, "a", "b"), "a"))
    }

    @Test
    fun `a Kids profile gets no menu for a title it may not see, and votes stay with their profile`() = runBlocking {
        val kid = repo.createProfile("Kid", true, null, 1L)!!
        repo.switchProfile(kid.id, null)
        // The Matrix is rated R
        assertNull(repo.getTitleState(film))
        repo.setVote(film, MediaType.MOVIE, 1)
        assertEquals(1, db.titleVoteDao().get(kid.id, film))
        assertNull(db.titleVoteDao().get(1, film))
        repo.switchProfile(1, null)
        repo.deleteProfile(kid.id)
        assertNull(db.titleVoteDao().get(kid.id, film))
    }

    @Test
    fun `a backup carries votes and removals`() = runBlocking {
        watch(film, 500)
        repo.removeFromContinueWatching(film)
        repo.setVote(film, MediaType.MOVIE, 1)
        val backup = repo.exportEncryptedBackup("passphrase")
        repo.setVote(film, MediaType.MOVIE, 0)
        db.watchHistoryDao().deleteForProfile(1)

        assertTrue(repo.importEncryptedBackup(backup, "passphrase"))
        assertEquals(1, db.titleVoteDao().get(1, film))
        assertNotNull(db.watchHistoryDao().getForItem(1, film))
        assertEquals(emptyList<String>(), continuing())
    }
}
