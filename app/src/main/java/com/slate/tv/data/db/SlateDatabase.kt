package com.slate.tv.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase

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
    ],
    version = 3,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2, spec = SlateDatabase.Migration1To2::class),
        AutoMigration(from = 2, to = 3),
    ],
)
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

    /**
     * v2 introduces profiles. Existing history/saved/affinity rows default to profile 1,
     * and per-channel favorites/recency move from live_channels into channel_prefs.
     */
    class Migration1To2 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            seedDefaultProfile(db)
            db.execSQL(
                """
                INSERT OR REPLACE INTO channel_prefs (profileId, channelKey, isFavorite, lastWatchedAtMs, watchCount)
                SELECT 1, channelKey, isFavorite, lastWatchedAtMs, watchCount FROM live_channels
                WHERE isFavorite = 1 OR lastWatchedAtMs > 0
                """.trimIndent(),
            )
        }
    }

    companion object {
        private const val DATABASE_NAME = "slate_tv.db"

        internal fun seedDefaultProfile(db: SupportSQLiteDatabase) {
            db.execSQL(
                "INSERT OR IGNORE INTO profiles (id, name, isKids, pinHash, accentHex, createdAtMs) " +
                    "VALUES (1, 'Home', 0, '', ${0xFF3B82F6L}, ${System.currentTimeMillis()})",
            )
        }

        private val seedCallback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) = seedDefaultProfile(db)
        }

        @Volatile
        private var INSTANCE: SlateDatabase? = null

        fun getInstance(context: Context): SlateDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SlateDatabase::class.java,
                    DATABASE_NAME,
                )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .addCallback(seedCallback)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
