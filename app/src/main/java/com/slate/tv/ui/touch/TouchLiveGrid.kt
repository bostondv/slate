package com.slate.tv.ui.touch

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.ui.screens.GuideSlot
import com.slate.tv.ui.screens.canReplay
import com.slate.tv.ui.screens.cellsToCompose
import com.slate.tv.ui.screens.composedStretch
import com.slate.tv.ui.screens.guideSlots
import com.slate.tv.ui.screens.stickyCellStart
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val PER_HOUR = 336.dp
private val ROW = 64.dp
private val RULER = 48.dp

private fun offsetOf(ms: Long, span: GuideSpan): Dp = gridOffset(ms, span.startMs, PER_HOUR.value).dp

/**
 * The tablet guide: channels down, time across, panned by finger. The channel column and the ruler stay put.
 * One horizontal scroll state is shared by the ruler and every row, and only the cells near the visible stretch
 * of time are composed.
 */
@Composable
internal fun TouchGuideGrid(
    channels: List<GuideChannelModel>,
    programmes: SnapshotStateMap<String, List<GuideProgrammeModel>>,
    span: GuideSpan,
    nowMs: Long,
    listState: LazyListState,
    selected: LiveTarget?,
    scheduled: Set<String>,
    jumpTo: Long?,
    onJumped: () -> Unit,
    onJump: () -> Unit,
    onChannel: (GuideChannelModel) -> Unit,
    onProgramme: (GuideChannelModel, GuideProgrammeModel?) -> Unit,
    onHold: ((LiveTarget) -> Unit)?,
) {
    val colors = SlateTheme.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val reducedMotion = SlateTheme.isReducedMotion
    fun px(ms: Long) = with(density) { offsetOf(ms, span).roundToPx() }
    // Opens on the current half hour. Kept as hours from it: pixels mean another time once the density changes, as on unfolding
    val anchorPx = px(span.anchorMs)
    val hourPx = with(density) { PER_HOUR.toPx() }
    var hoursFromAnchor by rememberSaveable(span) { mutableFloatStateOf(0f) }
    val hScroll = remember(span, density) {
        val hours = Snapshot.withoutReadObservation { hoursFromAnchor }
        ScrollState((anchorPx + hours * hourPx).roundToInt().coerceAtLeast(0))
    }
    LaunchedEffect(hScroll) {
        snapshotFlow { hScroll.value }.collect { hoursFromAnchor = (it - anchorPx) / hourPx }
    }
    var viewportPx by remember { mutableIntStateOf(0) }
    val visible = remember(hScroll, span, density) {
        derivedStateOf {
            val width = viewportPx.takeIf { it > 0 } ?: with(density) { (PER_HOUR * 4).roundToPx() }
            val (from, to) = composedStretch(hScroll.value, width, 0)
            fun timeAt(x: Int) = span.startMs + (with(density) { x.toDp() } / PER_HOUR * 3_600_000f).toLong()
            timeAt(from) to timeAt(to)
        }
    }
    suspend fun goTo(ms: Long) {
        val target = px(slotOf(ms))
        snapshotFlow { hScroll.maxValue }.first { it in 1 until Int.MAX_VALUE }
        if (reducedMotion) hScroll.scrollTo(target) else hScroll.animateScrollTo(target)
    }
    LaunchedEffect(jumpTo) {
        if (jumpTo == null) return@LaunchedEffect
        goTo(jumpTo)
        onJumped()
    }

    BoxWithScale { scale, narrow ->
        val column = if (narrow) 148.dp else 196.dp
        val rowHeight = ROW * scale
        val total = offsetOf(span.endMs, span)
        Column(Modifier.fillMaxSize().padding(start = touchEdge())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.width(column), verticalAlignment = Alignment.CenterVertically) {
                    TouchIconButton(Icons.Outlined.CalendarMonth, "Go to day and time", onJump)
                    Box(
                        Modifier.height(RULER).touchClickable { scope.launch { goTo(nowMs) } }.padding(horizontal = SlateSpace.s14),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Now", style = TouchType.rowTitle, color = colors.inkPrimary)
                    }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(RULER)
                        .onSizeChanged { viewportPx = it.width }
                        .horizontalScroll(hScroll),
                ) {
                    Ruler(span, nowMs, total, visible)
                }
            }
            Box(Modifier.weight(1f).clipToBounds()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = SlateSpace.s16),
                ) {
                    items(channels, key = { it.channelKey }, contentType = { "row" }) { channel ->
                        Row(Modifier.fillMaxWidth().height(rowHeight)) {
                            ChannelCell(
                                channel = channel,
                                width = column,
                                onClick = { onChannel(channel) },
                                onHold = onHold?.let { hold ->
                                    { hold(channel.target(programmeAt(programmes[channel.epgChannelId], nowMs))) }
                                },
                            )
                            Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hScroll)) {
                                GuideCells(
                                    channel = channel,
                                    programmes = programmes[channel.epgChannelId],
                                    span = span,
                                    nowMs = nowMs,
                                    total = total,
                                    visible = visible,
                                    hScroll = hScroll,
                                    selectedStartMs = selected?.takeIf { it.channelKey == channel.channelKey }?.programme?.startMs,
                                    scheduled = scheduled,
                                    onProgramme = onProgramme,
                                    onHold = onHold,
                                )
                            }
                        }
                    }
                }
                // Now, drawn down across the rows
                Box(
                    Modifier
                        .padding(start = column)
                        .fillMaxSize()
                        .clipToBounds(),
                ) {
                    Box(
                        Modifier
                            .graphicsLayer { translationX = offsetOf(nowMs, span).toPx() - hScroll.value }
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(colors.stateLive.copy(alpha = 0.7f)),
                    )
                }
            }
        }
    }
}

