package com.slate.tv.data.repo

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.Redactor
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.TextCleaner
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class DataLayerFixesTest {
    private val h = RepoHarness()
    private val repo get() = h.repository
    private val db get() = h.database

    @Before
    fun setUp() = runBlocking {
        h.seedCatalogue()
        h.provider.account("a").apply {
            movies = listOf(Triple("10", "The Matrix (1999)", "1"), Triple("11", "Only In A", "1"))
            channels = listOf(Triple("1", "A One", "1"))
            guide = listOf("epg1")
        }
        h.provider.account("b").apply {
            movies = listOf(Triple("20", "The Matrix (1999)", "1"), Triple("21", "Only In B", "1"))
            channels = listOf(Triple("2", "B Two", "1"))
            guide = listOf("epg2")
        }
        Unit
    }

    @After
    fun tearDown() = h.close()

    private suspend fun titles() = db.vodDao().getAllActiveItemsByMediaType("MOVIE").map { it.title }.toSet()
    private val all = setOf("The Matrix", "Only In A", "Only In B")

    @Test
    fun `a failing or disabled playlist keeps its titles`() = runBlocking {
        val a = h.addXtream("a")
        val b = h.addXtream("b")
        repo.syncAll()
        assertEquals(all, titles())

        h.provider.account("b").failing = true
        repo.syncAll()
        assertEquals(all, titles())

        repo.setPlaylistEnabled(b.id, false)
        repo.syncAll()
        assertEquals(setOf("The Matrix", "Only In A"), titles())
        repo.setPlaylistEnabled(b.id, true)
        assertEquals(all, titles())
        assertNotNull(a)
    }

    @Test
    fun `disabling or deleting the owner keeps a title another playlist carries`() = runBlocking {
        val a = h.addXtream("a")
        h.addXtream("b")
        repo.syncAll()

        repo.setPlaylistEnabled(a.id, false)
        assertEquals(setOf("The Matrix", "Only In B"), titles())
        repo.setPlaylistEnabled(a.id, true)

        repo.deletePlaylist(a.id)
        assertEquals(setOf("The Matrix", "Only In B"), titles())
        assertEquals(1, db.vodDao().getSourcesForItem("MOVIE:tmdb:603").size)
    }

    @Test
    fun `categories with the same provider id stay separate`() = runBlocking {
        val a = h.addXtream("a")
        val b = h.addXtream("b")
        repo.syncAll()

        val categories = repo.getVodCategories(MediaType.MOVIE)
        assertEquals(2, categories.map { it.key }.toSet().size)
        for (category in categories) {
            val rows = repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.FOLDERS, categoryId = category.key).second
            val own = if (category.playlistId == a.id) "Only In A" else "Only In B"
            assertEquals(setOf("The Matrix", own), rows.single().vodItems.map { it.title }.toSet())
        }
        val live = repo.getLiveCategories().first { it.playlistId == b.id }
        assertEquals(listOf("B Two"), repo.getLiveChannels(LiveSubTab.CATEGORIES, live.key).map { it.channelName })
    }

    @Test
    fun `saved Home returns for its own profile with live channels looked up fresh`() = runBlocking {
        val a = h.addXtream("a")
        repo.syncAll()
        val profile = repo.activeProfileId.value
        val channel = repo.getLiveChannels(LiveSubTab.ALL).first()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.filesDir, "home_feed.json")
        val store = HomeFeedStore(file)
        val card = MediaCardModel(
            itemKey = "MOVIE:raw:1", mediaType = MediaType.MOVIE, tmdbId = null, title = "Saved \"film\"", year = 2024, rating = 7.5f,
            runtime = 100, posterUrl = "p", backdropUrl = "b", qualityBadge = "4K", sourceCount = 2, progressFraction = 0.25f,
        )
        val hero = HeroStageModel(
            itemKey = card.itemKey, mediaType = card.mediaType, title = card.title, providerLabel = "", providerAccentHex = 1L,
            typeLabel = "Movie", rating = card.rating, year = card.year, lengthLabel = "1h 40m", qualityBadge = "4K", synopsis = "",
            playLabel = "Resume", sourceCount = 2, techReadout = "", backdropUrl = card.backdropUrl,
        )
        val rows = listOf(
            ShelfRowModel("m", "Films", MediaType.MOVIE, 1L, "", ShelfCardStyle.POSTER_2_3, vodItems = listOf(card)),
            ShelfRowModel(
                "l", "On TV now", MediaType.LIVE_TV, 1L, "", ShelfCardStyle.LIVE_16_9,
                liveItems = listOf(channel.copy(nowTitle = "Yesterday's show")),
            ),
        )
        store.save(profile, false, hero, rows)

        assertTrue(channel.streamUrl.isNotBlank())
        assertTrue(channel.streamUrl !in file.readText() && "http" !in file.readText())
        assertNull(store.load(profile + 1, false))
        assertNull(store.load(profile, true))

        val (savedHero, savedRows) = repo.loadSavedHomeFeed()!!
        assertEquals(hero, savedHero)
        assertEquals(listOf(card), savedRows[0].vodItems)
        assertEquals(channel, savedRows[1].liveItems.single().copy(progressFraction = channel.progressFraction, remainingLabel = channel.remainingLabel))

        repo.deletePlaylist(a.id)
        assertTrue(!file.exists())
    }

    @Test
    fun `a kept Discover page is dropped when the catalogue or profile changes`() = runBlocking {
        db.profileDao().upsert(ProfileEntity(id = 1, name = "Home", isKids = false, pinHash = "", accentHex = 1, createdAtMs = 1))
        h.provider.account("a").movies = (1..20).map { Triple("$it", "Some Film Number $it", "1") }
        val a = h.addXtream("a")
        repo.syncAll()
        db.openHelper.writableDatabase.execSQL(
            "UPDATE vod_items SET matchConfidence = 2, tmdbId = rowid, voteCount = 5000, voteAverage = 7.5, popularity = 50, " +
                "posterUrl = 'p', backdropUrl = 'b', releaseYear = 2020, releaseDate = '2020-01-01', latestReleaseDate = '2020-01-01'",
        )
        val built = repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.DISCOVER)
        assertTrue(built.first != null && built.second.isNotEmpty())
        assertEquals(built, repo.cachedDiscoverFeed(MediaType.MOVIE))
        assertNull(repo.cachedDiscoverFeed(MediaType.SERIES))

        assertTrue(repo.switchProfile(repo.createProfile("Kid", isKids = true)!!.id))
        assertNull("a Kids profile never sees what was featured for another", repo.cachedDiscoverFeed(MediaType.MOVIE))
        assertTrue(repo.switchProfile(1))
        repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.DISCOVER)
        assertEquals(built.first, repo.cachedDiscoverFeed(MediaType.MOVIE)?.first)

        repo.setPlaylistEnabled(a.id, false)
        assertNull(repo.cachedDiscoverFeed(MediaType.MOVIE))
    }

    @Test
    fun `a film on live TV brings its library copy to the player`() = runBlocking {
        h.addXtream("a")
        h.provider.account("a").apply {
            movies = listOf(Triple("9", "Some Film", "1"))
            categories = listOf("1" to "US| MOVIES")
            channels = listOf(Triple("1", "Film One", "1"))
            guide = listOf("epg1")
        }
        repo.syncAll()
        val key = repo.getLiveChannels(LiveSubTab.ALL).single().channelKey
        assertNull(repo.buildPlaybackRequestForLive(key)!!.liveChannel!!.matchedVodItemKey)

        db.openHelper.writableDatabase.apply {
            execSQL("UPDATE vod_items SET tmdbId = 77, matchConfidence = 2")
            execSQL("UPDATE epg_programmes SET matchedTmdbId = 77")
        }
        val film = repo.buildPlaybackRequestForLive(key)!!.liveChannel!!.matchedVodItemKey
        db.query("SELECT itemKey FROM vod_items", null).use {
            assertTrue(it.moveToFirst())
            assertEquals(it.getString(0), film)
        }
    }

    @Test
    fun `hidden channel groups leave the lists but favorites and other profiles keep them`() = runBlocking {
        h.addXtream("a")
        h.provider.account("a").apply {
            categories = listOf("1" to "US| NEWS", "2" to "UK| SPORT")
            channels = listOf(Triple("1", "News One", "1"), Triple("2", "Sport One", "2"), Triple("3", "Sport Two", "2"))
            guide = listOf("epg1", "epg2", "epg3")
        }
        repo.syncAll()
        suspend fun shown() = repo.getLiveChannels(LiveSubTab.ALL).map { it.channelName }.toSet()
        assertEquals(setOf("News One", "Sport One", "Sport Two"), shown())
        assertEquals(3, repo.cachedLiveChannels()?.size)

        val sport = repo.getChannelGroups().single { "UK| SPORT" in it.names }
        assertEquals(2, sport.channels)
        repo.toggleFavoriteChannel(repo.getLiveChannels(LiveSubTab.ALL).single { it.channelName == "Sport Two" }.channelKey)
        assertEquals(listOf("Sport Two"), repo.cachedLiveChannels()?.filter { it.isFavorite }?.map { it.channelName })
        repo.setChannelGroupsHidden(listOf(sport), true)
        assertNull(repo.cachedLiveChannels())

        assertEquals(setOf("News One", "Sport Two"), shown())
        assertEquals(setOf("News One", "Sport Two"), repo.getGuideChannels().map { it.name }.toSet())
        assertEquals(listOf("US| NEWS"), repo.getLiveCategories().map { it.name })
        assertEquals(listOf("Sport Two"), repo.search("sport").liveChannels.map { it.channelName })
        assertTrue(repo.getChannelGroups().single { "UK| SPORT" in it.names }.hidden)

        val hiddenNumber = db.liveDao().getAllActiveChannels(repo.activeProfileId.value).single { it.name == "Sport One" }.channelNum
        val shownNumber = db.liveDao().getAllActiveChannels(repo.activeProfileId.value).single { it.name == "News One" }.channelNum
        assertNull(repo.findChannelByNumber(hiddenNumber))
        assertEquals("News One", repo.findChannelByNumber(shownNumber)?.name)

        assertEquals(repo.activeProfileId.value, repo.createProfile("Main", isKids = false)?.id)
        repo.switchProfile(repo.createProfile("Guest", isKids = false)!!.id)
        assertEquals(3, shown().size)
    }

    @Test
    fun `now and next reads only the programmes in its window`() = runBlocking {
        h.addXtream("a")
        repo.syncAll()
        val now = System.currentTimeMillis()
        val hour = 3600_000L
        db.epgDao().insertBatch(
            listOf(
                EpgProgrammeEntity(epgChannelId = "epg1", title = "Over", description = "", startEpochMs = now - 9 * hour, endEpochMs = now - 8 * hour),
                EpgProgrammeEntity(epgChannelId = "epg1", title = "All day", description = "", startEpochMs = now - 20 * hour, endEpochMs = now + 9 * hour),
                EpgProgrammeEntity(epgChannelId = "epg1", title = "Tomorrow", description = "", startEpochMs = now + 20 * hour, endEpochMs = now + 21 * hour),
                EpgProgrammeEntity(epgChannelId = "nobody has this", title = "Unused", description = "", startEpochMs = now - 1, endEpochMs = now + hour),
            ),
        )
        val titles = db.epgDao().getProgrammesInWindow(now, now + 3 * hour).map { it.title }
        assertTrue("All day" in titles)
        assertTrue(titles.none { it == "Over" || it == "Tomorrow" || it == "Unused" })
    }

    @Test
    fun `refreshing one guide leaves the other playlist's guide`() = runBlocking {
        h.addXtream("a")
        val b = h.addXtream("b")
        repo.syncAll()
        repo.syncPlaylist(b.id)
        val now = System.currentTimeMillis()
        val ids = db.epgDao().getProgrammesInWindow(now, now + 1).map { it.epgChannelId }
        assertEquals(listOf("epg1", "epg2"), ids.sorted())
    }

    @Test
    fun `entering the same account again updates it`() = runBlocking {
        val first = h.addXtream("a")
        val again = repo.saveXtreamPlaylist("Renamed", h.provider.host + "/", "a", "newpass")
        assertEquals(first.id, again.id)
        assertEquals("newpass", db.playlistDao().getAll().single().password)
    }

    @Test
    fun `corrected details replace only a playlist whose first load failed`() = runBlocking {
        h.provider.account("typo").failing = true
        h.addXtream("typo")
        repo.syncAll()
        val a = h.addXtream("a")
        assertEquals("the failed one is replaced", listOf(a.id), db.playlistDao().getAll().map { it.id })
        h.addXtream("b")
        assertEquals("one still waiting for its first load stays", 2, db.playlistDao().getAll().size)
        repo.syncAll()
        assertEquals(all, titles())

        h.provider.account("a").failing = true
        repo.syncAll()
        h.addXtream("c")
        assertEquals("one that has worked stays", 3, db.playlistDao().getAll().size)
    }

    @Test
    fun `sync errors never show the address or password`() = runBlocking {
        h.provider.account("a").failing = true
        h.addXtream("a")
        repo.syncAll()
        val error = repo.syncProgress.value.error.orEmpty()
        assertTrue(error, error.isNotBlank())
        assertFalse(error, "secretpass" in error || "http" in error)
        assertEquals(
            "see http://host.tv:80/… now password=…",
            Redactor.redact("see http://u:p@host.tv:80/live/u/p/1.ts now password=hunter2"),
        )
    }

    @Test
    fun `finishing an episode offers the next one`() = runBlocking {
        h.provider.account("a").apply {
            series = listOf(Triple("30", "Some Show", "1"))
            episodes = 3
        }
        h.addXtream("a")
        repo.syncAll()
        val key = db.vodDao().getAllActiveItemsByMediaType("SERIES").single().itemKey
        val first = repo.buildPlaybackRequestForItem(key)!!
        assertEquals("e1", first.episodeId)
        repo.recordVodProgress(key, MediaType.SERIES, "Some Show", "", "", 990, 1000, 1, 1, "e1", "Part 1")

        val row = repo.buildHomeFeed().second.first { it.id == "continue_series" }
        assertEquals(0f, row.vodItems.single().progressFraction)
        assertTrue(row.vodItems.single().episodeLabel.contains("S1 E2"))
        val next = repo.buildPlaybackRequestForItem(key)!!
        assertEquals("e2", next.episodeId)
        assertEquals(0L, next.startPositionMs)
        assertEquals("e2", repo.getTitleDetail(key)!!.resumeEpisodeId)
    }

    @Test
    fun `repeated progress saves count once towards taste`() = runBlocking {
        h.addXtream("a")
        repo.syncAll()
        repeat(100) {
            repo.recordVodProgress("MOVIE:tmdb:603", MediaType.MOVIE, "The Matrix", "", "", 100L + it, 10_000)
        }
        assertEquals(1f, db.userAffinityDao().getAll(1).first { it.tagKey == "genre:28" }.score, 0.01f)
    }

    @Test
    fun `M3U ids survive reordering and follow old positional ids`() = runBlocking {
        fun entry(n: Int) = "#EXTINF:-1 group-title=\"News\",Ch $n\n${h.provider.host}/live/u/p/$n.ts\n"
        h.provider.m3u = "#EXTM3U\n" + entry(1) + entry(2)
        val list = repo.saveM3uPlaylist("List", h.provider.host + "/list.m3u", "")
        repo.syncAll()
        val key = "${list.id}:live:2"

        // What an earlier version stored: the id with its list position
        val old = db.liveDao().getRawChannels(list.id).first { it.channelKey == key }
        db.liveDao().deleteChannels(listOf(key))
        db.liveDao().insertChannels(listOf(old.copy(channelKey = "${list.id}:live:2_2", streamId = "2_2")))
        repo.toggleFavoriteChannel("${list.id}:live:2_2")

        h.provider.m3u = "#EXTM3U\n" + entry(2) + entry(1)
        repo.syncAll()
        assertEquals(listOf(key), db.liveDao().getActiveFavoriteChannels(1).map { it.channelKey })
    }

    @Test
    fun `restoring a backup keeps favourite channels`() = runBlocking {
        val a = h.addXtream("a")
        repo.syncAll()
        repo.toggleFavoriteChannel("${a.id}:live:1")
        val backup = repo.exportEncryptedBackup("pass phrase")

        val other = RepoHarness()
        try {
            other.database.playlistDao().insertOrReplace(a.copy(id = 0, name = "Filler", username = "z"))
            assertTrue(other.repository.importEncryptedBackup(backup, "pass phrase"))
            val restored = other.database.playlistDao().getAll().first { it.username == "a" }
            assertNotEquals(a.id, restored.id)
            assertEquals(
                listOf("${restored.id}:live:1"),
                other.database.channelPrefsDao().getAll(1).map { it.channelKey },
            )
        } finally {
            other.close()
        }
    }

    @Test
    fun `old PIN hashes upgrade and wrong tries back off`() = runBlocking {
        repo.bootstrapInitialState()
        val dao = db.profileDao()
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest("1234".toByteArray())
            .joinToString("") { "%02x".format(it) }
        dao.upsert(dao.get(1)!!.copy(pinHash = sha))
        assertTrue(repo.verifyProfilePin(1, "1234"))
        assertTrue(dao.get(1)!!.pinHash.startsWith("pbkdf2$"))
        assertTrue(repo.verifyProfilePin(1, "1234"))

        repeat(4) { assertFalse(repo.verifyProfilePin(1, "0000")) }
        assertEquals(0L, repo.pinLockRemainingMs(1))
        assertFalse(repo.verifyProfilePin(1, "0000"))
        assertTrue(repo.pinLockRemainingMs(1) > 0)
        assertFalse("locked even with the right PIN", repo.verifyProfilePin(1, "1234"))
    }

    @Test
    fun `a forgotten PIN is replaced only with a playlist secret`() = runBlocking {
        repo.bootstrapInitialState()
        db.playlistDao().insertOrReplace(
            PlaylistConfigEntity(name = "X", protocol = "XTREAM", host = "http://127.0.0.1:1", username = "u", password = "pass word"),
        )
        db.playlistDao().insertOrReplace(
            PlaylistConfigEntity(name = "M", protocol = "M3U", host = "", username = "", password = "", m3uUrl = "http://127.0.0.1:1/a.m3u"),
        )
        repo.setProfilePin(1, "1234")
        repeat(5) { assertFalse(repo.verifyProfilePin(1, "0000")) }

        assertNotNull(repo.resetProfilePin(1, "", "5678"))
        assertNotNull(repo.resetProfilePin(1, "wrong", "5678"))
        assertNotNull(repo.resetProfilePin(1, "pass word", "56"))
        assertNull(repo.resetProfilePin(1, " pass word ", "5678"))
        assertEquals("the wait is over too", 0L, repo.pinLockRemainingMs(1))
        assertFalse(repo.verifyProfilePin(1, "1234"))
        assertTrue(repo.verifyProfilePin(1, "5678"))
        assertNull(repo.resetProfilePin(1, "http://127.0.0.1:1/a.m3u", "4321"))
        assertTrue(repo.verifyProfilePin(1, "4321"))

        repeat(5) { assertNotNull(repo.resetProfilePin(1, "wrong", "5678")) }
        assertNotNull("locked even with the right password", repo.resetProfilePin(1, "pass word", "5678"))
        assertTrue(repo.verifyProfilePin(1, "4321"))
    }

    @Test
    fun `more than 999 saved titles load`() = runBlocking {
        repo.bootstrapInitialState()
        h.addXtream("a")
        repeat(1200) { db.savedItemDao().insert(SavedItemEntity(1, "MOVIE:raw:$it", "MOVIE", it.toLong())) }
        repo.buildCatalogSectionFeed(MediaType.MOVIE, CatalogSubTab.SAVED)
        Unit
    }

    @Test
    fun `without a catalogue Home is built from the playlist's categories`() = runBlocking {
        db.tmdbCatalogDao().clearAll()
        val a = h.addXtream("a")
        db.vodDao().insertCategories(listOf(com.slate.tv.data.db.VodCategoryEntity(a.id, "MOVIE", "1", "Drama", 0)))
        db.vodDao().insertItems(
            listOf(
                com.slate.tv.domain.CatalogMatcher(emptyList()).matchAndCollapse(
                    a.id,
                    listOf(
                        com.slate.tv.domain.RawProviderVodEntry(
                            streamId = "1", mediaType = "MOVIE", rawTitle = "Plain Film (2020)",
                            containerExtension = "mp4", streamUrl = "u", streamIcon = "http://art/1.jpg",
                            categoryId = "1", categoryName = "Drama", providerRating = 7f,
                        ),
                    ),
                    "EN",
                ).items.single(),
            ),
        )
        db.vodDao().insertSources(
            listOf(
                com.slate.tv.data.db.VodSourceEntity(
                    "${a.id}:MOVIE:1", "MOVIE:raw:1", a.id, "1", "mp4", "Plain Film", "u", "EN", "", false, 0,
                    categoryId = "1",
                ),
            ),
        )
        val (hero, rows) = repo.buildHomeFeed()
        val card = rows.single { it.title == "Drama" }.vodItems.single()
        assertEquals("http://art/1.jpg", card.posterUrl)
        assertEquals(2020, card.year)
        assertEquals(7f, card.rating)
        assertNotNull(hero)
    }

    @Test
    fun `provider boilerplate is stripped`() {
        assertEquals("A story. Indeed.", TextCleaner.clean("A story.. Indeed. ¤ Category: Drama"))
        assertEquals("Wait... what?", TextCleaner.clean("Wait... what?"))
    }
}
