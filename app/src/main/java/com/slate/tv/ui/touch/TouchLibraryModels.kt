package com.slate.tv.ui.touch

import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.DownloadPause
import com.slate.tv.data.download.DownloadState
import com.slate.tv.data.download.downloadChoices
import com.slate.tv.data.download.downloadPause
import com.slate.tv.data.download.downloadState
import com.slate.tv.domain.DvrFormatting

/*
 * What the touch Library decides, without Compose.
 */

/**
 * The one button at the end of a queued download's row. A download that restarts by itself (waiting for Wi-Fi,
 * paused while playing) offers to cancel; its sheet still has Pause.
 */
fun queueButton(row: DownloadEntity): DownloadChoice? {
    val restartsItself = row.downloadState == DownloadState.PAUSED && row.downloadPause in
        setOf(DownloadPause.WAITING_FOR_WIFI, DownloadPause.NO_NETWORK, DownloadPause.IN_USE, DownloadPause.PREMIUM)
    return if (restartsItself) DownloadChoice.CANCEL else downloadChoices(row).firstOrNull()
}

/** One row of "Ready to watch": a film or lone episode, or the saved episodes of one series. */
data class ReadyGroup(val itemKey: String, val rows: List<DownloadEntity>) {
    val isSeries: Boolean get() = rows.size > 1
    val key: String get() = if (isSeries) "series:$itemKey" else "dl:${rows.single().id}"

    /** What the row's play button plays: the one part watched, else the first. */
    val next: DownloadEntity get() = rows.firstOrNull { it.positionMs > 0L } ?: rows.first()
}

/** [finished] downloads, a series' episodes together and in order. */
fun readyGroups(finished: List<DownloadEntity>): List<ReadyGroup> =
    finished.groupBy { if (it.episodeId.isBlank()) "id:${it.id}" else it.itemKey }
        .values
        .map { rows ->
            ReadyGroup(rows.first().itemKey, rows.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber })))
        }

/** "S2 E3 – E4 · 2 episodes · 1.9 GB" */
fun seriesCaption(rows: List<DownloadEntity>): String {
    val first = rows.first()
    val last = rows.last()
    val span = when {
        first.seasonNumber <= 0 || first.episodeNumber <= 0 -> null
        first.seasonNumber == last.seasonNumber -> "S${first.seasonNumber} E${first.episodeNumber} – E${last.episodeNumber}"
        else -> "S${first.seasonNumber} – S${last.seasonNumber}"
    }
    val bytes = rows.sumOf { it.bytesDownloaded }
    return listOfNotNull(
        span,
        "${rows.size} episodes",
        DvrFormatting.formatBytes(bytes).takeIf { bytes > 0L },
    ).joinToString(" · ")
}

/** Asked once, when something first saves; Android 13 and later only. */
fun shouldAskForNotifications(sdk: Int, granted: Boolean, askedBefore: Boolean, saving: Boolean): Boolean =
    saving && sdk >= 33 && !granted && !askedBefore
