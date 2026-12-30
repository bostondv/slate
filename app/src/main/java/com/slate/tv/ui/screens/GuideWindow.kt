package com.slate.tv.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.HeldScroll
import kotlinx.coroutines.flow.distinctUntilChanged

private const val DAY_MS = 24L * 60L * 60_000L

/** Always reachable, so a stale guide can still be read back through. */
private const val MIN_PAST_MS = 6L * 60L * 60_000L

/** The XMLTV sync keeps three days of past shows for catch-up channels, and a sync may be a day old. */
private const val MAX_PAST_MS = 4L * DAY_MS

/** How far before now the guide scrolls, given the catch-up days of each channel in it. */
internal fun guidePastMs(catchUpDays: List<Int>): Long =
    ((catchUpDays.maxOrNull() ?: 0) * DAY_MS).coerceIn(MIN_PAST_MS, MAX_PAST_MS)

/** A row drops finished shows that fall outside its own channel's catch-up window. */
internal fun inChannelPast(prog: GuideProgrammeModel, catchUpDays: Int, nowMs: Long): Boolean =
    catchUpDays <= 0 || prog.endMs > nowMs || prog.startMs >= nowMs - catchUpDays * DAY_MS

/**
 * The cells of a row worth composing: those on or near screen, and those focus may be sent to ([keep])
 * with one neighbour each, so D-pad Left and Right always have somewhere to go. Every cell more makes a
 * new row slower to lay out, which is what a held Up or Down waits for.
 */
internal fun cellsToCompose(
    starts: List<Long>,
    ends: List<Long>,
    fromMs: Long,
    toMs: Long,
    keep: List<Int>,
): Set<Int> {
    val near = starts.indices.filterTo(mutableSetOf()) { ends[it] > fromMs && starts[it] < toMs }
    return keep.filter { it >= 0 }.flatMap { listOf(it - 1, it, it + 1) }
        .filterTo(near) { it in starts.indices }
}

/** Rows on screen take turns, one lane each, so a sideways move never rebuilds them all in the same frame. */
internal const val GUIDE_LANES = 8

/**
 * The stretch of the timeline, in pixels, that a row composes: the viewport plus a quarter of one more.
 * It moves on a quarter of a viewport at a time, each [lane] at its own scroll position.
 */
internal fun composedStretch(scrollPx: Int, viewportPx: Int, lane: Int): Pair<Int, Int> {
    val step = (viewportPx + 3) / 4
    val offset = step * (lane % GUIDE_LANES) / GUIDE_LANES
    val from = (scrollPx + offset) / step * step - offset
    return from to from + 5 * step
}

/** How far ahead the guide scrolls. */
internal const val GUIDE_FUTURE_HOURS = 12L

private const val PREFETCH_ROWS = 20

/**
 * Loads guide rows a page at a time as the list scrolls: the page in view, then the ones either side of it.
 * [firstVisible] is read in a snapshot. Runs until cancelled.
 */
internal suspend fun loadGuideRows(
    repository: SlateRepositoryContract,
    rows: List<GuideChannelModel>,
    firstVisible: () -> Int,
    fromMs: Long,
    toMs: Long,
    onLoaded: (Map<String, List<GuideProgrammeModel>>) -> Unit,
) {
    val fresh = mutableSetOf<String>()
    snapshotFlow { firstVisible() / PREFETCH_ROWS }
        .distinctUntilChanged()
        .collect { page ->
            for (wanted in listOf(page, page + 1, page - 1)) {
                if (wanted < 0) continue
                val ids = rows.asSequence().drop(wanted * PREFETCH_ROWS).take(PREFETCH_ROWS)
                    .map { it.epgChannelId }.filter { it !in fresh }.toList()
                if (ids.isEmpty()) continue
                val loaded = repository.getGuideProgrammes(ids, fromMs, toMs)
                onLoaded(ids.associateWith { loaded[it].orEmpty() })
                fresh.addAll(ids)
            }
        }
}

/** A programme as a row draws it: clipped to the window and to the programme before it. */
internal data class GuideSlot(
    val prog: GuideProgrammeModel,
    val startMs: Long,
    val endMs: Long,
)

internal fun guideSlots(
    programmes: List<GuideProgrammeModel>?,
    windowStartMs: Long,
    windowEndMs: Long,
    catchUpDays: Int,
    nowMs: Long,
): List<GuideSlot> = if (programmes == null) {
    emptyList()
} else {
    buildList {
        var cursor = windowStartMs
        for (prog in programmes) {
            if (!inChannelPast(prog, catchUpDays, nowMs)) continue
            val start = maxOf(prog.startMs, windowStartMs, cursor)
            val end = minOf(prog.endMs, windowEndMs)
            if (end <= start) continue
            add(GuideSlot(prog = prog, startMs = start, endMs = end))
            cursor = end
        }
    }
}

/**
 * Keeps a programme's title and time at the visible left edge when its cell starts before it. Derived, so that
 * a scroll touches only the cells crossing that edge. While it moves, their text keeps its width and the cell
 * clips it: laying out every row's title again on each frame is what made sideways moves stutter.
 */
internal fun Modifier.stickyCellStart(hScroll: ScrollState, cellStartPx: Int, widthPx: Int): Modifier = composed {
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
    layout { measurable, constraints ->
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
}
