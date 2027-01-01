package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.drive.DriveConnectionState
import com.slate.tv.domain.NavDestination
import com.slate.tv.ui.components.LocalDownloads
import com.slate.tv.ui.screens.LibraryTab
import com.slate.tv.ui.screens.applyDownloadChoice
import com.slate.tv.ui.theme.SlateSpace
import kotlinx.coroutines.launch

/**
 * Saved and Offline, over the same data and actions as the TV Library; nothing is recorded here, so there is no
 * Scheduled. Starts on Offline when uiState.openLibraryOffline is set (offline start, "Open downloads").
 */
@Composable
fun TouchLibraryScreen(env: TouchEnv, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    val syncProgress by viewModel.syncProgress.collectAsState()
    val dvr = env.dvr
    val downloads = env.downloads

    val showSavingTabs = dvr != null || downloads != null
    var savedTab by rememberSaveable {
        mutableStateOf(if (uiState.openLibraryOffline) LibraryTab.OFFLINE else LibraryTab.SAVED)
    }
    LaunchedEffect(uiState.openLibraryOffline) {
        if (uiState.openLibraryOffline) {
            savedTab = LibraryTab.OFFLINE
            viewModel.consumeOpenLibraryOffline()
        }
    }
    val tabs = if (showSavingTabs) listOf(LibraryTab.SAVED, LibraryTab.OFFLINE) else emptyList()
    val tab = when {
        !showSavingTabs -> LibraryTab.SAVED
        // Kept from a version that had it
        savedTab == LibraryTab.SCHEDULED -> LibraryTab.OFFLINE
        else -> savedTab
    }

    val recordings = dvr?.recordings?.collectAsState()?.value.orEmpty()
    val volumes = dvr?.storageVolumes?.collectAsState()?.value.orEmpty()
    val storageId = dvr?.settings?.collectAsState()?.value?.storageId
    val drive = env.drive
    val driveState = drive?.connection?.collectAsState()?.value
    val driveConnected = driveState is DriveConnectionState.Connected || driveState is DriveConnectionState.NeedsReconnect
    val driveListState = dvr?.driveListState?.collectAsState()?.value ?: com.slate.tv.domain.DriveRecordingsState.IDLE
    val driveError = dvr?.driveError?.collectAsState()?.value
    val rows = remember(downloads) { downloads?.downloads }?.collectAsState(emptyList())?.value.orEmpty()
    val downloadsUi = LocalDownloads.current
    val scope = rememberCoroutineScope()
    val volume = remember(volumes, storageId) {
        volumes.firstOrNull { it.id == storageId && it.available } ?: volumes.firstOrNull()
    }
    LaunchedEffect(tab, dvr) {
        if (tab != LibraryTab.SAVED) {
            dvr?.refreshStorageVolumes()
            dvr?.refreshDriveRecordings()
        }
    }

    var retry by remember { mutableIntStateOf(0) }
    var saved by remember { mutableStateOf<SavedState>(SavedState.Loading) }
    LaunchedEffect(syncProgress.lastSyncMs, uiState.refreshNonce, retry) {
        saved = loadSaved(env.repository)
    }

    // Nothing here to show someone without Premium who never saved anything
    val preview = !env.canDownload && !driveConnected && recordings.isEmpty() && rows.isEmpty()
    val upgrade = { viewModel.openPremium(PremiumFeature.DOWNLOADS) }

    Column(modifier.fillMaxSize()) {
        TouchPageHeader("Library")
        if (tabs.isNotEmpty()) {
            TouchTabs(tabs.map { it.label }, tabs.indexOf(tab), { savedTab = tabs[it] })
        }
        val body = Modifier.weight(1f).fillMaxWidth().padding(top = SlateSpace.s8)
        when {
            tab == LibraryTab.SAVED -> TouchLibrarySaved(
                state = saved,
                onOpen = viewModel::openDetail,
                onResume = { viewModel.playVod(it) },
                onPlayLive = viewModel::playFavorite,
                onRetry = { retry++ },
                modifier = body,
            )
            preview -> TouchLibraryPreview(env.canOfferPremium, upgrade, body)
            else -> {
                val driveConnectLabel = when (driveState) {
                    DriveConnectionState.Disconnected -> "Connect Google Drive"
                    is DriveConnectionState.NeedsReconnect -> "Reconnect Google Drive"
                    else -> null
                }.takeIf { env.canDownload && drive != null && drive.isConfigured }
                TouchLibraryOffline(
                    downloads = rows,
                    recordings = recordings,
                    volume = volume,
                    canDownload = env.canDownload,
                    canOfferUpgrade = env.canOfferPremium,
                    driveConnectLabel = driveConnectLabel,
                    driveListState = driveListState,
                    driveError = driveError,
                    actions = OfflineActions(
                        onUpgrade = upgrade,
                        onBrowse = { viewModel.selectDestination(NavDestination.MOVIES) },
                        onOpenSettings = { env.openSettings(SettingsSection.DOWNLOADS) },
                        onConnectDrive = {
                            if (env.canDownload || driveState is DriveConnectionState.NeedsReconnect) drive?.startConnect() else upgrade()
                        },
                        onRetryDrive = { scope.launch { dvr?.refreshDriveRecordings() } },
                        onOpenDetail = viewModel::openDetail,
                        onPlayDownload = { row ->
                            scope.launch { downloads?.playbackRequest(row.id)?.let(viewModel::playRequest) }
                        },
                        onDownloadChoice = { row, choice ->
                            downloads?.let { applyDownloadChoice(scope, it, downloadsUi, row, choice) }
                        },
                        onPlayRecording = { dvr?.buildPlaybackRequest(it)?.let(viewModel::playRequest) },
                        onDeleteRecording = { rec -> scope.launch { dvr?.deleteRecording(rec.id) } },
                    ),
                    modifier = body,
                )
            }
        }
    }
}
