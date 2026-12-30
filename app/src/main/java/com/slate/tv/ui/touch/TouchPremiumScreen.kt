package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.ui.screens.PremiumScreen

/** Slate Premium offer and checkout. Full screen. Placeholder: the TV screen. */
@Composable
fun TouchPremiumScreen(env: TouchEnv, feature: PremiumFeature, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val account = env.account ?: return
    PremiumScreen(
        feature = feature,
        account = account,
        billingProvider = env.billingProvider,
        onClose = onClose,
        modifier = modifier.safeDrawingPadding(),
    )
}
