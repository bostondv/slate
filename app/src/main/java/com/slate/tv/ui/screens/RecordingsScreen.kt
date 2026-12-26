package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.domain.DvrFormatting
import com.slate.tv.domain.DvrRecordingModel
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.domain.DvrRepeatRule
import com.slate.tv.domain.DvrScheduleModel
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.DvrStorageVolume
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateBottomPanel
import com.slate.tv.ui.components.SlateConfirmPanel
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateRgbBar
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.rememberTab
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class RecordingsTab(val label: String) {
    RECORDED("Recorded"),
    SCHEDULED("Scheduled"),
}

/**
 * Top-level Recordings destination (Live TV DVR).
 * - Free users see a calm preview + direct Get Premium action (existing recordings remain playable on lapse).
 * - Premium users see active & completed recordings, scheduled / recurring timers, and local/USB/SMB storage usage.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun RecordingsScreen(
    dvr: DvrRepository,
    canRecord: Boolean,
    canOfferUpgrade: Boolean,
    onUpgrade: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenRecordingSettings: () -> Unit,
    onPlayRecording: (PlaybackRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val recordings by dvr.recordings.collectAsState()
    val schedules by dvr.schedules.collectAsState()
    val volumes by dvr.storageVolumes.collectAsState()
    val settings by dvr.settings.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { dvr.refreshStorageVolumes() }

    val activeVolume = remember(volumes, settings.storageId) {
        volumes.firstOrNull { it.id == settings.storageId && it.available }
            ?: volumes.firstOrNull()
    }

    RecordingsScreenContent(
        recordings = recordings,
        schedules = schedules,
        activeVolume = activeVolume,
        canRecord = canRecord,
        canOfferUpgrade = canOfferUpgrade,
        onUpgrade = onUpgrade,
        onOpenGuide = onOpenGuide,
        onOpenRecordingSettings = onOpenRecordingSettings,
        onPlayRecording = { rec ->
            dvr.buildPlaybackRequest(rec)?.let(onPlayRecording)
        },
        onStopRecording = { rec -> dvr.stopRecording(rec.id) },
        onDeleteRecording = { rec -> scope.launch { dvr.deleteRecording(rec.id) } },
        onCancelSchedule = { sched -> scope.launch { dvr.cancelSchedule(sched.id) } },
        modifier = modifier,
    )
}

@Composable
internal fun RecordingsScreenContent(
    recordings: List<DvrRecordingModel>,
    schedules: List<DvrScheduleModel>,
    activeVolume: DvrStorageVolume?,
    canRecord: Boolean,
    canOfferUpgrade: Boolean,
    onUpgrade: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenRecordingSettings: () -> Unit,
    onPlayRecording: (DvrRecordingModel) -> Unit,
    onStopRecording: (DvrRecordingModel) -> Unit,
    onDeleteRecording: (DvrRecordingModel) -> Unit,
    onCancelSchedule: (DvrScheduleModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var selectedTab by rememberTab("recordings", RecordingsTab.RECORDED)
    var actionForRecording by remember { mutableStateOf<DvrRecordingModel?>(null) }
    var confirmDelete by remember { mutableStateOf<DvrRecordingModel?>(null) }
    var confirmCancelSchedule by remember { mutableStateOf<DvrScheduleModel?>(null) }

    // Free user with no local recordings sees a clean, calm upsell preview
    if (!canRecord && recordings.isEmpty() && schedules.isEmpty()) {
        FreeDvrPreview(
            canOfferUpgrade = canOfferUpgrade,
            onUpgrade = onUpgrade,
            modifier = modifier,
        )
        return
    }

    val tabs = remember(recordings.size, schedules.size) {
        listOf(
            SubNavTabItem(RecordingsTab.RECORDED, "${RecordingsTab.RECORDED.label} (${recordings.size})"),
            SubNavTabItem(RecordingsTab.SCHEDULED, "${RecordingsTab.SCHEDULED.label} (${schedules.size})"),
        )
    }

    val storageSummary = remember(activeVolume, recordings) {
        val usedBytes = recordings.sumOf { it.bytesWritten }
        val freeText = activeVolume?.let { DvrFormatting.formatEstimatedHours(it.freeBytes) } ?: ""
        val kindLabel = activeVolume?.kind?.label.orEmpty()
        listOfNotNull(
            kindLabel.takeIf { it.isNotBlank() },
            "${DvrFormatting.formatBytes(usedBytes)} used".takeIf { usedBytes > 0L },
            freeText.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            SubNavBar(
                sectionTitle = "Recordings",
                sectionAccentHex = 0L,
                tabs = tabs,
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                statusCue = storageSummary,
            )

            if (!canRecord && canOfferUpgrade) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = SlateSize.edgeStart, end = SlateSize.edgeEnd, bottom = SlateSpace.s12),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Your saved recordings stay playable. Renew Slate Premium to record new shows.",
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(SlateSpace.s16))
                    SlateActionButton(onClick = onUpgrade) { ink -> ActionLabel("Get Premium", ink) }
                }
            }

            when (selectedTab) {
                RecordingsTab.RECORDED -> {
                    if (recordings.isEmpty()) {
                        SlateEmptyState(
                            title = "No recordings yet",
                            subtitle = "Open the Live TV Guide to schedule an upcoming show, or press Record while watching live.",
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
                            items(recordings, key = { it.id }, contentType = { "recording" }) { rec ->
                                val statusDetail = buildRecordingDetail(rec)
                                SlateRow(
                                    label = rec.title,
                                    detail = statusDetail,
                                    tint = if (rec.isRecording) colors.inkPrimary else null,
                                    detailTint = when (rec.status) {
                                        DvrRecordingStatus.RECORDING -> colors.stateLive
                                        DvrRecordingStatus.FAILED, DvrRecordingStatus.STOPPED_LOW_SPACE -> colors.stateLive
                                        DvrRecordingStatus.COMPLETED -> colors.inkSecondary
                                    },
                                    leading = if (rec.isRecording) {
                                        {
                                            Box(
                                                Modifier
                                                    .size(8.dp)
                                                    .background(colors.stateLive, CircleShape),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = { actionForRecording = rec },
                                )
                            }
                        }
                    }
                }

                RecordingsTab.SCHEDULED -> {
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
            }
        }

        actionForRecording?.let { rec ->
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
                onDelete = {
                    actionForRecording = null
                    confirmDelete = rec
                },
                onDismiss = { actionForRecording = null },
            )
        }

        confirmDelete?.let { rec ->
            SlateConfirmPanel(
                title = "Delete ${rec.title}?",
                message = "The recorded video file (${DvrFormatting.formatBytes(rec.bytesWritten)}) will be removed from ${rec.storageKind.label}.",
                confirmLabel = "Delete",
                cancelLabel = "Keep",
                onConfirm = {
                    onDeleteRecording(rec)
                    confirmDelete = null
                },
                onDismiss = { confirmDelete = null },
            )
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
private fun FreeDvrPreview(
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
                text = "RECORD LIVE TV\nON THIS TV.",
                style = SlateTheme.typography.displayHero,
                color = colors.inkPrimary,
            )
            Spacer(Modifier.height(SlateSpace.s16))
            Text(
                text = "Record live games and shows right from the Guide or while watching. Files save locally to this TV, a USB drive, or a shared folder on your Wi-Fi.",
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
private fun DvrFeatureLine(blockColor: androidx.compose.ui.graphics.Color, title: String, detail: String) {
    val colors = SlateTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12)) {
        Box(Modifier.size(width = 14.dp, height = 6.dp).background(blockColor))
        Text(title, style = SlateTheme.typography.rowText, color = colors.inkPrimary)
        Text(detail, style = SlateTheme.typography.metaTabular, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecordingActionPanel(
    recording: DvrRecordingModel,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = SlateTheme.colors
    val first = remember { FocusRequester() }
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
            append(recording.storageKind.label)
        }
        Text(text = info, style = SlateTheme.typography.metaTabular, color = colors.inkSecondary)
        if (recording.errorMessage.isNotBlank()) {
            Spacer(Modifier.height(SlateSpace.s6))
            Text(text = recording.errorMessage, style = SlateTheme.typography.metaTabular, color = colors.stateLive)
        }
        Spacer(Modifier.height(SlateSpace.s20))
        SlateActionRow {
            if (recording.bytesWritten > 0L) {
                val playLabel = when {
                    recording.isRecording -> "Watch from start"
                    recording.positionMs > 15_000L && !recording.watched -> "Resume"
                    else -> "Play"
                }
                SlateActionButton(onClick = onPlay, modifier = Modifier.focusRequester(first)) { ink ->
                    ActionLabel(playLabel, ink)
                }
            }
            if (recording.isRecording) {
                SlateActionButton(
                    onClick = onStop,
                    modifier = if (recording.bytesWritten <= 0L) Modifier.focusRequester(first) else Modifier,
                ) { ink -> ActionLabel("Stop recording", ink) }
            }
            SlateActionButton(
                onClick = onDelete,
                modifier = if (recording.bytesWritten <= 0L && !recording.isRecording) Modifier.focusRequester(first) else Modifier,
            ) { ink -> ActionLabel("Delete", ink) }
        }
    }
}

private fun buildRecordingDetail(rec: DvrRecordingModel): String = buildString {
    append(rec.channelName)
    append(" · ")
    when (rec.status) {
        DvrRecordingStatus.RECORDING -> {
            append("Recording")
            if (rec.bytesWritten > 0L) append(" · ${DvrFormatting.formatBytes(rec.bytesWritten)}")
        }
        DvrRecordingStatus.STOPPED_LOW_SPACE -> {
            append("Stopped (low space)")
            if (rec.bytesWritten > 0L) append(" · ${DvrFormatting.formatBytes(rec.bytesWritten)}")
        }
        DvrRecordingStatus.FAILED -> append("Failed")
        DvrRecordingStatus.COMPLETED -> {
            val mins = (rec.effectiveDurationMs / 60_000L).coerceAtLeast(1L)
            append(formatMinutes(mins))
            if (rec.bytesWritten > 0L) append(" · ${DvrFormatting.formatBytes(rec.bytesWritten)}")
            if (rec.watched) append(" · Watched")
        }
    }
}

private fun buildScheduleDetail(sched: DvrScheduleModel): String = buildString {
    append(sched.channelName)
    append(" · ")
    append(formatScheduleTime(sched.startMs, sched.endMs))
    if (sched.repeatRule != DvrRepeatRule.ONCE) {
        append(" · ")
        append(sched.repeatRule.label)
    }
}

private fun formatDateLabel(epochMs: Long): String =
    SimpleDateFormat("MMM d", Locale.US).format(Date(epochMs))

private fun formatScheduleTime(startMs: Long, endMs: Long): String {
    val day = SimpleDateFormat("EEE MMM d", Locale.US).format(Date(startMs))
    val time = SimpleDateFormat("h:mm a", Locale.US)
    return "$day, ${time.format(Date(startMs))}–${time.format(Date(endMs))}"
}

private fun formatMinutes(minutes: Long): String =
    if (minutes >= 60L) "${minutes / 60L}h ${minutes % 60L}m" else "${minutes}m"

@Preview(name = "Recordings Premium", widthDp = 960, heightDp = 540, backgroundColor = 0xFF0C0C0E, showBackground = true)
@Composable
private fun RecordingsPremiumPreview() {
    val now = 1_766_770_000_000L
    SlateTheme {
        RecordingsScreenContent(
            recordings = listOf(
                DvrRecordingModel(
                    id = 1L,
                    scheduleId = null,
                    channelKey = "espn",
                    channelName = "ESPN HD",
                    channelLogoUrl = "",
                    title = "NBA: Celtics at Knicks",
                    description = "",
                    startMs = now - 42 * 60_000L,
                    endMs = now + 78 * 60_000L,
                    actualStartMs = now - 42 * 60_000L,
                    actualEndMs = 0L,
                    filePath = "/tmp/nba.ts",
                    storageId = "internal",
                    storageKind = DvrStorageKind.INTERNAL,
                    bytesWritten = 680_000_000L,
                    status = DvrRecordingStatus.RECORDING,
                    errorMessage = "",
                    positionMs = 0L,
                    durationMs = 42 * 60_000L,
                    watched = false,
                ),
                DvrRecordingModel(
                    id = 2L,
                    scheduleId = null,
                    channelKey = "f1",
                    channelName = "Sky Sports F1",
                    channelLogoUrl = "",
                    title = "Monaco Grand Prix Qualifying",
                    description = "",
                    startMs = now - 24 * 3_600_000L,
                    endMs = now - 23 * 3_600_000L,
                    actualStartMs = now - 24 * 3_600_000L,
                    actualEndMs = now - 23 * 3_600_000L,
                    filePath = "/tmp/f1.ts",
                    storageId = "smb",
                    storageKind = DvrStorageKind.SMB_LAN,
                    bytesWritten = 1_420_000_000L,
                    status = DvrRecordingStatus.COMPLETED,
                    errorMessage = "",
                    positionMs = 18 * 60_000L,
                    durationMs = 72 * 60_000L,
                    watched = false,
                ),
            ),
            schedules = listOf(
                DvrScheduleModel(
                    id = 10L,
                    channelKey = "cbs",
                    channelName = "CBS",
                    channelLogoUrl = "",
                    streamUrl = "",
                    epgChannelId = "cbs",
                    title = "Evening News",
                    description = "",
                    startMs = now + 3 * 3_600_000L,
                    endMs = now + 4 * 3_600_000L,
                    startPaddingMin = 1,
                    endPaddingMin = 5,
                    repeatRule = DvrRepeatRule.WEEKDAYS,
                    enabled = true,
                    lastTriggeredMs = 0L,
                ),
            ),
            activeVolume = DvrStorageVolume("internal", "TV internal storage", DvrStorageKind.INTERNAL, 10_800_000_000L, 16_000_000_000L),
            canRecord = true,
            canOfferUpgrade = false,
            onUpgrade = {},
            onOpenGuide = {},
            onOpenRecordingSettings = {},
            onPlayRecording = {},
            onStopRecording = {},
            onDeleteRecording = {},
            onCancelSchedule = {},
        )
    }
}

@Preview(name = "Recordings Free Upsell", widthDp = 960, heightDp = 540, backgroundColor = 0xFF0C0C0E, showBackground = true)
@Composable
private fun RecordingsFreePreview() {
    SlateTheme {
        RecordingsScreenContent(
            recordings = emptyList(),
            schedules = emptyList(),
            activeVolume = null,
            canRecord = false,
            canOfferUpgrade = true,
            onUpgrade = {},
            onOpenGuide = {},
            onOpenRecordingSettings = {},
            onPlayRecording = {},
            onStopRecording = {},
            onDeleteRecording = {},
            onCancelSchedule = {},
        )
    }
}
