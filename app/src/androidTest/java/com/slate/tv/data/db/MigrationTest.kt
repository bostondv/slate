package com.slate.tv.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    private val dbName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        SlateDatabase::class.java,
    )

    @Test
    fun v1ToV2KeepsHistoryAndMovesFavoritesToDefaultProfile() = runTest {
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                "INSERT INTO watch_history (itemKey, mediaType, title, posterUrl, backdropUrl, positionMs, " +
                    "durationMs, progressFraction, completed, seasonNumber, episodeNumber, episodeId, episodeTitle, " +
                    "lastWatchedAtMs) VALUES ('MOVIE:tmdb:1', 'MOVIE', 'One', '', '', 1000, 10000, 0.1, 0, 0, 0, '', '', 42)",
            )
            execSQL("INSERT INTO saved_items (itemKey, mediaType, savedAtMs) VALUES ('SERIES:tmdb:2', 'SERIES', 7)")
            execSQL("INSERT INTO user_affinity (tagKey, score, updatedAtMs) VALUES ('genre:878', 2.5, 1)")
            execSQL(
                "INSERT INTO live_channels (channelKey, playlistId, streamId, channelNum, name, categoryId, " +
                    "categoryName, logoUrl, epgChannelId, streamUrl, isFavorite, lastWatchedAtMs, watchCount, " +
                    "observedQuality, isDead) VALUES ('1:live:9', 1, '9', 9, 'ESPN', 's', 'Sports', '', 'espn', " +
                    "'http://x/9.ts', 1, 99, 3, '1080p', 0)",
            )
            close()
        }

        helper.runMigrationsAndValidate(dbName, 2, true)

        // Reopen through Room so DAO queries (and the profile overlay join) are exercised
        val db = androidx.room.Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            SlateDatabase::class.java,
            dbName,
        ).build()
        try {
            assertEquals("Home", db.profileDao().get(ProfileEntity.DEFAULT_ID)?.name)
            assertEquals(42L, db.watchHistoryDao().getForItem(1L, "MOVIE:tmdb:1")?.lastWatchedAtMs)
            assertTrue(db.savedItemDao().isSaved(1L, "SERIES:tmdb:2"))
            assertEquals(2.5f, db.userAffinityDao().get(1L, "genre:878")?.score)

            val fav = db.liveDao().getFavoriteChannels(1L, profileId = 1L).single()
            assertEquals("1:live:9", fav.channelKey)
            assertEquals(3, fav.watchCount)
            // Another profile sees the same channel without the favorite
            assertEquals(false, db.liveDao().getChannel("1:live:9", profileId = 2L)?.isFavorite)
        } finally {
            db.close()
        }
    }

    @Test
    fun v2ToV3AddsVodPlaylistIndex() = runTest {
        helper.createDatabase(dbName, 2).apply {
            close()
        }
        helper.runMigrationsAndValidate(dbName, 3, true)
    }

    @Test
    fun v6ToV7KeepsHistoryAndSavedTitles() = runTest {
        helper.createDatabase(dbName, 6).apply {
            execSQL("INSERT INTO saved_items (profileId, itemKey, mediaType, savedAtMs) VALUES (1, 'MOVIE:tmdb:2', 'MOVIE', 7)")
            close()
        }
        helper.runMigrationsAndValidate(dbName, 7, true).use { db ->
            db.query("SELECT savedAtMs FROM saved_items WHERE itemKey = 'MOVIE:tmdb:2'").use {
                assertTrue(it.moveToFirst())
                assertEquals(7L, it.getLong(0))
            }
        }
    }

    @Test
    fun v15ToV16AddsTastePicksAndKeepsVotes() = runTest {
        helper.createDatabase(dbName, 15).apply {
            execSQL("INSERT INTO title_votes (profileId, itemKey, mediaType, vote, votedAtMs) VALUES (1, 'MOVIE:tmdb:2', 'MOVIE', 1, 7)")
            close()
        }
        helper.runMigrationsAndValidate(dbName, 16, true).use { db ->
            db.query("SELECT vote FROM title_votes").use { assertTrue(it.moveToFirst()) }
            db.query("SELECT * FROM taste_picks").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun v16ToV17AddsTagsCsvAndKeepsCatalogueAndVodRows() = runTest {
        helper.createDatabase(dbName, 16).apply {
            execSQL(
                "INSERT INTO tmdb_catalog (tmdbId, mediaType, canonicalTitle, normalizedTitle, releaseDate, latestReleaseDate, " +
                    "releaseYear, runtime, popularity, voteAverage, voteCount, genreIdsCsv, providerMask, microGenreMask, " +
                    "certification, posterPath, backdropPath, recommendedIdsCsv, overview, castCsv, detailFetchedAtMs, imdbId) " +
                    "VALUES (603, 'MOVIE', 'The Matrix', 'matrix', '1999-03-31', '1999-03-31', 1999, 136, 30.0, 0.0, 9000, " +
                    "'28,878', 0, 0, 'R', '', '', '604', '', '', 0, 'tt0133093')",
            )
            close()
        }
        helper.runMigrationsAndValidate(dbName, 17, true).use { db ->
            db.query("SELECT tagsCsv FROM tmdb_catalog WHERE tmdbId = 603").use {
                assertTrue(it.moveToFirst())
                assertEquals("", it.getString(0))
            }
            db.query("SELECT tagsCsv FROM vod_items").use { assertEquals(0, it.count) }
        }
    }
}
