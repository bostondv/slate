package com.slate.tv.data.cloud

import android.app.Activity
import com.slate.tv.BuildConfig
import com.slate.tv.data.dvr.RECORDING_SUPPORTED
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
            "Add downloads to watch offline, Live TV DVR recording, up to 10 devices, unlimited sources, and encrypted sync."
        } else {
            "Add up to 10 devices, unlimited sources, and encrypted sync across every room."
        },
    ),
    MULTIPLE_PLAYLISTS(
        headlineTop = "ADD UNLIMITED",
        headlineSecond = "SOURCES.",
        lede = "Keep every source in one calm library, merged and deduplicated automatically on your TV.",
    ),
    MULTI_TV(
        headlineTop = "WATCH ON",
        headlineSecond = "UP TO 10 DEVICES.",
        lede = "Link your TVs, phones, and tablets to one Slate account, with playlists and profiles ready on each.",
    ),
    TV_SYNC(
        headlineTop = "KEEP EVERY TV",
        headlineSecond = "IN STEP.",
        lede = "Encrypted sync carries playlists, profiles, watch progress, favorites, and channel groups between your devices.",
    ),
    DVR_RECORDING(
        headlineTop = "RECORD LIVE TV",
        headlineSecond = "FOR LATER.",
        lede = "Upgrade to Slate Premium for DVR recording along with up to 10 devices, unlimited sources, and encrypted sync.",
    ),
    DOWNLOADS(
        headlineTop = "WATCH IT",
        headlineSecond = "OFFLINE.",
        lede = "Upgrade to Slate Premium to download films and episodes, along with up to 10 devices, unlimited sources, and encrypted sync.",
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
 * or [onBlocked] (e.g. a store with nothing to sell right now).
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

    /** Linked TV in the Play build: Google Play's own purchase screen. */
    data class StoreSheet(val plan: BillingPlan) : CheckoutTarget

    /** This build cannot check out. */
    data class Unavailable(val reason: String) : CheckoutTarget
}

private val NO_CHANGES: StateFlow<Any> = MutableStateFlow(Unit)
private val NO_MESSAGE: StateFlow<String?> = MutableStateFlow(null)

/**
 * Decouples the Premium UI from the underlying payment rail.
 * - `direct` builds use [DirectQrBillingProvider] (Stripe Checkout via 1-scan phone QR).
 * - `play` builds use [PlayBillingProvider] (Google Play Billing).
 */
interface BillingProvider {
    /** False while there is nothing to sell. */
    val supportsInAppCheckout: Boolean

    /** Ordered plans available to show on the buy screen; empty when billing is unavailable. */
    fun offers(plan: PlanState): List<BillingOffer>

    /** Resolves how to check out for [selected] given current [plan] and [account]. */
    fun checkoutTarget(
        selected: BillingPlan,
        plan: PlanState,
        account: AccountState,
    ): CheckoutTarget

    /** True when a store takes the payment on the TV itself. */
    val isStore: Boolean get() = false

    /** Emits when [offers] or [supportsInAppCheckout] change. */
    val changes: StateFlow<Any> get() = NO_CHANGES

    /** What the store has to say about the last purchase or restore. */
    val message: StateFlow<String?> get() = NO_MESSAGE

    /** Store builds only: the store's purchase screen, and handing over what was already bought. */
    fun buy(activity: Activity, plan: BillingPlan) = Unit
    fun restore() = Unit
    fun onForeground() = Unit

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

/** Product ids in Play Console; the server knows the same two. */
const val PLAY_SUBSCRIPTION = "premium"
const val PLAY_LIFETIME = "premium_lifetime"

/** A plan as Google Play sells it to this viewer: its own currency, and the trial only when they may have it. */
data class StoreProduct(val plan: BillingPlan, val price: String, val trialDays: Int = 0)

data class StorePurchase(val productId: String, val token: String, val pending: Boolean)

/** The calls into Google Play's billing library, which only the Play build contains. */
interface StoreGateway {
    val products: StateFlow<List<StoreProduct>>

    /** What a purchase screen ended with: the purchases, or null when Google Play could not take the payment. */
    val updates: Flow<List<StorePurchase>?>

    suspend fun load()

