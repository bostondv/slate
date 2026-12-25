package com.slate.tv.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.domain.ProfileModel

/** A real repository over an in-memory database with one playlist, one adult profile and one kid. */
class KidsLiveFixture {
    val context: Context = ApplicationProvider.getApplicationContext()
    val database = Room.inMemoryDatabaseBuilder(context, SlateDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val repository = SlateRepository(context, database)

    var playlistId = 0L
        private set
    lateinit var kid: ProfileModel
        private set

    private val categories = mutableListOf<Pair<String, String>>()
    private val channels = mutableListOf<Triple<String, String, String>>()

    suspend fun setUp(adultPin: String? = null) {
        database.profileDao().upsert(
            ProfileEntity(
                id = ProfileEntity.DEFAULT_ID,
                name = "Home",
                isKids = false,
                pinHash = "",
                accentHex = 0xFF3B82F6L,
                createdAtMs = 1L,
            ),
        )
        if (adultPin != null) repository.setProfilePin(ProfileEntity.DEFAULT_ID, adultPin)
        playlistId = database.playlistDao().insertOrReplace(
            PlaylistConfigEntity(
                name = "Test",
                protocol = "XTREAM",
                host = "http://127.0.0.1:1",
                username = "u",
                password = "p",
                lastSyncEpochMs = System.currentTimeMillis(),
            ),
        )
        categories += listOf("news" to "News", "kids" to "Cartoons", "xxx" to "XXX Adult")
        channels += listOf(
            Triple("1", "Alpha News", "news"),
            Triple("2", "Bravo News", "news"),
            Triple("3", "Charlie Toons", "kids"),
            Triple("4", "Delta Toons", "kids"),
            Triple("5", "Echo Adult", "xxx"),
        )
        sync()
        kid = requireNotNull(repository.createProfile("Kid", true, null, 0xFF22C55EL))
    }

    fun key(streamId: String) = "$playlistId:live:$streamId"

    /** Replaces the playlist's live data the way a sync does. */
    suspend fun sync(vararg added: Triple<String, String, String>) {
        channels += added
        val names = categories.toMap()
        database.liveDao().replaceLiveData(
            playlistId,
            categories.mapIndexed { index, (id, name) -> LiveCategoryEntity(playlistId, id, name, index) },
            channels.mapIndexed { index, (streamId, name, categoryId) ->
                LiveChannelEntity(
                    channelKey = key(streamId),
                    playlistId = playlistId,
                    streamId = streamId,
                    channelNum = index + 1,
                    name = name,
                    categoryId = categoryId,
                    categoryName = names.getValue(categoryId),
                    logoUrl = "",
                    epgChannelId = "epg$streamId",
                    streamUrl = "http://127.0.0.1:1/live/$streamId.ts",
                    tvArchive = true,
                    tvArchiveDays = 3,
                )
            },
        )
        val now = System.currentTimeMillis()
        database.epgDao().insertBatch(
            added.ifEmpty { channels.toTypedArray() }.map { (streamId, name, _) ->
                EpgProgrammeEntity(
                    epgChannelId = "epg$streamId",
                    title = "$name Show",
                    description = "",
                    startEpochMs = now - 600_000,
                    endEpochMs = now + 600_000,
                )
            },
        )
    }

    /** The provider stops listing a channel. */
    suspend fun drop(streamId: String) {
        channels.removeAll { it.first == streamId }
        sync()
    }

    fun close() = database.close()
}
