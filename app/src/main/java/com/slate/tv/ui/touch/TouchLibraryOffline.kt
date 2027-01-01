package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.DownloadState
import com.slate.tv.data.download.downloadChoices
import com.slate.tv.data.download.downloadState
import com.slate.tv.data.download.downloadStatus
import com.slate.tv.data.download.fraction
import com.slate.tv.domain.DriveRecordingsState
import com.slate.tv.domain.DvrFormatting
import com.slate.tv.domain.DvrRecordingModel
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.DvrStorageVolume
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.screens.DriveNoticeAction
import com.slate.tv.ui.screens.buildDownloadCaption
import com.slate.tv.ui.screens.buildRecordingCaption
import com.slate.tv.ui.screens.downloadQueueOrder
import com.slate.tv.ui.screens.driveStatusNotice
import com.slate.tv.ui.screens.finished
import com.slate.tv.ui.screens.formatDateLabel
import com.slate.tv.ui.screens.formatDownloadSubtitle
import com.slate.tv.ui.screens.formatDownloadTitle
import com.slate.tv.ui.screens.localOrRemoteUrl
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** What the Offline tab can ask for. */
class OfflineActions(
    val onUpgrade: () -> Unit = {},
    val onBrowse: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onConnectDrive: () -> Unit = {},
    val onRetryDrive: () -> Unit = {},
    val onOpenDetail: (String) -> Unit = {},
    val onPlayDownload: (DownloadEntity) -> Unit = {},
    val onDownloadChoice: (DownloadEntity, DownloadChoice) -> Unit = { _, _ -> },
    val onPlayRecording: (DvrRecordingModel) -> Unit = {},
    val onDeleteRecording: (DvrRecordingModel) -> Unit = {},
)

/** Wide enough for the queue and what's ready side by side. */
private val TWO_PANES = 840.dp

