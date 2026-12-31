package com.slate.tv.ui.touch

import com.slate.tv.data.cloud.BillingPlan
import com.slate.tv.data.cloud.CheckoutTarget
import com.slate.tv.data.cloud.LimitPrompt
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.data.cloud.PlanState
import com.slate.tv.data.cloud.PremiumFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchWordsTest {

    @Test
    fun theDeviceIsNamedByItsSmallestWidth() {
        assertEquals("phone", deviceWord(smallestWidthDp = 412))
        assertEquals("tablet", deviceWord(smallestWidthDp = 800))
    }

    @Test
    fun sharedMessagesDoNotCallAPhoneATv() {
        assertEquals("That doesn't match a playlist on this phone.", touchWords("That doesn't match a playlist on this TV.", "phone"))
        assertEquals("Your tablet connects on its own.", touchWords("Your TV connects on its own.", "tablet"))
        assertEquals("TV Shows", touchWords("TV Shows", "phone"))
    }

    @Test
    fun setUpElsewhereSaysDeviceNotTv() {
        val words = limitWords(LimitPrompt.ActiveElsewhere(listOf(1), 0), "phone", showPremium = true, accountUrl = null)
        assertEquals("Slate is set up on another device", words.title)
        assertEquals("Use it on this phone", words.moveLabel)
        assertEquals(PremiumFeature.MULTI_TV, words.premium)
        assertTrue("one device" in words.body)
        assertFalse("TV" in words.title + words.body)
    }

    @Test
    fun aSourceLimitKeepsEverythingAndOffersNoPlanSiteWhenThereIsNone() {
        val words = limitWords(LimitPrompt.PlaylistLimit(1), "tablet", showPremium = false, accountUrl = null)
        assertNull(words.premium)
        assertNull(words.moveLabel)
        assertEquals("Your plan allows 1 source. Everything you have stays; remove one in Settings to add another.", words.body)
        val direct = limitWords(LimitPrompt.PlaylistLimit(1), "tablet", showPremium = false, accountUrl = "https://account.getslate.fyi")
        assertTrue(direct.body.endsWith(" Plans are at account.getslate.fyi."))
    }

    @Test
    fun linkingSaysWhereItStands() {
        assertNull(linkWords(LinkingState.Idle, "phone", PlanState()))
        assertEquals("Getting a code…", linkWords(LinkingState.Starting, "phone", PlanState())!!.body)
        assertEquals("Get a new code", linkWords(LinkingState.Expired, "phone", PlanState())!!.action)
        val failed = linkWords(LinkingState.Failed("Nope."), "phone", PlanState())!!
        assertEquals("Couldn't link this phone", failed.title)
        assertEquals("Nope.", failed.body)
        val free = linkWords(LinkingState.Linked, "tablet", PlanState(limitsEnforced = true))!!
        assertEquals("This tablet is linked", free.title)
        assertTrue("free plan doesn't sync" in free.body)
        assertTrue("stay the same" in linkWords(LinkingState.Linked, "tablet", PlanState(premium = true, limitsEnforced = true))!!.body)
    }

    @Test
    fun aStoreBuildNeverSendsABuyerToABrowserCheckout() {
        val direct = CheckoutTarget.DirectQr(BillingPlan.YEARLY, "https://x/upgrade?plan=yearly", "x/upgrade")
        assertEquals(PremiumStep.Browser(direct.qrUrl), premiumStep(isStore = false, direct))
        assertTrue(premiumStep(isStore = true, direct) is PremiumStep.Unavailable)
        assertEquals(PremiumStep.Buy(BillingPlan.MONTHLY), premiumStep(true, CheckoutTarget.StoreSheet(BillingPlan.MONTHLY)))
        assertEquals(PremiumStep.Link(null), premiumStep(true, CheckoutTarget.LinkAndUpgradeQr(BillingPlan.YEARLY)))
        assertEquals(PremiumStep.Link("yearly"), premiumStep(false, CheckoutTarget.LinkAndUpgradeQr(BillingPlan.YEARLY)))
    }

    @Test
    fun premiumCopyTalksAboutDevices() {
        PremiumFeature.entries.forEach {
            val copy = premiumCopy(it)
            assertFalse(it.name, Regex("\\bTVs?\\b").containsMatchIn((copy.headline + " " + copy.lede).replace("Live TV", "", ignoreCase = true)))
        }
    }

    @Test
    fun nothingOffersRecording() {
        PremiumFeature.entries.forEach {
            val copy = premiumCopy(it)
            assertFalse(it.name, (copy.headline + copy.lede).contains("record", ignoreCase = true))
        }
        assertEquals(premiumCopy(PremiumFeature.DOWNLOADS), premiumCopy(PremiumFeature.DVR_RECORDING))
        touchSettingsSections(showAccount = true, hasSaving = true).forEach {
            assertFalse(it.name, it.touchLabel().contains("record", ignoreCase = true))
        }
    }

    @Test
    fun aPinIsSentOnceAtFourDigitsAndNotWhileLocked() {
        val entry = PinEntry()
        var locked = true
        val sent = mutableListOf<String>()
        entry.press('1', { locked }, sent::add)
        assertEquals("", entry.digits)
        locked = false
        "12345".forEach { entry.press(it, { locked }, sent::add) }
        assertEquals(listOf("1234"), sent)
        entry.backspace()
        assertEquals("1234", entry.digits)
        entry.clear()
        entry.press('9', { locked }, sent::add)
        entry.backspace()
        assertEquals("", entry.digits)
    }
}
