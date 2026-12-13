package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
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
import com.slate.tv.ui.components.toHeroStageModel
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay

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
    var pendingHero by remember { mutableStateOf<HeroStageModel?>(null) }
    var rows by remember { mutableStateOf<List<ShelfRowModel>>(emptyList()) }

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
        pendingHero = null
        isLoading = false
    }

    LaunchedEffect(pendingHero) {
        val target = pendingHero ?: return@LaunchedEffect
        delay(180)
        activeHero = target
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        SubNavBar(
            sectionTitle = "Providers",
            sectionAccentHex = selectedProvider.accentHex,
            tabs = tabs,
            selectedTab = selectedProvider,
            onSelectTab = { selectedProvider = it },
            statusCue = "${selectedProvider.label} · Most recent first",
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
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = SlateSpace.s44),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s24),
                ) {
                    if (activeHero != null) {
                        item(key = "provider_hero") {
                            val hero = activeHero!!
                            HeroStage(
                                hero = hero,
                                onPlayClick = { onPlayVod(hero.itemKey) },
                                onSourcesClick = { onOpenDetail(hero.itemKey) },
                            )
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
