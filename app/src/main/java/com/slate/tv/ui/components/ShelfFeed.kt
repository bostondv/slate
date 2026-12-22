package com.slate.tv.ui.components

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

/**
 * Preserves per-carousel horizontal scroll state across vertical LazyColumn scrolling within a page,
 * and automatically resets all carousels to 0 when [pageKey] changes.
 */
@Composable
fun rememberCarouselScrollStates(pageKey: Any): MutableMap<String, LazyListState> =
    remember(pageKey) { mutableMapOf() }

fun MutableMap<String, LazyListState>.stateFor(rowId: String): LazyListState =
    getOrPut(rowId) { LazyListState() }

@Composable
fun ShelfRowSection(
    row: ShelfRowModel,
    onVodClick: (MediaCardModel) -> Unit,
    onLiveClick: (LiveCardModel) -> Unit,
    onVodFocus: (MediaCardModel) -> Unit = {},
    onLiveFocus: (LiveCardModel) -> Unit = {},
    modifier: Modifier = Modifier,
    /** When provided, Continue cards resume playback on click and open Detail on long-press. */
    onContinueClick: ((MediaCardModel) -> Unit)? = null,
    rowListState: LazyListState? = null,
    cardFocusRequesterForKey: ((key: String) -> FocusRequester?)? = null,
    showMediaTypeTag: Boolean = true,
) {
    val isLive = row.cardStyle == ShelfCardStyle.LIVE_16_9
    if ((isLive && row.liveItems.isEmpty()) || (!isLive && row.vodItems.isEmpty())) {
        return
    }

    val listState = rowListState ?: rememberLazyListState()
    val scope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        ShelfHeader(
            title = row.title,
            mediaType = row.mediaType,
            accentHex = row.accentHex,
            sortCue = row.sortCue,
            showMediaTypeTag = showMediaTypeTag,
        )

        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s6),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
        ) {
            when (row.cardStyle) {
                ShelfCardStyle.LIVE_16_9 -> {
                    itemsIndexed(row.liveItems, key = { _, it -> it.channelKey }, contentType = { _, _ -> ShelfCardStyle.LIVE_16_9 }) { index, liveCard ->
                        val cardModifier = cardFocusRequesterForKey?.invoke(liveCard.channelKey)
                            ?.let { Modifier.focusRequester(it) }
                            ?: Modifier
                        LiveTvCard16x9(
                            liveCard = liveCard,
                            onClick = { onLiveClick(liveCard) },
                            onFocusChanged = { focused ->
                                if (focused) {
                                    if (index == 0 && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > 0) {
                                        scope.launch { listState.scrollToItem(0) }
                                    }
                                    onLiveFocus(liveCard)
                                }
                            },
                            modifier = cardModifier,
                        )
                    }
                }

                ShelfCardStyle.CONTINUE_16_9 -> {
                    itemsIndexed(row.vodItems, key = { _, it -> it.itemKey }, contentType = { _, _ -> ShelfCardStyle.CONTINUE_16_9 }) { index, card ->
                        val cardModifier = cardFocusRequesterForKey?.invoke(card.itemKey)
                            ?.let { Modifier.focusRequester(it) }
                            ?: Modifier
                        ContinueWatchingCard16x9(
                            card = card,
                            onClick = { (onContinueClick ?: onVodClick)(card) },
                            onLongClick = onContinueClick?.let { { onVodClick(card) } },
                            onFocusChanged = { focused ->
                                if (focused) {
                                    if (index == 0 && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > 0) {
                                        scope.launch { listState.scrollToItem(0) }
                                    }
                                    onVodFocus(card)
                                }
                            },
                            modifier = cardModifier,
                        )
                    }
                }

                ShelfCardStyle.POSTER_2_3 -> {
                    itemsIndexed(row.vodItems, key = { _, it -> it.itemKey }, contentType = { _, _ -> ShelfCardStyle.POSTER_2_3 }) { index, card ->
                        val cardModifier = cardFocusRequesterForKey?.invoke(card.itemKey)
                            ?.let { Modifier.focusRequester(it) }
                            ?: Modifier
                        PosterCard2x3(
                            card = card,
                            onClick = { onVodClick(card) },
                            onFocusChanged = { focused ->
                                if (focused) {
                                    if (index == 0 && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > 0) {
                                        scope.launch { listState.scrollToItem(0) }
                                    }
                                    onVodFocus(card)
                                }
                            },
                            modifier = cardModifier,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SlateSyncStatusStrip(
    syncProgress: SyncProgress,
    modifier: Modifier = Modifier,
) {
    if (!syncProgress.isRunning && syncProgress.error.isNullOrBlank()) return
    val colors = SlateTheme.colors

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s8)
            .clip(SlateShapes.md)
            .background(colors.rail)
            .border(1.dp, colors.hairlineRail, SlateShapes.md)
            .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        if (syncProgress.isRunning) {
            CircularProgressIndicator(
                color = colors.inkPrimary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = syncProgress.detail.ifBlank { syncProgress.stage },
                style = SlateTheme.typography.metaTabular,
                color = colors.inkPrimary,
            )
        } else if (!syncProgress.error.isNullOrBlank()) {
            Text(
                text = "Sync warning: ${syncProgress.error}",
                style = SlateTheme.typography.metaTabular,
                color = colors.stateLive,
            )
        }
    }
}

@Composable
fun SlateLoadingState(
    message: String = "Loading catalog…",
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s14),
        ) {
            CircularProgressIndicator(
                color = colors.inkPrimary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = message,
                style = SlateTheme.typography.metaTabular,
                color = colors.inkSecondary,
            )
        }
    }
}

