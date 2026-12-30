package com.slate.tv.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import com.slate.tv.domain.ChannelGroupModel
import com.slate.tv.domain.ChannelPickerModel
import com.slate.tv.domain.MAX_GROUP_CHANNELS
import com.slate.tv.domain.MAX_GROUP_NAME
import com.slate.tv.domain.OwnGroupModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.MenuAction
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.screens.ChannelChangeDelays
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

private const val NONE = 0L
private const val NEW = -1L

/** Channel change delay, and the groups of channels: the profile's own, and which of the playlist's show. */
@Composable
internal fun LiveSection(env: TouchEnv) {
    val repository = env.repository
    val scope = rememberCoroutineScope()
    val settings by env.viewModel.playbackSettings.collectAsState()
    val profile by env.viewModel.activeProfile.collectAsState()
    var groups by remember(profile?.id) { mutableStateOf<List<ChannelGroupModel>>(emptyList()) }
    var own by remember(profile?.id) { mutableStateOf<List<OwnGroupModel>>(emptyList()) }
    var menuFor by rememberSaveable { mutableStateOf(NONE) }
    var renaming by rememberSaveable { mutableStateOf(NONE) }
    var picking by rememberSaveable { mutableStateOf(NONE) }
    var deleting by rememberSaveable { mutableStateOf(NONE) }

    suspend fun reload() {
        own = repository.getOwnGroups()
        groups = repository.getChannelGroups()
    }
    LaunchedEffect(profile?.id) { reload() }
    fun change(work: suspend () -> Unit) {
        scope.launch {
            work()
            reload()
            env.viewModel.forgetChannelOrder()
        }
    }

    SettingsChoice(
        "Channel change delay", ChannelChangeDelays.map { it to "${it / 1000f} seconds" }, settings.zapDebounceMs,
        { delay -> scope.launch { repository.updatePlaybackSettings(settings.copy(zapDebounceMs = delay)) } },
        "How long to wait while you flip before opening the channel.",
    )
    // Kids have no groups of their own and can't hide any
    if (profile?.isKids == true) return
    SettingsHeading("Your groups")
    SettingsRow("New group", { renaming = NEW })
    own.forEach { group -> SettingsRow(group.name, { menuFor = group.id }, value = formatCount(group.shown)) }
    if (groups.isNotEmpty()) {
        SettingsHeading("From your playlists")
        val allShown = groups.none { it.hidden }
        SettingsRow(
            if (allShown) "Hide every group" else "Show every group",
            { change { repository.setChannelGroupsHidden(groups, allShown) } },
        )
        groups.forEach { group ->
            SettingsSwitch(
                group.label,
                !group.hidden,
                { shown -> change { repository.setChannelGroupsHidden(listOf(group), !shown) } },
                "${formatCount(group.channels)} channels",
            )
        }
    }

    val index = own.indexOfFirst { it.id == menuFor }
    if (index >= 0) {
        val group = own[index]
        fun close(work: () -> Unit) {
            menuFor = NONE
            work()
        }
        TouchMenuSheet(
            title = group.name,
            actions = buildList {
                add(MenuAction("Add or remove channels") { close { picking = group.id } })
                add(MenuAction("Rename") { close { renaming = group.id } })
                if (index > 0) add(MenuAction("Move up") { close { change { repository.moveOwnGroup(group.id, true) } } })
                if (index < own.lastIndex) add(MenuAction("Move down") { close { change { repository.moveOwnGroup(group.id, false) } } })
                add(MenuAction("Delete") { close { deleting = group.id } })
            },
            onDismiss = { menuFor = NONE },
        )
    }
    if (renaming != NONE) {
        val target = renaming
        TouchNameSheet(
            title = if (target == NEW) "New group" else "Rename group",
            current = own.firstOrNull { it.id == target }?.name.orEmpty(),
            maxLength = MAX_GROUP_NAME,
            onSave = { name ->
                renaming = NONE
                if (target == NEW) {
                    // An empty group is only useful once it has channels
                    change { repository.createOwnGroup(name)?.let { picking = it } }
                } else {
                    change { repository.renameOwnGroup(target, name) }
                }
            },
            onDismiss = { renaming = NONE },
        )
    }
    own.firstOrNull { it.id == deleting }?.let { group ->
        TouchConfirmSheet(
            title = "Delete ${group.name}?",
            message = "Only the group goes. Its channels stay in your playlist.",
            confirmLabel = "Delete",
            onConfirm = {
                deleting = NONE
                change { repository.deleteOwnGroup(group.id) }
            },
            onDismiss = { deleting = NONE },
        )
    }
    if (picking != NONE) {
        Dialog(
            onDismissRequest = {
                picking = NONE
                change {}
            },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            ChannelPicker(picking, repository) {
                picking = NONE
                change {}
            }
        }
    }
}