/** How much taller rows need to be for large text, and whether there is only room for a narrow channel column. */
@Composable
private fun BoxWithScale(content: @Composable (scale: Float, narrow: Boolean) -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        content(scale, maxWidth < 700.dp)
    }
}

@Composable
private fun Ruler(span: GuideSpan, nowMs: Long, total: Dp, visible: State<Pair<Long, Long>>) {
    val colors = SlateTheme.colors
    val (fromMs, toMs) = visible.value
    Box(Modifier.width(total).height(RULER)) {
        var time = slotOf(maxOf(fromMs, span.startMs))
        while (time < minOf(toMs, span.endMs)) {
            // The now label covers the half hour it stands next to
            if (nowMs - time !in -LIVE_SLOT_MS / 4..LIVE_SLOT_MS / 4) {
                Text(
                    slotLabel(time),
                    style = TouchType.meta,
                    color = colors.inkSecondary,
                    modifier = Modifier.align(Alignment.CenterStart).offset(x = offsetOf(time, span)),
                )
            }
            time += LIVE_SLOT_MS
        }
        Text(
            shortClock(nowMs),
            style = TouchType.meta.copy(fontWeight = TouchType.button.fontWeight),
            color = colors.stateLive,
            modifier = Modifier.align(Alignment.CenterStart).offset(x = offsetOf(nowMs, span)),
        )
    }
}

