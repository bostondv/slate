package com.slate.tv.ui.components

import android.graphics.Bitmap
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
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
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val closeButtonRequester = remember { FocusRequester() }
    var overlayHasFocus by remember { mutableStateOf(false) }

    LaunchedEffect(isBackupMode, canDismiss) {
        if (canDismiss && (isBackupMode || BuildConfig.DEV_XTREAM_HOST.isEmpty())) {
            repeat(8) {
                if (overlayHasFocus) return@LaunchedEffect
                runCatching { closeButtonRequester.requestFocus() }
                delay(40)
            }
        }
    }

    val qrBitmapState = produceState<Bitmap?>(initialValue = null, setupUrl) {
        value = withContext(Dispatchers.Default) {
            generateQrBitmap(setupUrl, 420)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas.copy(alpha = 0.96f))
            .onFocusChanged { overlayHasFocus = it.hasFocus }
            .padding(horizontal = 56.dp, vertical = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 960.dp)
                .fillMaxWidth()
                .clip(SlateShapes.xl)
                .background(colors.rail)
                .border(1.dp, colors.hairlineRail, SlateShapes.xl)
                .padding(SlateSpace.s36),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(40.dp),
        ) {
            // Left: Bone-white padded QR card for reliable phone scanning in dark living rooms
            Box(
                modifier = Modifier
                    .size(240.dp)
                    .clip(SlateShapes.lg)
                    .background(colors.inkPrimary)
                    .padding(SlateSpace.s16),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = qrBitmapState.value
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Scan QR to open SLATE setup",
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CircularProgressIndicator(
                        color = colors.canvas,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }

            // Right: Editorial setup instructions, URL, live sync status, and optional Dev button
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s14),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                ) {
                    SlateRgbMark(modifier = Modifier.size(22.dp))
                    Text(
                        text = if (isBackupMode) {
                            "SLATE · WI-FI BACKUP & RESTORE"
                        } else {
                            "SLATE · WI-FI PLAYLIST SETUP"
                        },
                        style = SlateTheme.typography.techReadout,
                        color = colors.inkMuted,
                    )
                }

                Text(
                    text = if (isBackupMode) "Backup & Restore Over Wi-Fi" else "Connect Your Playlist",
                    style = SlateTheme.typography.displayHero,
                    color = colors.inkPrimary,
                )

                Text(
                    text = if (isBackupMode) {
                        "Scan with your phone camera on the same Wi-Fi network, or open the address below in a browser to export or restore an encrypted .slate backup of your playlists, profiles, and watch history."
                    } else {
                        "Scan with your phone camera on the same Wi-Fi network, or open the address below in a browser to paste your Xtream Codes or M3U credentials."
                    },
                    style = SlateTheme.typography.bodySynopsis,
                    color = colors.inkSecondary,
                )

                Box(
                    modifier = Modifier
                        .clip(SlateShapes.md)
                        .background(colors.card)
                        .border(1.dp, colors.hairlineCard, SlateShapes.md)
                        .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s10),
                ) {
                    Text(
                        text = setupUrl.ifBlank { "http://<tv-ip>:8765/setup" },
                        style = SlateTheme.typography.rowHeading,
                        color = colors.inkPrimary,
                    )
                }

                // Live sync / error status
                if (syncProgress.isRunning) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                    ) {
                        CircularProgressIndicator(
                            color = colors.inkPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "${syncProgress.stage}: ${syncProgress.detail}".trimEnd(':', ' '),
                            style = SlateTheme.typography.metaTabular,
                            color = colors.inkPrimary,
                        )
                    }
                } else if (!syncProgress.error.isNullOrBlank()) {
                    Text(
                        text = "Sync error: ${syncProgress.error}",
                        style = SlateTheme.typography.metaTabular,
                        color = colors.stateLive,
                    )
                } else if (syncProgress.totalVodCount > 0 || syncProgress.liveCount > 0) {
                    Text(
                        text = "Ready · ${syncProgress.matchedVodCount} matched VOD · ${syncProgress.liveCount} Live channels",
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isBackupMode && BuildConfig.DEV_XTREAM_HOST.isNotEmpty()) {
                        SlateActionButton(
                            onClick = onLoadDevPlaylist,
                            primary = true,
                            contentPadding = PaddingValues(horizontal = SlateSpace.s18, vertical = SlateSpace.s10),
                        ) { ink ->
                            Text(
                                text = "Load Local .env Dev Playlist",
                                style = SlateTheme.typography.cardTitle,
                                color = ink,
                            )
                        }
                    }

                    if (canDismiss) {
                        SlateActionButton(
                            onClick = onDismiss,
                            primary = isBackupMode,
                            modifier = Modifier.focusRequester(closeButtonRequester),
                            contentPadding = PaddingValues(horizontal = SlateSpace.s18, vertical = SlateSpace.s10),
                        ) { ink ->
                            Text(
                                text = "Close",
                                style = SlateTheme.typography.cardTitle,
                                color = ink,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? {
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
