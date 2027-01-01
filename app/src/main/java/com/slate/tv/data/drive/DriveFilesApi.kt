package com.slate.tv.data.drive

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** What Drive answered to a piece of a resumable upload, or to asking how far it got. */
sealed interface DriveUploadReply {
    /** Drive holds the first [acked] bytes and wants more. */
    data class Incomplete(val acked: Long) : DriveUploadReply
    data class Done(val fileId: String) : DriveUploadReply
    /** The upload session is gone (they last a week). */
    data object Expired : DriveUploadReply
}

class DriveFullException : IOException("Google Drive is full.")
class DriveUnauthorizedException : IOException("Google Drive sign-in expired.")
class DriveHttpException(val code: Int) : IOException("Google Drive answered HTTP $code.")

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
)

/**
 * The Drive v3 calls recording needs. Blocking: call on an IO thread. Failures throw [IOException];
 * session addresses and tokens are never put in messages.
 */
class DriveFilesApi(baseClient: OkHttpClient, apiBaseUrl: String) {
    private val base = apiBaseUrl.trimEnd('/')

    // A 308 is the upload protocol's "carry on", not a redirect
    private val client = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** The folder called [name] that SLATE made, making it if there is none. */
    fun folder(token: String, name: String): String {
        val query = "name = '$name' and mimeType = '$FOLDER_MIME' and trashed = false"
        val url = "$base/drive/v3/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("fields", "files(id)")
            .build()
        call(token, Request.Builder().url(url)).use { response ->
            val files = JSONObject(response.checked().body!!.string()).optJSONArray("files") ?: JSONArray()
            if (files.length() > 0) return files.getJSONObject(0).getString("id")
        }
        val body = JSONObject().put("name", name).put("mimeType", FOLDER_MIME)
        call(token, Request.Builder().url("$base/drive/v3/files?fields=id").post(body.json())).use {
            return JSONObject(it.checked().body!!.string()).getString("id")
        }
    }

    /** Opens a resumable upload of a file whose size isn't known yet, returning its session address. */
    fun startUpload(token: String, metadata: JSONObject): String {
        val request = Request.Builder()
            .url("$base/upload/drive/v3/files?uploadType=resumable")
            .header("X-Upload-Content-Type", MIME)
            .post(metadata.put("mimeType", MIME).json())
        call(token, request).use {
            return it.checked().header("Location") ?: throw DriveHttpException(it.code)
        }
    }

    /**
     * Sends [length] bytes starting at [offset]. [total] is null while more is still being recorded, and a
     * zero [length] with a total only declares the end.
     */
    fun putChunk(
        token: String,
        session: String,
        offset: Long,
        length: Long,
        total: Long?,
        write: (BufferedSink) -> Unit,
    ): DriveUploadReply {
        val size = total?.toString() ?: "*"
        val range = if (length > 0L) "bytes $offset-${offset + length - 1}/$size" else "bytes */$size"
        val body = object : RequestBody() {
            override fun contentType() = MIME.toMediaType()
            override fun contentLength() = length
            override fun writeTo(sink: BufferedSink) {
                if (length > 0L) write(sink)
            }
        }
        return call(token, Request.Builder().url(session).header("Content-Range", range).put(body)).use(::reply)
    }

    /** How far [session] got. */
    fun query(token: String, session: String, total: Long?): DriveUploadReply =
        putChunk(token, session, 0L, 0L, total) {}

    fun setEnd(token: String, fileId: String, endMs: Long) {
        val body = JSONObject().put("appProperties", JSONObject().put("end", endMs.toString()))
        call(token, Request.Builder().url("$base/drive/v3/files/$fileId").patch(body.json())).use { it.checked() }
    }

    /** Lists finished SLATE recordings stored in Drive (paginated, non-trashed). */
    fun listRecordings(token: String): List<DriveRecordingEntry> {
        val results = ArrayList<DriveRecordingEntry>()
        var pageToken: String? = null
        do {
            val builder = "$base/drive/v3/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", "mimeType = '$MIME' and trashed = false")
                .addQueryParameter("fields", "nextPageToken,files(id,name,description,size,appProperties)")
                .addQueryParameter("pageSize", "100")
            if (!pageToken.isNullOrBlank()) {
                builder.addQueryParameter("pageToken", pageToken)
            }
            call(token, Request.Builder().url(builder.build())).use { response ->
                val json = JSONObject(response.checked().body!!.string())
                val files = json.optJSONArray("files") ?: JSONArray()
                for (i in 0 until files.length()) {
                    val obj = files.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val props = obj.optJSONObject("appProperties") ?: JSONObject()
                    val name = obj.optString("name").removeSuffix(".ts").ifBlank { "Recording" }
                    val startMs = props.optString("start").toLongOrNull() ?: 0L
                    val endMs = props.optString("end").toLongOrNull() ?: startMs
                    results += DriveRecordingEntry(
                        fileId = id,
                        title = name,
                        description = obj.optString("description"),
                        sizeBytes = obj.optString("size").toLongOrNull() ?: 0L,
                        channelName = props.optString("channel"),
                        startMs = startMs,
                        endMs = endMs,
                        profileSyncId = props.optString("profile"),
                    )
                }
                pageToken = json.optString("nextPageToken").takeIf { it.isNotBlank() }
            }
        } while (pageToken != null)
        return results
    }

    /** Deletes for good, freeing the space. A file already gone counts as deleted. */
    fun delete(token: String, fileId: String) {
        call(token, Request.Builder().url("$base/drive/v3/files/$fileId").delete()).use {
            if (it.code != 404) it.checked()
        }
    }

    /** Streaming URL for Media3 playback (`files/{id}?alt=media`). */
    fun mediaUrl(fileId: String): String = "$base/drive/v3/files/$fileId?alt=media"

    private fun reply(response: Response): DriveUploadReply = when (response.code) {
        308 -> DriveUploadReply.Incomplete(
            response.header("Range")?.substringAfter('-')?.toLongOrNull()?.plus(1) ?: 0L,
        )
        404, 410 -> DriveUploadReply.Expired
        else -> DriveUploadReply.Done(JSONObject(response.checked().body!!.string()).getString("id"))
    }

    private fun call(token: String, request: Request.Builder): Response =
        client.newCall(request.header("Authorization", "Bearer $token").build()).execute()

    private fun Response.checked(): Response {
        if (isSuccessful) return this
        if (code == 401) throw DriveUnauthorizedException()
        if (code == 403 && body?.string().orEmpty().contains("storageQuotaExceeded")) throw DriveFullException()
        throw DriveHttpException(code)
    }

    private fun JSONObject.json() = toString().toRequestBody("application/json; charset=utf-8".toMediaType())

    private companion object {
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
        const val MIME = "video/mp2t"
    }
}
