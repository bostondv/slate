package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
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
import com.slate.tv.domain.KidsLiveEditorModel
import com.slate.tv.domain.LiveCuration
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.ChannelLogoBadge
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** This screen covers the rail, so its left edge includes the rail's width. */
private val EditorEdge = SlateSize.railCollapsed + SlateSize.edgeStart

/**
 * Parent picker for a Kids profile's Live TV: channel groups on the left, their channels on the
 * right with a check on each allowed one. Reached only through the PIN gate.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun KidsLiveEditorScreen(
    profile: ProfileModel,
    repository: SlateRepositoryContract,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    var model by remember(profile.id) { mutableStateOf<KidsLiveEditorModel?>(null) }
    var selectedKey by remember(profile.id) { mutableStateOf<String?>(null) }
    var pendingKey by remember(profile.id) { mutableStateOf<String?>(null) }
    val selectedRequester = remember { FocusRequester() }

    LaunchedEffect(profile.id) {
        val loaded = repository.getKidsLiveEditor(profile.id)
        model = loaded
        selectedKey = loaded.categories.firstOrNull()?.key
        pendingKey = selectedKey
    }
    // The channel list follows the focused group once it settles
    LaunchedEffect(pendingKey) {
        delay(150)
        selectedKey = pendingKey
    }

    fun change(update: suspend () -> Unit) {
        scope.launch {
            update()
            model = repository.getKidsLiveEditor(profile.id)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .focusGroup(),
    ) {
        val current = model
        val categories = current?.categories.orEmpty()
        val allowlist = current?.allowlist
        val allowed = remember(current) {
            current?.channels?.count {
                it.channel.channelKey in current.allowlist.channelKeys || it.categoryKey in current.allowlist.categoryKeys
            } ?: 0
        }

        Text(
            text = "Live TV for ${profile.name}",
            style = SlateTheme.typography.screenTitle,
            color = colors.inkPrimary,
            modifier = Modifier.padding(start = EditorEdge, top = SlateSize.edgeTop),
        )
        Text(
            text = "${formatCount(allowed)} ${if (allowed == 1) "channel" else "channels"} allowed",
            style = SlateTheme.typography.metaTabular,
            color = colors.inkMuted,
            modifier = Modifier.padding(start = EditorEdge, top = SlateSpace.s4),
        )
        SlateActionRow(modifier = Modifier.padding(start = EditorEdge, top = SlateSpace.s8, bottom = SlateSpace.s12)) {
            SlateActionButton(onClick = onDone) { ink -> ActionLabel("Done", ink) }
        }

        if (current == null) {
            SlateLoadingState(message = "Loading channels…", modifier = Modifier.padding(start = SlateSize.railCollapsed))
            return@Column
        }
        val selected = categories.firstOrNull { it.key == selectedKey }
        if (selected == null || allowlist == null) {
            SlateEmptyState(
                title = "No channels to add",
                subtitle = "Update a playlist that has Live TV first. Adult groups are never listed.",
                modifier = Modifier.padding(start = SlateSize.railCollapsed),
            )
            return@Column
        }

        RequestFocusOnce(selectedRequester, profile.id)
        Row(modifier = Modifier.weight(1f).padding(bottom = SlateSize.edgeBottom)) {
            LazyColumn(
                modifier = Modifier
                    .width(EditorEdge + 232.dp)
                    .padding(start = EditorEdge - SlateSpace.s14)
                    .focusProperties { enter = { selectedRequester } }
                    .focusGroup(),
            ) {
                items(categories, key = { it.key }) { category ->
                    SlateRow(
                        label = LiveCuration.cleanCategoryName(category.name),
                        checked = category.key in allowlist.categoryKeys,
                        current = category.key == selected.key,
                        onFocused = { pendingKey = category.key },
                        onClick = { pendingKey = category.key },
                        modifier = if (category.key == selected.key) {
                            Modifier.focusRequester(selectedRequester)
                        } else {
                            Modifier
                        },
                    )
                }
            }
            Spacer(Modifier.width(SlateSpace.s32))
            val categoryAllowed = selected.key in allowlist.categoryKeys
            val channels = remember(current.channels, selected.key) {
                current.channels.filter { it.categoryKey == selected.key }.map { it.channel }
            }
            val channelState = remember(selected.key) { LazyListState() }
            Column(modifier = Modifier.weight(1f).padding(end = SlateSize.edgeEnd).focusGroup()) {
                SlateRow(
                    label = "Every channel in this group",
                    checked = categoryAllowed,
                    onClick = {
                        change {
                            repository.setKidsCategoryApproved(
                                profile.id,
                                selected.playlistId,
                                selected.categoryId,
                                !categoryAllowed,
                            )
                        }
                    },
                )
                LazyColumn(state = channelState, modifier = Modifier.weight(1f)) {
                    items(channels, key = { it.channelKey }) { channel ->
                        var logoFailed by remember(channel.logoUrl) { mutableStateOf(false) }
                        SlateRow(
                            label = channel.name,
                            detail = channel.channelNum.takeIf { it > 0 }?.toString().orEmpty(),
                            checked = categoryAllowed || channel.channelKey in allowlist.channelKeys,
                            leading = {
                                ChannelLogoBadge(
                                    channelName = channel.name,
                                    channelNum = channel.channelNum,
                                    logoUrl = channel.logoUrl,
                                    logoFailed = logoFailed,
                                    onLogoError = { logoFailed = true },
                                )
                            },
                            // A whole-group allow is removed with the row above, not channel by channel
                            onClick = {
                                if (!categoryAllowed) {
                                    change {
                                        repository.setKidsChannelApproved(
                                            profile.id,
                                            channel.channelKey,
                                            channel.channelKey !in allowlist.channelKeys,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = if (categoryAllowed) {
                            "New channels in this group are allowed too."
                        } else {
                            "Press OK on a channel to allow or remove it."
                        },
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = SlateSpace.s14),
                    )
                }
            }
        }
    }
}
