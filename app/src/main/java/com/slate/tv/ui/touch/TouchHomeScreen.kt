package com.slate.tv.ui.touch

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.LocalRetryNetwork
import com.slate.tv.ui.components.SteadyRows
import com.slate.tv.ui.components.updateProblem
import com.slate.tv.ui.screens.warmSections
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Home: Featured over the same shelves as the TV's. */
@Composable
fun TouchHomeScreen(env: TouchEnv, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val repository = env.repository
    val uiState by viewModel.uiState.collectAsState()
    val syncProgress by viewModel.syncProgress.collectAsState()
    val colors = SlateTheme.colors
    val isOnline = LocalIsOnline.current
    val retryNetwork = LocalRetryNetwork.current
    val scope = rememberCoroutineScope()
    val phone = LocalFormFactor.current == FormFactor.PHONE

    val cached = remember { repository.cachedHomeFeed }
    var isLoading by remember { mutableStateOf(cached == null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var hero by remember { mutableStateOf(cached?.first) }
    val steady = remember { SteadyRows(cached?.second) }
    val rows = steady.rows.orEmpty()
    val listState = rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 80 } }

    // Shelves don't move under someone who is down among them
    val downThePage by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    LaunchedEffect(downThePage) { steady.onCardsFocusChanged(downThePage) }

    LaunchedEffect(syncProgress.lastSyncMs, syncProgress.isRunning, uiState.refreshNonce) {
        isRefreshing = true
        try {
            if (steady.rows.isNullOrEmpty()) {
                isLoading = true
                repository.loadSavedHomeFeed()?.let { (savedHero, savedRows) ->
                    steady.update(savedRows, uiState.refreshNonce)
                    hero = savedHero
                    isLoading = false
                }
            }
            val (freshHero, freshRows) = repository.buildHomeFeed()
            steady.update(freshRows, uiState.refreshNonce)
            if (hero == null || freshHero != null) hero = freshHero
            isLoading = false
        } finally {
            isRefreshing = false
        }
    }

    LaunchedEffect(isRefreshing, rows.isEmpty()) {
        if (!isRefreshing && rows.isNotEmpty()) warmSections(repository)
    }

    ReportDrawnWhen { rows.isNotEmpty() }

    if (rows.isEmpty()) {
        Column(modifier.fillMaxSize()) {
            TouchPageHeader(null)
            when {
                isLoading -> TouchLoading(Modifier.weight(1f).fillMaxWidth())
                !isOnline && !syncProgress.isRunning -> TouchOfflineState(
                    onRetry = {
                        retryNetwork?.invoke()
                        if (isOnline) scope.launch { repository.syncAll(forceSnapshotRefresh = false) }
                    },
                    onOpenDownloads = env.openDownloads,
                )
                syncProgress.isRunning -> TouchEmptyState(
                    title = "Getting your library ready",
                    body = syncProgress.detail.ifBlank { "Reading movies, series and channels from your playlist." },
                )
                !syncProgress.error.isNullOrBlank() -> {
                    var cooldown by remember(syncProgress.error) { mutableIntStateOf(15) }
                    LaunchedEffect(cooldown) {
                        if (cooldown > 0) {
                            delay(1_000)
                            cooldown--
                        }
                    }
                    TouchEmptyState(
                        title = "Couldn't load your playlist",
                        body = syncProgress.error.orEmpty(),
                        actionLabel = if (cooldown > 0) "Retry in ${cooldown}s" else "Retry",
                        onAction = {
                            if (cooldown == 0) {
                                cooldown = 15
                                scope.launch { repository.syncAll(forceSnapshotRefresh = false) }
                            }
                        },
                        secondaryLabel = "Manage sources",
                        onSecondary = { env.openSettings() },
                    )
                }
                else -> TouchEmptyState(
                    title = "Nothing to watch yet",
                    body = "Add or update a source in Settings to fill Home.",
                    actionLabel = "Manage sources",
                    onAction = { env.openSettings() },
                )
            }
        }
        return
    }

    val status = when {
        !isOnline -> ""
        syncProgress.isRunning -> syncProgress.detail.ifBlank { syncProgress.stage }
        !syncProgress.error.isNullOrBlank() -> updateProblem(syncProgress.error)
        else -> ""
    }
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = SlateSpace.s24),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
        ) {
            val featured = hero
            if (featured != null) {
                item(key = "hero", contentType = "hero") {
                    TouchHero(
                        hero = featured,
                        onPlay = {
                            if (featured.isLive) viewModel.playLive(featured.itemKey) else viewModel.playVod(featured.itemKey)
                        },
                        onDetails = { viewModel.openDetail(featured.itemKey) },
                    )
                }
            } else {
                item(key = "top", contentType = "top") {
                    Box(Modifier.statusBarsPadding().height(if (phone) 56.dp else SlateSpace.s24))
                }
            }
            items(rows, key = { it.id }, contentType = { it.cardStyle }) { row ->
                TouchFeedShelf(
                    row = row,
                    onOpen = viewModel::openDetail,
                    onPlayVod = { viewModel.playVod(it) },
                    onPlayLive = env.viewModel::playLive,
                )
            }
        }
        // The phone reaches search and profiles only here, so it stays; it turns solid over the shelves
        Column(Modifier.fillMaxWidth().background(if (scrolled) colors.canvas else colors.canvas.copy(alpha = 0f))) {
            if (phone) {
                TouchPageHeader(null)
            } else {
                Box(Modifier.fillMaxWidth().height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding()))
            }
            if (status.isNotBlank()) {
                Text(
                    status,
                    style = TouchType.caption,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.End).padding(horizontal = touchEdge(), vertical = SlateSpace.s4),
                )
            }
        }
    }
}
