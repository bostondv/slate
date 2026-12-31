package com.slate.tv.ui.touch

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.viewModelScope
import com.slate.tv.SlateApp
import com.slate.tv.data.remote.LocalQrSetupServer
import com.slate.tv.data.remote.PASSPHRASE_MISSING
import com.slate.tv.data.remote.RESTORE_FAILED
import com.slate.tv.data.remote.SMB_MISSING
import com.slate.tv.data.remote.encryptedBackup
import com.slate.tv.data.remote.smbFolderFrom
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A titled page of fields with Close, for the setup screen's smaller jobs. */
@Composable
internal fun TouchSetupPage(title: String, text: String, onClose: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    TouchAccountPage(modifier.safeDrawingPadding()) {
        TouchAccountTitle(title)
        TouchAccountText(text)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SlateSpace.s16)) { content() }
        TouchSecondaryButton("Close", onClose)
    }
}

@Composable
private fun Outcome(message: String?) {
    if (message != null) {
        Text(
            message,
            style = TouchType.body,
            color = SlateTheme.colors.inkPrimary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** Saves an encrypted backup to a file, or restores one. */
@Composable
internal fun TouchBackupScreen(env: TouchEnv, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val device = rememberDeviceWord()
    val scope = rememberCoroutineScope()
    var passphrase by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun run(work: suspend () -> String) {
        busy = true
        message = "Working…"
        scope.launch {
            message = try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                touchWords(e.message ?: "That didn't work.", device)
            }
            busy = false
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri != null) {
            run {
                val payload = env.repository.encryptedBackup(passphrase)
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Couldn't write that file." }
                        .use { it.write(payload.toByteArray()) }
                }
                "Backup saved."
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            run {
                val payload = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString().trim() }.orEmpty()
                }
                if (payload.isNotBlank() && env.repository.importEncryptedBackup(payload, passphrase)) {
                    env.viewModel.viewModelScope.launch { env.repository.syncAll(forceSnapshotRefresh = false) }
                    "Restored. Your playlists are loading."
                } else {
                    RESTORE_FAILED
                }
            }
        }
    }
    fun withPassphrase(go: () -> Unit) {
        if (passphrase.isBlank()) message = PASSPHRASE_MISSING else go()
    }

    TouchSetupPage(
        "Back up or restore",
        "Playlists, profiles and history in one encrypted file. You need the same passphrase to restore it.",
        onClose,
        modifier,
    ) {
        TouchFormField("Passphrase", passphrase, { passphrase = it }, kind = FieldKind.SECRET, modifier = Modifier.fillMaxWidth())
        Outcome(message)
        TouchPrimaryButton(
            "Save a backup",
            { withPassphrase { save.launch(LocalQrSetupServer.BACKUP_FILENAME) } },
            Modifier.fillMaxWidth(),
            enabled = !busy,
        )
        TouchSecondaryButton(
            "Restore from a file",
            { withPassphrase { open.launch(arrayOf("*/*")) } },
            Modifier.fillMaxWidth(),
            enabled = !busy,
        )
    }
}

/** Skipped when a shared folder is scanned for movies (SmbMediaScanner). */
private const val DOWNLOADS_FOLDER = "SLATE Downloads"

/** A shared folder on the home network for downloads: tried before it is saved. */
@Composable
internal fun TouchSmbFolderScreen(env: TouchEnv, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val device = rememberDeviceWord()
    val scope = rememberCoroutineScope()
    val values = remember { mutableStateMapOf("smb_folder" to DOWNLOADS_FOLDER) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    TouchSetupPage(
        "Network folder",
        "A shared folder on your Mac, Windows PC or NAS (SMB2 or SMB3). It is tried before it is saved.",
        onClose,
        modifier,
    ) {
        @Composable
        fun field(key: String, label: String, kind: FieldKind = FieldKind.PLAIN, placeholder: String = "") =
            TouchFormField(label, values[key].orEmpty(), { values[key] = it }, Modifier.fillMaxWidth(), kind, placeholder)
        field("smb_host", "Server address", FieldKind.ADDRESS, "192.168.1.50")
        field("smb_share", "Shared folder name", placeholder = "Media")
        field("smb_folder", "Subfolder (optional)")
        field("smb_user", "Username (leave empty for guest)")
        field("smb_pass", "Password", FieldKind.SECRET)
        Outcome(message)
        TouchPrimaryButton(
            if (busy) "Testing…" else "Test and save",
            onClick = {
                val folder = smbFolderFrom(values::get)?.copy(folder = values["smb_folder"].orEmpty().trim().ifEmpty { DOWNLOADS_FOLDER })
                val app = context.applicationContext as? SlateApp
                if (folder == null || app == null) {
                    message = SMB_MISSING
                } else {
                    busy = true
                    message = "Testing…"
                    scope.launch {
                        message = app.saveSmbFolder(folder).fold(
                            { "Saved. Downloads can go to $it." },
                            { touchWords(it.message ?: "Could not connect to that network folder.", device) },
                        )
                        busy = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
        )
    }
}

/** Replaces a forgotten profile PIN: the playlist's password shows this device is yours. */
@Composable
internal fun TouchPinResetScreen(
    profileName: String,
    reset: suspend (playlistSecret: String, newPin: String) -> String?,
    onDone: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val device = rememberDeviceWord()
    val scope = rememberCoroutineScope()
    var secret by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val submit = {
        if (pin.length != 4) {
            message = "Enter four digits for the new PIN."
        } else if (!busy) {
            busy = true
            scope.launch {
                val problem = reset(secret, pin)
                busy = false
                if (problem == null) onDone() else message = touchWords(problem, device)
            }
        }
        Unit
    }
    TouchSetupPage(
        "Reset $profileName's PIN",
        "Enter your playlist's password to show this $device is yours. For M3U paste its address, " +
            "or for MAC Portal enter its MAC address.",
        onClose,
        modifier,
    ) {
        TouchFormField("Playlist password", secret, { secret = it }, Modifier.fillMaxWidth(), FieldKind.SECRET)
        TouchFormField(
            "New PIN, four digits",
            pin,
            { typed -> pin = typed.filter(Char::isDigit).take(4) },
            Modifier.fillMaxWidth(),
            FieldKind.DIGITS,
            onDone = submit,
        )
        Outcome(message)
        TouchPrimaryButton("Change PIN", submit, Modifier.fillMaxWidth(), enabled = !busy)
    }
}
