package com.slate.tv.ui.touch

import com.slate.tv.data.cloud.CheckoutTarget
import com.slate.tv.data.cloud.BillingPlan
import com.slate.tv.data.cloud.LimitPrompt
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.data.cloud.PlanState
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.dvr.RECORDING_SUPPORTED

/* The words for plan limits, linking and Premium on a phone or tablet. */

data class LimitWords(
    val title: String,
    val body: String,
    /** "Use it on this phone", when the playlists are in use on another device. */
    val moveLabel: String?,
    /** The offer behind "Get Premium"; null hides it. */
    val premium: PremiumFeature?,
    val dismissLabel: String,
)

fun limitWords(prompt: LimitPrompt, device: String, showPremium: Boolean, accountUrl: String?): LimitWords {
    val plans = if (showPremium) "" else accountUrl?.let { " Plans are at ${it.removePrefix("https://")}." }.orEmpty()
    return when (prompt) {
        is LimitPrompt.ActiveElsewhere -> LimitWords(
            title = "Slate is set up on another device",
            body = "The free plan covers one device. You can use your playlists on this $device instead." + plans,
            moveLabel = "Use it on this $device",
            premium = PremiumFeature.MULTI_TV.takeIf { showPremium },
            dismissLabel = "Not now",
        )
        is LimitPrompt.PlaylistLimit -> LimitWords(
            title = "Source limit reached",
            body = "Your plan allows ${prompt.max} ${if (prompt.max == 1) "source" else "sources"}. " +
                "Everything you have stays; remove one in Settings to add another." + plans,
            moveLabel = null,
            premium = PremiumFeature.MULTIPLE_PLAYLISTS.takeIf { showPremium },
            dismissLabel = "OK",
        )
    }
}

data class LinkWords(val title: String, val body: String, val action: String?)

/** The heading, explanation and main button for where linking stands; null when not linking. */
fun linkWords(state: LinkingState, device: String, plan: PlanState): LinkWords? = when (state) {
    LinkingState.Idle -> null
    LinkingState.Starting -> LinkWords("Link this $device", "Getting a code…", null)
    is LinkingState.Waiting -> LinkWords(
        "Link this $device",
        "Sign in and approve this $device in your browser, then come back here.",
        "Open approval page",
    )
    LinkingState.Expired -> LinkWords("That code expired", "Codes only work for a short while.", "Get a new code")
    is LinkingState.Failed -> LinkWords("Couldn't link this $device", state.message, "Try again")
    LinkingState.Linked -> LinkWords(
        "This $device is linked",
        if (plan.premium || !plan.limitsEnforced) {
            "Playlists, profiles, history and favorites now stay the same on your devices."
        } else {
            "Everything on this $device stays as it is. The free plan doesn't sync between devices."
        },
        "Done",
    )
}

/** What choosing a plan does next. */
sealed interface PremiumStep {
    data class Buy(val plan: BillingPlan) : PremiumStep
    data class Browser(val url: String) : PremiumStep
    /** Link first; [afterLinkPlan] sends the approval page on to checkout, never in a store build. */
    data class Link(val afterLinkPlan: String?) : PremiumStep
    data class Unavailable(val reason: String) : PremiumStep
}

fun premiumStep(isStore: Boolean, target: CheckoutTarget): PremiumStep = when (target) {
    is CheckoutTarget.StoreSheet -> PremiumStep.Buy(target.plan)
    // A store build may not lead to checkout anywhere else
    is CheckoutTarget.DirectQr ->
        if (isStore) PremiumStep.Unavailable("Buy Premium through Google Play.") else PremiumStep.Browser(target.qrUrl)
    is CheckoutTarget.LinkAndUpgradeQr -> PremiumStep.Link(target.plan.id.takeUnless { isStore })
    is CheckoutTarget.Unavailable -> PremiumStep.Unavailable(target.reason)
}

data class PremiumCopy(val headline: String, val lede: String)

fun premiumCopy(feature: PremiumFeature): PremiumCopy {
    val rest = "up to 10 devices, unlimited sources, and encrypted sync"
    return when (feature) {
        PremiumFeature.GENERAL -> PremiumCopy(
            "ONE HOME.\nEVERY SCREEN IN STEP.",
            if (RECORDING_SUPPORTED) "Add downloads, Live TV recording, $rest." else "Add $rest.",
        )
        PremiumFeature.MULTIPLE_PLAYLISTS -> PremiumCopy(
            "ADD UNLIMITED\nSOURCES.",
            "Keep every source in one library, merged and without doubles.",
        )
        PremiumFeature.MULTI_TV -> PremiumCopy(
            "WATCH ON\nUP TO 10 DEVICES.",
            "Use one Slate account on all your devices. The free plan covers one device.",
        )
        PremiumFeature.TV_SYNC -> PremiumCopy(
            "KEEP EVERY DEVICE\nIN STEP.",
            "Encrypted sync carries playlists, profiles, watch progress, favorites and channel groups between your devices.",
        )
        PremiumFeature.DVR_RECORDING -> PremiumCopy(
            "RECORD LIVE TV\nFOR LATER.",
            "Premium adds recording, along with $rest.",
        )
        PremiumFeature.DOWNLOADS -> PremiumCopy(
            "WATCH IT\nOFFLINE.",
            "Premium adds downloads of films and episodes, along with $rest.",
        )
    }
}
