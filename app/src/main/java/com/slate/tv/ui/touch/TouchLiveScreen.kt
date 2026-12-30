package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.domain.KidsLiveGate
import com.slate.tv.ui.screens.LiveTvScreen

/** Live TV and its guide. Placeholder: the TV screen under a touch header. */
@Composable
fun TouchLiveScreen(env: TouchEnv, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    val syncProgress by viewModel.syncProgress.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val allProfiles by viewModel.allProfiles.collectAsState()
    Column(modifier.fillMaxSize()) {
        TouchPageHeader("Live TV")
        LiveTvScreen(
            repository = env.repository,
            syncProgress = syncProgress,
            refreshNonce = uiState.refreshNonce,
            onPlayLive = env::playLive,
            onOpenVod = viewModel::openDetail,
            onChannelsUpdated = viewModel::updateCachedLiveChannels,
            onPlayRequest = viewModel::playRequest,
            onManageKidsChannels = activeProfile
                ?.takeIf { it.isKids && KidsLiveGate.resolve(it, it, allProfiles) != KidsLiveGate.Blocked }
                ?.let { kid -> { viewModel.requestEditKidsLive(kid) } },
            dvr = env.dvr,
            canRecordDvr = env.canRecordDvr,
            onRequireDvrPremium = { env.requirePremium(PremiumFeature.DVR_RECORDING, "Recording requires Slate Premium.") },
            onShowBanner = viewModel::showBanner,
            modifier = Modifier.weight(1f),
        )
    }
}
