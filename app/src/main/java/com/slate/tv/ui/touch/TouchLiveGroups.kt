package com.slate.tv.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.ChannelGroupModel
import com.slate.tv.domain.ChannelPickerModel
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.KidsLiveEditorModel
import com.slate.tv.domain.LiveCuration
import com.slate.tv.domain.MAX_GROUP_CHANNELS
import com.slate.tv.domain.MAX_GROUP_NAME
import com.slate.tv.domain.OwnGroupModel
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

private sealed interface GroupTask {
    data object New : GroupTask
    data class Menu(val group: OwnGroupModel) : GroupTask
    data class Rename(val group: OwnGroupModel) : GroupTask
    data class Delete(val group: OwnGroupModel) : GroupTask
}

/** The profile's own channel groups, and which of the playlist's groups are shown. */
@Composable
internal fun TouchChannelGroups(
    repository: SlateRepositoryContract,
    onBack: () -> Unit,
    onChanged: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var own by remember { mutableStateOf<List<OwnGroupModel>?>(null) }
    var groups by remember { mutableStateOf<List<ChannelGroupModel>>(emptyList()) }
    var reads by remember { mutableIntStateOf(0) }
    var task by remember { mutableStateOf<GroupTask?>(null) }
    var picking by rememberSaveable { mutableStateOf<Long?>(null) }

    LaunchedEffect(reads) {
        own = repository.getOwnGroups()
        groups = repository.getChannelGroups()
    }
    fun change(write: suspend () -> Unit) {
        scope.launch {
            write()
            reads++
            onChanged()
        }
    }

    picking?.let { groupId ->
        val done = {
            picking = null
            reads++
            onChanged()
        }
        BackHandler(onBack = done)
        TouchGroupMembers(groupId, repository, done, modifier)
        return
    }

    Column(modifier.fillMaxSize()) {
        TouchPageHeader("Channel groups", onBack = onBack)
        val mine = own
        if (mine == null) {
            TouchLoading()
            return@Column
        }
        LazyColumn(Modifier.weight(1f)) {
            item(key = "new") { TouchListRow(title = "New group", onClick = { task = GroupTask.New }) }
            items(mine, key = { "own:${it.id}" }) { group ->
                TouchListRow(
                    title = group.name,
                    subtitle = "${formatCount(group.shown)} ${if (group.shown == 1) "channel" else "channels"}",
                    onClick = { task = GroupTask.Menu(group) },
                    onHold = { task = GroupTask.Menu(group) },
                )
            }
            if (groups.isNotEmpty()) {
                item(key = "heading") { TouchSectionHeading("From your playlists") }
                item(key = "all") {
                    val allShown = groups.none { it.hidden }
                    TouchListRow(
                        title = if (allShown) "Hide every group" else "Show every group",
                        onClick = { change { repository.setChannelGroupsHidden(groups, allShown) } },
                    )
                }
                items(groups, key = { "playlist:${it.label}" }) { group ->
                    CheckRow(
                        label = group.label,
                        detail = formatCount(group.channels),
                        checked = !group.hidden,
                        onClick = { change { repository.setChannelGroupsHidden(listOf(group), !group.hidden) } },
                    )
                }
            }
        }
    }

    when (val open = task) {
        null -> Unit
        GroupTask.New -> NameSheet("New group", "", MAX_GROUP_NAME, onSave = { name ->
            task = null
            scope.launch {
                val id = repository.createOwnGroup(name) ?: return@launch
                onChanged()
                reads++
                // An empty group is only useful once it has channels
                picking = id
            }
        }, onDismiss = { task = null })
        is GroupTask.Menu -> {
            val index = own.orEmpty().indexOfFirst { it.id == open.group.id }
            fun move(up: Boolean) {
                task = null
                change { repository.moveOwnGroup(open.group.id, up) }
            }
            TouchSheet(onDismiss = { task = null }, title = open.group.name) {
                TouchListRow(title = "Add or remove channels", onClick = {
                    task = null
                    picking = open.group.id
                })
                TouchListRow(title = "Rename", onClick = { task = GroupTask.Rename(open.group) })
                if (index > 0) TouchListRow(title = "Move up", onClick = { move(true) })
                if (index >= 0 && index < own.orEmpty().lastIndex) TouchListRow(title = "Move down", onClick = { move(false) })
                TouchListRow(title = "Delete", onClick = { task = GroupTask.Delete(open.group) })
            }
        }
        is GroupTask.Rename -> NameSheet("Rename group", open.group.name, MAX_GROUP_NAME, onSave = { name ->
            task = null
            change { repository.renameOwnGroup(open.group.id, name) }
        }, onDismiss = { task = null })
        is GroupTask.Delete -> TouchSheet(onDismiss = { task = null }, title = "Delete ${open.group.name}?") {
            Text(
                "Only the group goes. Its channels stay in your playlist.",
                style = TouchType.body,
                color = SlateTheme.colors.inkSecondary,
                modifier = Modifier.padding(horizontal = SlateSpace.s20),
            )
            val wide = Modifier.padding(horizontal = SlateSpace.s20)
            TouchPrimaryButton("Delete", {
                task = null
                change { repository.deleteOwnGroup(open.group.id) }
            }, wide.padding(top = SlateSpace.s14))
            TouchSecondaryButton("Keep", { task = null }, wide)
        }
    }
}

