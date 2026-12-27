package com.slate.tv.data.db

import com.slate.tv.data.db.seedDefaultProfile
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProfileIsolationTest {

    private lateinit var db: SlateDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            SlateDatabase::class.java,
        ).build()
        SlateDatabase.seedDefaultProfile(db.openHelper.writableDatabase)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun savedHistoryAndFavoritesStayWithTheirProfile() = runTest {
        val kids = db.profileDao().upsert(ProfileEntity(name = "Kids", isKids = true))
        assertEquals(2L, kids)

        db.savedItemDao().insert(SavedItemEntity(profileId = 1L, itemKey = "MOVIE:tmdb:1", mediaType = "MOVIE", savedAtMs = 1))
        db.watchHistoryDao().upsert(history(profileId = kids, itemKey = "SERIES:tmdb:2"))
        db.liveDao().insertChannels(listOf(channel("1:live:5")))
        db.channelPrefsDao().setFavorite(1L, "1:live:5", true)

        assertTrue(db.savedItemDao().isSaved(1L, "MOVIE:tmdb:1"))
        assertFalse(db.savedItemDao().isSaved(kids, "MOVIE:tmdb:1"))
        assertEquals(0, db.watchHistoryDao().getAllHistory(1L).size)
        assertEquals(1, db.watchHistoryDao().getAllHistory(kids).size)
        assertEquals(1, db.liveDao().getFavoriteChannels(1L, profileId = 1L).size)
        assertEquals(0, db.liveDao().getFavoriteChannels(1L, profileId = kids).size)
    }

    @Test
    fun channelPrefsSurviveChannelReplacementOnSync() = runTest {
        db.liveDao().insertChannels(listOf(channel("1:live:5")))
        db.channelPrefsDao().recordWatch(1L, "1:live:5", watchedAtMs = 500)
        db.liveDao().replaceLiveData(1L, emptyList(), listOf(channel("1:live:5", name = "Renamed")))

        val ch = db.liveDao().getChannel("1:live:5", profileId = 1L)!!
        assertEquals("Renamed", ch.name)
        assertEquals(500L, ch.lastWatchedAtMs)
        assertEquals(1, ch.watchCount)
    }

    private fun channel(key: String, name: String = "ESPN") = LiveChannelEntity(
        channelKey = key, playlistId = 1L, streamId = "5", channelNum = 5, name = name,
        categoryId = "s", categoryName = "Sports", logoUrl = "", epgChannelId = "espn", streamUrl = "http://x/5.ts",
    )

    private fun history(profileId: Long, itemKey: String) = WatchHistoryEntity(
        profileId = profileId, itemKey = itemKey, mediaType = "SERIES", title = "T", posterUrl = "", backdropUrl = "",
        positionMs = 10, durationMs = 100, progressFraction = 0.1f, completed = false, lastWatchedAtMs = 1,
    )
}
