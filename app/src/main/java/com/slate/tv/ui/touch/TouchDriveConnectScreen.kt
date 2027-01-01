package com.slate.tv.ui.touch

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.slate.tv.data.drive.DriveConnectFlowState
import com.slate.tv.data.drive.GoogleDriveRepository
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.theme.SlateTheme

/**
 * Phone and tablet screen for connecting Google Drive via the limited-input device flow.
 * Copies the user code to the clipboard and opens Google's verification page in the browser.
 */
@Composable
fun TouchDriveConnectScreen(
    drive: GoogleDriveRepository,
    modifier: Modifier = Modifier,
) {
    val flow by drive.connectFlow.collectAsState()
    if (flow == DriveConnectFlowState.Idle) return

    val context = LocalContext.current
    var copied by remember(flow) { mutableStateOf(false) }
    var noBrowser by remember(flow) { mutableStateOf(false) }

    val onClose: () -> Unit = when (flow) {
        is DriveConnectFlowState.Connected -> drive::dismissConnectFlow
        else -> drive::cancelConnect
    }
    BackHandler(onBack = onClose)

    TouchAccountPage(modifier) {
        TouchAccountTitle("Connect Google Drive")
        when (val current = flow) {
            DriveConnectFlowState.Starting -> {
                TouchAccountText("Getting a code from Google…")
                SlateSpinner(iconSize = 32.dp, fillParent = false)
            }
            is DriveConnectFlowState.Waiting -> {
                val shortUrl = current.verificationUrl.removePrefix("https://").removePrefix("http://")
                TouchAccountText("Copy this code, then paste it at $shortUrl.")
                Text(
                    text = current.userCode,
                    style = TouchType.hero.copy(fontFeatureSettings = "tnum"),
                    color = SlateTheme.colors.inkPrimary,
                )
                TouchPrimaryButton(
                    label = "Copy code and open browser",
                    icon = Icons.Outlined.OpenInBrowser,
                    onClick = {
                        copyToClipboard(context, current.userCode)
                        copied = true
                        noBrowser = !openInBrowser(context, current.verificationUrl)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (copied && !noBrowser) {
                    TouchAccountText("Code copied. Paste it in your browser.", quiet = true)
                }
                if (noBrowser) {
                    TouchAccountText("Code copied. Open $shortUrl on another device and paste it.")
                }
                TouchAccountText("SLATE only sees recordings it creates (drive.file permission).", quiet = true)
            }
            DriveConnectFlowState.Expired -> {
                TouchAccountText("That code expired before it was entered.")
                TouchPrimaryButton(
                    label = "Try again",
                    onClick = drive::startConnect,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            DriveConnectFlowState.Denied -> {
                TouchAccountText("Google Drive access was declined.")
                TouchPrimaryButton(
                    label = "Try again",
                    onClick = drive::startConnect,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is DriveConnectFlowState.Failed -> {
                TouchAccountText(current.message)
                TouchPrimaryButton(
                    label = "Try again",
                    onClick = drive::startConnect,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is DriveConnectFlowState.Connected -> {
                TouchAccountText(
                    if (current.email.isNotBlank()) {
                        "Connected to ${current.email}. Your other devices on this SLATE account will connect automatically."
                    } else {
                        "Google Drive is connected. Your other devices on this SLATE account will connect automatically."
                    },
                )
                TouchPrimaryButton(
                    label = "Done",
                    onClick = drive::dismissConnectFlow,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            DriveConnectFlowState.Idle -> Unit
        }
        if (flow !is DriveConnectFlowState.Connected) {
            TouchSecondaryButton("Cancel", drive::cancelConnect)
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Google Drive code", text))
}