private const val MEMBERS = ""

private class PickerCategory(val key: String, val name: String, val checked: Boolean = false)

/**
 * Categories, then the chosen one's channels with ticks: one after the other on a narrow window, side by side
 * on a wide one. [selected] null shows just the categories.
 */
@Composable
private fun ColumnPicker(
    categories: List<PickerCategory>,
    selected: String?,
    onSelect: (String?) -> Unit,
    channelsOf: (String) -> List<GuideChannelModel>,
    checked: (GuideChannelModel) -> Boolean,
    onToggle: (GuideChannelModel) -> Unit,
    modifier: Modifier = Modifier,
    above: @Composable (key: String) -> Unit = {},
) {
    val colors = SlateTheme.colors
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val key = selected ?: categories.firstOrNull()?.key.takeIf { wide }
        val list = remember { LazyListState() }
        val categoryList: @Composable (Modifier) -> Unit = { listModifier ->
            LazyColumn(listModifier, state = list) {
                items(categories, key = { it.key }) { category ->
                    TouchListRow(
                        title = category.name,
                        subtitle = "Whole group allowed".takeIf { category.checked },
                        onClick = { onSelect(category.key) },
                        modifier = if (category.key == key) Modifier.background(colors.cardElevated) else Modifier,
                        trailing = {
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.inkMuted)
                        },
                    )
                }
            }
        }
        val channelList: @Composable (String, Modifier) -> Unit = { open, listModifier ->
            val channels = channelsOf(open)
            val state = remember(open) { LazyListState() }
            Column(listModifier) {
                above(open)
                if (channels.isEmpty()) {
                    Text(
                        "Nothing here yet. Pick another group.",
                        style = TouchType.body,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(SlateSpace.s20),
                    )
                }
                LazyColumn(Modifier.weight(1f), state = state) {
                    items(channels, key = { it.channelKey }) { channel ->
                        CheckRow(
                            label = channel.name,
                            detail = channel.channelNum.takeIf { it > 0 }?.toString().orEmpty(),
                            checked = checked(channel),
                            leading = { TouchChannelLogo(channel.logoUrl, channel.name, size = 40.dp) },
                            onClick = { onToggle(channel) },
                        )
                    }
                }
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                categoryList(Modifier.width(280.dp))
                if (key != null) channelList(key, Modifier.weight(1f))
            }
        } else if (key == null) {
            categoryList(Modifier.fillMaxSize())
        } else {
            BackHandler { onSelect(null) }
            Column(Modifier.fillMaxSize()) {
                val name = categories.firstOrNull { it.key == key }?.name.orEmpty()
                TouchListRow(title = "All groups", subtitle = name, onClick = { onSelect(null) })
                channelList(key, Modifier.weight(1f))
            }
        }
    }
}

