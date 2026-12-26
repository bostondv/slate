package com.slate.tv.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillingProviderTest {

    private val freePlanWithPrices = PlanState(
        premium = false,
        limitsEnforced = true,
        premiumAvailable = true,
        maxPlaylists = 1,
        maxDevices = 1,
        price = Price(monthly = "$2.99 a month", yearly = "$19.99 a year", lifetime = "$49.99 once"),
        trialDays = 14,
        accountUrl = "https://account.getslate.fyi",
    )

    @Test
    fun `direct provider orders Yearly, Monthly, Lifetime with trial and launch copy`() {
        val provider = DirectQrBillingProvider("https://account.getslate.fyi")
        val offers = provider.offers(freePlanWithPrices)

        assertEquals(listOf(BillingPlan.YEARLY, BillingPlan.MONTHLY, BillingPlan.LIFETIME), offers.map { it.plan })
        assertEquals("Best value", offers[0].badge)
        assertEquals("$19.99 a year", offers[0].priceLabel)
        assertEquals("14-day free trial · Cancel anytime", offers[0].subtitle)

        assertNull(offers[1].badge)
        assertEquals("$2.99 a month", offers[1].priceLabel)
        assertEquals("14-day free trial · Cancel anytime", offers[1].subtitle)

        assertEquals("Launch offer", offers[2].badge)
        assertEquals("$49.99 once", offers[2].priceLabel)
        assertEquals("Pay once · No renewals", offers[2].subtitle)
    }

    @Test
    fun `direct provider omits null prices and handles absent trialDays`() {
        val provider = DirectQrBillingProvider("https://account.getslate.fyi")
        val offers = provider.offers(
            freePlanWithPrices.copy(
                price = Price(monthly = "$2.99 a month", yearly = null, lifetime = "$49.99 once"),
                trialDays = null,
            ),
        )

        assertEquals(listOf(BillingPlan.MONTHLY, BillingPlan.LIFETIME), offers.map { it.plan })
        assertEquals("Billed monthly · Cancel anytime", offers[0].subtitle)
    }

    @Test
    fun `direct provider chooses 1-scan link QR when signed out and direct upgrade QR when linked`() {
        val provider = DirectQrBillingProvider("https://fallback.example")

        val unlinked = provider.checkoutTarget(BillingPlan.YEARLY, freePlanWithPrices, AccountState.SignedOut())
        assertEquals(CheckoutTarget.LinkAndUpgradeQr(BillingPlan.YEARLY), unlinked)

        val linked = provider.checkoutTarget(BillingPlan.MONTHLY, freePlanWithPrices, AccountState.Linked("b***@g***.com"))
        assertEquals(
            CheckoutTarget.DirectQr(
                plan = BillingPlan.MONTHLY,
                qrUrl = "https://account.getslate.fyi/upgrade?plan=monthly",
                displayUrl = "account.getslate.fyi/upgrade",
            ),
            linked,
        )
    }

    @Test
    fun `play billing provider hides all prices, offers, and upsell entry points`() {
        val provider = PlayBillingProvider()
        assertFalse(provider.supportsInAppCheckout)
        assertTrue(provider.offers(freePlanWithPrices).isEmpty())
        assertFalse(provider.canOfferUpgrade(freePlanWithPrices, isKids = false))
        assertTrue(
            provider.checkoutTarget(BillingPlan.YEARLY, freePlanWithPrices, AccountState.SignedOut()) is CheckoutTarget.Unavailable,
        )
    }

    @Test
    fun `canOfferUpgrade respects premium state, availability, and Kids mode`() {
        val provider = DirectQrBillingProvider("https://account.getslate.fyi")
        assertTrue(provider.canOfferUpgrade(freePlanWithPrices, isKids = false))
        assertFalse(provider.canOfferUpgrade(freePlanWithPrices, isKids = true))
        assertFalse(provider.canOfferUpgrade(freePlanWithPrices.copy(premium = true), isKids = false))
        assertFalse(provider.canOfferUpgrade(freePlanWithPrices.copy(premiumAvailable = false), isKids = false))
    }

    @Test
    fun `gatePremiumFeature routes cleanly across free, premium, kids, and play`() {
        val direct = DirectQrBillingProvider("https://account.getslate.fyi")
        val play = PlayBillingProvider()

        var allowed = 0
        var upgraded: PremiumFeature? = null
        var blocked = 0

        gatePremiumFeature(
            feature = PremiumFeature.DVR_RECORDING,
            plan = freePlanWithPrices,
            billingProvider = direct,
            isKids = false,
            onAllowed = { allowed++ },
            onUpgrade = { upgraded = it },
            onBlocked = { blocked++ },
        )
        assertEquals(0, allowed)
        assertEquals(PremiumFeature.DVR_RECORDING, upgraded)
        assertEquals(0, blocked)

        upgraded = null
        gatePremiumFeature(
            feature = PremiumFeature.MULTIPLE_PLAYLISTS,
            plan = freePlanWithPrices.copy(premium = true),
            billingProvider = direct,
            isKids = false,
            onAllowed = { allowed++ },
            onUpgrade = { upgraded = it },
            onBlocked = { blocked++ },
        )
        assertEquals(1, allowed)
        assertNull(upgraded)

        gatePremiumFeature(
            feature = PremiumFeature.TV_SYNC,
            plan = freePlanWithPrices,
            billingProvider = play,
            isKids = false,
            onAllowed = { allowed++ },
            onUpgrade = { upgraded = it },
            onBlocked = { blocked++ },
        )
        assertEquals(1, blocked)
        assertNull(upgraded)
    }
}
