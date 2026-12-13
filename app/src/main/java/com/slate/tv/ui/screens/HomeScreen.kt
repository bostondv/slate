package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.HeroStage
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SlateSyncStatusStrip
import com.slate.tv.ui.components.toHeroStageModel
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay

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
) {
    val colors = SlateTheme.colors
    val cached = remember { repository.cachedHomeFeed }
    var isLoading by remember { mutableStateOf(cached == null) }
    var activeHero by remember { mutableStateOf(cached?.first) }
    var pendingHero by remember { mutableStateOf<HeroStageModel?>(null) }
    var rows by remember { mutableStateOf(cached?.second.orEmpty()) }

    LaunchedEffect(syncProgress.lastSyncMs, syncProgress.isRunning, refreshNonce) {
        if (rows.isEmpty()) isLoading = true
        val (hero, feedRows) = repository.buildHomeFeed()
        rows = feedRows
        if (activeHero == null || hero != null && pendingHero == null) {
            activeHero = hero
        }
        isLoading = false
    }

    // 180ms D-pad focus settle debounce before swapping HeroStage backdrop/metadata
    LaunchedEffect(pendingHero) {
        val target = pendingHero ?: return@LaunchedEffect
        delay(180)
        activeHero = target
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        when {
            isLoading && rows.isEmpty() -> {
                SlateLoadingState(
                    message = if (syncProgress.isRunning) {
                        "${syncProgress.stage} ${syncProgress.detail}".trim()
                    } else {
                        "Building Home feed…"
                    },
                )
            }

            rows.isEmpty() -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    SlateSyncStatusStrip(syncProgress = syncProgress)
                    SlateEmptyState(
                        title = if (syncProgress.isRunning) "Syncing Your Library" else "No Catalog Loaded",
                        subtitle = if (syncProgress.isRunning) {
                            "Matching your playlist locally against the TMDB catalog snapshot…"
                        } else {
                            "Connect an Xtream Codes or M3U playlist over Wi-Fi to populate Home."
                        },
                        actionLabel = if (syncProgress.isRunning) null else "Connect Playlist",
                        onAction = if (syncProgress.isRunning) null else onOpenQrSetup,
                    )
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = SlateSpace.s44),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s24),
                ) {
                    if (activeHero != null) {
                        item(key = "hero_stage") {
                            val hero = activeHero!!
                            HeroStage(
                                hero = hero,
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

                    if (syncProgress.isRunning || !syncProgress.error.isNullOrBlank()) {
                        item(key = "sync_strip") {
                            SlateSyncStatusStrip(syncProgress = syncProgress)
                        }
                    }

                    items(rows, key = { it.id }) { row ->
                        ShelfRowSection(
                            row = row,
                            onVodClick = { card -> onOpenDetail(card.itemKey) },
                            onLiveClick = { live -> onPlayLive(live.channelKey) },
                            onVodFocus = { card -> pendingHero = card.toHeroStageModel() },
                            onLiveFocus = { live -> pendingHero = live.toHeroStageModel() },
                        )
                    }
                }
            }
        }
    }
}
