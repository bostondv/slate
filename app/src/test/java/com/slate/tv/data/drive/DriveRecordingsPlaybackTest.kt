package com.slate.tv.data.drive

import android.app.Application
import com.slate.tv.data.cloud.MemorySecretStore
import com.slate.tv.data.db.DvrRecordingEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.download.playlistOfSource
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.domain.DriveRecordingsState
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.ProfileModel
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fake Google Drive v3 server for listing, range playback, 401 refresh, and deletion tests. */
private class FakeDrivePlaybackServer {
    data class RemoteFile(
        val id: String,
        val name: String,
        val description: String = "",
        val channel: String = "BBC One",
        val startMs: Long = 1_700_000_000_000L,
        val endMs: Long = 1_700_000_360_000L,
        val profileSyncId: String = "",
        val data: ByteArray = ByteArray(1024) { (it % 251).toByte() },
    )

    val files = LinkedHashMap<String, RemoteFile>()
    val deletedIds = ArrayList<String>()
    val seenAuthHeaders = ArrayList<String?>()
    val seenRangeHeaders = ArrayList<String?>()
    var pageSizeLimit = 100
    var offline = false
    var validToken = "token-v1"
    var tokenRefreshCount = 0

    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain -> serve(chain.request()) }
        .build()

    fun clientWith(auth: DriveAuthInterceptor): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(auth)
        .addInterceptor { chain -> serve(chain.request()) }
        .build()

    fun add(file: RemoteFile) {
        files[file.id] = file
    }

    private fun serve(request: Request): Response {
        if (offline) throw IOException("offline")
        val path = request.url.encodedPath
        return when {
            path == "/token" -> {
                tokenRefreshCount++
                reply(request, 200, """{"access_token":"$validToken","expires_in":3600}""")
            }
            path == "/drive/v3/about" ->
                reply(request, 200, """{"user":{"emailAddress":"viewer@example.com"},"storageQuota":{"usage":"1024"}}""")
            path == "/drive/v3/files" && request.method == "GET" -> {
                val auth = request.header("Authorization")
                seenAuthHeaders += auth
                if (auth != "Bearer $validToken") {
                    return reply(request, 401, """{"error":{"code":401}}""")
                }
                val startIdx = request.url.queryParameter("pageToken")?.toIntOrNull() ?: 0
                val all = files.values.toList()
                val slice = all.drop(startIdx).take(pageSizeLimit)
                val nextToken = if (startIdx + pageSizeLimit < all.size) (startIdx + pageSizeLimit).toString() else ""
                val arr = JSONArray()
                slice.forEach { f ->
                    arr.put(
                        JSONObject()
                            .put("id", f.id)
                            .put("name", f.name)
                            .put("description", f.description)
                            .put("size", f.data.size.toString())
                            .put(
                                "appProperties",
                                JSONObject()
                                    .put("channel", f.channel)
                                    .put("start", f.startMs.toString())
                                    .put("end", f.endMs.toString())
                                    .put("profile", f.profileSyncId),
                            ),
                    )
                }
                val body = JSONObject().put("files", arr)
                if (nextToken.isNotEmpty()) body.put("nextPageToken", nextToken)
                reply(request, 200, body.toString())
            }
            path.startsWith("/drive/v3/files/") && request.method == "GET" &&
                request.url.queryParameter("alt") == "media" -> {
                val auth = request.header("Authorization")
                seenAuthHeaders += auth
                if (auth != "Bearer $validToken") {
                    return reply(request, 401, """{"error":{"code":401}}""")
                }
                val id = path.removePrefix("/drive/v3/files/")
                val file = files[id] ?: return reply(request, 404, """{"error":{"code":404}}""")
                val range = request.header("Range")
                seenRangeHeaders += range
                if (range != null && range.startsWith("bytes=")) {
                    val spec = range.removePrefix("bytes=")
                    val start = spec.substringBefore('-').toIntOrNull() ?: 0
                    val endInclusive = spec.substringAfter('-').toIntOrNull() ?: (file.data.size - 1)
                    val safeEnd = endInclusive.coerceAtMost(file.data.size - 1)
                    val slice = file.data.copyOfRange(start, safeEnd + 1)
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Range", "bytes $start-$safeEnd/${file.data.size}")
                        .body(slice.toResponseBody("video/mp2t".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(file.data.toResponseBody("video/mp2t".toMediaType()))
                        .build()
                }
            }
            path.startsWith("/drive/v3/files/") && request.method == "DELETE" -> {
                val auth = request.header("Authorization")
                if (auth != "Bearer $validToken") {
                    return reply(request, 401, """{"error":{"code":401}}""")
                }
                val id = path.removePrefix("/drive/v3/files/")
                deletedIds += id
                if (files.remove(id) != null) reply(request, 204, "") else reply(request, 404, "")
            }
            else -> reply(request, 200, "{}")
        }
    }

    private fun reply(request: Request, code: Int, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class DriveRecordingsPlaybackTest {
    private val harness = RepoHarness()
    private val server = FakeDrivePlaybackServer()
    private val secrets = MemorySecretStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val activeProfile = MutableStateFlow<ProfileModel?>(
        ProfileModel(id = 1L, name = "Adult", isKids = false, hasPin = false, accentHex = 0xFF3B82F6L),
    )

    private fun createDriveRepo(): GoogleDriveRepository {
        secrets.put(GoogleDriveRepository.SECRET_REFRESH_TOKEN, "refresh-1")
        secrets.put(GoogleDriveRepository.SECRET_EMAIL, "viewer@example.com")
        return GoogleDriveRepository(
            config = DriveConfig(
                clientId = "id",
                clientSecret = "secret",
                oauthBaseUrl = "https://oauth.test",
                apiBaseUrl = "https://api.test",
            ),
            secrets = secrets,
            scope = scope,
            httpClient = server.client,
        )
    }

    private fun createDvrRepo(drive: GoogleDriveRepository, canRecord: Boolean = false): DvrRepository =
        DvrRepository(
            context = harness.context,
            database = harness.database,
            secrets = secrets,
            scope = scope,
            profile = activeProfile,
            canRecord = canRecord,
            drive = drive,
            driveHttpClient = server.client,
        )

    @After
    fun tearDown() {
        scope.cancel()
        harness.close()
    }

    @Test
    fun listsDriveRecordingsAcrossPagesAndParsesMetadata() {
        server.pageSizeLimit = 1
        server.add(
            FakeDrivePlaybackServer.RemoteFile(
                id = "drv-1",
                name = "Morning News.ts",
                description = "Headlines",
                channel = "BBC One",
                startMs = 1_000L,
                endMs = 3_600_000L,
                profileSyncId = "adult-sync",
            ),
        )
        server.add(
            FakeDrivePlaybackServer.RemoteFile(
                id = "drv-2",
                name = "Nature Hour.ts",
                channel = "PBS",
                startMs = 2_000L,
                endMs = 5_000_000L,
                profileSyncId = "kids-sync",
            ),
        )

        val api = DriveFilesApi(server.client, "https://api.test")
        val list = api.listRecordings("token-v1")

        assertEquals(2, list.size)
        assertEquals("drv-1", list[0].fileId)
        assertEquals("Morning News", list[0].title)
        assertEquals("Headlines", list[0].description)
        assertEquals("BBC One", list[0].channelName)
        assertEquals(1_000L, list[0].startMs)
        assertEquals(3_600_000L, list[0].endMs)
        assertEquals("adult-sync", list[0].profileSyncId)
        assertEquals("drv-2", list[1].fileId)
        assertEquals("kids-sync", list[1].profileSyncId)
    }

    @Test
    fun mergesDriveWithLocalWithoutDuplicatesAndDetectsMissingInDrive() = runBlocking {
        server.add(FakeDrivePlaybackServer.RemoteFile(id = "drv-local", name = "Recorded Here.ts", startMs = 5_000L))
        server.add(FakeDrivePlaybackServer.RemoteFile(id = "drv-other", name = "Recorded On Other TV.ts", startMs = 6_000L))
        harness.database.dvrDao().insertRecording(
            DvrRecordingEntity(
                channelKey = "ch:1",
                channelName = "Channel 1",
                title = "Recorded Here",
                startMs = 5_000L,
                endMs = 9_000L,
                filePath = "drive:drv-local",
                storageId = DvrSettings.DRIVE_STORAGE_ID,
                storageKind = DvrStorageKind.GOOGLE_DRIVE.name,
                bytesWritten = 1024L,
                status = DvrRecordingStatus.COMPLETED.name,
                ownerProfileId = 1L,
            ),
        )
        harness.database.dvrDao().insertRecording(
            DvrRecordingEntity(
                channelKey = "ch:2",
                channelName = "Channel 2",
                title = "Deleted Remotely",
                startMs = 4_000L,
                endMs = 8_000L,
                filePath = "drive:drv-gone",
                storageId = DvrSettings.DRIVE_STORAGE_ID,
                storageKind = DvrStorageKind.GOOGLE_DRIVE.name,
                bytesWritten = 512L,
                status = DvrRecordingStatus.COMPLETED.name,
                ownerProfileId = 1L,
            ),
        )

        val drive = createDriveRepo()
        val dvr = createDvrRepo(drive, canRecord = false)
        dvr.refreshDriveRecordings()

        val merged = withTimeout(5_000) { dvr.recordings.first { it.size == 3 } }
        assertEquals(DriveRecordingsState.LOADED, dvr.driveListState.value)
        // drv-local must appear only once (the local Room row with positive id)
        val locals = merged.filter { it.driveFileId == "drv-local" }
        assertEquals(1, locals.size)
        assertTrue(locals.single().id > 0L)
        assertTrue(locals.single().canPlay)
        // drv-other comes from Drive with a negative synthetic id
        val remote = merged.single { it.driveFileId == "drv-other" }
        assertTrue(remote.id < 0L)
        assertTrue(remote.inDrive)
        assertTrue(remote.canPlay)
        // drv-gone is flagged missingFromDrive and cannot play
        val gone = merged.single { it.driveFileId == "drv-gone" }
        assertTrue(gone.missingFromDrive)
        assertFalse(gone.canPlay)
        assertNull(dvr.buildPlaybackRequest(gone))
    }

    @Test
    fun enforcesKidsAndAdultProfileVisibilityForDriveRecordings() = runBlocking {
        harness.database.profileDao().upsert(ProfileEntity(id = 1L, name = "Adult", isKids = false, syncId = "adult-sync"))
        harness.database.profileDao().upsert(ProfileEntity(id = 2L, name = "Kids", isKids = true, syncId = "kids-sync"))
        server.add(FakeDrivePlaybackServer.RemoteFile(id = "drv-adult", name = "Late Show.ts", profileSyncId = "adult-sync"))
        server.add(FakeDrivePlaybackServer.RemoteFile(id = "drv-kids", name = "Cartoons.ts", profileSyncId = "kids-sync"))
        server.add(FakeDrivePlaybackServer.RemoteFile(id = "drv-unassigned", name = "Old Show.ts", profileSyncId = ""))

        val drive = createDriveRepo()
        val dvr = createDvrRepo(drive)
        dvr.refreshDriveRecordings()

        val adultView = withTimeout(5_000) { dvr.recordings.first { it.size == 3 } }
        assertEquals(setOf("drv-adult", "drv-kids", "drv-unassigned"), adultView.mapNotNull { it.driveFileId }.toSet())

        activeProfile.value = ProfileModel(id = 2L, name = "Kids", isKids = true, hasPin = false, accentHex = 0xFF22C55EL)
        val kidsView = withTimeout(5_000) { dvr.recordings.first { it.size == 1 } }
        assertEquals(listOf("drv-kids"), kidsView.mapNotNull { it.driveFileId })
    }

    @Test
    fun deleteRemoteDriveRecordingRemovesFromDriveAndList() = runBlocking {
        server.add(FakeDrivePlaybackServer.RemoteFile(id = "drv-del", name = "Delete Me.ts"))
        val drive = createDriveRepo()
        val dvr = createDvrRepo(drive)
        dvr.refreshDriveRecordings()

        val item = withTimeout(5_000) { dvr.recordings.first { it.isNotEmpty() }.single() }
        dvr.deleteRecording(item.id)

        assertEquals(listOf("drv-del"), server.deletedIds)
        val after = withTimeout(5_000) { dvr.recordings.first { it.isEmpty() } }
        assertTrue(after.isEmpty())
    }

    @Test
    fun offlineAndDisconnectedStatesAreReportedClearly() = runBlocking {
        server.add(FakeDrivePlaybackServer.RemoteFile(id = "drv-1", name = "Show.ts"))
        val drive = createDriveRepo()
        val dvr = createDvrRepo(drive)

        server.offline = true
        dvr.refreshDriveRecordings()
        assertEquals(DriveRecordingsState.OFFLINE, dvr.driveListState.value)

        drive.clearLocal()
        dvr.refreshDriveRecordings()
        assertEquals(DriveRecordingsState.DISCONNECTED, dvr.driveListState.value)
    }

    @Test
    fun playbackRequestUsesDriveMediaUrlAndNoIptvConnection() = runBlocking {
        server.add(FakeDrivePlaybackServer.RemoteFile(id = "drv-play", name = "Game.ts"))
        val drive = createDriveRepo()
        val dvr = createDvrRepo(drive)
        dvr.refreshDriveRecordings()

        val item = withTimeout(5_000) { dvr.recordings.first { it.isNotEmpty() }.single() }
        val request = dvr.buildPlaybackRequest(item)
        assertNotNull(request)
        val source = request!!.sources.single()
        assertEquals("https://api.test/drive/v3/files/drv-play?alt=media", source.streamUrl)
        assertEquals("drive:drv-play", source.sourceId)
        assertNull(playlistOfSource(source.sourceId))
        assertNull(dvr.tuningConflict("ch:any"))
    }

    @Test
    fun driveAuthInterceptorSendsAuthPreservesRangeAndRefreshesOn401() {
        val bytes = ByteArray(512) { (it % 200).toByte() }
        server.add(FakeDrivePlaybackServer.RemoteFile(id = "drv-seek", name = "Seek.ts", data = bytes))
        var currentToken = "stale-token"
        var refreshedCount = 0

        val interceptor = DriveAuthInterceptor("https://api.test") { forceRefresh ->
            if (forceRefresh) {
                refreshedCount++
                currentToken = server.validToken
            }
            currentToken
        }
        val http = server.clientWith(interceptor)

        val request = Request.Builder()
            .url("https://api.test/drive/v3/files/drv-seek?alt=media")
            .header("Range", "bytes=100-199")
            .build()
        http.newCall(request).execute().use { response ->
            assertEquals(206, response.code)
            assertEquals("bytes 100-199/512", response.header("Content-Range"))
            assertArrayEquals(bytes.copyOfRange(100, 200), response.body!!.bytes())
        }
        assertEquals(1, refreshedCount)
        assertEquals(listOf("Bearer stale-token", "Bearer token-v1"), server.seenAuthHeaders)
        assertEquals(listOf("bytes=100-199"), server.seenRangeHeaders)
    }

    @Test
    fun driveAuthInterceptorThrowsDisconnectedWhenNoTokenAvailable() {
        val interceptor = DriveAuthInterceptor("https://api.test") { null }
        val http = server.clientWith(interceptor)

        val request = Request.Builder()
            .url("https://api.test/drive/v3/files/drv-seek?alt=media")
            .build()
        val failed = runCatching { http.newCall(request).execute().close() }.exceptionOrNull()
        assertTrue(failed is DriveDisconnectedException)
    }
}
