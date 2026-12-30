package com.slate.tv.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * A film or episode saved for offline play. No foreign keys: a download outlives a title the provider
 * removes or changes. [state] is a DownloadState name, [pauseReason] a DownloadPause name or "".
 */
@Entity(tableName = "downloads", indices = [Index(value = ["itemKey", "episodeId", "ownerProfileId"], unique = true)])
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemKey: String,
    /** "" for a film. */
    val episodeId: String = "",
    val mediaType: String,
    val playlistId: Long,
    val streamId: String,
    /** As the catalogue holds it; turned into a playable address just before each transfer. */
    val streamUrl: String,
    val title: String,
    val subtitle: String = "",
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    val posterUrl: String = "",
    val backdropUrl: String = "",
    /** Local copies, "" until saved. */
    val posterPath: String = "",
    val backdropPath: String = "",
    /** JSON array of saved subtitle files. */
    val subtitlesJson: String = "",
    val storageId: String,
    val fileName: String,
    val bytesDownloaded: Long = 0,
    /** 0 while unknown. */
    val totalBytes: Long = 0,
    /** The server's ETag or Last-Modified, so a resume never joins two different files. */
    val validator: String = "",
    val state: String,
    val pauseReason: String = "",
    val errorMessage: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val createdAtMs: Long,
    /** The profile that asked for it; null for one saved before that was recorded. */
    val ownerProfileId: Long? = null,
)

/**
 * The copies a profile's watching counts for: a Kids profile's own, and for any other profile every copy that
 * isn't a Kids profile's.
 */
private const val WATCHED_COPIES = "itemKey = :itemKey AND episodeId = :episodeId AND " +
    "CASE WHEN :profileId IN (SELECT id FROM profiles WHERE isKids = 1) THEN ownerProfileId IS :profileId " +
    "ELSE IFNULL(ownerProfileId, 0) NOT IN (SELECT id FROM profiles WHERE isKids = 1) END"

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAtMs, id")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads ORDER BY createdAtMs, id")
    suspend fun getAll(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun get(id: Long): DownloadEntity?

    /** Any profile's copy. */
    @Query("SELECT * FROM downloads WHERE itemKey = :itemKey AND episodeId = :episodeId ORDER BY createdAtMs, id LIMIT 1")
    suspend fun find(itemKey: String, episodeId: String): DownloadEntity?

    @Query(
        "SELECT * FROM downloads WHERE itemKey = :itemKey AND episodeId = :episodeId AND ownerProfileId = :profileId",
    )
    suspend fun findOwn(itemKey: String, episodeId: String, profileId: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE $WATCHED_COPIES")
    suspend fun watchedCopies(itemKey: String, episodeId: String, profileId: Long): List<DownloadEntity>

    @Insert
    suspend fun insert(download: DownloadEntity): Long

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE downloads SET state = :state, pauseReason = :pauseReason, errorMessage = :errorMessage WHERE id = :id")
    suspend fun setState(id: Long, state: String, pauseReason: String = "", errorMessage: String = "")

    @Query("UPDATE downloads SET bytesDownloaded = :bytes, totalBytes = :total, validator = :validator WHERE id = :id")
    suspend fun setProgress(id: Long, bytes: Long, total: Long, validator: String)

    @Query(
        "UPDATE downloads SET posterPath = :posterPath, backdropPath = :backdropPath, subtitlesJson = :subtitlesJson " +
            "WHERE id = :id",
    )
    suspend fun setExtras(id: Long, posterPath: String, backdropPath: String, subtitlesJson: String)

    @Query("UPDATE downloads SET positionMs = :positionMs, durationMs = :durationMs WHERE $WATCHED_COPIES")
    suspend fun setPosition(itemKey: String, episodeId: String, profileId: Long, positionMs: Long, durationMs: Long)

    @Query("UPDATE OR IGNORE downloads SET itemKey = :newKey WHERE itemKey = :oldKey")
    suspend fun moveItem(oldKey: String, newKey: String)
}
