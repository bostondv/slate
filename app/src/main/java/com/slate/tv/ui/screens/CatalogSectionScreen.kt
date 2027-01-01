package com.slate.tv.ui.screens

import com.slate.tv.ui.components.SteadyRows
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import com.slate.tv.ui.components.CalmScroll
import com.slate.tv.ui.components.CardShelf
import com.slate.tv.ui.components.rememberShelfFocusKeeper
import com.slate.tv.ui.components.CaptionHeight
import com.slate.tv.ui.components.GridCaption
import com.slate.tv.ui.components.HeroStage
import com.slate.tv.ui.components.SectionHeroHeight
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.components.bringWhole
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.LocalCardMenu
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.LocalOpenDownloads
import com.slate.tv.ui.components.LocalRetryNetwork
import com.slate.tv.ui.components.PosterCard2x3
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateOfflineState
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.components.focusWhen
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.rememberGridRowWrap
import com.slate.tv.ui.components.wrapRows
import com.slate.tv.ui.components.rememberTab
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay

internal data class TmdbGenreOption(val id: Int?, val label: String)

internal val MovieGenres = listOf(
    TmdbGenreOption(null, "All genres"),
    TmdbGenreOption(28, "Action"),
    TmdbGenreOption(12, "Adventure"),
    TmdbGenreOption(16, "Animation"),
    TmdbGenreOption(35, "Comedy"),
    TmdbGenreOption(80, "Crime"),
    TmdbGenreOption(99, "Documentary"),
    TmdbGenreOption(18, "Drama"),
    TmdbGenreOption(10751, "Family"),
    TmdbGenreOption(14, "Fantasy"),
    TmdbGenreOption(27, "Horror"),
    TmdbGenreOption(9648, "Mystery"),
    TmdbGenreOption(878, "Sci-Fi"),
    TmdbGenreOption(53, "Thriller"),
)

internal val SeriesGenres = listOf(
    TmdbGenreOption(null, "All genres"),
    TmdbGenreOption(10759, "Action & Adventure"),
    TmdbGenreOption(16, "Animation"),
    TmdbGenreOption(35, "Comedy"),
    TmdbGenreOption(80, "Crime"),
    TmdbGenreOption(99, "Documentary"),
    TmdbGenreOption(18, "Drama"),
    TmdbGenreOption(10751, "Family"),
    TmdbGenreOption(9648, "Mystery"),
    TmdbGenreOption(10765, "Sci-Fi & Fantasy"),
    TmdbGenreOption(10768, "War & Politics"),
    TmdbGenreOption(10762, "Kids"),
)

/** A genre, streaming service or playlist folder in the list on the left. */
private data class BrowseItem(val key: String, val label: String, val accentHex: Long? = null)

/**
 * Movies and Series: Discover (one featured title over shelves), then Genres, Streaming and All, each a
 * text list on the left with posters on the right (Streaming has a page of shelves per service), and
 * History, the posters alone.
 */
