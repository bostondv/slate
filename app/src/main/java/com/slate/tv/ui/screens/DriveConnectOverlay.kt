package com.slate.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.slate.tv.data.drive.DriveConnectFlowState
import com.slate.tv.data.drive.GoogleDriveRepository
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.generateQrBitmap
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-canvas QR + user-code overlay for connecting Google Drive on Android TV.
 * Remote-only friendly: Back cancels, primary action always holds focus.
 */
@Composable
fun DriveConnectOverlay(
    drive: GoogleDriveRepository,
    modifier: Modifier = Modifier,
) {
    val flow by drive.connectFlow.collectAsState()
    val colors = SlateTheme.colors
    if (flow == DriveConnectFlowState.Idle) return

    val onClose: () -> Unit = when (flow) {
        is DriveConnectFlowState.Connected -> drive::dismissConnectFlow
        else -> drive::cancelConnect
    }
    BackHandler(onBack = onClose)

    val button = remember { FocusRequester() }
    val focusKey: Any = when (flow) {
        DriveConnectFlowState.Starting -> "starting"
        is DriveConnectFlowState.Waiting -> "waiting"
        DriveConnectFlowState.Expired -> "expired"
        DriveConnectFlowState.Denied -> "denied"
        is DriveConnectFlowState.Failed -> "failed"
        is DriveConnectFlowState.Connected -> "connected"
        DriveConnectFlowState.Idle -> "idle"
    }
    RequestFocusOnce(button, focusKey)

    val qrUrl = (flow as? DriveConnectFlowState.Waiting)?.verificationUrl
    var qr by remember(qrUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(qrUrl) {
        qr = qrUrl?.let { content ->
            withContext(Dispatchers.Default) {
                generateQrBitmap(content, 512)?.asImageBitmap()
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .trapFocus()
            .padding(horizontal = SlateSize.edgeStart),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s36),
    ) {
        if (qrUrl != null) {
            Box(Modifier.size(240.dp).background(colors.inkPrimary, SlateShapes.md).padding(SlateSpace.s14)) {
                qr?.let { Image(bitmap = it, contentDescription = "Google Drive QR code", modifier = Modifier.fillMaxSize()) }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Connect Google Drive",
                style = SlateTheme.typography.screenTitle,
                color = colors.inkPrimary,
            )
            Spacer(Modifier.height(SlateSpace.s16))
            when (val current = flow) {
                DriveConnectFlowState.Starting -> DriveConnectWords("Getting a code from Google…")
                is DriveConnectFlowState.Waiting -> {
                    val shortUrl = current.verificationUrl.removePrefix("https://").removePrefix("http://")
                    DriveConnectWords("Scan the code with your phone, or visit $shortUrl and enter")
                    Spacer(Modifier.height(SlateSpace.s12))
                    Text(
                        text = current.userCode,
                        style = SlateTheme.typography.displayHero.copy(fontFeatureSettings = "tnum"),
                        color = colors.inkPrimary,
                    )
                    Spacer(Modifier.height(SlateSpace.s16))
                    DriveConnectWords("SLATE only sees recordings it creates (drive.file permission).")
                }
                DriveConnectFlowState.Expired -> DriveConnectWords("That code expired before it was entered.")
                DriveConnectFlowState.Denied -> DriveConnectWords("Google Drive access was declined.")
                is DriveConnectFlowState.Failed -> DriveConnectWords(current.message)
                is DriveConnectFlowState.Connected -> DriveConnectWords(
                    if (current.email.isNotBlank()) {
                        "Connected to ${current.email}. Your other devices on this SLATE account will connect automatically."
                    } else {
                        "Google Drive is connected. Your other devices on this SLATE account will connect automatically."
                    },
                )
                DriveConnectFlowState.Idle -> Unit
            }
            Spacer(Modifier.height(SlateSpace.s24))
            SlateActionRow {
                when (flow) {
                    DriveConnectFlowState.Starting,
                    is DriveConnectFlowState.Waiting,
                    -> SlateActionButton(onClick = drive::cancelConnect, modifier = Modifier.focusRequester(button)) { ink ->
                        ActionLabel("Cancel", ink)
                    }
                    DriveConnectFlowState.Expired,
                    DriveConnectFlowState.Denied,
                    is DriveConnectFlowState.Failed,
                    -> {
                        SlateActionButton(onClick = drive::startConnect, modifier = Modifier.focusRequester(button)) { ink ->
                            ActionLabel("Try again", ink)
                        }
                        SlateActionButton(onClick = drive::cancelConnect) { ink ->
                            ActionLabel("Cancel", ink)
                        }
                    }
                    is DriveConnectFlowState.Connected -> SlateActionButton(
                        onClick = drive::dismissConnectFlow,
                        modifier = Modifier.focusRequester(button),
                    ) { ink ->
                        ActionLabel("Done", ink)
                    }
                    DriveConnectFlowState.Idle -> Unit
                }
            }
        }
    }
}

@Composable
private fun DriveConnectWords(text: String) {
    Text(
        text = text,
        style = SlateTheme.typography.bodySynopsis,
        color = SlateTheme.colors.inkSecondary,
        modifier = Modifier.widthIn(max = 460.dp),
    )
}
