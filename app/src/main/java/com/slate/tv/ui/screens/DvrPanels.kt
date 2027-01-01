package com.slate.tv.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.DvrRecordingModel
import com.slate.tv.domain.DvrRepeatRule
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.PremiumLockIcon
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateBottomPanel
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bottom panel shown when clicking a future (or current) programme in the TV Guide to schedule a recording,
 * choose overtime padding, and set a recurring rule (Once / Every day / Mon-Fri / Every week / Same show).
 */
@Composable
fun GuideRecordPanel(
    channel: GuideChannelModel,
    programme: GuideProgrammeModel,
    defaultEndPaddingMin: Int,
    alreadyScheduled: Boolean,
    isAiringNow: Boolean,
    /** Recording needs Premium: the button carries the lock, and the choices that go with it are left out. */
    locked: Boolean,
    onConfirmRecord: (endPaddingMin: Int, repeatRule: DvrRepeatRule) -> Unit,
    onCancelScheduled: () -> Unit,
    onWatchChannel: () -> Unit,
    onDismiss: () -> Unit,
    /** Label for an inline Drive connect button when Drive is configured but not connected. */
    driveConnectLabel: String? = null,
    onConnectDrive: () -> Unit = {},
) {
    val colors = SlateTheme.colors
    var endPaddingMin by remember(programme.startMs) {
        mutableIntStateOf(RECORD_PADDING_OPTIONS.firstOrNull { it == defaultEndPaddingMin } ?: 5)
    }
    var repeatRule by remember(programme.startMs) { mutableStateOf(DvrRepeatRule.ONCE) }
    val first = remember { FocusRequester() }
    RequestFocusOnce(first, programme.startMs)

    val timeFmt = remember { SimpleDateFormat("EEE h:mm a", Locale.US) }
    val endFmt = remember { SimpleDateFormat("h:mm a", Locale.US) }

    SlateBottomPanel(onDismiss = onDismiss) {
        Text(
            text = programme.title,
            style = SlateTheme.typography.screenTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(SlateSpace.s6))
        Text(
            text = "${channel.name} · ${timeFmt.format(Date(programme.startMs))}–${endFmt.format(Date(programme.endMs))}",
            style = SlateTheme.typography.metaTabular,
            color = colors.inkSecondary,
        )
        if (programme.description.isNotBlank()) {
            Spacer(Modifier.height(SlateSpace.s8))
            Text(
                text = programme.description,
                style = SlateTheme.typography.bodySynopsis,
                color = colors.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 600.dp),
            )
        }
        Spacer(Modifier.height(SlateSpace.s20))
        SlateActionRow {
            if (alreadyScheduled) {
                SlateActionButton(onClick = onCancelScheduled, modifier = Modifier.focusRequester(first)) { ink ->
                    ActionLabel("Cancel recording", ink)
                }
            } else {
                SlateActionButton(
                    onClick = { onConfirmRecord(endPaddingMin, repeatRule) },
                    modifier = Modifier.focusRequester(first),
                ) { ink ->
                    ActionLabel(
                        if (isAiringNow) "Record now" else "Record this show",
                        ink,
                        PremiumLockIcon.takeIf { locked },
                    )
                }
                if (!locked) {
                    SlateActionButton(
                        onClick = {
                            val idx = RECORD_PADDING_OPTIONS.indexOf(endPaddingMin)
                            endPaddingMin = RECORD_PADDING_OPTIONS[(idx + 1) % RECORD_PADDING_OPTIONS.size]
                        },
                    ) { ink ->
                        ActionLabel(if (endPaddingMin == 0) "End: On time" else "End: +${endPaddingMin}m", ink)
                    }
                    SlateActionButton(
                        onClick = {
                            val all = DvrRepeatRule.entries
                            repeatRule = all[(all.indexOf(repeatRule) + 1) % all.size]
                        },
                    ) { ink ->
                        ActionLabel("Repeat: ${repeatRule.label}", ink)
                    }
                }
            }
            if (driveConnectLabel != null && !alreadyScheduled && !locked) {
                SlateActionButton(onClick = onConnectDrive) { ink ->
                    ActionLabel(driveConnectLabel, ink)
                }
            }
            SlateActionButton(onClick = onWatchChannel) { ink ->
                ActionLabel("Watch channel", ink)
            }
        }
    }
}

