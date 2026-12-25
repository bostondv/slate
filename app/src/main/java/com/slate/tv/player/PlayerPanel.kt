package com.slate.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.components.CalmScroll
import com.slate.tv.ui.components.focusWhen
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** The widest set, with its gaps, fits between the player's side margins. */
private val PanelColumn.width: Dp
    get() = when (this) {
        PanelColumn.SUBTITLES -> 170.dp
        PanelColumn.SUBTITLE_VERSION -> 226.dp
        PanelColumn.SUBTITLE_SIZE -> 132.dp
        PanelColumn.SUBTITLE_STYLE -> 154.dp
        PanelColumn.SUBTITLE_TIMING -> 168.dp
        PanelColumn.AUDIO -> 420.dp
        PanelColumn.SOURCE -> 370.dp
        PanelColumn.SPEED, PanelColumn.PICTURE_SIZE -> 140.dp
        PanelColumn.SLEEP_TIMER -> 180.dp
    }

private val ROW_HEIGHT = 38.dp

/** Opaque bottom panel with the settings behind one player button; the picture above stays undimmed. */
@Composable
internal fun PlayerPanel(
    columns: List<PanelColumnUi>,
    state: RemoteState,
    onChoose: (PanelColumn, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val shown = columns.filter { it.column.opener == state.column.opener }
    val focusedIndex = shown.indexOfFirst { it.column == state.column }.coerceAtLeast(0)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(272.dp)
            .background(colors.canvas)
            .padding(start = 34.dp, end = 34.dp, top = SlateSpace.s20, bottom = SlateSpace.s14),
    ) {
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            shown.forEachIndexed { index, column ->
                key(column.column) {
                    PanelColumnList(
                        column = column,
                        focusedRow = state.row.coerceIn(0, column.rows.lastIndex).takeIf { index == focusedIndex },
                        onChoose = { onChoose(column.column, it) },
                    )
                }
            }
        }
        val note = shown.mapNotNull { it.note }.distinct().joinToString("  ·  ")
        if (note.isNotEmpty()) {
            Text(
                text = note,
                style = playerText(12, FontWeight.Normal),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = SlateSpace.s10, top = SlateSpace.s8),
            )
        }
    }
}

@Composable
private fun PanelColumnList(column: PanelColumnUi, focusedRow: Int?, onChoose: (Int) -> Unit) {
    val colors = SlateTheme.colors
    val anchor = focusedRow ?: column.info().selected
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (anchor - 2).coerceAtLeast(0))
    LaunchedEffect(focusedRow, column.rows.size) {
        // Focus brings the list along smoothly. Only a row too far off to exist yet needs a jump.
        val visible = listState.layoutInfo.visibleItemsInfo
        if (focusedRow != null && visible.isNotEmpty() && visible.none { it.index == focusedRow }) {
            listState.scrollToItem((focusedRow - 2).coerceAtLeast(0))
        }
    }
    Column(modifier = Modifier.width(column.column.width)) {
        Text(
            text = column.title,
            style = playerText(15, FontWeight.SemiBold),
            color = colors.inkPrimary,
            modifier = Modifier.padding(start = SlateSpace.s10, bottom = SlateSpace.s8),
        )
        CalmScroll(before = ROW_HEIGHT, after = ROW_HEIGHT) { LazyColumn(state = listState, userScrollEnabled = false) {
            itemsIndexed(column.rows) { index, row ->
                val focused = index == focusedRow
                val ink = if (focused) colors.ctaPrimaryInk else colors.inkPrimary
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ROW_HEIGHT)
                        .clip(SlateShapes.md)
                        .background(if (focused) colors.ctaPrimaryBg else Color.Transparent)
                        .focusWhen(focused)
                        .clickable { onChoose(index) }
                        .padding(horizontal = SlateSpace.s10),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                ) {
                    Box(modifier = Modifier.size(16.dp)) {
                        if (row.selected) {
                            Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = ink)
                        }
                    }
                    Text(
                        text = row.label,
                        style = playerText(14),
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (row.detail.isNotBlank()) {
                        Text(
                            text = row.detail,
                            style = playerText(12, FontWeight.Normal),
                            color = if (focused) colors.ctaPrimaryInk else colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 110.dp),
                        )
                    }
                }
            }
        } }
    }
}
