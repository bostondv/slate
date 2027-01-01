package com.slate.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.drive.DriveConnectionState
import com.slate.tv.data.drive.GoogleDriveRepository
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.CalmScroll
import com.slate.tv.ui.components.DownloadsUi
import com.slate.tv.ui.components.LocalDownloads
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.rememberTab
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class LibraryTab(val label: String) {
    SAVED("Saved"),
    OFFLINE("Offline"),
    SCHEDULED("Scheduled"),
}

/** The order of the Library's Saved groups. */
internal val LibraryGroups = listOf(
    LibrarySubTab.CONTINUE,
    LibrarySubTab.SAVED,
    LibrarySubTab.FAV_CHANNELS,
    LibrarySubTab.HISTORY,
)

/** A choice made on a queued or saved download. Starting one again needs Premium. */
internal fun applyDownloadChoice(
    scope: CoroutineScope,
    downloads: DownloadRepository,
    ui: DownloadsUi?,
    row: DownloadEntity,
    choice: DownloadChoice,
) {
    when (choice) {
        DownloadChoice.PAUSE -> scope.launch { downloads.pause(row.id) }
        DownloadChoice.RESUME, DownloadChoice.RETRY -> {
            if (ui != null && !ui.premium) ui.onLocked() else scope.launch { downloads.resume(row.id) }
        }
        DownloadChoice.CANCEL, DownloadChoice.DELETE -> scope.launch { downloads.delete(row.id) }
        DownloadChoice.DOWNLOAD -> Unit
    }
}

private data class LibraryShelf(val group: LibrarySubTab, val row: ShelfRowModel)

/**
 * One Library destination with Saved (shelves), Offline (download queue, downloads, and recordings),
 * and Scheduled (upcoming DVR recordings) tabs. In builds without saving support, only Saved shelves show.
 */
