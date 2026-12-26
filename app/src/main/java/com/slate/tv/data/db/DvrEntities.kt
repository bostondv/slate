package com.slate.tv.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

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
)

@Dao
interface DvrDao {
    @Query("SELECT * FROM dvr_recordings ORDER BY CASE WHEN status = 'RECORDING' THEN 0 ELSE 1 END, startMs DESC")
    fun observeRecordings(): Flow<List<DvrRecordingEntity>>

    @Query("SELECT * FROM dvr_recordings WHERE id = :id LIMIT 1")
    suspend fun getRecording(id: Long): DvrRecordingEntity?

    @Query("SELECT * FROM dvr_recordings WHERE status = 'RECORDING'")
    suspend fun getActiveRecordings(): List<DvrRecordingEntity>

    @Query("SELECT * FROM dvr_recordings WHERE status = 'COMPLETED' AND watched = 1 ORDER BY startMs ASC LIMIT 1")
    suspend fun getOldestWatchedRecording(): DvrRecordingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecording(entity: DvrRecordingEntity): Long

    @Query("UPDATE dvr_recordings SET bytesWritten = :bytesWritten, durationMs = :durationMs WHERE id = :id")
    suspend fun updateRecordingProgressBytes(id: Long, bytesWritten: Long, durationMs: Long)

    @Query(
        "UPDATE dvr_recordings SET status = :status, actualEndMs = :actualEndMs, bytesWritten = :bytesWritten, " +
            "durationMs = :durationMs, errorMessage = :errorMessage WHERE id = :id",
    )
    suspend fun finishRecording(
        id: Long,
        status: String,
        actualEndMs: Long,
        bytesWritten: Long,
        durationMs: Long,
        errorMessage: String,
    )

    @Query("UPDATE dvr_recordings SET positionMs = :positionMs, durationMs = CASE WHEN :durationMs > 0 THEN :durationMs ELSE durationMs END, watched = :watched WHERE id = :id")
    suspend fun updatePlaybackProgress(id: Long, positionMs: Long, durationMs: Long, watched: Boolean)

    @Query("DELETE FROM dvr_recordings WHERE id = :id")
    suspend fun deleteRecording(id: Long)

    @Query("SELECT * FROM dvr_schedules WHERE enabled = 1 ORDER BY startMs ASC")
    fun observeSchedules(): Flow<List<DvrScheduleEntity>>

    @Query("SELECT * FROM dvr_schedules WHERE enabled = 1 ORDER BY startMs ASC")
    suspend fun getEnabledSchedules(): List<DvrScheduleEntity>

    @Query("SELECT * FROM dvr_schedules WHERE id = :id LIMIT 1")
    suspend fun getSchedule(id: Long): DvrScheduleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSchedule(entity: DvrScheduleEntity): Long

    @Query("UPDATE dvr_schedules SET startMs = :startMs, endMs = :endMs, lastTriggeredMs = :lastTriggeredMs, enabled = :enabled WHERE id = :id")
    suspend fun updateScheduleWindow(id: Long, startMs: Long, endMs: Long, lastTriggeredMs: Long, enabled: Boolean)

    @Query("UPDATE dvr_schedules SET enabled = 0 WHERE id = :id")
    suspend fun disableSchedule(id: Long)

    @Query("DELETE FROM dvr_schedules WHERE id = :id")
    suspend fun deleteSchedule(id: Long)
}
