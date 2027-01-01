package com.slate.tv.data.sync

import com.slate.tv.core.JSONArray
import com.slate.tv.core.JSONObject
import com.slate.tv.data.cloud.CloudCrypto
import com.slate.tv.data.cloud.CloudResponse
import com.slate.tv.data.cloud.CloudTransport
import com.slate.tv.data.db.ChannelPrefsEntity
import com.slate.tv.data.db.CustomGroupChannelEntity
import com.slate.tv.data.db.CustomGroupEntity
import com.slate.tv.data.db.KidsLiveAllowEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.ReminderEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TastePicksEntity
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.VodSourceEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.data.db.openSlateDatabase
import com.slate.tv.data.drive.DriveCredentials
import com.slate.tv.domain.SavedTasteShelf
import com.slate.tv.domain.TasteKind
import com.slate.tv.domain.TastePicks
import com.slate.tv.platform.currentTimeMillis
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

/**
 * Verifies that an Android-style store and an Apple-style store (both using [SyncStore] and [SyncEngine]
 * over real bundled SQLite databases) exchange every synced collection cleanly with E2E encryption.
 */
class SyncStoreCrossPlatformTest {
    private class FakeSyncServer(var now: Long = 1_750_000_000_000L) {
        private var rev = 0L
        private val records = LinkedHashMap<Pair<String, String>, JSONObject>()

        fun transport(): CloudTransport = CloudTransport { method, path, token, body ->
            if (method != "POST" || path != "/v1/sync") {
                return@CloudTransport CloudResponse(404, JSONObject().put("error", "not_found"), now)
            }
            if (token != "valid-token") {
                return@CloudTransport CloudResponse(401, JSONObject().put("error", "unlinked"), now)
            }
            val since = body?.optLong("since", 0L) ?: 0L
            val incoming = body?.optJSONArray("changes") ?: JSONArray()
            for (i in 0 until incoming.length()) {
                val change = incoming.getJSONObject(i)
                val key = change.getString("c") to change.getString("id")
                val existing = records[key]
                val incomingTime = change.getLong("t")
                if (existing == null || incomingTime >= existing.getLong("t")) {
                    rev += 1
                    val stored = JSONObject(change.toString()).put("rev", rev)
                    records[key] = stored
                }
            }
            val out = JSONArray()
            for (entry in records.values) {
                if (entry.getLong("rev") > since) {
                    out.put(JSONObject(entry.toString()))
                }
            }
            CloudResponse(200, JSONObject().put("rev", rev).put("more", false).put("changes", out), now)
        }
    }

    private class Device(val name: String, val path: Path, server: FakeSyncServer) {
        val db: SlateDatabase = openSlateDatabase(path.toString())
        val settings = HashMap<String, String>()
        var drive: DriveCredentials? = null
        var playlistsChangedNotified = false
        val actions = object : SyncActions {
            override suspend fun deletePlaylist(id: Long) = db.playlistDao().deleteById(id)
            override suspend fun deleteProfile(id: Long) {
                db.profileDao().delete(id)
                db.tasteDao().deleteForProfile(id)
            }
            override fun settings() = settings.toMap()
            override suspend fun applySetting(name: String, value: String) {
                settings[name] = value
            }
            override fun driveConnection(): DriveCredentials? = drive
            override suspend fun applyDriveConnection(credentials: DriveCredentials?) {
                drive = credentials
            }
            override suspend fun onDataChanged(playlistsChanged: Boolean) {
                if (playlistsChanged) playlistsChangedNotified = true
            }
        }
        val engine = SyncEngine(db.syncDao(), SyncStore(db, actions) { server.now }, server.transport(), actions) { server.now }

        fun close() {
            db.close()
            listOf("", "-wal", "-shm", ".lck").forEach {
                SystemFileSystem.delete(Path(path.toString() + it), mustExist = false)
            }
        }
    }

    private fun tempDbPath(label: String) =
        Path(SystemTemporaryDirectory, "slate-sync-$label-${currentTimeMillis()}-${Random.nextInt()}.db")

