package com.slate.tv.ui.screens

import com.slate.tv.domain.GuideProgrammeModel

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
