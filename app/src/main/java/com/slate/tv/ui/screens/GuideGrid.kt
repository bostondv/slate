package com.slate.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.graphics.graphicsLayer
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
import com.slate.tv.ui.components.HeldScroll
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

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
    /** `"$channelKey:$startMs"` keys for programmes currently scheduled or recording. */
    scheduledProgrammeKeys: Set<String> = emptySet(),
    /** Called when clicking an upcoming show (startMs > nowMs) to offer DVR scheduling. */
    onSelectFutureProgramme: ((GuideChannelModel, GuideProgrammeModel) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var channels by remember { mutableStateOf<List<GuideChannelModel>?>(null) }
    val programmes = remember { mutableStateMapOf<String, List<GuideProgrammeModel>>() }
    // Read only by the header: a move must not recompose the grid
    val focusedState = remember { mutableStateOf<Pair<GuideChannelModel, GuideProgrammeModel>?>(null) }
    var focused by focusedState
    // Row that last held focus, so returning from the player lands there rather than on the first visible row
    var lastFocusedIndex by remember { mutableStateOf<Int?>(null) }

    val nowMs = remember(refreshNonce) { System.currentTimeMillis() }
    val nowSlotMs = remember(nowMs) { nowMs - nowMs % SLOT_MS }
    val windowEndMs = nowMs + FUTURE_HOURS * HOUR_MS
    val list = selection?.channels ?: channels
    // The picker only chooses channels, so it has no past to show
    val pastMs = remember(list, selection != null) {
        if (selection != null) 0L else list?.let { rows -> guidePastMs(rows.map { it.catchUpDays }) } ?: 0L
    }
    val windowStartMs = nowSlotMs - pastMs
    val totalWidth = widthFor(windowEndMs - windowStartMs)

    val density = LocalDensity.current
    // Opens at now, with the past to the left of it
    val hScroll = remember(windowStartMs) { ScrollState(with(density) { widthFor(pastMs).roundToPx() }) }
    val listState = rememberLazyListState()
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    val cursorTime = remember(windowStartMs) { mutableLongStateOf(nowMs) }
    var cursorTimeMs by cursorTime

    LaunchedEffect(refreshNonce) {
        if (selection == null) channels = repository.getGuideChannels()
        focused = null
        lastFocusedIndex = null
    }
    // Only the cells around the visible stretch of time are composed
    val visibleTimes = remember(hScroll, windowStartMs) {
        List(GUIDE_LANES) { lane ->
            derivedStateOf {
                val viewport = viewportWidthPx
                if (viewport <= 0) {
                    (nowSlotMs - HOUR_MS) to (nowSlotMs + 4 * HOUR_MS)
                } else {
                    val (fromPx, toPx) = composedStretch(hScroll.value, viewport, lane)
                    fun timeAt(px: Int) = windowStartMs + (with(density) { px.toDp() } / DP_PER_HOUR * HOUR_MS).toLong()
                    timeAt(fromPx) to timeAt(toPx)
                }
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
    val rowFocuses = remember { mutableMapOf<Int, RowFocus>() }
    // A held Up or Down asks for rows faster than they appear: this brings them in, keeping the time
    val rowCatchUp = remember(listState) { RowCatchUp(scope, listState, rowFocuses) }

    // Load guide rows a page at a time as the list scrolls
    LaunchedEffect(list, windowStartMs, refreshNonce) {
        if (list == null) return@LaunchedEffect
        // Reloaded rows are replaced in place: emptying them first would drop the focused cell
        val fresh = mutableSetOf<String>()
        snapshotFlow { listState.firstVisibleItemIndex / PREFETCH_ROWS }
            .distinctUntilChanged()
            .collect { page ->
                // The page in view, then the ones either side of it
                for (wanted in listOf(page, page + 1, page - 1)) {
                    if (wanted < 0) continue
                    val ids = list.asSequence().drop(wanted * PREFETCH_ROWS).take(PREFETCH_ROWS)
                        .map { it.epgChannelId }.filter { it !in fresh }.toList()
                    if (ids.isEmpty()) continue
                    val loaded = repository.getGuideProgrammes(ids, windowStartMs, windowEndMs)
                    programmes.putAll(ids.associateWith { loaded[it].orEmpty() })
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
                rowFocuses[target]?.request?.invoke()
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
            if (overlay == null) GuideFocusHeader(focused = focusedState, nowMs = nowMs)
            TimeRuler(windowStartMs, windowEndMs, totalWidth, hScroll, nowMs.takeIf { overlay != null }, visibleTimes[0])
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
                    val rowFocus = remember(channel.channelKey) { RowFocus() }
                    rowFocuses[index] = rowFocus
                    val isEntryRow = remember(index) {
                        derivedStateOf { index == (lastFocusedIndex ?: listState.firstVisibleItemIndex) }
                    }
                    GuideRow(
                        entryRequester = nowCellRequester,
                        isEntryRow = isEntryRow,
                        rowFocus = rowFocus,
                        cursorTime = cursorTime,
                        visibleTime = visibleTimes[index % GUIDE_LANES],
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
                            // Nothing outside the overlay may take focus
                            rowCatchUp.move(index, delta, list.lastIndex) || overlay != null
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
                        scheduledProgrammeKeys = scheduledProgrammeKeys,
                        onSelect = { prog ->
                            when {
                                selection != null -> selection.onToggle(channel.channelKey)
                                prog.endMs <= nowMs && canReplay(channel, prog, nowMs) -> scope.launch {
                                    repository.buildCatchUpPlaybackRequest(channel.channelKey, prog)?.let(onPlayRequest)
                                }
                                prog.startMs > nowMs && onSelectFutureProgramme != null -> {
                                    onSelectFutureProgramme(channel, prog)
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
                Box(
                    Modifier
                        .offset(x = columnEnd)
                        .graphicsLayer {
                            translationX = widthFor(nowMs - windowStartMs).toPx() - hScroll.value
                            alpha = if (translationX >= 0f) 1f else 0f
                        }
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(colors.stateLive),
                )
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
private fun GuideFocusHeader(focused: State<Pair<GuideChannelModel, GuideProgrammeModel>?>, nowMs: Long) {
    val colors = SlateTheme.colors
    val type = SlateTheme.typography
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s10),
    ) {
        val (channel, prog) = focused.value ?: return@Column
        Text(text = prog.title, style = type.rowHeading, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            text = "${channel.name} · ${dayPrefix(prog.startMs, nowMs)}${timeRange(prog)}" + when {
                prog.endMs <= nowMs && canReplay(channel, prog, nowMs) -> " · Replay available"
                prog.startMs <= nowMs && prog.endMs > nowMs -> " · On now"
                else -> ""
            },
            style = type.metaTabular,
            color = colors.inkSecondary,
        )
        // Nobody can read it while the rows fly past
        if (prog.description.isNotBlank() && !HeldScroll.active) {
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

/** Moves focus to a row's programme at the current cursor time; false when that cell isn't there. */
private class RowFocus {
    var request: () -> Boolean = { false }
}

/**
 * Up and Down. A row already on screen takes focus at once and the list glides to it. One that isn't there yet
 * is scrolled in and focused as soon as it has its programmes; more presses meanwhile move the goal along.
 * Leaving this to Compose's own search would land on whichever cell happens to be nearest, at another time.
 */
private class RowCatchUp(
    private val scope: CoroutineScope,
    private val listState: LazyListState,
    private val rows: Map<Int, RowFocus>,
) {
    private var goal: Int? = null

    /** False when there is no row that way. */
    fun move(from: Int, delta: Int, lastIndex: Int): Boolean {
        val pending = goal
        val target = ((pending ?: from) + delta).coerceIn(0, lastIndex)
        if (pending != null) {
            goal = target
            return true
        }
        if (target == from) return false
        if (rows[target]?.request?.invoke() == true) return true
        goal = target
        scope.launch {
            try {
                withTimeoutOrNull(3_000) {
                    while (true) {
                        val wanted = goal ?: break
                        reveal(wanted)
                        withFrameNanos { }
                        if (wanted == goal && rows[wanted]?.request?.invoke() == true) break
                    }
                }
            } finally {
                goal = null
            }
        }
        return true
    }

    /** Scrolls just far enough to show the whole row. Every row is the same height. */
    private suspend fun reveal(index: Int) {
        val info = listState.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull() ?: return
        val top = row.offset + (index - row.index) * (row.size + info.mainAxisItemSpacing)
        val bottom = top + row.size
        val end = info.viewportEndOffset - info.afterContentPadding
        when {
            top < 0 -> listState.scrollBy(top.toFloat())
            bottom > end -> listState.scrollBy((bottom - end).toFloat())
        }
    }
}

/** Whether the last key in a row was Left or Right, which moves the cursor in time. */
private class RowKeys {
    var horizontal = false
}

private data class GuideSlot(
    val prog: GuideProgrammeModel,
    val startMs: Long,
    val endMs: Long,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GuideRow(
    entryRequester: FocusRequester,
    isEntryRow: State<Boolean>,
    rowFocus: RowFocus,
    cursorTime: State<Long>,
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
    scheduledProgrammeKeys: Set<String> = emptySet(),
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
                    add(GuideSlot(prog = prog, startMs = start, endMs = end))
                    cursor = end
                }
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
                    // Only a stepping stone: a focus search must never stop on it, since it can't be seen
                    .focusProperties { canFocus = exitingLeftToRail }
                    .onFocusChanged { state ->
                        if (state.isFocused && exitingLeftToRail) {
                            onExitLeftToRail()
                            exitingLeftToRail = false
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
                            val fallbackRequester = remember { FocusRequester() }
                            rowFocus.request = { runCatching { fallbackRequester.requestFocus() }.isSuccess }
                            var fallbackModifier = Modifier
                                .focusRequester(fallbackRequester)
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
                            if (isEntryRow.value) fallbackModifier = fallbackModifier.focusRequester(entryRequester)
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
                            val requesters = remember(slots.size) { List(slots.size) { FocusRequester() } }
                            val keys = remember { RowKeys() }
                            val nowIndex = remember(slots, nowMs) {
                                slots.indexOfFirst { it.prog.startMs <= nowMs && it.prog.endMs > nowMs }
                            }
                            rowFocus.request = {
                                runCatching { requesters[slotAt(slots, cursorTime.value)].requestFocus() }.isSuccess
                            }
                            // Derived, so scrolling or moving recomposes the row only when its cells change
                            val composed by remember(slots, nowIndex) {
                                val starts = slots.map { it.startMs }
                                val ends = slots.map { it.endMs }
                                derivedStateOf {
                                    val (fromMs, toMs) = visibleTime.value
                                    cellsToCompose(
                                        starts = starts,
                                        ends = ends,
                                        fromMs = fromMs,
                                        toMs = toMs,
                                        keep = listOf(slotAt(slots, cursorTime.value), nowIndex.coerceAtLeast(0)),
                                    ).sorted()
                                }
                            }
                            // Keyed and with nothing conditional between them, so a focused cell survives
                            // its neighbours coming and going
                            var drawnToMs = windowStartMs
                            for (idx in composed) {
                                val slot = slots[idx]
                                val gapMs = slot.startMs - drawnToMs
                                drawnToMs = slot.endMs
                                key(slot.startMs) {
                                    GuideCell(
                                        idx = idx,
                                        slot = slot,
                                        gapMs = gapMs,
                                        requesters = requesters,
                                        keys = keys,
                                        entryRequester = entryRequester.takeIf { idx == nowIndex.coerceAtLeast(0) },
                                        isEntryRow = isEntryRow,
                                        windowStartMs = windowStartMs,
                                        nowMs = nowMs,
                                        hScroll = hScroll,
                                        replayable = slot.prog.endMs <= nowMs && canReplay(channel, slot.prog, nowMs),
                                        scheduled = "${channel.channelKey}:${slot.prog.startMs}" in scheduledProgrammeKeys,
                                        compact = compact,
                                        onExitLeft = {
                                            exitingLeftToRail = true
                                            runCatching { channelBridgeRequester.requestFocus() }
                                        },
                                        onMoveVertical = onMoveVertical,
                                        onFocus = onFocus,
                                        onSelect = onSelect,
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

/** The slot covering [timeMs], or the nearest one, later rather than earlier; -1 when there are none. */
private fun slotAt(slots: List<GuideSlot>, timeMs: Long): Int {
    val containing = slots.indexOfFirst { it.startMs <= timeMs && it.endMs > timeMs }
    if (containing >= 0) return containing
    return slots.indices.reversed().minByOrNull { minOf(abs(slots[it].startMs - timeMs), abs(slots[it].endMs - timeMs)) } ?: -1
}

/** One programme with its keys and focus, separate from the row so that a move touches two cells rather than two rows. */
@Composable
private fun GuideCell(
    idx: Int,
    slot: GuideSlot,
    gapMs: Long,
    requesters: List<FocusRequester>,
    keys: RowKeys,
    entryRequester: FocusRequester?,
    isEntryRow: State<Boolean>,
    windowStartMs: Long,
    nowMs: Long,
    hScroll: ScrollState,
    replayable: Boolean,
    scheduled: Boolean = false,
    compact: Boolean,
    onExitLeft: () -> Unit,
    onMoveVertical: (Int) -> Boolean,
    onFocus: (prog: GuideProgrammeModel, isHorizontalMove: Boolean, startPx: Int, endPx: Int) -> Unit,
    onSelect: (GuideProgrammeModel) -> Unit,
) {
    val density = LocalDensity.current
    val prog = slot.prog
    val startPx = with(density) { widthFor(slot.startMs - windowStartMs).roundToPx() }
    val endPx = with(density) { widthFor(slot.endMs - windowStartMs).roundToPx() }
    fun moveTo(target: Int): Boolean {
        keys.horizontal = true
        runCatching { requesters[target].requestFocus() }
        return true
    }

    var modifier = Modifier
        .focusRequester(requesters[idx])
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionLeft -> when {
                    idx > 0 -> moveTo(idx - 1)
                    else -> {
                        if (!compact) onExitLeft()
                        true
                    }
                }
                Key.DirectionRight -> if (idx < requesters.lastIndex) moveTo(idx + 1) else true
                Key.DirectionDown, Key.DirectionUp -> {
                    keys.horizontal = false
                    onMoveVertical(if (event.key == Key.DirectionDown) 1 else -1)
                }
                else -> false
            }
        }
    if (entryRequester != null && isEntryRow.value) modifier = modifier.focusRequester(entryRequester)

    ProgrammeCell(
        modifier = modifier.padding(start = widthFor(gapMs)),
        prog = prog,
        width = widthFor(slot.endMs - slot.startMs),
        cellStartPx = startPx,
        hScroll = hScroll,
        isNow = prog.startMs <= nowMs && prog.endMs > nowMs,
        isPast = prog.endMs <= nowMs,
        replayable = replayable,
        scheduled = scheduled,
        compact = compact,
        onFocus = {
            val isHorizontal = keys.horizontal
            keys.horizontal = false
            onFocus(prog, isHorizontal, startPx, endPx)
        },
        onClick = { onSelect(prog) },
    )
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
    scheduled: Boolean = false,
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
            .then(if (isPast && !replayable) Modifier.alpha(0.45f) else Modifier),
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
        // The title and time stay at the visible left edge when the cell starts before it. Derived, so that a
        // scroll touches only the cells crossing that edge. While it moves, their text keeps its width and the
        // cell clips it: laying out every row's title again on each frame is what made sideways moves stutter.
        val widthPx = with(LocalDensity.current) { width.roundToPx() }
        val inset = remember(hScroll, cellStartPx, widthPx) {
            derivedStateOf { (hScroll.value - cellStartPx).coerceIn(0, widthPx) }
        }
        val measureInset = remember(inset) {
            var settled = inset.value
            derivedStateOf {
                if (!hScroll.isScrollInProgress && !HeldScroll.active) settled = inset.value
                settled
            }
        }
        Column(
            modifier = Modifier
                .layout { measurable, constraints ->
                    val maxInset = (constraints.maxWidth - 32.dp.roundToPx()).coerceAtLeast(0)
                    val placeable = measurable.measure(
                        constraints.copy(
                            minWidth = 0,
                            maxWidth = constraints.maxWidth - measureInset.value.coerceAtMost(maxInset),
                        ),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.placeRelative(inset.value.coerceAtMost(maxInset), 0)
                    }
                }
                .padding(horizontal = SlateSpace.s10, vertical = SlateSpace.s6),
        ) {
            Text(
                text = (if (scheduled) "● " else "") + prog.title,
                style = type.cardTitle,
                color = if (inverted) colors.ctaPrimaryInk else colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (compact) Modifier.padding(vertical = SlateSpace.s6) else Modifier,
            )
            if (!compact) Text(
                text = (if (scheduled) "REC · " else if (replayable) "↺ " else "") + timeRange(prog),
                style = type.techReadout,
                color = if (scheduled || isNow) colors.stateLive else colors.inkMuted,
                maxLines = 1,
            )
        }
    }
}

// One formatter each: every cell shows two times, and making a formatter costs more than drawing the cell
private val CLOCK = DateTimeFormatter.ofPattern("h:mm a")
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE")

private fun local(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())

private fun clock(ms: Long): String = CLOCK.format(local(ms))

private fun weekday(ms: Long): String = WEEKDAY.format(local(ms))

private fun isMidnight(ms: Long): Boolean = local(ms).run { hour == 0 && minute == 0 }

private fun dayPrefix(ms: Long, nowMs: Long): String =
    if (local(ms).toLocalDate() == local(nowMs).toLocalDate()) "" else "${weekday(ms)} "

private fun timeRange(prog: GuideProgrammeModel): String = "${clock(prog.startMs)} – ${clock(prog.endMs)}"
