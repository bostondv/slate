package com.slate.tv.data.update

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UpdateCheckerTest {
    private val prefs: SharedPreferences =
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("update-test", Context.MODE_PRIVATE)
    private val requests = mutableListOf<Request>()
    private var body: () -> Pair<Int, String> = { 200 to json(202612300) }
    private var clock = 1_800_000_000_000L

    private val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        requests += chain.request()
        val (status, text) = body()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("")
            .body(text.toResponseBody("application/json".toMediaType())).build()
    }).build()

    private fun json(code: Int, name: String = "2026.12.30", address: String = "getslate.fyi/apk") =
        """{"version_code":$code,"version_name":"$name","address":"$address"}"""

    private fun checker(installed: Int = 202612230) = UpdateChecker(client, prefs, installed, now = { clock })

    @Test
    fun `offers a newer version and still knows it after a restart`() = runBlocking {
        checker().checkIfDue()
        assertEquals(AppUpdate(202612300, "2026.12.30", "getslate.fyi/apk"), checker().available.value)
    }

    @Test
    fun `an install with a date version is offered 1_0_0`() = runBlocking {
        body = { 200 to json(301_000_000, name = "1.0.0") }
        val checker = checker(installed = 202612271)
        checker.checkIfDue()
        assertEquals(AppUpdate(301_000_000, "1.0.0", "getslate.fyi/apk"), checker.available.value)
    }

    @Test
    fun `the offer goes away once that version is installed`() = runBlocking {
        checker().checkIfDue()
        assertNull(checker(installed = 202612300).available.value)
    }

    @Test
    fun `asks once a day`() = runBlocking {
        val checker = checker()
        repeat(3) { checker.checkIfDue() }
        assertEquals(1, requests.size)
        clock += 25 * 60 * 60 * 1000L
        checker.checkIfDue()
        assertEquals(2, requests.size)
    }

    @Test
    fun `a clock set back does not stop checks`() = runBlocking {
        checker().checkIfDue()
        clock -= 400L * 24 * 60 * 60 * 1000
        checker().checkIfDue()
        assertEquals(2, requests.size)
    }

    @Test
    fun `failures and odd answers are ignored`() = runBlocking {
        val answers = listOf<() -> Pair<Int, String>>(
            { throw IOException("offline") }, { 404 to "" }, { 200 to "<html>" }, { 200 to "{}" },
            { 200 to json(202612300, name = "Free gift") }, { 200 to json(202612300, address = "example.com/apk") },
            { 200 to json(202612300) + " ".repeat(9_000) },
        )
        for (answer in answers) {
            body = answer
            clock += 25 * 60 * 60 * 1000L
            checker().checkIfDue()
            assertNull(checker().available.value)
        }
        assertEquals(answers.size, requests.size)
    }

    @Test
    fun `sends nothing that identifies the TV`() = runBlocking {
        checker().checkIfDue()
        val request = requests.single()
        assertEquals("https://www.getslate.fyi/app/latest.json", request.url.toString())
        assertEquals(listOf("User-Agent" to "Slate"), request.headers.toList())
    }

    @Test
    fun `beta releases are off until chosen, and a beta name is refused on the stable channel`() = runBlocking {
        body = { 200 to json(410_100_001, name = "1.1.0-beta.1") }
        val c = checker(installed = 301_000_000)
        c.checkIfDue()
        assertFalse(c.uiState.value.betaReleases)
        assertNull(c.available.value)
        assertEquals("/app/latest.json", requests.single().url.encodedPath)
    }

    @Test
    fun `choosing betas looks at once and is remembered`() = runBlocking {
        checker(installed = 301_000_000).checkIfDue()
        body = { 200 to json(410_100_001, name = "1.1.0-beta.1") }
        val c = checker(installed = 301_000_000)
        c.setBetaReleases(true)
        assertEquals("https://www.getslate.fyi/app/beta.json", requests.last().url.toString())
        assertEquals("1.1.0-beta.1", c.available.value?.versionName)
        assertFalse(c.uiState.value.isChecking)
        val restarted = checker(installed = 301_000_000)
        assertTrue(restarted.uiState.value.betaReleases)
        assertEquals("1.1.0-beta.1", restarted.available.value?.versionName)
    }

    @Test
    fun `a beta install is offered the finished release`() = runBlocking {
        body = { 200 to json(410_100_099, name = "1.1.0") }
        val c = checker(installed = 410_100_001)
        c.setBetaReleases(true)
        assertEquals("1.1.0", c.available.value?.versionName)
    }

    @Test
    fun `turning betas off drops the beta offer, even offline, and tries again at the next start`() = runBlocking {
        body = { 200 to json(410_100_001, name = "1.1.0-beta.1") }
        val c = checker(installed = 301_000_000)
        c.setBetaReleases(true)
        body = { throw IOException("offline") }
        c.setBetaReleases(false)
        assertNull(c.available.value)
        assertNull(checker(installed = 301_000_000).available.value)
        body = { 200 to json(410_000_199, name = "1.0.1") }
        c.checkIfDue()
        assertEquals("/app/latest.json", requests.last().url.encodedPath)
        assertEquals("1.0.1", c.available.value?.versionName)
    }

    @Test
    fun `manual check is rate limited by cooldown`() = runBlocking {
        val c = checker()
        assertTrue(c.checkNow())
        assertEquals(1, requests.size)
        // Immediate repeat is throttled
        assertFalse(c.checkNow())
        assertEquals(1, requests.size)
        assertTrue(c.uiState.value.statusMessage.orEmpty().contains("Try again in"))

        // After cooldown elapses, manual check runs again
        clock += UpdateChecker.MANUAL_COOLDOWN_MS + 1_000L
        assertTrue(c.checkNow())
        assertEquals(2, requests.size)
    }

    @Test
    fun `downloads and verifies APK against SHA256SUMS and rejects mismatches`() {
        val fakeApk = "fake-apk-payload-bytes".toByteArray()
        val goodSha = MessageDigest.getInstance("SHA-256").digest(fakeApk)
            .joinToString("") { "%02x".format(it) }
        var sumsBody = "$goodSha  slate.apk\n"
        val asked = mutableListOf<String>()

        val dlClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val u = chain.request().url.toString()
            asked += u
            val payload = if (u.endsWith("SHA256SUMS")) sumsBody.toByteArray() else fakeApk
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body(payload.toResponseBody("application/octet-stream".toMediaType())).build()
        }).build()

        val cacheDir = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "upd-test-${System.nanoTime()}")
        val c = UpdateChecker(dlClient, prefs, 202612230, now = { clock })
        val verified = c.downloadAndVerifyApk(cacheDir, AppUpdate(410_100_001, "1.1.0-beta.1", "getslate.fyi/download"))
        assertEquals(
            listOf("https://github.com/bostondv/slate/releases/download/v1.1.0-beta.1/SHA256SUMS", "https://www.getslate.fyi/apk/v1.1.0-beta.1"),
            asked,
        )
        assertTrue(verified.isFile)
        assertEquals(fakeApk.size.toLong(), verified.length())

        // Mismatched checksum must fail and discard partial download
        sumsBody = "${"0".repeat(64)}  slate.apk\n"
        var threw = false
        try {
            c.downloadAndVerifyApk(cacheDir, AppUpdate(410_100_099, "1.1.0", "getslate.fyi/download"))
        } catch (e: IOException) {
            threw = e.message.orEmpty().contains("checksum mismatch", ignoreCase = true)
        }
        assertTrue("Expected checksum mismatch IOException", threw)
        assertFalse(File(cacheDir, "updates/slate-410100099.apk").exists())
        cacheDir.deleteRecursively()
    }
}
