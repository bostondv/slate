package com.slate.tv.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.components.focusWhen
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

private val COLUMN_WIDTH = 262.dp

/** Opaque bottom panel with every playback setting in columns; the picture above stays undimmed. */
@Composable
internal fun PlayerPanel(
    columns: List<PanelColumnUi>,
    state: RemoteState,
    onChoose: (PanelColumn, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val focusedIndex = columns.indexOfFirst { it.column == state.column }.coerceAtLeast(0)
    val shift by animateDpAsState(
        targetValue = panelShiftDp(focusedIndex, columns.size).dp,
        animationSpec = if (SlateTheme.isReducedMotion) snap() else tween(180),
        label = "panelShift",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(272.dp)
            .background(colors.canvas)
            .clipToBounds(),
    ) {
        Row(
            modifier = Modifier
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .offset(x = shift)
                .padding(top = SlateSpace.s20),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            columns.forEachIndexed { index, column ->
                key(column.column) {
                    PanelColumnList(
                        column = column,
                        focusedRow = state.row.coerceIn(0, column.rows.lastIndex).takeIf { index == focusedIndex },
                        onChoose = { onChoose(column.column, it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelColumnList(column: PanelColumnUi, focusedRow: Int?, onChoose: (Int) -> Unit) {
    val colors = SlateTheme.colors
    val anchor = focusedRow ?: column.info().selected
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (anchor - 2).coerceAtLeast(0))
    LaunchedEffect(focusedRow, column.rows.size) {
        if (focusedRow != null) listState.scrollToItem((focusedRow - 2).coerceAtLeast(0))
    }
    Column(modifier = Modifier.width(COLUMN_WIDTH)) {
        Text(
            text = column.title,
            style = playerText(15, FontWeight.SemiBold),
            color = colors.inkPrimary,
            modifier = Modifier.padding(start = SlateSpace.s14, bottom = SlateSpace.s8),
        )
        column.note?.let {
            Text(
                text = it,
                style = playerText(12, FontWeight.Normal),
                color = colors.inkSecondary,
                maxLines = 1,
                modifier = Modifier.padding(start = SlateSpace.s14, bottom = SlateSpace.s8),
            )
        }
        LazyColumn(state = listState, userScrollEnabled = false) {
            itemsIndexed(column.rows) { index, row ->
                val focused = index == focusedRow
                val ink = if (focused) colors.ctaPrimaryInk else colors.inkPrimary
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(SlateShapes.md)
                        .background(if (focused) colors.ctaPrimaryBg else Color.Transparent)
                        .focusWhen(focused)
                        .clickable { onChoose(index) }
                        .padding(horizontal = SlateSpace.s14),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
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
        }
    }
}
