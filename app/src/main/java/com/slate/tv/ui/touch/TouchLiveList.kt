package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.ui.screens.inChannelPast
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

/** The phone guide: every channel with what is on at the chosen time, and the time strip to choose it. */
@Composable
internal fun TouchGuideList(
    channels: List<GuideChannelModel>,
    programmes: SnapshotStateMap<String, List<GuideProgrammeModel>>,
    span: GuideSpan,
    nowMs: Long,
    chosenMs: Long?,
    onChoose: (Long?) -> Unit,
    onJump: () -> Unit,
    listState: LazyListState,
    lead: (@Composable () -> Unit)?,
    onRow: (GuideChannelModel, GuideProgrammeModel?) -> Unit,
    onHold: ((LiveTarget) -> Unit)?,
) {
    val strip: @Composable () -> Unit = { TimeStrip(span, nowMs, chosenMs, onChoose, onJump) }
    Column(Modifier.fillMaxSize()) {
        if (lead == null) strip()
        LazyColumn(state = listState, modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = SlateSpace.s4)) {
            if (lead != null) {
                item(key = "lead", contentType = "lead") {
                    Column {
                        lead()
                        strip()
                    }
                }
            }
            items(channels, key = { it.channelKey }, contentType = { "channel" }) { channel ->
                val all = programmes[channel.epgChannelId]
                val at = chosenMs ?: nowMs
                val shown = programmeAt(all, at)?.takeIf { inChannelPast(it, channel.catchUpDays, nowMs) }
                GuideListRow(
                    channel = channel,
                    programme = shown,
                    next = programmeAfter(all, shown, at),
                    nowMs = nowMs,
                    loading = all == null,
                    onClick = { onRow(channel, shown) },
                    onHold = onHold?.let { hold -> { hold(channel.target(shown)) } },
                )
            }
        }
    }
}

@Composable
private fun TimeStrip(span: GuideSpan, nowMs: Long, chosenMs: Long?, onChoose: (Long?) -> Unit, onJump: () -> Unit) {
    val colors = SlateTheme.colors
    val times = remember(span, slotOf(nowMs)) { timeStrip(span, nowMs) }
    val index = times.indexOf(chosenMs?.let(::slotOf)).coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = index)
    LaunchedEffect(chosenMs, times) {
        if (state.layoutInfo.visibleItemsInfo.none { it.index == index }) state.scrollToItem(index)
    }
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairlineCard))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(
                state = state,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = SlateSpace.s4),
            ) {
                items(times, key = { it ?: -1L }) { time ->
                    val picked = time == chosenMs?.let(::slotOf)
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .selectable(selected = picked, role = Role.Tab, onClick = { onChoose(time) })
                            .padding(horizontal = SlateSpace.s12),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (time == null) "Now" else slotLabel(time),
                                style = TouchType.body.copy(fontWeight = TouchType.button.fontWeight),
                                color = if (picked) colors.inkPrimary else colors.inkSecondary,
                            )
                            Box(
                                Modifier
                                    .padding(top = SlateSpace.s4)
                                    .size(width = 28.dp, height = 2.dp)
                                    .background(if (picked) colors.inkPrimary else colors.inkPrimary.copy(alpha = 0f)),
                            )
                        }
                    }
                }
            }
            TouchIconButton(Icons.Outlined.CalendarMonth, "Go to day and time", onJump)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairlineCard))
    }
}

@Composable
private fun GuideListRow(
    channel: GuideChannelModel,
    programme: GuideProgrammeModel?,
    next: GuideProgrammeModel?,
    nowMs: Long,
    loading: Boolean,
    onClick: () -> Unit,
    onHold: (() -> Unit)?,
) {
    val colors = SlateTheme.colors
    val airing = programme?.airsAt(nowMs) == true
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .touchClickable(onHold = onHold, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 84.dp)
            .padding(horizontal = touchEdge(), vertical = SlateSpace.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        TouchChannelLogo(channel.logoUrl, channel.name)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
                Text(
                    programme?.title ?: channel.name,
                    style = TouchType.rowTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (channel.channelNum > 0) Text(channel.channelNum.toString(), style = TouchType.meta, color = colors.inkSecondary)
            }
            val under = when {
                programme == null -> if (loading) "" else "No guide information"
                airing -> "${channel.name} · until ${shortClock(programme.endMs)}"
                else -> "${channel.name} · ${whenLabel(programme.startMs, programme.endMs, nowMs)}"
            }
            Text(under, style = TouchType.meta, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (airing) TouchProgressStrip(airedFraction(programme!!, nowMs), Modifier.padding(top = SlateSpace.s5), live = true)
            if (next != null) {
                Text(
                    "${shortClock(next.startMs)}  ${next.title}",
                    style = TouchType.caption,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = SlateSpace.s5),
                )
            }
        }
    }
}