    @Test
    fun androidAndAppleExchangeEveryCollection() = runBlocking {
        val server = FakeSyncServer()
        val keys = CloudCrypto.HouseholdKeys(ByteArray(32) { (it + 1).toByte() })
        val android = Device("android", tempDbPath("android"), server)
        val apple = Device("apple", tempDbPath("apple"), server)
        try {
            val now = server.now
            // Seed Android with a playlist, profile, setting, VOD item, and every synced collection
            val playlistId = android.db.playlistDao().insertOrReplace(
                PlaylistConfigEntity(
                    name = "Home Xtream",
                    protocol = "XTREAM",
                    host = "http://example.invalid:8080",
                    username = "alice",
                    password = "pw",
                    isActive = true,
                    syncId = "pl-shared",
                ),
            )
            val kidsId = android.db.profileDao().upsert(
                ProfileEntity(
                    name = "Kids",
                    isKids = true,
                    accentHex = 0xFF22C55EL,
                    createdAtMs = now - 10_000,
                    syncId = "prof-kids",
                ),
            )
            android.settings["subtitle_lang"] = "en"
            android.drive = DriveCredentials("refresh-token-android", "viewer@example.com")

            // Catalog item on both devices
            val movie = VodItemEntity(
                itemKey = "MOVIE:tmdb:42",
                mediaType = "MOVIE",
                tmdbId = 42,
                title = "Heat",
                normalizedTitle = "heat",
                releaseYear = 1995,
                releaseDate = "1995-12-15",
                latestReleaseDate = "",
                categoryId = "action",
                categoryName = "Action",
                posterUrl = "",
                backdropUrl = "",
                voteAverage = 8.3f,
                voteCount = 7000,
                popularity = 100f,
                runtime = 170,
                genreIdsCsv = "28,80",
                providerMask = 0L,
                microGenreMask = 0L,
                recommendedIdsCsv = "",
                playlistId = playlistId,
                bestSourceId = "$playlistId:MOVIE:999",
                bestQualityLabel = "1080P",
                sourceCount = 1,
                allSourcesAreCam = false,
                qualityScore = 80f,
                addedEpochSec = now / 1000L,
                matchConfidence = 100,
            )
            android.db.vodDao().insertItems(listOf(movie))
            android.db.vodDao().insertSources(
                listOf(
                    VodSourceEntity(
                        sourceId = "$playlistId:MOVIE:999",
                        itemKey = movie.itemKey,
                        playlistId = playlistId,
                        streamId = "999",
                        streamUrl = "http://example.invalid/movie/999.mp4",
                        containerExtension = "mp4",
                        rawTitle = "Heat (1995)",
                        languageTag = "EN",
                        qualityLabel = "1080P",
                        isCam = false,
                        sourceRank = 1,
                    ),
                ),
            )
            android.db.watchHistoryDao().upsert(
                WatchHistoryEntity(
                    profileId = ProfileEntity.DEFAULT_ID,
                    itemKey = movie.itemKey,
                    mediaType = "MOVIE",
                    title = "Heat",
                    posterUrl = "",
                    backdropUrl = "",
                    positionMs = 300_000L,
                    durationMs = 600_000L,
                    progressFraction = 0.5f,
                    completed = false,
                    lastWatchedAtMs = now - 2_000,
                ),
            )
            android.db.savedItemDao().insert(
                SavedItemEntity(ProfileEntity.DEFAULT_ID, movie.itemKey, "MOVIE", now - 1_500),
            )
            android.db.titleVoteDao().upsert(
                TitleVoteEntity(ProfileEntity.DEFAULT_ID, movie.itemKey, "MOVIE", 1, now - 1_200),
            )
            android.db.reminderDao().upsert(
                ReminderEntity(
                    ProfileEntity.DEFAULT_ID, movie.itemKey, "MOVIE", "Heat", "", "1995-12-15", 1995, 0, now - 1_100, 0,
                ),
            )
            android.db.channelPrefsDao().upsert(
                ChannelPrefsEntity(ProfileEntity.DEFAULT_ID, "$playlistId:live:101", isFavorite = true, favoriteOrder = 2),
            )
            android.db.kidsLiveAllowDao().insert(
                KidsLiveAllowEntity(kidsId, KidsLiveAllowEntity.CHANNEL, "$playlistId:live:202"),
            )
            val groupId = android.db.customGroupDao().insert(
                CustomGroupEntity(
                    profileId = ProfileEntity.DEFAULT_ID,
                    name = "News",
                    sortOrder = 1,
                    createdAtMs = now - 5_000,
                    syncId = "grp-news",
                ),
            )
            android.db.customGroupDao().insertChannels(
                listOf(CustomGroupChannelEntity(groupId, "$playlistId:live:101", 0)),
            )
            val picks = TastePicks(
                builtAtMs = now - 500,
                shelves = listOf(
                    SavedTasteShelf(TasteKind.PICKS, 0, "Picks for You", listOf(42, 43, 44, 45)),
                ),
            )
            android.db.tasteDao().upsert(
                listOf(TastePicksEntity(ProfileEntity.DEFAULT_ID, "MOVIE", 0L, picks.encode())),
            )

            // Android pushes everything
            assertEquals(SyncOutcome.Done, android.engine.sync("valid-token", keys))

            // Apple starts with the same catalog item under the same TMDB key, plus its own duplicate playlist
            val applePlaylistId = apple.db.playlistDao().insertOrReplace(
                PlaylistConfigEntity(
                    name = "Home Xtream Duplicate",
                    protocol = "XTREAM",
                    host = "http://example.invalid:8080",
                    username = "alice",
                    password = "pw",
                    isActive = true,
                    syncId = "pl-apple-dup",
                ),
            )
            apple.db.vodDao().insertItems(listOf(movie.copy(playlistId = applePlaylistId)))

            // Apple syncs and must merge the duplicate playlist without losing data
            assertEquals(SyncOutcome.Done, apple.engine.sync("valid-token", keys))

            assertEquals(1, apple.db.playlistDao().getAll().size, "duplicate playlist should merge")
            assertEquals(2, apple.db.profileDao().getAll().size, "default + Kids profile")
            assertEquals("en", apple.settings["subtitle_lang"])
            assertEquals(DriveCredentials("refresh-token-android", "viewer@example.com"), apple.drive)

            val appleHistory = apple.db.watchHistoryDao().getForItem(ProfileEntity.DEFAULT_ID, movie.itemKey)
            assertNotNull(appleHistory)
            assertEquals(300_000L, appleHistory.positionMs)

            assertTrue(apple.db.savedItemDao().isSaved(ProfileEntity.DEFAULT_ID, movie.itemKey))
            assertEquals(1, apple.db.titleVoteDao().get(ProfileEntity.DEFAULT_ID, movie.itemKey))
            assertNotNull(apple.db.reminderDao().get(ProfileEntity.DEFAULT_ID, movie.itemKey))

            val appleFav = apple.db.channelPrefsDao().get(ProfileEntity.DEFAULT_ID, "$applePlaylistId:live:101")
            assertNotNull(appleFav)
            assertTrue(appleFav.isFavorite)
            assertEquals(2, appleFav.favoriteOrder)

            val appleKidsProfile = apple.db.profileDao().getAll().first { it.isKids }
            val appleKidsAllow = apple.db.kidsLiveAllowDao().getForProfile(appleKidsProfile.id)
            assertEquals(1, appleKidsAllow.size)
            assertEquals("$applePlaylistId:live:202", appleKidsAllow.first().targetKey)

            val appleGroups = apple.db.customGroupDao().getAll(ProfileEntity.DEFAULT_ID)
            assertEquals(1, appleGroups.size)
            assertEquals("News", appleGroups.first().name)
            assertEquals(
                listOf("$applePlaylistId:live:101"),
                apple.db.customGroupDao().getChannels(appleGroups.first().id).map { it.channelKey },
            )

            val applePicksRow = apple.db.tasteDao().get(ProfileEntity.DEFAULT_ID, "MOVIE")
            assertNotNull(applePicksRow)
            val decodedPicks = TastePicks.decode(applePicksRow.record)
            assertNotNull(decodedPicks)
            assertEquals(listOf(42, 43, 44, 45), decodedPicks.shelves.first().ids)

            // Now Apple resets recommendations with a newer timestamp; Android must adopt the reset
            server.now += 60_000
            apple.db.tasteDao().upsert(
                listOf(TastePicksEntity(ProfileEntity.DEFAULT_ID, "MOVIE", server.now, "")),
            )
            assertEquals(SyncOutcome.Done, apple.engine.sync("valid-token", keys))
            assertEquals(SyncOutcome.Done, android.engine.sync("valid-token", keys))

            val androidAfterReset = android.db.tasteDao().get(ProfileEntity.DEFAULT_ID, "MOVIE")
            assertNotNull(androidAfterReset)
            assertEquals(server.now, androidAfterReset.resetAtMs)
            assertEquals("", androidAfterReset.record)

            // Android disconnects Drive; Apple must receive the tombstone and clear its credentials
            server.now += 60_000
            android.drive = null
            assertEquals(SyncOutcome.Done, android.engine.sync("valid-token", keys))
            assertEquals(SyncOutcome.Done, apple.engine.sync("valid-token", keys))
            assertEquals(null, apple.drive)
        } finally {
            android.close()
            apple.close()
        }
    }
}
