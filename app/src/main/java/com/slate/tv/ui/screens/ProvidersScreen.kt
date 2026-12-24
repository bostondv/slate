package com.slate.tv.ui.screens

import androidx.compose.ui.focus.onFocusChanged
import com.slate.tv.ui.components.SteadyRows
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
import androidx.compose.ui.Modifier
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlatePlaceholderShelves
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.rememberTab
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace

/** Streaming: a tab per service, then its newest series and movies. */
@Composable
fun ProvidersScreen(
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onOpenDetail: (String) -> Unit,
    onPlayVod: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val providers = ProviderBits.MAJOR_PROVIDERS
    var selectedId by rememberTab("streaming", providers.first().id)
    val selected = providers.firstOrNull { it.id == selectedId } ?: providers.first()
    // Keyed by the service it was built for, so the old shelves stay until the new ones arrive
    var shown by remember { mutableStateOf<Pair<String, SteadyRows>?>(null) }

    LaunchedEffect(selected.id, syncProgress.lastSyncMs, refreshNonce) {
        val rows = repository.buildProviderFeed(selected).second
        // The newest series shelf and the newest movies shelf
        val shelves = listOfNotNull(
            rows.firstOrNull { it.mediaType == MediaType.SERIES },
            rows.firstOrNull { it.mediaType == MediaType.MOVIE },
        )
        val current = shown
        if (current?.first == selected.id) {
            current.second.update(shelves, refreshNonce)
        } else {
            shown = selected.id to SteadyRows().apply { update(shelves, refreshNonce) }
        }
    }

    val tabs = remember { providers.map { SubNavTabItem(it.id, it.label, it.accentHex) } }
    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }
    val carouselStates = rememberCarouselScrollStates(pageKey = shown?.first ?: "")
    val listState = rememberLazyListState()

    Column(modifier = modifier.fillMaxSize()) {
        SubNavBar(
            sectionTitle = "Streaming",
            sectionAccentHex = selected.accentHex,
            tabs = tabs,
            selectedTab = selected.id,
            onSelectTab = { selectedId = it },
        )

        val steady = shown?.second
        val rows = steady?.rows
        when {
            rows == null -> SlatePlaceholderShelves()
            rows.isEmpty() -> SlateEmptyState(
                title = "Nothing from ${selected.label}",
                subtitle = "None of the titles in your playlist are on this service.",
            )
            else -> {
                val shelves = rows.arriving(key = steady)
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .onFocusChanged { steady.onCardsFocusChanged(it.hasFocus) },
                    contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                ) {
                    items(shelves, key = { it.id }, contentType = { it.cardStyle }) { row ->
                        ShelfRowSection(
                            row = row,
                            title = if (row.mediaType == MediaType.SERIES) "Series" else "Movies",
                            onVodClick = onVodClick,
                            onLiveClick = onLiveClick,
                            rowListState = carouselStates.stateFor(row.id),
                            topMargin = SlateSpace.s4,
                        )
                    }
                }
            }
        }
    }
}
