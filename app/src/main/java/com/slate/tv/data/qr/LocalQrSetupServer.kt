package com.slate.tv.data.qr

import android.content.Context
import android.graphics.Bitmap
import android.provider.Settings
import com.slate.tv.data.remote.LocalQrSetupServer as RemoteQrSetupServer
import com.slate.tv.data.remote.PinReset
import com.slate.tv.data.remote.PlaylistSetupSubmission
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.data.source.MediaSourceAdapter
import com.slate.tv.domain.DvrSmbConfig
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SlateRepositoryContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The Wi-Fi setup server as the app uses it. Run it only while a setup, backup or restore screen is
 * open: every [start] issues a new access code and [stop] closes the port.
 */
class LocalQrSetupServer(
    context: Context,
    private val repository: SlateRepositoryContract,
    private val port: Int = RemoteQrSetupServer.DEFAULT_PORT,
    /** Personal sources the phone page offers a tab for. */
    private val sourceAdapters: List<MediaSourceAdapter> = emptyList(),
    /** Returns why a new playlist may not be added (plan limit), or null. */
    private val refusePlaylist: suspend (PlaylistSetupSubmission) -> String? = { null },
    /** Tests and saves an SMB/LAN recording folder sent from the phone setup page. */
    private val onSmbSubmitted: suspend (DvrSmbConfig) -> Result<String> = {
        Result.failure(IllegalStateException("Network folder recording is not configured."))
    },
) {
    private val defaultMac: String = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
    }.getOrDefault("").let { StalkerClient.defaultVirtualMac(it) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var delegate: RemoteQrSetupServer? = null
    private var pinned = false
    private var resettingId: Long? = null

    private val _pinResets = MutableSharedFlow<Long>()
    /** Ids of profiles whose PIN was just replaced from the phone. */
    val pinResets: SharedFlow<Long> = _pinResets.asSharedFlow()

    private val _url = MutableStateFlow<String?>(null)
    /** The address to show and put in the QR code; null while the server is stopped. */
    val url: StateFlow<String?> = _url.asStateFlow()

    /** The address without the access code, safe to show before the server has started. */
    val baseUrl: String get() = "http://${RemoteQrSetupServer.findLocalIpv4Address() ?: "127.0.0.1"}:$port/"

    /**
     * Starts (or keeps) the server and returns its address, null when the port is unavailable.
     * With [resetPinOf] it serves nothing but the page that replaces that profile's PIN.
     * [fixedCode] is for the debug-build test hook: the server then ignores [stop].
     */
    @Synchronized
    fun start(fixedCode: String? = null, resetPinOf: ProfileModel? = null): String? {
        if (delegate != null && resettingId == resetPinOf?.id && (fixedCode == null || delegate?.accessCode == fixedCode)) return _url.value
        close()
        val server = RemoteQrSetupServer(
            port = port,
            accessCode = fixedCode ?: RemoteQrSetupServer.newAccessCode(),
            onBackupRequested = { passphrase ->
                runCatching {
                    val payload = repository.exportEncryptedBackup(passphrase)
                    require(payload.isNotBlank()) { "Encrypted backup export produced an empty payload." }
                    payload
                }
            },
            onRestoreRequested = { payload, passphrase ->
                runCatching {
                    val restored = repository.importEncryptedBackup(payload, passphrase)
                    if (restored) scope.launch { repository.syncAll(forceSnapshotRefresh = false) }
                    restored
                }
            },
            refusePlaylist = refusePlaylist,
            onSmbSubmitted = onSmbSubmitted,
            defaultMac = defaultMac,
            sourceAdapters = sourceAdapters,
            pinReset = resetPinOf?.let { profile ->
                PinReset(profile.name) { secret, newPin ->
                    repository.resetProfilePin(profile.id, secret, newPin).also { problem ->
                        if (problem == null) {
                            scope.launch {
                                // The screen closes the server on this, so let the phone get its answer first
                                delay(1_000)
                                _pinResets.emit(profile.id)
                            }
                        }
                    }
                }
            },
        ) { submission -> save(submission) }
        return runCatching {
            server.start(fi.iki.elonen.NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            delegate = server
            pinned = fixedCode != null
            resettingId = resetPinOf?.id
            server.setupUrl.also { _url.value = it }
        }.getOrNull()
    }

    @Synchronized
    fun stop() {
        if (!pinned) close()
    }

    /** Also closes a server pinned by the test hook. */
    @Synchronized
    fun close() {
        delegate?.stop()
        delegate = null
        pinned = false
        resettingId = null
        _url.value = null
    }

    fun createQrBitmap(sizePx: Int = 512): Bitmap = RemoteQrSetupServer.generateQrBitmap(url.value ?: baseUrl, sizePx)

    private fun save(submission: PlaylistSetupSubmission) {
        scope.launch {
            val saved = runCatching {
                when (submission) {
                    is PlaylistSetupSubmission.Xtream -> repository.saveXtreamPlaylist(
                        name = submission.name,
                        host = submission.host,
                        username = submission.username,
                        password = submission.password,
                        preferredLanguage = submission.preferredLanguage,
                    )
                    is PlaylistSetupSubmission.M3u -> repository.saveM3uPlaylist(
                        name = submission.name,
                        m3uUrl = submission.m3uUrl,
                        xmltvUrl = submission.xmltvUrl,
                        preferredLanguage = submission.preferredLanguage,
                    )
                    is PlaylistSetupSubmission.Stalker -> repository.saveStalkerPlaylist(
                        name = submission.name,
                        portalUrl = submission.portalUrl,
                        macAddress = submission.macAddress,
                        xmltvUrl = submission.xmltvUrl,
                        preferredLanguage = submission.preferredLanguage,
                    )
                    is PlaylistSetupSubmission.Source -> repository.saveSourcePlaylist(
                        protocol = submission.protocol,
                        name = submission.name,
                        fields = submission.fields,
                        preferredLanguage = submission.preferredLanguage,
                    )
                }
            }
            if (saved.isSuccess) repository.syncAll(forceSnapshotRefresh = false)
        }
    }
}
