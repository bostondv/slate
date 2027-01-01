package com.slate.tv.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.domain.CatalogSubTab
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.ServiceFeed
import com.slate.tv.domain.StreamingProvider
import com.slate.tv.ui.components.CardShelf
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.LocalRetryNetwork
import com.slate.tv.ui.components.MenuAction
import com.slate.tv.ui.components.SteadyRows
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.components.rememberTab
import com.slate.tv.ui.screens.MovieGenres
import com.slate.tv.ui.screens.SeriesGenres
import com.slate.tv.ui.screens.browseAllLabel
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

private val TABS = listOf(
    CatalogSubTab.DISCOVER to "Discover",
    CatalogSubTab.GENRES to "Genres",
    CatalogSubTab.PROVIDERS to "Streaming",
    CatalogSubTab.FOLDERS to "All",
    CatalogSubTab.HISTORY to "History",
)

/** A genre, streaming service or playlist folder. */
private data class Pick(val key: String, val label: String)

/** Movies or Series: the same tabs as the TV. */
@Composable
fun TouchCatalogScreen(env: TouchEnv, mediaType: MediaType, modifier: Modifier = Modifier) {
    val uiState by env.viewModel.uiState.collectAsState()
    val syncProgress by env.viewModel.syncProgress.collectAsState()
    val reload = "${syncProgress.lastSyncMs}/${uiState.refreshNonce}"
    var tab by rememberTab("catalog_$mediaType", CatalogSubTab.DISCOVER)
    var total by rememberSaveable(mediaType) { mutableIntStateOf(0) }
    LaunchedEffect(mediaType, reload) {
        // The whole library, matched or not
        total = env.repository.getVodCount(mediaType)
    }

    val colors = SlateTheme.colors
    // Keeps each tab's place while another is open
    val places = rememberSaveableStateHolder()
    Column(modifier.fillMaxSize()) {
        TouchPageHeader(
            if (mediaType == MediaType.MOVIE) "Movies" else "Series",
            count = if (total > 0) formatCount(total) else null,
        )
        TouchTabs(
            labels = TABS.map { it.second },
            selectedIndex = TABS.indexOfFirst { it.first == tab }.coerceAtLeast(0),
            onSelect = { tab = TABS[it].first },
        )
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairlineSubtle))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            places.SaveableStateProvider(tab.name) {
                when (tab) {
                    CatalogSubTab.DISCOVER -> Discover(env, mediaType, total > 0, reload, uiState.refreshNonce)
                    CatalogSubTab.HISTORY -> History(env, mediaType, reload)
                    else -> Browse(env, mediaType, tab, reload, uiState.refreshNonce)
                }
            }
        }
    }
}

@Composable
private fun Discover(env: TouchEnv, mediaType: MediaType, hasTitles: Boolean, reload: String, nonce: Int) {
    val cached = remember(mediaType) { env.repository.cachedDiscoverFeed(mediaType) }
    val steady = remember(mediaType) { SteadyRows(cached?.second) }
    var hero by remember(mediaType) { mutableStateOf(cached?.first) }
    LaunchedEffect(mediaType, reload) {
        val (fresh, rows) = env.repository.buildCatalogSectionFeed(mediaType = mediaType, subTab = CatalogSubTab.DISCOVER)
        steady.update(rows, nonce)
        hero = fresh
    }

    val rows = steady.rows
    val noun = if (mediaType == MediaType.MOVIE) "movies" else "series"
    val online = LocalIsOnline.current
    val retry = LocalRetryNetwork.current
    val listState = rememberLazyListState()
    when {
        rows == null -> TouchLoading(Modifier.fillMaxSize())
        rows.isEmpty() && !online -> TouchOfflineState(onRetry = { retry?.invoke() }, onOpenDownloads = env.openDownloads)
        // Discover needs titles found in the catalogue; the rest are still listed
        rows.isEmpty() && hasTitles -> TouchEmptyState("Nothing to discover yet", "Your $noun are all under All.")
        rows.isEmpty() -> TouchEmptyState("No $noun yet", "Titles from your playlist appear here after it syncs.")
        else -> LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = SlateSpace.s24),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
        ) {
            hero?.let { featured ->
                item(key = "featured", contentType = "featured") {
                    TouchHero(
                        hero = featured,
                        onPlay = { env.viewModel.playVod(featured.itemKey) },
                        onDetails = { env.viewModel.openDetail(featured.itemKey) },
                        height = touchHeroHeight(compact = true),
                    )
                }
            }
            items(rows, key = { it.id }, contentType = { it.cardStyle }) { row ->
                TouchFeedShelf(
                    row = row,
                    onOpen = env.viewModel::openDetail,
                    onPlayVod = { env.viewModel.playVod(it) },
                    onPlayLive = env.viewModel::playLive,
                )
            }
        }
    }
}

