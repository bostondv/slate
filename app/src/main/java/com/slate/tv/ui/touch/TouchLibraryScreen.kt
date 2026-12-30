package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.domain.NavDestination
import com.slate.tv.ui.screens.LibraryScreen

/**
 * Saved, Offline and Scheduled. Starts on Offline when uiState.openLibraryOffline is set (offline start,
 * "Open downloads"). Placeholder: the TV screen under a touch header.
 */
@Composable
fun TouchLibraryScreen(env: TouchEnv, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    val syncProgress by viewModel.syncProgress.collectAsState()
    Column(modifier.fillMaxSize()) {
        TouchPageHeader("Library")
        LibraryScreen(
            repository = env.repository,
            syncProgress = syncProgress,
            refreshNonce = uiState.refreshNonce,
            onOpenDetail = viewModel::openDetail,
            onPlayVod = { viewModel.playVod(it) },
            onPlayLive = viewModel::playFavorite,
            dvr = env.dvr,
            downloads = env.downloads,
            canRecord = env.canRecordDvr,
            canOfferUpgrade = env.canOfferPremium,
            onUpgrade = { viewModel.openPremium(PremiumFeature.DVR_RECORDING) },
            onOpenGuide = { viewModel.selectDestination(NavDestination.LIVE_TV) },
            onOpenRecordingSettings = { env.openSettings(SettingsSection.RECORDING) },
            onPlayRequest = viewModel::playRequest,
            openOfflineInitially = uiState.openLibraryOffline,
            onConsumedOpenOffline = viewModel::consumeOpenLibraryOffline,
            modifier = Modifier.weight(1f),
        )
    }
}
