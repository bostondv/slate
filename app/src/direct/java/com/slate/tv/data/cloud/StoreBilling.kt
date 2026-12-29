package com.slate.tv.data.cloud

import android.content.Context
import kotlinx.coroutines.CoroutineScope

/** Direct builds sell by Stripe on the phone. The Play build has its own copy of this function. */
@Suppress("UNUSED_PARAMETER")
fun createBillingProvider(context: Context, account: AccountRepository, scope: CoroutineScope): BillingProvider =
    DirectQrBillingProvider()
