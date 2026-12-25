package com.slate.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.slate.tv.domain.ChannelGroupModel
import com.slate.tv.domain.MAX_GROUP_NAME
import com.slate.tv.domain.OwnGroupModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.GroupHeading
import com.slate.tv.ui.components.SlateChoice
import com.slate.tv.ui.components.SlateChoiceList
import com.slate.tv.ui.components.SlateConfirmPanel
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

private const val NEW_ROW = "new"

private sealed interface GroupTask {
    data object New : GroupTask
    data class Rename(val group: OwnGroupModel) : GroupTask
    data class Pick(val groupId: Long) : GroupTask
    data class Delete(val group: OwnGroupModel) : GroupTask
}

/** Where Settings → Live TV → Channel groups is: the profile's own groups and what's open on them. */
internal class ChannelGroupsState {
    var own by mutableStateOf<List<OwnGroupModel>>(emptyList())
    var menuFor by mutableStateOf<Long?>(null)
    var task by mutableStateOf<Any?>(null)
    var focusKey = NEW_ROW
    val list = LazyListState()

    fun close() {
        menuFor = null
        task = null
        focusKey = NEW_ROW
    }
}

/** The list itself, or one own group's choices in its place. */
@Composable
internal fun ChannelGroupsPane(
    state: ChannelGroupsState,
    repository: SlateRepositoryContract,
    groups: List<ChannelGroupModel>,
    onHide: (List<ChannelGroupModel>, Boolean) -> Unit,
    onOwnChanged: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val menu = state.own.firstOrNull { it.id == state.menuFor }
    if (menu != null) {
        val index = state.own.indexOf(menu)
        fun move(up: Boolean) {
            scope.launch {
                repository.moveOwnGroup(menu.id, up)
                onOwnChanged()
                state.menuFor = null
            }
        }
        BackHandler { state.menuFor = null }
        SlateChoiceList(
            title = menu.name,
            choices = buildList {
                add(SlateChoice("channels", "Add or remove channels"))
                add(SlateChoice("rename", "Rename"))
                if (index > 0) add(SlateChoice("up", "Move up"))
                if (index < state.own.lastIndex) add(SlateChoice("down", "Move down"))
                add(SlateChoice("delete", "Delete"))
            },
            selectedKey = null,
            onChoose = { action ->
                when (action) {
                    "channels" -> state.task = GroupTask.Pick(menu.id)
                    "rename" -> state.task = GroupTask.Rename(menu)
                    "up" -> move(true)
                    "down" -> move(false)
                    else -> state.task = GroupTask.Delete(menu)
                }
            },
            modifier = modifier,
        )
        return
    }

    val focusRequester = remember { FocusRequester() }
    val keys = listOf(NEW_ROW) + state.own.map { "own:${it.id}" }
    val target = state.focusKey.takeIf { it in keys || groups.any { group -> group.label == it } } ?: NEW_ROW
    LaunchedEffect(state.task == null) {
        if (state.task != null) return@LaunchedEffect
        repeat(6) {
            withFrameNanos { }
            if (runCatching { focusRequester.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    fun rowModifier(key: String) = if (key == target) Modifier.focusRequester(focusRequester) else Modifier

    Column(modifier) {
        Text(
            text = "Channel groups",
            style = SlateTheme.typography.rowHeading,
            color = SlateTheme.colors.inkPrimary,
            modifier = Modifier.padding(start = SlateSpace.s14, bottom = SlateSpace.s8),
        )
        LazyColumn(state = state.list) {
            item(key = NEW_ROW) {
                SlateRow(
                    label = "New group",
                    onClick = { state.task = GroupTask.New },
                    onFocused = { state.focusKey = NEW_ROW },
                    modifier = rowModifier(NEW_ROW),
                )
            }
            items(state.own, key = { "own:${it.id}" }) { group ->
                val key = "own:${group.id}"
                SlateRow(
                    label = group.name,
                    detail = formatCount(group.shown),
                    onClick = { state.menuFor = group.id },
                    onFocused = { state.focusKey = key },
                    modifier = rowModifier(key),
                )
            }
            if (groups.isNotEmpty()) {
                item(key = "playlist") {
                    GroupHeading(
                        title = "From your playlists",
                        modifier = Modifier.padding(start = SlateSpace.s14, top = SlateSpace.s16, bottom = SlateSpace.s8),
                    )
                }
                item(key = "all") {
                    val allShown = groups.none { it.hidden }
                    SlateRow(
                        label = if (allShown) "Hide every group" else "Show every group",
                        onClick = { onHide(groups, allShown) },
                    )
                }
                items(groups, key = { "playlist:${it.label}" }) { group ->
                    SlateRow(
                        label = group.label,
                        detail = formatCount(group.channels),
                        checked = !group.hidden,
                        onClick = { onHide(listOf(group), !group.hidden) },
                        onFocused = { state.focusKey = group.label },
                        modifier = rowModifier(group.label),
                    )
                }
            }
        }
    }
}

/** Naming, picking and deleting cover the whole screen, so Settings draws them outside the pane. */
@Composable
internal fun ChannelGroupOverlays(
    state: ChannelGroupsState,
    repository: SlateRepositoryContract,
    onOwnChanged: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    fun changed(write: suspend () -> Unit) {
        scope.launch {
            write()
            onOwnChanged()
        }
    }
    when (val task = state.task as? GroupTask) {
        null -> Unit
        GroupTask.New -> RenameScreen(
            title = "New group",
            current = "",
            maxLength = MAX_GROUP_NAME,
            onSave = { name ->
                scope.launch {
                    val id = repository.createOwnGroup(name) ?: return@launch
                    onOwnChanged()
                    state.focusKey = "own:$id"
                    // An empty group is only useful once it has channels
                    state.task = GroupTask.Pick(id)
                }
            },
            onClose = { if (state.task == GroupTask.New) state.task = null },
        )
        is GroupTask.Rename -> RenameScreen(
            title = "Rename group",
            current = task.group.name,
            maxLength = MAX_GROUP_NAME,
            onSave = { name -> changed { repository.renameOwnGroup(task.group.id, name) } },
            onClose = { state.task = null },
        )
        is GroupTask.Pick -> ChannelGroupPickerScreen(task.groupId, repository) {
            changed {}
            state.menuFor = null
            state.task = null
        }
        is GroupTask.Delete -> SlateConfirmPanel(
            title = "Delete ${task.group.name}?",
            message = "Only the group goes. Its channels stay in your playlist.",
            confirmLabel = "Delete",
            cancelLabel = "Keep",
            onConfirm = {
                state.focusKey = NEW_ROW
                state.menuFor = null
                state.task = null
                changed { repository.deleteOwnGroup(task.group.id) }
            },
            onDismiss = { state.task = null },
        )
    }
}
