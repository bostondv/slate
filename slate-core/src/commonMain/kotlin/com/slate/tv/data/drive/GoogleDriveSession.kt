package com.slate.tv.data.drive

import com.slate.tv.platform.currentTimeMillis
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface DriveConnectOutcome {
    data class Connected(val credentials: DriveCredentials, val quota: DriveStorageQuota?) : DriveConnectOutcome
    data object Expired : DriveConnectOutcome
    data object Denied : DriveConnectOutcome
    data class Failed(val message: String) : DriveConnectOutcome
}

/**
 * Shared device-flow orchestrator and access-token cache for Google Drive.
 * Android and Apple UI layers collect or observe state from this helper.
 */
class GoogleDriveSession(
    private val client: GoogleDriveClient,
    private val clock: () -> Long = ::currentTimeMillis,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) {
    private val tokenLock = Mutex()
    private var cachedAccessToken: String? = null
    private var cachedExpiresAtMs: Long = 0L
    private var cachedForRefreshToken: String? = null

    /**
     * Runs Google's limited-input device flow from requesting the code through polling to `about.get`.
     * Reports progress to [onState]. Handles `slow_down` (+5s interval), expiry, and denial.
     */
    suspend fun connect(onState: (DriveConnectFlowState) -> Unit): DriveConnectOutcome {
        onState(DriveConnectFlowState.Starting)
        val started = when (val result = client.requestDeviceCode()) {
            is DriveDeviceCodeResult.Ok -> result.code
            is DriveDeviceCodeResult.Failed -> {
                val msg = if (result.error == "network_error") {
                    "Couldn't reach Google. Check your connection and try again."
                } else {
                    "Google Drive sign-in is not available right now. Try again later."
                }
                onState(DriveConnectFlowState.Failed(msg))
                return DriveConnectOutcome.Failed(msg)
            }
        }
        val expiresAtMs = clock() + started.expiresInSec * 1_000L
        var intervalMs = started.intervalSec * 1_000L
        onState(
            DriveConnectFlowState.Waiting(
                userCode = started.userCode,
                verificationUrl = started.verificationUrl,
                expiresAtMs = expiresAtMs,
            ),
        )

        while (clock() < expiresAtMs) {
            sleeper(intervalMs)
            when (val poll = client.pollDeviceToken(started.deviceCode)) {
                DrivePollResult.Pending -> Unit
                DrivePollResult.SlowDown -> intervalMs += SLOW_DOWN_INCREMENT_MS
                DrivePollResult.Expired -> {
                    onState(DriveConnectFlowState.Expired)
                    return DriveConnectOutcome.Expired
                }
                DrivePollResult.Denied -> {
                    onState(DriveConnectFlowState.Denied)
                    return DriveConnectOutcome.Denied
                }
                is DrivePollResult.Failed -> {
                    // Transient network errors during polling are retried until the code expires.
                    if (poll.error == "network_error") continue
                    val msg = "Could not finish connecting Google Drive. Try again."
                    onState(DriveConnectFlowState.Failed(msg))
                    return DriveConnectOutcome.Failed(msg)
                }
                is DrivePollResult.Authorized -> {
                    val refreshToken = poll.tokens.refreshToken
                    if (refreshToken.isNullOrBlank()) {
                        val msg = "Google didn't return a reusable sign-in. Try connecting again."
                        onState(DriveConnectFlowState.Failed(msg))
                        return DriveConnectOutcome.Failed(msg)
                    }
                    cacheToken(refreshToken, poll.tokens.accessToken, poll.tokens.expiresInSec)
                    val about = client.getAbout(poll.tokens.accessToken)
                    val email = (about as? DriveAboutResult.Ok)?.email.orEmpty()
                    val quota = (about as? DriveAboutResult.Ok)?.quota
                    val credentials = DriveCredentials(refreshToken = refreshToken, email = email)
                    onState(DriveConnectFlowState.Connected(email))
                    return DriveConnectOutcome.Connected(credentials, quota)
                }
            }
        }
        onState(DriveConnectFlowState.Expired)
        return DriveConnectOutcome.Expired
    }

    /** Returns a valid access token for [refreshToken], refreshing if expired or when [forceRefresh] is true. */
    suspend fun accessToken(refreshToken: String, forceRefresh: Boolean = false): DriveRefreshResult =
        tokenLock.withLock {
            val now = clock()
            val cached = cachedAccessToken
            if (!forceRefresh && cached != null && cachedForRefreshToken == refreshToken && now + EXPIRY_SKEW_MS < cachedExpiresAtMs) {
                return@withLock DriveRefreshResult.Ok(
                    DriveTokenResponse(
                        accessToken = cached,
                        refreshToken = null,
                        expiresInSec = ((cachedExpiresAtMs - now) / 1_000L).toInt().coerceAtLeast(1),
                    ),
                )
            }
            when (val result = client.refreshAccessToken(refreshToken)) {
                is DriveRefreshResult.Ok -> {
                    cachedAccessToken = result.tokens.accessToken
                    cachedExpiresAtMs = clock() + result.tokens.expiresInSec * 1_000L
                    cachedForRefreshToken = refreshToken
                    result
                }
                DriveRefreshResult.InvalidGrant -> {
                    clearCacheLocked()
                    result
                }
                is DriveRefreshResult.Failed -> result
            }
        }

    suspend fun clearCache() = tokenLock.withLock { clearCacheLocked() }

    private fun clearCacheLocked() {
        cachedAccessToken = null
        cachedExpiresAtMs = 0L
        cachedForRefreshToken = null
    }

    private suspend fun cacheToken(refreshToken: String, accessToken: String, expiresInSec: Int) = tokenLock.withLock {
        cachedAccessToken = accessToken
        cachedExpiresAtMs = clock() + expiresInSec * 1_000L
        cachedForRefreshToken = refreshToken
    }

    private companion object {
        const val SLOW_DOWN_INCREMENT_MS = 5_000L
        const val EXPIRY_SKEW_MS = 60_000L
    }
}
