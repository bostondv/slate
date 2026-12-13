package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveCuration
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.ChannelLogoBadge
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateFilterChip
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

/**
 * Fast 1D "Now & Next" Live TV screen with SubNavBar (Favorites · Recent · Categories · All Channels),
 * scrollable channel list with live progress bars, and right-hand info panel.
 */
@Composable
fun LiveTvScreen(
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onPlayLive: (String) -> Unit,
    onOpenVod: (String) -> Unit,
    onChannelsUpdated: (List<LiveCardModel>) -> Unit,
    onPlayRequest: (PlaybackRequest) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()

    var selectedSubTab by remember { mutableStateOf(LiveSubTab.ALL) }
    var categories by remember { mutableStateOf<List<LiveCategoryEntity>>(emptyList()) }
    var selectedCategoryId by remember { mutableStateOf<String?>(null) }
    var channels by remember { mutableStateOf<List<LiveCardModel>>(emptyList()) }
    var selectedChannel by remember { mutableStateOf<LiveCardModel?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    val tabs = remember {
        LiveSubTab.entries.map { SubNavTabItem(it, it.label) }
    }

    LaunchedEffect(syncProgress.lastSyncMs) {
        categories = repository.getLiveCategories()
        if (selectedCategoryId == null && categories.isNotEmpty()) {
            selectedCategoryId = categories.first().categoryId
        }
    }

    LaunchedEffect(selectedSubTab, selectedCategoryId, syncProgress.lastSyncMs, refreshNonce) {
        if (selectedSubTab == LiveSubTab.GUIDE) return@LaunchedEffect
        isLoading = channels.isEmpty()
        val loaded = repository.getLiveChannels(
            subTab = selectedSubTab,
            categoryId = if (selectedSubTab == LiveSubTab.CATEGORIES) selectedCategoryId else null,
        )
        channels = loaded
        onChannelsUpdated(loaded)
        selectedChannel = loaded.firstOrNull { it.channelKey == selectedChannel?.channelKey }
            ?: loaded.firstOrNull()
        isLoading = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        SubNavBar(
            sectionTitle = "Live TV",
            sectionAccentHex = 0xFFE5483B,
            tabs = tabs,
            selectedTab = selectedSubTab,
            onSelectTab = { selectedSubTab = it },
            statusCue = if (channels.isNotEmpty() && selectedSubTab != LiveSubTab.GUIDE) "${channels.size} channels" else "",
        )

        if (selectedSubTab == LiveSubTab.CATEGORIES && categories.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup(),
                contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s12),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                items(categories, key = { it.categoryId }) { category ->
                    SlateFilterChip(
                        label = LiveCuration.cleanCategoryName(category.name),
                        selected = selectedCategoryId == category.categoryId,
                        onClick = { selectedCategoryId = category.categoryId },
                    )
                }
            }
        }

        when {
            selectedSubTab == LiveSubTab.GUIDE -> {
                GuideGrid(
                    repository = repository,
                    refreshNonce = refreshNonce + syncProgress.lastSyncMs.hashCode(),
                    onPlayLive = onPlayLive,
                    onPlayRequest = onPlayRequest,
                )
            }

            isLoading -> {
                SlateLoadingState(message = "Loading Live channels…")
            }

            channels.isEmpty() -> {
                val (title, subtitle) = when (selectedSubTab) {
                    LiveSubTab.FAVORITES -> "No Favorite Channels" to "Star any channel in All Channels to pin it to Favorites."
                    LiveSubTab.RECENT -> "No Recent Channels" to "Channels you watch appear here for quick switching."
                    else -> "No Live Channels" to "Sync an Xtream Codes or M3U playlist with Live TV channels."
                }
                SlateEmptyState(title = title, subtitle = subtitle)
            }

            else -> {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s18),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s24),
                ) {
                    // Left: 1D scrollable channel list
                    LazyColumn(
                        modifier = Modifier
                            .weight(0.56f)
                            .fillMaxHeight()
                            .focusGroup(),
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                        contentPadding = PaddingValues(bottom = SlateSpace.s24),
                    ) {
                        items(channels, key = { it.channelKey }) { channel ->
                            LiveChannelRowItem(
                                channel = channel,
                                isSelected = channel.channelKey == selectedChannel?.channelKey,
                                onClick = { onPlayLive(channel.channelKey) },
                                onFocus = { selectedChannel = channel },
                            )
                        }
                    }

                    // Right: Selected-channel detail panel
                    val active = selectedChannel ?: channels.first()
                    LiveChannelDetailPanel(
                        channel = active,
                        onWatchFullscreen = { onPlayLive(active.channelKey) },
                        onToggleFavorite = {
                            scope.launch {
                                val nextFav = repository.toggleFavoriteChannel(active.channelKey)
                                val updated = active.copy(isFavorite = nextFav)
                                selectedChannel = updated
                                channels = if (selectedSubTab == LiveSubTab.FAVORITES && !nextFav) {
                                    channels.filterNot { it.channelKey == active.channelKey }.also { remaining ->
                                        if (remaining.isNotEmpty()) selectedChannel = remaining.first()
                                    }
                                } else {
                                    channels.map { if (it.channelKey == active.channelKey) updated else it }
                                }
                                onChannelsUpdated(channels)
                            }
                        },
                        onStartFromBeginningVod = { vodKey -> onOpenVod(vodKey) },
                        modifier = Modifier
                            .weight(0.44f)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveChannelRowItem(
    channel: LiveCardModel,
    isSelected: Boolean,
    onClick: () -> Unit,
    onFocus: () -> Unit,
) {
    val colors = SlateTheme.colors
    var logoFailed by remember(channel.logoUrl) { mutableStateOf(false) }

    SlateFocusableCard(
        onClick = onClick,
        onFocusChanged = { focused -> if (focused) onFocus() },
        containerColor = if (isSelected) colors.cardElevated else colors.card,
        focusScale = 1.015f,
        modifier = Modifier
            .fillMaxWidth()
            .height(74.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = SlateSpace.s14),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
            ) {
                if (channel.channelNum > 0) {
                    Text(
                        text = channel.channelNum.toString().padStart(3, '0'),
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkMuted,
                        modifier = Modifier.width(34.dp),
                    )
                }

                ChannelLogoBadge(
                    channelName = channel.channelName,
                    channelNum = channel.channelNum,
                    logoUrl = channel.logoUrl,
                    logoFailed = logoFailed,
                    onLogoError = { logoFailed = true },
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s2),
                ) {
                    Text(
                        text = channel.nowTitle.ifBlank { channel.channelName },
                        style = SlateTheme.typography.cardTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildList {
                        add(if (channel.hasGuide) channel.channelName else channel.categoryName)
                        if (channel.remainingLabel.isNotBlank()) add(channel.remainingLabel)
                        if (channel.nextTitle.isNotBlank()) add("Next: ${channel.nextTitle}")
                    }.joinToString(" · ")
                    Text(
                        text = meta,
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (channel.isFavorite) {
                    Icon(
                        imageVector = Icons.Outlined.Star,
                        contentDescription = "Favorite",
                        tint = colors.stateRating,
                        modifier = Modifier.size(16.dp),
                    )
                }

                if (channel.qualityLabel.isNotBlank()) {
                    Text(
                        text = channel.qualityLabel,
                        style = SlateTheme.typography.techReadout,
                        color = colors.inkMuted,
                    )
                }
            }

            // Flush 2dp #E5483B live progress bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(colors.hairlineCard),
            ) {
                val fill = channel.progressFraction.coerceIn(0f, 1f)
                if (fill > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fill)
                            .fillMaxHeight()
                            .background(colors.stateLive),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveChannelDetailPanel(
    channel: LiveCardModel,
    onWatchFullscreen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onStartFromBeginningVod: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current
    var logoFailed by remember(channel.logoUrl) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .clip(SlateShapes.lg)
            .background(colors.card)
            .border(1.dp, colors.hairlineCard, SlateShapes.lg),
    ) {
        // Optional 30% dark-scrimmed backdrop ONLY when matched backdropUrl is non-empty
        if (channel.backdropUrl.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(channel.backdropUrl)
                    .crossfade(false)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .alpha(0.30f),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to colors.card.copy(alpha = 0.30f),
                            1.0f to colors.card,
                        ),
                    ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(SlateSpace.s24),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s14),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ChannelLogoBadge(
                    channelName = channel.channelName,
                    channelNum = channel.channelNum,
                    logoUrl = channel.logoUrl,
                    logoFailed = logoFailed,
                    onLogoError = { logoFailed = true },
                )

                Row(
                    modifier = Modifier
                        .clip(SlateShapes.sm)
                        .background(colors.stateLive.copy(alpha = 0.16f))
                        .border(1.dp, colors.stateLive.copy(alpha = 0.50f), SlateShapes.sm)
                        .padding(horizontal = SlateSpace.s8, vertical = SlateSpace.s3),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s5),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.stateLive),
                    )
                    Text(
                        text = "LIVE",
                        style = SlateTheme.typography.techReadout,
                        color = colors.stateLive,
                    )
                }
            }

            Text(
                text = channel.channelName,
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
            )

            Text(
                text = channel.nowTitle.ifBlank { channel.channelName },
                style = SlateTheme.typography.rowHeading,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            val metaParts = listOfNotNull(
                channel.categoryName.ifBlank { null },
                channel.remainingLabel.ifBlank { null },
                channel.qualityLabel.ifBlank { null },
            ).joinToString(" · ")
            if (metaParts.isNotBlank()) {
                Text(
                    text = metaParts,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                )
            }

            // Progress bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(SlateShapes.hairline)
                    .background(colors.hairlineCard),
            ) {
                val fill = channel.progressFraction.coerceIn(0f, 1f)
                if (fill > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fill)
                            .fillMaxHeight()
                            .background(colors.stateLive),
                    )
                }
            }

            if (channel.nowDescription.isNotBlank()) {
                Text(
                    text = channel.nowDescription,
                    style = SlateTheme.typography.bodySynopsis,
                    color = colors.inkSecondary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (channel.nextTitle.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(SlateShapes.md)
                        .background(colors.cardElevated)
                        .border(1.dp, colors.hairlineSubtle, SlateShapes.md)
                        .padding(horizontal = SlateSpace.s12, vertical = 9.dp),
                ) {
                    Text(
                        text = "UP NEXT · ${channel.nextTitle}",
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
                SlateActionButton(
                    onClick = onWatchFullscreen,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                ) { ink ->
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = ink,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Watch Fullscreen",
                        style = SlateTheme.typography.cardTitle,
                        color = ink,
                    )
                }

                SlateActionButton(
                    onClick = onToggleFavorite,
                    primary = false,
                    selected = channel.isFavorite,
                    modifier = Modifier.fillMaxWidth(),
                ) { ink ->
                    Icon(
                        imageVector = if (channel.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                        contentDescription = null,
                        tint = if (channel.isFavorite) colors.stateRating else ink,
                        modifier = Modifier.size(17.dp),
                    )
                    Text(
                        text = if (channel.isFavorite) "Favorited Channel" else "Add to Favorites",
                        style = SlateTheme.typography.cardTitle,
                        color = ink,
                    )
                }

                val vodKey = channel.matchedVodItemKey
                if (!vodKey.isNullOrBlank()) {
                    SlateActionButton(
                        onClick = { onStartFromBeginningVod(vodKey) },
                        primary = false,
                        modifier = Modifier.fillMaxWidth(),
                    ) { ink ->
                        Icon(
                            imageVector = Icons.Outlined.Replay,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = "Start from Beginning in VOD",
                            style = SlateTheme.typography.cardTitle,
                            color = ink,
                        )
                    }
                }
            }
        }
    }
}