@Composable
fun CatalogSectionScreen(
    mediaType: MediaType,
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onOpenDetail: (String) -> Unit,
    onPlayVod: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sectionTitle = if (mediaType == MediaType.MOVIE) "Movies" else "Series"
    var selectedSubTab by rememberTab("catalog_$mediaType", CatalogSubTab.DISCOVER)
    var total by remember(mediaType) { mutableIntStateOf(0) }

    LaunchedEffect(mediaType, syncProgress.lastSyncMs, refreshNonce) {
        // Whole library (matched or not), not just the TMDB-matched Genres subset
        total = repository.getVodCount(mediaType)
    }

    val tabs = remember {
        listOf(
            SubNavTabItem(CatalogSubTab.DISCOVER, "Discover"),
            SubNavTabItem(CatalogSubTab.GENRES, "Genres"),
            SubNavTabItem(CatalogSubTab.PROVIDERS, "Streaming"),
            SubNavTabItem(CatalogSubTab.FOLDERS, "All"),
            SubNavTabItem(CatalogSubTab.HISTORY, "History"),
        )
    }

    val density = LocalDensity.current
    var subNavHeightPx by remember { mutableIntStateOf(0) }
    val subNavHeight = with(density) { subNavHeightPx.toDp() }
    var headerSolid by remember(selectedSubTab) { mutableStateOf(false) }

    val discover = remember { FocusRequester() }
    // A service page's first thing: the tabs' Down goes there, not to the list of services that is nearer
    val serviceEntry = remember { FocusRequester() }
    var serviceEntryShown by remember { mutableStateOf(false) }
    val history = remember { FocusRequester() }

    Box(modifier = modifier.fillMaxSize()) {
        if (selectedSubTab == CatalogSubTab.DISCOVER) {
            // Always composed, so the tabs' Down has somewhere to point before the shelves load
            Box(Modifier.focusRequester(discover).focusGroup()) {
                DiscoverPane(
                    mediaType = mediaType,
                    repository = repository,
                    syncProgress = syncProgress,
                    refreshNonce = refreshNonce,
                    topClearance = subNavHeight,
                    onScrolledPastHero = { headerSolid = it },
                    onOpenDetail = onOpenDetail,
                    onPlayVod = onPlayVod,
                    onPlayLive = onPlayLive,
                )
            }
        } else {
            key(selectedSubTab) {
                Box(Modifier.fillMaxSize().padding(top = subNavHeight)) {
                    if (selectedSubTab == CatalogSubTab.HISTORY) {
                        HistoryPane(mediaType, repository, syncProgress, refreshNonce, onOpenDetail, history)
                    } else {
                        BrowsePane(
                            mediaType, selectedSubTab, repository, syncProgress, refreshNonce, onOpenDetail,
                            serviceEntry, { serviceEntryShown = it },
                        )
                    }
                }
            }
        }
        // One header for every tab, drawn over the flush-top hero on Discover. If each tab had its own,
        // choosing one would remove the focused tab, and focus would fall to the rail and open it.
        SubNavBar(
            sectionTitle = sectionTitle,
            sectionAccentHex = 0L,
            tabs = tabs,
            selectedTab = selectedSubTab,
            onSelectTab = {
                headerSolid = false
                selectedSubTab = it
            },
            statusCue = if (total > 0) formatCount(total) else "",
            overHero = selectedSubTab == CatalogSubTab.DISCOVER,
            solidBackdrop = headerSolid,
            contentBelow = when {
                selectedSubTab == CatalogSubTab.DISCOVER -> discover
                selectedSubTab == CatalogSubTab.PROVIDERS && serviceEntryShown -> serviceEntry
                selectedSubTab == CatalogSubTab.HISTORY -> history
                else -> null
            },
            modifier = Modifier
                .align(Alignment.TopStart)
                .onSizeChanged { subNavHeightPx = it.height },
        )
    }
}

