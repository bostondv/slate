package com.slate.tv.data.download

import com.slate.tv.data.db.DownloadEntity

enum class DownloadState { QUEUED, DOWNLOADING, PAUSED, FAILED, DOWNLOADED }

enum class DownloadPause {
    USER,

    /** Playback or a recording has the source's connections. */
    IN_USE,
    WAITING_FOR_WIFI,
    NO_NETWORK,
    STORAGE_FULL,
    STORAGE_UNAVAILABLE,
    PREMIUM,
}

/** [WIFI] stands for Wi-Fi and wired networks alike. */
enum class DownloadNetwork { NONE, WIFI, CELLULAR }

/** Everything outside the queue that decides what may transfer. */
data class DownloadConditions(
    val premium: Boolean = false,
    val network: DownloadNetwork = DownloadNetwork.NONE,
    val wifiOnly: Boolean = true,
    /** The source of each recording in progress; one entry takes one connection. */
    val recording: List<Long> = emptyList(),
)

val DownloadEntity.downloadState: DownloadState
    get() = DownloadState.entries.firstOrNull { it.name == state } ?: DownloadState.FAILED

val DownloadEntity.downloadPause: DownloadPause?
    get() = DownloadPause.entries.firstOrNull { it.name == pauseReason }

/** Parked until the viewer (or freed space) asks again; everything else restarts by itself. */
private val PARKED = setOf(DownloadPause.USER, DownloadPause.STORAGE_FULL, DownloadPause.STORAGE_UNAVAILABLE)

val DownloadEntity.wantsToRun: Boolean
    get() = when (downloadState) {
        DownloadState.QUEUED, DownloadState.DOWNLOADING -> true
        DownloadState.PAUSED -> downloadPause !in PARKED
        DownloadState.FAILED, DownloadState.DOWNLOADED -> false
    }

data class DownloadPlan(
    val run: Set<Long>,
    /** Rows that wait, with why; a null reason is plainly queued. */
    val hold: Map<Long, DownloadPause?>,
)

object DownloadPlanner {
    /**
     * Fills each source's connections oldest first, keeping what already runs. [busy] holds one entry per
     * connection playback or recording has, which always comes before a download.
     */
    fun plan(
        rows: List<DownloadEntity>,
        running: Set<Long>,
        limits: Map<Long, Int>,
        busy: List<Long>,
        conditions: DownloadConditions,
    ): DownloadPlan {
        val blocked = when {
            !conditions.premium -> DownloadPause.PREMIUM
            conditions.network == DownloadNetwork.NONE -> DownloadPause.NO_NETWORK
            conditions.wifiOnly && conditions.network != DownloadNetwork.WIFI -> DownloadPause.WAITING_FOR_WIFI
            else -> null
        }
        val wanted = rows.filter { it.wantsToRun }
        if (blocked != null) return DownloadPlan(emptySet(), wanted.associate { it.id to blocked })

        val used = busy.groupingBy { it }.eachCount()
        val taken = HashMap<Long, Int>()
        val run = LinkedHashSet<Long>()
        val hold = LinkedHashMap<Long, DownloadPause?>()
        for (row in wanted.sortedBy { if (it.id in running) 0 else 1 }) {
            val limit = (limits[row.playlistId] ?: 1).coerceAtLeast(1)
            val free = limit - (used[row.playlistId] ?: 0)
            val count = taken[row.playlistId] ?: 0
            if (count < free) {
                run += row.id
                taken[row.playlistId] = count + 1
            } else {
                hold[row.id] = if (free <= 0) DownloadPause.IN_USE else null
            }
        }
        return DownloadPlan(run, hold)
    }
}
