package com.slate.tv.data.drive

import android.content.SharedPreferences
import android.util.Log
import com.slate.tv.data.db.DvrDao
import com.slate.tv.data.db.DvrRecordingEntity
import com.slate.tv.data.dvr.RecordingSink
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.DvrUpload
import com.slate.tv.domain.DvrUploadPhase
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject

/** What playback is doing, so uploading can stay out of its way. */
enum class UploadPlayback { IDLE, PLAYING, BUFFERING }

/**
 * Recordings on their way to Google Drive. Each has a folder under [root] holding its spooled bytes and a
 * `state.json`, so an upload carries on from Drive's last acknowledged byte after a restart. The recording
 * row points at that folder until the upload finishes, then at `drive:<file id>`.
 */
class DriveUploads(
    private val root: File,
    private val drive: GoogleDriveRepository,
    httpClient: OkHttpClient,
    private val dao: () -> DvrDao,
    private val prefs: SharedPreferences,
    private val profileSyncId: suspend (Long) -> String,
    private val freeBytes: () -> Long,
    /** Starts, or keeps, the background work that calls [runPending]. */
    private val requestRun: () -> Unit,
    private val playback: () -> UploadPlayback = { UploadPlayback.IDLE },
    private val clock: () -> Long = System::currentTimeMillis,
    private val chunkBytes: Long = CHUNK_BYTES,
    private val pollMs: Long = 1_000L,
    private val firstBackoffMs: Long = 2_000L,
) {
    /** Makes room on Drive by removing the oldest watched recording there; false when there is none to remove. */
    var makeRoom: suspend () -> Boolean = { false }

    private val api = DriveFilesApi(httpClient, drive.config.apiBaseUrl)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val capturing: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val running = Mutex()

    private val _states = MutableStateFlow<Map<Long, DvrUpload>>(emptyMap())
    /** By recording id, for those not yet in Drive. */
    val states: StateFlow<Map<Long, DvrUpload>> = _states.asStateFlow()

    val connection: StateFlow<DriveConnectionState> get() = drive.connection

    private val folderLock = Mutex()

    init {
        // What a recording deleted mid-capture left behind
        root.listFiles().orEmpty().filterNot { File(it, STATE).exists() }.forEach { it.deleteRecursively() }
        spools().forEach(::publish)
    }

    fun spool(path: String) = DriveSpool(File(path), chunkBytes)

    /** The write end for a new recording, and the folder that now stands for it. */
    fun openSink(fileName: String): Pair<RecordingSink, String> {
        // Two shows of one name starting together must not share a folder
        val name = fileName.removeSuffix(".ts")
        var dir = File(root, name)
        var copy = 1
        while (dir.exists()) dir = File(root, "$name-${++copy}")
        dir.mkdirs()
        capturing += dir.absolutePath
        val spool = spool(dir.absolutePath)
        val sink = spool.sink(
            free = freeBytes,
            beforeSpaceCheck = { trim(dir) },
            onClose = {
                edit(dir) { it.put("total", spool.end()).put("end", clock()) }
                capturing -= dir.absolutePath
            },
        )
        return sink to dir.absolutePath
    }

    /** Ties the spool at [path] to its recording, and starts uploading it. */
    suspend fun register(path: String, entity: DvrRecordingEntity) {
        val dir = File(path)
        val state = JSONObject()
            .put("id", entity.id)
            .put("title", entity.title)
            .put("description", entity.description)
            .put("channel", entity.channelName)
            .put("start", entity.actualStartMs)
            .put("end", entity.endMs)
            .put("profile", entity.ownerProfileId?.let { profileSyncId(it) }.orEmpty())
            .put("email", drive.storedCredentials()?.email.orEmpty())
        write(dir, state)
        publish(dir)
        requestRun()
    }

    /** The capture is over and its sink closed: what is on disk is all there is. */
    fun captureEnded(recordingId: Long) {
        val dir = dirOf(recordingId) ?: return
        publish(dir)
        requestRun()
    }

    /** Tries again what stopped for a full Drive, a lost sign-in or an error. */
    fun retry(recordingId: Long) {
        val dir = dirOf(recordingId) ?: return
        clearProblem(dir)
        requestRun()
    }

    /** A new sign-in can carry on whatever was waiting for one. */
    fun onConnected() {
        spools().filter { load(it)?.optString("problem") == DvrUploadPhase.RECONNECT.name }.forEach(::clearProblem)
        if (spools().isNotEmpty()) requestRun()
    }

    /** Removes a recording from this TV and from Drive. False when Drive couldn't be reached to delete it. */
    suspend fun delete(recordingId: Long, filePath: String): Boolean {
        val dir = dirOf(recordingId) ?: filePath.takeIf { it.startsWith(root.absolutePath) }?.let(::File)
        if (dir != null) {
            jobs.remove(dir.absolutePath)?.cancelAndJoin()
        }
        val fileId = filePath.removePrefix(FILE_PREFIX).takeIf { filePath.startsWith(FILE_PREFIX) }
            ?: dir?.let(::load)?.optString("fileId")?.takeIf { it.isNotBlank() }
        if (fileId != null) {
            try {
                authorized { api.delete(it, fileId) }
            } catch (e: IOException) {
                return false
            }
        }
        dir?.let { remove(it, recordingId) }
        return true
    }

    /** Uploads everything that can be, returning once nothing is left that could move without the viewer. */
    suspend fun runPending(): Unit = withContext(Dispatchers.IO) {
        if (!running.tryLock()) return@withContext
        try {
            coroutineScope {
                while (true) {
                    spools().filter { runnable(it) }.forEach { dir ->
                        val key = dir.absolutePath
                        if (jobs[key]?.isActive != true) jobs[key] = launch { upload(dir) }
                    }
                    if (jobs.values.none { it.isActive }) break
                    delay(pollMs)
                }
            }
        } finally {
            jobs.clear()
            running.unlock()
        }
    }

    private fun runnable(dir: File): Boolean = load(dir)?.let { it.optString("problem").isEmpty() } == true

    private suspend fun upload(dir: File) {
        val spool = spool(dir.absolutePath)
        var backoffMs = firstBackoffMs
        var ask = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val state = load(dir) ?: return
            val id = state.getLong("id")
            val row = dao().getRecording(id)
            if (row == null) {
                remove(dir, id)
                return
            }
            val writing = dir.absolutePath in capturing
            val end = spool.end()
            // A restart mid-capture leaves no total: what is on disk is what there is
            val total = if (writing) null else if (state.has("total")) {
                state.getLong("total")
            } else {
                edit(dir) { it.put("total", end) }
                end
            }
            if (total == 0L && state.optString("fileId").isEmpty()) {
                remove(dir, id)
                return
            }
            if (playback() == UploadPlayback.BUFFERING) {
                delay(pollMs)
                continue
            }
            try {
                val fileId = state.optString("fileId")
                if (fileId.isNotEmpty()) {
                    finish(dir, state, fileId)
                    return
                }
                val email = drive.storedCredentials()?.email
                if (email == null || (state.optString("email").isNotEmpty() && email != state.optString("email"))) {
                    stop(dir, DvrUploadPhase.RECONNECT)
                    return
                }
                var session = state.optString("session")
                if (session.isEmpty()) {
                    if ((spool.start() ?: 0L) > 0L) {
                        fail(dir, id)
                        return
                    }
                    session = authorized { startSession(it, state) }
                    edit(dir) { it.put("session", session).put("acked", 0L) }
                    ask = false
                }
                var acked = state.optLong("acked")
                val reply: DriveUploadReply
                var sent = 0L
                val startedMs = clock()
                if (ask) {
                    reply = authorized { api.query(it, session, total) }
                } else {
                    val playing = playback() == UploadPlayback.PLAYING
                    val limit = if (playing) minOf(chunkBytes, PLAYING_CHUNK_BYTES) else chunkBytes
                    val available = (if (writing) end else total!!) - acked
                    val last = !writing && available <= limit
                    if (writing && available < limit) {
                        delay(pollMs)
                        continue
                    }
                    sent = if (last) available else limit
                    val from = acked
                    reply = authorized { token ->
                        api.putChunk(token, session, from, sent, if (last) total else null) { spool.copy(from, sent, it) }
                    }
                }
                ask = false
                when (reply) {
                    is DriveUploadReply.Done -> {
                        edit(dir) { it.put("fileId", reply.fileId) }
                    }
                    DriveUploadReply.Expired -> {
                        // Starting over needs the whole file
                        if ((spool.start() ?: 1L) > 0L) {
                            fail(dir, id)
                            return
                        }
                        edit(dir) { it.put("session", "").put("acked", 0L) }
                    }
                    is DriveUploadReply.Incomplete -> {
                        acked = reply.acked
                        // Drive asks for bytes this TV no longer has
                        if (acked < (spool.start() ?: acked)) {
                            fail(dir, id)
                            return
                        }
                        edit(dir) { it.put("acked", acked) }
                        trim(dir)
                        publish(dir)
                        backoffMs = firstBackoffMs
                        // Leave half the line to what is being watched
                        if (sent > 0L && playback() == UploadPlayback.PLAYING) delay(clock() - startedMs)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: DriveFullException) {
                if (!makeRoom()) {
                    stop(dir, DvrUploadPhase.FULL)
                    return
                }
                ask = true
            } catch (_: DriveUnauthorizedException) {
                stop(dir, DvrUploadPhase.RECONNECT)
                return
            } catch (e: DriveHttpException) {
                // A deleted folder is found or made again; other refusals won't fix themselves
                if (e.code == 404) prefs.edit().remove(KEY_FOLDER).apply()
                if (e.code in 400..499 && e.code != 404 && e.code != 403 && e.code != 429) {
                    stop(dir, DvrUploadPhase.ERROR)
                    return
                }
                ask = true
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            } catch (e: Exception) {
                // The kind only: a message could carry the session's address
                Log.w("DriveUploads", "Upload interrupted, retrying: ${e.javaClass.simpleName}")
                ask = true
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
        }
    }

    private suspend fun startSession(token: String, state: JSONObject): String {
        val folder = folderLock.withLock {
            prefs.getString(KEY_FOLDER, null)
                ?: api.folder(token, FOLDER_NAME).also { prefs.edit().putString(KEY_FOLDER, it).apply() }
        }
        val properties = JSONObject()
        fun put(key: String, value: String) {
            if (value.isNotEmpty()) properties.put(key, fitProperty(key, value))
        }
        put("channel", state.optString("channel"))
        put("start", state.getLong("start").toString())
        put("end", state.getLong("end").toString())
        put("profile", state.optString("profile"))
        return api.startUpload(
            token,
            JSONObject()
                .put("name", state.getString("title") + ".ts")
                .put("description", state.optString("description"))
                .put("parents", org.json.JSONArray().put(folder))
                .put("appProperties", properties),
        )
    }

    private suspend fun finish(dir: File, state: JSONObject, fileId: String) {
        val id = state.getLong("id")
        // The planned end was sent when the upload began
        authorized { api.setEnd(it, fileId, state.getLong("end")) }
        dao().setRecordingFile(id, FILE_PREFIX + fileId)
        remove(dir, id)
        drive.refreshQuota()
    }

    /** Runs [call] with a token, refreshing it once if Drive turns it down. */
    private suspend fun <T> authorized(call: suspend (String) -> T): T {
        try {
            return call(token(false))
        } catch (_: DriveUnauthorizedException) {
            return call(token(true))
        }
    }

    private suspend fun token(refresh: Boolean): String = drive.accessToken(refresh)
        ?: if (drive.connection.value is DriveConnectionState.Connected) {
            throw IOException("Couldn't reach Google.")
        } else {
            throw DriveUnauthorizedException()
        }

    /**
     * Lets go of what Drive has. While capturing it is kept, so the recording can be watched from the start,
     * until space runs short.
     */
    private fun trim(dir: File) {
        val state = load(dir) ?: return
        val writing = dir.absolutePath in capturing
        if (writing && freeBytes() > DvrSettings.MIN_FREE_SPACE_BYTES + SPARE_BYTES) return
        spool(dir.absolutePath).dropThrough(state.optLong("acked"), writing)
    }

    /** Drive can no longer be given the whole recording. */
    private suspend fun fail(dir: File, id: Long) {
        dao().failUpload(id, DvrRecordingStatus.FAILED.name, "The upload to Google Drive expired before it finished.")
        remove(dir, id)
    }

    private fun stop(dir: File, phase: DvrUploadPhase) {
        edit(dir) { it.put("problem", phase.name) }
        publish(dir)
    }

    private fun clearProblem(dir: File) {
        edit(dir) { it.remove("problem") }
        publish(dir)
    }

    private fun remove(dir: File, id: Long) {
        capturing -= dir.absolutePath
        dir.deleteRecursively()
        _states.update { it - id }
    }

    private fun publish(dir: File) {
        val state = load(dir) ?: return
        val spool = spool(dir.absolutePath)
        val total = if (state.has("total") && dir.absolutePath !in capturing) state.getLong("total") else null
        val upload = DvrUpload(
            phase = state.optString("problem").takeIf { it.isNotEmpty() }
                ?.let(DvrUploadPhase::valueOf) ?: DvrUploadPhase.UPLOADING,
            percent = total?.takeIf { it > 0L }?.let { (state.optLong("acked") * 100 / it).toInt() },
            wholeOnDevice = spool.start() == 0L,
        )
        _states.update { it + (state.getLong("id") to upload) }
    }

    private fun spools(): List<File> = root.listFiles().orEmpty().filter { File(it, STATE).exists() }

    private fun dirOf(recordingId: Long): File? = spools().firstOrNull { load(it)?.optLong("id") == recordingId }

    @Synchronized
    private fun load(dir: File): JSONObject? = runCatching { JSONObject(File(dir, STATE).readText()) }.getOrNull()

    /** Read and written in one step: the capture and the upload both keep their places here. */
    @Synchronized
    private fun edit(dir: File, change: (JSONObject) -> Unit) {
        load(dir)?.let {
            change(it)
            write(dir, it)
        }
    }

    /** Replaced whole, so a power cut never leaves half a state. */
    @Synchronized
    private fun write(dir: File, state: JSONObject) {
        if (!dir.isDirectory) return
        val next = File(dir, "$STATE.tmp")
        next.writeText(state.toString())
        next.renameTo(File(dir, STATE))
    }

    companion object {
        const val FILE_PREFIX = "drive:"
        const val FOLDER_NAME = "SLATE Recordings"
        /** A multiple of 256 KB, as Drive requires of every piece but the last. */
        const val CHUNK_BYTES = 32L * 256L * 1024L
        private const val PLAYING_CHUNK_BYTES = 4L * 256L * 1024L
        /** Free space above the floor under which acknowledged data is dropped even mid-capture. */
        const val SPARE_BYTES = 1024L * 1024L * 1024L
        private const val STATE = "state.json"
        private const val KEY_FOLDER = "folder_id"
        private const val MAX_BACKOFF_MS = 60_000L
        private const val PROPERTY_BYTES = 124

        /** Drive caps each property at 124 bytes of UTF-8, key and value together. */
        fun fitProperty(key: String, value: String): String {
            var left = PROPERTY_BYTES - key.toByteArray().size
            var end = 0
            while (end < value.length) {
                val next = end + Character.charCount(value.codePointAt(end))
                left -= value.substring(end, next).toByteArray().size
                if (left < 0) break
                end = next
            }
            return value.substring(0, end)
        }
    }
}
