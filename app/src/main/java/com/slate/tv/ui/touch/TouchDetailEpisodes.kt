package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.DownloadState
import com.slate.tv.data.download.downloadState
import com.slate.tv.data.download.downloadStatus
import com.slate.tv.data.download.fraction
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.ui.components.DownloadsUi
import com.slate.tv.ui.components.progressLine
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** Season tabs, with room beside or under them for the season's downloads. */
@Composable
internal fun TouchSeasonTabs(seasons: List<Int>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    TouchTabs(
        labels = seasons.map { if (it == 0) "Specials" else "Season $it" },
        selectedIndex = seasons.indexOf(selected).coerceAtLeast(0),
        onSelect = { onSelect(seasons[it]) },
        plain = true,
        modifier = modifier,
    )
}

/**
 * An episode: tap plays (a failed download is retried instead, as on the TV), holding opens its menu, and
 * the mark at the right is its download.
 */
@Composable
internal fun TouchEpisodeRow(
    episode: EpisodeModel,
    download: DownloadEntity?,
    downloads: DownloadsUi?,
    itemKey: String,
    sourceIndex: Int,
    onPlay: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val tablet = LocalFormFactor.current == FormFactor.TABLET
    fun retry() {
        downloads?.perform(DownloadChoice.RETRY, itemKey, episode, sourceIndex)
    }
    Row(
        modifier = modifier.fillMaxWidth().padding(start = touchEdge(), end = SlateSpace.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .touchClickable(onHold = onMenu) {
                    if (download?.downloadState == DownloadState.FAILED) retry() else onPlay()
                }
                .heightIn(min = 88.dp)
                .padding(vertical = SlateSpace.s8),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
        ) {
            Box(
                Modifier
                    .width(if (tablet) 160.dp else 128.dp)
                    .aspectRatio(16f / 9f)
                    .clip(SlateShapes.md)
                    .progressLine(
                        if (episode.completed) 1f else episode.progressFraction,
                        colors.inkPrimary,
                        colors.canvas.copy(alpha = 0.7f),
                        height = 4.dp,
                    ),
            ) {
                TouchArtwork(episode.stillUrl, "E${episode.episodeNumber}", Modifier.fillMaxSize(), widthPx = 320, heightPx = 180)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "${episode.episodeNumber}. ${episode.title}",
                    style = TouchType.rowTitle,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val line = episodeLine(episode, download)
                if (line.isNotBlank()) {
                    Text(
                        line,
                        style = TouchType.meta,
                        color = if (download?.downloadState == DownloadState.FAILED) colors.stateLive else colors.inkSecondary,
                        maxLines = 2,
                    )
                }
            }
        }
        if (downloads != null) EpisodeDownloadMark(episode, download, downloads, itemKey, sourceIndex, onMenu, ::retry)
    }
}

@Composable
private fun EpisodeDownloadMark(
    episode: EpisodeModel,
    download: DownloadEntity?,
    downloads: DownloadsUi,
    itemKey: String,
    sourceIndex: Int,
    onMenu: () -> Unit,
    onRetry: () -> Unit,
) {
    val colors = SlateTheme.colors
    val name = "episode ${episode.episodeNumber}"
    when (download?.downloadState) {
        null -> if (downloads.premium || downloads.canOffer) {
            TouchIconButton(
                if (downloads.premium) Icons.Rounded.ArrowDownward else Icons.Outlined.Lock,
                if (downloads.premium) "Download $name" else "Download $name, needs Premium",
                { downloads.perform(DownloadChoice.DOWNLOAD, itemKey, episode, sourceIndex) },
                tint = colors.inkSecondary,
            )
        }
        DownloadState.DOWNLOADED -> TouchIconButton(Icons.Outlined.CheckCircle, "Downloaded, $name", onMenu)
        DownloadState.FAILED -> TouchIconButton(Icons.Rounded.PriorityHigh, "Retry download, $name", onRetry, tint = colors.stateLive)
        DownloadState.PAUSED -> TouchIconButton(Icons.Rounded.Pause, "${downloadStatus(download)}, $name", onMenu)
        DownloadState.QUEUED, DownloadState.DOWNLOADING -> Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .touchClickable(onClick = onMenu)
                .semantics(mergeDescendants = true) { contentDescription = "${downloadStatus(download)}, $name" },
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                progress = { download.fraction ?: 0f },
                modifier = Modifier.size(26.dp),
                color = colors.inkPrimary,
                trackColor = colors.hairlineRail,
                strokeWidth = 2.5.dp,
            )
            Icon(Icons.Rounded.Pause, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(12.dp))
        }
    }
}
