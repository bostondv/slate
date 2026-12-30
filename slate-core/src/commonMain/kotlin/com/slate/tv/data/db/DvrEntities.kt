package com.slate.tv.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "dvr_recordings",
    indices = [
        Index(value = ["status"]),
        Index(value = ["startMs"]),
        Index(value = ["channelKey"]),
    ],
)
data class DvrRecordingEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val scheduleId: Long? = null,
    val channelKey: String,
    val channelName: String,
    val channelLogoUrl: String = "",
    val title: String,
    val description: String = "",
    val startMs: Long,
    val endMs: Long,
    val actualStartMs: Long = 0L,
    val actualEndMs: Long = 0L,
    val filePath: String,
    val storageId: String,
    val storageKind: String,
    val bytesWritten: Long = 0L,
    val status: String,
    val errorMessage: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watched: Boolean = false,
    /** The profile that started it, or set the schedule it came from; null before that was recorded. */
    val ownerProfileId: Long? = null,
)

@Entity(
    tableName = "dvr_schedules",
    indices = [
        Index(value = ["enabled", "startMs"]),
        Index(value = ["channelKey"]),
    ],
)
data class DvrScheduleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val channelKey: String,
    val channelName: String,
    val channelLogoUrl: String = "",
    val streamUrl: String,
    val epgChannelId: String = "",
    val title: String,
    val description: String = "",
    val startMs: Long,
    val endMs: Long,
    val startPaddingMin: Int = 1,
    val endPaddingMin: Int = 5,
    val repeatRule: String = "ONCE",
    val enabled: Boolean = true,
    val lastTriggeredMs: Long = 0L,
    val createdAtMs: Long = 0L,
    val ownerProfileId: Long? = null,
)