/** Everything of this kind the profile has watched, newest first. */
@Composable
private fun History(env: TouchEnv, mediaType: MediaType, reload: String) {
    var cards by remember(mediaType) { mutableStateOf<List<MediaCardModel>?>(null) }
    val grid = rememberSaveable(mediaType, saver = LazyGridState.Saver) { LazyGridState() }
    LaunchedEffect(mediaType, reload) {
        cards = env.repository.buildCatalogSectionFeed(mediaType = mediaType, subTab = CatalogSubTab.HISTORY)
            .second.flatMap { it.vodItems }
    }
    val shown = cards
    val noun = if (mediaType == MediaType.MOVIE) "Movies" else "Series"
    when {
        shown == null -> TouchLoading(Modifier.fillMaxSize())
        shown.isEmpty() -> Text(
            "Nothing watched yet. $noun you watch show up here.",
            style = TouchType.body,
            color = SlateTheme.colors.inkSecondary,
            modifier = Modifier.padding(horizontal = touchEdge(), vertical = SlateSpace.s16),
        )
        else -> TouchPosterGrid(shown, onOpen = { env.viewModel.openDetail(it.itemKey) }, state = grid, shelf = CardShelf.HISTORY)
    }
}

/** Genres, services or folders: a row of them over the posters on a phone, a list beside them on a tablet. */
@Composable
private fun Browse(env: TouchEnv, mediaType: MediaType, tab: CatalogSubTab, reload: String, nonce: Int) {
    var categories by remember(mediaType) { mutableStateOf<List<VodCategoryEntity>?>(null) }
    LaunchedEffect(mediaType, reload) { categories = env.repository.getVodCategories(mediaType) }

    val picks: List<Pick>? = remember(tab, mediaType, categories) {
        when (tab) {
            CatalogSubTab.GENRES -> (if (mediaType == MediaType.MOVIE) MovieGenres else SeriesGenres)
                .map { Pick(it.id?.toString().orEmpty(), if (it.id == null) "All" else it.label) }
            CatalogSubTab.PROVIDERS -> ProviderBits.MAJOR_PROVIDERS.map { Pick(it.id, it.label) }
            else -> categories?.map { Pick(it.key, it.name) }
        }
    }
    if (picks == null) {
        TouchLoading(Modifier.fillMaxSize())
        return
    }
    if (picks.isEmpty()) {
        TouchEmptyState("No folders", "Your playlist didn't group these titles into folders.")
        return
    }

    var remembered by rememberTab("browse_${mediaType}_$tab", "")
    var userPicked by rememberSaveable(tab) { mutableStateOf(false) }
    val selected = picks.indexOfFirst { it.key == remembered }.coerceAtLeast(0)
    val selectedKey = picks[selected].key
    fun pick(key: String) {
        userPicked = true
        remembered = key
    }

    // Held above the two layouts, so turning the device keeps the place
    val grid = rememberSaveable(selectedKey, saver = LazyGridState.Saver) { LazyGridState() }
    var shown by remember(tab) { mutableStateOf<Pair<String, List<MediaCardModel>>?>(null) }
    LaunchedEffect(tab, selectedKey, reload) {
        // A service's page reads its own
        if (tab == CatalogSubTab.PROVIDERS) return@LaunchedEffect
        val rows = env.repository.buildCatalogSectionFeed(
            mediaType = mediaType,
            subTab = tab,
            genreId = if (tab == CatalogSubTab.GENRES) selectedKey.toIntOrNull() else null,
            categoryId = if (tab == CatalogSubTab.FOLDERS) selectedKey else null,
        ).second
        val cards = rows.flatMap { it.vodItems }.distinctBy { it.itemKey }
        shown = selectedKey to cards
        // The first folder can hold nothing for this profile (e.g. Kids): step on until one does
        if (tab == CatalogSubTab.FOLDERS && !userPicked && cards.isEmpty()) {
            picks.getOrNull(selected + 1)?.let { remembered = it.key }
        }
    }

    val content: @Composable () -> Unit = {
        if (tab == CatalogSubTab.PROVIDERS) {
            Service(env, mediaType, ProviderBits.MAJOR_PROVIDERS.first { it.id == selectedKey }, reload, nonce, grid)
        } else {
            // A folder keeps the playlist's own order
            val cards = shown?.takeIf { it.first == selectedKey }?.second
            Grid(env, mediaType, cards, grid, byTaste = tab != CatalogSubTab.FOLDERS)
        }
    }

    if (LocalFormFactor.current == FormFactor.TABLET) {
        val list = rememberLazyListState((selected - 3).coerceAtLeast(0))
        Row(Modifier.fillMaxSize()) {
            LazyColumn(
                state = list,
                modifier = Modifier.width(200.dp).fillMaxHeight(),
                contentPadding = PaddingValues(start = touchEdge(), top = SlateSpace.s8, bottom = SlateSpace.s24),
            ) {
                items(picks, key = { it.key }) { item ->
                    PickRow(item.label, item.key == selectedKey) { pick(item.key) }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
        }
    } else {
        val row = rememberLazyListState((selected - 1).coerceAtLeast(0))
        Column(Modifier.fillMaxSize()) {
            LazyRow(
                state = row,
                contentPadding = PaddingValues(horizontal = touchEdge()),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s24),
            ) {
                itemsIndexed(picks, key = { _, item -> item.key }) { _, item ->
                    PickTab(item.label, item.key == selectedKey) { pick(item.key) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}

@Composable
private fun PickTab(label: String, picked: Boolean, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    Column(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .selectable(selected = picked, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s4, Alignment.CenterVertically),
    ) {
        Text(label, style = TouchType.rowTitle, color = if (picked) colors.inkPrimary else colors.inkSecondary, maxLines = 1)
        Box(Modifier.width(24.dp).height(2.dp).background(colors.inkPrimary.copy(alpha = if (picked) 1f else 0f)))
    }
}

@Composable
private fun PickRow(label: String, picked: Boolean, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .selectable(selected = picked, role = Role.Tab, onClick = onClick)
            .padding(end = SlateSpace.s12),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s4, Alignment.CenterVertically),
    ) {
        Text(
            label,
            style = TouchType.button,
            color = if (picked) colors.inkPrimary else colors.inkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.width(24.dp).height(2.dp).background(colors.inkPrimary.copy(alpha = if (picked) 1f else 0f)))
    }
}

/** How many there are and the order they are in, over the posters. Null [cards] is still loading. */
@Composable
private fun Grid(
    env: TouchEnv,
    mediaType: MediaType,
    cards: List<MediaCardModel>?,
    state: LazyGridState,
    /** Whether "Recommended" leans on the profile's taste. */
    byTaste: Boolean = true,
) {
    if (cards == null) {
        TouchLoading(Modifier.fillMaxSize())
        return
    }
    if (cards.isEmpty()) {
        TouchEmptyState("Nothing here yet", "Titles from your playlist appear here after it syncs.")
        return
    }
    val colors = SlateTheme.colors
    var sort by rememberTab("touch_catalog_sort", CatalogSort.NEWEST)
    var sorting by rememberSaveable { mutableStateOf(false) }
    val nudge = byTaste && sort == CatalogSort.PLAYLIST
    val nonce = env.viewModel.uiState.collectAsState().value.refreshNonce
    // Null until taste has been applied, so the posters don't jump once they are up
    var recommended by remember(cards) { mutableStateOf<List<MediaCardModel>?>(null) }
    LaunchedEffect(cards, nudge, nonce) {
        if (nudge) recommended = env.repository.recommendedOrder(cards)
    }
    val sorted = remember(cards, sort, recommended) { if (nudge) recommended else sortCards(cards, sort) }
    val noun = when {
        mediaType == MediaType.SERIES -> "series"
        cards.size == 1 -> "movie"
        else -> "movies"
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = touchEdge(), end = SlateSpace.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${formatCount(cards.size)} $noun", style = TouchType.meta, color = colors.inkSecondary, modifier = Modifier.weight(1f))
            Row(
                modifier = Modifier.heightIn(min = 48.dp).touchClickable { sorting = true }.padding(horizontal = SlateSpace.s8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(sort.label, style = TouchType.rowTitle, color = colors.inkPrimary)
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(20.dp))
            }
        }
        if (sorted == null) {
            TouchLoading(Modifier.weight(1f).fillMaxWidth())
        } else {
            TouchPosterGrid(sorted, onOpen = { env.viewModel.openDetail(it.itemKey) }, modifier = Modifier.weight(1f), state = state)
        }
    }
    if (sorting) {
        TouchMenuSheet(
            title = "Sort",
            actions = CatalogSort.entries.map { choice ->
                MenuAction(choice.label, checked = choice == sort) {
                    sort = choice
                    sorting = false
                    state.requestScrollToItem(0)
                }
            },
            onDismiss = { sorting = false },
        )
    }
}

/** One service's page: its shelves, then everything it has. */
@Composable
private fun Service(
    env: TouchEnv,
    mediaType: MediaType,
    provider: StreamingProvider,
    reload: String,
    nonce: Int,
    grid: LazyGridState,
) {
    var feed by remember(provider.id) { mutableStateOf<ServiceFeed?>(null) }
    val steady = remember(provider.id) { SteadyRows() }
    var browsingAll by rememberSaveable(provider.id) { mutableStateOf(false) }
    val listState = rememberSaveable(provider.id, saver = androidx.compose.foundation.lazy.LazyListState.Saver) {
        androidx.compose.foundation.lazy.LazyListState()
    }
    LaunchedEffect(provider.id, reload) {
        val latest = env.repository.buildServiceFeed(mediaType, provider.bit)
        steady.update(latest.shelves, nonce)
        feed = latest
    }

    val current = feed
    val shelves = steady.rows
    if (current == null || shelves == null) {
        TouchLoading(Modifier.fillMaxSize())
        return
    }
    if (current.all.isEmpty() && shelves.isEmpty()) {
        TouchEmptyState("Nothing here yet", "Your playlist has nothing from ${provider.label}.")
        return
    }
    BackHandler(enabled = browsingAll) { browsingAll = false }
    if (browsingAll) {
        Column(Modifier.fillMaxSize()) {
            TouchSecondaryButton("Back to ${provider.label}", { browsingAll = false })
            Box(Modifier.weight(1f)) { Grid(env, mediaType, current.all, grid) }
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = SlateSpace.s24),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        items(shelves, key = { it.id }, contentType = { it.cardStyle }) { row ->
            TouchFeedShelf(
                row = row,
                onOpen = env.viewModel::openDetail,
                onPlayVod = { env.viewModel.playVod(it) },
                onPlayLive = env.viewModel::playLive,
            )
        }
        if (current.all.isNotEmpty()) {
            item(key = "browse_all", contentType = "browse_all") {
                TouchSecondaryButton(
                    browseAllLabel(current.all.size, mediaType),
                    { browsingAll = true },
                    Modifier.padding(horizontal = SlateSpace.s4),
                    Icons.Rounded.GridView,
                )
            }
        }
    }
}
