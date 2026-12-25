package com.slate.tv.ui.screens

import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.ui.components.SteadyRows
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.HeroStage
import com.slate.tv.ui.components.HeroStageHeight
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlatePlaceholderShelves
import com.slate.tv.ui.components.SlateSyncStatusStrip
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.components.toHeroStageModel
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Blended Netflix-style Row Engine feed with NO top app bar.
 * Full-bleed Hero starts at the top edge and updates smoothly after a 180ms card-focus settle debounce.
 */
@Composable
fun HomeScreen(
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onOpenDetail: (String) -> Unit,
    onPlayVod: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    onOpenQrSetup: () -> Unit,
    modifier: Modifier = Modifier,
    lastPlayedKey: String? = null,
    isReturnTarget: Boolean = true,
    onConsumeLastPlayedKey: () -> Unit = {},
) {
    val colors = SlateTheme.colors
    val cached = remember { repository.cachedHomeFeed }
    var isLoading by remember { mutableStateOf(cached == null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var activeHero by remember { mutableStateOf(cached?.first) }
    val pendingHeroFlow = remember { MutableStateFlow<HeroStageModel?>(null) }
    val steady = remember { SteadyRows(cached?.second) }
    val rows = steady.rows.orEmpty()

    // The list only needs to know a hero exists; reading activeHero there would rebuild it on every focus settle
    val showHero by remember { derivedStateOf { activeHero != null } }

    val scope = rememberCoroutineScope()
    val columnListState = rememberLazyListState()
    val carouselStates = rememberCarouselScrollStates(pageKey = "home")
    val cardFocusRequesters = remember { mutableMapOf<Pair<String, String>, FocusRequester>() }

    fun requesterFor(rowId: String, key: String): FocusRequester =
        cardFocusRequesters.getOrPut(rowId to key) { FocusRequester() }

    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onContinueClick = remember(onPlayVod) { { card: MediaCardModel -> onPlayVod(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }
    val onVodFocus = remember(pendingHeroFlow) {
        { card: MediaCardModel ->
            if (columnListState.firstVisibleItemIndex == 0) {
                pendingHeroFlow.value = card.toHeroStageModel()
            }
        }
    }
    val onLiveFocus = remember(pendingHeroFlow) {
        { live: LiveCardModel ->
            if (columnListState.firstVisibleItemIndex == 0) {
                pendingHeroFlow.value = live.toHeroStageModel()
            }
        }
    }

    LaunchedEffect(syncProgress.lastSyncMs, syncProgress.isRunning, refreshNonce) {
        isRefreshing = true
        try {
            if (steady.rows.isNullOrEmpty()) {
                isLoading = true
                repository.loadSavedHomeFeed()?.let { (hero, savedRows) ->
                    steady.update(savedRows, refreshNonce)
                    activeHero = hero
                    isLoading = false
                }
            }
            val (hero, feedRows) = repository.buildHomeFeed()
            steady.update(feedRows, refreshNonce)
            if (activeHero == null || (hero != null && pendingHeroFlow.value == null)) {
                activeHero = hero
            }
            isLoading = false
        } finally {
            isRefreshing = false
        }
    }

    // Once Home is up and quiet, get Movies, Series and Live TV ready so they open at once
    LaunchedEffect(isRefreshing, rows.isEmpty()) {
        if (isRefreshing || rows.isEmpty()) return@LaunchedEffect
        delay(2_000)
        for (type in listOf(MediaType.MOVIE, MediaType.SERIES)) {
            if (repository.cachedDiscoverFeed(type) == null) {
                repository.buildCatalogSectionFeed(type, CatalogSubTab.DISCOVER)
            }
        }
        if (repository.cachedLiveChannels() == null) repository.getLiveChannels(LiveSubTab.ALL)
    }

    // 180ms D-pad focus settle debounce without recomposing HomeScreen on every focus tap
    LaunchedEffect(pendingHeroFlow) {
        pendingHeroFlow.collectLatest { target ->
            if (target == null) return@collectLatest
            delay(180)
            // Skip off-screen hero swaps while scrolling deep rows so no unused backdrop decodes occur
            if (columnListState.firstVisibleItemIndex == 0) {
                activeHero = target
            }
        }
    }

    // Restore D-pad focus directly to the played card/channel by key after exiting playback
    LaunchedEffect(isReturnTarget, lastPlayedKey, rows, isRefreshing) {
        val targetKey = lastPlayedKey
        if (!isReturnTarget || targetKey.isNullOrBlank() || rows.isEmpty()) return@LaunchedEffect

        var matchedRowIndex = -1
        var matchedRowId: String? = null
        var matchedItemIndex = -1
        for (idx in rows.indices) {
            val row = rows[idx]
            val itemIdx = if (row.cardStyle == ShelfCardStyle.LIVE_16_9) {
                row.liveItems.indexOfFirst { it.channelKey == targetKey }
            } else {
                row.vodItems.indexOfFirst { it.itemKey == targetKey }
            }
            if (itemIdx >= 0) {
                matchedRowIndex = idx
                matchedRowId = row.id
                matchedItemIndex = itemIdx
                break
            }
        }

        if (matchedRowId == null) {
            if (!isRefreshing) onConsumeLastPlayedKey()
            return@LaunchedEffect
        }

        val requester = requesterFor(matchedRowId, targetKey)
        withFrameNanos { }
        // The reload moves the played card to the front of its row, which can leave it off-screen
        val rowState = carouselStates.stateFor(matchedRowId)
        val layout = rowState.layoutInfo
        val visibleCard = layout.visibleItemsInfo.firstOrNull { it.index == matchedItemIndex }
        if (!isRefreshing &&
            (visibleCard == null || visibleCard.offset < 0 || visibleCard.offset + visibleCard.size > layout.viewportEndOffset)
        ) {
            rowState.scrollToItem(matchedItemIndex)
            withFrameNanos { }
        }
        val immediateOk = runCatching { requester.requestFocus() }.isSuccess
        if (!immediateOk) {
            val hasHero = activeHero != null
            val columnIndex = matchedRowIndex + (if (hasHero) 1 else 0)
            runCatching { columnListState.scrollToItem(columnIndex) }
            runCatching { carouselStates.stateFor(matchedRowId).scrollToItem(matchedItemIndex) }
            for (attempt in 0 until 6) {
                withFrameNanos { }
                if (runCatching { requester.requestFocus() }.isSuccess) break
                delay(24)
            }
        }

        if (!isRefreshing) {
            onConsumeLastPlayedKey()
        }
    }

    // "Fully drawn" for startup timing: the shelves are on screen and can take focus
    ReportDrawnWhen { rows.isNotEmpty() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        when {
            isLoading && rows.isEmpty() -> {
                SlatePlaceholderShelves(topSpace = 304)
            }

            rows.isEmpty() -> {
                if (syncProgress.isRunning) {
                    SlateEmptyState(
                        title = "Getting your library ready",
                        subtitle = syncProgress.detail.ifBlank { "Reading movies, series and channels from your playlist." },
                    )
                } else {
                    SlateEmptyState(
                        title = if (syncProgress.error.isNullOrBlank()) "Nothing to watch yet" else "Couldn't load your playlist",
                        subtitle = syncProgress.error?.takeIf { it.isNotBlank() }
                            ?: "Add a playlist from your phone to fill Home.",
                        actionLabel = "Add a playlist",
                        onAction = onOpenQrSetup,
                    )
                }
            }

            else -> {
                val shelves = rows.arriving(key = Unit, whole = lastPlayedKey != null)
                // A first shelf that went away (its last card was removed) must not leave the hero scrolled off
                val firstShelf = shelves.firstOrNull()?.id
                var shownFirstShelf by remember { mutableStateOf(firstShelf) }
                LaunchedEffect(firstShelf) {
                    if (firstShelf != shownFirstShelf && columnListState.firstVisibleItemIndex == 0) columnListState.scrollToItem(0)
                    shownFirstShelf = firstShelf
                }
                LazyColumn(
                    state = columnListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .onFocusChanged { if (!it.hasFocus) steady.onCardsFocusChanged(false) },
                    contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                ) {
                    if (showHero) {
                        item(key = "hero_stage", contentType = "hero") {
                            val hero = activeHero!!
                            HeroStage(
                                hero = hero,
                                modifier = Modifier.onFocusChanged { focusState ->
                                    if (focusState.hasFocus) steady.onCardsFocusChanged(false)
                                    if (focusState.hasFocus &&
                                        (columnListState.firstVisibleItemIndex > 0 || columnListState.firstVisibleItemScrollOffset > 0)
                                    ) {
                                        scope.launch { columnListState.scrollToItem(0) }
                                    }
                                },
                                onPlayClick = {
                                    if (hero.isLive) {
                                        onPlayLive(hero.itemKey)
                                    } else {
                                        onPlayVod(hero.itemKey)
                                    }
                                },
                                onSourcesClick = { onOpenDetail(hero.itemKey) },
                            )
                        }
                    }

                    itemsIndexed(shelves, key = { _, it -> it.id }, contentType = { _, it -> it.cardStyle }) { rowIndex, row ->
                        val rowVodFocus = remember(onVodFocus) {
                            { card: MediaCardModel ->
                                steady.onCardsFocusChanged(true)
                                onVodFocus(card)
                            }
                        }
                        val rowLiveFocus = remember(onLiveFocus) {
                            { live: LiveCardModel ->
                                steady.onCardsFocusChanged(true)
                                onLiveFocus(live)
                            }
                        }
                        val rowFocusRequesterLookup = remember(row.id) {
                            { key: String -> requesterFor(row.id, key) }
                        }
                        ShelfRowSection(
                            row = row,
                            onVodClick = onVodClick,
                            onLiveClick = onLiveClick,
                            onVodFocus = rowVodFocus,
                            onLiveFocus = rowLiveFocus,
                            rowListState = carouselStates.stateFor(row.id),
                            onContinueClick = onContinueClick,
                            cardFocusRequesterForKey = rowFocusRequesterLookup,
                            // Focusing the first shelf (e.g. on return from Detail) keeps the Hero fully in view
                            topMargin = if (rowIndex == 0) HeroStageHeight + SlateSize.edgeTop else SlateSize.edgeTop,
                        )
                    }
                }
            }
        }
        if (rows.isNotEmpty()) {
            SlateSyncStatusStrip(
                syncProgress = syncProgress,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = SlateSize.edgeEnd, top = SlateSpace.s20),
            )
        }
    }
}
