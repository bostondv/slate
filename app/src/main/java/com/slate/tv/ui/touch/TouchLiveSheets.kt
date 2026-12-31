@file:OptIn(ExperimentalLayoutApi::class)

package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlaylistRemove
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MAX_GROUP_CHANNELS
import com.slate.tv.domain.MAX_GROUP_NAME
import com.slate.tv.domain.OwnGroupModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.SizedImage
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.time.ZoneId
import kotlinx.coroutines.launch

/** Every bottom sheet of Live TV. */
@Composable
internal fun TouchLiveSheets(
    repository: SlateRepositoryContract,
    sheet: LiveSheet?,
    onSheet: (LiveSheet?) -> Unit,
    actions: LiveActions,
    nowMs: Long,
    span: GuideSpan,
    card: (String) -> LiveCardModel?,
    ownGroups: List<OwnGroupModel>,
    ownGroup: Long?,
    listChannel: (String) -> Boolean,
    canMove: Boolean,
    inOwnList: Boolean,
    onDetails: (LiveTarget) -> Unit,
    onReplay: (LiveTarget) -> Unit,
    onMove: () -> Unit,
    onToggleFavorite: (LiveCardModel) -> Unit,
    onRemoveFromGroup: (groupId: Long, channelKey: String) -> Unit,
    onGroupsChanged: () -> Unit,
    onGroupingDone: () -> Unit,
    onJumpTo: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val close = { onSheet(null) }
    when (sheet) {
        null -> Unit

        is LiveSheet.Menu -> {
            val target = sheet.target
            val channel = card(target.channelKey)
            val inList = listChannel(target.channelKey)
            fun done(action: () -> Unit) {
                close()
                action()
            }
            TouchSheet(onDismiss = close, title = target.programme?.title ?: target.name) {
                LiveSheetRow(Icons.Rounded.PlayArrow, if (target.programme == null) "Watch" else "Watch ${target.name}") {
                    done { actions.playLive(target.channelKey) }
                }
                LiveSheetRow(Icons.Outlined.Info, "Programme details") { done { onDetails(target) } }
                if (channel != null) {
                    if (inList && canMove) LiveSheetRow(Icons.Rounded.UnfoldMore, "Move") { done(onMove) }
                    if (!(inList && inOwnList && ownGroup != null)) {
                        LiveSheetRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to group…") {
                            onSheet(LiveSheet.AddToGroup(channel))
                        }
                    }
                    LiveSheetRow(
                        if (channel.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                        if (channel.isFavorite) "Remove from favorites" else "Add to favorites",
                    ) { done { onToggleFavorite(channel) } }
                    if (inList && ownGroup != null) {
                        LiveSheetRow(Icons.Outlined.PlaylistRemove, "Remove from group") {
                            done { onRemoveFromGroup(ownGroup, channel.channelKey) }
                        }
                    }
                }
            }
        }

        is LiveSheet.Details -> TouchSheet(onDismiss = close) {
            ProgrammeDetails(
                repository = repository,
                target = sheet.target,
                card = card(sheet.target.channelKey),
                nowMs = nowMs,
                actions = actions,
                onReplay = onReplay,
                onDone = close,
                modifier = Modifier.padding(horizontal = SlateSpace.s20),
            )
        }

        is LiveSheet.AddToGroup -> {
            val finish = {
                close()
                onGroupingDone()
            }
            TouchSheet(onDismiss = finish, title = "Add ${sheet.channel.channelName} to a group") {
                ownGroups.forEach { group ->
                    val member = sheet.channel.channelKey in group.channelKeys
                    val full = !member && group.channelKeys.size >= MAX_GROUP_CHANNELS
                    CheckRow(
                        label = group.name,
                        detail = if (full) "Full" else formatCount(group.shown),
                        checked = member,
                        enabled = !full,
                    ) {
                        scope.launch {
                            repository.setInOwnGroup(group.id, sheet.channel.channelKey, !member)
                            onGroupsChanged()
                        }
                    }
                }
                LiveSheetRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "New group") {
                    onSheet(LiveSheet.NewGroup(sheet.channel))
                }
            }
        }

        is LiveSheet.NewGroup -> NameSheet(
            title = "New group",
            current = "",
            maxLength = MAX_GROUP_NAME,
            onSave = { name ->
                scope.launch {
                    val id = repository.createOwnGroup(name) ?: return@launch
                    repository.setInOwnGroup(id, sheet.channel.channelKey, true)
                    onGroupsChanged()
                    onSheet(LiveSheet.AddToGroup(sheet.channel))
                }
            },
            onDismiss = { onSheet(LiveSheet.AddToGroup(sheet.channel)) },
        )

        LiveSheet.Jump -> JumpSheet(
            span = span,
            nowMs = nowMs,
            onPick = {
                close()
                onJumpTo(it)
            },
            onDismiss = close,
        )
    }
}

