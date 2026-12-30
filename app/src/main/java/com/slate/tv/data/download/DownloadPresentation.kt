package com.slate.tv.data.download

import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.domain.EpisodeModel

/** What a download's row in the UI says and offers. No Compose here, so it is tested as plain Kotlin. */
enum class DownloadChoice(val label: String) {
    DOWNLOAD("Download"),
    PAUSE("Pause"),
    RESUME("Resume"),
    RETRY("Retry"),
    CANCEL("Cancel download"),
    DELETE("Delete download"),
    ;

    /** Fetching more of a file needs Premium; managing what is already here never does. */
    val needsPremium: Boolean get() = this == DOWNLOAD || this == RESUME || this == RETRY
}

/** The mark on a tile. */
enum class DownloadBadge { DOWNLOADED, DOWNLOADING, PAUSED, FAILED }

/** [fraction] is 0 when there is no line to draw. */
data class TileMark(val badge: DownloadBadge, val fraction: Float, val status: String)

/** How much of the file is here, or null while its size is unknown. */
val DownloadEntity.fraction: Float?
    get() = if (totalBytes > 0) (bytesDownloaded.toFloat() / totalBytes).coerceIn(0f, 1f) else null

private val DownloadEntity.percent: Int? get() = fraction?.let { (it * 100).toInt() }

/** The state in words, as the button, the episode row and the caption line name it. */
fun downloadStatus(row: DownloadEntity): String = when (row.downloadState) {
    DownloadState.QUEUED -> "Queued"
    DownloadState.DOWNLOADING -> row.percent?.let { "Downloading $it%" } ?: "Downloading"
    DownloadState.DOWNLOADED -> "Downloaded"
    DownloadState.FAILED -> "Failed"
    DownloadState.PAUSED -> when (row.downloadPause) {
        DownloadPause.IN_USE -> "Paused while playing"
        DownloadPause.WAITING_FOR_WIFI -> "Paused · waiting for Wi-Fi"
        DownloadPause.NO_NETWORK -> "Paused · no network"
        DownloadPause.STORAGE_FULL -> "Paused · storage full"
        DownloadPause.STORAGE_UNAVAILABLE -> "Paused · drive not connected"
        DownloadPause.PREMIUM -> "Paused · needs Premium"
        DownloadPause.USER, null -> "Paused"
    }
}

/** Only what applies to [row]; null is a title that isn't downloaded. */
fun downloadChoices(row: DownloadEntity?): List<DownloadChoice> = when (row?.downloadState) {
    null -> listOf(DownloadChoice.DOWNLOAD)
    DownloadState.QUEUED, DownloadState.DOWNLOADING -> listOf(DownloadChoice.PAUSE, DownloadChoice.CANCEL)
    DownloadState.PAUSED -> when (row.downloadPause) {
        DownloadPause.USER, DownloadPause.STORAGE_FULL, DownloadPause.STORAGE_UNAVAILABLE, null ->
            listOf(DownloadChoice.RESUME, DownloadChoice.CANCEL)
        // It restarts by itself; pausing keeps it from doing so
        else -> listOf(DownloadChoice.PAUSE, DownloadChoice.CANCEL)
    }
    DownloadState.FAILED -> listOf(DownloadChoice.RETRY, DownloadChoice.CANCEL)
    DownloadState.DOWNLOADED -> listOf(DownloadChoice.DELETE)
}

/**
 * One mark for a title's downloads: a film's one row, or a series' episodes. Trouble shows first, then what
 * is moving, then what is waiting.
 */
fun tileMark(rows: List<DownloadEntity>): TileMark? {
    fun first(state: DownloadState) = rows.firstOrNull { it.downloadState == state }
    val row = first(DownloadState.FAILED)
        ?: first(DownloadState.DOWNLOADING)
        ?: first(DownloadState.PAUSED)
        ?: first(DownloadState.QUEUED)
        ?: first(DownloadState.DOWNLOADED)
        ?: return null
    val badge = when (row.downloadState) {
        DownloadState.FAILED -> DownloadBadge.FAILED
        DownloadState.PAUSED -> DownloadBadge.PAUSED
        DownloadState.DOWNLOADED -> DownloadBadge.DOWNLOADED
        DownloadState.QUEUED, DownloadState.DOWNLOADING -> DownloadBadge.DOWNLOADING
    }
    val line = badge == DownloadBadge.DOWNLOADING || badge == DownloadBadge.PAUSED
    // Whole percents, so a tile only redraws when what it shows changes
    val fraction = if (line) (row.percent ?: 0) / 100f else 0f
    return TileMark(badge, fraction, downloadStatus(row))
}

/**
 * The next [count] unwatched episodes, from the one to watch next. Specials are only taken when the show is
 * resumed inside them.
 */
fun nextUnwatched(seasons: Map<Int, List<EpisodeModel>>, resumeEpisodeId: String, count: Int = 3): List<EpisodeModel> {
    val all = seasons.entries.sortedBy { it.key }.flatMap { it.value.sortedBy { episode -> episode.episodeNumber } }
    val resume = all.indexOfFirst { it.episodeId == resumeEpisodeId }
    val from = if (resume >= 0) all.drop(resume) else all.filter { it.seasonNumber > 0 }
    return from.filterNot { it.completed }.take(count)
}
