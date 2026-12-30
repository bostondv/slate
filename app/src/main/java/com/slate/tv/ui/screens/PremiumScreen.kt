package com.slate.tv.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.slate.tv.data.dvr.RECORDING_SUPPORTED
import com.slate.tv.data.cloud.AccountRepository
import com.slate.tv.data.cloud.AccountState
import com.slate.tv.data.cloud.BillingOffer
import com.slate.tv.data.cloud.BillingPlan
import com.slate.tv.data.cloud.BillingProvider
import com.slate.tv.data.cloud.CheckoutTarget
import com.slate.tv.data.cloud.DirectQrBillingProvider
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.data.cloud.PlanState
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.cloud.Price
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateRgbBar
import com.slate.tv.ui.components.SlateRgbMark
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.components.generateQrBitmap
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen SLATE Premium buy experience:
 * 1. Marketing-consistent plan selector (Yearly / Monthly / Lifetime)
 * 2. Non-techie 1-scan phone QR checkout step with live polling
 * 3. Instant unlocked confirmation as soon as Premium activates
 */
@Composable
fun PremiumScreen(
    feature: PremiumFeature,
    account: AccountRepository,
    billingProvider: BillingProvider,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val plan by account.plan.collectAsState()
    val accountState by account.account.collectAsState()
    val linking by account.linking.collectAsState()
    val context = LocalContext.current
    val deviceName = remember(context) { tvName(context) }
    val scope = rememberCoroutineScope()

    var selectedOffer by remember { mutableStateOf<BillingOffer?>(null) }
    var linkingExisting by remember { mutableStateOf(false) }
    var startedLinked by remember { mutableStateOf(false) }
    var refreshingPlans by remember { mutableStateOf(false) }

    val changes by billingProvider.changes.collectAsState()
    val storeMessage by billingProvider.message.collectAsState()
    val offers = remember(plan, billingProvider, changes) { billingProvider.offers(plan) }

    // Fetch fresh prices / trial_days when opening the buy screen if config isn't populated yet
    LaunchedEffect(Unit) {
        if (offers.isEmpty()) {
            refreshingPlans = true
            account.refresh()
            billingProvider.onForeground()
            refreshingPlans = false
        }
    }

    // Cancel any in-flight checkout linking when leaving the screen before linking completed
    DisposableEffect(account) {
        onDispose {
            if (account.linking.value != LinkingState.Idle) {
                account.cancelLinking()
            }
        }
    }

    // When "Already have Premium? Link this TV" finishes and user presses Done/Cancel
    LaunchedEffect(linkingExisting, linking) {
        if (linkingExisting && linking == LinkingState.Idle) {
            linkingExisting = false
        }
    }

    // Start 1-scan link + upgrade when an unlinked TV enters Step 2
    val activeOffer = selectedOffer
    LaunchedEffect(activeOffer?.plan, accountState is AccountState.Linked) {
        if (activeOffer == null) return@LaunchedEffect
        val target = billingProvider.checkoutTarget(activeOffer.plan, plan, accountState)
        // A store takes the payment on this screen: no phone step, or none left once linked
        if (target is CheckoutTarget.StoreSheet) {
            selectedOffer = null
            if (account.linking.value != LinkingState.Idle) account.cancelLinking()
            context.findActivity()?.let { billingProvider.buy(it, target.plan) }
            return@LaunchedEffect
        }
        startedLinked = target is CheckoutTarget.DirectQr
        if (target is CheckoutTarget.LinkAndUpgradeQr) {
            account.startLinking(deviceName, afterLinkPlan = activeOffer.plan.id)
        }
    }

    // Poll /v1/me every ~4s while Step 2 is open so the TV unlocks within seconds of payment
    LaunchedEffect(activeOffer?.plan, plan.premium) {
        if (activeOffer != null && !plan.premium) {
            account.pollForPremium()
        }
    }

    val leaveStepTwo: () -> Unit = {
        selectedOffer = null
        if (account.linking.value != LinkingState.Idle) {
            account.cancelLinking()
        }
    }

    if (linkingExisting && linking != LinkingState.Idle) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(SlateTheme.colors.canvas),
        ) {
            LinkingScreen(account, deviceName)
        }
        return
    }

    when {
        plan.premium -> {
            PremiumUnlockedContent(
                onDone = onClose,
                modifier = modifier,
            )
        }

        activeOffer != null && !(billingProvider.isStore && accountState is AccountState.Linked) -> {
            val target = remember(activeOffer.plan, plan, accountState, billingProvider) {
                billingProvider.checkoutTarget(activeOffer.plan, plan, accountState)
            }
            PremiumCheckoutQrContent(
                offer = activeOffer,
                trialDays = plan.trialDays,
                target = target,
                linking = linking,
                startedLinked = startedLinked,
                storeCheckout = billingProvider.isStore,
                onRetryLink = { account.startLinking(deviceName, afterLinkPlan = activeOffer.plan.id) },
                onChangePlan = leaveStepTwo,
                onClose = {
                    leaveStepTwo()
                    onClose()
                },
                modifier = modifier,
            )
        }

        else -> {
            PremiumPlansContent(
                feature = feature,
                offers = offers,
                isSignedOut = accountState !is AccountState.Linked,
                isLoading = refreshingPlans && offers.isEmpty(),
                onSelectOffer = { offer -> selectedOffer = offer },
                onLinkExisting = {
                    linkingExisting = true
                    account.startLinking(deviceName)
                },
                onRetryLoad = {
                    scope.launch {
                        refreshingPlans = true
                        account.refresh()
                        refreshingPlans = false
                    }
                },
                onClose = onClose,
                modifier = modifier,
                message = storeMessage,
                onRestore = if (billingProvider.isStore && accountState is AccountState.Linked) billingProvider::restore else null,
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun PremiumPlansContent(
    feature: PremiumFeature,
    offers: List<BillingOffer>,
    isSignedOut: Boolean,
    isLoading: Boolean,
    onSelectOffer: (BillingOffer) -> Unit,
    onLinkExisting: () -> Unit,
    onRetryLoad: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    message: String? = null,
    /** Store builds, once linked. */
    onRestore: (() -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    val firstFocus = remember { FocusRequester() }
    BackHandler(onBack = onClose)
    RequestFocusOnce(firstFocus, offers.firstOrNull()?.plan ?: isLoading)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .trapFocus(),
    ) {
        SlateRgbBar(Modifier.fillMaxWidth().height(SlateSpace.s5).align(Alignment.TopStart))

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = SlateSize.railCollapsed + SlateSize.edgeStart,
                    end = SlateSize.edgeEnd,
                    top = SlateSpace.s32,
                    bottom = SlateSize.edgeBottom,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s36),
        ) {
            // Left column: Saville editorial headline, lede, RGB feature blocks, honest reassurance
            Column(modifier = Modifier.weight(1.04f)) {
                Text(
                    text = feature.headlineTop,
                    style = SlateTheme.typography.displayHero,
                    color = colors.inkPrimary,
                )
                Text(
                    text = feature.headlineSecond,
                    style = SlateTheme.typography.displayHero,
                    color = colors.inkSecondary,
                )
                Spacer(Modifier.height(SlateSpace.s12))
                Text(
                    text = feature.lede,
                    style = SlateTheme.typography.bodySynopsis,
                    color = colors.inkSecondary,
                    modifier = Modifier.widthIn(max = 380.dp),
                )
                Spacer(Modifier.height(SlateSpace.s24))

                if (RECORDING_SUPPORTED) {
                    PremiumPerkItem(
                        blockColor = colors.rgbRed,
                        title = "Downloads & Live TV recording (local DVR)",
                        detail = "Watch films and episodes offline. Record to TV, USB, or LAN folder.",
                    )
                    Spacer(Modifier.height(SlateSpace.s10))
                }
                PremiumPerkItem(
                    blockColor = colors.rgbGreen,
                    title = "Up to 10 devices & unlimited sources",
                    detail = "One account across every room, merging all your sources.",
                )
                Spacer(Modifier.height(SlateSpace.s10))
                PremiumPerkItem(
                    blockColor = colors.rgbBlue,
                    title = "Encrypted sync between devices",
                    detail = "Progress, profiles, favorites, and channel groups stay in step.",
                )

                Spacer(Modifier.height(SlateSpace.s20))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(SlateSize.hairline)
                        .background(colors.hairlineSubtle),
                )
                Spacer(Modifier.height(SlateSpace.s12))
                Text(
                    text = "Every feature of the player stays free. Cancel anytime — nothing on your TV is ever deleted.",
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkMuted,
                )
            }

            // Right column: Tactile plan selector + quiet secondary action
            Column(
                modifier = Modifier.weight(0.96f),
                verticalArrangement = Arrangement.Center,
            ) {
                when {
                    isLoading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                        ) {
                            SlateSpinner(iconSize = 24.dp, fillParent = false)
                            Text(
                                text = "Loading plans…",
                                style = SlateTheme.typography.rowText,
                                color = colors.inkSecondary,
                            )
                        }
                    }

                    offers.isEmpty() -> {
                        Text(
                            text = "Plans aren't available right now",
                            style = SlateTheme.typography.rowHeading,
                            color = colors.inkPrimary,
                        )
                        Spacer(Modifier.height(SlateSpace.s8))
                        Text(
                            text = "Check your connection and try again. Your TV keeps working as it is.",
                            style = SlateTheme.typography.bodySynopsis,
                            color = colors.inkSecondary,
                        )
                        Spacer(Modifier.height(SlateSpace.s20))
                        SlateActionRow {
                            SlateActionButton(
                                onClick = onRetryLoad,
                                modifier = Modifier.focusRequester(firstFocus),
                            ) { ink -> ActionLabel("Try again", ink) }
                            SlateActionButton(onClick = onClose) { ink -> ActionLabel("Close", ink) }
                        }
                    }

                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s12)) {
                            offers.forEachIndexed { index, offer ->
                                PremiumPlanOption(
                                    offer = offer,
                                    onClick = { onSelectOffer(offer) },
                                    modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                                )
                            }
                        }
                        if (message != null) {
                            Spacer(Modifier.height(SlateSpace.s12))
                            Text(
                                text = message,
                                style = SlateTheme.typography.bodySynopsis,
                                color = colors.inkPrimary,
                            )
                        }
                        Spacer(Modifier.height(SlateSpace.s16))
                        SlateActionRow {
                            if (onRestore != null) {
                                SlateActionButton(onClick = onRestore) { ink -> ActionLabel("Restore purchases", ink) }
                            }
                            if (isSignedOut) {
                                SlateActionButton(onClick = onLinkExisting) { ink ->
                                    ActionLabel("Already have Premium? Link this TV", ink)
                                }
                            } else {
                                SlateActionButton(onClick = onClose) { ink ->
                                    ActionLabel("Not now", ink)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PremiumPerkItem(
    blockColor: Color,
    title: String,
    detail: String,
) {
    val colors = SlateTheme.colors
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        Box(
            modifier = Modifier
                .padding(top = SlateSpace.s6)
                .size(width = SlateSize.savilleBlockWidth, height = SlateSize.savilleBlockHeight)
                .background(blockColor),
        )
        Column {
            Text(
                text = title,
                style = SlateTheme.typography.rowText,
                color = colors.inkPrimary,
            )
            Text(
                text = detail,
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun PremiumPlanOption(
    offer: BillingOffer,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    val surface = if (focused) colors.ctaPrimaryBg else colors.rail
    val borderColor = if (focused) colors.ctaPrimaryBg else colors.hairlineCard
    val primaryInk = if (focused) colors.ctaPrimaryInk else colors.inkPrimary
    val secondaryInk = if (focused) colors.ctaPrimaryInk else colors.inkSecondary
    val badgeColor = when {
        focused -> colors.ctaPrimaryInk
        offer.plan == BillingPlan.YEARLY -> colors.rgbBlue
        offer.plan == BillingPlan.LIFETIME -> colors.rgbGreen
        else -> colors.inkSecondary
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(surface, SlateShapes.md)
            .border(SlateSize.hairline, borderColor, SlateShapes.md)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = SlateSpace.s18, vertical = SlateSpace.s14),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
        ) {
            Text(
                text = offer.plan.label,
                style = SlateTheme.typography.rowHeading,
                color = primaryInk,
                maxLines = 1,
            )
            if (!offer.badge.isNullOrBlank()) {
                Text(
                    text = offer.badge,
                    style = SlateTheme.typography.techReadout,
                    color = badgeColor,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = offer.priceLabel,
                style = SlateTheme.typography.rowHeading,
                color = primaryInk,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(SlateSpace.s4))
        Text(
            text = offer.subtitle,
            style = SlateTheme.typography.metaTabular,
            color = secondaryInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun PremiumCheckoutQrContent(
    offer: BillingOffer,
    trialDays: Int?,
    target: CheckoutTarget,
    linking: LinkingState,
    startedLinked: Boolean,
    onRetryLink: () -> Unit,
    onChangePlan: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** The phone step only links the TV; Google Play takes the payment here afterwards. */
    storeCheckout: Boolean = false,
) {
    val colors = SlateTheme.colors
    val primaryFocus = remember { FocusRequester() }

    val waitingLink = target is CheckoutTarget.LinkAndUpgradeQr && linking is LinkingState.Waiting
    val linkExpired = target is CheckoutTarget.LinkAndUpgradeQr && linking is LinkingState.Expired
    val linkFailed = target is CheckoutTarget.LinkAndUpgradeQr && linking is LinkingState.Failed
    val isError = linkExpired || linkFailed || target is CheckoutTarget.Unavailable

    val qrContent: String? = when (target) {
        is CheckoutTarget.DirectQr -> target.qrUrl
        is CheckoutTarget.LinkAndUpgradeQr -> (linking as? LinkingState.Waiting)?.qrContent
        is CheckoutTarget.StoreSheet, is CheckoutTarget.Unavailable -> null
    }
    val shortUrl: String = when (target) {
        is CheckoutTarget.DirectQr -> target.displayUrl
        is CheckoutTarget.LinkAndUpgradeQr -> (linking as? LinkingState.Waiting)?.typedUrl.orEmpty()
        is CheckoutTarget.StoreSheet, is CheckoutTarget.Unavailable -> ""
    }

    BackHandler(onBack = onChangePlan)
    RequestFocusOnce(primaryFocus, if (isError) "error" else "qr")

    var qrBitmap by remember(qrContent) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(qrContent) {
        qrBitmap = qrContent?.let { content ->
            withContext(Dispatchers.Default) {
                generateQrBitmap(content, 512)?.asImageBitmap()
            }
        }
    }

    val statusText = when {
        target is CheckoutTarget.Unavailable -> target.reason
        linkExpired -> "That code expired. Get a new code to continue."
        linkFailed -> (linking as LinkingState.Failed).message
        target is CheckoutTarget.LinkAndUpgradeQr && linking is LinkingState.Starting -> "Preparing your code…"
        target is CheckoutTarget.DirectQr && !startedLinked -> "TV linked — finish checkout on your phone…"
        else -> "Waiting for your phone…"
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .trapFocus(),
    ) {
        SlateRgbBar(Modifier.fillMaxWidth().height(SlateSpace.s5).align(Alignment.TopStart))

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = SlateSize.railCollapsed + SlateSize.edgeStart,
                    end = SlateSize.edgeEnd,
                    top = SlateSpace.s32,
                    bottom = SlateSize.edgeBottom,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s44),
        ) {
            // Left column: Large 240dp white-framed QR + short URL + manual code when unlinked
            Column(
                modifier = Modifier.width(248.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(240.dp)
                        .background(colors.inkPrimary, SlateShapes.md)
                        .padding(SlateSpace.s14),
                    contentAlignment = Alignment.Center,
                ) {
                    val bitmap = qrBitmap
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = "QR code for Slate Premium checkout",
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (!isError) {
                        SlateSpinner(iconSize = 36.dp, fillParent = false)
                    }
                }

                if (shortUrl.isNotBlank()) {
                    Spacer(Modifier.height(SlateSpace.s12))
                    Text(
                        text = shortUrl,
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (waitingLink) {
                    val w = linking as LinkingState.Waiting
                    Spacer(Modifier.height(SlateSpace.s10))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Code",
                            style = SlateTheme.typography.metaTabular,
                            color = colors.inkMuted,
                        )
                        Text(
                            text = w.code,
                            style = SlateTheme.typography.rowText,
                            color = colors.inkPrimary,
                        )
                    }
                    Spacer(Modifier.height(SlateSpace.s2))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Check",
                            style = SlateTheme.typography.metaTabular,
                            color = colors.inkMuted,
                        )
                        Text(
                            text = w.checkNumber,
                            style = SlateTheme.typography.techReadout,
                            color = colors.inkSecondary,
                        )
                    }
                }
            }

            // Right column: Clear heading, chosen plan, 3 dead-simple steps, live spinner status
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (storeCheckout) "LINK THIS TV FIRST" else "FINISH ON YOUR PHONE",
                    style = SlateTheme.typography.displayHero,
                    color = colors.inkPrimary,
                )
                Spacer(Modifier.height(SlateSpace.s10))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
                    Box(
                        Modifier
                            .size(width = SlateSize.savilleBlockWidth, height = SlateSize.savilleBlockHeight)
                            .background(colors.rgbBlue),
                    )
                    Text(
                        text = "${offer.plan.label} · ${offer.priceLabel}",
                        style = SlateTheme.typography.rowHeading,
                        color = colors.inkPrimary,
                        maxLines = 1,
                    )
                    val days = trialDays?.takeIf { it > 0 && offer.plan != BillingPlan.LIFETIME }
                    if (days != null) {
                        Text("·", style = SlateTheme.typography.metaTabular, color = colors.inkMuted)
                        Text(
                            text = "$days-day free trial",
                            style = SlateTheme.typography.techReadout,
                            color = colors.rgbGreen,
                            maxLines = 1,
                        )
                    }
                }

                Spacer(Modifier.height(SlateSpace.s24))

                val instructions = if (storeCheckout) listOf(
                    "Open your phone's camera and point it at this square.",
                    "Tap the link to sign in to your Slate account.",
                    "Keep this screen open — Google Play then asks you to confirm here.",
                ) else listOf(
                    "Open your phone's camera and point it at this square.",
                    "Tap the link to sign in and pay with Apple Pay, Google Pay, or card.",
                    "Keep this screen open — your TV unlocks automatically.",
                )
                Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
                    instructions.forEachIndexed { index, step ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = SlateTheme.typography.rowText,
                                color = colors.inkMuted,
                                modifier = Modifier.width(SlateSpace.s14),
                            )
                            Text(
                                text = step,
                                style = SlateTheme.typography.rowText,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(SlateSpace.s24))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                ) {
                    if (isError) {
                        Box(
                            Modifier
                                .size(width = SlateSize.savilleBlockWidth, height = SlateSize.savilleBlockHeight)
                                .background(colors.stateLive),
                        )
                    } else {
                        SlateSpinner(iconSize = 22.dp, fillParent = false)
                    }
                    Text(
                        text = statusText,
                        style = SlateTheme.typography.bodySynopsis,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.height(SlateSpace.s20))

                SlateActionRow {
                    if (linkExpired || linkFailed) {
                        SlateActionButton(
                            onClick = onRetryLink,
                            modifier = Modifier.focusRequester(primaryFocus),
                        ) { ink -> ActionLabel(if (linkExpired) "Get a new code" else "Try again", ink) }
                    }
                    SlateActionButton(
                        onClick = onChangePlan,
                        modifier = if (linkExpired || linkFailed) Modifier else Modifier.focusRequester(primaryFocus),
                    ) { ink -> ActionLabel("Change plan", ink) }
                    SlateActionButton(onClick = onClose) { ink -> ActionLabel("Close", ink) }
                }
            }
        }
    }
}

@Composable
internal fun PremiumUnlockedContent(
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val doneFocus = remember { FocusRequester() }
    BackHandler(onBack = onDone)
    RequestFocusOnce(doneFocus, "unlocked")

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .trapFocus(),
    ) {
        SlateRgbBar(Modifier.fillMaxWidth().height(SlateSpace.s5).align(Alignment.TopStart))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = SlateSize.railCollapsed + SlateSize.edgeStart,
                    end = SlateSize.edgeEnd,
                ),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start,
        ) {
            SlateRgbMark(Modifier.size(48.dp))
            Spacer(Modifier.height(SlateSpace.s20))
            Text(
                text = "YOU'RE ON SLATE PREMIUM",
                style = SlateTheme.typography.displayHero,
                color = colors.inkPrimary,
            )
            Spacer(Modifier.height(SlateSpace.s12))
            Text(
                text = if (RECORDING_SUPPORTED) {
                    "Downloads, Live TV DVR recording, up to 10 devices, unlimited sources, and encrypted sync are now unlocked on this TV."
                } else {
                    "Up to 10 devices, unlimited sources, and encrypted sync are now unlocked on this TV."
                },
                style = SlateTheme.typography.bodySynopsis,
                color = colors.inkSecondary,
                modifier = Modifier.widthIn(max = 520.dp),
            )
            Spacer(Modifier.height(SlateSpace.s28))
            SlateActionRow {
                SlateActionButton(
                    onClick = onDone,
                    modifier = Modifier.focusRequester(doneFocus),
                ) { ink -> ActionLabel("Done", ink) }
            }
        }
    }
}

