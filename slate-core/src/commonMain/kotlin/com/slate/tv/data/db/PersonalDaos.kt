package com.slate.tv.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface TitleVoteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(vote: TitleVoteEntity)

    @Query("DELETE FROM title_votes WHERE profileId = :profileId AND itemKey = :itemKey")
    suspend fun delete(profileId: Long, itemKey: String)

    @Query("SELECT * FROM title_votes WHERE profileId = :profileId")
    suspend fun getAll(profileId: Long): List<TitleVoteEntity>

    @Query("SELECT vote FROM title_votes WHERE profileId = :profileId AND itemKey = :itemKey")
    suspend fun get(profileId: Long, itemKey: String): Int?

    @Query("SELECT * FROM title_votes")
    suspend fun getAllEntries(): List<TitleVoteEntity>

    @Query("DELETE FROM title_votes WHERE profileId = :profileId")
    suspend fun deleteForProfile(profileId: Long)
}

@Dao
interface ReminderDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(reminder: ReminderEntity)

    @Query("DELETE FROM reminders WHERE profileId = :profileId AND itemKey = :itemKey")
    suspend fun delete(profileId: Long, itemKey: String)

    /** Watched or started: any reminder for a new title, a season's or episode's once that far is reached. */
    @Query(
        "DELETE FROM reminders WHERE profileId = :profileId AND itemKey = :itemKey AND " +
            "(season < :watchedSeason OR (season = :watchedSeason AND episode <= :watchedEpisode))",
    )
    suspend fun consume(profileId: Long, itemKey: String, watchedSeason: Int, watchedEpisode: Int)

    @Query("SELECT * FROM reminders WHERE profileId = :profileId AND itemKey = :itemKey")
    suspend fun get(profileId: Long, itemKey: String): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE profileId = :profileId ORDER BY remindedAtMs DESC")
    suspend fun getAll(profileId: Long): List<ReminderEntity>

    @Query("SELECT * FROM reminders")
    suspend fun getAllEntries(): List<ReminderEntity>

    @Query("DELETE FROM reminders WHERE profileId = :profileId")
    suspend fun deleteForProfile(profileId: Long)
}

@Dao
interface CustomGroupDao {
    @Insert suspend fun insert(group: CustomGroupEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertChannels(rows: List<CustomGroupChannelEntity>)

    @Query("SELECT * FROM custom_groups WHERE profileId = :profileId ORDER BY sortOrder, id")
    suspend fun getAll(profileId: Long): List<CustomGroupEntity>

    @Query("SELECT * FROM custom_group_channels WHERE groupId = :groupId ORDER BY position")
    suspend fun getChannels(groupId: Long): List<CustomGroupChannelEntity>

    @Query("SELECT * FROM custom_groups WHERE id = :id")
    suspend fun get(id: Long): CustomGroupEntity?

    @Query("SELECT * FROM custom_groups")
    suspend fun getAllEntries(): List<CustomGroupEntity>

    @Query("SELECT * FROM custom_group_channels ORDER BY groupId, position")
    suspend fun getAllChannelEntries(): List<CustomGroupChannelEntity>

    @Update suspend fun update(group: CustomGroupEntity)

    @Query("DELETE FROM custom_groups WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM custom_group_channels WHERE groupId = :groupId")
    suspend fun deleteChannels(groupId: Long)

    @Query("DELETE FROM custom_group_channels WHERE groupId = :groupId AND channelKey = :channelKey")
    suspend fun deleteChannel(groupId: Long, channelKey: String)

    @Query("DELETE FROM custom_group_channels WHERE groupId IN (SELECT id FROM custom_groups WHERE profileId = :profileId)")
    suspend fun deleteChannelsForProfile(profileId: Long)

    @Query("DELETE FROM custom_groups WHERE profileId = :profileId")
    suspend fun deleteGroupsForProfile(profileId: Long)

    @Query("DELETE FROM custom_group_channels WHERE channelKey LIKE :playlistId || ':live:%'")
    suspend fun deleteChannelsForPlaylist(playlistId: Long)

    /** A stream the provider renumbered keeps its place. */
    @Query("UPDATE OR IGNORE custom_group_channels SET channelKey = :new WHERE channelKey = :old")
    suspend fun moveChannel(old: String, new: String)

    @Query("DELETE FROM custom_group_channels WHERE channelKey = :old")
    suspend fun dropChannel(old: String)
}

/** One person's title, with the name: the input of a taste profile. */
data class TasteCreditRow(val mediaType: String, val tmdbId: Int, val personId: Int, val name: String, val role: String)

@Dao
interface TasteDao {
    @Query("SELECT * FROM taste_picks WHERE profileId = :profileId")
    suspend fun getAll(profileId: Long): List<TastePicksEntity>

    @Query("SELECT * FROM taste_picks WHERE profileId = :profileId AND mediaType = :mediaType")
    suspend fun get(profileId: Long, mediaType: String): TastePicksEntity?

    @Query("SELECT * FROM taste_picks")
    suspend fun getAllEntries(): List<TastePicksEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rows: List<TastePicksEntity>)

    @Query("DELETE FROM taste_picks WHERE profileId = :profileId AND mediaType = :mediaType")
    suspend fun delete(profileId: Long, mediaType: String)

    @Query("DELETE FROM taste_picks WHERE profileId = :profileId")
    suspend fun deleteForProfile(profileId: Long)

    /** Everything made by, or with, the people of [tmdbIds]. */
    @Query(
        """
        SELECT t.mediaType, t.tmdbId, t.personId, p.name, t.role FROM title_people t
        INNER JOIN people p ON p.personId = t.personId
        WHERE t.mediaType = :mediaType AND t.personId IN
            (SELECT personId FROM title_people WHERE mediaType = :mediaType AND tmdbId IN (:tmdbIds))
        """,
    )
    suspend fun creditsAround(mediaType: String, tmdbIds: List<Int>): List<TasteCreditRow>
}
