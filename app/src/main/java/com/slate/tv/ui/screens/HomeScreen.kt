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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.CalmScroll
import com.slate.tv.ui.components.HeroStage
import com.slate.tv.ui.components.bringWhole
import com.slate.tv.ui.components.HeroStageHeight
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.LocalOpenDownloads
import com.slate.tv.ui.components.LocalRetryNetwork
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateOfflineState
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.components.SlateSyncStatusStrip
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Blended Netflix-style Row Engine feed with NO top app bar.
 * Featured starts at the top edge and scrolls away with the page.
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
    onManagePlaylists: () -> Unit = onOpenQrSetup,
    modifier: Modifier = Modifier,
    lastPlayedKey: String? = null,
    isReturnTarget: Boolean = true,
    onConsumeLastPlayedKey: () -> Unit = {},
) {
    val colors = SlateTheme.colors
    val isOnline = LocalIsOnline.current
    val onOpenDownloads = LocalOpenDownloads.current
    val onRetryNetwork = LocalRetryNetwork.current
    val scope = rememberCoroutineScope()
    val cached = remember { repository.cachedHomeFeed }
    var isLoading by remember { mutableStateOf(cached == null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var activeHero by remember { mutableStateOf(cached?.first) }
    val heroFocused = remember { mutableStateOf(false) }
    val steady = remember { SteadyRows(cached?.second) }
    val rows = steady.rows.orEmpty()

    // The list only needs to know a hero exists; reading activeHero there would rebuild it on every focus settle
    val showHero by remember { derivedStateOf { activeHero != null } }

    val columnListState = rememberLazyListState()
    val carouselStates = rememberCarouselScrollStates(pageKey = "home")
    val cardFocusRequesters = remember { mutableMapOf<Pair<String, String>, FocusRequester>() }

    fun requesterFor(rowId: String, key: String): FocusRequester =
        cardFocusRequesters.getOrPut(rowId to key) { FocusRequester() }

    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onContinueClick = remember(onPlayVod) { { card: MediaCardModel -> onPlayVod(card.itemKey) } }
    val onVodFocus = remember(steady) { { _: MediaCardModel -> steady.onCardsFocusChanged(true) } }
    val onLiveFocus = remember(steady) { { _: LiveCardModel -> steady.onCardsFocusChanged(true) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }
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
            // Featured never changes under the viewer's finger
            if (activeHero == null || (hero != null && !heroFocused.value)) activeHero = hero
            isLoading = false
        } finally {
            isRefreshing = false
        }
    }

    // Once Home is up and quiet, get Movies, Series and Live TV ready so they open at once
    LaunchedEffect(isRefreshing, rows.isEmpty()) {
        if (isRefreshing || rows.isEmpty()) return@LaunchedEffect
        warmSections(repository)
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
                SlateSpinner()
            }

            rows.isEmpty() -> {
                if (!isOnline && !syncProgress.isRunning) {
                    SlateOfflineState(
                        onRetry = {
                            onRetryNetwork?.invoke()
                            if (isOnline && !syncProgress.isRunning) {
                                scope.launch { repository.syncAll(forceSnapshotRefresh = false) }
                            }
                        },
                        onOpenDownloads = onOpenDownloads,
                        subtitle = "Home needs a connection to load your playlist. Downloads and recordings stay ready offline.",
                    )
                } else if (syncProgress.isRunning) {
                    SlateEmptyState(
                        title = "Getting your library ready",
                        subtitle = syncProgress.detail.ifBlank { "Reading movies, series and channels from your playlist." },
                    )
                } else if (!syncProgress.error.isNullOrBlank()) {
                    var retryCooldownSec by remember(syncProgress.error) { mutableIntStateOf(15) }
                    LaunchedEffect(retryCooldownSec) {
                        if (retryCooldownSec > 0) {
                            delay(1_000L)
                            retryCooldownSec--
                        }
                    }
                    SlateEmptyState(
                        title = "Couldn't load your playlist",
                        subtitle = syncProgress.error.orEmpty(),
                        actionLabel = if (retryCooldownSec > 0) "Retry in ${retryCooldownSec}s" else "Retry",
                        onAction = {
                            if (retryCooldownSec == 0 && !syncProgress.isRunning) {
                                retryCooldownSec = 15
                                scope.launch { repository.syncAll(forceSnapshotRefresh = false) }
                            }
                        },
                        secondaryActionLabel = "Manage sources",
                        onSecondaryAction = onManagePlaylists,
                    )
                } else {
                    SlateEmptyState(
                        title = "Nothing to watch yet",
                        subtitle = "Add or update a source in Settings to fill Home.",
                        actionLabel = "Manage sources",
                        onAction = onManagePlaylists,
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
                CalmScroll(after = SlateSpace.s18) { LazyColumn(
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
                                modifier = Modifier
                                    .bringWhole()
                                    .onFocusChanged {
                                        heroFocused.value = it.hasFocus
                                        if (it.hasFocus) steady.onCardsFocusChanged(false)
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
                        val rowFocusRequesterLookup = remember(row.id) {
                            { key: String -> requesterFor(row.id, key) }
                        }
                        ShelfRowSection(
                            row = row,
                            onVodClick = onVodClick,
                            onLiveClick = onLiveClick,
                            onVodFocus = onVodFocus,
                            onLiveFocus = onLiveFocus,
                            rowListState = carouselStates.stateFor(row.id),
                            onContinueClick = onContinueClick,
                            cardFocusRequesterForKey = rowFocusRequesterLookup,
                            // Focusing the first shelf (e.g. on return from Detail) keeps the Hero fully in view
                            topMargin = if (rowIndex == 0) HeroStageHeight + SlateSize.edgeTop else SlateSize.edgeTop,
                        )
                    }
                } }
            }
        }
        // Over the banner picture only: further down it would sit on a poster
        val atTop by remember { derivedStateOf { columnListState.firstVisibleItemIndex == 0 } }
        if (rows.isNotEmpty() && atTop && isOnline) {
            SlateSyncStatusStrip(
                syncProgress = syncProgress,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = SlateSize.edgeEnd, top = SlateSpace.s20),
            )
        }
    }
}

/** Once Home is up and quiet, reads what Movies, Series and Live TV open with. */
internal suspend fun warmSections(repository: SlateRepositoryContract) {
    delay(2_000)
    for (type in listOf(MediaType.MOVIE, MediaType.SERIES)) {
        if (repository.cachedDiscoverFeed(type) == null) {
            repository.buildCatalogSectionFeed(type, CatalogSubTab.DISCOVER)
        }
    }
    if (repository.cachedLiveChannels() == null) repository.getLiveChannels(LiveSubTab.ALL)
}
