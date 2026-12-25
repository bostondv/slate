package com.slate.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.CalmScroll
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import kotlinx.coroutines.delay

/** The order of the Library's groups. */
private val LibraryGroups = listOf(
    LibrarySubTab.CONTINUE,
    LibrarySubTab.SAVED,
    LibrarySubTab.FAV_CHANNELS,
    LibrarySubTab.HISTORY,
)

private data class LibraryShelf(val group: LibrarySubTab, val row: ShelfRowModel)

/** One page of shelves with counts: Continue watching, Saved, Favorite channels, History. */
@Composable
fun LibraryScreen(
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onOpenDetail: (String) -> Unit,
    onPlayVod: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    modifier: Modifier = Modifier,
    lastPlayedKey: String? = null,
    isReturnTarget: Boolean = true,
    onConsumeLastPlayedKey: () -> Unit = {},
) {
    var shelves by remember { mutableStateOf<List<LibraryShelf>?>(null) }
    var loadedNonce by remember { mutableStateOf<Int?>(null) }
    val cardFocusRequesters = remember { mutableMapOf<Pair<String, String>, FocusRequester>() }
    val listState = rememberLazyListState()
    val carouselStates = rememberCarouselScrollStates(pageKey = "library")
    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onContinueClick = remember(onPlayVod) { { card: MediaCardModel -> onPlayVod(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }

    LaunchedEffect(syncProgress.lastSyncMs, refreshNonce) {
        shelves = LibraryGroups.flatMap { group ->
            repository.buildLibraryFeed(group)
                .filter { it.vodItems.isNotEmpty() || it.liveItems.isNotEmpty() }
                .map { LibraryShelf(group, it) }
        }
        loadedNonce = refreshNonce
    }

    // After playback, follow the played card to its new position; if it was finished, take the first card
    LaunchedEffect(isReturnTarget, lastPlayedKey, refreshNonce, loadedNonce) {
        val key = lastPlayedKey
        val loaded = shelves
        if (!isReturnTarget || key == null || loadedNonce != refreshNonce || loaded == null) return@LaunchedEffect
        val index = loaded.indexOfFirst { shelf ->
            shelf.row.vodItems.any { it.itemKey == key } || shelf.row.liveItems.any { it.channelKey == key }
        }.coerceAtLeast(0)
        val row = loaded.getOrNull(index)?.row
        if (row != null) {
            val keys = if (row.liveItems.isNotEmpty()) row.liveItems.map { it.channelKey } else row.vodItems.map { it.itemKey }
            val itemIndex = keys.indexOf(key).coerceAtLeast(0)
            listState.scrollToItem(index)
            carouselStates.stateFor(row.id).scrollToItem(itemIndex)
            val requester = cardFocusRequesters.getOrPut(row.id to keys[itemIndex]) { FocusRequester() }
            for (attempt in 0 until 6) {
                withFrameNanos { }
                if (runCatching { requester.requestFocus() }.isSuccess) break
                delay(24)
            }
        }
        onConsumeLastPlayedKey()
    }

    Column(modifier = modifier.fillMaxSize()) {
        SubNavBar(
            sectionTitle = "Library",
            sectionAccentHex = 0L,
            tabs = emptyList<SubNavTabItem<Unit>>(),
            selectedTab = Unit,
            onSelectTab = {},
        )

        val loaded = shelves
        when {
            loaded == null -> SlateSpinner()
            loaded.isEmpty() -> SlateEmptyState(
                title = "Nothing saved yet",
                subtitle = "What you start, save or mark as a favorite channel shows up here.",
            )
            else -> {
                val opened = loaded.arriving(key = Unit, whole = lastPlayedKey != null)
                CalmScroll(after = SlateSpace.s18) { LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                ) {
                    items(opened, key = { "${it.group}:${it.row.id}" }, contentType = { it.row.cardStyle }) { shelf ->
                        val row = shelf.row
                        ShelfRowSection(
                            row = row,
                            count = formatCount(row.vodItems.size + row.liveItems.size),
                            onVodClick = onVodClick,
                            onLiveClick = onLiveClick,
                            onContinueClick = onContinueClick.takeIf { shelf.group == LibrarySubTab.CONTINUE },
                            rowListState = carouselStates.stateFor(row.id),
                            cardFocusRequesterForKey = { key ->
                                cardFocusRequesters.getOrPut(row.id to key) { FocusRequester() }
                            },
                            topMargin = SlateSpace.s4,
                        )
                    }
                } }
            }
        }
    }
}
