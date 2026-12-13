package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
    var selectedCategoryId by remember(mediaType) { mutableStateOf<String?>(null) }

    var isLoading by remember { mutableStateOf(true) }
    var activeHero by remember { mutableStateOf<HeroStageModel?>(null) }
    val pendingHeroFlow = remember { MutableStateFlow<HeroStageModel?>(null) }
    var rows by remember { mutableStateOf<List<ShelfRowModel>>(emptyList()) }

    val pageKey = mediaType to selectedSubTab
    val columnListState = remember(pageKey) { LazyListState() }
    val carouselStates = rememberCarouselScrollStates(pageKey = pageKey)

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
        listOf(
            CatalogSubTab.DISCOVER,
            CatalogSubTab.GENRES,
            CatalogSubTab.PROVIDERS,
            CatalogSubTab.FOLDERS,
        ).map { SubNavTabItem(it, it.label) }
    }

    LaunchedEffect(mediaType, syncProgress.lastSyncMs) {
        categories = repository.getVodCategories(mediaType)
        if (selectedCategoryId == null && categories.isNotEmpty()) {
            selectedCategoryId = categories.first().categoryId
        }
    }

    LaunchedEffect(
        mediaType,
        selectedSubTab,
        selectedGenreId,
        selectedProviderBit,
        selectedCategoryId,
        syncProgress.lastSyncMs,
        refreshNonce,
    ) {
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
        else -> if (syncProgress.matchedVodCount > 0) {
            val formatted = intFormat.format(syncProgress.matchedVodCount)
            val noun = if (mediaType == MediaType.MOVIE) {
                if (syncProgress.matchedVodCount == 1) "movie" else "movies"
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
                                onClick = { selectedCategoryId = cat.categoryId },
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

            rows.isEmpty() -> {
                val (emptyTitle, emptySub) = when (selectedSubTab) {
                    CatalogSubTab.SAVED -> "No Saved $sectionTitle" to "Save titles from any detail page to build your watchlist."
                    CatalogSubTab.HISTORY -> "No Watch History" to "Titles you start watching will appear here."
                    CatalogSubTab.FOLDERS -> "No Folder Matches" to "Select a playlist folder above or sync your playlist."
                    else -> "No $sectionTitle Found" to "No titles matched this filter in your active playlist."
                }
                SlateEmptyState(title = emptyTitle, subtitle = emptySub)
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

                    items(rows, key = { it.id }, contentType = { it.cardStyle }) { row ->
                        ShelfRowSection(
                            row = row,
                            onVodClick = onVodClick,
                            onLiveClick = onLiveClick,
                            onVodFocus = onVodFocus,
                            onLiveFocus = onLiveFocus,
                            showMediaTypeTag = false,
                            rowListState = carouselStates.stateFor(row.id),
                        )
                    }
                }
            }
        }
    }
}
