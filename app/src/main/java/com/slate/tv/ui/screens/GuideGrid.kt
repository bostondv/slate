package com.slate.tv.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SlateRepositoryContract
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
import java.util.Date
import java.util.Locale

private const val SLOT_MS = 30L * 60_000L
private const val HOUR_MS = 60L * 60_000L
private const val FUTURE_HOURS = 12L
private const val MAX_CATCH_UP_HOURS = 24L
private const val PREFETCH_ROWS = 20
private val CHANNEL_COLUMN_WIDTH = 200.dp
private val DP_PER_HOUR = 360.dp
private val ROW_HEIGHT = 64.dp

/**
 * 2D programme guide: channels down, time across. Every row shares one horizontal scroll
 * state, so D-pad focus moving through a row scrolls the whole grid. Past programmes on
 * channels with a provider archive replay via catch-up.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun GuideGrid(
    repository: SlateRepositoryContract,
    refreshNonce: Int,
    onPlayLive: (String) -> Unit,
    onPlayRequest: (PlaybackRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    var channels by remember { mutableStateOf<List<GuideChannelModel>?>(null) }
    val programmes = remember { mutableStateMapOf<String, List<GuideProgrammeModel>>() }
    var focused by remember { mutableStateOf<Pair<GuideChannelModel, GuideProgrammeModel>?>(null) }

    val nowMs = remember(refreshNonce) { System.currentTimeMillis() }
    val hasCatchUp = channels?.any { it.catchUpDays > 0 } == true
    val windowStartMs = remember(nowMs, hasCatchUp) {
        val floor = nowMs - nowMs % SLOT_MS
        floor - if (hasCatchUp) MAX_CATCH_UP_HOURS * HOUR_MS else SLOT_MS
    }
    val windowEndMs = nowMs + FUTURE_HOURS * HOUR_MS
    val totalWidth = widthFor(windowEndMs - windowStartMs)

    val hScroll = rememberScrollState()
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    LaunchedEffect(refreshNonce) {
        channels = repository.getGuideChannels()
        programmes.clear()
    }

    // Open on "now", with half an hour of context to the left. Waits for the rows to be
    // measured, otherwise the scroll clamps to 0.
    LaunchedEffect(windowStartMs, channels != null) {
        val px = with(density) { widthFor(nowMs - SLOT_MS - windowStartMs).roundToPx() }
        snapshotFlow { hScroll.maxValue }.first { it >= px }
        hScroll.scrollTo(px)
    }

    // Entering the grid (e.g. Down from the tabs) lands on what's on now in the first row
    val nowCellRequester = remember { FocusRequester() }

    // Load guide rows a page at a time as the list scrolls
    LaunchedEffect(channels, windowStartMs) {
        val list = channels ?: return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { first ->
                val ids = list.drop(first).take(PREFETCH_ROWS).map { it.epgChannelId }
                    .filter { it !in programmes }
                if (ids.isNotEmpty()) {
                    val loaded = repository.getGuideProgrammes(ids, windowStartMs, windowEndMs)
                    ids.forEach { programmes[it] = loaded[it].orEmpty() }
                }
            }
    }

    val list = channels
    when {
        list == null -> SlateLoadingState(message = "Loading guide…")
        list.isEmpty() -> SlateEmptyState(
            title = "No Guide Data",
            subtitle = "Your playlist didn't include an XMLTV guide, or it hasn't synced yet.",
        )
        else -> Column(modifier = modifier.fillMaxSize().background(colors.canvas)) {
            GuideFocusHeader(focused = focused, nowMs = nowMs)
            TimeRuler(windowStartMs, windowEndMs, totalWidth, hScroll)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .focusProperties { enter = { nowCellRequester } }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
            ) {
                itemsIndexed(list, key = { _, it -> it.channelKey }) { index, channel ->
                    GuideRow(
                        nowCellRequester = nowCellRequester.takeIf { index == listState.firstVisibleItemIndex },
                        channel = channel,
                        programmes = programmes[channel.epgChannelId],
                        windowStartMs = windowStartMs,
                        windowEndMs = windowEndMs,
                        totalWidth = totalWidth,
                        nowMs = nowMs,
                        hScroll = hScroll,
                        onFocus = { focused = channel to it },
                        onSelect = { prog ->
                            when {
                                prog.endMs <= nowMs && canReplay(channel, prog, nowMs) -> scope.launch {
                                    repository.buildCatchUpPlaybackRequest(channel.channelKey, prog)?.let(onPlayRequest)
                                }
                                prog.endMs > nowMs -> onPlayLive(channel.channelKey)
                            }
                        },
                    )
                }
            }
        }
    }
}

private fun widthFor(durationMs: Long): Dp = DP_PER_HOUR * (durationMs.toFloat() / HOUR_MS)

private fun canReplay(channel: GuideChannelModel, prog: GuideProgrammeModel, nowMs: Long): Boolean =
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
            text = "${channel.name} · ${timeRange(prog)}" + when {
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
private fun TimeRuler(windowStartMs: Long, windowEndMs: Long, totalWidth: Dp, hScroll: ScrollState) {
    val colors = SlateTheme.colors
    val type = SlateTheme.typography
    Row(modifier = Modifier.fillMaxWidth().padding(start = SlateSpace.s36, bottom = SlateSpace.s6)) {
        Spacer(Modifier.width(CHANNEL_COLUMN_WIDTH + SlateSpace.s8))
        Row(modifier = Modifier.horizontalScroll(hScroll, enabled = false).width(totalWidth)) {
            var t = windowStartMs
            while (t < windowEndMs) {
                Text(
                    text = clock(t),
                    style = type.techReadout,
                    color = colors.inkMuted,
                    modifier = Modifier.width(widthFor(SLOT_MS)),
                )
                t += SLOT_MS
            }
        }
    }
}

@Composable
private fun GuideRow(
    nowCellRequester: FocusRequester?,
    channel: GuideChannelModel,
    programmes: List<GuideProgrammeModel>?,
    windowStartMs: Long,
    windowEndMs: Long,
    totalWidth: Dp,
    nowMs: Long,
    hScroll: ScrollState,
    onFocus: (GuideProgrammeModel) -> Unit,
    onSelect: (GuideProgrammeModel) -> Unit,
) {
    val colors = SlateTheme.colors
    val type = SlateTheme.typography
    Row(
        modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT).padding(start = SlateSpace.s36),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .width(CHANNEL_COLUMN_WIDTH)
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
                text = listOfNotNull(
                    channel.channelNum.takeIf { it > 0 }?.toString(),
                    "Replay ${channel.catchUpDays}d".takeIf { channel.catchUpDays > 0 },
                ).joinToString(" · "),
                style = type.techReadout,
                color = colors.inkMuted,
            )
        }
        Spacer(Modifier.width(SlateSpace.s8))
        Row(
            modifier = Modifier
                .horizontalScroll(hScroll)
                .width(totalWidth)
                .focusGroup(),
        ) {
            if (programmes == null) return@Row
            var cursor = windowStartMs
            for (prog in programmes) {
                val start = maxOf(prog.startMs, windowStartMs, cursor)
                val end = minOf(prog.endMs, windowEndMs)
                if (end <= start) continue
                if (start > cursor) Spacer(Modifier.width(widthFor(start - cursor)))
                val isNow = prog.startMs <= nowMs && prog.endMs > nowMs
                ProgrammeCell(
                    modifier = if (isNow && nowCellRequester != null) Modifier.focusRequester(nowCellRequester) else Modifier,
                    prog = prog,
                    width = widthFor(end - start),
                    isNow = isNow,
                    isPast = prog.endMs <= nowMs,
                    replayable = prog.endMs <= nowMs && canReplay(channel, prog, nowMs),
                    onFocus = { onFocus(prog) },
                    onClick = { onSelect(prog) },
                )
                cursor = end
            }
        }
    }
}

@Composable
private fun ProgrammeCell(
    modifier: Modifier,
    prog: GuideProgrammeModel,
    width: Dp,
    isNow: Boolean,
    isPast: Boolean,
    replayable: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = SlateTheme.colors
    val type = SlateTheme.typography
    SlateFocusableCard(
        onClick = onClick,
        modifier = modifier
            .width(width)
            .height(ROW_HEIGHT)
            .padding(end = SlateSpace.s2)
            .alpha(if (isPast && !replayable) 0.45f else 1f),
        containerColor = if (isNow) colors.cardElevated else colors.card,
        focusScale = 1f,
        onFocusChanged = { if (it) onFocus() },
    ) {
        Column(modifier = Modifier.padding(horizontal = SlateSpace.s10, vertical = SlateSpace.s6)) {
            Text(text = prog.title, style = type.cardTitle, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = (if (replayable) "↺ " else "") + timeRange(prog),
                style = type.techReadout,
                color = if (isNow) colors.stateLive else colors.inkMuted,
                maxLines = 1,
            )
        }
    }
}

private fun clock(ms: Long): String = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(ms))

private fun timeRange(prog: GuideProgrammeModel): String = "${clock(prog.startMs)} – ${clock(prog.endMs)}"