/** The tablet's details panel beside the guide. */
@Composable
internal fun TouchProgrammePanel(
    repository: SlateRepositoryContract,
    target: LiveTarget,
    card: LiveCardModel?,
    nowMs: Long,
    actions: LiveActions,
    onReplay: (LiveTarget) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(320.dp)
            .fillMaxHeight()
            .background(SlateTheme.colors.rail)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SlateSpace.s24, vertical = SlateSpace.s12),
    ) {
        TouchIconButton(Icons.Rounded.Close, "Close details", onClose, Modifier.align(Alignment.End))
        ProgrammeDetails(
            repository = repository,
            target = target,
            card = card,
            nowMs = nowMs,
            actions = actions,
            onReplay = onReplay,
            onDone = {},
        )
    }
}

@Composable
private fun ProgrammeDetails(
    repository: SlateRepositoryContract,
    target: LiveTarget,
    card: LiveCardModel?,
    nowMs: Long,
    actions: LiveActions,
    onReplay: (LiveTarget) -> Unit,
    /** Closes the sheet these are in; does nothing in the panel. */
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    // A row of the channel lists carries no times: read what is on now
    var programme by remember(target) { mutableStateOf(target.programme) }
    LaunchedEffect(target) {
        val id = target.epgChannelId
        if (target.programme == null && id.isNotBlank()) {
            programme = programmeAt(repository.getGuideProgrammes(listOf(id), nowMs, nowMs + 1)[id], nowMs)
        }
    }
    val shown = programme
    val timed = target.copy(programme = shown)
    val airing = shown == null || shown.airsAt(nowMs)
    val replay = replayable(timed, nowMs)
    val movie = card?.matchedVodItemKey?.takeIf { airing && it.isNotBlank() }

    fun watch() {
        onDone()
        actions.playLive(target.channelKey)
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SlateSpace.s6)) {
        val art = card?.backdropUrl?.takeIf { airing && it.isNotBlank() }
        if (art != null) {
            SizedImage(
                url = art,
                widthPx = 640,
                heightPx = 360,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(SlateShapes.md),
            )
        } else {
            TouchChannelLogo(target.logoUrl, target.name)
        }
        Text(
            shown?.title ?: card?.nowTitle?.takeIf { card.hasGuide } ?: target.name,
            style = TouchType.pageTitle,
            color = colors.inkPrimary,
            modifier = Modifier.padding(top = SlateSpace.s8).semantics { heading() },
        )
        val facts = listOfNotNull(
            shown?.let { whenLabel(it.startMs, it.endMs, nowMs) },
            target.name,
            when {
                shown == null -> "No guide information".takeIf { card?.hasGuide != true }
                replay -> "Replay available"
                shown.airsAt(nowMs) -> "On now"
                else -> null
            },
        ).joinToString(" · ")
        Text(facts, style = TouchType.body, color = colors.inkSecondary)
        val about = shown?.description?.takeIf { it.isNotBlank() } ?: card?.nowDescription?.takeIf { airing }
        if (!about.isNullOrBlank()) {
            Text(about, style = TouchType.body, color = colors.inkSecondary, modifier = Modifier.padding(top = SlateSpace.s6))
        }

        Column(Modifier.fillMaxWidth().padding(top = SlateSpace.s14), verticalArrangement = Arrangement.spacedBy(SlateSpace.s6)) {
            val wide = Modifier.fillMaxWidth()
            when {
                replay -> TouchPrimaryButton("Replay", { onDone(); onReplay(timed) }, wide, Icons.Outlined.Replay)
                airing -> TouchPrimaryButton("Watch ${target.name}", ::watch, wide, Icons.Rounded.PlayArrow)
                else -> TouchPrimaryButton("Watch ${target.name}", ::watch, wide, Icons.Outlined.LiveTv)
            }
            if (movie != null) {
                TouchSecondaryButton("Watch the movie now", { onDone(); actions.openTitle(movie) }, wide, Icons.Outlined.Movie)
            }
            if (replay) TouchSecondaryButton("Watch ${target.name}", ::watch, wide, Icons.Outlined.LiveTv)
        }
    }
}