@Composable
fun LibraryScreen(
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onOpenDetail: (String) -> Unit,
    onPlayVod: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    modifier: Modifier = Modifier,
    dvr: DvrRepository? = null,
    drive: GoogleDriveRepository? = null,
    downloads: DownloadRepository? = null,
    canRecord: Boolean = false,
    canOfferUpgrade: Boolean = false,
    onUpgrade: () -> Unit = {},
    onOpenGuide: () -> Unit = {},
    onOpenRecordingSettings: () -> Unit = {},
    onPlayRequest: (PlaybackRequest) -> Unit = {},
    lastPlayedKey: String? = null,
    isReturnTarget: Boolean = true,
    onConsumeLastPlayedKey: () -> Unit = {},
    openOfflineInitially: Boolean = false,
    onConsumedOpenOffline: () -> Unit = {},
) {
    val showSavingTabs = dvr != null || downloads != null
    var savedTab by rememberTab("library", if (openOfflineInitially) LibraryTab.OFFLINE else LibraryTab.SAVED)
    LaunchedEffect(openOfflineInitially) {
        if (openOfflineInitially) {
            savedTab = LibraryTab.OFFLINE
            onConsumedOpenOffline()
        }
    }
    val tabs = remember(showSavingTabs, dvr != null) {
        if (!showSavingTabs) {
            emptyList()
        } else {
            buildList {
                add(SubNavTabItem(LibraryTab.SAVED, LibraryTab.SAVED.label))
                add(SubNavTabItem(LibraryTab.OFFLINE, LibraryTab.OFFLINE.label))
                if (dvr != null) add(SubNavTabItem(LibraryTab.SCHEDULED, LibraryTab.SCHEDULED.label))
            }
        }
    }
    val selectedTab = when {
        !showSavingTabs -> LibraryTab.SAVED
        savedTab == LibraryTab.SCHEDULED && dvr == null -> LibraryTab.OFFLINE
        else -> savedTab
    }

    var shelves by remember { mutableStateOf<List<LibraryShelf>?>(null) }
    var loadedNonce by remember { mutableStateOf<Int?>(null) }
    val cardFocusRequesters = remember { mutableMapOf<Pair<String, String>, FocusRequester>() }
    val listState = rememberLazyListState()
    val carouselStates = rememberCarouselScrollStates(pageKey = "library")
    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onContinueClick = remember(onPlayVod) { { card: MediaCardModel -> onPlayVod(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }
    val scope = rememberCoroutineScope()

    val recordings = dvr?.recordings?.collectAsState()?.value.orEmpty()
    val schedules = dvr?.schedules?.collectAsState()?.value.orEmpty()
    val volumes = dvr?.storageVolumes?.collectAsState()?.value.orEmpty()
    val dvrSettings = dvr?.settings?.collectAsState()?.value
    val driveListState = dvr?.driveListState?.collectAsState()?.value ?: com.slate.tv.domain.DriveRecordingsState.IDLE
    val driveError = dvr?.driveError?.collectAsState()?.value
    val driveState = drive?.connection?.collectAsState()?.value
    val driveConnected = driveState is DriveConnectionState.Connected || driveState is DriveConnectionState.NeedsReconnect
    val downloadRows = downloads?.downloads?.collectAsState(initial = emptyList())?.value.orEmpty()
    val downloadsUi = LocalDownloads.current

    val activeVolume = remember(volumes, dvrSettings?.storageId) {
        volumes.firstOrNull { it.id == dvrSettings?.storageId && it.available }
            ?: volumes.firstOrNull()
    }

    LaunchedEffect(selectedTab, dvr) {
        if (selectedTab == LibraryTab.OFFLINE || selectedTab == LibraryTab.SCHEDULED) {
            dvr?.refreshStorageVolumes()
        }
        if (selectedTab == LibraryTab.OFFLINE) {
            dvr?.refreshDriveRecordings()
        }
    }

    LaunchedEffect(syncProgress.lastSyncMs, refreshNonce) {
        shelves = LibraryGroups.flatMap { group ->
            repository.buildLibraryFeed(group)
                .filter { it.vodItems.isNotEmpty() || it.liveItems.isNotEmpty() }
                .map { LibraryShelf(group, it) }
        }
        loadedNonce = refreshNonce
    }

    // After playback, follow the played card to its new position; if it was finished, take the first card
    LaunchedEffect(isReturnTarget, lastPlayedKey, refreshNonce, loadedNonce, selectedTab) {
        val key = lastPlayedKey
        val loaded = shelves
        if (!isReturnTarget || selectedTab != LibraryTab.SAVED || key == null || loadedNonce != refreshNonce || loaded == null) {
            return@LaunchedEffect
        }
        val index = loaded.indexOfFirst { shelf ->
            shelf.row.vodItems.any { it.itemKey == key } || shelf.row.liveItems.any { it.channelKey == key }
        }.coerceAtLeast(0)
        val row = loaded.getOrNull(index)?.row
        if (row != null) {
            val keys = if (row.liveItems.isNotEmpty()) row.liveItems.map { it.channelKey } else row.vodItems.map { it.itemKey }
            val itemIndex = keys.indexOf(key).coerceAtLeast(0)
            listState.scrollToItem(index)
            carouselStates.stateFor(row.id).scrollToItem(itemIndex)
            val requester = cardFocusRequesters.getOrPut(row.id to keys[itemIndex]) { FocusRequester() }
            for (attempt in 0 until 6) {
                withFrameNanos { }
                if (runCatching { requester.requestFocus() }.isSuccess) break
                delay(24)
            }
        }
        onConsumeLastPlayedKey()
    }

    val statusCue = remember(selectedTab, recordings, downloadRows, activeVolume) {
        if (selectedTab == LibraryTab.SCHEDULED) {
            buildOfflineStorageSummary(recordings, downloadRows, activeVolume)
        } else {
            ""
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SubNavBar(
            sectionTitle = "Library",
            sectionAccentHex = 0L,
            tabs = tabs,
            selectedTab = selectedTab,
            onSelectTab = { savedTab = it },
            statusCue = statusCue,
        )

        when (selectedTab) {
            LibraryTab.SAVED -> {
                val loaded = shelves
                when {
                    loaded == null -> SlateSpinner()
                    loaded.isEmpty() -> SlateEmptyState(
                        title = "Nothing saved yet",
                        subtitle = "What you start, save or mark as a favorite channel shows up here.",
                    )
                    else -> {
                        val opened = loaded.arriving(key = Unit, whole = lastPlayedKey != null)
                        CalmScroll(after = SlateSpace.s18) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
                                verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                            ) {
                                items(opened, key = { "${it.group}:${it.row.id}" }, contentType = { it.row.cardStyle }) { shelf ->
                                    val row = shelf.row
                                    ShelfRowSection(
                                        row = row,
                                        count = formatCount(row.vodItems.size + row.liveItems.size),
                                        onVodClick = onVodClick,
                                        onLiveClick = onLiveClick,
                                        onContinueClick = onContinueClick.takeIf { shelf.group == LibrarySubTab.CONTINUE },
                                        rowListState = carouselStates.stateFor(row.id),
                                        cardFocusRequesterForKey = { key ->
                                            cardFocusRequesters.getOrPut(row.id to key) { FocusRequester() }
                                        },
                                        topMargin = SlateSpace.s4,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            LibraryTab.OFFLINE -> {
                if (!canRecord && !driveConnected && recordings.isEmpty() && schedules.isEmpty() && downloadRows.isEmpty()) {
                    FreeDvrPreview(
                        canOfferUpgrade = canOfferUpgrade,
                        onUpgrade = onUpgrade,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    val driveConnectLabel = when (driveState) {
                        DriveConnectionState.Disconnected -> "Connect Google Drive"
                        is DriveConnectionState.NeedsReconnect -> "Reconnect Google Drive"
                        else -> null
                    }.takeIf { canRecord && drive != null && drive.isConfigured }
                    LibraryOfflineTab(
                        downloads = downloadRows,
                        recordings = recordings,
                        activeVolume = activeVolume,
                        canRecord = canRecord,
                        canOfferUpgrade = canOfferUpgrade,
                        onUpgrade = onUpgrade,
                        onOpenGuide = onOpenGuide,
                        onOpenRecordingSettings = onOpenRecordingSettings,
                        driveConnectLabel = driveConnectLabel,
                        driveListState = driveListState,
                        driveError = driveError,
                        onRetryDrive = { scope.launch { dvr?.refreshDriveRecordings() } },
                        onConnectDrive = {
                            if (canRecord || driveState is DriveConnectionState.NeedsReconnect) drive?.startConnect() else onUpgrade()
                        },
                        onOpenDetail = onOpenDetail,
                        onPlayDownload = { row ->
                            scope.launch {
                                downloads?.playbackRequest(row.id)?.let(onPlayRequest)
                            }
                        },
                        onDownloadChoice = { row, choice ->
                            downloads?.let { applyDownloadChoice(scope, it, downloadsUi, row, choice) }
                        },
                        onPlayRecording = { rec ->
                            dvr?.buildPlaybackRequest(rec)?.let(onPlayRequest)
                        },
                        onStopRecording = { rec -> dvr?.stopRecording(rec.id) },
                        onRetryUpload = { rec -> dvr?.retryUpload(rec.id) },
                        onDeleteRecording = { rec -> scope.launch { dvr?.deleteRecording(rec.id) } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            LibraryTab.SCHEDULED -> {
                if (!canRecord && recordings.isEmpty() && schedules.isEmpty() && downloadRows.isEmpty()) {
                    FreeDvrPreview(
                        canOfferUpgrade = canOfferUpgrade,
                        onUpgrade = onUpgrade,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    LibraryScheduledTab(
                        schedules = schedules,
                        canRecord = canRecord,
                        canOfferUpgrade = canOfferUpgrade,
                        onUpgrade = onUpgrade,
                        onOpenGuide = onOpenGuide,
                        onOpenRecordingSettings = onOpenRecordingSettings,
                        onCancelSchedule = { sched -> scope.launch { dvr?.cancelSchedule(sched.id) } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
