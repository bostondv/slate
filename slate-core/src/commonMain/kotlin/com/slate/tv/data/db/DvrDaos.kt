package com.slate.tv.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DvrDao {
    @Query("SELECT * FROM dvr_recordings ORDER BY CASE WHEN status = 'RECORDING' THEN 0 ELSE 1 END, startMs DESC")
    fun observeRecordings(): Flow<List<DvrRecordingEntity>>

    @Query("SELECT * FROM dvr_recordings WHERE id = :id LIMIT 1")
    suspend fun getRecording(id: Long): DvrRecordingEntity?

    @Query("SELECT * FROM dvr_recordings WHERE status = 'RECORDING'")
    suspend fun getActiveRecordings(): List<DvrRecordingEntity>

    /** Oldest watched, on Drive (already uploaded) or on local storage: deleting one frees only its own. */
    @Query(
        "SELECT * FROM dvr_recordings WHERE status = 'COMPLETED' AND watched = 1 " +
            "AND CASE WHEN :onDrive THEN filePath LIKE 'drive:%' ELSE storageKind != 'GOOGLE_DRIVE' END " +
            "ORDER BY startMs ASC LIMIT 1",
    )
    suspend fun getOldestWatchedRecording(onDrive: Boolean): DvrRecordingEntity?

    @Query("UPDATE dvr_recordings SET filePath = :filePath WHERE id = :id")
    suspend fun setRecordingFile(id: Long, filePath: String)

    @Query("UPDATE dvr_recordings SET errorMessage = :errorMessage WHERE id = :id")
    suspend fun setRecordingError(id: Long, errorMessage: String)

    @Query("UPDATE dvr_recordings SET status = :status, errorMessage = :errorMessage, filePath = '', bytesWritten = 0 WHERE id = :id")
    suspend fun failUpload(id: Long, status: String, errorMessage: String)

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
