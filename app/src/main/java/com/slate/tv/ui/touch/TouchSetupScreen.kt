package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.slate.tv.data.cloud.AccountState
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.ui.components.QrSetupOverlay
import com.slate.tv.ui.screens.LinkingScreen
import com.slate.tv.ui.screens.tvName

/**
 * Adding a playlist (first run, and from Settings), a backup, or a network folder. Full screen; close with
 * env.closeSetup(). The local setup server runs while this is up. Placeholder: the TV's QR screens.
 */
@Composable
fun TouchSetupScreen(env: TouchEnv, purpose: SetupPurpose, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val syncProgress by viewModel.syncProgress.collectAsState()
    val activePlaylist by viewModel.activePlaylist.collectAsState()
    val account = env.account
    val linking = account?.linking?.collectAsState()?.value ?: LinkingState.Idle
    val context = LocalContext.current
    Box(modifier.fillMaxSize().safeDrawingPadding()) {
        if (account != null && linking != LinkingState.Idle) {
            LinkingScreen(account, tvName(context))
        } else {
            val signedOut = account?.account?.collectAsState()?.value is AccountState.SignedOut
            QrSetupOverlay(
                setupUrl = env.setupUrl,
                syncProgress = syncProgress,
                canDismiss = activePlaylist != null,
                onDismiss = env::closeSetup,
                onLoadDevPlaylist = viewModel::loadDevEnvPlaylist,
                isBackupMode = purpose == SetupPurpose.BACKUP,
                isSmbMode = purpose == SetupPurpose.SMB,
                onLinkAccount = if (signedOut && env.plan?.premiumAvailable == true && purpose == SetupPurpose.PLAYLIST && activePlaylist == null) {
                    { account?.startLinking(tvName(context)) }
                } else {
                    null
                },
            )
        }
    }
}