/**
 * Favorites, categories and All: what is on now per channel. While [moving], each row has a handle to drag it by,
 * and Move up and Move down for a screen reader.
 */
@Composable
internal fun TouchChannelList(
    channels: List<LiveCardModel>,
    state: LazyGridState,
    columns: Boolean,
    moving: Boolean,
    lead: (@Composable () -> Unit)?,
    onPlay: (LiveCardModel) -> Unit,
    onHold: ((LiveCardModel) -> Unit)?,
    onMove: (from: Int, to: Int) -> Unit,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val current by rememberUpdatedState(channels)
    val move by rememberUpdatedState(onMove)

    fun step(from: Int, to: Int) {
        // The list follows its first row's key, which may be the one that moves
        if (from == state.firstVisibleItemIndex || to == state.firstVisibleItemIndex) {
            state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }
        move(from, to)
    }

    fun drag(key: String, amount: Float) {
        dragY += amount
        val info = state.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        val height = row.size.height
        val index = current.indexOfFirst { it.channelKey == key }
        if (dragY > height / 2f && index < current.lastIndex) {
            step(index, index + 1)
            dragY -= height
        } else if (dragY < -height / 2f && index > 0) {
            step(index, index - 1)
            dragY += height
        }
        val top = row.offset.y + dragY
        val past = when {
            top < 0f -> top
            top + height > info.viewportEndOffset -> top + height - info.viewportEndOffset
            else -> 0f
        }
        if (past != 0f) scope.launch { dragY += state.scrollBy(past / 4f) }
    }

    LazyVerticalGrid(
        state = state,
        columns = if (columns && !moving) GridCells.Adaptive(360.dp) else GridCells.Fixed(1),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = SlateSpace.s4),
    ) {
        if (lead != null) item(key = "lead", span = { GridItemSpan(maxLineSpan) }) { lead() }
        items(channels, key = { it.channelKey }) { channel ->
            if (!moving) {
                TouchChannelRow(
                    channel = channel,
                    onClick = { onPlay(channel) },
                    onHold = onHold?.let { hold -> { hold(channel) } },
                )
            } else {
                val lifted = dragging == channel.channelKey
                fun nudge(delta: Int): Boolean {
                    val index = current.indexOfFirst { it.channelKey == channel.channelKey }
                    if (index + delta !in current.indices) return false
                    step(index, index + delta)
                    return true
                }
                Row(
                    modifier = Modifier
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging == channel.channelKey) dragY else 0f }
                        .background(if (lifted) colors.cardElevated else colors.canvas)
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {
                            customActions = listOf(
                                CustomAccessibilityAction("Move up") { nudge(-1) },
                                CustomAccessibilityAction("Move down") { nudge(1) },
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TouchChannelRow(channel = channel, onClick = {}, compact = true, modifier = Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .padding(end = SlateSpace.s8)
                            .size(56.dp)
                            .semantics { contentDescription = "Drag ${channel.channelName}" }
                            .pointerInput(channel.channelKey) {
                                detectDragGestures(
                                    onDragStart = {
                                        dragging = channel.channelKey
                                        dragY = 0f
                                    },
                                    onDragEnd = { dragging = null },
                                    onDragCancel = { dragging = null },
                                ) { change, amount ->
                                    change.consume()
                                    drag(channel.channelKey, amount.y)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.DragHandle, contentDescription = null, tint = colors.inkPrimary)
                    }
                }
            }
        }
    }
}
