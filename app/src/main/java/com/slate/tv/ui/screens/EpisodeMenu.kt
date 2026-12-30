package com.slate.tv.ui.screens

import androidx.compose.runtime.Composable
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.ui.components.ActionMenu
import com.slate.tv.ui.components.MenuAction

/**
 * What marking an episode would do, named so it says so. History keeps how far a series has been watched,
 * so marking one episode also settles the ones around it.
 */
internal fun watchedLabel(episode: EpisodeModel, inOrder: List<EpisodeModel>): String {
    val index = inOrder.indexOfFirst { it.episodeId == episode.episodeId }
    return when {
        episode.completed -> if (inOrder.drop(index + 1).any { it.completed || it.progressFraction > 0f }) {
            "Mark as not watched from here"
        } else {
            "Mark as not watched"
        }
        inOrder.take(index.coerceAtLeast(0)).all { it.completed } -> "Mark as watched"
        else -> "Mark all up to here as watched"
    }
}

@Composable
internal fun EpisodeMenu(
    episode: EpisodeModel,
    inOrder: List<EpisodeModel>,
    onPlay: () -> Unit,
    onSetWatched: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    downloadActions: List<MenuAction> = emptyList(),
) {
    ActionMenu(
        title = "S${episode.seasonNumber} E${episode.episodeNumber} · ${episode.title}",
        actions = episodeActions(episode, inOrder, onPlay, onSetWatched, downloadActions),
        onDismiss = onDismiss,
    )
}

/** The rows of an episode's menu. */
internal fun episodeActions(
    episode: EpisodeModel,
    inOrder: List<EpisodeModel>,
    onPlay: () -> Unit,
    onSetWatched: (Boolean) -> Unit,
    downloadActions: List<MenuAction>,
): List<MenuAction> = listOf(
    MenuAction("Play", onChoose = onPlay),
    MenuAction(watchedLabel(episode, inOrder)) { onSetWatched(!episode.completed) },
) + downloadActions
