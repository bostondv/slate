package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadBadge
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.DownloadState
import com.slate.tv.data.download.TileMark
import com.slate.tv.data.download.downloadChoices
import com.slate.tv.data.download.downloadState
import com.slate.tv.data.download.downloadStatus
import com.slate.tv.data.download.fraction
import com.slate.tv.domain.DriveRecordingsState
import com.slate.tv.domain.DvrFormatting
import com.slate.tv.domain.DvrRecordingModel
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.domain.DvrRepeatRule
import com.slate.tv.domain.DvrScheduleModel
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.DvrStorageVolume
import com.slate.tv.domain.MediaType
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.CaptionHeight
import com.slate.tv.ui.components.ChannelLogoBadge
import com.slate.tv.ui.components.DownloadBadgeMark
import com.slate.tv.ui.components.DownloadBar
import com.slate.tv.ui.components.GroupHeading
import com.slate.tv.ui.components.PremiumLockIcon
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.RowScroll
import com.slate.tv.ui.components.SizedImage
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateBottomPanel
import com.slate.tv.ui.components.SlateConfirmPanel
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.LocalFocusMemory
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.components.SlateRgbBar
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.captionX
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.components.holdsSideways
import com.slate.tv.ui.components.rememberAsLastFocused
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed class OfflineQueueItem(val key: String) {
    data class Recording(val model: DvrRecordingModel) : OfflineQueueItem("rec:${model.id}")
    data class Download(val entity: DownloadEntity) : OfflineQueueItem("dl:${entity.id}")
}

private sealed class OfflineReadyItem(val key: String, val title: String, val captionMeta: String) {
    data class Download(val entity: DownloadEntity) : OfflineReadyItem(
        key = "dl:${entity.id}",
        title = entity.title,
        captionMeta = buildDownloadCaption(entity),
    )

    data class Recording(val model: DvrRecordingModel) : OfflineReadyItem(
        key = "rec:${model.id}",
        title = model.title,
        captionMeta = buildRecordingCaption(model),
    )
}