@Composable
private fun LiveSheetRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .touchClickable(onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        Icon(icon, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(22.dp))
        Text(label, style = TouchType.button, color = colors.inkPrimary, modifier = Modifier.weight(1f))
    }
}

/** A row that is ticked or not. */
@Composable
internal fun CheckRow(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    detail: String = "",
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = SlateTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .touchClickable(role = androidx.compose.ui.semantics.Role.Checkbox, enabled = enabled, onClick = onClick)
            .semantics(mergeDescendants = true) { selected = checked }
            .heightIn(min = 56.dp)
            .padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        leading?.invoke()
        Text(
            label,
            style = TouchType.rowTitle,
            color = if (enabled) colors.inkPrimary else colors.inkMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (detail.isNotEmpty()) Text(detail, style = TouchType.meta, color = colors.inkSecondary)
        Box(Modifier.size(24.dp)) {
            if (checked) Icon(Icons.Rounded.Check, contentDescription = "On", tint = colors.inkPrimary)
        }
    }
}

@Composable
private fun <T> Choices(title: String, options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Column(Modifier.padding(horizontal = SlateSpace.s20)) {
        Text(
            title,
            style = TouchType.meta,
            color = SlateTheme.colors.inkSecondary,
            modifier = Modifier.padding(top = SlateSpace.s8),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            options.forEach { option ->
                TouchChip(label(option), selected = option == selected, onClick = { onPick(option) })
            }
        }
    }
}

/** Goes to a day and time in the guide. */
@Composable
private fun JumpSheet(span: GuideSpan, nowMs: Long, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = localDate(nowMs, zone)
    val days = remember(span) { spanDays(span, zone) }
    var day by remember { mutableStateOf(today) }
    TouchSheet(onDismiss = onDismiss, title = "Go to") {
        Choices("Day", days, day, { dayName(it, today) }) { day = it }
        FlowRow(
            Modifier.padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s8),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
        ) {
            if (day == today) TouchChip("Now", selected = true, onClick = { onPick(nowMs) })
            timesOfDay(span, day, zone).forEach { time ->
                TouchChip(fullClock(time), selected = false, onClick = { onPick(time) })
            }
        }
    }
}

/** One name: a group's. */
@Composable
internal fun NameSheet(
    title: String,
    current: String,
    maxLength: Int,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(current) }
    fun save() {
        // Nothing typed keeps the old name
        val typed = name.trim()
        if (typed.isNotEmpty() && typed != current) onSave(typed) else onDismiss()
    }
    TouchSheet(onDismiss = onDismiss, title = title) {
        TouchTextField(
            value = name,
            onValueChange = { name = it.take(maxLength) },
            placeholder = "Name",
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Done,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
            modifier = Modifier.padding(horizontal = SlateSpace.s20),
        )
        TouchPrimaryButton("Save", ::save, Modifier.fillMaxWidth().padding(horizontal = SlateSpace.s20, vertical = SlateSpace.s12))
    }
}
