package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.HeroStage
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.components.toHeroStageModel
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

/**
 * Dedicated Providers hub displaying Netflix, Apple TV+, HBO & Max, Disney+, Prime Video,
 * Hulu, Peacock, and Paramount+ in SubNavBar, with separate pure New Series, New Movies,
 * and Top Rated rows per provider.
 */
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
    val colors = SlateTheme.colors
    val providers = ProviderBits.MAJOR_PROVIDERS
    var selectedProvider by remember { mutableStateOf(providers.first()) }

    var isLoading by remember { mutableStateOf(true) }
    var activeHero by remember { mutableStateOf<HeroStageModel?>(null) }
    val pendingHeroFlow = remember { MutableStateFlow<HeroStageModel?>(null) }
    var rows by remember { mutableStateOf<List<ShelfRowModel>>(emptyList()) }

    val scope = rememberCoroutineScope()
    val columnListState = remember(selectedProvider) { LazyListState() }
    val carouselStates = rememberCarouselScrollStates(pageKey = selectedProvider)

    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }
    val onVodFocus = remember(pendingHeroFlow, columnListState) {
        { card: MediaCardModel ->
            if (columnListState.firstVisibleItemIndex == 0) {
                pendingHeroFlow.value = card.toHeroStageModel()
            }
        }
    }
    val onLiveFocus = remember(pendingHeroFlow, columnListState) {
        { live: LiveCardModel ->
            if (columnListState.firstVisibleItemIndex == 0) {
                pendingHeroFlow.value = live.toHeroStageModel()
            }
        }
    }

    val tabs = remember {
        providers.map { p ->
            SubNavTabItem(
                id = p,
                label = p.label,
                accentHex = p.accentHex,
            )
        }
    }

    LaunchedEffect(selectedProvider, syncProgress.lastSyncMs, refreshNonce) {
        isLoading = true
        val (hero, feedRows) = repository.buildProviderFeed(selectedProvider)
        rows = feedRows
        activeHero = hero
        pendingHeroFlow.value = null
        isLoading = false
    }

    LaunchedEffect(pendingHeroFlow, columnListState) {
        pendingHeroFlow.collectLatest { target ->
            if (target == null) return@collectLatest
            delay(180)
            if (columnListState.firstVisibleItemIndex == 0) {
                activeHero = target
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        SubNavBar(
            sectionTitle = "Streaming",
            sectionAccentHex = selectedProvider.accentHex,
            tabs = tabs,
            selectedTab = selectedProvider,
            onSelectTab = { selectedProvider = it },
            statusCue = "Most recent first",
        )

        when {
            isLoading -> {
                SlateLoadingState(message = "Loading ${selectedProvider.label}…")
            }

            rows.isEmpty() -> {
                SlateEmptyState(
                    title = "No ${selectedProvider.label} Titles Matched",
                    subtitle = "No titles from ${selectedProvider.label} were found in your active playlist.",
                )
            }

            else -> {
                LazyColumn(
                    state = columnListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = SlateSpace.s44),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s24),
                ) {
                    if (activeHero != null) {
                        item(key = "provider_hero", contentType = "hero") {
                            val hero = activeHero!!
                            HeroStage(
                                hero = hero,
                                onPlayClick = { onPlayVod(hero.itemKey) },
                                onSourcesClick = { onOpenDetail(hero.itemKey) },
                            )
                        }
                    }

                    itemsIndexed(rows, key = { _, it -> it.id }, contentType = { _, it -> it.cardStyle }) { rowIndex, row ->
                        // Returning focus to the first shelf after Hero scrolling must reveal the full Hero stage
                        val rowVodFocus = remember(rowIndex, onVodFocus, columnListState) {
                            { card: MediaCardModel ->
                                if (rowIndex == 0 &&
                                    (columnListState.firstVisibleItemIndex > 0 || columnListState.firstVisibleItemScrollOffset > 0)
                                ) {
                                    scope.launch { columnListState.scrollToItem(0) }
                                }
                                onVodFocus(card)
                            }
                        }
                        val rowLiveFocus = remember(rowIndex, onLiveFocus, columnListState) {
                            { live: LiveCardModel ->
                                if (rowIndex == 0 &&
                                    (columnListState.firstVisibleItemIndex > 0 || columnListState.firstVisibleItemScrollOffset > 0)
                                ) {
                                    scope.launch { columnListState.scrollToItem(0) }
                                }
                                onLiveFocus(live)
                            }
                        }
                        ShelfRowSection(
                            row = row,
                            onVodClick = onVodClick,
                            onLiveClick = onLiveClick,
                            onVodFocus = rowVodFocus,
                            onLiveFocus = rowLiveFocus,
                            showMediaTypeTag = true,
                            rowListState = carouselStates.stateFor(row.id),
                        )
                    }
                }
            }
        }
    }
}
