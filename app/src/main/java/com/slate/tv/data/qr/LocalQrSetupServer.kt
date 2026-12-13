package com.slate.tv.data.qr

import android.content.Context
import android.graphics.Bitmap
import com.slate.tv.data.remote.LocalQrSetupServer as RemoteQrSetupServer
import com.slate.tv.data.remote.PlaylistSetupSubmission
import com.slate.tv.domain.SlateRepositoryContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Application-wired QR setup and Wi-Fi backup/restore HTTP server adapter under `com.slate.tv.data.qr`.
 * Delegates HTTP serving and QR generation to `com.slate.tv.data.remote.LocalQrSetupServer`
 * and persists submitted credentials or encrypted backups directly via `SlateRepositoryContract`.
 */
class LocalQrSetupServer(
    @Suppress("UNUSED_PARAMETER") context: Context,
    private val repository: SlateRepositoryContract,
    private val port: Int = RemoteQrSetupServer.DEFAULT_PORT,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val delegate = RemoteQrSetupServer(
        port = port,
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
                if (restored) {
                    scope.launch {
                        repository.syncAll(forceSnapshotRefresh = false)
                    }
                }
                restored
            }
        },
    ) { submission ->
        scope.launch {
            when (submission) {
                is PlaylistSetupSubmission.Xtream -> {
                    repository.saveXtreamPlaylist(
                        name = submission.name,
                        host = submission.host,
                        username = submission.username,
                        password = submission.password,
                        preferredLanguage = submission.preferredLanguage,
                    )
                }
                is PlaylistSetupSubmission.M3u -> {
                    repository.saveM3uPlaylist(
                        name = submission.name,
                        m3uUrl = submission.m3uUrl,
                        xmltvUrl = submission.xmltvUrl,
                        preferredLanguage = submission.preferredLanguage,
                    )
                }
            }
            repository.syncAll(forceSnapshotRefresh = false)
        }
    }

    val setupUrl: String
        get() = delegate.setupUrl

    fun start() {
        delegate.start(fi.iki.elonen.NanoHTTPD.SOCKET_READ_TIMEOUT, false)
    }

    fun stop() {
        delegate.stop()
        scope.cancel()
    }

    fun createQrBitmap(sizePx: Int = 512): Bitmap {
        return RemoteQrSetupServer.generateQrBitmap(setupUrl, sizePx)
    }
}