/** Storage, what is saving now, and what is ready to watch, with any recordings an earlier version made. */
@Composable
fun TouchLibraryOffline(
    downloads: List<DownloadEntity>,
    recordings: List<DvrRecordingModel>,
    volume: DvrStorageVolume?,
    canDownload: Boolean,
    canOfferUpgrade: Boolean,
    actions: OfflineActions,
    modifier: Modifier = Modifier,
    driveConnectLabel: String? = null,
    driveListState: DriveRecordingsState = DriveRecordingsState.IDLE,
    driveError: String? = null,
) {
    var downloadSheet by remember { mutableStateOf<Long?>(null) }
    var recordingSheet by remember { mutableStateOf<Long?>(null) }
    var removeDownload by remember { mutableStateOf<Long?>(null) }
    var removeRecording by remember { mutableStateOf<Long?>(null) }
    var expanded by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val queue = remember(downloads) {
        downloads.filter { it.downloadState != DownloadState.DOWNLOADED }.sortedBy(::downloadQueueOrder)
    }
    val groups = remember(downloads) { readyGroups(downloads.finished()) }
    val recorded = remember(recordings) { recordings.finished() }
    val lapsed = !canDownload && canOfferUpgrade

    val driveNotice = remember(driveListState, driveError, recordings, driveConnectLabel) {
        driveStatusNotice(driveListState, driveError, recordings.any { it.inDrive }, driveConnectLabel != null)
    }

    if (queue.isEmpty() && groups.isEmpty() && recorded.isEmpty()) {
        val body = when (driveListState) {
            DriveRecordingsState.OFFLINE -> "Offline — can't refresh Google Drive recordings right now."
            DriveRecordingsState.NEEDS_RECONNECT -> "Reconnect Google Drive to see and play your Drive recordings."
            DriveRecordingsState.ERROR -> driveError ?: "Couldn't load Google Drive recordings."
            else -> "Download a movie or episode from its page."
        }
        val secondaryLabel = when (driveListState) {
            DriveRecordingsState.OFFLINE, DriveRecordingsState.ERROR -> "Retry Google Drive"
            else -> driveConnectLabel ?: "Download settings"
        }
        val onSecondary = when (driveListState) {
            DriveRecordingsState.OFFLINE, DriveRecordingsState.ERROR -> actions.onRetryDrive
            else -> if (driveConnectLabel != null) actions.onConnectDrive else actions.onOpenSettings
        }
        TouchEmptyState(
            title = "Nothing offline yet",
            body = body,
            modifier = modifier,
            actionLabel = "Browse movies",
            onAction = actions.onBrowse,
            secondaryLabel = secondaryLabel,
            onSecondary = onSecondary,
        )
        return
    }

    /* Removing what is saved is asked about first; cancelling something with nothing saved yet isn't. */
    fun choose(row: DownloadEntity, choice: DownloadChoice) {
        val removes = choice == DownloadChoice.DELETE || (choice == DownloadChoice.CANCEL && row.bytesDownloaded > 0L)
        if (removes) removeDownload = row.id else actions.onDownloadChoice(row, choice)
    }

    val top: LazyListScope.() -> Unit = {
        if (lapsed) {
            item(key = "lapsed") {
                TouchLapsedNotice(
                    "What you saved stays playable. Renew Slate Premium to download more.",
                    actions.onUpgrade,
                )
            }
        }
        if (driveNotice != null) {
            item(key = "drive_notice") {
                val colors = SlateTheme.colors
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = touchEdge(), vertical = SlateSpace.s6)
                        .clip(SlateShapes.md)
                        .background(colors.cardElevated)
                        .padding(horizontal = SlateSpace.s12, vertical = SlateSpace.s10),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
                    Box(Modifier.size(width = 10.dp, height = 5.dp).background(if (driveNotice.isError) colors.stateLive else colors.inkSecondary))
                    Text(driveNotice.message, style = TouchType.meta, color = colors.inkPrimary, modifier = Modifier.weight(1f))
                    when (driveNotice.action) {
                        DriveNoticeAction.RETRY -> TouchSecondaryButton(driveNotice.actionLabel ?: "Retry", actions.onRetryDrive)
                        DriveNoticeAction.CONNECT -> TouchSecondaryButton(driveNotice.actionLabel ?: "Connect", actions.onConnectDrive)
                        DriveNoticeAction.NONE -> Unit
                    }
                }
            }
        }
        item(key = "storage") { StorageSummary(downloads, recordings, volume) }
        if (queue.isNotEmpty()) {
            item(key = "queue_heading") {
                TouchSectionHeading("Downloading", count = formatCount(queue.size))
            }
            items(queue, key = { "dl:${it.id}" }) { row ->
                QueueRow(row, onClick = { downloadSheet = row.id }, onChoose = ::choose)
            }
        }
    }
    val ready: LazyListScope.() -> Unit = {
        val count = groups.sumOf { it.rows.size } + recorded.size
        if (count > 0) {
            item(key = "ready_heading") {
                val bytes = groups.sumOf { group -> group.rows.sumOf { it.bytesDownloaded } } + recorded.filterNot { it.inDrive }.sumOf { it.bytesWritten }
                TouchSectionHeading(
                    "Ready to watch",
                    count = formatCount(count),
                    trailing = DvrFormatting.formatBytes(bytes).takeIf { bytes > 0L },
                )
            }
        }
        groups.forEach { group ->
            if (!group.isSeries) {
                item(key = group.key) {
                    val row = group.next
                    DownloadReadyRow(row, buildDownloadCaption(row), { downloadSheet = row.id }, actions.onPlayDownload)
                }
            } else {
                val open = group.key in expanded
                item(key = group.key) {
                    SeriesRow(
                        group = group,
                        open = open,
                        onToggle = { expanded = if (open) expanded - group.key else expanded + group.key },
                        onPlay = { actions.onPlayDownload(group.next) },
                    )
                }
                if (open) {
                    items(group.rows, key = { "dl:${it.id}" }) { row ->
                        DownloadReadyRow(
                            row,
                            buildDownloadCaption(row),
                            { downloadSheet = row.id },
                            actions.onPlayDownload,
                            Modifier.padding(start = SlateSpace.s20),
                        )
                    }
                }
            }
        }
        items(recorded, key = { "rec:${it.id}" }) { rec ->
            RecordingRow(
                rec,
                onClick = { recordingSheet = rec.id },
                icon = if (rec.canPlay) Icons.Rounded.PlayArrow else Icons.Rounded.Close,
                action = if (rec.canPlay) "Play ${rec.title}" else "Delete ${rec.title}",
                onAction = { if (rec.canPlay) actions.onPlayRecording(rec) else removeRecording = rec.id },
            )
        }
    }
    val padding = PaddingValues(bottom = SlateSpace.s24)

    BoxWithConstraints(modifier) {
        if (maxWidth >= TWO_PANES) {
            Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
                LazyColumn(Modifier.weight(2f).fillMaxHeight(), contentPadding = padding, content = top)
                LazyColumn(Modifier.weight(3f).fillMaxHeight(), contentPadding = padding, content = ready)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = padding) {
                top()
                ready()
            }
        }
    }

    // Looked up by id, so a sheet follows its row and closes if the row goes
    downloads.firstOrNull { it.id == downloadSheet }?.let { row ->
        val close = { downloadSheet = null }
        val done = row.downloadState == DownloadState.DOWNLOADED
        // As on TV: without Premium or an offer of it, only what manages what's there
        val choices = downloadChoices(row).filter {
            canDownload || canOfferUpgrade || !it.needsPremium
        }
        TouchLibrarySheet(
            title = formatDownloadTitle(row),
            info = listOfNotNull(
                formatDownloadSubtitle(row).takeIf { it.isNotBlank() },
                downloadStatus(row),
                row.bytesDownloaded.takeIf { it > 0L }?.let { DvrFormatting.formatBytes(it) },
            ).joinToString(" · "),
            error = row.errorMessage,
            primary = if (done) (if (row.positionMs > 15_000L) "Resume" else "Play") to { actions.onPlayDownload(row) } else null,
            options = buildList {
                if (row.itemKey.isNotBlank()) add("View details" to { actions.onOpenDetail(row.itemKey) })
                choices.forEach { choice -> add(choice.label to { choose(row, choice) }) }
            },
            onDismiss = close,
            locked = if (canDownload) emptySet() else choices.filter { it.needsPremium }.map { it.label }.toSet(),
        )
    }
    recordings.firstOrNull { it.id == recordingSheet }?.let { rec ->
        TouchLibrarySheet(
            title = rec.title,
            info = listOfNotNull(
                rec.channelName,
                formatDateLabel(rec.startMs),
                rec.bytesWritten.takeIf { it > 0L }?.let { DvrFormatting.formatBytes(it) },
                rec.storageKind.label,
            ).joinToString(" · "),
            error = rec.errorMessage,
            primary = if (rec.canPlay) {
                (if (rec.positionMs > 15_000L && !rec.watched) "Resume" else "Play") to { actions.onPlayRecording(rec) }
            } else {
                null
            },
            options = listOf("Delete" to { removeRecording = rec.id }),
            onDismiss = { recordingSheet = null },
        )
    }
    downloads.firstOrNull { it.id == removeDownload }?.let { row ->
        val done = row.downloadState == DownloadState.DOWNLOADED
        TouchLibraryConfirm(
            title = "${if (done) "Delete" else "Cancel"} ${formatDownloadTitle(row)}?",
            message = "The ${DvrFormatting.formatBytes(row.bytesDownloaded)} saved on this device will be removed.",
            confirm = if (done) "Delete download" else "Cancel download",
            onConfirm = { actions.onDownloadChoice(row, if (done) DownloadChoice.DELETE else DownloadChoice.CANCEL) },
            onDismiss = { removeDownload = null },
        )
    }
    recordings.firstOrNull { it.id == removeRecording }?.let { rec ->
        TouchLibraryConfirm(
            title = "Delete ${rec.title}?",
            message = if (rec.inDrive) {
                "The recording (${DvrFormatting.formatBytes(rec.bytesWritten)}) will be permanently deleted from Google Drive, on every device."
            } else {
                "The recorded video file (${DvrFormatting.formatBytes(rec.bytesWritten)}) will be removed from ${rec.storageKind.label}."
            },
            confirm = "Delete",
            onConfirm = { actions.onDeleteRecording(rec) },
            onDismiss = { removeRecording = null },
        )
    }
}

