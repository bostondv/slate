package com.slate.tv.ui.components

import android.graphics.Bitmap
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.slate.tv.BuildConfig
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Clean Google TV Local Wi-Fi QR setup screen displaying the ZXing QR Bitmap,
 * `http://<tv-ip>:8765/setup`, live connection/sync status, and 1-click Dev .env button
 * (strictly shown only when BuildConfig.DEV_XTREAM_HOST is non-empty).
 */
@Composable
fun QrSetupOverlay(
    setupUrl: String,
    syncProgress: SyncProgress,
    canDismiss: Boolean,
    onDismiss: () -> Unit,
    onLoadDevPlaylist: () -> Unit,
    isBackupMode: Boolean = false,
    isSmbMode: Boolean = false,
    /** Name of the profile whose forgotten PIN this code replaces. */
    resetPinOf: String? = null,
    /** For a TV joining an account that already has playlists; null hides the choice. */
    onLinkAccount: (() -> Unit)? = null,
    /** Opens the remote-friendly form on this TV; null hides the choice. */
    onSetupOnTv: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val initialButtonRequester = remember { FocusRequester() }
    var overlayHasFocus by remember { mutableStateOf(false) }

    val addsPlaylist = !isBackupMode && !isSmbMode && resetPinOf == null
    val showSetupOnTv = addsPlaylist && onSetupOnTv != null
    LaunchedEffect(addsPlaylist, canDismiss, onLinkAccount != null, showSetupOnTv) {
        if ((showSetupOnTv || canDismiss || onLinkAccount != null) && (!addsPlaylist || BuildConfig.DEV_XTREAM_HOST.isEmpty())) {
            repeat(8) {
                if (overlayHasFocus) return@LaunchedEffect
                runCatching { initialButtonRequester.requestFocus() }
                delay(40)
            }
        }
    }

    val qrBitmapState = remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(setupUrl) {
        qrBitmapState.value = withContext(Dispatchers.Default) {
            generateQrBitmap(setupUrl, 420)
        }
    }

    Box(modifier) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .onFocusChanged { overlayHasFocus = it.hasFocus }
            .padding(start = SlateSize.railCollapsed + SlateSize.edgeStart, end = SlateSize.edgeEnd),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s48),
    ) {
        // The one box on the screen: phones need the white around the code
        Box(
            modifier = Modifier
                .size(240.dp)
                .background(colors.inkPrimary, SlateShapes.md)
                .padding(SlateSpace.s14),
        ) {
            qrBitmapState.value?.let { bitmap ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "QR code for the setup page",
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = when {
                    resetPinOf != null -> "Reset $resetPinOf's PIN"
                    isSmbMode -> "Network recording folder"
                    isBackupMode -> "Back up or restore"
                    else -> "Add your source"
                }.uppercase(),
                style = SlateTheme.typography.displayHero,
                color = colors.inkPrimary,
            )
            if (addsPlaylist) {
                Spacer(Modifier.height(SlateSpace.s12))
                Text(
                    text = "Slate is a player. It comes with no channels, playlists or content.",
                    style = SlateTheme.typography.bodySynopsis,
                    color = colors.inkPrimary,
                )
            }
            Spacer(Modifier.height(SlateSpace.s20))
            val steps = listOf(
                "Connect your phone to the same Wi-Fi as this TV.",
                "Scan the code, or open the address below.",
                when {
                    resetPinOf != null -> "Enter your playlist's password and a new PIN."
                    isSmbMode -> "Choose Network Folder, enter your Mac, PC or NAS share, and save."
                    isBackupMode -> "Choose Backup, then save or restore."
                    else -> "Enter your source details and send them."
                },
            )
            steps.forEachIndexed { index, step ->
                Row(
                    modifier = Modifier.padding(bottom = SlateSpace.s8),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                ) {
                    Text("${index + 1}", style = SlateTheme.typography.rowText, color = colors.inkMuted)
                    Text(step, style = SlateTheme.typography.rowText, color = colors.inkSecondary)
                }
            }
            Spacer(Modifier.height(SlateSpace.s12))
            Text(
                text = setupUrl.removePrefix("http://").ifBlank { "Waiting for Wi-Fi…" },
                style = SlateTheme.typography.screenTitle,
                color = colors.inkPrimary,
                maxLines = 1,
            )

            // Progress and problems in words; the space is always there
            Box(modifier = Modifier.padding(top = SlateSpace.s16).height(44.dp)) {
                val status = when {
                    resetPinOf != null || isSmbMode -> ""
                    syncProgress.isRunning -> syncProgress.detail.ifBlank { syncProgress.stage }
                    !syncProgress.error.isNullOrBlank() ->
                        "That didn't work: ${syncProgress.error}\nCheck the playlist details, then send them again."
                    syncProgress.totalVodCount > 0 || syncProgress.liveCount > 0 ->
                        "Found ${formatCount(syncProgress.totalVodCount)} movies and series and " +
                            "${formatCount(syncProgress.liveCount)} channels"
                    else -> ""
                }
                Text(
                    text = status,
                    style = SlateTheme.typography.bodySynopsis,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(SlateSpace.s8))
            SlateActionRow {
                if (showSetupOnTv) {
                    SlateActionButton(
                        onClick = onSetupOnTv!!,
                        modifier = Modifier.focusRequester(initialButtonRequester),
                    ) { ink -> ActionLabel("Set up on this TV", ink) }
                }
                if (canDismiss) {
                    SlateActionButton(
                        onClick = onDismiss,
                        modifier = if (showSetupOnTv) Modifier else Modifier.focusRequester(initialButtonRequester),
                    ) { ink -> ActionLabel("Close", ink) }
                }
                if (onLinkAccount != null) {
                    SlateActionButton(
                        onClick = onLinkAccount,
                        modifier = if (showSetupOnTv || canDismiss) Modifier else Modifier.focusRequester(initialButtonRequester),
                    ) { ink -> ActionLabel("I have an account", ink) }
                }
                if (addsPlaylist && BuildConfig.DEV_XTREAM_HOST.isNotEmpty()) {
                    SlateActionButton(onClick = onLoadDevPlaylist) { ink -> ActionLabel("Load the development playlist", ink) }
                }
            }
        }
    }
    // The first thing a new viewer sees: the colours across the top, as on the TV's own app banner
    SlateRgbBar(Modifier.fillMaxWidth().height(5.dp))
    }
}

internal fun generateQrBitmap(content: String, sizePx: Int): Bitmap? {
    if (content.isBlank()) return null
    return runCatching {
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
        )
        val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val width = bitMatrix.width
        val height = bitMatrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                pixels[offset + x] = if (bitMatrix[x, y]) {
                    AndroidColor.rgb(12, 12, 14) // #0C0C0E
                } else {
                    AndroidColor.rgb(244, 242, 236) // #F4F2EC
                }
            }
        }
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }.getOrNull()
}