    /** Everything this Google account owns; null when Google Play cannot be asked. */
    suspend fun owned(): List<StorePurchase>?

    /** Opens Google Play's purchase screen. False when it cannot be shown. */
    fun buy(activity: Activity, plan: BillingPlan, accountId: String): Boolean
}

/**
 * Google Play Billing. Google takes the money on the TV; the server verifies each purchase with Google and gives the
 * account Premium, so a purchase is only offered to a linked TV and only while the server can verify it.
 */
class PlayBillingProvider(
    private val gateway: StoreGateway,
    private val account: AccountRepository,
    private val scope: CoroutineScope,
) : BillingProvider {
    private val _message = MutableStateFlow<String?>(null)
    override val message: StateFlow<String?> = _message.asStateFlow()
    override val isStore: Boolean = true
    override val changes: StateFlow<Any> = gateway.products
    override val supportsInAppCheckout: Boolean get() = gateway.products.value.isNotEmpty()

    init {
        scope.launch {
            gateway.updates.collect { bought ->
                if (bought == null) _message.value = "Google Play could not take the payment. Nothing was charged."
                else claim(bought)
            }
        }
        // A TV that has just been linked may already have a purchase to hand over
        scope.launch { account.account.collect { if (it is AccountState.Linked) sync() } }
    }

    override fun offers(plan: PlanState): List<BillingOffer> {
        if (!plan.playBilling) return emptyList()
        return gateway.products.value.sortedBy { it.plan.ordinal }.map { product ->
            val trial = if (product.trialDays > 0) "${product.trialDays}-day free trial · " else ""
            when (product.plan) {
                BillingPlan.YEARLY -> BillingOffer(product.plan, "${product.price} a year", "Best value", "${trial}Renews yearly · Cancel anytime")
                BillingPlan.MONTHLY -> BillingOffer(product.plan, "${product.price} a month", null, "${trial}Renews monthly · Cancel anytime")
                BillingPlan.LIFETIME -> BillingOffer(product.plan, "${product.price} once", "Launch offer", "Pay once · No renewals")
            }
        }
    }

    override fun canOfferUpgrade(plan: PlanState, isKids: Boolean): Boolean =
        plan.playBilling && super.canOfferUpgrade(plan, isKids)

    override fun checkoutTarget(selected: BillingPlan, plan: PlanState, account: AccountState): CheckoutTarget =
        if (account is AccountState.Linked) CheckoutTarget.StoreSheet(selected) else CheckoutTarget.LinkAndUpgradeQr(selected)

    override fun buy(activity: Activity, plan: BillingPlan) {
        _message.value = null
        val accountId = account.accountId()
        if (accountId == null || !gateway.buy(activity, plan, accountId)) {
            _message.value = "Google Play is not available right now. Try again later."
        }
    }

    override fun restore() {
        _message.value = "Checking Google Play…"
        scope.launch {
            val owned = gateway.owned()
            when {
                owned == null -> _message.value = "Google Play is not available right now. Try again later."
                owned.isEmpty() -> _message.value = "Google Play has no Premium purchase for this account."
                else -> claim(owned)
            }
        }
    }

    override fun onForeground() {
        scope.launch { sync() }
    }

    private suspend fun sync() {
        gateway.load()
        if (account.account.value is AccountState.Linked) gateway.owned()?.let { claim(it) }
    }

    private suspend fun claim(purchases: List<StorePurchase>) {
        if (purchases.isEmpty() || account.account.value !is AccountState.Linked) return
        // Lifetime last, so it is what replaces a subscription
        val results = purchases.sortedBy { it.productId == PLAY_LIFETIME }.map {
            if (it.pending) PlayClaim.PENDING else account.claimPlayPurchase(it.productId, it.token)
        }
        _message.value = when {
            PlayClaim.GRANTED in results -> null
            PlayClaim.PENDING in results -> "Payment pending. Premium switches on when Google Play confirms it."
            PlayClaim.IN_USE in results -> "That Google Play purchase belongs to another Slate account. Sign in to that one."
            PlayClaim.FAILED in results -> "Your purchase is safe, but Slate could not confirm it yet. Choose Restore purchases to try again."
            else -> "Google Play has no active Premium purchase for this account."
        }
    }
}
