package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.ChannelPrefsEntity
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.LiveSubTab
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
class KidsLiveAllowlistTest {

    private val fx = KidsLiveFixture()
    private val repo get() = fx.repository
    private val allNames = listOf("Alpha News", "Bravo News", "Charlie Toons", "Delta Toons", "Echo Adult")

    @Before
    fun setUp() = runBlocking {
        fx.setUp()
        // Recents and favorites left on the kid profile must not leak a channel that is not allowed
        for (id in listOf("1", "2", "3", "4", "5")) {
            fx.database.channelPrefsDao().upsert(
                ChannelPrefsEntity(fx.kid.id, fx.key(id), isFavorite = true, lastWatchedAtMs = 5L, watchCount = 3),
            )
        }
        assertTrue(repo.switchProfile(fx.kid.id, null))
    }

    @After
    fun tearDown() = fx.close()

    private suspend fun allowChannel(id: String, allowed: Boolean = true) =
        repo.setKidsChannelApproved(fx.kid.id, fx.key(id), allowed)

    private suspend fun allowCategory(id: String, allowed: Boolean = true) =
        repo.setKidsCategoryApproved(fx.kid.id, fx.playlistId, id, allowed)

    /** Checks every surface a Kids profile can reach against the same expected channel set. */
    private suspend fun assertVisible(vararg ids: String) {
        val expected = ids.map(fx::key).toSet()
        assertEquals("guide", expected, repo.getGuideChannels().map { it.channelKey }.toSet())
        for (tab in listOf(LiveSubTab.ALL, LiveSubTab.CATEGORIES, LiveSubTab.FAVORITES, LiveSubTab.RECENT)) {
            // ALL is also the list channel up/down steps through
            assertEquals("$tab", expected, repo.getLiveChannels(tab).map { it.channelKey }.toSet())
        }
        val search = listOf("News", "Toons", "Echo").flatMap { repo.search(it).liveChannels }
        assertEquals("search", expected, search.map { it.channelKey }.toSet())
        val library = repo.buildLibraryFeed(LibrarySubTab.FAV_CHANNELS).flatMap { it.liveItems }
        assertEquals("library", expected, library.map { it.channelKey }.toSet())

        val home = repo.buildHomeFeed()
        val rails = home.second.flatMap { it.liveItems }.map { it.channelKey }.toSet()
        assertTrue("home rails $rails", expected.containsAll(rails))
        assertEquals("home rails empty", expected.isEmpty(), rails.isEmpty())

        val hiddenNames = allNames.filterIndexed { i, _ -> fx.key("${i + 1}") !in expected }
        hiddenNames.forEach { assertFalse("home shows $it", home.toString().contains(it)) }

        val now = System.currentTimeMillis()
        val past = GuideProgrammeModel(epgChannelId = "", title = "Earlier", description = "", startMs = now - 3_600_000, endMs = now - 1_800_000)
        for (id in listOf("1", "2", "3", "4", "5")) {
            val key = fx.key(id)
            assertEquals("play $id", key in expected, repo.buildPlaybackRequestForLive(key) != null)
            assertEquals("catch-up $id", key in expected, repo.buildCatchUpPlaybackRequest(key, past) != null)
        }
    }

    @Test
    fun `renaming a profile keeps its PIN and what it may watch`() = runBlocking {
        allowChannel("1")
        repo.setProfilePin(fx.kid.id, "1234")
        repo.renameProfile(fx.kid.id, "  Robin ")
        repo.renameProfile(fx.kid.id, "   ")
        assertEquals("Robin", fx.database.profileDao().get(fx.kid.id)?.name)
        assertTrue(repo.verifyProfilePin(fx.kid.id, "1234"))
        assertEquals("Robin", repo.activeProfile.value?.name)
        assertVisible("1")
    }

    @Test
    fun `nothing is allowed by default`() = runBlocking {
        assertVisible()
        assertTrue(repo.getLiveCategories().isEmpty())
    }

    @Test
    fun `allowing one channel shows only that channel`() = runBlocking {
        allowChannel("1")
        assertVisible("1")
        assertEquals(listOf("news"), repo.getLiveCategories().map { it.categoryId })
    }

    @Test
    fun `allowing a category shows all of its channels`() = runBlocking {
        allowCategory("kids")
        assertVisible("3", "4")
        assertEquals(listOf("kids"), repo.getLiveCategories().map { it.categoryId })
    }

    @Test
    fun `category and channel allows combine and can be removed separately`() = runBlocking {
        allowCategory("kids")
        allowChannel("3")
        allowChannel("2")
        assertVisible("2", "3", "4")

        allowCategory("kids", false)
        assertVisible("2", "3")

        allowChannel("2", false)
        allowChannel("3", false)
        assertVisible()
    }

    @Test
    fun `a later sync adds channels only to allowed categories`() = runBlocking {
        allowCategory("kids")
        allowChannel("1")
        repo.buildHomeFeed()

        fx.sync(Triple("6", "Foxtrot Toons", "kids"), Triple("7", "Golf News", "news"))

        val visible = repo.getGuideChannels().map { it.channelKey }.toSet()
        assertEquals(setOf("1", "3", "4", "6").map(fx::key).toSet(), visible)
        assertNotNull(repo.buildPlaybackRequestForLive(fx.key("6")))
        assertNull(repo.buildPlaybackRequestForLive(fx.key("7")))
    }

    @Test
    fun `adult content can never be allowed`() = runBlocking {
        allowCategory("xxx")
        allowChannel("5")
        assertVisible()

        val editor = repo.getKidsLiveEditor(fx.kid.id)
        assertEquals(listOf("news", "kids"), editor.categories.map { it.categoryId })
        assertFalse(editor.channels.any { it.channel.channelKey == fx.key("5") })
    }

    @Test
    fun `an allowed category that turns adult is hidden`() = runBlocking {
        allowCategory("kids")
        val adult = fx.database.liveDao().getAllChannels(fx.playlistId, fx.kid.id)
            .map { if (it.categoryId == "kids") it.copy(categoryName = "Adult 18+") else it }
        fx.database.liveDao().insertChannels(adult)
        assertVisible()
    }

    @Test
    fun `one kid's allows do not apply to another and adults see everything`() = runBlocking {
        allowCategory("kids")
        val sibling = requireNotNull(repo.createProfile("Sib", true, null, 0xFF22C55EL))
        assertTrue(repo.switchProfile(sibling.id, null))
        assertTrue(repo.getGuideChannels().isEmpty())

        assertTrue(repo.switchProfile(1L, null))
        assertEquals(5, repo.getLiveChannels(LiveSubTab.ALL).size)
    }

    @Test
    fun `allows follow their playlist through backup and restore`() = runBlocking {
        allowCategory("kids")
        allowChannel("1")
        val payload = repo.exportEncryptedBackup("passphrase123")

        val restored = KidsLiveFixture()
        try {
            assertTrue(restored.repository.importEncryptedBackup(payload, "passphrase123"))
            val newPlaylist = restored.database.playlistDao().getAll().single().id
            val keys = restored.database.kidsLiveAllowDao().getForProfile(fx.kid.id).map { it.targetKey }.toSet()
            assertEquals(setOf("$newPlaylist:kids", "$newPlaylist:live:1"), keys)
        } finally {
            restored.close()
        }
    }

    @Test
    fun `deleting the profile removes its allows`() = runBlocking {
        allowCategory("kids")
        repo.deleteProfile(fx.kid.id)
        assertTrue(fx.database.kidsLiveAllowDao().getForProfile(fx.kid.id).isEmpty())
    }
}