/** Free space, what Slate uses of it, and the split with recordings where there are any. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageSummary(
    downloads: List<DownloadEntity>,
    recordings: List<DvrRecordingModel>,
    volume: DvrStorageVolume?,
) {
    val colors = SlateTheme.colors
    val downloaded = downloads.sumOf { it.bytesDownloaded }
    val recorded = recordings.filterNot { it.inDrive }.sumOf { it.bytesWritten }
    val free = volume?.freeBytes?.coerceAtLeast(0L)
    val where = volume?.kind?.takeIf { it != DvrStorageKind.INTERNAL }?.label
    Column(
        Modifier.fillMaxWidth().padding(horizontal = touchEdge(), vertical = SlateSpace.s8),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
    ) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (free != null) {
                Text(
                    listOfNotNull("${DvrFormatting.formatBytes(free)} free", where).joinToString(" · "),
                    style = TouchType.rowTitle,
                    color = colors.inkPrimary,
                )
            }
            Text(
                "${DvrFormatting.formatBytes(downloaded + recorded)} used by Slate",
                style = TouchType.meta,
                color = colors.inkSecondary,
            )
        }
        if (free != null) {
            val total = (free + downloaded + recorded).coerceAtLeast(1L).toFloat()
            Row(Modifier.fillMaxWidth().height(6.dp).background(colors.hairlineRail)) {
                // A sliver still shows for anything saved
                if (downloaded > 0L) Segment(downloaded / total, colors.inkPrimary)
                if (recorded > 0L) Segment(recorded / total, colors.rgbBlue)
                val rest = 1f - (downloaded + recorded) / total
                if (rest > 0f) Box(Modifier.weight(rest))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s16)) {
            Legend(colors.inkPrimary, "Downloads ${DvrFormatting.formatBytes(downloaded)}")
            if (recorded > 0L) Legend(colors.rgbBlue, "Recordings ${DvrFormatting.formatBytes(recorded)}")
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Segment(share: Float, color: Color) {
    Box(Modifier.weight(share.coerceAtLeast(0.01f)).fillMaxHeight().padding(end = 2.dp).background(color))
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6)) {
        Box(Modifier.size(8.dp).background(color))
        Text(label, style = TouchType.caption, color = SlateTheme.colors.inkSecondary)
    }
}

private fun posterOf(row: DownloadEntity): String = localOrRemoteUrl(row.posterPath, row.posterUrl)

@Composable
private fun Poster(url: String, title: String) {
    TouchArtwork(url, title, Modifier.width(52.dp).aspectRatio(2f / 3f), widthPx = 156, heightPx = 234)
}

@Composable
private fun RowButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    TouchIconButton(icon, description, onClick)
}

@Composable
private fun QueueRow(row: DownloadEntity, onClick: () -> Unit, onChoose: (DownloadEntity, DownloadChoice) -> Unit) {
    val button = queueButton(row)
    val episode = "S${row.seasonNumber} E${row.episodeNumber}"
        .takeIf { row.episodeId.isNotBlank() && row.seasonNumber > 0 && row.episodeNumber > 0 }
    TouchListRow(
        title = row.title,
        subtitle = listOfNotNull(episode, downloadStatus(row)).joinToString(" · "),
        onClick = onClick,
        onHold = onClick,
        progress = row.fraction?.takeIf {
            it > 0f && (row.downloadState == DownloadState.DOWNLOADING || row.downloadState == DownloadState.PAUSED)
        },
        leading = { Poster(posterOf(row), row.title) },
        trailing = button?.let { choice ->
            {
                val icon = when (choice) {
                    DownloadChoice.PAUSE -> Icons.Rounded.Pause
                    DownloadChoice.RESUME -> Icons.Rounded.PlayArrow
                    DownloadChoice.RETRY -> Icons.Rounded.Refresh
                    else -> Icons.Rounded.Close
                }
                RowButton(icon, "${choice.label}, ${formatDownloadTitle(row)}") { onChoose(row, choice) }
            }
        },
    )
}

@Composable
private fun DownloadReadyRow(
    row: DownloadEntity,
    subtitle: String,
    onMore: () -> Unit,
    onPlay: (DownloadEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    TouchListRow(
        title = row.title,
        subtitle = subtitle,
        onClick = onMore,
        onHold = onMore,
        modifier = modifier,
        leading = { Poster(posterOf(row), row.title) },
        trailing = { RowButton(Icons.Rounded.PlayArrow, "Play ${formatDownloadTitle(row)}") { onPlay(row) } },
    )
}

/** A series' saved episodes; the row opens the list of them. */
@Composable
private fun SeriesRow(group: ReadyGroup, open: Boolean, onToggle: () -> Unit, onPlay: () -> Unit) {
    val first = group.rows.first()
    TouchListRow(
        title = first.title,
        subtitle = seriesCaption(group.rows),
        onClick = onToggle,
        modifier = Modifier.semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
        leading = { Poster(posterOf(first), first.title) },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = SlateTheme.colors.inkMuted,
                )
                RowButton(Icons.Rounded.PlayArrow, "Play ${formatDownloadTitle(group.next)}", onPlay)
            }
        },
    )
}

