package com.slate.tv.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInBrowser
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.slate.tv.data.cloud.AccountRepository
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.components.generateQrBitmap
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A scrolling, centered column over the whole canvas: the frame of the account screens. */
@Composable
internal fun TouchAccountPage(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier.fillMaxSize().background(SlateTheme.colors.canvas).verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s32),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s14),
        ) { content() }
    }
}

@Composable
internal fun TouchAccountTitle(text: String) {
    Text(
        text.uppercase(),
        style = TouchType.pageTitle,
        color = SlateTheme.colors.inkPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
internal fun TouchAccountText(text: String, quiet: Boolean = false) {
    Text(
        text,
        style = if (quiet) TouchType.meta else TouchType.body,
        color = if (quiet) SlateTheme.colors.inkMuted else SlateTheme.colors.inkSecondary,
        textAlign = TextAlign.Center,
    )
}

/**
 * Linking this phone or tablet to a Slate account, from Starting through to Linked. The approval page opens in
 * this device's own browser with the code filled in. Shown while linking isn't Idle; Back cancels.
 */
@Composable
fun TouchLinkScreen(
    account: AccountRepository,
    device: String,
    modifier: Modifier = Modifier,
    /** Carried into a retry, so a checkout begun here still follows. */
    afterLinkPlan: String? = null,
) {
    val state by account.linking.collectAsState()
    val plan by account.plan.collectAsState()
    val context = LocalContext.current
    val words = linkWords(state, device, plan) ?: return
    var noBrowser by remember { mutableStateOf(false) }
    BackHandler(onBack = account::cancelLinking)

    TouchAccountPage(modifier) {
        TouchAccountTitle(words.title)
        TouchAccountText(words.body)
        val waiting = state as? LinkingState.Waiting
        if (state == LinkingState.Starting) SlateSpinner(iconSize = 32.dp, fillParent = false)
        if (waiting != null) {
            TouchAccountText("The page should show this number", quiet = true)
            Text(waiting.checkNumber, style = TouchType.hero, color = SlateTheme.colors.inkPrimary)
        }
        words.action?.let { action ->
            TouchPrimaryButton(
                label = action,
                icon = if (waiting != null) Icons.Outlined.OpenInBrowser else null,
                onClick = {
                    when (state) {
                        is LinkingState.Waiting -> noBrowser = !openInBrowser(context, (state as LinkingState.Waiting).qrContent)
                        LinkingState.Linked -> account.cancelLinking()
                        else -> account.startLinking(deviceName(context), afterLinkPlan)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (waiting != null) {
            if (noBrowser) TouchAccountText("No browser found. Use the address below on another device.")
            TouchAccountText(
                "Asked for a key? Point your camera at the code a linked device shows under Add another device, " +
                    "then open this page again.",
            )
            TouchAccountText(
                "Or go to ${waiting.typedUrl.substringBefore('#')} on any device and type ${waiting.code}.",
                quiet = true,
            )
        }
        if (state != LinkingState.Linked) TouchSecondaryButton("Cancel", account::cancelLinking)
    }
}

/**
 * The QR that hands this household's key to another device's browser. It is only drawn on request: the address
 * holds the key, so it is never shown as text, shared, copied or logged.
 */
@Composable
fun TouchAddDeviceScreen(account: AccountRepository, device: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    val url = remember { account.addAnotherTvUrl() }
    var qr by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        qr = url?.let { withContext(Dispatchers.Default) { generateQrBitmap(it, 640)?.asImageBitmap() } }
    }
    BackHandler(onBack = onClose)

    TouchAccountPage(modifier) {
        TouchAccountTitle("Add another device")
        if (url == null) {
            TouchAccountText("Link this $device first.")
        } else {
            Box(Modifier.size(264.dp).background(colors.inkPrimary, SlateShapes.md).padding(SlateSpace.s14)) {
                qr?.let { Image(bitmap = it, contentDescription = "QR code that adds a device", modifier = Modifier.fillMaxSize()) }
            }
            TouchAccountText(
                "New phone or tablet: choose Link on it, then point its camera at this code. " +
                    "New TV: scan the code the TV shows with this $device's camera.",
            )
            TouchAccountText("Anyone who scans this code can reach your account. Only show it to your household.", quiet = true)
        }
        TouchPrimaryButton("Done", onClose, Modifier.fillMaxWidth())
    }
}
