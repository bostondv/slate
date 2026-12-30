package com.slate.tv.ui.touch

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.slate.tv.data.dvr.canScheduleExactAlarms
import com.slate.tv.data.dvr.exactAlarmSettingsIntent
import com.slate.tv.domain.DvrRepeatRule
import com.slate.tv.domain.DvrScheduleModel
import com.slate.tv.ui.components.PremiumLockIcon
import com.slate.tv.ui.components.SlateRgbBar
import com.slate.tv.ui.screens.buildScheduleDetail
import com.slate.tv.ui.screens.formatScheduleTime
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** Recordings still to come, one-off and repeating. */
@Composable
fun TouchLibraryScheduled(
    schedules: List<DvrScheduleModel>,
    canRecord: Boolean,
    canOfferUpgrade: Boolean,
    onUpgrade: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenSettings: () -> Unit,
    onCancel: (DvrScheduleModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirm by remember { mutableStateOf<Long?>(null) }
    val lapsed = !canRecord && canOfferUpgrade
    Column(modifier) {
        if (lapsed) TouchLapsedNotice("Renew Slate Premium to record new shows.", onUpgrade)
        if (schedules.isEmpty()) {
            TouchEmptyState(
                title = "Nothing scheduled",
                body = "Pick an upcoming show in the Live TV guide to record it once or every time.",
                actionLabel = "Open Live TV",
                onAction = onOpenGuide,
                secondaryLabel = "Recording settings",
                onSecondary = onOpenSettings,
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = SlateSpace.s24)) {
                item(key = "timing") { TimingNotice() }
                items(schedules, key = { it.id }) { schedule ->
                    TouchListRow(
                        title = schedule.title,
                        subtitle = buildScheduleDetail(schedule),
                        onClick = { confirm = schedule.id },
                        onHold = { confirm = schedule.id },
                        leading = { TouchChannelLogo(schedule.channelLogoUrl, schedule.channelName, size = 44.dp) },
                        trailing = {
                            TouchIconButton(Icons.Rounded.Close, "Cancel recording of ${schedule.title}", { confirm = schedule.id })
                        },
                    )
                }
                item(key = "settings") {
                    TouchSecondaryButton("Recording settings", onOpenSettings, Modifier.padding(horizontal = SlateSpace.s4))
                }
            }
        }
    }
    schedules.firstOrNull { it.id == confirm }?.let { schedule ->
        TouchLibraryConfirm(
            title = "Cancel ${schedule.title}?",
            message = listOfNotNull(
                schedule.channelName,
                formatScheduleTime(schedule.startMs, schedule.endMs),
                schedule.repeatRule.label.takeIf { schedule.repeatRule != DvrRepeatRule.ONCE },
            ).joinToString(" · "),
            confirm = "Cancel recording",
            onConfirm = { onCancel(schedule) },
            onDismiss = { confirm = null },
        )
    }
}

/** Says when Slate has to be open for these to start, and offers the permission that removes that. */
@Composable
private fun TimingNotice() {
    val context = LocalContext.current
    var exact by remember { mutableStateOf(canScheduleExactAlarms(context)) }
    LifecycleResumeEffect(Unit) {
        exact = canScheduleExactAlarms(context)
        onPauseOrDispose {}
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        exact = canScheduleExactAlarms(context)
    }
    if (exact) return
    val intent = remember(context) { exactAlarmSettingsIntent(context) }
    Column(Modifier.fillMaxWidth().padding(horizontal = touchEdge(), vertical = SlateSpace.s8)) {
        Text(
            "Keep Slate open when a recording is due to start.",
            style = TouchType.body,
            color = SlateTheme.colors.inkSecondary,
        )
        if (intent != null) {
            TouchSecondaryButton("Allow recording while closed", { runCatching { launcher.launch(intent) } })
        }
    }
}

@Composable
internal fun TouchLapsedNotice(message: String, onUpgrade: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = touchEdge(), vertical = SlateSpace.s8)) {
        Text(message, style = TouchType.body, color = SlateTheme.colors.inkSecondary)
        TouchSecondaryButton("Get Premium", onUpgrade)
    }
}

/** What someone without Premium sees in place of an empty Offline or Scheduled. */
@Composable
fun TouchLibraryPreview(canOfferUpgrade: Boolean, onUpgrade: () -> Unit, modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = touchEdge(), vertical = SlateSpace.s16),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s16),
    ) {
        SlateRgbBar(Modifier.fillMaxWidth().height(5.dp))
        Text("WATCH OFFLINE & RECORD LIVE TV.", style = TouchType.hero, color = colors.inkPrimary)
        Text(
            "Download movies and episodes to watch offline, and record live games and shows. Files save to " +
                "this device, a USB drive or a shared folder on your Wi-Fi.",
            style = TouchType.body,
            color = colors.inkSecondary,
            modifier = Modifier.widthIn(max = 520.dp),
        )
        PreviewLine(colors.rgbRed, "Instant and scheduled", "Record what's on now or any upcoming show.")
        PreviewLine(colors.rgbGreen, "Repeating", "Daily, weekdays, weekly or every airing of a show.")
        PreviewLine(colors.rgbBlue, "Yours to keep", "No cloud limits. Watch from the start while it records.")
        if (canOfferUpgrade) TouchPrimaryButton("Get Slate Premium", onUpgrade, Modifier.fillMaxWidth().widthIn(max = 420.dp))
    }
}

@Composable
private fun PreviewLine(block: Color, title: String, detail: String) {
    val colors = SlateTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12)) {
        Box(Modifier.padding(top = SlateSpace.s8).size(width = 14.dp, height = 6.dp).background(block))
        Column {
            Text(title, style = TouchType.rowTitle, color = colors.inkPrimary)
            Text(detail, style = TouchType.meta, color = colors.inkSecondary)
        }
    }
}

/** An item's details and everything that can be done with it. */
@Composable
internal fun TouchLibrarySheet(
    title: String,
    info: String,
    error: String,
    primary: Pair<String, () -> Unit>?,
    options: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
    /** Labels of the options that need Premium. */
    locked: Set<String> = emptySet(),
) {
    val colors = SlateTheme.colors
    TouchSheet(onDismiss = onDismiss, title = title) {
        SheetText(info, colors.inkSecondary)
        if (error.isNotBlank()) SheetText(error, colors.stateLive)
        if (primary != null) SheetButton(primary.first, true) { onDismiss(); primary.second() }
        options.forEach { (label, action) -> SheetButton(label, false, PremiumLockIcon.takeIf { label in locked }) { onDismiss(); action() } }
    }
}

@Composable
internal fun TouchLibraryConfirm(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    TouchSheet(onDismiss = onDismiss, title = title) {
        SheetText(message, SlateTheme.colors.inkSecondary)
        SheetButton(confirm, true) { onDismiss(); onConfirm() }
        SheetButton("Keep", false, onClick = onDismiss)
    }
}

@Composable
private fun SheetText(text: String, color: Color) {
    Text(text, style = TouchType.meta, color = color, modifier = Modifier.padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s4))
}

@Composable
private fun ColumnScope.SheetButton(label: String, main: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s4)
    if (main) TouchPrimaryButton(label, onClick, modifier) else TouchSecondaryButton(label, onClick, modifier, icon)
}
