package com.slate.tv.data.sync

import com.slate.tv.data.remote.LocalQrSetupServer
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalQrSetupServerBackupTest {

    private val httpClient = OkHttpClient()

    @Test
    fun `setup page preserves Xtream and M3U forms and exposes backup and restore routes`() {
        var restoredPayload = ""
        var restoredPassphrase = ""

        val server = LocalQrSetupServer(
            port = 0,
            onBackupRequested = { passphrase ->
                Result.success(EncryptedBackupCodec.encrypt("""{"playlists":["Home"]}""", passphrase))
            },
            onRestoreRequested = { payload, passphrase ->
                restoredPayload = payload
                restoredPassphrase = passphrase
                Result.success(
                    runCatching { EncryptedBackupCodec.decrypt(payload, passphrase) }.isSuccess,
                )
            },
            onCredentialsSubmitted = {},
        )

        server.start()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"

            // 1. Setup HTML retains Xtream, M3U, and includes Household Backup & Restore
            val setupHtml = httpClient.newCall(Request.Builder().url("$base/setup").get().build())
                .execute().use { resp ->
                    assertEquals(200, resp.code)
                    resp.body!!.string()
                }
            assertTrue(setupHtml.contains("Xtream Codes"))
            assertTrue(setupHtml.contains("M3U + XMLTV"))
            assertTrue(setupHtml.contains("Household Backup &amp; Restore"))
            assertTrue(setupHtml.contains("""action="/api/backup""""))
            assertTrue(setupHtml.contains("""action="/api/restore""""))

            // 2. POST /api/backup returns downloadable .slate file
            val backupResp = httpClient.newCall(
                Request.Builder()
                    .url("$base/api/backup")
                    .post(FormBody.Builder().add("passphrase", "family-secret").build())
                    .build(),
            ).execute()
            val slatePayload = backupResp.use { resp ->
                assertEquals(200, resp.code)
                assertTrue(resp.header("Content-Disposition").orEmpty().contains(".slate"))
                resp.body!!.string()
            }
            assertTrue(slatePayload.startsWith(EncryptedBackupCodec.PREFIX))

            // 3. POST /api/restore accepts multipart .slate file upload + passphrase
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "backup_file",
                    "household.slate",
                    slatePayload.toRequestBody("application/octet-stream".toMediaType()),
                )
                .addFormDataPart("passphrase", "family-secret")
                .build()

            httpClient.newCall(
                Request.Builder()
                    .url("$base/api/restore")
                    .post(multipart)
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                assertTrue(resp.body!!.string().contains("Household Restored"))
            }

            assertEquals(slatePayload, restoredPayload)
            assertEquals("family-secret", restoredPassphrase)
        } finally {
            server.stop()
        }
    }
}
