package com.slate.tv.data.sync

import com.slate.tv.core.JSONObject
import com.slate.tv.data.cloud.CloudCrypto
import com.slate.tv.data.db.SyncMetaEntity
import com.slate.tv.data.db.SyncStateEntity
import com.slate.tv.data.drive.DriveCredentials

/** Starts a group row whose playlist this device doesn't have: it keeps the sync key so nothing is lost. */
const val FOREIGN_KEY = "?"

/** The bookkeeping the engine reads and writes; Room's `SyncDao` on Android. */
interface SyncLedger {
    suspend fun states(): List<SyncStateEntity>
    suspend fun dirty(): List<SyncStateEntity>
    suspend fun pending(): List<SyncStateEntity>
    suspend fun state(collection: String, plainKey: String): SyncStateEntity?
    suspend fun put(state: SyncStateEntity)
    suspend fun remove(collection: String, plainKey: String)
    suspend fun clearStates()
    suspend fun meta(name: String): String?
    suspend fun putMeta(meta: SyncMetaEntity)
    suspend fun clearMeta()
    suspend fun clearAliases()
}

/** The local rows being synced, seen as records. */
interface SyncRecords {
    var playlistsChanged: Boolean

    /** Rows where this device knows more than the record just applied; they are sent back. */
    val keptMine: MutableSet<Pair<String, String>>

    suspend fun snapshot(): List<LocalRecord>

    suspend fun exists(collection: String, localKey: String): Boolean

    /** Writes one record locally. Null when it cannot be placed yet. */
    suspend fun apply(collection: String, plainKey: String, content: JSONObject, deleted: Boolean): String?
}

/** What the engine needs from the rest of the app. */
interface SyncActions {
    suspend fun deletePlaylist(id: Long)
    suspend fun deleteProfile(id: Long)
    /** Settings that make sense on every TV, by protocol setting name. */
    fun settings(): Map<String, String>
    suspend fun applySetting(name: String, value: String)
    /** Connected Google Drive account to sync (refresh token + email), or null when disconnected. */
    fun driveConnection(): DriveCredentials? = null
    /** Applies a synced Google Drive connection (or null for a disconnect tombstone). */
    suspend fun applyDriveConnection(credentials: DriveCredentials?) {}
    /** [playlistsChanged]: a playlist arrived or changed and its catalogue needs fetching. */
    suspend fun onDataChanged(playlistsChanged: Boolean)
}

object Collections {
    const val PLAYLIST = "playlist"
    const val PROFILE = "profile"
    const val SETTING = "setting"
    const val PROGRESS = "progress"
    const val SAVED = "saved"
    const val FAVORITE = "fav_channel"
    const val KIDS = "kids_channel"
    const val GROUP = "channel_group"
    const val VOTE = "vote"
    const val REMINDER = "reminder"
    const val PICKS = "picks"
    const val DRIVE = "drive"

    /** Playlists and profiles first: the other records are keyed by them. */
    val IDENTITIES = setOf(PLAYLIST, PROFILE)
}

/** One local row as a sync record. Times are in this TV's clock. */
data class LocalRecord(
    val collection: String,
    val plainKey: String,
    val localKey: String,
    val content: JSONObject,
    /** When the row itself says it changed, if it does. */
    val changedAt: Long?,
) {
    val hash: String = canonical(content)

    private fun canonical(json: JSONObject): String =
        json.keys().asSequence().toList().sorted().joinToString(",") { "$it=${json.get(it)}" }
            .let { CloudCrypto.hex(CloudCrypto.sha256(it.encodeToByteArray())) }

    companion object {
        /** Content fields that hold a clock time and travel in server time. */
        val TIME_FIELDS = listOf("lastWatched", "savedAt", "hidden", "votedAt", "remindedAt", "builtAt", "resetAt")
    }
}
