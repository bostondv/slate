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
 * The cells of a row worth composing: those on or near screen, those focus may be sent to ([keep]),
 * and one neighbour of each so D-pad Left and Right always have somewhere to go.
 */
internal fun cellsToCompose(
    starts: List<Long>,
    ends: List<Long>,
    fromMs: Long,
    toMs: Long,
    keep: List<Int>,
): Set<Int> {
    val wanted = starts.indices.filter { ends[it] > fromMs && starts[it] < toMs } + keep.filter { it >= 0 }
    return wanted.flatMapTo(mutableSetOf()) { listOf(it - 1, it, it + 1) }
        .filterTo(mutableSetOf()) { it in starts.indices }
}
