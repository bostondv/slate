package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.slate.tv.ui.screens.SettingsScreen

/**
 * Settings, shown inside the shell. env.settingsSection says where another screen asked to land; call
 * env.consumeSettingsSection() once there. Placeholder: the TV screen under a touch header.
 */
@Composable
fun TouchSettingsScreen(env: TouchEnv, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val syncProgress by viewModel.syncProgress.collectAsState()
    val activePlaylist by viewModel.activePlaylist.collectAsState()
    val allPlaylists by viewModel.allPlaylists.collectAsState()
    val playbackSettings by viewModel.playbackSettings.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    Column(modifier.fillMaxSize()) {
        TouchPageHeader("Settings")
        SettingsScreen(
            repository = env.repository,
            activePlaylist = activePlaylist,
            allPlaylists = allPlaylists,
            playbackSettings = playbackSettings,
            syncProgress = syncProgress,
            activeProfile = activeProfile,
            setupUrl = env.setupUrl,
            onOpenQrSetup = { env.openSetup() },
            onOpenBackupQrSetup = { env.openSetup(SetupPurpose.BACKUP) },
            onOpenSmbQrSetup = { env.openSetup(SetupPurpose.SMB) },
            onOpenProfiles = viewModel::openProfiles,
            onLoadDevPlaylist = viewModel::loadDevEnvPlaylist,
            onChannelGroupsChanged = viewModel::forgetChannelOrder,
            account = env.account,
            dvr = env.dvr,
            canOfferPremium = env.canOfferPremium,
            onOpenPremium = viewModel::openPremium,
            suppressLinkingOverlay = uiState.premiumFeature != null,
            updateChecker = env.updateChecker,
            openAboutInitially = env.settingsSection == SettingsSection.ABOUT,
            onConsumedOpenAbout = env::consumeSettingsSection,
            downloads = env.downloads,
            openRecordingInitially = env.settingsSection == SettingsSection.RECORDING,
            onConsumedOpenRecording = env::consumeSettingsSection,
            modifier = Modifier.weight(1f),
        )
    }
}
