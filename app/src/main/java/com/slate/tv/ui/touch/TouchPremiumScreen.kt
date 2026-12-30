package com.slate.tv.ui.touch

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.slate.tv.data.cloud.AccountState
import com.slate.tv.data.cloud.BillingOffer
import com.slate.tv.data.cloud.BillingPlan
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.dvr.RECORDING_SUPPORTED
import com.slate.tv.ui.components.SlateRgbBar
import com.slate.tv.ui.components.SlateRgbMark
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

/**
 * Slate Premium. A Play build buys through Google Play here and shows no outside price, link or checkout; a
 * direct build opens checkout in this device's own browser.
 */
@Composable
fun TouchPremiumScreen(env: TouchEnv, feature: PremiumFeature, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val account = env.account ?: return
    val billing = env.billingProvider
    val plan by account.plan.collectAsState()
    val accountState by account.account.collectAsState()
    val linking by account.linking.collectAsState()
    val changes by billing.changes.collectAsState()
    val storeMessage by billing.message.collectAsState()
    val offers = remember(plan, billing, changes) { billing.offers(plan) }
    val context = LocalContext.current
    val device = rememberDeviceWord()
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf<BillingPlan?>(null) }
    var picked by remember { mutableStateOf<BillingPlan?>(null) }
    var loading by remember { mutableStateOf(false) }
    var noBrowser by remember { mutableStateOf(false) }
    val linked = accountState is AccountState.Linked

    fun refresh() {
        scope.launch {
            loading = true
            account.refresh()
            billing.onForeground()
            loading = false
        }
    }
    LaunchedEffect(Unit) { if (offers.isEmpty()) refresh() }
    DisposableEffect(account) { onDispose { if (account.linking.value != LinkingState.Idle) account.cancelLinking() } }

    val step = chosen?.let { premiumStep(billing.isStore, billing.checkoutTarget(it, plan, accountState)) }
    LaunchedEffect(chosen, linked) {
        when (val next = step) {
            is PremiumStep.Buy -> {
                chosen = null
                if (account.linking.value != LinkingState.Idle) account.cancelLinking()
                context.findActivity()?.let { billing.buy(it, next.plan) }
            }
            is PremiumStep.Link -> account.startLinking(deviceName(context), next.afterLinkPlan)
            is PremiumStep.Browser -> noBrowser = !openInBrowser(context, next.url)
            is PremiumStep.Unavailable, null -> Unit
        }
    }
    // A purchase made in the browser shows here within seconds
    LaunchedEffect(chosen, plan.premium) { if (chosen != null && !plan.premium) account.pollForPremium() }

    fun back() {
        if (linking != LinkingState.Idle) account.cancelLinking()
        if (chosen != null) chosen = null else onClose()
    }

    if (linking != LinkingState.Idle) {
        TouchLinkScreen(account, device, modifier.safeDrawingPadding(), afterLinkPlan = (step as? PremiumStep.Link)?.afterLinkPlan)
        return
    }
    BackHandler(onBack = ::back)

    val colors = SlateTheme.colors
    Box(modifier.background(colors.canvas)) {
        TouchAccountPage(Modifier.safeDrawingPadding()) {
            when {
                plan.premium -> {
                    SlateRgbMark(Modifier.size(48.dp))
                    TouchAccountTitle("You're on Slate Premium")
                    TouchAccountText(
                        (if (RECORDING_SUPPORTED) "Downloads, Live TV recording, " else "") +
                            "up to 10 devices, unlimited sources and encrypted sync are now unlocked on this $device.",
                    )
                    TouchPrimaryButton("Done", onClose, Modifier.fillMaxWidth())
                }
                step is PremiumStep.Browser -> {
                    TouchAccountTitle("Finish in your browser")
                    TouchAccountText("Pay on the page that opened, then come back. This $device unlocks by itself.")
                    SlateSpinner(iconSize = 28.dp, fillParent = false)
                    if (noBrowser) TouchAccountText("No browser found on this $device.")
                    TouchPrimaryButton(
                        "Open checkout again",
                        { noBrowser = !openInBrowser(context, step.url) },
                        Modifier.fillMaxWidth(),
                        icon = Icons.Outlined.OpenInBrowser,
                    )
                    TouchSecondaryButton("Change plan", { chosen = null })
                }
                step is PremiumStep.Unavailable -> {
                    TouchAccountText(step.reason)
                    TouchPrimaryButton("Back", { chosen = null })
                }
                else -> {
                    val copy = premiumCopy(feature)
                    TouchAccountTitle(copy.headline)
                    TouchAccountText(copy.lede)
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
                        if (RECORDING_SUPPORTED) Perk("Downloads and Live TV recording", "Watch offline, record to this device or a network folder.")
                        Perk("Up to 10 devices and unlimited sources", "The free plan covers one device.")
                        Perk("Encrypted sync between devices", "Progress, profiles, favorites and channel groups stay in step.")
                    }
                    when {
                        loading && offers.isEmpty() -> {
                            SlateSpinner(iconSize = 28.dp, fillParent = false)
                            TouchAccountText("Loading plans…")
                        }
                        offers.isEmpty() -> {
                            TouchAccountText("Plans aren't available right now. Check your connection and try again.")
                            TouchPrimaryButton("Try again", ::refresh, Modifier.fillMaxWidth())
                        }
                        else -> {
                            val current = offers.firstOrNull { it.plan == picked } ?: offers.first()
                            offers.forEach { PlanOption(it, it.plan == current.plan) { picked = it.plan } }
                            storeMessage?.let { TouchAccountText(it) }
                            TouchPrimaryButton(
                                "Continue with ${current.plan.label.lowercase()}",
                                { chosen = current.plan },
                                Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (billing.isStore && linked) TouchSecondaryButton("Restore purchases", billing::restore)
                    if (!linked) {
                        TouchSecondaryButton("Already have Premium? Link this $device", { account.startLinking(deviceName(context)) })
                    }
                    TouchAccountText("Cancel anytime. Nothing on your $device is ever deleted.", quiet = true)
                }
            }
        }
        SlateRgbBar(Modifier.fillMaxWidth().height(5.dp))
        TouchIconButton(Icons.Rounded.Close, "Close", ::back, Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(SlateSpace.s8))
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun Perk(title: String, detail: String) {
    val colors = SlateTheme.colors
    Column {
        Text(title, style = TouchType.rowTitle, color = colors.inkPrimary)
        Text(detail, style = TouchType.meta, color = colors.inkSecondary)
    }
}

@Composable
private fun PlanOption(offer: BillingOffer, selected: Boolean, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    val ink = if (selected) colors.ctaPrimaryInk else colors.inkPrimary
    val quiet = if (selected) colors.ctaPrimaryInk else colors.inkSecondary
    Column(
        Modifier
            .fillMaxWidth()
            .clip(SlateShapes.md)
            .background(if (selected) colors.ctaPrimaryBg else colors.cardElevated)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s14),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
            Text(offer.plan.label, style = TouchType.button, color = ink, modifier = Modifier.weight(1f))
            Text(offer.priceLabel, style = TouchType.button, color = ink)
        }
        Text(listOfNotNull(offer.badge, offer.subtitle).joinToString(" · "), style = TouchType.meta, color = quiet)
    }
}