private val PreviewPlan = PlanState(
    premium = false,
    limitsEnforced = true,
    premiumAvailable = true,
    maxPlaylists = 1,
    maxDevices = 1,
    price = Price(monthly = "$2.99 a month", yearly = "$19.99 a year", lifetime = "$49.99 once"),
    trialDays = 14,
    accountUrl = "https://account.getslate.fyi",
)

@Preview(name = "Premium Plans", widthDp = 960, heightDp = 540, backgroundColor = 0xFF0C0C0E, showBackground = true)
@Composable
private fun PremiumPlansPreview() {
    val offers = DirectQrBillingProvider("https://account.getslate.fyi").offers(PreviewPlan)
    SlateTheme {
        PremiumPlansContent(
            feature = PremiumFeature.GENERAL,
            offers = offers,
            isSignedOut = true,
            isLoading = false,
            onSelectOffer = {},
            onLinkExisting = {},
            onRetryLoad = {},
            onClose = {},
        )
    }
}

@Preview(name = "Premium Phone QR", widthDp = 960, heightDp = 540, backgroundColor = 0xFF0C0C0E, showBackground = true)
@Composable
private fun PremiumCheckoutQrPreview() {
    val offers = DirectQrBillingProvider("https://account.getslate.fyi").offers(PreviewPlan)
    SlateTheme {
        PremiumCheckoutQrContent(
            offer = offers.first(),
            trialDays = 14,
            target = CheckoutTarget.LinkAndUpgradeQr(BillingPlan.YEARLY),
            linking = LinkingState.Waiting(
                code = "ABCD-2345",
                checkNumber = "123 456",
                qrContent = "https://account.getslate.fyi/link#c=ABCD2345&p=preview&next=upgrade&plan=yearly",
                typedUrl = "account.getslate.fyi/link",
                expiresAt = Long.MAX_VALUE,
            ),
            startedLinked = false,
            onRetryLink = {},
            onChangePlan = {},
            onClose = {},
        )
    }
}

@Preview(name = "Premium Unlocked", widthDp = 960, heightDp = 540, backgroundColor = 0xFF0C0C0E, showBackground = true)
@Composable
private fun PremiumUnlockedPreview() {
    SlateTheme {
        PremiumUnlockedContent(onDone = {})
    }
}
