package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.theme.SlateTheme
import java.text.NumberFormat
import java.util.Locale

/**
 * Global Library (Continue · Saved · History · Channels) with separate pure rows.
 */
@Composable
fun LibraryScreen(
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onOpenDetail: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var selectedSubTab by remember { mutableStateOf(LibrarySubTab.CONTINUE) }
    var isLoading by remember { mutableStateOf(true) }
    var rows by remember { mutableStateOf<List<ShelfRowModel>>(emptyList()) }

    val tabs = remember {
        LibrarySubTab.entries.map { SubNavTabItem(it, it.label) }
    }

    val columnListState = remember(selectedSubTab) { LazyListState() }
    val carouselStates = rememberCarouselScrollStates(pageKey = selectedSubTab)
    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }

    LaunchedEffect(selectedSubTab, syncProgress.lastSyncMs, refreshNonce) {
        isLoading = true
        rows = repository.buildLibraryFeed(selectedSubTab)
        isLoading = false
    }

    val totalCount = rows.sumOf { it.vodItems.size + it.liveItems.size }
    val intFormat = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val statusCue = if (totalCount > 0) {
        val formatted = intFormat.format(totalCount)
        if (totalCount == 1) "$formatted item" else "$formatted items"
    } else {
        ""
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        SubNavBar(
            sectionTitle = "Library",
            sectionAccentHex = 0xFF3B82F6,
            tabs = tabs,
            selectedTab = selectedSubTab,
            onSelectTab = { selectedSubTab = it },
            statusCue = statusCue,
        )

        when {
            isLoading -> {
                SlateLoadingState(message = "Loading Library…")
            }

            rows.isEmpty() -> {
                val (emptyTitle, emptySubtitle) = when (selectedSubTab) {
                    LibrarySubTab.CONTINUE -> "Nothing to Continue" to "Movies and episodes you pause appear here so you can pick up right where you left off."
                    LibrarySubTab.SAVED -> "Your Watchlist Is Empty" to "Save any movie or series from its detail page to keep track of what to watch next."
                    LibrarySubTab.HISTORY -> "No Watch History Yet" to "Movies and series you've already watched will be listed here."
                    LibrarySubTab.FAV_CHANNELS -> "No Favorite Channels" to "Star your favorite Live TV channels to jump straight to them from here."
                }
                SlateEmptyState(title = emptyTitle, subtitle = emptySubtitle)
            }

            else -> {
                LazyColumn(
                    state = columnListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = SlateSpace.s24, bottom = SlateSpace.s44),
                    verticalArrangement = Arrangement.spacedBy(26.dp),
                ) {
                    items(rows, key = { it.id }, contentType = { it.cardStyle }) { row ->
                        ShelfRowSection(
                            row = row,
                            onVodClick = onVodClick,
                            onLiveClick = onLiveClick,
                            rowListState = carouselStates.stateFor(row.id),
                        )
                    }
                }
            }
        }
    }
}
