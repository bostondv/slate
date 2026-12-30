package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.slate.tv.ui.screens.ProfilesScreen

/**
 * Who's watching. Full screen. [pickOnly] is the locked start: only picking is possible and Back leaves the
 * app. On a phone this is also the way to Settings. Placeholder: the TV screen.
 */
@Composable
fun TouchProfilesScreen(env: TouchEnv, pickOnly: Boolean, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val allProfiles by viewModel.allProfiles.collectAsState()
    Column(modifier.fillMaxSize().safeDrawingPadding()) {
        ProfilesScreen(
            profiles = allProfiles,
            activeProfile = activeProfile,
            onSelectProfile = viewModel::requestSwitchProfile,
            onCreateProfile = viewModel::createProfile,
            onDeleteProfile = viewModel::deleteProfile,
            onUpdateProfilePin = viewModel::updateProfilePin,
            onRenameProfile = viewModel::renameProfile,
            onChangeProfileLook = viewModel::setProfileLook,
            onEditKidsLive = viewModel::requestEditKidsLive,
            isTopMostModal = uiState.pinPrompt == null,
            pickOnly = pickOnly,
            onBack = onBack,
            modifier = Modifier.weight(1f),
        )
        if (!pickOnly) TouchSecondaryButton("Settings", { env.openSettings() }, Modifier.fillMaxWidth())
    }
}
