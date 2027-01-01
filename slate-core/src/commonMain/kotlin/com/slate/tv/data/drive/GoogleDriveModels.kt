package com.slate.tv.data.drive

import com.slate.tv.domain.DvrFormatting

/** OAuth client configuration for Google's limited-input device flow (`drive.file` scope only). */
data class DriveConfig(
    val clientId: String,
    val clientSecret: String,
    val oauthBaseUrl: String = DEFAULT_OAUTH_BASE_URL,
    val apiBaseUrl: String = DEFAULT_API_BASE_URL,
) {
    val isConfigured: Boolean get() = clientId.isNotBlank() && clientSecret.isNotBlank()

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        const val DEVICE_CODE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        const val DEFAULT_OAUTH_BASE_URL = "https://oauth2.googleapis.com"
        const val DEFAULT_API_BASE_URL = "https://www.googleapis.com"
    }
}

/** Persisted and synced credentials for a connected Google Drive account. */
data class DriveCredentials(
    val refreshToken: String,
    val email: String,
) {
    // Never leak tokens into logs or crash reports.
    override fun toString(): String = "DriveCredentials(email=$email, refreshToken=<redacted>)"
}

/** Storage quota returned by Google Drive `about.get`. A null [limitBytes] means Unlimited. */
data class DriveStorageQuota(
    val usageBytes: Long,
    val limitBytes: Long?,
) {
    val isUnlimited: Boolean get() = limitBytes == null
    val freeBytes: Long? get() = limitBytes?.let { (it - usageBytes).coerceAtLeast(0L) }
}

data class DriveDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresInSec: Int,
    val intervalSec: Int,
)

data class DriveTokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    val expiresInSec: Int,
) {
    override fun toString(): String =
        "DriveTokenResponse(accessToken=<redacted>, refreshToken=${if (refreshToken != null) "<redacted>" else "null"}, expiresInSec=$expiresInSec)"
}

sealed interface DriveDeviceCodeResult {
    data class Ok(val code: DriveDeviceCode) : DriveDeviceCodeResult
    data class Failed(val error: String) : DriveDeviceCodeResult
}

sealed interface DrivePollResult {
    data object Pending : DrivePollResult
    data object SlowDown : DrivePollResult
    data class Authorized(val tokens: DriveTokenResponse) : DrivePollResult
    data object Expired : DrivePollResult
    data object Denied : DrivePollResult
    data class Failed(val error: String) : DrivePollResult
}

sealed interface DriveRefreshResult {
    data class Ok(val tokens: DriveTokenResponse) : DriveRefreshResult
    data object InvalidGrant : DriveRefreshResult
    data class Failed(val error: String) : DriveRefreshResult
}

sealed interface DriveAboutResult {
    data class Ok(val email: String, val quota: DriveStorageQuota) : DriveAboutResult
    data object Unauthorized : DriveAboutResult
    data class Failed(val error: String) : DriveAboutResult
}

sealed interface DriveListResult {
    data class Ok(val entries: List<DriveRecordingEntry>) : DriveListResult
    data object Unauthorized : DriveListResult
    data class Failed(val error: String) : DriveListResult
}

sealed interface DriveDeleteResult {
    data object Ok : DriveDeleteResult
    data object Unauthorized : DriveDeleteResult
    data class Failed(val error: String) : DriveDeleteResult
}

sealed interface DriveConnectionState {
    data object NotConfigured : DriveConnectionState
    data object Disconnected : DriveConnectionState
    data class Connected(
        val email: String,
        val quota: DriveStorageQuota? = null,
    ) : DriveConnectionState
    data class NeedsReconnect(val email: String) : DriveConnectionState
}

sealed interface DriveConnectFlowState {
    data object Idle : DriveConnectFlowState
    data object Starting : DriveConnectFlowState
    data class Waiting(
        val userCode: String,
        val verificationUrl: String,
        val expiresAtMs: Long,
    ) : DriveConnectFlowState
    data object Expired : DriveConnectFlowState
    data object Denied : DriveConnectFlowState
    data class Failed(val message: String) : DriveConnectFlowState
    data class Connected(val email: String) : DriveConnectFlowState
}

object DriveFormatting {
    fun formatQuotaSummary(quota: DriveStorageQuota): String {
        val used = "${DvrFormatting.formatBytes(quota.usageBytes)} used"
        val free = quota.freeBytes?.let { "${DvrFormatting.formatBytes(it)} free" } ?: "Unlimited"
        return "$used · $free"
    }

    fun formatConnectionValue(state: DriveConnectionState): String = when (state) {
        DriveConnectionState.NotConfigured -> ""
        DriveConnectionState.Disconnected -> "Not connected"
        is DriveConnectionState.NeedsReconnect -> "Reconnect Google Drive"
        is DriveConnectionState.Connected -> when {
            state.email.isNotBlank() -> state.email
            else -> "Connected"
        }
    }
}