/**
 * Manual timer recording panel (for channels without EPG data or custom time blocks).
 */
@Composable
fun ManualSchedulePanel(
    channel: LiveCardModel,
    onSchedule: (startDelayMin: Int, durationMin: Int, repeatRule: DvrRepeatRule) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = SlateTheme.colors
    var delayMin by remember(channel.channelKey) { mutableIntStateOf(0) }
    var durationMin by remember(channel.channelKey) { mutableIntStateOf(60) }
    var repeatRule by remember(channel.channelKey) { mutableStateOf(DvrRepeatRule.ONCE) }
    val first = remember { FocusRequester() }
    RequestFocusOnce(first, channel.channelKey)

    SlateBottomPanel(onDismiss = onDismiss) {
        Text(
            text = "Schedule ${channel.channelName}",
            style = SlateTheme.typography.screenTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(SlateSpace.s6))
        Text(
            text = "Record this channel for a fixed duration, even when guide listings are missing.",
            style = SlateTheme.typography.bodySynopsis,
            color = colors.inkSecondary,
        )
        Spacer(Modifier.height(SlateSpace.s20))
        SlateActionRow {
            SlateActionButton(
                onClick = { onSchedule(delayMin, durationMin, repeatRule) },
                modifier = Modifier.focusRequester(first),
            ) { ink ->
                ActionLabel(if (delayMin == 0) "Start recording" else "Schedule recording", ink)
            }
            SlateActionButton(
                onClick = {
                    val idx = RECORD_DELAY_OPTIONS_MIN.indexOf(delayMin)
                    delayMin = RECORD_DELAY_OPTIONS_MIN[(idx + 1) % RECORD_DELAY_OPTIONS_MIN.size]
                },
            ) { ink ->
                ActionLabel(if (delayMin == 0) "Start: Now" else "Start: +${delayMin}m", ink)
            }
            SlateActionButton(
                onClick = {
                    val idx = RECORD_LENGTH_OPTIONS_MIN.indexOf(durationMin)
                    durationMin = RECORD_LENGTH_OPTIONS_MIN[(idx + 1) % RECORD_LENGTH_OPTIONS_MIN.size]
                },
            ) { ink ->
                val label = if (durationMin >= 60) "${durationMin / 60}h" else "${durationMin}m"
                ActionLabel("Length: $label", ink)
            }
            SlateActionButton(
                onClick = {
                    val all = DvrRepeatRule.entries.filter { it != DvrRepeatRule.SERIES }
                    repeatRule = all[(all.indexOf(repeatRule).coerceAtLeast(0) + 1) % all.size]
                },
            ) { ink ->
                ActionLabel("Repeat: ${repeatRule.label}", ink)
            }
        }
    }
}

/**
 * Single-connection IPTV guard: shown when the user tries to tune a different live channel while
 * a recording is active and maxConnections == 1.
 */
@Composable
fun RecordingConflictPanel(
    activeRecording: DvrRecordingModel,
    onWatchRecording: () -> Unit,
    onStopAndTune: () -> Unit,
    onTuneAnyway: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = SlateTheme.colors
    val first = remember { FocusRequester() }
    RequestFocusOnce(first, activeRecording.id)

    SlateBottomPanel(onDismiss = onDismiss) {
        Text(
            text = "Recording ${activeRecording.channelName}",
            style = SlateTheme.typography.screenTitle,
            color = colors.inkPrimary,
        )
        Spacer(Modifier.height(SlateSpace.s8))
        Text(
            text = "Watching another channel while recording uses a second provider connection. Most IPTV plans allow one stream at a time.",
            style = SlateTheme.typography.bodySynopsis,
            color = colors.inkSecondary,
            modifier = Modifier.widthIn(max = 580.dp),
        )
        Spacer(Modifier.height(SlateSpace.s20))
        SlateActionRow {
            SlateActionButton(onClick = onWatchRecording, modifier = Modifier.focusRequester(first)) { ink ->
                ActionLabel("Watch recording", ink)
            }
            SlateActionButton(onClick = onStopAndTune) { ink ->
                ActionLabel("Stop recording & tune", ink)
            }
            SlateActionButton(onClick = onTuneAnyway) { ink ->
                ActionLabel("Use 2nd connection", ink)
            }
        }
    }
}
