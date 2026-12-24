package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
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
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SubNavBar
import com.slate.tv.ui.components.SubNavTabItem
import com.slate.tv.ui.components.rememberAsLastFocused
import com.slate.tv.ui.theme.SlateRadius
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Fast 1D "Now & Next" Live TV screen with SubNavBar (Guide · Favorites · Categories · All),
 * scrollable hairline channel list with live progress bars, and right-hand info panel.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveTvScreen(
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    onPlayLive: (String) -> Unit,
    onOpenVod: (String) -> Unit,
    onChannelsUpdated: (List<LiveCardModel>) -> Unit,
    onPlayRequest: (PlaybackRequest) -> Unit = {},
    /** Opens the parent channel picker (behind the PIN). Null when no one can unlock it from here. */
    onManageKidsChannels: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    val activeProfile by repository.activeProfile.collectAsState()
    val isKidsProfile = activeProfile?.isKids == true

    var selectedSubTab by remember { mutableStateOf(LiveSubTab.ALL) }
    var categories by remember { mutableStateOf<List<LiveCategoryEntity>>(emptyList()) }
    var selectedCategoryKey by remember { mutableStateOf<String?>(null) }
    var channels by remember { mutableStateOf<List<LiveCardModel>>(emptyList()) }
    var selectedChannel by remember { mutableStateOf<LiveCardModel?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    val channelRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var lastChannelRequester by remember { mutableStateOf<FocusRequester?>(null) }
    val guideEnterRequester = remember { FocusRequester() }

    val tabs = remember {
        listOf(
            LiveSubTab.GUIDE,
            LiveSubTab.FAVORITES,
            LiveSubTab.CATEGORIES,
            LiveSubTab.ALL,
        ).map { SubNavTabItem(it, it.label) }
    }
    val intFormat = remember { NumberFormat.getIntegerInstance(Locale.US) }

    var categoriesLoaded by remember { mutableStateOf(false) }

    LaunchedEffect(syncProgress.lastSyncMs, refreshNonce) {
        val loadedCategories = repository.getLiveCategories()
        categories = loadedCategories
        selectedCategoryKey = selectedCategory(loadedCategories, selectedCategoryKey)?.key
        categoriesLoaded = true
    }

    LaunchedEffect(selectedSubTab, selectedCategoryKey, categoriesLoaded, syncProgress.lastSyncMs, refreshNonce) {
        if (selectedSubTab == LiveSubTab.GUIDE) {
            // Guide zapping steps through every channel, not whichever category was browsed last
            onChannelsUpdated(repository.getLiveChannels(subTab = LiveSubTab.ALL, categoryId = null))
            return@LaunchedEffect
        }
        if (selectedSubTab == LiveSubTab.CATEGORIES && !categoriesLoaded) return@LaunchedEffect
        isLoading = channels.isEmpty()
        val category = selectedCategory(categories, selectedCategoryKey)
            .takeIf { selectedSubTab == LiveSubTab.CATEGORIES }
        val loaded = repository.getLiveChannels(
            subTab = selectedSubTab,
            categoryId = category?.key,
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
            .background(colors.canvas)
            .focusProperties {
                enter = {
                    when {
                        selectedSubTab == LiveSubTab.GUIDE -> guideEnterRequester.enterIfAttached()
                        channels.isNotEmpty() -> selectedChannel?.channelKey?.let { channelRequesters[it] }
                            ?: lastChannelRequester
                            ?: FocusRequester.Default
                        else -> FocusRequester.Default
                    }
                }
            }
            .focusGroup(),
    ) {
        SubNavBar(
            sectionTitle = "Live TV",
            sectionAccentHex = 0xFFE5483B,
            tabs = tabs,
            selectedTab = selectedSubTab,
            onSelectTab = { selectedSubTab = it },
            statusCue = if (channels.isNotEmpty() && selectedSubTab != LiveSubTab.GUIDE) {
                val formatted = intFormat.format(channels.size)
                if (channels.size == 1) "$formatted channel" else "$formatted channels"
            } else {
                ""
            },
        )

        if (selectedSubTab == LiveSubTab.CATEGORIES && categories.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup(),
                contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s12),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                items(categories, key = { it.key }) { category ->
                    SlateFilterChip(
                        label = LiveCuration.cleanCategoryName(category.name),
                        selected = selectedCategoryKey == category.key,
                        onClick = { selectedCategoryKey = category.key },
                    )
                }
            }
        }

        val kidsEmptyTitle = "No Channels Yet"
        val kidsEmptySubtitle = if (onManageKidsChannels != null) {
            "A parent can add channels and categories for this profile."
        } else {
            "A parent can add channels from their own profile: Profiles → Manage Profiles."
        }

        when {
            selectedSubTab == LiveSubTab.GUIDE -> {
                GuideGrid(
                    repository = repository,
                    refreshNonce = refreshNonce + syncProgress.lastSyncMs.hashCode(),
                    onPlayLive = onPlayLive,
                    onPlayRequest = onPlayRequest,
                    isKidsProfile = isKidsProfile,
                    onManageKidsChannels = onManageKidsChannels,
                    guideEnterRequester = guideEnterRequester,
                )
            }

            isLoading -> {
                SlateLoadingState(message = "Loading Live channels…")
            }

            channels.isEmpty() -> {
                val (title, subtitle) = when (selectedSubTab) {
                    LiveSubTab.FAVORITES -> "No Favorite Channels" to "Star any channel in All to pin it to Favorites."
                    LiveSubTab.RECENT -> "No Recent Channels" to "Channels you watch appear here for quick switching."
                    else -> if (isKidsProfile) {
                        kidsEmptyTitle to kidsEmptySubtitle
                    } else {
                        "No Live Channels" to "Sync an Xtream Codes or M3U playlist with Live TV channels."
                    }
                }
                val showManage = isKidsProfile && onManageKidsChannels != null &&
                    (selectedSubTab == LiveSubTab.ALL || selectedSubTab == LiveSubTab.CATEGORIES)
                SlateEmptyState(
                    title = title,
                    subtitle = subtitle,
                    actionLabel = when {
                        selectedSubTab == LiveSubTab.FAVORITES -> "Browse Channels"
                        showManage -> "Add Channels"
                        else -> null
                    },
                    onAction = when {
                        selectedSubTab == LiveSubTab.FAVORITES -> {
                            { selectedSubTab = LiveSubTab.ALL }
                        }
                        showManage -> onManageKidsChannels
                        else -> null
                    },
                )
            }

            else -> {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s18),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s24),
                ) {
                    // Left: 1D scrollable hairline channel list (fresh scroll position per category)
                    val channelListState = remember(selectedSubTab, selectedCategoryKey) { LazyListState() }
                    LazyColumn(
                        state = channelListState,
                        modifier = Modifier
                            .weight(0.56f)
                            .fillMaxHeight()
                            .focusGroup(),
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s0),
                        contentPadding = PaddingValues(bottom = SlateSpace.s24),
                    ) {
                        items(channels, key = { it.channelKey }) { channel ->
                            val rowRequester = remember(channel.channelKey) {
                                channelRequesters.getOrPut(channel.channelKey) { FocusRequester() }
                            }
                            LiveChannelRowItem(
                                channel = channel,
                                isSelected = channel.channelKey == selectedChannel?.channelKey,
                                focusRequester = rowRequester,
                                onClick = { onPlayLive(channel.channelKey) },
                                onFocus = {
                                    selectedChannel = channel
                                    lastChannelRequester = rowRequester
                                },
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
                        onReturnToChannel = {
                            val req = selectedChannel?.channelKey?.let { channelRequesters[it] }
                                ?: lastChannelRequester
                            req?.let { runCatching { it.requestFocus() }.isSuccess } ?: false
                        },
                        modifier = Modifier.weight(0.44f),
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
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    onFocus: () -> Unit,
) {
    val colors = SlateTheme.colors
    var logoFailed by remember(channel.logoUrl) { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    LaunchedEffect(isFocused) {
        if (isFocused) onFocus()
    }

    val backgroundColor = when {
        isFocused -> colors.cardElevated
        isSelected -> colors.subtleHighlight
        else -> Color.Transparent
    }
    val focusBorderColor = colors.focusBorder

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .zIndex(if (isFocused) 1f else 0f)
            .clip(SlateShapes.md)
            .background(backgroundColor)
            .drawWithContent {
                drawContent()
                if (isFocused) {
                    val strokePx = SlateSize.focusBorder.toPx()
                    val half = strokePx / 2f
                    val radiusPx = SlateRadius.md.toPx()
                    drawRoundRect(
                        color = focusBorderColor,
                        topLeft = Offset(half, half),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                        style = Stroke(width = strokePx),
                    )
                }
            }
            .focusRequester(focusRequester)
            .rememberAsLastFocused()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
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
                    val secondaryLabel = if (channel.hasGuide) {
                        channel.channelName
                    } else {
                        channel.categoryName.takeIf { it.isNotBlank() && !it.equals("LIVE", ignoreCase = true) }
                            ?: "No guide info"
                    }
                    val meta = buildList {
                        add(secondaryLabel)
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

            // Bottom 1dp archival hairline divider (or 2dp live progress bar when guide is active)
            val fill = channel.progressFraction.coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (fill > 0f) SlateSize.progressBarHeight else SlateSize.hairline)
                    .background(if (isFocused) Color.Transparent else colors.hairlineSubtle),
            ) {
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
    onReturnToChannel: () -> Boolean,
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
                .fillMaxWidth()
                .padding(SlateSpace.s24),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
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

            // nowTitle falls back to the channel name when there is no EPG, so gate on hasGuide
            val hasProgrammeTitle = channel.hasGuide && channel.nowTitle.isNotBlank()
            if (hasProgrammeTitle) {
                Text(
                    text = channel.channelName,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                )
            }

            Text(
                text = if (hasProgrammeTitle) channel.nowTitle else channel.channelName,
                style = SlateTheme.typography.rowHeading,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            val categoryDisplay = channel.categoryName.takeIf {
                it.isNotBlank() && !it.equals("LIVE", ignoreCase = true)
            }
            val metaParts = listOfNotNull(
                categoryDisplay,
                if (!hasProgrammeTitle) "No guide info" else null,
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

            val fill = channel.progressFraction.coerceIn(0f, 1f)
            if (fill > 0f || hasProgrammeTitle) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(SlateShapes.hairline)
                        .background(colors.hairlineCard),
                ) {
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

            Spacer(modifier = Modifier.height(SlateSpace.s6))

            Column(
                modifier = Modifier.onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                        onReturnToChannel()
                    } else {
                        false
                    }
                },
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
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
