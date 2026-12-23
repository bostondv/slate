package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.HeroStage
import com.slate.tv.ui.components.PosterCard2x3
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateFilterChip
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.components.toHeroStageModel
import com.slate.tv.ui.theme.SlateTheme
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private data class TmdbGenreOption(val id: Int?, val label: String)

private val MovieGenres = listOf(
    TmdbGenreOption(null, "All Genres"),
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
    TmdbGenreOption(null, "All Genres"),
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

/**
 * Powers both Movies and Series sections with SubNavBar (Discover · Genres · Streaming · Browse All),
 * TMDB genre chips, streaming provider chips, and raw Xtream category folder picker.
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
    val colors = SlateTheme.colors
    val sectionTitle = if (mediaType == MediaType.MOVIE) "Movies" else "Series"
    val sectionAccentHex = if (mediaType == MediaType.MOVIE) 0xFF3B82F6 else 0xFF8B5CF6
    val genreOptions = remember(mediaType) {
        if (mediaType == MediaType.MOVIE) MovieGenres else SeriesGenres
    }

    var selectedSubTab by remember(mediaType) { mutableStateOf(CatalogSubTab.DISCOVER) }
    var selectedGenreId by remember(mediaType) { mutableStateOf<Int?>(null) }
    var selectedProviderBit by remember(mediaType) { mutableStateOf<Long?>(ProviderBits.MAJOR_PROVIDERS.first().bit) }
    var categories by remember(mediaType) { mutableStateOf<List<VodCategoryEntity>>(emptyList()) }
    var categoriesLoaded by remember(mediaType) { mutableStateOf(false) }
    var selectedCategoryId by remember(mediaType) { mutableStateOf<String?>(null) }
    var userPickedCategory by remember(mediaType) { mutableStateOf(false) }

    var isLoading by remember { mutableStateOf(true) }
    var sectionTotalCount by remember(mediaType) { mutableIntStateOf(0) }
    var activeHero by remember { mutableStateOf<HeroStageModel?>(null) }
    val pendingHeroFlow = remember { MutableStateFlow<HeroStageModel?>(null) }
    var rows by remember { mutableStateOf<List<ShelfRowModel>>(emptyList()) }

    val scope = rememberCoroutineScope()
    val pageKey = mediaType to selectedSubTab
    val columnListState = remember(pageKey) { LazyListState() }
    val gridState = remember(mediaType, selectedSubTab, selectedGenreId, selectedCategoryId) { LazyGridState() }
    val carouselStates = rememberCarouselScrollStates(pageKey = pageKey)
    val isGridSubTab = selectedSubTab == CatalogSubTab.GENRES || selectedSubTab == CatalogSubTab.FOLDERS
    val allCards = remember(rows) { rows.flatMap { it.vodItems }.distinctBy { it.itemKey } }

    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }
    val noOpFocus = remember { { _: Boolean -> } }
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
        listOf(
            CatalogSubTab.DISCOVER,
            CatalogSubTab.GENRES,
            CatalogSubTab.PROVIDERS,
            CatalogSubTab.FOLDERS,
        ).map { SubNavTabItem(it, it.label) }
    }

    LaunchedEffect(mediaType, syncProgress.lastSyncMs, refreshNonce) {
        val loadedCategories = repository.getVodCategories(mediaType)
        categories = loadedCategories
        if (loadedCategories.isEmpty()) {
            selectedCategoryId = null
        } else if (selectedCategoryId == null || loadedCategories.none { it.categoryId == selectedCategoryId }) {
            selectedCategoryId = loadedCategories.first().categoryId
        }
        categoriesLoaded = true
        // Whole library (matched or not), not just the TMDB-matched Genres subset
        sectionTotalCount = repository.getVodCount(mediaType)
    }

    LaunchedEffect(
        mediaType,
        selectedSubTab,
        selectedGenreId,
        selectedProviderBit,
        selectedCategoryId,
        categoriesLoaded,
        syncProgress.lastSyncMs,
        refreshNonce,
    ) {
        if (selectedSubTab == CatalogSubTab.FOLDERS && !categoriesLoaded) return@LaunchedEffect
        isLoading = true
        val (hero, feedRows) = repository.buildCatalogSectionFeed(
            mediaType = mediaType,
            subTab = selectedSubTab,
            genreId = if (selectedSubTab == CatalogSubTab.GENRES) selectedGenreId else null,
            providerBit = if (selectedSubTab == CatalogSubTab.PROVIDERS) selectedProviderBit else null,
            categoryId = if (selectedSubTab == CatalogSubTab.FOLDERS) selectedCategoryId else null,
        )
        rows = feedRows
        activeHero = hero
        pendingHeroFlow.value = null
        isLoading = false
    }

    // The auto-selected first Browse All folder can hold nothing for this profile (e.g. Kids);
    // step forward to the first folder with titles until the user picks one themselves.
    LaunchedEffect(isLoading, rows, selectedSubTab, selectedCategoryId, categories) {
        if (selectedSubTab != CatalogSubTab.FOLDERS || isLoading || userPickedCategory) return@LaunchedEffect
        if (rows.isNotEmpty()) return@LaunchedEffect
        val idx = categories.indexOfFirst { it.categoryId == selectedCategoryId }
        if (idx >= 0 && idx < categories.lastIndex) selectedCategoryId = categories[idx + 1].categoryId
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

    val intFormat = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val statusCue = when (selectedSubTab) {
        CatalogSubTab.FOLDERS -> if (categories.isNotEmpty()) {
            val formatted = intFormat.format(categories.size)
            if (categories.size == 1) "$formatted category" else "$formatted categories"
        } else {
            ""
        }
        else -> if (sectionTotalCount > 0) {
            val formatted = intFormat.format(sectionTotalCount)
            val noun = if (mediaType == MediaType.MOVIE) {
                if (sectionTotalCount == 1) "movie" else "movies"
            } else {
                "series"
            }
            "$formatted $noun"
        } else {
            ""
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        SubNavBar(
            sectionTitle = sectionTitle,
            sectionAccentHex = sectionAccentHex,
            tabs = tabs,
            selectedTab = selectedSubTab,
            onSelectTab = { selectedSubTab = it },
            statusCue = statusCue,
        )

        // Contextual level-3 filter chips when on Genres, Providers, or Folders
        when (selectedSubTab) {
            CatalogSubTab.GENRES -> {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusGroup(),
                    contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s12),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
                    items(genreOptions, key = { it.label }, contentType = { "chip" }) { genre ->
                        SlateFilterChip(
                            label = genre.label,
                            selected = selectedGenreId == genre.id,
                            onClick = { selectedGenreId = genre.id },
                        )
                    }
                }
            }

            CatalogSubTab.PROVIDERS -> {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusGroup(),
                    contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s12),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
                    items(ProviderBits.MAJOR_PROVIDERS, key = { it.id }, contentType = { "chip" }) { provider ->
                        SlateFilterChip(
                            label = provider.label,
                            selected = selectedProviderBit == provider.bit,
                            accentHex = provider.accentHex,
                            onClick = { selectedProviderBit = provider.bit },
                        )
                    }
                }
            }

            CatalogSubTab.FOLDERS -> {
                if (categories.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusGroup(),
                        contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s12),
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                    ) {
                        items(categories, key = { it.categoryId }, contentType = { "chip" }) { cat ->
                            SlateFilterChip(
                                label = cat.name,
                                selected = selectedCategoryId == cat.categoryId,
                                onClick = {
                                    userPickedCategory = true
                                    selectedCategoryId = cat.categoryId
                                },
                            )
                        }
                    }
                }
            }

            else -> Unit
        }

        when {
            isLoading -> {
                SlateLoadingState(message = "Loading $sectionTitle…")
            }

            rows.isEmpty() || (isGridSubTab && allCards.isEmpty()) -> {
                val (emptyTitle, emptySub) = when (selectedSubTab) {
                    CatalogSubTab.SAVED -> "No Saved $sectionTitle" to "Save titles from any detail page to build your watchlist."
                    CatalogSubTab.HISTORY -> "No Watch History" to "Titles you start watching will appear here."
                    CatalogSubTab.FOLDERS -> "No Folder Matches" to "Select a playlist folder above or sync your playlist."
                    else -> "No $sectionTitle Found" to "No titles matched this filter in your active playlist."
                }
                SlateEmptyState(title = emptyTitle, subtitle = emptySub)
            }

            isGridSubTab -> {
                val gridHeaderTitle = rows.firstOrNull()?.title ?: when (selectedSubTab) {
                    CatalogSubTab.GENRES -> genreOptions.firstOrNull { it.id == selectedGenreId }?.label ?: "All Genres"
                    CatalogSubTab.FOLDERS -> categories.firstOrNull { it.categoryId == selectedCategoryId }?.name ?: sectionTitle
                    else -> sectionTitle
                }
                val gridAccentHex = rows.firstOrNull()?.accentHex ?: sectionAccentHex
                val countLabel = remember(allCards.size, mediaType) {
                    val formatted = intFormat.format(allCards.size)
                    val noun = if (mediaType == MediaType.MOVIE) {
                        if (allCards.size == 1) "movie" else "movies"
                    } else {
                        "series"
                    }
                    "$formatted $noun"
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = SlateSpace.s36,
                        end = SlateSpace.s36,
                        top = SlateSpace.s8,
                        bottom = SlateSpace.s44,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s16),
                ) {
                    item(
                        key = "grid_header",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "grid_header",
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = SlateSize.savilleBlockWidth, height = SlateSize.savilleBlockHeight)
                                    .background(Color(gridAccentHex)),
                            )
                            Spacer(modifier = Modifier.width(SlateSpace.s10))
                            Text(
                                text = gridHeaderTitle,
                                style = SlateTheme.typography.rowHeading,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = countLabel,
                                style = SlateTheme.typography.metaTabular,
                                color = colors.inkMuted,
                                maxLines = 1,
                            )
                        }
                    }

                    gridItems(
                        items = allCards,
                        key = { it.itemKey },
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

            else -> {
                LazyColumn(
                    state = columnListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = if (selectedSubTab == CatalogSubTab.DISCOVER) 0.dp else 8.dp,
                        bottom = 44.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s24),
                ) {
                    if (activeHero != null && selectedSubTab == CatalogSubTab.DISCOVER) {
                        item(key = "catalog_hero", contentType = "hero") {
                            val hero = activeHero!!
                            HeroStage(
                                hero = hero,
                                onPlayClick = { onPlayVod(hero.itemKey) },
                                onSourcesClick = { onOpenDetail(hero.itemKey) },
                            )
                        }
                    }

                    itemsIndexed(rows, key = { _, it -> it.id }, contentType = { _, it -> it.cardStyle }) { rowIndex, row ->
                        val rowVodFocus = remember(rowIndex, onVodFocus, columnListState, selectedSubTab) {
                            { card: MediaCardModel ->
                                if (rowIndex == 0 &&
                                    selectedSubTab == CatalogSubTab.DISCOVER &&
                                    (columnListState.firstVisibleItemIndex > 0 || columnListState.firstVisibleItemScrollOffset > 0)
                                ) {
                                    scope.launch { columnListState.scrollToItem(0) }
                                }
                                onVodFocus(card)
                            }
                        }
                        val rowLiveFocus = remember(rowIndex, onLiveFocus, columnListState, selectedSubTab) {
                            { live: LiveCardModel ->
                                if (rowIndex == 0 &&
                                    selectedSubTab == CatalogSubTab.DISCOVER &&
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
                            showMediaTypeTag = false,
                            rowListState = carouselStates.stateFor(row.id),
                        )
                    }
                }
            }
        }
    }
}
