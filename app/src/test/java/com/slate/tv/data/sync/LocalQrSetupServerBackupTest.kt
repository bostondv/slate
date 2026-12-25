package com.slate.tv.data.sync

import com.slate.tv.data.remote.LocalQrSetupServer
import com.slate.tv.data.remote.PinReset
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class LocalQrSetupServerBackupTest {

    private val httpClient = OkHttpClient()

    /** Free on 127.0.0.1 too: with port 0 the server can share a port with another program that listens only there. */
    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    @Test
    fun `setup page preserves Xtream and M3U forms and exposes backup and restore routes`() {
        var restoredPayload = ""
        var restoredPassphrase = ""

        val server = LocalQrSetupServer(
            port = freePort(),
            accessCode = "abc234",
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
            val base = "http://127.0.0.1:${server.listeningPort}/abc234"

            // 1. Setup HTML retains Xtream, M3U, and includes Household Backup & Restore
            val setupHtml = httpClient.newCall(Request.Builder().url("$base/setup").get().build())
                .execute().use { resp ->
                    assertEquals(200, resp.code)
                    resp.body!!.string()
                }
            assertTrue(setupHtml.contains("Xtream Codes"))
            assertTrue(setupHtml.contains("M3U + XMLTV"))
            assertTrue(setupHtml.contains("Household Backup &amp; Restore"))
            assertTrue(setupHtml.contains("""action="/abc234/api/backup""""))
            assertTrue(setupHtml.contains("""action="/abc234/api/restore""""))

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

    @Test
    fun `a PIN reset serves only its own page`() {
        var backups = 0
        var submissions = 0
        val tried = mutableListOf<Pair<String, String>>()
        val server = LocalQrSetupServer(
            port = freePort(),
            accessCode = "abc234",
            onBackupRequested = { backups++; Result.success("x") },
            onRestoreRequested = { _, _ -> backups++; Result.success(true) },
            pinReset = PinReset("Mum & Dad") { secret, pin ->
                tried += secret to pin
                if (secret == "right") null else "No match"
            },
        ) { submissions++ }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}/abc234"
            fun post(path: String, secret: String): Pair<Int, String> {
                val form = FormBody.Builder().add("playlist_password", secret).add("new_pin", "5678")
                    .add("passphrase", "x").add("payload", "x").add("host", "h").add("username", "u").add("password", "p").build()
                return httpClient.newCall(Request.Builder().url(base + path).post(form).build())
                    .execute().use { it.code to it.body!!.string() }
            }
            val page = httpClient.newCall(Request.Builder().url("$base/setup").build()).execute().use { it.body!!.string() }
            assertTrue(page.contains("Mum &amp; Dad"))
            assertTrue(!page.contains("Backup") && !page.contains("Xtream"))

            for (path in listOf("/api/backup", "/api/restore", "/setup")) assertEquals(400, post(path, "wrong").first)
            assertEquals(0, backups + submissions)
            assertTrue(post("/pin", "wrong").second.contains("No match"))
            val (code, done) = post("/pin", "right")
            assertEquals(200, code)
            assertTrue(done.contains("PIN changed"))
            assertEquals("right" to "5678", tried.last())
        } finally {
            server.stop()
        }
    }

    @Test
    fun `nothing is served without the code, from another origin, or after too many guesses`() {
        var submissions = 0
        val server = LocalQrSetupServer(port = freePort(), accessCode = "abc234") { submissions++ }
        server.start()
        try {
            val root = "http://127.0.0.1:${server.listeningPort}"
            fun call(path: String, header: Pair<String, String>? = null, post: Boolean = false): Pair<Int, String> {
                val request = Request.Builder().url(root + path)
                header?.let { request.header(it.first, it.second) }
                if (post) {
                    request.post(
                        FormBody.Builder().add("host", "h").add("username", "u").add("password", "p")
                            .add("passphrase", "x").build(),
                    )
                }
                return httpClient.newCall(request.build()).execute().use { it.code to it.body!!.string() }
            }

            assertEquals(200, call("/status").first)
            for (path in listOf("/setup", "/", "/api/backup", "/api/restore")) {
                assertEquals(404 to "", call(path, post = true))
            }
            assertEquals(403, call("/abc234/setup", "Origin" to "http://evil.example", post = true).first)
            assertEquals(403, call("/abc234", "Host" to "rebound.example:80").first)
            assertEquals(0, submissions)
            assertEquals(200, call("/abc234/setup", "Origin" to root, post = true).first)
            assertEquals(1, submissions)

            repeat(10) { call("/zzzzz$it") }
            assertEquals("locked out, right code included", 403, call("/abc234").first)
        } finally {
            server.stop()
        }
    }
}
