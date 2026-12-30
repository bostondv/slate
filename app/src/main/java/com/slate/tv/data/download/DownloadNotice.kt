package com.slate.tv.data.download

import com.slate.tv.data.db.DownloadEntity

/** What the download notification says. [id] is the download its Cancel action removes. */
data class DownloadNotice(val id: Long?, val title: String, val text: String, val percent: Int?)

/** The transfer under way, else the first one still waiting, and how many follow it. */
fun downloadNotice(rows: List<DownloadEntity>): DownloadNotice {
    val wanting = rows.filter { it.wantsToRun && it.downloadPause != DownloadPause.PREMIUM }
    val current = wanting.firstOrNull { it.downloadState == DownloadState.DOWNLOADING } ?: wanting.firstOrNull()
        ?: return DownloadNotice(null, "Downloading", "", null)
    val percent = current.fraction?.let { (it * 100).toInt() }
    val episode = "S${current.seasonNumber} E${current.episodeNumber}"
        .takeIf { current.episodeId.isNotBlank() && current.seasonNumber > 0 && current.episodeNumber > 0 }
    val more = (wanting.size - 1).takeIf { it > 0 }?.let { "$it more queued" }
    return DownloadNotice(
        id = current.id,
        title = current.title,
        text = listOfNotNull(episode, downloadStatus(current), more).joinToString(" · "),
        percent = percent.takeIf { current.downloadState == DownloadState.DOWNLOADING },
    )
}
