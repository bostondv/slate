package com.slate.tv.data.cloud

import com.slate.tv.data.dvr.RECORDING_SUPPORTED
import com.slate.tv.BuildConfig

/** Plans offered by Slate Premium, in display order on the TV buy screen. */
enum class BillingPlan(val id: String, val label: String) {
    YEARLY("yearly", "Yearly"),
    MONTHLY("monthly", "Monthly"),
    LIFETIME("lifetime", "Lifetime"),
    ;

    companion object {
        fun fromId(id: String?): BillingPlan? = entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }
    }
}

/**
 * Every current and future Premium capability routes through the same buy screen with contextual
 * headline and lede copy. Keep adding future gates here (e.g. DVR recording) rather than building
 * bespoke upsell dialogs.
 */
enum class PremiumFeature(
    val headlineTop: String,
    val headlineSecond: String,
    val lede: String,
) {
    GENERAL(
        headlineTop = "ONE HOME.",
        headlineSecond = "EVERY TV IN STEP.",
        lede = if (RECORDING_SUPPORTED) {
            "Add Live TV DVR recording, up to 10 TVs, unlimited sources, and encrypted sync across every room."
        } else {
            "Add up to 10 TVs, unlimited sources, and encrypted sync across every room."
        },
    ),
    MULTIPLE_PLAYLISTS(
        headlineTop = "ADD UNLIMITED",
        headlineSecond = "SOURCES.",
        lede = "Keep every source in one calm library, merged and deduplicated automatically on your TV.",
    ),
    MULTI_TV(
        headlineTop = "WATCH ON",
        headlineSecond = "UP TO 10 TVS.",
        lede = "Link every TV in your home to one Slate account, with playlists and profiles ready in every room.",
    ),
    TV_SYNC(
        headlineTop = "KEEP EVERY TV",
        headlineSecond = "IN STEP.",
        lede = "Encrypted sync carries playlists, profiles, watch progress, favorites, and channel groups between your TVs.",
    ),
    DVR_RECORDING(
        headlineTop = "RECORD LIVE TV",
        headlineSecond = "FOR LATER.",
        lede = "Upgrade to Slate Premium for DVR recording along with up to 10 TVs, unlimited sources, and encrypted sync.",
    ),
    ;

    val headline: String get() = "$headlineTop\n$headlineSecond"
}

/** Returns true when this [PlanState] allows [feature] without upgrading. */
fun PlanState.allowsFeature(feature: PremiumFeature): Boolean {
    if (premium || !limitsEnforced) return true
    return feature == PremiumFeature.GENERAL
}

/**
 * Clean gate helper for current and future Premium features.
 * Executes [onAllowed] when permitted; otherwise routes to [onUpgrade] (if checkout is available)
 * or [onBlocked] (e.g. Play Store build without in-app billing yet).
 */
inline fun gatePremiumFeature(
    feature: PremiumFeature,
    plan: PlanState,
    billingProvider: BillingProvider,
    isKids: Boolean,
    onAllowed: () -> Unit,
    onUpgrade: (PremiumFeature) -> Unit,
    onBlocked: () -> Unit = {},
) {
    when {
        plan.allowsFeature(feature) -> onAllowed()
        billingProvider.canOfferUpgrade(plan, isKids) -> onUpgrade(feature)
        else -> onBlocked()
    }
}

/** One purchasable plan formatted for the TV plan selector. */
data class BillingOffer(
    val plan: BillingPlan,
    val priceLabel: String,
    val badge: String? = null,
    val subtitle: String,
)

/** How the TV completes checkout for a chosen [BillingPlan]. */
sealed interface CheckoutTarget {
    /** TV is already linked: scan QR directly to `/upgrade?plan=<id>`. */
    data class DirectQr(
        val plan: BillingPlan,
        val qrUrl: String,
        val displayUrl: String,
    ) : CheckoutTarget

    /** TV is not linked yet: 1-scan link + upgrade QR (server redirects to `/upgrade?plan=<id>` after linking). */
    data class LinkAndUpgradeQr(
        val plan: BillingPlan,
    ) : CheckoutTarget

