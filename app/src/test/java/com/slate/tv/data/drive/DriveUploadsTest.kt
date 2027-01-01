package com.slate.tv.data.drive

import android.app.Application
import android.content.Context
import com.slate.tv.data.cloud.MemorySecretStore
import com.slate.tv.data.db.DvrRecordingEntity
import com.slate.tv.data.dvr.CaptureStopReason
import com.slate.tv.data.dvr.DvrStreamCapturer
import com.slate.tv.data.dvr.RecordingSink
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.DvrUploadPhase
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val KB = 1024
private const val CHUNK = 256 * KB

/** Enough of Drive v3 and its resumable upload protocol to record against. */
private class FakeDrive {
    class Upload(val metadata: JSONObject) {
        val bytes = Buffer()
        var total: Long? = null
        var fileId: String? = null
    }

    val uploads = ArrayList<Upload>()
    val deleted = ArrayList<String>()
    val ranges = ArrayList<String>()
    var full = false
    var offline = false
    var expired = false
    /** The next chunk reaches Drive but its answer is lost. */
    var dropReply = false
    /** Called before a chunk is taken. */
    @Volatile
    var beforeChunk: () -> Unit = {}

    val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain -> serve(chain.request()) }.build()

    private fun serve(request: Request): Response {
        val path = request.url.encodedPath
        if (offline) throw IOException("offline")
        return when {
            path == "/token" -> reply(request, 200, """{"access_token":"a","expires_in":3600}""")
            path == "/drive/v3/about" ->
                reply(request, 200, """{"user":{"emailAddress":"v@example.com"},"storageQuota":{"usage":"1"}}""")
            path == "/drive/v3/files" && request.method == "GET" -> reply(request, 200, """{"files":[]}""")
            path == "/drive/v3/files" -> reply(request, 200, """{"id":"folder-1"}""")
            path == "/upload/drive/v3/files" -> {
                uploads += Upload(JSONObject(body(request).readUtf8()))
                reply(request, 200, "", "Location" to "https://api.test/session/${uploads.lastIndex}")
            }
            path.startsWith("/session/") -> put(request, path.substringAfterLast('/').toInt())
            request.method == "DELETE" -> {
                deleted += path.substringAfterLast('/')
                reply(request, 204, "")
            }
            else -> reply(request, 200, "{}")
        }
    }

    private fun put(request: Request, index: Int): Response {
        if (expired) {
            expired = false
            return reply(request, 404, "")
        }
        val upload = uploads[index]
        val header = request.header("Content-Range")!!
        val data = body(request)
        if (data.size > 0) {
            beforeChunk()
            ranges += header
            if (full) return reply(request, 403, """{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}""")
            val first = header.substringAfter(' ').substringBefore('-').toLong()
            assertEquals("Drive takes bytes in order", upload.bytes.size, first)
            if (header.endsWith("/*")) assertEquals("whole 256 KB pieces", 0L, data.size % CHUNK)
            upload.bytes.writeAll(data)
        }
        header.substringAfter('/').toLongOrNull()?.let { upload.total = it }
        if (dropReply && data.size == 0L && upload.total == null) dropReply = false
        if (dropReply && upload.bytes.size > 0) {
            dropReply = false
            throw IOException("connection reset")
        }
        return if (upload.total == upload.bytes.size) {
            upload.fileId = "file-$index"
            reply(request, 200, """{"id":"file-$index"}""")
        } else {
            val range = upload.bytes.size.takeIf { it > 0 }?.let { "Range" to "bytes=0-${it - 1}" }
            reply(request, 308, "", *listOfNotNull(range).toTypedArray())
        }
    }

    private fun body(request: Request) = Buffer().also { request.body?.writeTo(it) }

    private fun reply(request: Request, code: Int, body: String, vararg headers: Pair<String, String>) =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .apply { headers.forEach { header(it.first, it.second) } }
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DriveUploadsTest {
    private val h = RepoHarness()
    private val dao = h.database.dvrDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fake = FakeDrive()
    private val secrets = MemorySecretStore().apply {
        put(GoogleDriveRepository.SECRET_REFRESH_TOKEN, "refresh")
        put(GoogleDriveRepository.SECRET_EMAIL, "v@example.com")
    }
    private val root = File(h.context.filesDir, "spool-test")
    private var free = Long.MAX_VALUE

    private fun uploads() = DriveUploads(
        root = root,
        drive = GoogleDriveRepository(
            config = DriveConfig("id", "secret", "https://oauth.test", "https://api.test"),
            secrets = secrets,
            scope = scope,
            httpClient = fake.client,
        ),
        httpClient = fake.client,
        dao = { dao },
        prefs = h.context.getSharedPreferences("drive-test", Context.MODE_PRIVATE),
        profileSyncId = { "profile-sync" },
        freeBytes = { free },
        requestRun = {},
        chunkBytes = CHUNK.toLong(),
        pollMs = 10,
        firstBackoffMs = 10,
    )

    private val video = ByteArray(3 * CHUNK + 1000) { (it % 251).toByte() }

    private class Started(val id: Long, val sink: RecordingSink, val path: String)

    private suspend fun start(drive: DriveUploads, channel: String = "News"): Started {
        val (sink, path) = drive.openSink("Show_1.ts")
        val row = DvrRecordingEntity(
            channelKey = "c", channelName = channel, title = "Show", description = "About it",
            startMs = 1_000, endMs = 9_000, actualStartMs = 1_000, filePath = path,
            storageId = DvrSettings.DRIVE_STORAGE_ID, storageKind = DvrStorageKind.GOOGLE_DRIVE.name,
            status = DvrRecordingStatus.RECORDING.name, ownerProfileId = 1,
        )
        val id = dao.insertRecording(row)
        drive.register(path, row.copy(id = id))
        return Started(id, sink, path)
    }

    private fun Started.record(drive: DriveUploads, bytes: ByteArray = video) {
        sink.write(bytes, 0, bytes.size)
        sink.close()
        drive.captureEnded(id)
    }

    private suspend fun DriveUploads.run() = withTimeout(20_000) { runPending() }

    private suspend fun until(done: suspend () -> Boolean) = withTimeout(10_000) { while (!done()) delay(10) }

    private suspend fun assertInDrive(recording: Started, upload: Int = 0) {
        assertArrayEquals(video, fake.uploads[upload].bytes.snapshot().toByteArray())
        assertEquals("drive:file-$upload", dao.getRecording(recording.id)!!.filePath)
        assertTrue(!File(recording.path).exists())
    }

    @After
    fun tearDown() {
        scope.cancel()
        h.close()
    }

    @Test
    fun `uploads in 256 KB pieces with the details the list reads`() = runBlocking {
        val drive = uploads()
        val recording = start(drive, channel = "é".repeat(100))
        recording.record(drive)
        drive.run()

        assertInDrive(recording)
        assertEquals("bytes 0-${CHUNK - 1}/*", fake.ranges.first())
        assertEquals("bytes ${3 * CHUNK}-${video.size - 1}/${video.size}", fake.ranges.last())
        val metadata = fake.uploads[0].metadata
        assertEquals("Show.ts", metadata.getString("name"))
        assertEquals("About it", metadata.getString("description"))
        assertEquals("folder-1", metadata.getJSONArray("parents").getString(0))
        val properties = metadata.getJSONObject("appProperties")
        assertEquals("profile-sync", properties.getString("profile"))
        assertEquals("1000", properties.getString("start"))
        assertTrue("channel".length + properties.getString("channel").toByteArray().size <= 124)
        assertTrue(drive.states.value.isEmpty())
    }

    @Test
    fun `carries on from what Drive has after the connection drops`() = runBlocking {
        val drive = uploads()
        val recording = start(drive)
        recording.record(drive)
        fake.dropReply = true
        drive.run()

        assertInDrive(recording)
        assertEquals("no byte is sent twice", 4, fake.ranges.size)
    }

    @Test
    fun `a restart carries on in the same session`() = runBlocking {
        val first = uploads()
        val recording = start(first)
        recording.record(first)
        var chunks = 0
        fake.beforeChunk = { if (++chunks == 3) fake.offline = true }
        val job = scope.async { first.runPending() }
        until { fake.offline }
        job.cancel()
        job.join()

        fake.offline = false
        fake.beforeChunk = {}
        val second = uploads()
        assertEquals(DvrUploadPhase.UPLOADING, second.states.value.getValue(recording.id).phase)
        second.run()

        assertEquals(1, fake.uploads.size)
        assertInDrive(recording)
    }

    @Test
    fun `an expired session starts over only while the file is whole`() = runBlocking {
        val drive = uploads()
        val recording = start(drive)
        recording.record(drive)
        fake.expired = true
        drive.run()
        assertInDrive(recording, upload = 1)

        // The front already handed over and deleted: nothing to start again from
        val lost = start(drive)
        lost.record(drive)
        var chunks = 0
        fake.beforeChunk = { if (++chunks == 3) fake.expired = true }
        drive.run()
        val row = dao.getRecording(lost.id)!!
        assertEquals(DvrRecordingStatus.FAILED.name, row.status)
        assertTrue(row.errorMessage.contains("expired"))
        assertTrue(!File(lost.path).exists())
    }

    @Test
    fun `a full Drive keeps the recording and says so until retried`() = runBlocking {
        val drive = uploads()
        val recording = start(drive)
        recording.record(drive)
        fake.full = true
        drive.run()

        val state = drive.states.value.getValue(recording.id)
        assertEquals(DvrUploadPhase.FULL, state.phase)
        assertTrue(state.wholeOnDevice && state.canRetry)
        assertEquals(video.size.toLong(), drive.spool(recording.path).end())

        fake.full = false
        drive.retry(recording.id)
        drive.run()
        assertInDrive(recording)
    }

    @Test
    fun `a full Drive makes room when it may`() = runBlocking {
        val drive = uploads()
        val recording = start(drive)
        recording.record(drive)
        fake.full = true
        drive.makeRoom = { fake.full = false; true }
        drive.run()
        assertInDrive(recording)
    }

    @Test
    fun `a slow upload keeps the file while capturing and carries on after`() = runBlocking {
        val drive = uploads()
        val recording = start(drive)
        recording.sink.write(video, 0, 2 * CHUNK + 10)
        recording.sink.flush()
        val job = scope.async { drive.runPending() }
        until { fake.uploads.firstOrNull()?.bytes?.size == 2L * CHUNK }
        // Room to spare, so the recording can still be watched from the start
        assertEquals(0L, drive.spool(recording.path).start())

        recording.sink.write(video, 2 * CHUNK + 10, video.size - 2 * CHUNK - 10)
        recording.sink.close()
        drive.captureEnded(recording.id)
        withTimeout(10_000) { job.await() }
        assertInDrive(recording)
    }

    @Test
    fun `short of space, what Drive has is deleted while capturing`() = runBlocking {
        free = DvrSettings.MIN_FREE_SPACE_BYTES + 1
        val drive = uploads()
        val recording = start(drive)
        recording.sink.write(video, 0, video.size)
        recording.sink.flush()
        val job = scope.async { drive.runPending() }
        until { drive.spool(recording.path).start() == 3L * CHUNK }
        recording.sink.close()
        drive.captureEnded(recording.id)
        withTimeout(10_000) { job.await() }
        assertInDrive(recording)
    }

    @Test
    fun `reaching the space floor stops the capture and uploads what there is`() = runBlocking {
        val drive = uploads()
        val recording = start(drive)
        free = DvrSettings.MIN_FREE_SPACE_BYTES + 1
        val stream = ByteArray(6 * 1024 * KB) { (it % 7).toByte() }
        val server = OkHttpClient.Builder().addInterceptor { chain ->
            // Space runs out once the stream is under way
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(stream.toResponseBody("video/mp2t".toMediaType()))
                .build()
        }.build()
        val sink = object : RecordingSink by recording.sink {
            override fun freeBytes() = if (bytesWritten == 0L) free else DvrSettings.MIN_FREE_SPACE_BYTES
        }

        val result = DvrStreamCapturer(server).capture("http://provider/1", { it }, sink, Long.MAX_VALUE)
        sink.close()
        drive.captureEnded(recording.id)
        dao.setRecordingError(recording.id, result.errorMessage)
        drive.run()

        assertEquals(CaptureStopReason.LOW_STORAGE, result.reason)
        assertEquals(result.bytesWritten, fake.uploads[0].bytes.size)
        // Still said once it is in Drive
        assertEquals(result.errorMessage, dao.getRecording(recording.id)!!.errorMessage)
    }

    @Test
    fun `a revoked sign-in or another account keeps the recording`() = runBlocking {
        val drive = uploads()
        val recording = start(drive)
        recording.record(drive)
        secrets.put(GoogleDriveRepository.SECRET_EMAIL, "other@example.com")
        drive.run()

        assertEquals(DvrUploadPhase.RECONNECT, drive.states.value.getValue(recording.id).phase)
        assertTrue(fake.uploads.isEmpty())
        secrets.put(GoogleDriveRepository.SECRET_EMAIL, "v@example.com")
        drive.onConnected()
        drive.run()
        assertInDrive(recording)
    }

    @Test
    fun `deleting removes the spool or the file in Drive`() = runBlocking {
        val drive = uploads()
        val waiting = start(drive)
        waiting.record(drive)
        assertTrue(drive.delete(waiting.id, waiting.path))
        assertTrue(!File(waiting.path).exists())

        fake.offline = true
        assertTrue(!drive.delete(99, "drive:file-9"))
        fake.offline = false
        assertTrue(drive.delete(99, "drive:file-9"))
        assertEquals(listOf("file-9"), fake.deleted)
    }
}
