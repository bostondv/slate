package com.slate.tv.ui.screens

import com.slate.tv.ui.components.SteadyRows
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import androidx.compose.ui.text.style.TextOverflow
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
import com.slate.tv.ui.components.CaptionLine
import com.slate.tv.ui.components.MetaLine
import com.slate.tv.ui.components.LocalCardMenu
import com.slate.tv.ui.components.PosterCard2x3
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SizedImage
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlatePlaceholderShelves
import com.slate.tv.ui.components.SlateRow
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.cardMeta
import com.slate.tv.ui.components.cleanSynopsis
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.components.heroScrim
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.rememberTab
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay

private data class TmdbGenreOption(val id: Int?, val label: String)

private val MovieGenres = listOf(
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

private val SeriesGenres = listOf(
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

private val DiscoverPictureHeight = 310.dp
private val DiscoverTextHeight = 168.dp

/**
 * Movies and Series: Discover (a picture that follows the focused poster, shelves under it), and
 * Genres, Streaming and All, each a text list on the left with posters on the right.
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
        )
    }
    val header: @Composable () -> Unit = {
        SubNavBar(
            sectionTitle = sectionTitle,
            sectionAccentHex = 0L,
            tabs = tabs,
            selectedTab = selectedSubTab,
            onSelectTab = { selectedSubTab = it },
            statusCue = if (total > 0) formatCount(total) else "",
        )
    }

    if (selectedSubTab == CatalogSubTab.DISCOVER) {
        DiscoverPane(mediaType, repository, syncProgress, refreshNonce, onOpenDetail, onPlayLive, header, modifier)
    } else {
        Column(modifier = modifier.fillMaxSize()) {
            header()
            BrowsePane(mediaType, selectedSubTab, repository, syncProgress, refreshNonce, onOpenDetail)
        }
    }
}

@Composable
private fun DiscoverPane(
    mediaType: MediaType,
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onOpenDetail: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val steady = remember(mediaType) { SteadyRows(repository.cachedDiscoverFeed(mediaType)) }
    var first by remember(mediaType) { mutableStateOf(steady.rows?.firstPicture()) }
    val focused = remember(mediaType) { mutableStateOf<MediaCardModel?>(null) }
    val shown = remember(mediaType) { mutableStateOf<MediaCardModel?>(null) }
    val listState = rememberLazyListState()
    val carouselStates = rememberCarouselScrollStates(pageKey = mediaType)
    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }
    val onVodFocus = remember(focused) { { card: MediaCardModel -> focused.value = card } }

    LaunchedEffect(mediaType, syncProgress.lastSyncMs, refreshNonce) {
        val feed = repository.buildCatalogSectionFeed(mediaType = mediaType, subTab = CatalogSubTab.DISCOVER).second
        steady.update(feed, refreshNonce)
        first = feed.firstPicture()
    }
    // The picture follows focus once it settles
    LaunchedEffect(focused.value) {
        val card = focused.value ?: return@LaunchedEffect
        delay(180)
        shown.value = card
    }

    Box(modifier = modifier.fillMaxSize()) {
        DiscoverPicture(shown, first)
        Column(modifier = Modifier.fillMaxSize()) {
            header()
            val loaded = steady.rows
            when {
                loaded == null -> SlatePlaceholderShelves(topSpace = 188)
                loaded.isEmpty() -> SlateEmptyState(
                    title = "No ${if (mediaType == MediaType.MOVIE) "movies" else "series"} yet",
                    subtitle = "Titles from your playlist appear here after it syncs.",
                )
                else -> {
                    DiscoverText(shown, first)
                    val shelves = loaded.arriving(key = mediaType)
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .onFocusChanged { steady.onCardsFocusChanged(it.hasFocus) },
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                        contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
                    ) {
                        items(shelves, key = { it.id }, contentType = { it.cardStyle }) { row ->
                            ShelfRowSection(
                                row = row,
                                onVodClick = onVodClick,
                                onLiveClick = onLiveClick,
                                onVodFocus = onVodFocus,
                                rowListState = carouselStates.stateFor(row.id),
                                topMargin = 0.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun List<ShelfRowModel>.firstPicture(): MediaCardModel? = firstNotNullOfOrNull { it.vodItems.firstOrNull() }

/** Reads the settled card here so only the picture recomposes when it changes. */
@Composable
private fun DiscoverPicture(shown: State<MediaCardModel?>, first: MediaCardModel?) {
    val card = shown.value ?: first ?: return
    // A coming title's poster is often only its name, which would show twice behind the words
    val url = card.backdropUrl.ifBlank { card.posterUrl.takeIf { card.dateLabel.isBlank() }.orEmpty() }
    if (url.isBlank()) return
    SizedImage(
        url = url,
        widthPx = 1280,
        heightPx = 720,
        modifier = Modifier
            .fillMaxWidth()
            .height(DiscoverPictureHeight)
            .heroScrim(SlateTheme.colors.canvas),
    )
}

@Composable
private fun DiscoverText(shown: State<MediaCardModel?>, first: MediaCardModel?) {
    val colors = SlateTheme.colors
    val card = shown.value ?: first
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(DiscoverTextHeight)
            .padding(start = SlateSize.edgeStart, bottom = SlateSpace.s16),
        contentAlignment = Alignment.BottomStart,
    ) {
        if (card == null) return@Box
        Column(modifier = Modifier.widthIn(max = 560.dp)) {
            Text(
                text = card.title,
                style = SlateTheme.typography.displayHero,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(SlateSpace.s8))
            MetaLine(text = cardMeta(card), rating = card.rating)
            val synopsis = cleanSynopsis(card.synopsis)
            if (synopsis.isNotBlank()) {
                Spacer(Modifier.height(SlateSpace.s8))
                Text(
                    text = synopsis,
                    style = SlateTheme.typography.bodySynopsis,
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
        SlatePlaceholderShelves()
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
    // What the grid holds. The old posters stay until the new ones are ready.
    var shown by remember(subTab) { mutableStateOf<Pair<String, List<MediaCardModel>>?>(null) }

    LaunchedEffect(pendingKey) {
        if (pendingKey == selectedKey) return@LaunchedEffect
        delay(200)
        userPicked = true
        rememberedKey = pendingKey
    }

    LaunchedEffect(subTab, selectedKey, syncProgress.lastSyncMs, refreshNonce) {
        val rows = repository.buildCatalogSectionFeed(
            mediaType = mediaType,
            subTab = subTab,
            genreId = if (subTab == CatalogSubTab.GENRES) selectedKey.toIntOrNull() else null,
            providerBit = if (subTab == CatalogSubTab.PROVIDERS) {
                ProviderBits.MAJOR_PROVIDERS.firstOrNull { it.id == selectedKey }?.bit
            } else {
                null
            },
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
    val focused = remember(subTab) { mutableStateOf<MediaCardModel?>(null) }

    Row(modifier = Modifier.fillMaxSize().padding(bottom = SlateSize.edgeBottom)) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .width(220.dp)
                .padding(start = SlateSize.edgeStart - SlateSpace.s14)
                .focusProperties { enter = { selectedRequester } }
                .focusGroup(),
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
        PosterGrid(
            cards = shown?.second,
            gridKey = "$subTab/${shown?.first}",
            focused = focused,
            onOpenDetail = onOpenDetail,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Five posters across, with the focused one named on a fixed line underneath. */
@Composable
private fun PosterGrid(
    cards: List<MediaCardModel>?,
    gridKey: String,
    focused: androidx.compose.runtime.MutableState<MediaCardModel?>,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridState = remember(gridKey) { LazyGridState() }
    val menu = LocalCardMenu.current
    Column(modifier = modifier) {
        if (cards != null && cards.isEmpty()) {
            Text(
                text = "Nothing here yet",
                style = SlateTheme.typography.bodySynopsis,
                color = SlateTheme.colors.inkSecondary,
                modifier = Modifier.weight(1f).padding(top = SlateSpace.s12),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(5),
                state = gridState,
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { if (!it.hasFocus) focused.value = null },
                contentPadding = PaddingValues(start = SlateSpace.s4, end = SlateSize.edgeEnd, top = SlateSpace.s4, bottom = SlateSpace.s4),
                horizontalArrangement = Arrangement.spacedBy(SlateSize.posterGap),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s14),
            ) {
                gridItems(items = cards.orEmpty(), key = { it.itemKey }, contentType = { "poster" }) { card ->
                    PosterCard2x3(
                        card = card,
                        onClick = { onOpenDetail(card.itemKey) },
                        onLongClick = menu?.let { { it.open(card) } },
                        onFocusChanged = { if (it) focused.value = card },
                        modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                    )
                }
            }
        }
        CaptionLine(card = focused, modifier = Modifier.padding(start = SlateSpace.s4, top = SlateSpace.s8))
    }
}