    /** Placeholder for stores where checkout is not active yet (e.g. Play Store prior to BillingClient). */
    data class Unavailable(val reason: String) : CheckoutTarget
}

/**
 * Decouples the Premium UI from the underlying payment rail.
 * - `direct` builds use [DirectQrBillingProvider] (Stripe Checkout via 1-scan phone QR).
 * - `play` builds use [PlayBillingProvider] (disabled placeholder ready for Google Play BillingClient).
 */
interface BillingProvider {
    /** False in store builds where external checkout is prohibited and native billing isn't wired yet. */
    val supportsInAppCheckout: Boolean

    /** Ordered plans available to show on the buy screen; empty when billing is unavailable. */
    fun offers(plan: PlanState): List<BillingOffer>

    /** Resolves how to check out for [selected] given current [plan] and [account]. */
    fun checkoutTarget(
        selected: BillingPlan,
        plan: PlanState,
        account: AccountState,
    ): CheckoutTarget

    /** True when calm upsell entry points may be shown for this profile and plan state. */
    fun canOfferUpgrade(plan: PlanState, isKids: Boolean): Boolean =
        supportsInAppCheckout && !plan.premium && plan.premiumAvailable && !isKids
}

/** Direct-distribution billing via Stripe Checkout on the user's phone (1-scan QR flow). */
class DirectQrBillingProvider(
    private val fallbackHost: String = BuildConfig.CLOUD_HOST,
) : BillingProvider {
    override val supportsInAppCheckout: Boolean = true

    override fun offers(plan: PlanState): List<BillingOffer> {
        val price = plan.price ?: return emptyList()
        val trial = plan.trialDays?.takeIf { it > 0 }
        return buildList {
            price.yearly?.let { amount ->
                add(
                    BillingOffer(
                        plan = BillingPlan.YEARLY,
                        priceLabel = amount,
                        badge = "Best value",
                        subtitle = if (trial != null) "$trial-day free trial · Cancel anytime" else "Billed yearly · Cancel anytime",
                    ),
                )
            }
            price.monthly?.let { amount ->
                add(
                    BillingOffer(
                        plan = BillingPlan.MONTHLY,
                        priceLabel = amount,
                        badge = null,
                        subtitle = if (trial != null) "$trial-day free trial · Cancel anytime" else "Billed monthly · Cancel anytime",
                    ),
                )
            }
            price.lifetime?.let { amount ->
                add(
                    BillingOffer(
                        plan = BillingPlan.LIFETIME,
                        priceLabel = amount,
                        badge = "Launch offer",
                        subtitle = "Pay once · No renewals",
                    ),
                )
            }
        }
    }

    override fun checkoutTarget(
        selected: BillingPlan,
        plan: PlanState,
        account: AccountState,
    ): CheckoutTarget {
        if (account !is AccountState.Linked) {
            return CheckoutTarget.LinkAndUpgradeQr(selected)
        }
        val base = (plan.accountUrl ?: fallbackHost).trimEnd('/')
        val qrUrl = "$base/upgrade?plan=${selected.id}"
        val displayUrl = "${base.removePrefix("https://").removePrefix("http://")}/upgrade"
        return CheckoutTarget.DirectQr(
            plan = selected,
            qrUrl = qrUrl,
            displayUrl = displayUrl,
        )
    }
}

/**
 * Play Store billing placeholder. Keeps `-Pslate.store=play` 100% compliant (zero external prices,
 * zero QR checkout links) while letting Google Play BillingClient plug straight into [BillingProvider]
 * later without rewriting the TV UI.
 */
class PlayBillingProvider : BillingProvider {
    override val supportsInAppCheckout: Boolean = false

    override fun offers(plan: PlanState): List<BillingOffer> = emptyList()

    override fun checkoutTarget(
        selected: BillingPlan,
        plan: PlanState,
        account: AccountState,
    ): CheckoutTarget = CheckoutTarget.Unavailable("Google Play billing is not enabled in this build.")
}

fun createBillingProvider(
    playStore: Boolean = BuildConfig.STORE == "play",
    fallbackHost: String = BuildConfig.CLOUD_HOST,
): BillingProvider = if (playStore) PlayBillingProvider() else DirectQrBillingProvider(fallbackHost)