@Composable
private fun DiscoverPane(
    mediaType: MediaType,
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    topClearance: Dp,
    onScrolledPastHero: (Boolean) -> Unit,
    onOpenDetail: (String) -> Unit,
    onPlayVod: (String) -> Unit,
    onPlayLive: (String) -> Unit,
) {
    val cached = remember(mediaType) { repository.cachedDiscoverFeed(mediaType) }
    val steady = remember(mediaType) { SteadyRows(cached?.second) }
    var featured by remember(mediaType) { mutableStateOf(cached?.first) }
    val featuredFocused = remember(mediaType) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scrolledPastHero by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    LaunchedEffect(scrolledPastHero, featured) { onScrolledPastHero(featured == null || scrolledPastHero) }
    val carouselStates = rememberCarouselScrollStates(pageKey = mediaType)
    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onContinueClick = remember(onPlayVod) { { card: MediaCardModel -> onPlayVod(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }

    LaunchedEffect(mediaType, syncProgress.lastSyncMs, refreshNonce) {
        val (hero, feed) = repository.buildCatalogSectionFeed(mediaType = mediaType, subTab = CatalogSubTab.DISCOVER)
        steady.update(feed, refreshNonce)
        // Featured never changes under the viewer's finger
        if (!featuredFocused.value) featured = hero
    }

    val loaded = steady.rows
    val isOnline = LocalIsOnline.current
    val onOpenDownloads = LocalOpenDownloads.current
    val onRetryNetwork = LocalRetryNetwork.current
    when {
        loaded == null -> SlateSpinner(Modifier.padding(top = topClearance))
        loaded.isEmpty() && !isOnline -> SlateOfflineState(
            onRetry = { onRetryNetwork?.invoke() },
            onOpenDownloads = onOpenDownloads,
            subtitle = "Connect to load ${if (mediaType == MediaType.MOVIE) "movies" else "series"}. Saved downloads stay ready offline.",
            modifier = Modifier.padding(top = topClearance),
        )
        loaded.isEmpty() -> SlateEmptyState(
            title = "No ${if (mediaType == MediaType.MOVIE) "movies" else "series"} yet",
            subtitle = "Titles from your playlist appear here after it syncs.",
            modifier = Modifier.padding(top = topClearance),
        )
        else -> {
            val shelves = loaded.arriving(key = mediaType)
            CalmScroll(after = SlateSpace.s18) { LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .onFocusChanged { steady.onCardsFocusChanged(it.hasFocus) },
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                contentPadding = PaddingValues(
                    top = if (featured == null) topClearance else 0.dp,
                    bottom = SlateSize.edgeBottom,
                ),
            ) {
                featured?.let { hero ->
                    item(key = "featured", contentType = "featured") {
                        HeroStage(
                            hero = hero,
                            height = SectionHeroHeight,
                            onPlayClick = { onPlayVod(hero.itemKey) },
                            onSourcesClick = { onOpenDetail(hero.itemKey) },
                            modifier = Modifier.bringWhole().onFocusChanged { featuredFocused.value = it.hasFocus },
                        )
                    }
                }
                items(shelves, key = { it.id }, contentType = { it.cardStyle }) { row ->
                    ShelfRowSection(
                        row = row,
                        onVodClick = onVodClick,
                        onLiveClick = onLiveClick,
                        onContinueClick = onContinueClick,
                        rowListState = carouselStates.stateFor(row.id),
                        topMargin = if (featured != null && row.id == shelves.firstOrNull()?.id) {
                            SectionHeroHeight + SlateSpace.s8
                        } else {
                            topClearance + SlateSpace.s8
                        },
                    )
                }
            } }
        }
    }
}

/** Everything of this kind the profile has watched, newest first, across the whole width. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun HistoryPane(
    mediaType: MediaType,
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onOpenDetail: (String) -> Unit,
    entry: FocusRequester,
) {
    var cards by remember(mediaType) { mutableStateOf<List<MediaCardModel>?>(null) }
    LaunchedEffect(mediaType, syncProgress.lastSyncMs, refreshNonce) {
        cards = repository.buildCatalogSectionFeed(mediaType = mediaType, subTab = CatalogSubTab.HISTORY)
            .second.flatMap { it.vodItems }
    }
    val first = remember { FocusRequester() }
    val gridState = remember { LazyGridState() }
    // Always composed, so the tabs' Down has somewhere to point before the posters load
    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(entry)
            // The first poster, not the one under the tab
            .focusProperties {
                enter = {
                    if (!cards.isNullOrEmpty() && gridState.firstVisibleItemIndex == 0) first else FocusRequester.Default
                }
            }
            .focusGroup(),
    ) {
        if (cards?.isEmpty() == true) {
            Text(
                text = "Nothing watched yet. ${if (mediaType == MediaType.MOVIE) "Movies" else "Series"} you watch show up here.",
                style = SlateTheme.typography.bodySynopsis,
                color = SlateTheme.colors.inkSecondary,
                modifier = Modifier.padding(start = SlateSize.edgeStart, top = SlateSpace.s12),
            )
        } else {
            PosterGrid(
                cards = cards,
                gridKey = "history",
                onOpenDetail = onOpenDetail,
                modifier = Modifier.fillMaxSize(),
                startPadding = SlateSize.edgeStart,
                shelf = CardShelf.HISTORY,
                state = gridState,
                firstRequester = first,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun BrowsePane(
    mediaType: MediaType,
    subTab: CatalogSubTab,
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onOpenDetail: (String) -> Unit,
    serviceEntry: FocusRequester,
    onServiceEntryShown: (Boolean) -> Unit,
) {
    var categories by remember(mediaType) { mutableStateOf<List<VodCategoryEntity>?>(null) }
    LaunchedEffect(mediaType, syncProgress.lastSyncMs, refreshNonce) {
        categories = repository.getVodCategories(mediaType)
    }

    val items: List<BrowseItem>? = remember(subTab, mediaType, categories) {
        when (subTab) {
            CatalogSubTab.GENRES -> (if (mediaType == MediaType.MOVIE) MovieGenres else SeriesGenres)
                .map { BrowseItem(it.id?.toString().orEmpty(), it.label) }
            CatalogSubTab.PROVIDERS -> ProviderBits.MAJOR_PROVIDERS.map { BrowseItem(it.id, it.label, it.accentHex) }
            else -> categories?.map { BrowseItem(it.key, it.name) }
        }
    }
    if (items == null) {
        SlateSpinner()
        return
    }
    if (items.isEmpty()) {
        SlateEmptyState(title = "No folders", subtitle = "Your playlist didn't group these titles into folders.")
        return
    }

    var rememberedKey by rememberTab("browse_${mediaType}_$subTab", "")
    var userPicked by remember(subTab) { mutableStateOf(false) }
    val selectedKey = items.firstOrNull { it.key == rememberedKey }?.key ?: items.first().key
    var pendingKey by remember(subTab) { mutableStateOf(selectedKey) }
    // A sync can take away the folder that was open
    val wantedKey = items.firstOrNull { it.key == pendingKey }?.key ?: selectedKey
    // What the grid holds, and for which choice. A new choice shows the spinner at once, then its posters.
    var shown by remember(subTab) { mutableStateOf<Pair<String, List<MediaCardModel>>?>(null) }

    LaunchedEffect(pendingKey) {
        if (pendingKey == selectedKey) return@LaunchedEffect
        delay(200)
        userPicked = true
        rememberedKey = pendingKey
    }

    LaunchedEffect(subTab, selectedKey, syncProgress.lastSyncMs, refreshNonce) {
        // ServicePane reads its own
        if (subTab == CatalogSubTab.PROVIDERS) return@LaunchedEffect
        val rows = repository.buildCatalogSectionFeed(
            mediaType = mediaType,
            subTab = subTab,
            genreId = if (subTab == CatalogSubTab.GENRES) selectedKey.toIntOrNull() else null,
            categoryId = if (subTab == CatalogSubTab.FOLDERS) selectedKey else null,
        ).second
        val cards = rows.flatMap { it.vodItems }.distinctBy { it.itemKey }
        shown = selectedKey to cards
        // The first folder can hold nothing for this profile (e.g. Kids): step on until one does
        if (subTab == CatalogSubTab.FOLDERS && !userPicked && cards.isEmpty()) {
            val next = items.getOrNull(items.indexOfFirst { it.key == selectedKey } + 1)
            if (next != null) {
                rememberedKey = next.key
                pendingKey = next.key
            }
        }
    }

    val selectedRequester = remember(subTab) { FocusRequester() }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (items.indexOfFirst { it.key == selectedKey } - 3).coerceAtLeast(0),
    )

    Row(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .width(220.dp)
                .padding(start = SlateSize.edgeStart - SlateSpace.s14)
                .focusProperties { enter = { selectedRequester } }
                .focusGroup(),
            contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
        ) {
            items(items, key = { it.key }) { item ->
                SlateRow(
                    label = item.label,
                    accentHex = item.accentHex,
                    current = item.key == selectedKey,
                    onClick = {
                        userPicked = true
                        pendingKey = item.key
                        rememberedKey = item.key
                    },
                    onFocused = { pendingKey = item.key },
                    modifier = if (item.key == selectedKey) Modifier.focusRequester(selectedRequester) else Modifier,
                )
            }
        }
        Spacer(Modifier.width(SlateSpace.s14))
        if (subTab == CatalogSubTab.PROVIDERS) {
            val provider = ProviderBits.MAJOR_PROVIDERS.first { it.id == selectedKey }
            Box(Modifier.weight(1f)) {
                // Between two services there is only the spinner
                if (wantedKey != selectedKey) {
                    SlateSpinner()
                } else {
                    key(selectedKey) {
                        ServicePane(
                            mediaType = mediaType,
                            provider = provider,
                            repository = repository,
                            syncProgress = syncProgress,
                            refreshNonce = refreshNonce,
                            serviceRequester = selectedRequester,
                            onOpenDetail = onOpenDetail,
                            entry = serviceEntry,
                            onEntryShown = onServiceEntryShown,
                        )
                    }
                }
            }
        } else {
            PosterGrid(
                cards = shown?.takeIf { it.first == wantedKey }?.second,
                gridKey = "$subTab/${shown?.first}",
                onOpenDetail = onOpenDetail,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private const val GRID_COLUMNS = 5

/** The last focused poster and where it was. */
private class GridPlace {
    var key: String? = null
    var index = -1
}

/** Room above the first row for the focus ring, which is drawn outside the picture. */
private val GridTop = 10.dp

/** Five posters across. The focused one's name is in the gap under it, starting at its left edge. */
@Composable
internal fun PosterGrid(
    cards: List<MediaCardModel>?,
    gridKey: String,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** The first poster takes focus once, then [onFirstFocused] is called. */
    focusFirst: Boolean = false,
    onFirstFocused: () -> Unit = {},
    startPadding: Dp = SlateSpace.s8,
    /** Which menu a held OK opens. */
    shelf: CardShelf = CardShelf.OTHER,
    state: LazyGridState? = null,
    firstRequester: FocusRequester? = null,
) {
    if (cards == null) {
        SlateSpinner(modifier)
        return
    }
    if (cards.isEmpty()) {
        Text(
            text = "Nothing here yet",
            style = SlateTheme.typography.bodySynopsis,
            color = SlateTheme.colors.inkSecondary,
            modifier = modifier.padding(top = SlateSpace.s12),
        )
        return
    }
    val gridState = state ?: remember(gridKey) { LazyGridState() }
    val keys = remember(cards) { cards.map { it.itemKey } }
    // A card removed from under the focus hands it to the one that took its place
    val keeper = rememberShelfFocusKeeper(keys)
    // A list that reorders (History, after watching) takes the grid along with the last focused poster
    val place = remember(gridKey) { GridPlace() }
    SideEffect {
        val index = keys.indexOf(place.key)
        // Before this pass is laid out, so the card is never disposed on the way
        if (index >= 0 && index != place.index) gridState.requestScrollToItem(index - index % GRID_COLUMNS)
        place.index = index
    }
    val menu = LocalCardMenu.current
    val wrap = rememberGridRowWrap(gridState, GRID_COLUMNS)
    // A slice of the next row stays in view, so pressing down again always finds the poster right below
    CalmScroll(before = GridTop, after = CaptionHeight + 40.dp) {
        BoxWithConstraints(modifier) {
            val density = LocalDensity.current
            val gridWidth = with(density) { (maxWidth - startPadding - SlateSize.edgeEnd).roundToPx() }
            val gap = with(density) { SlateSize.posterGap.roundToPx() }
            val cell = (gridWidth - gap * (GRID_COLUMNS - 1)) / GRID_COLUMNS
            LazyVerticalGrid(
                columns = GridCells.Fixed(GRID_COLUMNS),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .onFocusChanged { if (!it.hasFocus) keeper.onShelfLostFocus() },
                contentPadding = PaddingValues(
                    start = startPadding,
                    end = SlateSize.edgeEnd,
                    top = GridTop,
                    bottom = SlateSize.edgeBottom,
                ),
                horizontalArrangement = Arrangement.spacedBy(SlateSize.posterGap),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
            ) {
                gridItemsIndexed(items = cards, key = { _, it -> it.itemKey }, contentType = { _, _ -> "poster" }) { index, card ->
                    var focused by remember { mutableStateOf(false) }
                    // Its name reaches over the cells beside it
                    Column(
                        Modifier
                            .zIndex(if (focused) 1f else 0f)
                            .wrapRows(wrap, index, cards.size)
                            .then(if (index == 0 && firstRequester != null) Modifier.focusRequester(firstRequester) else Modifier)
                            .focusWhen(focusFirst && index == 0),
                    ) {
                        PosterCard2x3(
                            card = card,
                            onClick = { onOpenDetail(card.itemKey) },
                            onLongClick = menu?.let { { it.open(card, shelf, onlyCard = cards.size == 1) } },
                            onFocusChanged = {
                                focused = it
                                if (it) {
                                    keeper.onCardFocused(card.itemKey)
                                    place.key = card.itemKey
                                    place.index = index
                                }
                                if (it && index == 0) onFirstFocused()
                            },
                            modifier = keeper.modifier(card.itemKey).fillMaxWidth().aspectRatio(2f / 3f),
                        )
                        Box(Modifier.fillMaxWidth().padding(top = SlateSpace.s8).height(CaptionHeight)) {
                            if (focused) GridCaption(card, (cell + gap) * (index % GRID_COLUMNS), gridWidth)
                        }
                    }
                }
            }
        }
    }
}
