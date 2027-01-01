package com.slate.tv.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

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

/**
 * A profile's built taste shelves for one media type (see `TastePicks`), and when it last reset its
 * recommendations: history, saves and votes from before then no longer count. "" for not built.
 */
@Entity(tableName = "taste_picks", primaryKeys = ["profileId", "mediaType"])
data class TastePicksEntity(
    val profileId: Long,
    val mediaType: String, // "MOVIE" or "SERIES"
    val resetAtMs: Long,
    val record: String,
)
