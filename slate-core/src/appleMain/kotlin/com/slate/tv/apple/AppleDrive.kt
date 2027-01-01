package com.slate.tv.apple

import com.slate.tv.data.drive.DriveConfig
import com.slate.tv.data.drive.DriveConnectFlowState
import com.slate.tv.data.drive.DriveConnectOutcome
import com.slate.tv.data.drive.DriveCredentials
import com.slate.tv.data.drive.DriveDeleteResult
import com.slate.tv.data.drive.DriveListResult
import com.slate.tv.data.drive.DriveRecordingEntry
import com.slate.tv.data.drive.DriveRefreshResult
import com.slate.tv.data.drive.GoogleDriveClient
import com.slate.tv.data.drive.GoogleDriveSession
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Where the app keeps the Drive connection (the Keychain). Called from background threads. */
interface AppleDriveStore {
    fun load(): DriveCredentials?
    fun save(credentials: DriveCredentials?)
    fun needsReconnect(): Boolean
    fun setNeedsReconnect(value: Boolean)
}

/** [status]: "not_configured", "disconnected", "connected" or "reconnect". */
data class AppleDriveConnection(val status: String, val email: String)

/** [phase]: "starting", "waiting", "expired", "denied", "failed" or "connected". */
data class AppleDriveConnectState(
    val phase: String,
    val userCode: String = "",
    val verificationUrl: String = "",
    val message: String = "",
    val email: String = "",
)

/** [status]: "loaded", "disconnected", "reconnect", "offline" or "error". */
data class AppleDriveListing(val status: String, val recordings: List<DriveRecordingEntry>)

/**
 * Google Drive for Apple apps: connect, list and delete recordings, and hand out access tokens for playback.
 * The same protocol code as Android. Never logs tokens.
 */
class AppleDrive internal constructor(
    private val config: DriveConfig,
    private val store: AppleDriveStore,
    private val scope: CoroutineScope,
    httpClient: HttpClient,
) {
    private val client = GoogleDriveClient(config, httpClient)
    private val session = GoogleDriveSession(client)
    private var connectJob: Job? = null

    val isConfigured: Boolean get() = config.isConfigured

    fun connection(): AppleDriveConnection {
        if (!isConfigured) return AppleDriveConnection("not_configured", "")
        val credentials = credentials() ?: return AppleDriveConnection("disconnected", "")
        val status = if (store.needsReconnect()) "reconnect" else "connected"
        return AppleDriveConnection(status, credentials.email)
    }

    /**
     * Runs Google's device flow. [onState] is called on a background thread; "connected" arrives after the
     * token is saved.
     */
    fun startConnect(onState: (AppleDriveConnectState) -> Unit) {
        if (!isConfigured) return
        connectJob?.cancel()
        connectJob = scope.launch {
            val outcome = session.connect { state ->
                when (state) {
                    DriveConnectFlowState.Starting -> onState(AppleDriveConnectState("starting"))
                    is DriveConnectFlowState.Waiting -> onState(
                        AppleDriveConnectState("waiting", state.userCode, state.verificationUrl),
                    )
                    DriveConnectFlowState.Expired -> onState(AppleDriveConnectState("expired"))
                    DriveConnectFlowState.Denied -> onState(AppleDriveConnectState("denied"))
                    is DriveConnectFlowState.Failed -> onState(AppleDriveConnectState("failed", message = state.message))
                    is DriveConnectFlowState.Connected, DriveConnectFlowState.Idle -> Unit
                }
            }
            if (outcome is DriveConnectOutcome.Connected) {
                save(outcome.credentials)
                onState(AppleDriveConnectState("connected", email = outcome.credentials.email))
            }
        }
    }

    fun cancelConnect() {
        connectJob?.cancel()
        connectJob = null
    }

    /** Revokes the token with Google and forgets it. The caller then syncs, which removes it everywhere. */
    suspend fun disconnect() {
        val token = credentials()?.refreshToken
        cancelConnect()
        if (token != null) client.revokeToken(token)
        clearLocal()
    }

    /** Forgets the connection on this device only, on SLATE sign-out. */
    suspend fun clearLocal() {
        cancelConnect()
        save(null)
        session.clearCache()
    }

    /** A valid access token, or null if disconnected, offline or needing reconnect. */
    suspend fun accessToken(forceRefresh: Boolean): String? {
        if (!isConfigured) return null
        val credentials = credentials() ?: return null
        return when (val result = session.accessToken(credentials.refreshToken, forceRefresh)) {
            is DriveRefreshResult.Ok -> result.tokens.accessToken.also { store.setNeedsReconnect(false) }
            DriveRefreshResult.InvalidGrant -> {
                store.setNeedsReconnect(true)
                null
            }
            is DriveRefreshResult.Failed -> null
        }
    }

    /** `files/{id}?alt=media`: needs the Authorization header. */
    fun mediaUrl(fileId: String): String = "${config.apiBaseUrl.trimEnd('/')}/drive/v3/files/$fileId?alt=media"

    /** Deletes the file from Drive for good. Returns null on success, else what to tell the viewer. */
    suspend fun delete(fileId: String): String? {
        var token = accessToken(false) ?: return deleteProblem()
        var result = client.deleteFile(token, fileId)
        if (result == DriveDeleteResult.Unauthorized) {
            token = accessToken(true) ?: return deleteProblem()
            result = client.deleteFile(token, fileId)
        }
        return if (result == DriveDeleteResult.Ok) null else deleteProblem()
    }

    private fun deleteProblem(): String = if (store.needsReconnect()) {
        "Reconnect Google Drive to delete this recording."
    } else {
        "Couldn't delete it from Google Drive. Check the connection and try again."
    }

    internal suspend fun list(isKids: Boolean, profileSyncId: String): AppleDriveListing {
        fun empty(status: String) = AppleDriveListing(status, emptyList())
        if (!isConfigured || credentials() == null) return empty("disconnected")
        // No token and no rejection means Google couldn't be reached
        fun noToken() = empty(if (store.needsReconnect()) "reconnect" else "offline")
        var token = accessToken(false) ?: return noToken()
        var result = client.listRecordings(token)
        if (result == DriveListResult.Unauthorized) {
            token = accessToken(true) ?: return noToken()
            result = client.listRecordings(token)
        }
        return when (result) {
            is DriveListResult.Ok -> AppleDriveListing(
                "loaded",
                result.entries.filter { it.isVisibleTo(isKids, profileSyncId) },
            )
            DriveListResult.Unauthorized -> empty("reconnect")
            is DriveListResult.Failed -> empty(if (result.error == "network_error") "offline" else "error")
        }
    }

    internal fun credentials(): DriveCredentials? = store.load()?.takeIf { it.refreshToken.isNotBlank() }

    internal suspend fun applySynced(credentials: DriveCredentials?) {
        val previous = this.credentials()?.refreshToken
        save(credentials)
        if (previous != credentials?.refreshToken) session.clearCache()
    }

    private fun save(credentials: DriveCredentials?) {
        store.save(credentials)
        store.setNeedsReconnect(false)
    }
}
