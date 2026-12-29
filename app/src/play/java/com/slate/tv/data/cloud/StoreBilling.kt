package com.slate.tv.data.cloud

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Period
import kotlin.coroutines.resume

fun createBillingProvider(context: Context, account: AccountRepository, scope: CoroutineScope): BillingProvider =
    PlayBillingProvider(PlayStoreGateway(context.applicationContext), account, scope)

private class PlayStoreGateway(context: Context) : StoreGateway {
    private val _products = MutableStateFlow<List<StoreProduct>>(emptyList())
    override val products: StateFlow<List<StoreProduct>> = _products.asStateFlow()
    private val purchaseResults = Channel<List<StorePurchase>?>(Channel.UNLIMITED)
    override val updates: Flow<List<StorePurchase>?> = purchaseResults.receiveAsFlow()

    /** What to hand back to Google to buy each plan. */
    private val buying = HashMap<BillingPlan, Pair<ProductDetails, String?>>()
    private val connecting = Mutex()

    private val client = BillingClient.newBuilder(context)
        .setListener { result, purchases ->
            when (result.responseCode) {
                BillingClient.BillingResponseCode.OK -> purchaseResults.trySend(purchases.orEmpty().map(::toPurchase))
                BillingClient.BillingResponseCode.USER_CANCELED -> Unit
                // Bought before and never handed over: Restore finds it
                BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> purchaseResults.trySend(emptyList())
                else -> purchaseResults.trySend(null)
            }
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    private suspend fun connect(): Boolean = connecting.withLock {
        if (client.isReady) return true
        suspendCancellableCoroutine { done ->
            client.startConnection(
                object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) {
                        if (done.isActive) done.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
                    }

                    override fun onBillingServiceDisconnected() {
                        if (done.isActive) done.resume(false)
                    }
                },
            )
        }
    }

    override suspend fun load() {
        if (!connect()) return
        val subscription = details(PLAY_SUBSCRIPTION, BillingClient.ProductType.SUBS)
        val lifetime = details(PLAY_LIFETIME, BillingClient.ProductType.INAPP)
        val found = ArrayList<StoreProduct>()
        for (plan in listOf(BillingPlan.YEARLY, BillingPlan.MONTHLY)) {
            val offers = subscription?.subscriptionOfferDetails.orEmpty().filter { it.basePlanId == plan.id }
            // Google lists the trial only for someone who may still have it
            val offer = offers.maxByOrNull { trialDays(it) } ?: continue
            val price = offer.pricingPhases.pricingPhaseList.lastOrNull { it.priceAmountMicros > 0 } ?: continue
            buying[plan] = subscription!! to offer.offerToken
            found += StoreProduct(plan, price.formattedPrice, trialDays(offer))
        }
        lifetime?.oneTimePurchaseOfferDetails?.let {
            buying[BillingPlan.LIFETIME] = lifetime to null
            found += StoreProduct(BillingPlan.LIFETIME, it.formattedPrice)
        }
        if (found.isNotEmpty()) _products.value = found
    }

    private fun trialDays(offer: ProductDetails.SubscriptionOfferDetails): Int =
        offer.pricingPhases.pricingPhaseList.firstOrNull { it.priceAmountMicros == 0L }
            ?.let { runCatching { Period.parse(it.billingPeriod).days }.getOrDefault(0) } ?: 0

    private suspend fun details(id: String, type: String): ProductDetails? = suspendCancellableCoroutine { done ->
        val product = QueryProductDetailsParams.Product.newBuilder().setProductId(id).setProductType(type).build()
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()) { _, result ->
            if (done.isActive) done.resume(result.productDetailsList.firstOrNull())
        }
    }

    private suspend fun ownedOf(type: String): List<StorePurchase>? = suspendCancellableCoroutine { done ->
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(type).build()) { result, purchases ->
            if (done.isActive) {
                done.resume(
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) purchases.map(::toPurchase) else null,
                )
            }
        }
    }

    override suspend fun owned(): List<StorePurchase>? {
        if (!connect()) return null
        val subscriptions = ownedOf(BillingClient.ProductType.SUBS) ?: return null
        val once = ownedOf(BillingClient.ProductType.INAPP) ?: return null
        return subscriptions + once
    }

    private fun toPurchase(purchase: Purchase) = StorePurchase(
        productId = purchase.products.firstOrNull().orEmpty(),
        token = purchase.purchaseToken,
        pending = purchase.purchaseState == Purchase.PurchaseState.PENDING,
    )

    override fun buy(activity: Activity, plan: BillingPlan, accountId: String): Boolean {
        val (product, offerToken) = buying[plan] ?: return false
        val line = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product)
        offerToken?.let(line::setOfferToken)
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(line.build()))
            .setObfuscatedAccountId(accountId)
            .build()
        return client.launchBillingFlow(activity, params).responseCode == BillingClient.BillingResponseCode.OK
    }
}
