package com.slate.tv.data.drive

import com.slate.tv.core.JSONArray
import com.slate.tv.core.JSONObject

/** Metadata of a finished recording stored in Google Drive. */
data class DriveRecordingEntry(
    val fileId: String,
    val title: String,
    val description: String,
    val sizeBytes: Long,
    val channelName: String,
    val startMs: Long,
    val endMs: Long,
    val profileSyncId: String,
) {
    /** A Kids profile sees only its own recordings, as with recordings on the device. */
    fun isVisibleTo(isKids: Boolean, activeProfileSyncId: String): Boolean =
        !isKids || (profileSyncId.isNotBlank() && profileSyncId == activeProfileSyncId)
}

/** The `files.list` request and reply that find SLATE's recordings, shared by Android and Apple. */
object DriveRecordingList {
    const val QUERY = "mimeType = 'video/mp2t' and trashed = false"
    const val FIELDS = "nextPageToken,files(id,name,description,size,appProperties)"

    data class Page(val entries: List<DriveRecordingEntry>, val nextPageToken: String?)

    fun parse(body: String): Page {
        val json = JSONObject(body)
        val files = json.optJSONArray("files") ?: JSONArray()
        val entries = (0 until files.length()).mapNotNull { i ->
            val obj = files.optJSONObject(i) ?: return@mapNotNull null
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val props = obj.optJSONObject("appProperties") ?: JSONObject()
            val startMs = props.optString("start").toLongOrNull() ?: 0L
            DriveRecordingEntry(
                fileId = id,
                title = obj.optString("name").removeSuffix(".ts").ifBlank { "Recording" },
                description = obj.optString("description"),
                sizeBytes = obj.optString("size").toLongOrNull() ?: 0L,
                channelName = props.optString("channel"),
                startMs = startMs,
                endMs = props.optString("end").toLongOrNull() ?: startMs,
                profileSyncId = props.optString("profile"),
            )
        }
        return Page(entries, json.optString("nextPageToken").takeIf { it.isNotBlank() })
    }
}