internal fun buildOfflineStorageSummary(
    recordings: List<DvrRecordingModel>,
    downloads: List<DownloadEntity>,
    activeVolume: DvrStorageVolume?,
): String {
    val usedBytes = recordings.filterNot { it.inDrive }.sumOf { it.bytesWritten } + downloads.sumOf { it.bytesDownloaded }
    val freeText = activeVolume?.let { it.spaceNote ?: "${DvrFormatting.formatBytes(it.freeBytes)} free" }.orEmpty()
    val kindLabel = activeVolume?.kind?.takeIf { it != DvrStorageKind.INTERNAL }?.label.orEmpty()
    return listOfNotNull(
        kindLabel.takeIf { it.isNotBlank() },
        "${DvrFormatting.formatBytes(usedBytes)} used".takeIf { usedBytes > 0L },
        freeText.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
}

/** What the "Ready to watch" shelf holds. */
internal fun List<DvrRecordingModel>.finished() = filter { !it.isRecording && it.upload == null }

@JvmName("finishedDownloads")
internal fun List<DownloadEntity>.finished() = filter { it.downloadState == DownloadState.DOWNLOADED }

internal fun buildReadySummary(
    recordings: List<DvrRecordingModel>,
    downloads: List<DownloadEntity>,
    activeVolume: DvrStorageVolume?,
): String {
    val finishedRecordings = recordings.finished()
    val finishedDownloads = downloads.finished()
    val usedBytes = finishedRecordings.filterNot { it.inDrive }.sumOf { it.bytesWritten } + finishedDownloads.sumOf { it.bytesDownloaded }
    val freeText = activeVolume?.let { it.spaceNote ?: "${DvrFormatting.formatBytes(it.freeBytes)} free" }.orEmpty()
    val kindLabel = activeVolume?.kind?.takeIf { it != DvrStorageKind.INTERNAL }?.label.orEmpty()
    return listOfNotNull(
        formatCount(finishedRecordings.size + finishedDownloads.size),
        DvrFormatting.formatBytes(usedBytes).takeIf { usedBytes > 0L },
        freeText.takeIf { it.isNotBlank() },
        kindLabel.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
}

internal fun downloadQueueOrder(row: DownloadEntity): Int = when (row.downloadState) {
    DownloadState.DOWNLOADING -> 0
    DownloadState.FAILED -> 1
    DownloadState.PAUSED -> 2
    DownloadState.QUEUED -> 3
    DownloadState.DOWNLOADED -> 4
}

@Composable
internal fun LibraryOfflineTab(
    downloads: List<DownloadEntity>,
    recordings: List<DvrRecordingModel>,
    activeVolume: DvrStorageVolume?,
    canRecord: Boolean,
    canOfferUpgrade: Boolean,
    onUpgrade: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenRecordingSettings: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onPlayDownload: (DownloadEntity) -> Unit,
    onDownloadChoice: (DownloadEntity, DownloadChoice) -> Unit,
    onPlayRecording: (DvrRecordingModel) -> Unit,
    onStopRecording: (DvrRecordingModel) -> Unit,
    onDeleteRecording: (DvrRecordingModel) -> Unit,
    modifier: Modifier = Modifier,
    onRetryUpload: (DvrRecordingModel) -> Unit = {},
    driveConnectLabel: String? = null,
    driveListState: DriveRecordingsState = DriveRecordingsState.IDLE,
    driveError: String? = null,
    onRetryDrive: () -> Unit = {},
    onConnectDrive: () -> Unit = {},
) {
    val colors = SlateTheme.colors
    var actionForRecording by remember { mutableStateOf<DvrRecordingModel?>(null) }
    var actionForDownload by remember { mutableStateOf<DownloadEntity?>(null) }
    var confirmDeleteRecording by remember { mutableStateOf<DvrRecordingModel?>(null) }
    // Taken as a menu opens: when it closes, Compose would otherwise park focus on the Library's tabs
    val focusMemory = LocalFocusMemory.current
    var returnFocus by remember { mutableStateOf<(() -> Unit)?>(null) }
    val menuOpen = actionForRecording != null || actionForDownload != null || confirmDeleteRecording != null
    LaunchedEffect(menuOpen) {
        val back = returnFocus
        if (menuOpen || back == null) return@LaunchedEffect
        withFrameNanos { }
        back()
        returnFocus = null
    }
    val openRecordingMenu = { rec: DvrRecordingModel ->
        returnFocus = focusMemory?.bookmark()
        actionForRecording = rec
    }
    val openDownloadMenu = { row: DownloadEntity ->
        returnFocus = focusMemory?.bookmark()
        actionForDownload = row
    }

    val queueItems = remember(recordings, downloads) {
        val activeRecs = recordings.filter { it.isRecording || it.upload != null }.map { OfflineQueueItem.Recording(it) }
        val activeDownloads = downloads
            .filter { it.downloadState != DownloadState.DOWNLOADED }
            .sortedBy(::downloadQueueOrder)
            .map { OfflineQueueItem.Download(it) }
        activeRecs + activeDownloads
    }

    val readyItems = remember(recordings, downloads) {
        val finishedDownloads = downloads.finished().map { OfflineReadyItem.Download(it) }
        val finishedRecs = recordings.finished().map { OfflineReadyItem.Recording(it) }
        finishedDownloads + finishedRecs
    }

    val driveNotice = remember(driveListState, driveError, recordings, driveConnectLabel) {
        driveStatusNotice(driveListState, driveError, recordings.any { it.inDrive }, driveConnectLabel != null)
    }

    if (queueItems.isEmpty() && readyItems.isEmpty()) {
        val subtitle = when (driveListState) {
            DriveRecordingsState.OFFLINE -> "Offline — can't refresh Google Drive recordings right now."
            DriveRecordingsState.NEEDS_RECONNECT -> "Reconnect Google Drive to see and play your Drive recordings."
            DriveRecordingsState.ERROR -> driveError ?: "Couldn't load Google Drive recordings."
            else -> "Download a movie or episode from its page, or open the Live TV Guide to record a show."
        }
        val secondaryLabel = when (driveListState) {
            DriveRecordingsState.OFFLINE, DriveRecordingsState.ERROR -> "Retry Google Drive"
            else -> driveConnectLabel ?: "Recording settings"
        }
        val onSecondary = when (driveListState) {
            DriveRecordingsState.OFFLINE, DriveRecordingsState.ERROR -> onRetryDrive
            else -> if (driveConnectLabel != null) onConnectDrive else onOpenRecordingSettings
        }
        SlateEmptyState(
            title = "Nothing offline yet",
            subtitle = subtitle,
            actionLabel = "Open Live TV Guide",
            onAction = onOpenGuide,
            secondaryActionLabel = secondaryLabel,
            onSecondaryAction = onSecondary,
            modifier = modifier,
        )
        return
    }

    val readySummary = remember(recordings, downloads, activeVolume) {
        buildReadySummary(recordings, downloads, activeVolume)
    }
    val rowState = rememberLazyListState()
    val focusedReady = remember { mutableStateOf<OfflineReadyItem?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .focusGroup(),
            contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s18),
        ) {
            if (!canRecord && canOfferUpgrade) {
                item(key = "lapsed_notice", contentType = "banner") {
                    LapsedPremiumNotice(
                        message = "Your saved downloads and recordings stay playable. Renew Slate Premium to add new ones.",
                        onUpgrade = onUpgrade,
                    )
                }
            }

            if (driveNotice != null) {
                item(key = "drive_notice", contentType = "banner") {
                    DriveStatusNotice(
                        message = driveNotice.message,
                        actionLabel = driveNotice.actionLabel,
                        isError = driveNotice.isError,
                        onAction = when (driveNotice.action) {
                            DriveNoticeAction.RETRY -> onRetryDrive
                            DriveNoticeAction.CONNECT -> onConnectDrive
                            DriveNoticeAction.NONE -> null
                        },
                    )
                }
            }

            if (queueItems.isNotEmpty()) {
                item(key = "queue_heading", contentType = "heading") {
                    GroupHeading(
                        title = if (queueItems.any { it is OfflineQueueItem.Recording }) "In progress" else "Downloading",
                        count = formatCount(queueItems.size),
                        modifier = Modifier.padding(start = SlateSize.edgeStart, end = SlateSize.edgeEnd),
                    )
                }
                items(queueItems, key = { it.key }, contentType = { "queue" }) { item ->
                    when (item) {
                        is OfflineQueueItem.Recording -> OfflineQueueRow(
                            title = item.model.title,
                            subtitle = item.model.channelName,
                            statusText = listOfNotNull(
                                buildRecordingStatus(item.model).takeIf { item.model.isRecording },
                                item.model.upload?.label,
                            ).joinToString(" · "),
                            statusTint = if (item.model.isRecording || item.model.upload?.canRetry == true) {
                                colors.stateLive
                            } else {
                                colors.inkSecondary
                            },
                            thumbnailUrl = item.model.channelLogoUrl,
                            isLiveRecording = item.model.isRecording,
                            progressFraction = null,
                            onClick = { openRecordingMenu(item.model) },
                            modifier = Modifier.padding(
                                start = SlateSize.edgeStart - SlateSpace.s14,
                                end = SlateSize.edgeEnd,
                            ),
                        )
                        is OfflineQueueItem.Download -> {
                            val row = item.entity
                            OfflineQueueRow(
                                title = formatDownloadTitle(row),
                                subtitle = formatDownloadSubtitle(row),
                                statusText = downloadStatus(row),
                                statusTint = if (row.downloadState == DownloadState.FAILED) colors.stateLive else colors.inkSecondary,
                                thumbnailUrl = localOrRemoteUrl(row.backdropPath, row.backdropUrl)
                                    .ifBlank { localOrRemoteUrl(row.posterPath, row.posterUrl) },
                                isLiveRecording = false,
                                progressFraction = row.fraction?.takeIf {
                                    row.downloadState == DownloadState.DOWNLOADING || row.downloadState == DownloadState.PAUSED
                                },
                                onClick = { openDownloadMenu(row) },
                                modifier = Modifier.padding(
                                    start = SlateSize.edgeStart - SlateSpace.s14,
                                    end = SlateSize.edgeEnd,
                                ),
                            )
                        }
                    }
                }
            }

            if (readyItems.isNotEmpty()) {
                item(key = "ready_shelf", contentType = "shelf") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { if (!it.hasFocus) focusedReady.value = null }
                            .holdsSideways(),
                    ) {
                        GroupHeading(
                            title = "Ready to watch",
                            count = readySummary,
                            modifier = Modifier.padding(start = SlateSize.edgeStart, end = SlateSize.edgeEnd),
                        )
                        RowScroll {
                            LazyRow(
                                state = rowState,
                                contentPadding = PaddingValues(
                                    start = SlateSize.edgeStart,
                                    end = SlateSize.edgeEnd,
                                    top = SlateSpace.s10,
                                    bottom = SlateSpace.s8,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(SlateSize.posterGap),
                            ) {
                                items(readyItems, key = { it.key }, contentType = { "ready_card" }) { item ->
                                    when (item) {
                                        is OfflineReadyItem.Download -> OfflineDownloadPosterCard(
                                            row = item.entity,
                                            onClick = { openDownloadMenu(item.entity) },
                                            onFocusChanged = { focused ->
                                                if (focused) focusedReady.value = item
                                            },
                                        )
                                        is OfflineReadyItem.Recording -> OfflineRecordingPosterCard(
                                            rec = item.model,
                                            onClick = { openRecordingMenu(item.model) },
                                            onFocusChanged = { focused ->
                                                if (focused) focusedReady.value = item
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(CaptionHeight),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            val focused = focusedReady.value
                            if (focused != null) {
                                Row(
                                    modifier = Modifier.layout { measurable, constraints ->
                                        val min = SlateSize.edgeStart.roundToPx()
                                        val right = constraints.maxWidth - SlateSize.edgeEnd.roundToPx()
                                        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = right - min))
                                        layout(constraints.maxWidth, placeable.height) {
                                            val info = rowState.layoutInfo
                                            val left = info.visibleItemsInfo.firstOrNull { it.key == focused.key }
                                                ?.let { it.offset - info.viewportStartOffset } ?: min
                                            placeable.place(captionX(left, placeable.width, min, right), 0)
                                        }
                                    },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                                ) {
                                    Text(
                                        text = focused.title,
                                        style = SlateTheme.typography.cardTitle,
                                        color = colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Text(
                                        text = focused.captionMeta,
                                        style = SlateTheme.typography.metaTabular,
                                        color = colors.inkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // A menu's buttons must not become the place focus returns to
        CompositionLocalProvider(LocalFocusMemory provides null) {
            // Looked up again, so the panel follows the upload while it is open
            actionForRecording?.let { opened -> recordings.firstOrNull { it.id == opened.id } ?: opened }?.let { rec ->
                RecordingActionPanel(
                    recording = rec,
                    onPlay = {
                        actionForRecording = null
                        onPlayRecording(rec)
                    },
                    onStop = {
                        actionForRecording = null
                        onStopRecording(rec)
                    },
                    onRetryUpload = {
                        actionForRecording = null
                        onRetryUpload(rec)
                    },
                    onDelete = {
                        actionForRecording = null
                        confirmDeleteRecording = rec
                    },
                    onDismiss = { actionForRecording = null },
                )
            }

            actionForDownload?.let { row ->
                DownloadActionPanel(
                    row = row,
                    canOfferResume = canRecord || canOfferUpgrade,
                    locked = !canRecord,
                    onPlay = {
                        actionForDownload = null
                        onPlayDownload(row)
                    },
                    onOpenDetail = {
                        actionForDownload = null
                        onOpenDetail(row.itemKey)
                    },
                    onChoice = { choice ->
                        actionForDownload = null
                        onDownloadChoice(row, choice)
                    },
                    onDismiss = { actionForDownload = null },
                )
            }

            confirmDeleteRecording?.let { rec ->
                SlateConfirmPanel(
                    title = "Delete ${rec.title}?",
                    message = if (rec.inDrive) {
                        "The recording (${DvrFormatting.formatBytes(rec.bytesWritten)}) will be permanently deleted from Google Drive, on every device."
                    } else {
                        "The recorded video file (${DvrFormatting.formatBytes(rec.bytesWritten)}) will be removed from ${rec.storageKind.label}."
                    },
                    confirmLabel = "Delete",
                    cancelLabel = "Keep",
                    onConfirm = {
                        onDeleteRecording(rec)
                        confirmDeleteRecording = null
                    },
                    onDismiss = { confirmDeleteRecording = null },
                )
            }
        }
    }
}

@Composable
internal fun LibraryScheduledTab(
    schedules: List<DvrScheduleModel>,
    canRecord: Boolean,
    canOfferUpgrade: Boolean,
    onUpgrade: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenRecordingSettings: () -> Unit,
    onCancelSchedule: (DvrScheduleModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var confirmCancelSchedule by remember { mutableStateOf<DvrScheduleModel?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (!canRecord && canOfferUpgrade) {
                LapsedPremiumNotice(
                    message = "Renew Slate Premium to record new shows.",
                    onUpgrade = onUpgrade,
                )
            }

            if (schedules.isEmpty()) {
                SlateEmptyState(
                    title = "Nothing scheduled",
                    subtitle = "Pick any upcoming show in the Live TV Guide to schedule a one-time or recurring recording.",
                    actionLabel = "Open Live TV Guide",
                    onAction = onOpenGuide,
                    secondaryActionLabel = "Recording settings",
                    onSecondaryAction = onOpenRecordingSettings,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(
                            start = SlateSize.edgeStart - SlateSpace.s14,
                            end = SlateSize.edgeEnd,
                            bottom = SlateSize.edgeBottom,
                        )
                        .focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
                ) {
                    items(schedules, key = { it.id }, contentType = { "schedule" }) { sched ->
                        SlateRow(
                            label = sched.title,
                            detail = buildScheduleDetail(sched),
                            detailTint = colors.inkSecondary,
                            onClick = { confirmCancelSchedule = sched },
                        )
                    }
                }
            }
        }

        confirmCancelSchedule?.let { sched ->
            SlateConfirmPanel(
                title = "Cancel ${sched.title}?",
                message = "${sched.channelName} · ${formatScheduleTime(sched.startMs, sched.endMs)}" +
                    if (sched.repeatRule != DvrRepeatRule.ONCE) " · ${sched.repeatRule.label}" else "",
                confirmLabel = "Cancel recording",
                cancelLabel = "Keep",
                onConfirm = {
                    onCancelSchedule(sched)
                    confirmCancelSchedule = null
                },
                onDismiss = { confirmCancelSchedule = null },
            )
        }
    }
}

@Composable
private fun LapsedPremiumNotice(
    message: String,
    onUpgrade: () -> Unit,
) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = SlateSize.edgeStart, end = SlateSize.edgeEnd, bottom = SlateSpace.s12),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            style = SlateTheme.typography.metaTabular,
            color = colors.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(SlateSpace.s16))
        SlateActionButton(onClick = onUpgrade) { ink -> ActionLabel("Get Premium", ink) }
    }
}

@Composable
private fun OfflineQueueRow(
    title: String,
    subtitle: String,
    statusText: String,
    statusTint: Color,
    thumbnailUrl: String,
    isLiveRecording: Boolean,
    progressFraction: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val primaryInk = if (focused) colors.ctaPrimaryInk else colors.inkPrimary
    val secondaryInk = if (focused) colors.ctaPrimaryInk.copy(alpha = 0.78f) else colors.inkSecondary
    val resolvedStatusTint = if (focused) colors.ctaPrimaryInk else statusTint
    val barFill = if (focused) colors.ctaPrimaryInk else colors.inkPrimary
    val barTrack = if (focused) colors.ctaPrimaryInk.copy(alpha = 0.24f) else colors.hairlineCard

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .background(if (focused) colors.ctaPrimaryBg else Color.Transparent, SlateShapes.md)
            .rememberAsLastFocused()
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = SlateSpace.s14),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        Box(
            modifier = Modifier
                .width(76.dp)
                .height(43.dp)
                .clip(SlateShapes.sm)
                .background(colors.cardElevated),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnailUrl.isNotBlank()) {
                SizedImage(
                    url = thumbnailUrl,
                    widthPx = 152,
                    heightPx = 86,
                    contentDescription = title,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isLiveRecording) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(SlateSpace.s4)
                        .size(8.dp)
                        .background(colors.stateLive, CircleShape),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = SlateTheme.typography.rowText,
                color = primaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = SlateTheme.typography.metaTabular,
                    color = secondaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
        ) {
            Text(
                text = statusText,
                style = SlateTheme.typography.metaTabular,
                color = resolvedStatusTint,
                maxLines = 1,
            )
            if (progressFraction != null) {
                DownloadBar(
                    fraction = progressFraction,
                    fill = barFill,
                    track = barTrack,
                )
            }
        }
    }
}

@Composable
private fun OfflineDownloadPosterCard(
    row: DownloadEntity,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
) {
    val colors = SlateTheme.colors
    var imageFailed by remember(row.posterPath, row.posterUrl) { mutableStateOf(false) }
    val posterUrl = remember(row.posterPath, row.posterUrl) {
        localOrRemoteUrl(row.posterPath, row.posterUrl)
    }

    SlateFocusableCard(
        onClick = onClick,
        onFocusChanged = onFocusChanged,
        containerColor = colors.cardElevated,
        modifier = Modifier
            .width(SlateSize.posterWidth)
            .aspectRatio(2f / 3f),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (posterUrl.isNotBlank() && !imageFailed) {
                SizedImage(
                    url = posterUrl,
                    widthPx = 232,
                    heightPx = 348,
                    contentDescription = row.title,
                    onError = { imageFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = row.title,
                    style = SlateTheme.typography.cardTitle,
                    color = colors.inkSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(SlateSpace.s10),
                )
            }
            DownloadBadgeMark(
                mark = TileMark(DownloadBadge.DOWNLOADED, 0f, "Downloaded"),
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@Composable
private fun OfflineRecordingPosterCard(
    rec: DvrRecordingModel,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
) {
    val colors = SlateTheme.colors
    var logoFailed by remember(rec.channelLogoUrl) { mutableStateOf(false) }

    SlateFocusableCard(
        onClick = onClick,
        onFocusChanged = onFocusChanged,
        containerColor = colors.cardElevated,
        modifier = Modifier
            .width(SlateSize.posterWidth)
            .aspectRatio(2f / 3f),
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(SlateSpace.s10)) {
            if (rec.channelLogoUrl.isNotBlank() && !logoFailed) {
                ChannelLogoBadge(
                    channelName = rec.channelName,
                    channelNum = 0,
                    logoUrl = rec.channelLogoUrl,
                    logoFailed = logoFailed,
                    onLogoError = { logoFailed = true },
                    modifier = Modifier.align(Alignment.TopStart),
                )
            }
            if (rec.inDrive) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .clip(SlateShapes.xs)
                        .background(if (rec.missingFromDrive) colors.stateLive else colors.card)
                        .padding(horizontal = SlateSpace.s6, vertical = 2.dp),
                ) {
                    Text(
                        text = if (rec.missingFromDrive) "MISSING" else "DRIVE",
                        style = SlateTheme.typography.metaTabular,
                        color = if (rec.missingFromDrive) colors.inkPrimary else colors.inkSecondary,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = rec.title,
                style = SlateTheme.typography.cardTitle,
                color = colors.inkPrimary,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center),
            )
            val footerTint = when {
                rec.missingFromDrive -> colors.stateLive
                rec.status == DvrRecordingStatus.FAILED || rec.status == DvrRecordingStatus.STOPPED_LOW_SPACE -> colors.stateLive
                else -> colors.inkSecondary
            }
            val footerText = when {
                rec.missingFromDrive -> "Removed"
                rec.status == DvrRecordingStatus.FAILED -> "Failed"
                rec.status == DvrRecordingStatus.STOPPED_LOW_SPACE -> "Low space"
                else -> rec.channelName
            }
            Text(
                text = footerText,
                style = SlateTheme.typography.metaTabular,
                color = footerTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
}

@Composable
internal fun FreeDvrPreview(
    canOfferUpgrade: Boolean,
    onUpgrade: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val ctaFocus = remember { FocusRequester() }
    if (canOfferUpgrade) RequestFocusOnce(ctaFocus, "free_dvr_preview")

    Box(modifier = modifier.fillMaxSize()) {
        SlateRgbBar(Modifier.fillMaxWidth().height(5.dp))
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = SlateSize.edgeStart,
                    end = SlateSize.edgeEnd,
                    top = SlateSpace.s48,
                    bottom = SlateSize.edgeBottom,
                ),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "WATCH OFFLINE\n& RECORD LIVE TV.",
                style = SlateTheme.typography.displayHero,
                color = colors.inkPrimary,
            )
            Spacer(Modifier.height(SlateSpace.s16))
            Text(
                text = "Download films and episodes for offline playback, and record live games and shows right from the Guide or while watching. Files save locally to this TV, a USB drive, or a shared folder on your Wi-Fi.",
                style = SlateTheme.typography.bodySynopsis,
                color = colors.inkSecondary,
                modifier = Modifier.widthIn(max = 520.dp),
            )
            Spacer(Modifier.height(SlateSpace.s24))
            Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
                DvrFeatureLine(colors.rgbRed, "Instant & scheduled", "One click from Live TV or any upcoming Guide show, with sports overtime padding.")
                DvrFeatureLine(colors.rgbGreen, "Recurring timers", "Record daily, weekdays, weekly, or every airing of the same show automatically.")
                DvrFeatureLine(colors.rgbBlue, "Local, USB or LAN folder", "Zero cloud storage limits. Watch from the start even while recording.")
            }
            Spacer(Modifier.height(SlateSpace.s28))
            if (canOfferUpgrade) {
                SlateActionRow {
                    SlateActionButton(
                        onClick = onUpgrade,
                        modifier = Modifier.focusRequester(ctaFocus),
                    ) { ink -> ActionLabel("Get Slate Premium", ink) }
                }
            }
        }
    }
}

@Composable
private fun DvrFeatureLine(blockColor: Color, title: String, detail: String) {
    val colors = SlateTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12)) {
        Box(Modifier.size(width = 14.dp, height = 6.dp).background(blockColor))
        Text(title, style = SlateTheme.typography.rowText, color = colors.inkPrimary)
        Text(detail, style = SlateTheme.typography.metaTabular, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun RecordingActionPanel(
    recording: DvrRecordingModel,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    onRetryUpload: () -> Unit = {},
) {
    val colors = SlateTheme.colors
    val first = remember { FocusRequester() }
    val retry = recording.upload?.canRetry == true
    // The one button focus starts on: the first that is there
    val firstAction = when {
        recording.canPlay -> 0
        recording.isRecording -> 1
        retry -> 2
        else -> 3
    }
    fun focusIf(action: Int) = if (firstAction == action) Modifier.focusRequester(first) else Modifier
    RequestFocusOnce(first, recording.id)

    SlateBottomPanel(onDismiss = onDismiss) {
        Text(
            text = recording.title,
            style = SlateTheme.typography.screenTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(SlateSpace.s6))
        val info = buildString {
            append(recording.channelName)
            append(" · ")
            append(formatDateLabel(recording.startMs))
            if (recording.bytesWritten > 0L) {
                append(" · ")
                append(DvrFormatting.formatBytes(recording.bytesWritten))
            }
            append(" · ")
            append(if (recording.inDrive) "In Google Drive" else recording.storageKind.label)
            recording.upload?.let { append(" · ").append(it.label) }
        }
        Text(text = info, style = SlateTheme.typography.metaTabular, color = colors.inkSecondary)
        if (recording.errorMessage.isNotBlank()) {
            Spacer(Modifier.height(SlateSpace.s6))
            Text(text = recording.errorMessage, style = SlateTheme.typography.metaTabular, color = colors.stateLive)
        }
        Spacer(Modifier.height(SlateSpace.s20))
        SlateActionRow {
            if (recording.canPlay) {
                val playLabel = when {
                    recording.isRecording -> "Watch from start"
                    recording.positionMs > 15_000L && !recording.watched -> "Resume"
                    else -> "Play"
                }
                SlateActionButton(onClick = onPlay, modifier = focusIf(0)) { ink ->
                    ActionLabel(playLabel, ink)
                }
            }
            if (recording.isRecording) {
                SlateActionButton(onClick = onStop, modifier = focusIf(1)) { ink -> ActionLabel("Stop recording", ink) }
            }
            if (retry) {
                SlateActionButton(onClick = onRetryUpload, modifier = focusIf(2)) { ink -> ActionLabel("Retry upload", ink) }
            }
            SlateActionButton(onClick = onDelete, modifier = focusIf(3)) { ink -> ActionLabel("Delete", ink) }
        }
    }
}

@Composable
private fun DownloadActionPanel(
    row: DownloadEntity,
    canOfferResume: Boolean,
    /** Without Premium, what fetches more of the file carries the lock. */
    locked: Boolean,
    onPlay: () -> Unit,
    onOpenDetail: () -> Unit,
    onChoice: (DownloadChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = SlateTheme.colors
    val first = remember { FocusRequester() }
    RequestFocusOnce(first, row.id)

    val isDownloaded = row.downloadState == DownloadState.DOWNLOADED
    val choices = downloadChoices(row).filter {
        canOfferResume || !it.needsPremium
    }

    SlateBottomPanel(onDismiss = onDismiss) {
        Text(
            text = formatDownloadTitle(row),
            style = SlateTheme.typography.screenTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(SlateSpace.s6))
        val info = listOfNotNull(
            formatDownloadSubtitle(row).takeIf { it.isNotBlank() },
            downloadStatus(row),
            row.bytesDownloaded.takeIf { it > 0L }?.let { DvrFormatting.formatBytes(it) },
        ).joinToString(" · ")
        Text(text = info, style = SlateTheme.typography.metaTabular, color = colors.inkSecondary)
        if (row.errorMessage.isNotBlank()) {
            Spacer(Modifier.height(SlateSpace.s6))
            Text(text = row.errorMessage, style = SlateTheme.typography.metaTabular, color = colors.stateLive)
        }
        Spacer(Modifier.height(SlateSpace.s20))
        SlateActionRow {
            var focusedAssigned = false
            if (isDownloaded) {
                val playLabel = if (row.positionMs > 15_000L) "Resume" else "Play"
                SlateActionButton(onClick = onPlay, modifier = Modifier.focusRequester(first)) { ink ->
                    ActionLabel(playLabel, ink)
                }
                focusedAssigned = true
            }
            if (row.itemKey.isNotBlank()) {
                SlateActionButton(
                    onClick = onOpenDetail,
                    modifier = if (!focusedAssigned) Modifier.focusRequester(first) else Modifier,
                ) { ink -> ActionLabel("View details", ink) }
                focusedAssigned = true
            }
            choices.forEach { choice ->
                SlateActionButton(
                    onClick = { onChoice(choice) },
                    modifier = if (!focusedAssigned) Modifier.focusRequester(first) else Modifier,
                ) { ink ->
                    ActionLabel(choice.label, ink, PremiumLockIcon.takeIf { locked && choice.needsPremium })
                }
                focusedAssigned = true
            }
        }
    }
}

internal fun localOrRemoteUrl(localPath: String, remoteUrl: String): String =
    if (localPath.isNotBlank() && File(localPath).isFile) File(localPath).toURI().toString() else remoteUrl

internal fun formatDownloadTitle(row: DownloadEntity): String =
    if (row.episodeId.isNotBlank() && row.seasonNumber > 0 && row.episodeNumber > 0) {
        "${row.title} · S${row.seasonNumber} E${row.episodeNumber}"
    } else {
        row.title
    }

internal fun formatDownloadSubtitle(row: DownloadEntity): String =
    row.subtitle.ifBlank { if (row.mediaType == MediaType.MOVIE.name) "Film" else "Episode" }

internal fun buildDownloadCaption(row: DownloadEntity): String =
    listOfNotNull(
        formatDownloadSubtitle(row).takeIf { it.isNotBlank() },
        row.bytesDownloaded.takeIf { it > 0L }?.let { DvrFormatting.formatBytes(it) },
    ).joinToString(" · ")

private fun buildRecordingStatus(rec: DvrRecordingModel): String = buildString {
    append("Recording")
    if (rec.bytesWritten > 0L) append(" · ${DvrFormatting.formatBytes(rec.bytesWritten)}")
}

internal fun buildRecordingCaption(rec: DvrRecordingModel): String = buildString {
    when (rec.status) {
        DvrRecordingStatus.RECORDING -> append("Recording")
        DvrRecordingStatus.STOPPED_LOW_SPACE -> append("Stopped (low space)")
        DvrRecordingStatus.FAILED -> append("Failed")
        DvrRecordingStatus.COMPLETED -> append("Recording")
    }
    append(" · ")
    append(rec.channelName)
    if (rec.status == DvrRecordingStatus.COMPLETED) {
        val mins = (rec.effectiveDurationMs / 60_000L).coerceAtLeast(1L)
        append(" · ${formatMinutes(mins)}")
    }
    if (rec.bytesWritten > 0L) append(" · ${DvrFormatting.formatBytes(rec.bytesWritten)}")
    if (rec.inDrive) append(" · In Google Drive")
    if (rec.watched) append(" · Watched")
}

internal fun buildScheduleDetail(sched: DvrScheduleModel): String = buildString {
    append(sched.channelName)
    append(" · ")
    append(formatScheduleTime(sched.startMs, sched.endMs))
    if (sched.repeatRule != DvrRepeatRule.ONCE) {
        append(" · ")
        append(sched.repeatRule.label)
    }
}

internal fun formatDateLabel(epochMs: Long): String =
    SimpleDateFormat("MMM d", Locale.US).format(Date(epochMs))

internal fun formatScheduleTime(startMs: Long, endMs: Long): String {
    val day = SimpleDateFormat("EEE MMM d", Locale.US).format(Date(startMs))
    val time = SimpleDateFormat("h:mm a", Locale.US)
    return "$day, ${time.format(Date(startMs))}–${time.format(Date(endMs))}"
}

private fun formatMinutes(minutes: Long): String =
    if (minutes >= 60L) "${minutes / 60L}h ${minutes % 60L}m" else "${minutes}m"

internal enum class DriveNoticeAction { NONE, RETRY, CONNECT }

internal data class DriveStatusNoticeData(
    val message: String,
    val actionLabel: String? = null,
    val action: DriveNoticeAction = DriveNoticeAction.NONE,
    val isError: Boolean = false,
)

internal fun driveStatusNotice(
    state: DriveRecordingsState,
    error: String?,
    hasDriveRecordings: Boolean,
    canOfferConnect: Boolean,
): DriveStatusNoticeData? {
    if (!error.isNullOrBlank()) {
        return DriveStatusNoticeData(
            message = error,
            actionLabel = if (state == DriveRecordingsState.NEEDS_RECONNECT) "Reconnect" else "Retry",
            action = if (state == DriveRecordingsState.NEEDS_RECONNECT) DriveNoticeAction.CONNECT else DriveNoticeAction.RETRY,
            isError = true,
        )
    }
    return when (state) {
        DriveRecordingsState.OFFLINE -> DriveStatusNoticeData(
            message = "Offline — can't refresh Google Drive recordings.",
            actionLabel = "Retry",
            action = DriveNoticeAction.RETRY,
            isError = true,
        )
        DriveRecordingsState.NEEDS_RECONNECT -> DriveStatusNoticeData(
            message = "Reconnect Google Drive to see and play Drive recordings.",
            actionLabel = "Reconnect",
            action = DriveNoticeAction.CONNECT,
            isError = true,
        )
        DriveRecordingsState.DISCONNECTED -> if (hasDriveRecordings) {
            DriveStatusNoticeData(
                message = "Google Drive is disconnected. Connect it to play Drive recordings.",
                actionLabel = if (canOfferConnect) "Connect" else null,
                action = if (canOfferConnect) DriveNoticeAction.CONNECT else DriveNoticeAction.NONE,
                isError = true,
            )
        } else {
            null
        }
        DriveRecordingsState.ERROR -> DriveStatusNoticeData(
            message = "Couldn't load Google Drive recordings.",
            actionLabel = "Retry",
            action = DriveNoticeAction.RETRY,
            isError = true,
        )
        DriveRecordingsState.IDLE,
        DriveRecordingsState.LOADING,
        DriveRecordingsState.LOADED,
        -> null
    }
}

@Composable
private fun DriveStatusNotice(
    message: String,
    actionLabel: String?,
    isError: Boolean,
    onAction: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = SlateSize.edgeStart)
            .clip(SlateShapes.md)
            .background(colors.cardElevated)
            .padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s16),
    ) {
        Box(
            modifier = Modifier
                .size(width = 14.dp, height = 6.dp)
                .background(if (isError) colors.stateLive else colors.inkSecondary),
        )
        Text(
            text = message,
            style = SlateTheme.typography.metaTabular,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            SlateActionButton(onClick = onAction) { ink -> ActionLabel(actionLabel, ink) }
        }
    }
}
