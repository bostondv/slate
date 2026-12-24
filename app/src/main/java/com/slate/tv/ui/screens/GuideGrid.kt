package com.slate.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.player.ChannelLogo
import com.slate.tv.ui.components.LocalRefocusTick
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val SLOT_MS = 30L * 60_000L
private const val HOUR_MS = 60L * 60_000L
private const val FUTURE_HOURS = 12L
private const val PREFETCH_ROWS = 20
private val CHANNEL_COLUMN_WIDTH = 200.dp
private val DP_PER_HOUR = 360.dp
private val ROW_HEIGHT = 64.dp
private val OVERLAY_COLUMN_WIDTH = 134.dp
private val OVERLAY_ROW_HEIGHT = 46.dp

@OptIn(ExperimentalFoundationApi::class)
private val NoOpBringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * Turns the guide into a channel picker: it shows [channels] instead of the profile's own guide,
 * OK toggles the focused row's channel, and nothing plays.
 */
class GuideSelection(
    val channels: List<GuideChannelModel>,
    val statusOf: (channelKey: String) -> String,
    val isAllowed: (channelKey: String) -> Boolean,
    val onToggle: (channelKey: String) -> Unit,
)

/**
 * The guide drawn over live playback: compact rows, opens on [channelKey] at the current time,
 * and keeps D-pad focus inside the grid.
 */
class GuideOverlay(
    val channelKey: String?,
    val onFocused: (channel: GuideChannelModel, programme: GuideProgrammeModel) -> Unit,
)

