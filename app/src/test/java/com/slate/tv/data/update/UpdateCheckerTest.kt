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
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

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
}
