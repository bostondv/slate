package com.slate.tv.data.drive

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class GoogleDriveClientTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private var deviceCodeHandler: (HttpExchange) -> Pair<Int, String> = { 404 to "{}" }
    private var tokenHandler: (HttpExchange, String) -> Pair<Int, String> = { _, _ -> 404 to "{}" }
    private var revokeHandler: (HttpExchange, String) -> Pair<Int, String> = { _, _ -> 200 to "{}" }
    private var aboutHandler: (HttpExchange) -> Pair<Int, String> = { 404 to "{}" }

    data class RecordedRequest(val method: String, val path: String, val auth: String?, val body: String)

    @BeforeTest
    fun setUp() {
        requests.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/device/code") { ex ->
            val body = ex.requestBody.bufferedReader().readText()
            requests += RecordedRequest(ex.requestMethod, ex.requestURI.toString(), ex.requestHeaders.getFirst("Authorization"), body)
            respond(ex, deviceCodeHandler(ex))
        }
        server.createContext("/token") { ex ->
            val body = ex.requestBody.bufferedReader().readText()
            requests += RecordedRequest(ex.requestMethod, ex.requestURI.toString(), ex.requestHeaders.getFirst("Authorization"), body)
            respond(ex, tokenHandler(ex, body))
        }
        server.createContext("/revoke") { ex ->
            val body = ex.requestBody.bufferedReader().readText()
            requests += RecordedRequest(ex.requestMethod, ex.requestURI.toString(), ex.requestHeaders.getFirst("Authorization"), body)
            respond(ex, revokeHandler(ex, body))
        }
        server.createContext("/drive/v3/about") { ex ->
            requests += RecordedRequest(ex.requestMethod, ex.requestURI.toString(), ex.requestHeaders.getFirst("Authorization"), "")
            respond(ex, aboutHandler(ex))
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
    }

    private fun respond(ex: HttpExchange, reply: Pair<Int, String>) {
        val bytes = reply.second.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(reply.first, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun configuredClient() = GoogleDriveClient(
        DriveConfig(
            clientId = "test-client-id",
            clientSecret = "test-client-secret",
            oauthBaseUrl = baseUrl,
            apiBaseUrl = baseUrl,
        ),
    )

    @Test
    fun unconfiguredClientIsHiddenAndRefusesCalls() = runBlocking {
        val config = DriveConfig(clientId = "", clientSecret = "")
        assertFalse(config.isConfigured)
        val result = GoogleDriveClient(config).requestDeviceCode()
        assertIs<DriveDeviceCodeResult.Failed>(result)
        assertEquals("not_configured", result.error)
    }

    @Test
    fun deviceFlowHandlesPendingSlowDownAndSuccess() {
        runBlocking {
        var pollCount = 0
        val sleeps = ArrayList<Long>()
        var now = 1_000_000L

        deviceCodeHandler = {
            200 to """{"device_code":"dev-123","user_code":"ABCD-EFGH","verification_url":"https://www.google.com/device","expires_in":1800,"interval":5}"""
        }
        tokenHandler = { _, body ->
            assertTrue(body.contains("client_id=test-client-id"))
            assertTrue(body.contains("client_secret=test-client-secret"))
            assertTrue(body.contains("device_code=dev-123"))
            pollCount++
            when (pollCount) {
                1 -> 400 to """{"error":"authorization_pending"}"""
                2 -> 400 to """{"error":"slow_down"}"""
                else -> 200 to """{"access_token":"acc-1","refresh_token":"ref-1","expires_in":3600}"""
            }
        }
        aboutHandler = { ex ->
            assertEquals("Bearer acc-1", ex.requestHeaders.getFirst("Authorization"))
            200 to """{"user":{"emailAddress":"viewer@example.com"},"storageQuota":{"usage":"2000000000","limit":"10000000000"}}"""
        }

        val states = ArrayList<DriveConnectFlowState>()
        val session = GoogleDriveSession(
            client = configuredClient(),
            clock = { now },
            sleeper = { ms ->
                sleeps += ms
                now += ms
            },
        )
        val outcome = session.connect { states += it }
        assertIs<DriveConnectOutcome.Connected>(outcome)
        assertEquals("viewer@example.com", outcome.credentials.email)
        assertEquals("ref-1", outcome.credentials.refreshToken)
        assertEquals(2_000_000_000L, outcome.quota?.usageBytes)
        assertEquals(10_000_000_000L, outcome.quota?.limitBytes)
        assertEquals(8_000_000_000L, outcome.quota?.freeBytes)
        assertEquals(listOf(5_000L, 5_000L, 10_000L), sleeps)
        assertTrue(requests.first().body.contains("drive.file"))
        assertIs<DriveConnectFlowState.Starting>(states.first())
        assertIs<DriveConnectFlowState.Connected>(states.last())
        }
    }

    @Test
    fun deviceFlowHandlesExpiryAndDenial() {
        runBlocking {
        deviceCodeHandler = {
            200 to """{"device_code":"dev-exp","user_code":"XXXX-YYYY","verification_url":"https://www.google.com/device","expires_in":60,"interval":5}"""
        }
        tokenHandler = { _, _ -> 400 to """{"error":"expired_token"}""" }
        val session = GoogleDriveSession(configuredClient(), clock = { 0L }, sleeper = {})
        assertIs<DriveConnectOutcome.Expired>(session.connect {})

        tokenHandler = { _, _ -> 400 to """{"error":"access_denied"}""" }
        assertIs<DriveConnectOutcome.Denied>(session.connect {})
        }
    }

    @Test
    fun refreshCachesAndHandlesInvalidGrant() {
        runBlocking {
        var calls = 0
        var now = 10_000L
        tokenHandler = { _, body ->
            assertTrue(body.contains("grant_type=refresh_token"))
            assertTrue(body.contains("refresh_token=ref-good"))
            calls++
            when (calls) {
                1 -> 200 to """{"access_token":"acc-fresh","expires_in":3600}"""
                2 -> 200 to """{"access_token":"acc-forced","expires_in":3600}"""
                else -> 400 to """{"error":"invalid_grant"}"""
            }
        }
        val session = GoogleDriveSession(configuredClient(), clock = { now }, sleeper = {})

        val first = session.accessToken("ref-good")
        assertIs<DriveRefreshResult.Ok>(first)
        assertEquals("acc-fresh", first.tokens.accessToken)
        assertEquals(1, calls)

        // Cached call does not hit network.
        now += 60_000L
        val cached = session.accessToken("ref-good")
        assertIs<DriveRefreshResult.Ok>(cached)
        assertEquals("acc-fresh", cached.tokens.accessToken)
        assertEquals(1, calls)

        // Force refresh fetches a new token.
        val forced = session.accessToken("ref-good", forceRefresh = true)
        assertIs<DriveRefreshResult.Ok>(forced)
        assertEquals("acc-forced", forced.tokens.accessToken)
        assertEquals(2, calls)

        // Invalid grant clears cache and surfaces InvalidGrant.
        val revoked = session.accessToken("ref-good", forceRefresh = true)
        assertIs<DriveRefreshResult.InvalidGrant>(revoked)
        }
    }

    @Test
    fun aboutMissingLimitMeansUnlimitedAndRevokePostsToken() = runBlocking {
        aboutHandler = {
            200 to """{"user":{"emailAddress":"unlimited@example.com"},"storageQuota":{"usage":"500000000"}}"""
        }
        val client = configuredClient()
        val about = client.getAbout("acc-1")
        assertIs<DriveAboutResult.Ok>(about)
        assertTrue(about.quota.isUnlimited)
        assertNull(about.quota.freeBytes)
        assertTrue(DriveFormatting.formatQuotaSummary(about.quota).contains("Unlimited"))

        assertTrue(client.revokeToken("ref-1"))
        val revokeReq = requests.last()
        assertEquals("POST", revokeReq.method)
        assertEquals("/revoke", revokeReq.path)
        assertTrue(revokeReq.body.contains("token=ref-1"))
    }

    @Test
    fun tokenModelsRedactSecretsInToString() {
        val creds = DriveCredentials("super-secret-refresh-token", "user@example.com")
        val tokens = DriveTokenResponse("super-secret-access", "super-secret-refresh", 3600)
        assertFalse(creds.toString().contains("super-secret"))
        assertFalse(tokens.toString().contains("super-secret"))
    }

    @Test
    fun listsRecordingsAcrossPagesNewestFirstAndAppliesTheKidsRule() = runBlocking {
        server.createContext("/drive/v3/files") { ex ->
            requests += RecordedRequest(ex.requestMethod, ex.requestURI.toString(), ex.requestHeaders.getFirst("Authorization"), "")
            val second = ex.requestURI.query.contains("pageToken=p2")
            val body = if (second) {
                """{"files":[{"id":"b","name":"Late.ts","size":"20","appProperties":{"start":"2000","end":"5000","profile":"kid"}}]}"""
            } else {
                """{"nextPageToken":"p2","files":[{"id":"a","name":"Early.ts","appProperties":{"start":"1000","channel":"One"}}]}"""
            }
            respond(ex, 200 to body)
        }
        val entries = assertIs<DriveListResult.Ok>(configuredClient().listRecordings("tok")).entries
        assertEquals(listOf("b", "a"), entries.map { it.fileId })
        assertEquals("Late", entries[0].title)
        assertEquals(20L, entries[0].sizeBytes)
        assertEquals(1000L, entries[1].endMs)
        assertTrue(requests.all { it.auth == "Bearer tok" })
        assertEquals(listOf("b"), entries.filter { it.isVisibleTo(isKids = true, activeProfileSyncId = "kid") }.map { it.fileId })
        assertTrue(entries.none { it.isVisibleTo(isKids = true, activeProfileSyncId = "") })
        assertEquals(2, entries.count { it.isVisibleTo(isKids = false, activeProfileSyncId = "grown") })
    }

    @Test
    fun deleteTreatsAMissingFileAsDeletedAndReportsAnExpiredSignIn() = runBlocking {
        server.createContext("/drive/v3/files") { ex ->
            requests += RecordedRequest(ex.requestMethod, ex.requestURI.toString(), ex.requestHeaders.getFirst("Authorization"), "")
            val code = when (ex.requestURI.path.substringAfterLast('/')) {
                "gone" -> 404
                "old" -> 401
                "broken" -> 500
                else -> 204
            }
            ex.sendResponseHeaders(code, -1)
            ex.close()
        }
        val client = configuredClient()
        assertEquals(DriveDeleteResult.Ok, client.deleteFile("tok", "f1"))
        assertEquals(DriveDeleteResult.Ok, client.deleteFile("tok", "gone"))
        assertEquals(DriveDeleteResult.Unauthorized, client.deleteFile("tok", "old"))
        assertIs<DriveDeleteResult.Failed>(client.deleteFile("tok", "broken"))
        assertTrue(requests.all { it.method == "DELETE" })
    }

}