/** Picks the channels of an own group. */
@Composable
private fun TouchGroupMembers(
    groupId: Long,
    repository: SlateRepositoryContract,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf<ChannelPickerModel?>(null) }
    var name by remember { mutableStateOf("") }
    var members by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Read when the group opens, so unticking a member doesn't pull its row away
    var listed by remember { mutableStateOf<List<String>>(emptyList()) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(groupId) {
        val group = repository.getOwnGroups().firstOrNull { it.id == groupId } ?: return@LaunchedEffect onDone()
        name = group.name
        members = group.channelKeys
        listed = group.channelKeys.toList()
        picker = repository.getChannelPicker()
    }

    Column(modifier.fillMaxSize()) {
        val count = members.size
        TouchPageHeader(
            title = name,
            onBack = onDone,
            count = when {
                count >= MAX_GROUP_CHANNELS -> "${formatCount(count)}, which is as many as a group holds"
                count == 1 -> "1 channel"
                else -> "${formatCount(count)} channels"
            },
        )
        val loaded = picker
        if (loaded == null) {
            TouchLoading()
            return@Column
        }
        val byCategory = remember(loaded) { loaded.channels.groupBy({ it.categoryKey }, { it.channel }) }
        val byKey = remember(loaded) { loaded.channels.associate { it.channel.channelKey to it.channel } }
        val categories = remember(loaded) {
            listOf(PickerCategory(MEMBERS, "In this group")) + loaded.categories.map { PickerCategory(it.key, it.name) }
        }
        ColumnPicker(
            categories = categories,
            selected = selected,
            onSelect = { selected = it },
            channelsOf = { key ->
                if (key == MEMBERS) {
                    (listed + (members - listed.toSet())).mapNotNull { byKey[it] }
                } else {
                    byCategory[key].orEmpty()
                }
            },
            checked = { it.channelKey in members },
            onToggle = { channel ->
                val add = channel.channelKey !in members
                scope.launch {
                    if (repository.setInOwnGroup(groupId, channel.channelKey, add)) {
                        members = if (add) members + channel.channelKey else members - channel.channelKey
                    }
                }
            },
            modifier = Modifier.weight(1f),
        )
    }
}

/** A parent's picker for a Kids profile's Live TV. Reached only through the PIN gate. */
@Composable
internal fun TouchKidsLiveEditor(
    profile: ProfileModel,
    repository: SlateRepositoryContract,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var model by remember(profile.id) { mutableStateOf<KidsLiveEditorModel?>(null) }
    var selected by rememberSaveable(profile.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(profile.id) { model = repository.getKidsLiveEditor(profile.id) }
    fun change(update: suspend () -> Unit) {
        scope.launch {
            update()
            model = repository.getKidsLiveEditor(profile.id)
        }
    }

    Column(modifier.fillMaxSize()) {
        val current = model
        val allowed = remember(current) {
            current?.channels?.count {
                it.channel.channelKey in current.allowlist.channelKeys || it.categoryKey in current.allowlist.categoryKeys
            } ?: 0
        }
        TouchPageHeader(
            title = "Live TV for ${profile.name}",
            onBack = onDone,
            count = "${formatCount(allowed)} allowed",
        )
        if (current == null) {
            TouchLoading()
            return@Column
        }
        if (current.categories.isEmpty()) {
            TouchEmptyState(
                title = "No channels to add",
                body = "Update a playlist that has live channels first. Adult groups are never listed.",
            )
            return@Column
        }
        val allowlist = current.allowlist
        ColumnPicker(
            categories = current.categories.map {
                PickerCategory(it.key, LiveCuration.cleanCategoryName(it.name), it.key in allowlist.categoryKeys)
            },
            selected = selected,
            onSelect = { selected = it },
            channelsOf = { key -> current.channels.filter { it.categoryKey == key }.map { it.channel } },
            checked = { channel ->
                channel.channelKey in allowlist.channelKeys ||
                    current.channels.any { it.channel.channelKey == channel.channelKey && it.categoryKey in allowlist.categoryKeys }
            },
            onToggle = { channel ->
                val inAllowedGroup =
                    current.channels.any { it.channel.channelKey == channel.channelKey && it.categoryKey in allowlist.categoryKeys }
                // A whole group is removed with the row above, not channel by channel
                if (!inAllowedGroup) {
                    change {
                        repository.setKidsChannelApproved(profile.id, channel.channelKey, channel.channelKey !in allowlist.channelKeys)
                    }
                }
            },
            modifier = Modifier.weight(1f),
            above = { key ->
                val category = current.categories.firstOrNull { it.key == key }
                if (category != null) {
                    val whole = key in allowlist.categoryKeys
                    CheckRow(
                        label = "Every channel in this group",
                        checked = whole,
                        onClick = {
                            change { repository.setKidsCategoryApproved(profile.id, category.playlistId, category.categoryId, !whole) }
                        },
                    )
                    if (whole) {
                        Text(
                            "New channels in this group are allowed too.",
                            style = TouchType.meta,
                            color = SlateTheme.colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = SlateSpace.s20),
                        )
                    }
                }
            },
        )
    }
}
