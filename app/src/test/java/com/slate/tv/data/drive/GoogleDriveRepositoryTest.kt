package com.slate.tv.data.drive

import com.slate.tv.data.cloud.MemorySecretStore
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleDriveRepositoryTest {
    private val revoked = AtomicInteger(0)
    private var tokenReply: Pair<Int, String> = 200 to """{"access_token":"acc-1","expires_in":3600}"""
    private var aboutReply: Pair<Int, String> =
        200 to """{"user":{"emailAddress":"sync@example.com"},"storageQuota":{"usage":"1000","limit":"5000"}}"""

    private fun fakeClient(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val req = chain.request()
            val reply = when {
                req.url.encodedPath == "/token" -> tokenReply
                req.url.encodedPath == "/revoke" -> {
                    revoked.incrementAndGet()
                    200 to "{}"
                }
                req.url.encodedPath == "/drive/v3/about" -> aboutReply
                else -> 404 to "{}"
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(reply.first)
                .message(if (reply.first in 200..299) "OK" else "Error")
                .body(reply.second.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private fun repo(secrets: MemorySecretStore, onChanged: () -> Unit = {}) = GoogleDriveRepository(
        config = DriveConfig("cid", "csecret", oauthBaseUrl = "https://oauth.test", apiBaseUrl = "https://api.test"),
        secrets = secrets,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        httpClient = fakeClient(),
        onChanged = onChanged,
    )

    @Test
    fun syncApplyDisconnectAndSignOutBehaveCorrectly() = runBlocking {
        val secrets = MemorySecretStore()
        var changes = 0
        val drive = repo(secrets) { changes++ }

        assertEquals(DriveConnectionState.Disconnected, drive.connection.value)

        // Applying synced credentials stores token & email and refreshes quota
        drive.applySyncedCredentials(DriveCredentials("ref-sync", "sync@example.com"))
        assertEquals(DriveCredentials("ref-sync", "sync@example.com"), drive.storedCredentials())
        assertEquals(0, changes)

        // Sign-out clears local credentials without revoking or triggering a sync tombstone
        drive.clearLocal()
        assertNull(drive.storedCredentials())
        assertEquals(0, revoked.get())
        assertEquals(0, changes)
        assertEquals(DriveConnectionState.Disconnected, drive.connection.value)

        // Disconnect revokes token, clears local credentials, and notifies sync for tombstone
        drive.applySyncedCredentials(DriveCredentials("ref-2", "two@example.com"))
        drive.disconnect()
        assertNull(drive.storedCredentials())
        assertEquals(1, revoked.get())
        assertEquals(1, changes)
    }

    @Test
    fun invalidGrantTransitionsToNeedsReconnect() = runBlocking {
        val secrets = MemorySecretStore()
        val drive = repo(secrets)
        drive.applySyncedCredentials(DriveCredentials("ref-expired", "viewer@example.com"))

        tokenReply = 400 to """{"error":"invalid_grant"}"""
        drive.refreshQuota()

        val state = drive.connection.value
        assertTrue(state is DriveConnectionState.NeedsReconnect)
        assertEquals("viewer@example.com", (state as DriveConnectionState.NeedsReconnect).email)
        assertEquals("Reconnect Google Drive", DriveFormatting.formatConnectionValue(state))
    }
}
