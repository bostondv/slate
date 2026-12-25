package com.slate.tv.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update

/** A profile's thumbs up (1) or down (-1) on a title. No row means no opinion. */
@Entity(tableName = "title_votes", primaryKeys = ["profileId", "itemKey"])
data class TitleVoteEntity(
    val profileId: Long,
    val itemKey: String,
    val mediaType: String,
    val vote: Int,
    val votedAtMs: Long,
)

/** A channel group a profile made for itself, beside the playlist's own groups. */
@Entity(tableName = "custom_groups", indices = [Index(value = ["profileId"])])
data class CustomGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val name: String,
    val sortOrder: Int,
    val createdAtMs: Long,
    /** Identity of this group on every TV of a household. */
    @ColumnInfo(defaultValue = "''") val syncId: String = "",
)

@Entity(tableName = "custom_group_channels", primaryKeys = ["groupId", "channelKey"])
data class CustomGroupChannelEntity(
    val groupId: Long,
    val channelKey: String,
    val position: Int,
)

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