/**
 * 2D programme guide: channels down, time across. Every row shares one horizontal scroll
 * state, so D-pad focus moving through a row scrolls the whole grid, while vertical moves
 * keep the horizontal time window locked across channels.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun GuideGrid(
    repository: SlateRepositoryContract,
    refreshNonce: Int,
    onPlayLive: (String) -> Unit,
    onPlayRequest: (PlaybackRequest) -> Unit,
    isKidsProfile: Boolean = false,
    guideEnterRequester: FocusRequester? = null,
    onManageKidsChannels: (() -> Unit)? = null,
    selection: GuideSelection? = null,
    overlay: GuideOverlay? = null,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var channels by remember { mutableStateOf<List<GuideChannelModel>?>(null) }
    val programmes = remember { mutableStateMapOf<String, List<GuideProgrammeModel>>() }
    var focused by remember { mutableStateOf<Pair<GuideChannelModel, GuideProgrammeModel>?>(null) }
    // Row that last held focus, so returning from the player lands there rather than on the first visible row
    var lastFocusedIndex by remember { mutableStateOf<Int?>(null) }

    val nowMs = remember(refreshNonce) { System.currentTimeMillis() }
    val nowSlotMs = remember(nowMs) { nowMs - nowMs % SLOT_MS }
    val windowEndMs = nowMs + FUTURE_HOURS * HOUR_MS
    val list = selection?.channels ?: channels
    // The picker only chooses channels, so it has no past to show
    val pastMs = if (selection != null) 0L else list?.let { rows -> guidePastMs(rows.map { it.catchUpDays }) } ?: 0L
    val windowStartMs = nowSlotMs - pastMs
    val totalWidth = widthFor(windowEndMs - windowStartMs)

    val density = LocalDensity.current
    // Opens at now, with the past to the left of it
    val hScroll = remember(windowStartMs) { ScrollState(with(density) { widthFor(pastMs).roundToPx() }) }
    val listState = rememberLazyListState()
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var cursorTimeMs by remember(windowStartMs) { mutableLongStateOf(nowMs) }

    LaunchedEffect(refreshNonce) {
        if (selection == null) channels = repository.getGuideChannels()
        focused = null
        lastFocusedIndex = null
    }
    // Only the cells around the visible stretch of time are composed
    val visibleTime = remember(hScroll, windowStartMs) {
        derivedStateOf {
            val viewport = viewportWidthPx
            if (viewport <= 0) {
                (nowSlotMs - HOUR_MS) to (nowSlotMs + 4 * HOUR_MS)
            } else {
                val page = hScroll.value / viewport
                val pageMs = (with(density) { viewport.toDp() } / DP_PER_HOUR * HOUR_MS).toLong()
                (windowStartMs + (page - 1) * pageMs) to (windowStartMs + (page + 3) * pageMs)
            }
        }
    }
    // A different set of rows (another category in the picker) starts from the top
    LaunchedEffect(selection?.channels) {
        if (selection == null) return@LaunchedEffect
        focused = null
        lastFocusedIndex = null
        listState.scrollToItem(0)
    }

    // Entering the grid (e.g. Down from the tabs or returning from player) lands on the
    // first visible row's current programme (or last focused cell via guideEnterRequester).
    val nowCellRequester = guideEnterRequester ?: remember { FocusRequester() }
    val rowRequesters = remember { mutableMapOf<Int, FocusRequester>() }

    // Load guide rows a page at a time as the list scrolls
    LaunchedEffect(list, windowStartMs, refreshNonce) {
        if (list == null) return@LaunchedEffect
        // Reloaded rows are replaced in place: emptying them first would drop the focused cell
        val fresh = mutableSetOf<String>()
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { first ->
                val ids = list.drop(first).take(PREFETCH_ROWS).map { it.epgChannelId }
                    .filter { it !in fresh }
                if (ids.isNotEmpty()) {
                    val loaded = repository.getGuideProgrammes(ids, windowStartMs, windowEndMs)
                    ids.forEach { programmes[it] = loaded[it].orEmpty() }
                    fresh.addAll(ids)
                    if (focused == null) {
                        val firstChan = list.firstOrNull()
                        val firstProgs = firstChan?.let { programmes[it.epgChannelId] }.orEmpty()
                        val initialProg = firstProgs.firstOrNull { it.startMs <= nowMs && it.endMs > nowMs }
                            ?: firstProgs.firstOrNull()
                        if (firstChan != null && initialProg != null) {
                            focused = firstChan to initialProg
                        }
                    }
                }
            }
    }

    if (overlay != null) {
        val refocusTick = LocalRefocusTick.current
        LaunchedEffect(list, refocusTick) {
            if (list.isNullOrEmpty()) return@LaunchedEffect
            val opening = lastFocusedIndex == null
            val target = lastFocusedIndex
                ?: list.indexOfFirst { it.channelKey == overlay.channelKey }.coerceAtLeast(0)
            if (opening) listState.scrollToItem((target - 2).coerceAtLeast(0))
            snapshotFlow { programmes[list[target].epgChannelId] != null }.first { it }
            withFrameNanos { }
            if (opening) lastFocusedIndex = target
            repeat(3) {
                withFrameNanos { }
                runCatching { rowRequesters[target]?.requestFocus() }
            }
        }
    }

    when {
        list == null -> SlateLoadingState(message = "Loading guide…")
        list.isEmpty() -> SlateEmptyState(
            title = if (isKidsProfile) "No Channels Yet" else "No Guide Data",
            subtitle = when {
                !isKidsProfile -> "Your playlist didn't include an XMLTV guide, or it hasn't synced yet."
                onManageKidsChannels != null -> "A parent can add channels and categories for this profile."
                else -> "A parent can add channels from their own profile: Profiles → Manage Profiles."
            },
            actionLabel = if (isKidsProfile && onManageKidsChannels != null) "Add Channels" else null,
            onAction = onManageKidsChannels.takeIf { isKidsProfile },
        )
        else -> Column(modifier = modifier.fillMaxSize().background(colors.canvas)) {
            if (overlay == null) GuideFocusHeader(focused = focused, nowMs = nowMs)
            TimeRuler(windowStartMs, windowEndMs, totalWidth, hScroll, nowMs.takeIf { overlay != null }, visibleTime)
            Box(modifier = Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .focusProperties { enter = { nowCellRequester.enterIfAttached() } }
                    .focusGroup(),
                contentPadding = PaddingValues(bottom = if (overlay == null) SlateSpace.s16 else SlateSpace.s10),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
            ) {
                itemsIndexed(list, key = { _, it -> it.channelKey }) { index, channel ->
                    val rowRequester = remember(channel.channelKey) { FocusRequester() }
                    rowRequesters[index] = rowRequester
                    GuideRow(
                        nowCellRequester = nowCellRequester.takeIf {
                            index == (lastFocusedIndex ?: listState.firstVisibleItemIndex)
                        },
                        rowTargetRequester = rowRequester,
                        cursorTimeMs = cursorTimeMs,
                        visibleTime = visibleTime,
                        nowSlotMs = nowSlotMs,
                        channel = channel,
                        programmes = programmes[channel.epgChannelId],
                        windowStartMs = windowStartMs,
                        windowEndMs = windowEndMs,
                        totalWidth = totalWidth,
                        nowMs = nowMs,
                        hScroll = hScroll,
                        onViewportWidthChanged = { w -> if (w > 0) viewportWidthPx = w },
                        onExitLeftToRail = {
                            focusManager.moveFocus(FocusDirection.Left)
                        },
                        onMoveVertical = { delta ->
                            val targetIdx = (index + delta).coerceIn(0, list.lastIndex)
                            if (targetIdx == index) {
                                // Nothing outside the overlay may take focus
                                overlay != null
                            } else {
                                val targetReq = rowRequesters[targetIdx]
                                if (targetReq != null && runCatching { targetReq.requestFocus() }.isSuccess) {
                                    true
                                } else {
                                    false
                                }
                            }
                        },
                        onFocus = { prog, isHorizontalMove, startPx, endPx ->
                            focused = channel to prog
                            overlay?.onFocused?.invoke(channel, prog)
                            lastFocusedIndex = index
                            val vp = viewportWidthPx
                            if (isHorizontalMove) {
                                cursorTimeMs = maxOf(prog.startMs, windowStartMs)
                                if (vp > 0) {
                                    scope.launch {
                                        if (startPx < hScroll.value) {
                                            hScroll.animateScrollTo(startPx)
                                        } else if (endPx > hScroll.value + vp) {
                                            val target = minOf(startPx, endPx - vp).coerceAtLeast(0)
                                            hScroll.animateScrollTo(target)
                                        }
                                    }
                                }
                            } else if (vp > 0) {
                                // A row without data this far back lands elsewhere in time: follow it
                                val offScreen = endPx <= hScroll.value || startPx >= hScroll.value + vp
                                if (offScreen) scope.launch { hScroll.animateScrollTo(startPx) }
                                // Re-entering the grid elsewhere must not leave Up/Down aiming at the old time
                                val viewStartPx = if (offScreen) startPx else hScroll.value
                                val cursorPx = with(density) { widthFor(cursorTimeMs - windowStartMs).roundToPx() }
                                if (cursorPx < viewStartPx || cursorPx >= viewStartPx + vp) {
                                    val viewStartMs = windowStartMs +
                                        (with(density) { viewStartPx.toDp() } / DP_PER_HOUR * HOUR_MS).toLong()
                                    cursorTimeMs = maxOf(prog.startMs, viewStartMs)
                                }
                            }
                        },
                        onFallbackFocus = {
                            val nowPx = with(density) { widthFor(pastMs).roundToPx() }
                            if (hScroll.value < nowPx - viewportWidthPx / 2) scope.launch { hScroll.animateScrollTo(nowPx) }
                        },
                        compact = overlay != null,
                        selectionStatus = selection?.statusOf?.invoke(channel.channelKey),
                        isAllowed = selection?.isAllowed?.invoke(channel.channelKey) == true,
                        onSelect = { prog ->
                            when {
                                selection != null -> selection.onToggle(channel.channelKey)
                                prog.endMs <= nowMs && canReplay(channel, prog, nowMs) -> scope.launch {
                                    repository.buildCatchUpPlaybackRequest(channel.channelKey, prog)?.let(onPlayRequest)
                                }
                                prog.endMs > nowMs -> onPlayLive(channel.channelKey)
                            }
                        },
                        onPlayChannelFallback = {
                            if (selection != null) {
                                selection.onToggle(channel.channelKey)
                            } else {
                                onPlayLive(channel.channelKey)
                            }
                        },
                    )
                }
            }
            if (overlay != null) {
                // The current time, drawn across the rows
                val columnEnd = SlateSpace.s48 + OVERLAY_COLUMN_WIDTH + SlateSpace.s8
                val x = columnEnd + widthFor(nowMs - windowStartMs) - with(density) { hScroll.value.toDp() }
                if (x >= columnEnd) {
                    Box(Modifier.offset(x = x).width(2.dp).fillMaxHeight().background(colors.stateLive))
                }
            }
            }
        }
    }
}

/**
 * For a `focusProperties` enter: the target can be scrolled off or still loading, and Compose crashes
 * on a requester attached to nothing.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun FocusRequester.enterIfAttached(): FocusRequester =
    if (runCatching { requestFocus() }.isSuccess) FocusRequester.Cancel else FocusRequester.Default

private fun widthFor(durationMs: Long): Dp = DP_PER_HOUR * (durationMs.toFloat() / HOUR_MS)

internal fun canReplay(channel: GuideChannelModel, prog: GuideProgrammeModel, nowMs: Long): Boolean =
    channel.catchUpDays > 0 && prog.startMs >= nowMs - channel.catchUpDays * 24L * HOUR_MS

@Composable
private fun GuideFocusHeader(focused: Pair<GuideChannelModel, GuideProgrammeModel>?, nowMs: Long) {
    val colors = SlateTheme.colors
    val type = SlateTheme.typography
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s10),
    ) {
        val (channel, prog) = focused ?: return@Column
        Text(
            text = "${channel.name} · ${dayPrefix(prog.startMs, nowMs)}${timeRange(prog)}" + when {
                prog.endMs <= nowMs && canReplay(channel, prog, nowMs) -> " · Replay available"
                prog.startMs <= nowMs && prog.endMs > nowMs -> " · On now"
                else -> ""
            },
            style = type.metaTabular,
            color = colors.inkSecondary,
        )
        Text(text = prog.title, style = type.rowHeading, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (prog.description.isNotBlank()) {
            Text(text = prog.description, style = type.bodySynopsis, color = colors.inkSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TimeRuler(
    windowStartMs: Long,
    windowEndMs: Long,
    totalWidth: Dp,
    hScroll: ScrollState,
    overlayNowMs: Long?,
    visibleTime: State<Pair<Long, Long>>,
) {
    val colors = SlateTheme.colors
    val type = SlateTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (overlayNowMs == null) 24.dp else 36.dp)
            .padding(
                start = if (overlayNowMs == null) SlateSpace.s36 else SlateSpace.s48,
                bottom = SlateSpace.s6,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (overlayNowMs == null) {
            Spacer(Modifier.width(CHANNEL_COLUMN_WIDTH + SlateSpace.s8))
        } else {
            Text(
                text = clock(overlayNowMs),
                style = type.metaTabular,
                color = colors.inkPrimary,
                maxLines = 1,
                modifier = Modifier.width(OVERLAY_COLUMN_WIDTH + SlateSpace.s8),
            )
        }
        Row(modifier = Modifier.horizontalScroll(hScroll, enabled = false).width(totalWidth)) {
            val (fromMs, toMs) = visibleTime.value
            val first = windowStartMs + ((fromMs - windowStartMs) / SLOT_MS).coerceAtLeast(0L) * SLOT_MS
            Spacer(Modifier.width(widthFor(first - windowStartMs)))
            var t = first
            while (t < minOf(windowEndMs, toMs)) {
                Text(
                    // Midnight names the day, since the past can reach back several
                    text = if (isMidnight(t)) weekday(t) else clock(t),
                    style = type.techReadout,
                    color = colors.inkMuted,
                    maxLines = 1,
                    modifier = Modifier.width(widthFor(SLOT_MS)),
                )
                t += SLOT_MS
            }
        }
    }
}

private data class GuideSlot(
    val prog: GuideProgrammeModel,
    val startMs: Long,
    val endMs: Long,
    val gapBeforeMs: Long,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GuideRow(
    nowCellRequester: FocusRequester?,
    rowTargetRequester: FocusRequester,
    cursorTimeMs: Long,
    visibleTime: State<Pair<Long, Long>>,
    nowSlotMs: Long,
    channel: GuideChannelModel,
    programmes: List<GuideProgrammeModel>?,
    windowStartMs: Long,
    windowEndMs: Long,
    totalWidth: Dp,
    nowMs: Long,
    hScroll: ScrollState,
    onViewportWidthChanged: (Int) -> Unit,
    onExitLeftToRail: () -> Unit,
    onMoveVertical: (Int) -> Boolean,
    onFocus: (prog: GuideProgrammeModel, isHorizontalMove: Boolean, startPx: Int, endPx: Int) -> Unit,
    onSelect: (GuideProgrammeModel) -> Unit,
    onPlayChannelFallback: () -> Unit,
    onFallbackFocus: () -> Unit,
    selectionStatus: String? = null,
    isAllowed: Boolean = false,
    compact: Boolean = false,
) {
    val colors = SlateTheme.colors
    val type = SlateTheme.typography
    val density = LocalDensity.current
    val channelBridgeRequester = remember { FocusRequester() }
    var exitingLeftToRail by remember { mutableStateOf(false) }

    val slots = remember(programmes, windowStartMs, windowEndMs) {
        if (programmes == null) {
            emptyList()
        } else {
            buildList {
                var cursor = windowStartMs
                for (prog in programmes) {
                    if (!inChannelPast(prog, channel.catchUpDays, nowMs)) continue
                    val start = maxOf(prog.startMs, windowStartMs, cursor)
                    val end = minOf(prog.endMs, windowEndMs)
                    if (end <= start) continue
                    add(GuideSlot(prog = prog, startMs = start, endMs = end, gapBeforeMs = start - cursor))
                    cursor = end
                }
            }
        }
    }
    val targetSlotIndex = remember(slots, cursorTimeMs) {
        if (slots.isEmpty()) {
            -1
        } else {
            val containing = slots.indexOfFirst { it.startMs <= cursorTimeMs && it.endMs > cursorTimeMs }
            if (containing >= 0) {
                containing
            } else {
                slots.indices.minByOrNull { idx ->
                    val s = slots[idx]
                    minOf(kotlin.math.abs(s.startMs - cursorTimeMs), kotlin.math.abs(s.endMs - cursorTimeMs))
                } ?: 0
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) OVERLAY_ROW_HEIGHT else ROW_HEIGHT)
            .padding(start = if (compact) SlateSpace.s48 else SlateSpace.s36),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(if (compact) OVERLAY_COLUMN_WIDTH else CHANNEL_COLUMN_WIDTH)) {
            // Focus bridge anchored at the left edge of the channel column (to the left of SubNavBar tabs)
            // so DPAD_LEFT from the leftmost EPG cell exits cleanly to the sidebar rail.
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(1.dp)
                    .focusRequester(channelBridgeRequester)
                    .onFocusChanged { state ->
                        if (state.isFocused && exitingLeftToRail) {
                            exitingLeftToRail = false
                            onExitLeftToRail()
                        }
                    }
                    .focusable(),
            )
            if (compact) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                ) {
                    ChannelLogo(url = channel.logoUrl, size = 36.dp)
                    Text(
                        text = channel.channelNum.takeIf { it > 0 }?.toString() ?: channel.name,
                        style = type.metaTabular,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.card, SlateShapes.md)
                    .padding(horizontal = SlateSpace.s12, vertical = SlateSpace.s8),
            ) {
                Text(
                    text = (if (channel.isFavorite) "★ " else "") + channel.name,
                    style = type.cardTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = selectionStatus ?: listOfNotNull(
                        channel.channelNum.takeIf { it > 0 }?.toString(),
                        "Replay ${channel.catchUpDays}d".takeIf { channel.catchUpDays > 0 },
                    ).joinToString(" · "),
                    style = type.techReadout,
                    color = if (isAllowed) colors.inkPrimary else colors.inkMuted,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(SlateSpace.s8))
        Box(
            modifier = Modifier
                .weight(1f)
                .onSizeChanged { onViewportWidthChanged(it.width) },
        ) {
            CompositionLocalProvider(LocalBringIntoViewSpec provides NoOpBringIntoViewSpec) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(hScroll, enabled = false)
                        .width(totalWidth)
                        .focusGroup(),
                ) {
                    when {
                        programmes == null -> return@Row
                        slots.isEmpty() -> {
                            Spacer(Modifier.width(widthFor(nowSlotMs - windowStartMs)))
                            var fallbackModifier = Modifier
                                .focusRequester(rowTargetRequester)
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown) {
                                        when (event.key) {
                                            Key.DirectionLeft -> {
                                                if (!compact) {
                                                    exitingLeftToRail = true
                                                    runCatching { channelBridgeRequester.requestFocus() }
                                                }
                                                true
                                            }
                                            Key.DirectionRight -> compact
                                            Key.DirectionDown -> onMoveVertical(1)
                                            Key.DirectionUp -> onMoveVertical(-1)
                                            else -> false
                                        }
                                    } else {
                                        false
                                    }
                                }
                            if (nowCellRequester != null) {
                                fallbackModifier = fallbackModifier.focusRequester(nowCellRequester)
                            }
                            SlateFocusableCard(
                                onClick = onPlayChannelFallback,
                                modifier = fallbackModifier
                                    .width(widthFor(if (compact) windowEndMs - nowSlotMs else SLOT_MS * 2))
                                    .height(if (compact) OVERLAY_ROW_HEIGHT else ROW_HEIGHT)
                                    .padding(end = SlateSpace.s2)
                                    .alpha(0.65f),
                                containerColor = colors.card,
                                focusScale = 1f,
                                onFocusChanged = { if (it) onFallbackFocus() },
                            ) {
                                Column(modifier = Modifier.padding(horizontal = SlateSpace.s10, vertical = SlateSpace.s6)) {
                                    Text(
                                        text = channel.name,
                                        style = type.cardTitle,
                                        color = colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = selectionStatus ?: "No guide info · Watch Live",
                                        style = type.techReadout,
                                        color = colors.inkMuted,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        else -> {
                            val cellRequesters = remember(slots.size) { List(slots.size) { FocusRequester() } }
                            var pendingHorizontalMove by remember { mutableStateOf(false) }

                            val (fromMs, toMs) = visibleTime.value
                            val nowIndex = slots.indexOfFirst { it.prog.startMs <= nowMs && it.prog.endMs > nowMs }
                            val composed = cellsToCompose(
                                starts = slots.map { it.startMs },
                                ends = slots.map { it.endMs },
                                fromMs = fromMs,
                                toMs = toMs,
                                keep = listOf(targetSlotIndex, nowIndex, 0.takeIf { nowIndex < 0 } ?: -1),
                            )
                            // Time covered by cells left out since the last one drawn
                            var skippedMs = 0L
                            slots.forEachIndexed { idx, slot ->
                                if (idx !in composed) {
                                    skippedMs += slot.gapBeforeMs + (slot.endMs - slot.startMs)
                                    return@forEachIndexed
                                }
                                val spaceMs = skippedMs + slot.gapBeforeMs
                                skippedMs = 0L
                                // Keyed, so a focused cell survives its neighbours coming and going
                                key(slot.startMs) {
                                if (spaceMs > 0L) {
                                    Spacer(Modifier.width(widthFor(spaceMs)))
                                }
                                val prog = slot.prog
                                val isNow = prog.startMs <= nowMs && prog.endMs > nowMs
                                val cellStartPx = with(density) { widthFor(slot.startMs - windowStartMs).roundToPx() }
                                val cellEndPx = with(density) { widthFor(slot.endMs - windowStartMs).roundToPx() }

                                var cellModifier = Modifier
                                    .focusRequester(cellRequesters[idx])
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown) {
                                            when (event.key) {
                                                Key.DirectionLeft -> {
                                                    if (idx == 0 && compact) {
                                                        true
                                                    } else if (idx == 0) {
                                                        exitingLeftToRail = true
                                                        runCatching { channelBridgeRequester.requestFocus() }
                                                        true
                                                    } else {
                                                        pendingHorizontalMove = true
                                                        runCatching { cellRequesters[idx - 1].requestFocus() }.isSuccess
                                                    }
                                                }
                                                Key.DirectionRight -> {
                                                    if (idx < slots.lastIndex) {
                                                        pendingHorizontalMove = true
                                                        runCatching { cellRequesters[idx + 1].requestFocus() }.isSuccess
                                                    } else {
                                                        true
                                                    }
                                                }
                                                Key.DirectionDown -> {
                                                    pendingHorizontalMove = false
                                                    onMoveVertical(1)
                                                }
                                                Key.DirectionUp -> {
                                                    pendingHorizontalMove = false
                                                    onMoveVertical(-1)
                                                }
                                                else -> false
                                            }
                                        } else {
                                            false
                                        }
                                    }
                                if (idx == targetSlotIndex) {
                                    cellModifier = cellModifier.focusRequester(rowTargetRequester)
                                }
                                if (isNow && nowCellRequester != null) {
                                    cellModifier = cellModifier.focusRequester(nowCellRequester)
                                } else if (idx == 0 && nowCellRequester != null && slots.none { it.prog.startMs <= nowMs && it.prog.endMs > nowMs }) {
                                    cellModifier = cellModifier.focusRequester(nowCellRequester)
                                }

                                ProgrammeCell(
                                    modifier = cellModifier,
                                    prog = prog,
                                    width = widthFor(slot.endMs - slot.startMs),
                                    cellStartPx = cellStartPx,
                                    hScroll = hScroll,
                                    isNow = isNow,
                                    isPast = prog.endMs <= nowMs,
                                    replayable = prog.endMs <= nowMs && canReplay(channel, prog, nowMs),
                                    compact = compact,
                                    onFocus = {
                                        val isHoriz = pendingHorizontalMove
                                        pendingHorizontalMove = false
                                        onFocus(prog, isHoriz, cellStartPx, cellEndPx)
                                    },
                                    onClick = { onSelect(prog) },
                                )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProgrammeCell(
    modifier: Modifier,
    prog: GuideProgrammeModel,
    width: Dp,
    cellStartPx: Int,
    hScroll: ScrollState,
    isNow: Boolean,
    isPast: Boolean,
    replayable: Boolean,
    compact: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = SlateTheme.colors
    val type = SlateTheme.typography
    SlateFocusableCard(
        onClick = onClick,
        modifier = modifier
            .width(width)
            .height(if (compact) OVERLAY_ROW_HEIGHT else ROW_HEIGHT)
            .padding(end = if (compact) SlateSpace.s4 else SlateSpace.s2)
            .alpha(if (isPast && !replayable) 0.45f else 1f),
        shape = if (compact) SlateShapes.sm else SlateShapes.md,
        containerColor = when {
            isNow -> colors.cardElevated
            compact -> colors.rail
            else -> colors.card
        },
        unfocusedBorderColor = if (compact) Color.Transparent else colors.hairlineCard,
        focusScale = 1f,
        onFocusChanged = { if (it) onFocus() },
    ) { isFocused ->
        val inverted = compact && isFocused
        if (inverted) Box(Modifier.matchParentSize().background(colors.ctaPrimaryBg))
        // Sticky-pin title & metadata to the visible left edge when the cell starts before hScroll.value
        Column(
            modifier = Modifier
                .layout { measurable, constraints ->
                    val minVisiblePx = minOf(constraints.maxWidth, 32.dp.roundToPx())
                    val leftInsetPx = (hScroll.value - cellStartPx)
                        .coerceIn(0, (constraints.maxWidth - minVisiblePx).coerceAtLeast(0))
                    val placeable = measurable.measure(
                        constraints.copy(
                            minWidth = 0,
                            maxWidth = (constraints.maxWidth - leftInsetPx).coerceAtLeast(0),
                        ),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.placeRelative(leftInsetPx, 0)
                    }
                }
                .padding(horizontal = SlateSpace.s10, vertical = SlateSpace.s6),
        ) {
            Text(
                text = prog.title,
                style = type.cardTitle,
                color = if (inverted) colors.ctaPrimaryInk else colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (compact) Modifier.padding(vertical = SlateSpace.s6) else Modifier,
            )
            if (!compact) Text(
                text = (if (replayable) "↺ " else "") + timeRange(prog),
                style = type.techReadout,
                color = if (isNow) colors.stateLive else colors.inkMuted,
                maxLines = 1,
            )
        }
    }
}

private fun clock(ms: Long): String = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(ms))

private fun weekday(ms: Long): String = SimpleDateFormat("EEE", Locale.getDefault()).format(Date(ms))

private fun isMidnight(ms: Long): Boolean =
    Calendar.getInstance().run {
        timeInMillis = ms
        get(Calendar.HOUR_OF_DAY) == 0 && get(Calendar.MINUTE) == 0
    }

private fun dayPrefix(ms: Long, nowMs: Long): String {
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    return if (day.format(Date(ms)) == day.format(Date(nowMs))) "" else "${weekday(ms)} "
}

private fun timeRange(prog: GuideProgrammeModel): String = "${clock(prog.startMs)} – ${clock(prog.endMs)}"