@Composable
private fun ChannelCell(channel: GuideChannelModel, width: Dp, onClick: () -> Unit, onHold: (() -> Unit)?) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .touchClickable(onHold = onHold, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(end = SlateSpace.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        TouchChannelLogo(channel.logoUrl, channel.name, size = 44.dp)
        Column {
            Text(
                (if (channel.isFavorite) "★ " else "") + channel.name,
                style = TouchType.body.copy(fontWeight = TouchType.button.fontWeight),
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val under = listOfNotNull(
                channel.channelNum.takeIf { it > 0 }?.toString(),
                "Replay ${channel.catchUpDays}d".takeIf { channel.catchUpDays > 0 },
            ).joinToString(" · ")
            if (under.isNotEmpty()) Text(under, style = TouchType.caption, color = colors.inkSecondary, maxLines = 1)
        }
    }
}

@Composable
private fun GuideCells(
    channel: GuideChannelModel,
    programmes: List<GuideProgrammeModel>?,
    span: GuideSpan,
    nowMs: Long,
    total: Dp,
    visible: State<Pair<Long, Long>>,
    hScroll: ScrollState,
    selectedStartMs: Long?,
    scheduled: Set<String>,
    onProgramme: (GuideChannelModel, GuideProgrammeModel?) -> Unit,
    onHold: ((LiveTarget) -> Unit)?,
) {
    // Which cells exist changes only when a programme starts or ends
    val slot = nowMs / 60_000L
    val slots = remember(programmes, span, channel.catchUpDays, slot) {
        guideSlots(programmes, span.startMs, span.endMs, channel.catchUpDays, nowMs)
    }
    val composed by remember(slots, visible) {
        val starts = slots.map { it.startMs }
        val ends = slots.map { it.endMs }
        derivedStateOf {
            val (from, to) = visible.value
            cellsToCompose(starts, ends, from, to, emptyList()).sorted()
        }
    }
    Box(Modifier.width(total).fillMaxHeight()) {
        if (programmes != null && slots.isEmpty()) {
            val (from, _) = visible.value
            GuideCell(
                slot = null,
                title = "No guide information · Watch",
                detail = channel.name,
                x = offsetOf(maxOf(slotOf(nowMs), from), span),
                width = PER_HOUR,
                hScroll = hScroll,
                onClick = { onProgramme(channel, null) },
                onHold = onHold?.let { hold -> { hold(channel.target(null)) } },
            )
        }
        for (index in composed) {
            val item = slots.getOrNull(index) ?: continue
            val prog = item.prog
            key(item.startMs) {
                val past = prog.endMs <= nowMs
                val replay = past && canReplay(channel, prog, nowMs)
                val booked = "${channel.channelKey}:${prog.startMs}" in scheduled
                GuideCell(
                    slot = item,
                    title = (if (booked) "● " else "") + prog.title,
                    detail = (if (booked) "REC · " else if (replay) "↺ " else "") + timeRange(prog.startMs, prog.endMs),
                    x = offsetOf(item.startMs, span),
                    width = offsetOf(item.endMs, span) - offsetOf(item.startMs, span),
                    hScroll = hScroll,
                    airedFraction = if (prog.airsAt(nowMs)) airedFraction(prog, nowMs) else null,
                    dimmed = past && !replay,
                    picked = prog.startMs == selectedStartMs,
                    booked = booked,
                    onClick = { onProgramme(channel, prog) },
                    onHold = onHold?.let { hold -> { hold(channel.target(prog)) } },
                )
            }
        }
    }
}

@Composable
private fun GuideCell(
    slot: GuideSlot?,
    title: String,
    detail: String,
    x: Dp,
    width: Dp,
    hScroll: ScrollState,
    onClick: () -> Unit,
    onHold: (() -> Unit)?,
    airedFraction: Float? = null,
    dimmed: Boolean = false,
    picked: Boolean = false,
    booked: Boolean = false,
) {
    val colors = SlateTheme.colors
    val density = LocalDensity.current
    val ink = if (picked) colors.ctaPrimaryInk else colors.inkPrimary
    val startPx = with(density) { x.roundToPx() }
    val widthPx = with(density) { width.roundToPx() }
    Box(
        modifier = Modifier
            .offset(x = x)
            .width(width)
            .fillMaxHeight()
            .padding(end = SlateSpace.s4, top = SlateSpace.s2, bottom = SlateSpace.s2)
            .clip(SlateShapes.md)
            .background(
                when {
                    picked -> colors.ctaPrimaryBg
                    airedFraction != null -> colors.cardElevated
                    else -> colors.card
                },
            )
            .then(if (dimmed) Modifier.alpha(0.45f) else Modifier)
            .touchClickable(onHold = onHold, onClick = onClick)
            .semantics(mergeDescendants = true) {
                selected = picked
                if (airedFraction != null) stateDescription = "On now"
            },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .stickyCellStart(hScroll, startPx, widthPx)
                .padding(horizontal = SlateSpace.s12, vertical = SlateSpace.s10),
        ) {
            Text(
                title,
                style = TouchType.body.copy(fontWeight = TouchType.button.fontWeight),
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detail,
                style = TouchType.caption,
                color = when {
                    picked -> ink
                    booked -> colors.stateLive
                    else -> colors.inkSecondary
                },
                maxLines = 1,
            )
        }
        if (airedFraction != null && slot != null) {
            // Only as far as the cell has aired; a clipped cell starts later than its programme
            val airedPx = slot.prog.startMs + ((slot.prog.endMs - slot.prog.startMs) * airedFraction).toLong()
            val shown = ((airedPx - slot.startMs).toFloat() / (slot.endMs - slot.startMs)).coerceIn(0f, 1f)
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(shown)
                    .height(2.dp)
                    .background(colors.stateLive),
            )
        }
    }
}
