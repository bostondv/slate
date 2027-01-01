package com.slate.tv.data.drive

import com.slate.tv.core.asKtor
import com.slate.tv.data.cloud.SecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Android repository managing Google Drive OAuth connection, secure token storage,
 * quota refresh, disconnect (with revoke + sync tombstone), and sign-out cleanup.
 */
class GoogleDriveRepository(
    val config: DriveConfig,
    private val secrets: SecretStore,
    private val scope: CoroutineScope,
    httpClient: OkHttpClient,
    private val client: GoogleDriveClient = GoogleDriveClient(config, httpClient.asKtor()),
    private val clock: () -> Long = System::currentTimeMillis,
    private val onChanged: () -> Unit = {},
) {
    private val session = GoogleDriveSession(client, clock)
    private var connectJob: Job? = null

    val isConfigured: Boolean get() = config.isConfigured

    private val _connection = MutableStateFlow(loadConnectionState())
    val connection: StateFlow<DriveConnectionState> = _connection.asStateFlow()

    private val _connectFlow = MutableStateFlow<DriveConnectFlowState>(DriveConnectFlowState.Idle)
    val connectFlow: StateFlow<DriveConnectFlowState> = _connectFlow.asStateFlow()

    fun storedCredentials(): DriveCredentials? {
        val token = secrets.get(SECRET_REFRESH_TOKEN)?.takeIf { it.isNotBlank() } ?: return null
        val email = secrets.get(SECRET_EMAIL).orEmpty()
        return DriveCredentials(refreshToken = token, email = email)
    }

    fun startConnect() {
        if (!isConfigured) return
        connectJob?.cancel()
        connectJob = scope.launch {
            try {
                when (val outcome = session.connect { _connectFlow.value = it }) {
                    is DriveConnectOutcome.Connected -> {
                        saveCredentials(outcome.credentials)
                        _connection.value = DriveConnectionState.Connected(
                            email = outcome.credentials.email,
                            quota = outcome.quota,
                        )
                        onChanged()
                    }
                    DriveConnectOutcome.Expired,
                    DriveConnectOutcome.Denied,
                    is DriveConnectOutcome.Failed,
                    -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _connectFlow.value = DriveConnectFlowState.Failed("Could not connect Google Drive. Try again.")
            }
        }
    }

    fun cancelConnect() {
        connectJob?.cancel()
        connectJob = null
        _connectFlow.value = DriveConnectFlowState.Idle
    }

    fun dismissConnectFlow() {
        connectJob?.cancel()
        connectJob = null
        _connectFlow.value = DriveConnectFlowState.Idle
    }

    /** Refreshes the account email and storage quota from `about.get`. */
    suspend fun refreshQuota() {
        if (!isConfigured) return
        val creds = storedCredentials() ?: run {
            _connection.value = DriveConnectionState.Disconnected
            return
        }
        val token = when (val refreshed = session.accessToken(creds.refreshToken)) {
            is DriveRefreshResult.Ok -> refreshed.tokens.accessToken
            DriveRefreshResult.InvalidGrant -> {
                markNeedsReconnect(creds.email)
                return
            }
            is DriveRefreshResult.Failed -> return
        }
        when (val about = client.getAbout(token)) {
            is DriveAboutResult.Ok -> {
                val email = about.email.ifBlank { creds.email }
                if (email != creds.email) {
                    secrets.put(SECRET_EMAIL, email)
                }
                secrets.put(SECRET_NEEDS_RECONNECT, null)
                _connection.value = DriveConnectionState.Connected(email = email, quota = about.quota)
            }
            DriveAboutResult.Unauthorized -> {
                val retry = session.accessToken(creds.refreshToken, forceRefresh = true)
                when (retry) {
                    DriveRefreshResult.InvalidGrant -> markNeedsReconnect(creds.email)
                    is DriveRefreshResult.Ok -> {
                        val aboutRetry = client.getAbout(retry.tokens.accessToken)
                        if (aboutRetry is DriveAboutResult.Ok) {
                            val email = aboutRetry.email.ifBlank { creds.email }
                            if (email != creds.email) secrets.put(SECRET_EMAIL, email)
                            secrets.put(SECRET_NEEDS_RECONNECT, null)
                            _connection.value = DriveConnectionState.Connected(email = email, quota = aboutRetry.quota)
                        }
                    }
                    is DriveRefreshResult.Failed -> Unit
                }
            }
            is DriveAboutResult.Failed -> Unit
        }
    }

    /** Disconnects Google Drive, revokes the token with Google, and notifies sync to remove it everywhere. */
    suspend fun disconnect() {
        cancelConnect()
        val token = secrets.get(SECRET_REFRESH_TOKEN)?.takeIf { it.isNotBlank() }
        if (token != null) {
            runCatching { client.revokeToken(token) }
        }
        clearLocal()
        onChanged()
    }

    /** Removes local Drive credentials on SLATE sign-out without revoking or syncing a tombstone. */
    suspend fun clearLocal() {
        cancelConnect()
        secrets.put(SECRET_REFRESH_TOKEN, null)
        secrets.put(SECRET_EMAIL, null)
        secrets.put(SECRET_NEEDS_RECONNECT, null)
        session.clearCache()
        _connection.value = if (isConfigured) DriveConnectionState.Disconnected else DriveConnectionState.NotConfigured
    }

    /** Applies a Drive connection arriving from Premium sync (or null for a disconnect tombstone). */
    suspend fun applySyncedCredentials(credentials: DriveCredentials?) {
        if (credentials == null) {
            secrets.put(SECRET_REFRESH_TOKEN, null)
            secrets.put(SECRET_EMAIL, null)
            secrets.put(SECRET_NEEDS_RECONNECT, null)
            session.clearCache()
            _connection.value = if (isConfigured) DriveConnectionState.Disconnected else DriveConnectionState.NotConfigured
            return
        }
        val previous = storedCredentials()
        saveCredentials(credentials)
        if (previous?.refreshToken != credentials.refreshToken) {
            session.clearCache()
        }
        if (isConfigured) {
            _connection.value = DriveConnectionState.Connected(email = credentials.email, quota = null)
            scope.launch { refreshQuota() }
        }
    }

    /** Current valid access token, or null if disconnected or needing reconnect. */
    suspend fun accessToken(forceRefresh: Boolean = false): String? {
        if (!isConfigured) return null
        val creds = storedCredentials() ?: return null
        return when (val result = session.accessToken(creds.refreshToken, forceRefresh)) {
            is DriveRefreshResult.Ok -> result.tokens.accessToken
            DriveRefreshResult.InvalidGrant -> {
                markNeedsReconnect(creds.email)
                null
            }
            is DriveRefreshResult.Failed -> null
        }
    }

    private fun saveCredentials(credentials: DriveCredentials) {
        secrets.put(SECRET_REFRESH_TOKEN, credentials.refreshToken)
        secrets.put(SECRET_EMAIL, credentials.email)
        secrets.put(SECRET_NEEDS_RECONNECT, null)
    }

    private fun markNeedsReconnect(email: String) {
        secrets.put(SECRET_NEEDS_RECONNECT, "1")
        _connection.value = DriveConnectionState.NeedsReconnect(email)
    }

    private fun loadConnectionState(): DriveConnectionState {
        if (!isConfigured) return DriveConnectionState.NotConfigured
        val creds = storedCredentials() ?: return DriveConnectionState.Disconnected
        return if (secrets.get(SECRET_NEEDS_RECONNECT) == "1") {
            DriveConnectionState.NeedsReconnect(creds.email)
        } else {
            DriveConnectionState.Connected(email = creds.email, quota = null)
        }
    }

    companion object {
        const val SECRET_REFRESH_TOKEN = "drive_refresh_token"
        const val SECRET_EMAIL = "drive_email"
        const val SECRET_NEEDS_RECONNECT = "drive_needs_reconnect"
    }
}