@Composable
fun SlateEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = SlateSpace.s48, vertical = SlateSpace.s32),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .clip(SlateShapes.lg)
                .background(colors.card)
                .border(1.dp, colors.hairlineCard, SlateShapes.lg)
                .padding(horizontal = SlateSpace.s32, vertical = SlateSpace.s28),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
        ) {
            SlateRgbMark(modifier = Modifier.size(28.dp))
            Text(
                text = title,
                style = SlateTheme.typography.rowHeading,
                color = colors.inkPrimary,
            )
            Text(
                text = subtitle,
                style = SlateTheme.typography.bodySynopsis,
                color = colors.inkSecondary,
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Spacer(modifier = Modifier.height(6.dp))
                SlateActionButton(onClick = onAction, primary = true) { ink ->
                    Text(
                        text = actionLabel,
                        style = SlateTheme.typography.cardTitle,
                        color = ink,
                    )
                }
            }
        }
    }
}

private val DOUBLE_EPISODE_PREFIX_REGEX =
    Regex("""^(S\d+\s*E\d+)\s*[·•:\-]\s*\1(?:\s*[·•:\-]\s*|$)""", RegexOption.IGNORE_CASE)

fun MediaCardModel.toHeroStageModel(): HeroStageModel {
    val typeLabel = if (mediaType == MediaType.SERIES) "Series" else "Movie"
    val cleanEpisode = episodeLabel.trim().replace(DOUBLE_EPISODE_PREFIX_REGEX) { m ->
        val code = m.groupValues[1]
        if (m.value.endsWith("· ") || m.value.contains("·")) "$code · " else code
    }.trimEnd('·', ' ')
    val hasRealEpisodeInfo = cleanEpisode.isNotBlank() &&
        !cleanEpisode.equals("Series", ignoreCase = true) &&
        !cleanEpisode.equals("Movie", ignoreCase = true)
    val len = when {
        hasRealEpisodeInfo -> cleanEpisode
        runtime > 0 -> "${runtime}m"
        else -> ""
    }
    val readout = techReadout
    return HeroStageModel(
        itemKey = itemKey,
        mediaType = mediaType,
        title = title,
        providerLabel = providerName,
        providerAccentHex = providerAccentHex,
        typeLabel = typeLabel,
        rating = rating,
        year = year,
        lengthLabel = len,
        qualityBadge = qualityBadge,
        synopsis = synopsis,
        playLabel = if (progressFraction > 0.02f) "Resume" else "Play",
        sourceCount = sourceCount,
        techReadout = readout,
        backdropUrl = backdropUrl.ifBlank { posterUrl },
        isLive = false,
    )
}

fun LiveCardModel.toHeroStageModel(): HeroStageModel {
    val readout = listOfNotNull(
        if (channelNum > 0) "CH $channelNum" else null,
        qualityLabel.ifBlank { null },
        if (nextTitle.isNotBlank()) "NEXT: $nextTitle" else null,
    ).joinToString(" · ")

    return HeroStageModel(
        itemKey = channelKey,
        mediaType = MediaType.LIVE_TV,
        title = nowTitle.ifBlank { channelName },
        providerLabel = channelName,
        providerAccentHex = 0xFFE5483B,
        typeLabel = categoryName.ifBlank { "Live TV" },
        rating = 0f,
        year = 0,
        lengthLabel = remainingLabel,
        qualityBadge = qualityLabel,
        synopsis = nowDescription.ifBlank {
            if (nextTitle.isNotBlank()) "Up Next: $nextTitle" else ""
        },
        playLabel = "Watch Live",
        sourceCount = 1,
        techReadout = readout,
        backdropUrl = backdropUrl,
        isLive = true,
        liveChannel = this,
    )
}
