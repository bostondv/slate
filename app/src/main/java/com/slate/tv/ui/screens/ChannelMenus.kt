package com.slate.tv.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.MAX_GROUP_CHANNELS
import com.slate.tv.domain.OwnGroupModel
import com.slate.tv.ui.components.RequestFocusOnce
import com.slate.tv.ui.components.SlateBottomPanel
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** What a held OK on a channel offers. */
internal data class ChannelMenuItem(val label: String, val locked: Boolean = false, val onChoose: () -> Unit)

@Composable
internal fun ChannelMenu(title: String, items: List<ChannelMenuItem>, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    RequestFocusOnce(first, title)
    SlateBottomPanel(onDismiss = onDismiss) {
        PanelTitle(title)
        Column(Modifier.offset(x = -SlateSpace.s14).width(360.dp)) {
            items.forEachIndexed { index, item ->
                SlateRow(
                    label = item.label,
                    locked = item.locked,
                    onClick = item.onChoose,
                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                )
            }
        }
    }
}

/** The profile's groups with a check on those that hold the channel. Stays open while they're toggled. */
@Composable
internal fun AddToGroupPanel(
    channelKey: String,
    channelName: String,
    groups: List<OwnGroupModel>,
    onToggle: (OwnGroupModel, member: Boolean) -> Unit,
    onNewGroup: () -> Unit,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    RequestFocusOnce(first, Unit)
    SlateBottomPanel(onDismiss = onDismiss) {
        PanelTitle("Add $channelName to a group")
        LazyColumn(Modifier.offset(x = -SlateSpace.s14).width(360.dp).heightIn(max = 264.dp)) {
            items(groups, key = { it.id }) { group ->
                val member = channelKey in group.channelKeys
                val full = !member && group.channelKeys.size >= MAX_GROUP_CHANNELS
                SlateRow(
                    label = group.name,
                    detail = if (full) "Full" else formatCount(group.shown),
                    checked = member,
                    onClick = { if (!full) onToggle(group, !member) },
                    modifier = if (group.id == groups.first().id) Modifier.focusRequester(first) else Modifier,
                )
            }
            item(key = "new") {
                SlateRow(
                    label = "New group",
                    onClick = onNewGroup,
                    modifier = if (groups.isEmpty()) Modifier.focusRequester(first) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun PanelTitle(text: String) {
    Text(
        text = text,
        style = SlateTheme.typography.rowHeading,
        color = SlateTheme.colors.inkPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(SlateSpace.s12))
}
