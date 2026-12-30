package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.cardShelfOf
import com.slate.tv.ui.components.displayRowTitle
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.screens.LibraryGroups
import com.slate.tv.ui.theme.SlateSpace
import kotlin.coroutines.cancellation.CancellationException

@Immutable
data class SavedShelf(val group: LibrarySubTab, val row: ShelfRowModel)

sealed interface SavedState {
    data object Loading : SavedState
    data object Failed : SavedState
    data class Ready(val shelves: List<SavedShelf>) : SavedState
}

/** Continue watching, saved titles (reminders among them), favourite channels and history, as on TV. */
suspend fun loadSaved(repository: SlateRepositoryContract): SavedState = try {
    SavedState.Ready(
        LibraryGroups.flatMap { group ->
            repository.buildLibraryFeed(group)
                .filter { it.vodItems.isNotEmpty() || it.liveItems.isNotEmpty() }
                .map { SavedShelf(group, it) }
        },
    )
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    SavedState.Failed
}

@Composable
fun TouchLibrarySaved(
    state: SavedState,
    onOpen: (String) -> Unit,
    onResume: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        SavedState.Loading -> TouchLoading(modifier)
        SavedState.Failed -> TouchEmptyState(
            title = "Couldn't load your library",
            body = "Your saved titles are still on this device.",
            modifier = modifier,
            actionLabel = "Try again",
            onAction = onRetry,
        )
        is SavedState.Ready -> if (state.shelves.isEmpty()) {
            TouchEmptyState(
                title = "Nothing saved yet",
                body = "What you start, save or mark as a favorite channel shows up here.",
                modifier = modifier,
            )
        } else {
            LazyColumn(modifier, contentPadding = PaddingValues(bottom = SlateSpace.s24)) {
                state.shelves.forEach { shelf ->
                    val row = shelf.row
                    val id = "${shelf.group}:${row.id}"
                    if (row.liveItems.isNotEmpty()) {
                        item(key = id) {
                            TouchSectionHeading(displayRowTitle(row.title), count = formatCount(row.liveItems.size))
                        }
                        items(row.liveItems, key = { "$id:${it.channelKey}" }) { channel ->
                            TouchChannelRow(channel, onClick = { onPlayLive(channel.channelKey) })
                        }
                    } else {
                        item(key = id) {
                            val resumes = shelf.group == LibrarySubTab.CONTINUE
                            val cardShelf = cardShelfOf(row, resumes)
                            TouchShelf(displayRowTitle(row.title), count = formatCount(row.vodItems.size)) {
                                items(row.vodItems, key = { it.itemKey }) { card ->
                                    TouchPoster(
                                        card = card,
                                        onClick = { if (resumes) onResume(card.itemKey) else onOpen(card.itemKey) },
                                        caption = card.title,
                                        subcaption = card.dateLabel.ifBlank { card.episodeLabel }.ifBlank { null },
                                        shelf = cardShelf,
                                        onlyCard = row.vodItems.size == 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
