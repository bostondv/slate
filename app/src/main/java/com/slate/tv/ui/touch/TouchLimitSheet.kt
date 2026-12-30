package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.slate.tv.data.cloud.AccountRepository
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

/** A plan limit, in words, in a sheet. Nothing is removed or locked. The caller keeps it off playback. */
@Composable
fun TouchLimitSheet(account: AccountRepository, canOfferPremium: Boolean, onGetPremium: (PremiumFeature) -> Unit) {
    val prompt by account.limitPrompt.collectAsState()
    val plan by account.plan.collectAsState()
    val current = prompt ?: return
    val words = limitWords(
        current,
        rememberDeviceWord(),
        showPremium = canOfferPremium && plan.premiumAvailable && !plan.premium,
        accountUrl = plan.accountUrl,
    )
    val scope = rememberCoroutineScope()
    TouchSheet(onDismiss = account::dismissLimitPrompt, title = words.title) {
        val inset = Modifier.fillMaxWidth().padding(horizontal = SlateSpace.s20)
        Text(words.body, style = TouchType.body, color = SlateTheme.colors.inkSecondary, modifier = inset.padding(bottom = SlateSpace.s16))
        words.moveLabel?.let { TouchPrimaryButton(it, { scope.launch { account.useOnThisTv() } }, inset) }
        words.premium?.let { feature ->
            val get = {
                account.dismissLimitPrompt()
                onGetPremium(feature)
            }
            if (words.moveLabel == null) {
                TouchPrimaryButton("Get Premium", get, inset)
            } else {
                TouchSecondaryButton("Get Premium", get, inset)
            }
        }
        TouchSecondaryButton(words.dismissLabel, account::dismissLimitPrompt, inset)
    }
}