/** One made by a version that recorded on phones and tablets; it plays and deletes. */
@Composable
private fun RecordingRow(
    rec: DvrRecordingModel,
    onClick: () -> Unit,
    icon: ImageVector,
    action: String,
    onAction: () -> Unit,
) {
    val colors = SlateTheme.colors
    val subtitle = buildString {
        append(buildRecordingCaption(rec).replaceFirst(Regex("^Recording"), "Recorded ${formatDateLabel(rec.startMs)}"))
        if (rec.missingFromDrive) append(" · Removed from Drive")
    }
    TouchListRow(
        title = rec.title,
        subtitle = subtitle,
        onClick = onClick,
        onHold = onClick,
        leading = {
            Box(Modifier.width(52.dp).aspectRatio(2f / 3f).clip(SlateShapes.md).background(colors.cardElevated), Alignment.Center) {
                TouchChannelLogo(rec.channelLogoUrl, rec.channelName, size = 44.dp)
                if (rec.inDrive) {
                    Text(
                        text = if (rec.missingFromDrive) "MISSING" else "DRIVE",
                        style = SlateTheme.typography.metaTabular,
                        color = if (rec.missingFromDrive) colors.inkPrimary else colors.inkSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(if (rec.missingFromDrive) colors.stateLive else colors.card)
                            .padding(vertical = 1.dp),
                    )
                }
            }
        },
        trailing = { RowButton(icon, action, onAction) },
    )
}
