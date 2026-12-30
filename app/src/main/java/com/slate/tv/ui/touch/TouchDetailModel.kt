package com.slate.tv.ui.touch

import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadState
import com.slate.tv.data.download.downloadState
import com.slate.tv.data.download.downloadStatus
import com.slate.tv.domain.EpisodeModel

private val Minutes = Regex("""^(\d+)\s*(?:m|min)?$""")

/** The line under an episode's name: watched, the time left or its length, and where its download is. */
internal fun episodeLine(episode: EpisodeModel, download: DownloadEntity?): String {
    val length = Minutes.matchEntire(episode.durationLabel.trim())?.groupValues?.get(1)?.toIntOrNull()
    val watched = when {
        episode.completed -> "Watched"
        episode.progressFraction > 0f && length != null ->
            "${(length * (1f - episode.progressFraction)).toInt().coerceAtLeast(1)}m left"
        else -> episode.durationLabel
    }
    val saving = download?.takeIf { it.downloadState != DownloadState.DOWNLOADED }?.let(::downloadStatus).orEmpty()
    return listOf(watched, saving).filter { it.isNotBlank() }.joinToString(" · ")
}

/** The name under a film's download icon. */
internal fun downloadActionLabel(row: DownloadEntity?): String = when (row?.downloadState) {
    null -> "Download"
    DownloadState.QUEUED -> "Queued"
    DownloadState.DOWNLOADING -> "Downloading"
    DownloadState.DOWNLOADED -> "Downloaded"
    DownloadState.FAILED -> "Retry"
    DownloadState.PAUSED -> "Paused"
}
