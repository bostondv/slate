package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.LibrarySubTab
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.LiveTvCard16x9
import com.slate.tv.ui.components.PosterCard2x3
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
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
    onPlayVod: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    modifier: Modifier = Modifier,
    lastPlayedKey: String? = null,
    isReturnTarget: Boolean = true,
    onConsumeLastPlayedKey: () -> Unit = {},
) {
    val colors = SlateTheme.colors
    var selectedSubTab by remember { mutableStateOf(LibrarySubTab.CONTINUE) }
    var isLoading by remember { mutableStateOf(true) }
    var rows by remember { mutableStateOf<List<ShelfRowModel>>(emptyList()) }
    var loadedTab by remember { mutableStateOf<LibrarySubTab?>(null) }
    var loadedNonce by remember { mutableStateOf<Int?>(null) }
    val cardFocusRequesters = remember { mutableMapOf<Pair<String, String>, FocusRequester>() }

    val tabs = remember {
        LibrarySubTab.entries.map { SubNavTabItem(it, it.label) }
    }

    val columnListState = remember(selectedSubTab) { LazyListState() }
    val gridState = remember(selectedSubTab) { LazyGridState() }
    val carouselStates = rememberCarouselScrollStates(pageKey = selectedSubTab)
    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onContinueClick = remember(onPlayVod) { { card: MediaCardModel -> onPlayVod(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }
    val noOpFocus = remember { { _: Boolean -> } }

    LaunchedEffect(selectedSubTab, syncProgress.lastSyncMs, refreshNonce) {
        // Returning from the player keeps the shelves composed so scroll and focus survive
        if (loadedTab != selectedSubTab || lastPlayedKey == null) isLoading = true
        rows = repository.buildLibraryFeed(selectedSubTab)
        loadedTab = selectedSubTab
        loadedNonce = refreshNonce
        isLoading = false
    }

    // After playback, follow the played card to its new position; if it was finished, take the first card
    LaunchedEffect(isReturnTarget, lastPlayedKey, refreshNonce, loadedNonce) {
        val key = lastPlayedKey
        if (!isReturnTarget || key == null || loadedNonce != refreshNonce) return@LaunchedEffect
        val rowIndex = rows.indexOfFirst { row -> row.vodItems.any { it.itemKey == key } }.coerceAtLeast(0)
        val row = rows.getOrNull(rowIndex)
        if (selectedSubTab == LibrarySubTab.CONTINUE && row != null) {
            val itemIndex = row.vodItems.indexOfFirst { it.itemKey == key }.coerceAtLeast(0)
            val targetKey = row.vodItems[itemIndex].itemKey
            columnListState.scrollToItem(rowIndex)
            carouselStates.stateFor(row.id).scrollToItem(itemIndex)
            val requester = cardFocusRequesters.getOrPut(row.id to targetKey) { FocusRequester() }
            for (attempt in 0 until 6) {
                withFrameNanos { }
                if (runCatching { requester.requestFocus() }.isSuccess) break
                delay(24)
            }
        }
        onConsumeLastPlayedKey()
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

            selectedSubTab == LibrarySubTab.SAVED -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = SlateSpace.s36,
                        end = SlateSpace.s36,
                        top = SlateSpace.s16,
                        bottom = SlateSpace.s44,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s16),
                ) {
                    rows.forEachIndexed { rowIndex, row ->
                        if (row.vodItems.isNotEmpty()) {
                            item(
                                key = "header_${row.id}",
                                span = { GridItemSpan(maxLineSpan) },
                                contentType = "grid_header",
                            ) {
                                LibraryGridSectionHeader(
                                    title = row.title,
                                    mediaType = row.mediaType,
                                    accentHex = row.accentHex,
                                    countText = "${intFormat.format(row.vodItems.size)} saved",
                                    modifier = Modifier.padding(top = if (rowIndex > 0) SlateSpace.s16 else 0.dp),
                                )
                            }

                            gridItems(
                                items = row.vodItems,
                                key = { "${row.id}:${it.itemKey}" },
                                contentType = { "poster_grid" },
                            ) { card ->
                                PosterCard2x3(
                                    card = card,
                                    onClick = { onVodClick(card) },
                                    onFocusChanged = noOpFocus,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(2f / 3f),
                                )
                            }
                        }
                    }
                }
            }

            selectedSubTab == LibrarySubTab.FAV_CHANNELS -> {
                val favChannels = remember(rows) { rows.flatMap { it.liveItems }.distinctBy { it.channelKey } }
                val headerRow = rows.firstOrNull()
                val channelCountText = remember(favChannels.size) {
                    val formatted = intFormat.format(favChannels.size)
                    if (favChannels.size == 1) "$formatted channel" else "$formatted channels"
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = SlateSpace.s36,
                        end = SlateSpace.s36,
                        top = SlateSpace.s16,
                        bottom = SlateSpace.s44,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s16),
                ) {
                    item(
                        key = "header_fav_channels",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "grid_header",
                    ) {
                        LibraryGridSectionHeader(
                            title = headerRow?.title ?: "Favorite Channels",
                            mediaType = MediaType.LIVE_TV,
                            accentHex = headerRow?.accentHex ?: 0xFFEF4444L,
                            countText = channelCountText,
                        )
                    }

                    gridItems(
                        items = favChannels,
                        key = { it.channelKey },
                        contentType = { "live_grid" },
                    ) { channel ->
                        LiveTvCard16x9(
                            liveCard = channel,
                            onClick = { onLiveClick(channel) },
                            onFocusChanged = noOpFocus,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f),
                        )
                    }
                }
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
                            onContinueClick = onContinueClick.takeIf { selectedSubTab == LibrarySubTab.CONTINUE },
                            rowListState = carouselStates.stateFor(row.id),
                            cardFocusRequesterForKey = { key ->
                                cardFocusRequesters.getOrPut(row.id to key) { FocusRequester() }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryGridSectionHeader(
    title: String,
    mediaType: MediaType,
    accentHex: Long,
    countText: String,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val typeLabel = when (mediaType) {
        MediaType.LIVE_TV -> "LIVE TV"
        MediaType.MOVIE -> "MOVIES"
        MediaType.SERIES -> "SERIES"
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = SlateSize.savilleBlockWidth, height = SlateSize.savilleBlockHeight)
                .background(Color(accentHex)),
        )
        Spacer(modifier = Modifier.width(SlateSpace.s10))
        Text(
            text = title,
            style = SlateTheme.typography.rowHeading,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.width(SlateSpace.s10))
        Text(
            text = typeLabel,
            style = SlateTheme.typography.techReadout,
            color = colors.inkMuted,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = countText,
            style = SlateTheme.typography.metaTabular,
            color = colors.inkMuted,
            maxLines = 1,
        )
    }
}
