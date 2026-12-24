package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ScreenReadsTest {
    private val h = RepoHarness()
    private val repo get() = h.repository
    private val db get() = h.database

    @Before
    fun setUp() = runBlocking {
        h.seedCatalogue()
        h.provider.account("a").apply {
            movies = listOf(Triple("10", "The Matrix (1999)", "1"), Triple("11", "Only In A", "1"))
            channels = listOf(Triple("1", "A One", "1"), Triple("2", "A Two", "1"))
            guide = listOf("epg1")
        }
        h.addXtream("a")
        repo.syncAll()
        // Room notes a write as seen on its own thread, itself a write; let that happen before comparing reads
        db.invalidationTracker.refreshVersionsSync()
    }

    @After
    fun tearDown() = h.close()

    @Test
    fun `a value is kept until a write, a changed input or old age`() = runBlocking {
        var nowMs = 1_000L
        var builds = 0
        val reads = ScreenReads(db) { nowMs }
        suspend fun read(input: Int = 1) = reads.read("x", listOf(input), maxAgeMs = 100) { ++builds }.value

        assertEquals(1, read())
        assertEquals(1, read())
        nowMs += 99
        assertEquals(1, read())
        nowMs += 1
        assertEquals(2, read())
        assertEquals(3, read(input = 2))
        db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:tmdb:603", "MOVIE", 0))
        assertEquals(4, read(input = 2))
        db.savedItemDao().delete(1, "MOVIE:tmdb:603")
        assertEquals(5, read(input = 2))
        nowMs -= 10_000
        assertEquals(6, read(input = 2))
    }

    @Test
    fun `a value that should not be kept is read again`() = runBlocking {
        var builds = 0
        val reads = ScreenReads(db)
        suspend fun read() = reads.read("x", emptyList(), maxAgeMs = 100, keep = { it > 1 }) { ++builds }.value

        assertEquals(1, read())
        assertEquals(2, read())
        assertEquals(2, read())
    }

    @Test
    fun `screens reopen with the same answer and reread after a write`() = runBlocking {
        val home = repo.buildHomeFeed()
        val movies = repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.DISCOVER)
        val live = repo.getLiveChannels(LiveSubTab.ALL)
        assertSame(home, repo.buildHomeFeed())
        assertSame(movies, repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.DISCOVER))
        assertSame(live, repo.getLiveChannels(LiveSubTab.ALL))
        assertSame(live, repo.cachedLiveChannels())

        repo.toggleSaved("MOVIE:tmdb:603", MediaType.MOVIE)
        db.invalidationTracker.refreshVersionsSync()
        assertNotSame(home, repo.buildHomeFeed())
        assertNotSame(movies, repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.DISCOVER))

        val favorite = live.last().channelKey
        repo.toggleFavoriteChannel(favorite)
        db.invalidationTracker.refreshVersionsSync()
        val after = repo.getLiveChannels(LiveSubTab.ALL)
        assertEquals(listOf(favorite), after.filter { it.isFavorite }.map { it.channelKey })
        assertSame(after, repo.cachedLiveChannels())
    }

    @Test
    fun `hidden channel groups and another profile are not answered from the earlier read`() = runBlocking {
        assertEquals(2, repo.getLiveChannels(LiveSubTab.ALL).size)
        repo.setChannelGroupsHidden(repo.getChannelGroups(), hidden = true)
        assertEquals(0, repo.getLiveChannels(LiveSubTab.ALL).size)
        repo.setChannelGroupsHidden(repo.getChannelGroups(), hidden = false)
        assertEquals(2, repo.getLiveChannels(LiveSubTab.ALL).size)

        val movies = repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.DISCOVER)
        val provider = ProviderBits.MAJOR_PROVIDERS.first()
        val providerFeed = repo.buildProviderFeed(provider)
        val kid = repo.createProfile("Kid", isKids = true, pin = null, accentHex = 0)!!
        repo.switchProfile(kid.id, null)
        assertNotSame(movies, repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.DISCOVER))
        assertEquals(0, repo.getLiveChannels(LiveSubTab.ALL).size)
        assertEquals(0, providerFeed.second.size)
    }
}
