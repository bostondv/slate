package com.slate.tv.data.repo

import android.app.Application
import com.slate.tv.data.db.CategoryKey
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MAX_GROUP_CHANNELS
import com.slate.tv.domain.OWN_GROUP_PLAYLIST_ID
import com.slate.tv.domain.moved
import com.slate.tv.domain.ownGroupId
import com.slate.tv.domain.reorderKeeping
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ChannelListsTest {

    private val fx = KidsLiveFixture()
    private val repo get() = fx.repository

    @Before
    fun setUp() = runBlocking { fx.setUp() }

    @After
    fun tearDown() = fx.close()

    private fun keys(vararg ids: String) = ids.map(fx::key)

    private suspend fun favorites() = repo.getLiveChannels(LiveSubTab.FAVORITES).map { it.channelKey }

    private suspend fun favorite(vararg ids: String) = ids.forEach { repo.toggleFavoriteChannel(fx.key(it)) }

    private suspend fun group(id: Long) =
        repo.getLiveChannels(LiveSubTab.CATEGORIES, CategoryKey.of(OWN_GROUP_PLAYLIST_ID, "$id")).map { it.channelKey }

    private suspend fun groupOf(name: String, vararg ids: String): Long {
        val id = repo.createOwnGroup(name)!!
        ids.forEach { assertTrue(repo.setInOwnGroup(id, fx.key(it), true)) }
        return id
    }

    @Test
    fun `reordering keeps what is not on screen in its place`() {
        assertEquals(listOf("c", "x", "a", "b"), reorderKeeping(listOf("a", "x", "b", "c"), listOf("c", "a", "b")))
        assertEquals(listOf("b", "a"), reorderKeeping(listOf("a", "b"), listOf("b", "gone", "a")))
        assertEquals(listOf(2, 3, 1), moved(listOf(1, 2, 3), 0, 2))
        assertEquals(listOf(1, 2, 3), moved(listOf(1, 2, 3), 0, -1))
        assertNull(ownGroupId(CategoryKey.of(12, "7")))
        assertNull("a bare category id is a playlist group", ownGroupId("4"))
        assertEquals(4L, ownGroupId(CategoryKey.of(OWN_GROUP_PLAYLIST_ID, "4")))
    }

    @Test
    fun `favorites take the viewer's order everywhere and new ones go last`() = runBlocking {
        favorite("1", "2", "3")
        repo.orderFavorites(keys("3", "1", "2"))
        favorite("4")
        val expected = keys("3", "1", "2", "4")
        assertEquals(expected, favorites())
        assertEquals("guide", expected, repo.getGuideChannels().take(4).map { it.channelKey })
        assertEquals("library", expected, repo.buildLibraryFeed(LibrarySubTab.FAV_CHANNELS).single().liveItems.map { it.channelKey })
        assertEquals("home", expected, repo.buildHomeFeed().second.first { it.id == "on_tv_now" }.liveItems.take(4).map { it.channelKey })

        // Watching one does not pull it forward, and removing and adding it again puts it at the end
        repo.recordLiveWatch(fx.key("4"))
        assertEquals(expected, favorites())
        favorite("3", "3")
        assertEquals(keys("1", "2", "4", "3"), favorites())
    }

    @Test
    fun `a vanished channel keeps its place in favorites and groups and comes back to it`() = runBlocking {
        favorite("1", "2", "3")
        repo.orderFavorites(keys("1", "2", "3"))
        val id = groupOf("Mine", "1", "2", "3")

        fx.drop("2")
        assertEquals(keys("1", "3"), favorites())
        assertEquals(keys("1", "3"), group(id))
        repo.orderFavorites(keys("3", "1"))
        repo.orderOwnGroup(id, keys("3", "1"))
        assertEquals(2, repo.getOwnGroups().single().shown)

        fx.sync(Triple("2", "Bravo News", "news"))
        assertEquals(keys("3", "2", "1"), favorites())
        assertEquals(keys("3", "2", "1"), group(id))
    }

    @Test
    fun `own groups come first, keep hidden channels and can be renamed, moved and deleted`() = runBlocking {
        val news = groupOf("  Evening  ", "3", "1")
        val more = groupOf("More")
        assertNull(repo.createOwnGroup("   "))
        assertEquals(listOf("Evening", "More", "News"), repo.getLiveCategories().map { it.name }.take(3))
        assertEquals(keys("3", "1"), group(news))

        repo.setChannelGroupsHidden(repo.getChannelGroups(), true)
        assertEquals("hidden playlist groups still show in own groups", keys("3", "1"), group(news))
        // The adult group has no row to hide it with
        assertEquals(keys("5"), repo.getLiveChannels(LiveSubTab.ALL).map { it.channelKey })
        assertEquals(listOf("Evening", "More", "XXX Adult"), repo.getLiveCategories().map { it.name })
        assertTrue("picker lists hidden groups", repo.getChannelPicker().channels.size == 4)

        repo.moveOwnGroup(more, up = true)
        repo.renameOwnGroup(news, "Late")
        assertEquals(listOf("More", "Late"), repo.getOwnGroups().map { it.name })
        repo.deleteOwnGroup(more)
        assertEquals(listOf("Late"), repo.getOwnGroups().map { it.name })
    }

    @Test
    fun `a group is full at the sync limit`() = runBlocking {
        val id = repo.createOwnGroup("Big")!!
        repeat(MAX_GROUP_CHANNELS) { assertTrue(repo.setInOwnGroup(id, fx.key("x$it"), true)) }
        assertFalse(repo.setInOwnGroup(id, fx.key("1"), true))
        assertTrue("already there", repo.setInOwnGroup(id, fx.key("x0"), true))
    }

    @Test
    fun `kids get no groups and cannot reorder, but see allowed favorites in order`() = runBlocking {
        val adults = groupOf("Grown ups", "1")
        fx.database.channelPrefsDao().upsert(
            com.slate.tv.data.db.ChannelPrefsEntity(fx.kid.id, fx.key("4"), isFavorite = true, favoriteOrder = 1),
        )
        listOf("3", "5").forEach {
            fx.database.channelPrefsDao().upsert(
                com.slate.tv.data.db.ChannelPrefsEntity(fx.kid.id, fx.key(it), isFavorite = true, favoriteOrder = 2),
            )
        }
        assertTrue(repo.switchProfile(fx.kid.id, null))
        repo.setKidsCategoryApproved(fx.kid.id, fx.playlistId, "kids", true)

        assertEquals(keys("4", "3"), favorites())
        assertNull(repo.createOwnGroup("Sneaky"))
        assertTrue(repo.getOwnGroups().isEmpty())
        assertTrue(repo.getChannelPicker().channels.isEmpty())
        assertEquals(listOf("Cartoons"), repo.getLiveCategories().map { it.name })
        assertTrue("another profile's group", group(adults).isEmpty())
        repo.orderFavorites(keys("3", "4"))
        assertEquals(keys("4", "3"), favorites())
    }

    @Test
    fun `renumbered streams, deleted playlists and deleted profiles`() = runBlocking {
        val id = groupOf("Mine", "1", "2")
        CatalogWriter(fx.database).moveUserData(emptyMap(), mapOf(fx.key("1") to fx.key("3")))
        assertEquals(keys("3", "2"), group(id))

        val other = repo.createProfile("Other", false, null, 1L)!!
        assertTrue(repo.switchProfile(other.id, null))
        groupOf("Theirs", "1")
        assertTrue(repo.switchProfile(1L, null))
        assertTrue(repo.deleteProfile(other.id))
        assertEquals(listOf("Mine"), fx.database.customGroupDao().getAllEntries().map { it.name })
        assertEquals(2, fx.database.customGroupDao().getAllChannelEntries().size)

        repo.deletePlaylist(fx.playlistId)
        assertTrue(fx.database.customGroupDao().getAllChannelEntries().isEmpty())
    }

    @Test
    fun `a backup carries favorite order and own groups`() = runBlocking {
        favorite("1", "2")
        repo.orderFavorites(keys("2", "1"))
        groupOf("Mine", "3", "1")
        val payload = repo.exportEncryptedBackup("passphrase123")

        val restored = KidsLiveFixture()
        try {
            restored.setUp()
            assertTrue(restored.repository.importEncryptedBackup(payload, "passphrase123"))
            val target = restored.repository
            val group = target.getOwnGroups().single()
            assertEquals("Mine", group.name)
            val dao = restored.database.customGroupDao()
            assertEquals(listOf("3", "1"), dao.getChannels(group.id).map { it.channelKey.substringAfterLast(':') })
            val order = restored.database.channelPrefsDao().getAll(1L).filter { it.isFavorite }.sortedBy { it.favoriteOrder }
            assertEquals(listOf("2", "1"), order.map { it.channelKey.substringAfterLast(':') })
        } finally {
            restored.close()
        }
    }
}
