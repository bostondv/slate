package com.slate.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadBadge
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.download.EnqueueResult
import com.slate.tv.data.download.TileMark
import com.slate.tv.data.download.downloadChoices
import com.slate.tv.data.download.tileMark
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The downloads as screens see them: what each title's state is, and the actions on it. Provided only in
 * builds that save streams; without it nothing about downloads shows.
 */
@Stable
class DownloadsUi(
    private val repository: DownloadRepository,
    /** Outlives the screens: a chosen action runs after its menu has closed. */
    private val scope: CoroutineScope,
) {
    var rows by mutableStateOf<List<DownloadEntity>>(emptyList())
    var premium by mutableStateOf(false)

    /** False for a Kids profile without Premium, which is never sold to: nothing is offered then. */
    var canOffer by mutableStateOf(false)
    var onLocked: () -> Unit = {}
    var onMessage: (String) -> Unit = {}

    private val byItem by derivedStateOf { rows.groupBy { it.itemKey } }

    fun rowsFor(itemKey: String): List<DownloadEntity> = byItem[itemKey].orEmpty()

    /** [episodeId] "" for a film. */
    fun row(itemKey: String, episodeId: String = ""): DownloadEntity? =
        rowsFor(itemKey).firstOrNull { it.episodeId == episodeId }

    /** What to offer for one film or episode. */
    fun choices(row: DownloadEntity?): List<DownloadChoice> =
        downloadChoices(row).filter { premium || canOffer || it in LAPSED }

    /** Downloading says it needs Premium, as recording does in the Live TV menu. */
    fun label(choice: DownloadChoice): String =
        if (choice == DownloadChoice.DOWNLOAD && !premium) "${choice.label} · Premium" else choice.label

    suspend fun sizeOf(itemKey: String, sourceIndex: Int): Long? = repository.sizeOf(itemKey, sourceIndex)

    fun perform(choice: DownloadChoice, itemKey: String, episode: EpisodeModel? = null, sourceIndex: Int = 0) {
        val id = row(itemKey, episode?.episodeId.orEmpty())?.id
        when (choice) {
            DownloadChoice.DOWNLOAD -> download(itemKey, listOf(episode), sourceIndex)
            DownloadChoice.PAUSE -> id?.let { scope.launch { repository.pause(it) } }
            DownloadChoice.RESUME, DownloadChoice.RETRY -> id?.let { resume(listOf(it)) }
            DownloadChoice.CANCEL, DownloadChoice.DELETE -> id?.let { scope.launch { repository.delete(it) } }
        }
    }

    /** The same choice for every episode of a series it applies to. */
    fun performOnAll(choice: DownloadChoice, itemKey: String) {
        val applies = rowsFor(itemKey).filter { choice in downloadChoices(it) }.map { it.id }
        when (choice) {
            DownloadChoice.RESUME, DownloadChoice.RETRY -> resume(applies)
            DownloadChoice.PAUSE -> scope.launch { applies.forEach { repository.pause(it) } }
            DownloadChoice.CANCEL, DownloadChoice.DELETE -> scope.launch { applies.forEach { repository.delete(it) } }
            DownloadChoice.DOWNLOAD -> Unit
        }
    }

    /** Queues a film (a single null), or episodes. Ones already in the queue are left as they are. */
    fun download(itemKey: String, episodes: List<EpisodeModel?>, sourceIndex: Int = 0) {
        if (!premium) return onLocked()
        if (episodes.isEmpty()) return onMessage("Nothing left to download")
        scope.launch {
            var queued = 0
            for (episode in episodes) {
                when (repository.enqueue(itemKey, episode, sourceIndex)) {
                    EnqueueResult.QUEUED -> queued++
                    EnqueueResult.NOT_PREMIUM -> return@launch onLocked()
                    EnqueueResult.UNAVAILABLE -> Unit
                }
            }
            if (queued == 0) onMessage("This title can't be downloaded")
        }
    }

    private fun resume(ids: List<Long>) {
        if (!premium) return onLocked()
        scope.launch { ids.forEach { repository.resume(it) } }
    }

    private companion object {
        /** What stays possible after Premium lapses: managing what is already there. */
        val LAPSED = setOf(DownloadChoice.PAUSE, DownloadChoice.CANCEL, DownloadChoice.DELETE)
    }
}

val LocalDownloads = staticCompositionLocalOf<DownloadsUi?> { null }

/** A title's mark, read so that only the tile whose mark changes recomposes. */
@Composable
fun rememberTileMark(itemKey: String): TileMark? {
    val downloads = LocalDownloads.current ?: return null
    val mark by remember(downloads, itemKey) { derivedStateOf { tileMark(downloads.rowsFor(itemKey)) } }
    return mark
}

/** The one small mark a tile carries, bottom right. */
@Immutable
private data class BadgeLook(val icon: androidx.compose.ui.graphics.vector.ImageVector, val tint: Color)

@Composable
fun DownloadBadgeMark(mark: TileMark, modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    val look = when (mark.badge) {
        DownloadBadge.DOWNLOADED -> BadgeLook(Icons.Rounded.Check, colors.inkPrimary)
        DownloadBadge.DOWNLOADING -> BadgeLook(Icons.Rounded.ArrowDownward, colors.inkPrimary)
        DownloadBadge.PAUSED -> BadgeLook(Icons.Rounded.Pause, colors.inkPrimary)
        DownloadBadge.FAILED -> BadgeLook(Icons.Rounded.PriorityHigh, colors.stateLive)
    }
    Box(
        modifier = modifier
            .padding(SlateSpace.s8)
            .size(20.dp)
            .background(colors.canvas.copy(alpha = 0.86f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(look.icon, contentDescription = mark.status, tint = look.tint, modifier = Modifier.size(14.dp))
    }
}

/** The bar beside or under a download's words. */
@Composable
fun DownloadBar(fraction: Float, fill: Color, track: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .width(120.dp)
            .height(3.dp)
            .drawBehind {
                drawRect(track)
                drawRect(fill, Offset.Zero, Size(size.width * fraction.coerceIn(0f, 1f), size.height))
            },
    )
}
