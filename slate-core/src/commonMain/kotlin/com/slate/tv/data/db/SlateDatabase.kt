package com.slate.tv.data.db

import androidx.room.AutoMigration
import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.slate.tv.platform.currentTimeMillis

@Database(
    entities = [
        PlaylistConfigEntity::class,
        TmdbCatalogEntity::class,
        VodItemEntity::class,
        VodSourceEntity::class,
        LiveCategoryEntity::class,
        VodCategoryEntity::class,
        LiveChannelEntity::class,
        EpgProgrammeEntity::class,
        WatchHistoryEntity::class,
        SavedItemEntity::class,
        UserAffinityEntity::class,
        SearchIndexFts::class,
        ProfileEntity::class,
        ChannelPrefsEntity::class,
        KidsLiveAllowEntity::class,
        SyncStateEntity::class,
        SyncMetaEntity::class,
        SyncAliasEntity::class,
        TitleLinkEntity::class,
        PersonEntity::class,
        TitlePersonEntity::class,
        TitleTrailerEntity::class,
        UpcomingTitleEntity::class,
        NextEpisodeEntity::class,
        TitleVoteEntity::class,
        ReminderEntity::class,
        CustomGroupEntity::class,
        CustomGroupChannelEntity::class,
        DvrRecordingEntity::class,
        DvrScheduleEntity::class,
        DownloadEntity::class,
        TastePicksEntity::class,
    ],
    version = 17,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2, spec = SlateDatabase.Migration1To2::class),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4, spec = SlateDatabase.Migration3To4::class),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 11, to = 12, spec = SlateDatabase.Migration11To12::class),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 14, to = 15),
        AutoMigration(from = 15, to = 16),
        AutoMigration(from = 16, to = 17),
    ],
)
@ConstructedBy(SlateDatabaseConstructor::class)
abstract class SlateDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao
    abstract fun tmdbCatalogDao(): TmdbCatalogDao
    abstract fun vodDao(): VodDao
    abstract fun liveDao(): LiveDao
    abstract fun epgDao(): EpgDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun savedItemDao(): SavedItemDao
    abstract fun userAffinityDao(): UserAffinityDao
    abstract fun searchDao(): SearchDao
    abstract fun profileDao(): ProfileDao
    abstract fun channelPrefsDao(): ChannelPrefsDao
    abstract fun kidsLiveAllowDao(): KidsLiveAllowDao
    abstract fun syncDao(): SyncDao
    abstract fun titleLinkDao(): TitleLinkDao
    abstract fun extrasDao(): ExtrasDao
    abstract fun titleVoteDao(): TitleVoteDao
    abstract fun customGroupDao(): CustomGroupDao
    abstract fun dvrDao(): DvrDao
    abstract fun downloadDao(): DownloadDao
    abstract fun reminderDao(): ReminderDao
    abstract fun tasteDao(): TasteDao

    /**
     * v2 introduces profiles. Existing history/saved/affinity rows default to profile 1,
     * and per-channel favorites/recency move from live_channels into channel_prefs.
     */
    class Migration1To2 : AutoMigrationSpec {
        override fun onPostMigrate(connection: SQLiteConnection) {
            seedDefaultProfile(connection)
            connection.execSQL(
                """
                INSERT OR REPLACE INTO channel_prefs (profileId, channelKey, isFavorite, lastWatchedAtMs, watchCount)
                SELECT 1, channelKey, isFavorite, lastWatchedAtMs, watchCount FROM live_channels
                WHERE isFavorite = 1 OR lastWatchedAtMs > 0
                """.trimIndent(),
            )
        }
    }

    /** v4 gives Kids approvals their own table; until now they were the Kids profile's favorites. */
    class Migration3To4 : AutoMigrationSpec {
        override fun onPostMigrate(connection: SQLiteConnection) {
            connection.execSQL(
                """
                INSERT OR IGNORE INTO kids_live_allow (profileId, kind, targetKey)
                SELECT cp.profileId, 'CHANNEL', cp.channelKey FROM channel_prefs cp
                INNER JOIN profiles p ON p.id = cp.profileId
                WHERE p.isKids = 1 AND cp.isFavorite = 1
                """.trimIndent(),
            )
        }
    }

    /**
     * Until v12 "Remind me" saved the title. What was saved before the library had it becomes a reminder too; it
     * stays saved, as which button was pressed isn't known.
     */
    class Migration11To12 : AutoMigrationSpec {
        override fun onPostMigrate(connection: SQLiteConnection) {
            connection.execSQL(
                """
                INSERT OR IGNORE INTO reminders
                    (profileId, itemKey, mediaType, title, posterUrl, releaseDate, releaseYear, season, remindedAtMs)
                SELECT s.profileId, s.itemKey, s.mediaType, u.title, u.posterUrl, u.releaseDate, u.releaseYear, 0, s.savedAtMs
                FROM saved_items s
                INNER JOIN upcoming_titles u ON u.mediaType || ':tmdb:' || u.tmdbId = s.itemKey
                WHERE s.itemKey NOT IN (SELECT itemKey FROM vod_items)
                """.trimIndent(),
            )
        }
    }

    companion object {
        const val DATABASE_NAME = "slate_tv.db"

        val defaultProfileSql: String
            get() = "INSERT OR IGNORE INTO profiles (id, name, isKids, pinHash, accentHex, createdAtMs) " +
                "VALUES (1, 'Home', 0, '', ${0xFF3B82F6L}, ${currentTimeMillis()})"

        fun seedDefaultProfile(connection: SQLiteConnection) = connection.execSQL(defaultProfileSql)
    }
}

// Room writes the actual object for every target
@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object SlateDatabaseConstructor : RoomDatabaseConstructor<SlateDatabase> {
    override fun initialize(): SlateDatabase
}

/** Runs [block] in one write transaction; DAO calls inside it join. */
expect suspend fun <R> RoomDatabase.writeTransaction(block: suspend () -> R): R
