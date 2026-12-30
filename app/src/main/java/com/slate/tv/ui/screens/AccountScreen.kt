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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.slate.tv.data.cloud.AccountRepository
import com.slate.tv.data.cloud.LimitPrompt
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.cloud.SyncStatus
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateBottomPanel
import com.slate.tv.ui.components.generateQrBitmap
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The account server may send seconds or milliseconds. */
internal fun epochMs(value: Long): Long = if (value in 1 until 100_000_000_000L) value * 1000 else value

internal fun formatDay(value: Long): String =
    if (value <= 0L) "never" else SimpleDateFormat("MMM d", Locale.US).format(Date(epochMs(value)))

internal fun syncLabel(status: SyncStatus): String = when (status.phase) {
    SyncStatus.Phase.SYNCING -> "Syncing…"
    SyncStatus.Phase.PAUSED -> "Paused on the free plan"
    SyncStatus.Phase.OFF -> "Off"
    SyncStatus.Phase.IDLE -> when {
        status.error != null -> "Couldn't sync"
        status.lastSyncMs > 0 -> "Up to date"
        else -> "Not synced yet"
    }
}

/** Full-canvas QR screen used to link this TV and to add another one. Back closes. */
@Composable
private fun QrScreen(
    title: String,
    qrContent: String?,
    onBack: () -> Unit,
    action: String,
    onAction: () -> Unit = onBack,
    focusKey: Any = title,
    words: @Composable () -> Unit,
) {
    val colors = SlateTheme.colors
    val button = remember { FocusRequester() }
    BackHandler(onBack = onBack)
    RequestFocusOnce(button, focusKey)

    var qr by remember(qrContent) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(qrContent) {
        qr = qrContent?.let { content ->
            withContext(Dispatchers.Default) {
                generateQrBitmap(content, 512)?.asImageBitmap()
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .trapFocus()
            .padding(horizontal = SlateSize.edgeStart),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s36),
    ) {
        if (qrContent != null) {
            Box(Modifier.size(240.dp).background(colors.inkPrimary, SlateShapes.md).padding(SlateSpace.s14)) {
                qr?.let { Image(bitmap = it, contentDescription = "QR code", modifier = Modifier.fillMaxSize()) }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = SlateTheme.typography.screenTitle, color = colors.inkPrimary)
            Spacer(Modifier.height(SlateSpace.s16))
            words()
            Spacer(Modifier.height(SlateSpace.s24))
            SlateActionRow {
                SlateActionButton(onClick = onAction, modifier = Modifier.focusRequester(button)) { ink ->
                    ActionLabel(action, ink)
                }
            }
        }
    }
}

@Composable
private fun Words(text: String) {
    Text(
        text = text,
        style = SlateTheme.typography.bodySynopsis,
        color = SlateTheme.colors.inkSecondary,
        modifier = Modifier.widthIn(max = 420.dp),
    )
}

/** The name the owner gave this TV in Android's settings, or its model. */
internal fun tvName(context: android.content.Context): String =
    android.provider.Settings.Global.getString(context.contentResolver, "device_name")?.trim()
        ?.ifBlank { null } ?: android.os.Build.MODEL

/** Linking this TV, from Starting through to Linked, Expired or Failed. Shown while linking isn't Idle. */
@Composable
internal fun LinkingScreen(account: AccountRepository, deviceName: String) {
    val state by account.linking.collectAsState()
    val colors = SlateTheme.colors
    val cancel = account::cancelLinking
    when (val linking = state) {
        LinkingState.Idle -> Unit
        LinkingState.Starting -> QrScreen("Link this TV", null, cancel, "Cancel", focusKey = "starting") {
            Words("Getting a code…")
        }
        is LinkingState.Waiting -> QrScreen("Link this TV", linking.qrContent, cancel, "Cancel", focusKey = "waiting") {
            Words("Scan the code with your phone, or go to ${linking.typedUrl} and type")
            Spacer(Modifier.height(SlateSpace.s12))
            Text(linking.code, style = SlateTheme.typography.displayHero, color = colors.inkPrimary)
            Spacer(Modifier.height(SlateSpace.s16))
            Words("Check that your phone shows the number")
            Spacer(Modifier.height(SlateSpace.s4))
            Text(linking.checkNumber, style = SlateTheme.typography.screenTitle, color = colors.inkPrimary)
        }
        LinkingState.Expired -> QrScreen(
            "That code expired",
            null,
            cancel,
            "Get a new code",
            onAction = { account.startLinking(deviceName) },
            focusKey = "expired",
        ) { Words("Codes only work for a short while. Press Back to leave.") }
        is LinkingState.Failed -> QrScreen(
            "Couldn't link this TV",
            null,
            cancel,
            "Try again",
            onAction = { account.startLinking(deviceName) },
            focusKey = "failed",
        ) { Words(linking.message) }
        LinkingState.Linked -> QrScreen("This TV is linked", null, cancel, "Done", focusKey = "linked") {
            val plan by account.plan.collectAsState()
            Words(
                if (plan.premium || !plan.limitsEnforced) {
                    "Playlists, profiles, history and favorites now stay the same on your devices."
                } else {
                    "Everything on this TV stays as it is. The free plan doesn't sync between devices."
                },
            )
        }
    }
}

/**
 * The QR that hands this household's key to a new TV's phone page. It is only drawn on request:
 * the address is never shown as text and never logged.
 */
@Composable
internal fun AddTvScreen(account: AccountRepository, onClose: () -> Unit) {
    val url = remember { account.addAnotherTvUrl() }
    QrScreen("Add another TV", url, onClose, "Done") {
        Words(
            if (url == null) {
                "Link this TV first."
            } else {
                "On the new TV choose Link this TV, then scan this code with the same phone. " +
                    "Anyone who scans it can reach your account, so only show it to your household."
            },
        )
    }
}

/** A plan limit, in words. Nothing is removed or locked. The caller keeps it off playback. */
@Composable
fun LimitPromptPanel(
    account: AccountRepository,
    canOfferPremium: Boolean = false,
    onGetPremium: (PremiumFeature) -> Unit = {},
) {
    val prompt by account.limitPrompt.collectAsState()
    val plan by account.plan.collectAsState()
    val current = prompt ?: return
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val elsewhere = current is LimitPrompt.ActiveElsewhere
    val showPremiumAction = canOfferPremium && plan.premiumAvailable && !plan.premium
    RequestFocusOnce(first, elsewhere)

    SlateBottomPanel(onDismiss = account::dismissLimitPrompt) {
        Text(
            text = if (elsewhere) "Slate is set up on another device" else "Source limit reached",
            style = SlateTheme.typography.screenTitle,
            color = colors.inkPrimary,
        )
        Spacer(Modifier.height(SlateSpace.s8))
        Words(
            when (current) {
                is LimitPrompt.ActiveElsewhere -> "Your playlists are in use there. You can use them on this TV instead."
                is LimitPrompt.PlaylistLimit ->
                    "Your plan allows ${current.max} ${if (current.max == 1) "source" else "sources"}. " +
                        "Everything you have stays; remove one in Settings to add another."
            } + if (showPremiumAction) "" else plan.accountUrl?.let { " Plans are at ${it.removePrefix("https://")}." }.orEmpty(),
        )
        Spacer(Modifier.height(SlateSpace.s20))
        SlateActionRow {
            if (elsewhere) {
                SlateActionButton(
                    onClick = { scope.launch { account.useOnThisTv() } },
                    modifier = Modifier.focusRequester(first),
                ) { ink -> ActionLabel("Use it on this TV", ink) }
                if (showPremiumAction) {
                    SlateActionButton(
                        onClick = {
                            account.dismissLimitPrompt()
                            onGetPremium(PremiumFeature.MULTI_TV)
                        },
                    ) { ink -> ActionLabel("Get Premium", ink) }
                }
                SlateActionButton(onClick = account::dismissLimitPrompt) { ink -> ActionLabel("Not now", ink) }
            } else {
                if (showPremiumAction) {
                    SlateActionButton(
                        onClick = {
                            account.dismissLimitPrompt()
                            onGetPremium(PremiumFeature.MULTIPLE_PLAYLISTS)
                        },
                        modifier = Modifier.focusRequester(first),
                    ) { ink -> ActionLabel("Get Premium", ink) }
                }
                SlateActionButton(
                    onClick = account::dismissLimitPrompt,
                    modifier = if (showPremiumAction) Modifier else Modifier.focusRequester(first),
                ) { ink -> ActionLabel("OK", ink) }
            }
        }
    }
}
