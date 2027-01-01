package com.slate.tv.ui.components

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch

/** The cells of one grid that are on screen, so a row's right edge can hand focus to the next row. */
class GridRowWrap(val state: LazyGridState, val columns: Int) {
    val cells = HashMap<Int, FocusRequester>()
}

@Composable
fun rememberGridRowWrap(state: LazyGridState, columns: Int): GridRowWrap =
    remember(state, columns) { GridRowWrap(state, columns) }

/**
 * Right at the end of a row goes to the start of the next one. Right on the grid's last item stays there.
 * Left is left alone, so the first item in any row leaves the grid.
 */
@Composable
fun Modifier.wrapRows(wrap: GridRowWrap, index: Int, count: Int): Modifier {
    val requester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    DisposableEffect(wrap, index) {
        wrap.cells[index] = requester
        onDispose { wrap.cells.remove(index, requester) }
    }
    return focusRequester(requester).onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val column = index % wrap.columns
        val target = when {
            event.key == Key.DirectionRight && index == count - 1 -> return@onPreviewKeyEvent true
            event.key == Key.DirectionRight && column == wrap.columns - 1 -> index + 1
            else -> return@onPreviewKeyEvent false
        }
        if (wrap.state.layoutInfo.visibleItemsInfo.any { it.index == target }) {
            wrap.cells[target]?.requestFocus()
        } else {
            // The next row isn't on screen yet: bring it into view before focusing it
            scope.launch {
                wrap.state.scrollToItem(target)
                withFrameNanos { }
                wrap.cells[target]?.requestFocus()
            }
        }
        true
    }
}
