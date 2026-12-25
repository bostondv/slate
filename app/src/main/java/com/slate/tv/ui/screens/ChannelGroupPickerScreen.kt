package com.slate.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.ChannelPickerModel
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.MAX_GROUP_CHANNELS
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.ChannelLogoBadge
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The entry above the playlist's groups that lists what the group holds. */
private const val MEMBERS = ""

private class Loaded(val picker: ChannelPickerModel, val members: List<String>) {
    val byCategory = picker.channels.groupBy({ it.categoryKey }, { it.channel })
    val byKey = picker.channels.associate { it.channel.channelKey to it.channel }
}

/** Picks an own group's channels: the playlist's groups on the left, their channels with checks on the right. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ChannelGroupPickerScreen(
    groupId: Long,
    repository: SlateRepositoryContract,
    onDone: () -> Unit,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf<Loaded?>(null) }
    var name by remember { mutableStateOf("") }
    var members by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedKey by remember { mutableStateOf(MEMBERS) }
    var pendingKey by remember { mutableStateOf(MEMBERS) }
    val selectedRequester = remember { FocusRequester() }
    val doneRequester = remember { FocusRequester() }
    BackHandler(onBack = onDone)
    RequestFocusOnce(doneRequester, Unit)

    LaunchedEffect(groupId) {
        val group = repository.getOwnGroups().firstOrNull { it.id == groupId } ?: return@LaunchedEffect onDone()
        val picker = repository.getChannelPicker()
        name = group.name
        members = group.channelKeys
        selectedKey = if (group.shown > 0) MEMBERS else picker.categories.firstOrNull()?.key ?: MEMBERS
        pendingKey = selectedKey
        loaded = Loaded(picker, group.channelKeys.toList())
    }
    // The channel list follows the focused group once it settles
    LaunchedEffect(pendingKey) {
        delay(150)
        selectedKey = pendingKey
    }

    Column(Modifier.fillMaxSize().background(colors.canvas).trapFocus()) {
        val edge = SlateSize.railCollapsed + SlateSize.edgeStart
        Text(
            text = "Channels in $name",
            style = SlateTheme.typography.screenTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = edge, top = SlateSize.edgeTop, end = SlateSize.edgeEnd),
        )
        val count = members.size
        Text(
            text = when {
                count >= MAX_GROUP_CHANNELS -> "${formatCount(count)} channels, which is as many as a group holds"
                count == 1 -> "1 channel"
                else -> "${formatCount(count)} channels"
            },
            style = SlateTheme.typography.metaTabular,
            color = colors.inkMuted,
            modifier = Modifier.padding(start = edge, top = SlateSpace.s4),
        )
        SlateActionRow(Modifier.padding(start = edge, top = SlateSpace.s8, bottom = SlateSpace.s12)) {
            SlateActionButton(onClick = onDone, modifier = Modifier.focusRequester(doneRequester)) { ink ->
                ActionLabel("Done", ink)
            }
        }
        val current = loaded
        if (current == null) {
            SlateLoadingState(message = "Loading channels…", modifier = Modifier.padding(start = SlateSize.railCollapsed))
            return@Column
        }
        Row(Modifier.weight(1f).padding(bottom = SlateSize.edgeBottom)) {
            LazyColumn(
                modifier = Modifier
                    .width(edge + 232.dp)
                    .padding(start = edge - SlateSpace.s14)
                    .focusProperties { enter = { selectedRequester.enterIfAttached() } }
                    .focusGroup(),
            ) {
                item(key = MEMBERS) {
                    SlateRow(
                        label = "In this group",
                        current = selectedKey == MEMBERS,
                        onFocused = { pendingKey = MEMBERS },
                        onClick = { pendingKey = MEMBERS },
                        modifier = if (selectedKey == MEMBERS) Modifier.focusRequester(selectedRequester) else Modifier,
                    )
                }
                items(current.picker.categories, key = { it.key }) { category ->
                    SlateRow(
                        label = category.name,
                        current = category.key == selectedKey,
                        onFocused = { pendingKey = category.key },
                        onClick = { pendingKey = category.key },
                        modifier = if (category.key == selectedKey) {
                            Modifier.focusRequester(selectedRequester)
                        } else {
                            Modifier
                        },
                    )
                }
            }
            Spacer(Modifier.width(SlateSpace.s32))
            // Read when the list opens, so unchecking a member doesn't pull the row out from under focus
            val channels: List<GuideChannelModel> = remember(current, selectedKey) {
                if (selectedKey == MEMBERS) {
                    (current.members + (members - current.members.toSet())).filter { it in members }
                        .mapNotNull { current.byKey[it] }
                } else {
                    current.byCategory[selectedKey].orEmpty()
                }
            }
            val channelState = remember(selectedKey) { LazyListState() }
            Box(Modifier.weight(1f).padding(end = SlateSize.edgeEnd).focusGroup()) {
                if (channels.isEmpty()) {
                    Text(
                        text = "Nothing here yet. Pick a group on the left.",
                        style = SlateTheme.typography.bodySynopsis,
                        color = colors.inkSecondary,
                        modifier = Modifier.align(Alignment.TopStart).padding(SlateSpace.s14),
                    )
                }
                LazyColumn(state = channelState) {
                    items(channels, key = { it.channelKey }) { channel ->
                        var logoFailed by remember(channel.logoUrl) { mutableStateOf(false) }
                        val checked = channel.channelKey in members
                        SlateRow(
                            label = channel.name,
                            detail = channel.channelNum.takeIf { it > 0 }?.toString().orEmpty(),
                            checked = checked,
                            leading = {
                                ChannelLogoBadge(
                                    channelName = channel.name,
                                    channelNum = channel.channelNum,
                                    logoUrl = channel.logoUrl,
                                    logoFailed = logoFailed,
                                    onLogoError = { logoFailed = true },
                                )
                            },
                            onClick = {
                                scope.launch {
                                    if (repository.setInOwnGroup(groupId, channel.channelKey, !checked)) {
                                        members = if (checked) members - channel.channelKey else members + channel.channelKey
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
