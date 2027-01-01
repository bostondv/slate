package com.slate.tv.data.drive

import com.slate.tv.core.JSONObject
import com.slate.tv.core.ioDispatcher
import com.slate.tv.core.platformHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Parameters
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.formUrlEncode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * HTTP client for Google's OAuth 2.0 limited-input device flow and Drive `about.get` endpoint.
 * Lives in `:slate-core` so Android and Apple share the exact same protocol handling.
 * Never logs access tokens, refresh tokens, or client secrets.
 */
class GoogleDriveClient(
    private val config: DriveConfig,
    private val httpClient: HttpClient = platformHttpClient(10_000, 20_000, 30_000),
) {
    private val oauthBase get() = config.oauthBaseUrl.trimEnd('/')
    private val apiBase get() = config.apiBaseUrl.trimEnd('/')

    suspend fun requestDeviceCode(): DriveDeviceCodeResult = withContext(ioDispatcher) {
        if (!config.isConfigured) return@withContext DriveDeviceCodeResult.Failed("not_configured")
        try {
            val response = httpClient.post("$oauthBase/device/code") {
                setFormBody(
                    "client_id" to config.clientId,
                    "scope" to DriveConfig.DRIVE_FILE_SCOPE,
                )
            }
            val json = parseJson(response.bodyAsText())
            if (response.status.value !in 200..299) {
                return@withContext DriveDeviceCodeResult.Failed(
                    json.optString("error").ifBlank { "http_${response.status.value}" },
                )
            }
            val deviceCode = json.optString("device_code")
            val userCode = json.optString("user_code")
            val verificationUrl = json.optString("verification_url").ifBlank {
                json.optString("verification_uri")
            }
            if (deviceCode.isBlank() || userCode.isBlank() || verificationUrl.isBlank()) {
                return@withContext DriveDeviceCodeResult.Failed("invalid_response")
            }
            DriveDeviceCodeResult.Ok(
                DriveDeviceCode(
                    deviceCode = deviceCode,
                    userCode = userCode,
                    verificationUrl = verificationUrl,
                    expiresInSec = json.optInt("expires_in", 1800).coerceAtLeast(1),
                    intervalSec = json.optInt("interval", 5).coerceAtLeast(1),
                ),
            )
        } catch (_: Exception) {
            DriveDeviceCodeResult.Failed("network_error")
        }
    }

    suspend fun pollDeviceToken(deviceCode: String): DrivePollResult = withContext(ioDispatcher) {
        if (!config.isConfigured) return@withContext DrivePollResult.Failed("not_configured")
        try {
            val response = httpClient.post("$oauthBase/token") {
                setFormBody(
                    "client_id" to config.clientId,
                    "client_secret" to config.clientSecret,
                    "device_code" to deviceCode,
                    "grant_type" to DriveConfig.DEVICE_CODE_GRANT_TYPE,
                )
            }
            val json = parseJson(response.bodyAsText())
            if (response.status.value in 200..299) {
                val accessToken = json.optString("access_token")
                if (accessToken.isBlank()) return@withContext DrivePollResult.Failed("missing_access_token")
                return@withContext DrivePollResult.Authorized(
                    DriveTokenResponse(
                        accessToken = accessToken,
                        refreshToken = json.optString("refresh_token").ifBlank { null },
                        expiresInSec = json.optInt("expires_in", 3600).coerceAtLeast(1),
                    ),
                )
            }
            when (val error = json.optString("error")) {
                "authorization_pending" -> DrivePollResult.Pending
                "slow_down" -> DrivePollResult.SlowDown
                "expired_token" -> DrivePollResult.Expired
                "access_denied" -> DrivePollResult.Denied
                else -> DrivePollResult.Failed(error.ifBlank { "http_${response.status.value}" })
            }
        } catch (_: Exception) {
            DrivePollResult.Failed("network_error")
        }
    }

    suspend fun refreshAccessToken(refreshToken: String): DriveRefreshResult = withContext(ioDispatcher) {
        if (!config.isConfigured) return@withContext DriveRefreshResult.Failed("not_configured")
        try {
            val response = httpClient.post("$oauthBase/token") {
                setFormBody(
                    "client_id" to config.clientId,
                    "client_secret" to config.clientSecret,
                    "refresh_token" to refreshToken,
                    "grant_type" to "refresh_token",
                )
            }
            val json = parseJson(response.bodyAsText())
            if (response.status.value in 200..299) {
                val accessToken = json.optString("access_token")
                if (accessToken.isBlank()) return@withContext DriveRefreshResult.Failed("missing_access_token")
                return@withContext DriveRefreshResult.Ok(
                    DriveTokenResponse(
                        accessToken = accessToken,
                        refreshToken = json.optString("refresh_token").ifBlank { null },
                        expiresInSec = json.optInt("expires_in", 3600).coerceAtLeast(1),
                    ),
                )
            }
            when (val error = json.optString("error")) {
                "invalid_grant" -> DriveRefreshResult.InvalidGrant
                else -> DriveRefreshResult.Failed(error.ifBlank { "http_${response.status.value}" })
            }
        } catch (_: Exception) {
            DriveRefreshResult.Failed("network_error")
        }
    }

    suspend fun revokeToken(token: String): Boolean = withContext(ioDispatcher) {
        try {
            val response = httpClient.post("$oauthBase/revoke") {
                setFormBody("token" to token)
            }
            response.status.value in 200..299
        } catch (_: Exception) {
            false
        }
    }

    suspend fun getAbout(accessToken: String): DriveAboutResult = withContext(ioDispatcher) {
        try {
            val response = httpClient.get("$apiBase/drive/v3/about?fields=user(emailAddress),storageQuota(limit,usage)") {
                header("Authorization", "Bearer $accessToken")
            }
            if (response.status.value == 401) return@withContext DriveAboutResult.Unauthorized
            val json = parseJson(response.bodyAsText())
            if (response.status.value !in 200..299) {
                return@withContext DriveAboutResult.Failed(
                    json.optJSONObject("error")?.optString("message").orEmpty()
                        .ifBlank { "http_${response.status.value}" },
                )
            }
            val email = json.optJSONObject("user")?.optString("emailAddress").orEmpty()
            val quotaJson = json.optJSONObject("storageQuota")
            val usageBytes = parseLongField(quotaJson, "usage") ?: 0L
            // A missing or empty limit means Unlimited (e.g. Workspace / Enterprise accounts).
            val limitBytes = parseLongField(quotaJson, "limit")?.takeIf { it > 0L }
            DriveAboutResult.Ok(
                email = email,
                quota = DriveStorageQuota(
                    usageBytes = usageBytes.coerceAtLeast(0L),
                    limitBytes = limitBytes,
                ),
            )
        } catch (_: Exception) {
            DriveAboutResult.Failed("network_error")
        }
    }

    /** Every finished SLATE recording in Drive, newest first as Drive returns no order of its own. */
    suspend fun listRecordings(accessToken: String): DriveListResult = withContext(ioDispatcher) {
        try {
            val entries = ArrayList<DriveRecordingEntry>()
            var pageToken: String? = null
            do {
                val response = httpClient.get("$apiBase/drive/v3/files") {
                    header("Authorization", "Bearer $accessToken")
                    parameter("q", DriveRecordingList.QUERY)
                    parameter("fields", DriveRecordingList.FIELDS)
                    parameter("pageSize", "100")
                    pageToken?.let { parameter("pageToken", it) }
                }
                if (response.status.value == 401) return@withContext DriveListResult.Unauthorized
                if (response.status.value !in 200..299) {
                    return@withContext DriveListResult.Failed("http_${response.status.value}")
                }
                val page = DriveRecordingList.parse(response.bodyAsText())
                entries += page.entries
                pageToken = page.nextPageToken
            } while (pageToken != null)
            DriveListResult.Ok(entries.sortedByDescending { it.startMs })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            DriveListResult.Failed("network_error")
        }
    }

    /** Deletes for good, freeing the space. A file already gone counts as deleted. */
    suspend fun deleteFile(accessToken: String, fileId: String): DriveDeleteResult = withContext(ioDispatcher) {
        try {
            val response = httpClient.delete("$apiBase/drive/v3/files/$fileId") {
                header("Authorization", "Bearer $accessToken")
            }
            when (val code = response.status.value) {
                401 -> DriveDeleteResult.Unauthorized
                404, in 200..299 -> DriveDeleteResult.Ok
                else -> DriveDeleteResult.Failed("http_$code")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            DriveDeleteResult.Failed("network_error")
        }
    }

    private fun io.ktor.client.request.HttpRequestBuilder.setFormBody(vararg pairs: Pair<String, String>) {
        val encoded = Parameters.build {
            for ((k, v) in pairs) append(k, v)
        }.formUrlEncode()
        setBody(ByteArrayContent(encoded.encodeToByteArray(), ContentType.Application.FormUrlEncoded))
    }

    private fun parseJson(text: String): JSONObject =
        runCatching { JSONObject(text) }.getOrDefault(JSONObject())

    private fun parseLongField(json: JSONObject?, key: String): Long? {
        if (json == null || !json.has(key) || json.isNull(key)) return null
        val raw = json.optString(key).trim()
        if (raw.isEmpty()) return null
        return raw.toLongOrNull()
    }
}