/** Picks an own group's channels: the playlist's groups along the top, their channels with ticks below. */
@Composable
private fun ChannelPicker(groupId: Long, repository: SlateRepositoryContract, onDone: () -> Unit) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf<ChannelPickerModel?>(null) }
    var name by remember { mutableStateOf("") }
    var members by remember { mutableStateOf<Set<String>>(emptySet()) }
    // "" lists what the group holds
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onDone)
    LaunchedEffect(groupId) {
        val group = repository.getOwnGroups().firstOrNull { it.id == groupId } ?: return@LaunchedEffect onDone()
        val loaded = repository.getChannelPicker()
        name = group.name
        members = group.channelKeys
        if (category == null) category = if (group.shown > 0) "" else loaded.categories.firstOrNull()?.key.orEmpty()
        picker = loaded
    }
    Column(Modifier.fillMaxSize().background(colors.canvas).safeDrawingPadding()) {
        TouchPageHeader("Channels", onBack = onDone)
        val count = members.size
        Text(
            when {
                count >= MAX_GROUP_CHANNELS -> "$name: ${formatCount(count)} channels, which is as many as a group holds"
                count == 1 -> "$name: 1 channel"
                else -> "$name: ${formatCount(count)} channels"
            },
            style = TouchType.meta,
            color = colors.inkSecondary,
            modifier = Modifier.padding(horizontal = touchEdge()),
        )
        val current = picker
        if (current == null) {
            TouchLoading()
            return@Column
        }
        LazyRow(Modifier.padding(horizontal = touchEdge(), vertical = SlateSpace.s4)) {
            item { TouchChip("In this group", category == "", { category = "" }, Modifier.padding(end = SlateSpace.s8)) }
            items(current.categories, key = { it.key }) {
                TouchChip(it.name, category == it.key, { category = it.key }, Modifier.padding(end = SlateSpace.s8))
            }
        }
        // Read when the list opens, so unticking a member doesn't pull its row away
        val channels = remember(current, category) {
            current.channels.filter { if (category == "") it.channel.channelKey in members else it.categoryKey == category }
                .map { it.channel }
                .distinctBy { it.channelKey }
        }
        if (channels.isEmpty()) {
            TouchEmptyState("Nothing here yet", "Pick a group above to add its channels.")
            return@Column
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(channels, key = { it.channelKey }) { channel ->
                val checked = channel.channelKey in members
                TouchListRow(
                    title = channel.name,
                    onClick = {
                        scope.launch {
                            if (repository.setInOwnGroup(groupId, channel.channelKey, !checked)) {
                                members = if (checked) members - channel.channelKey else members + channel.channelKey
                            }
                        }
                    },
                    modifier = Modifier.semantics { if (checked) selected = true },
                    leading = { TouchChannelLogo(channel.logoUrl, channel.name, size = 44.dp) },
                    trailing = {
                        if (checked) Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.inkPrimary)
                        Text(" ", style = TouchType.meta)
                    },
                )
            }
        }
    }
}
