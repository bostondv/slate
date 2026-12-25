package com.slate.tv.ui.components

import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ProviderBits
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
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
    getOrPut(rowId) { shelfRowState() }

/** A row that is prepared with a screenful of cards before it scrolls into view. */
@OptIn(ExperimentalFoundationApi::class)
private fun shelfRowState() = LazyListState(prefetchStrategy = LazyListPrefetchStrategy(nestedPrefetchItemCount = 8))

val CaptionHeight = 20.dp

/** The focused picture's name and facts, on one line. */
@Composable
private fun CaptionText(focused: MediaCardModel, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
    ) {
        Text(
            text = focused.title,
            style = SlateTheme.typography.cardTitle,
            color = SlateTheme.colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        // On a shelf of dates the date is already under the poster
        val meta = if (focused.dateLabel.isBlank()) focused else focused.copy(dateLabel = "", year = 0)
        MetaLine(text = cardMeta(meta), rating = focused.rating)
    }
}

/** Puts a caption at [left], moved back only as far as it takes to end before [right]. */
internal fun captionX(left: Int, width: Int, min: Int, right: Int): Int = left.coerceAtMost(right - width).coerceAtLeast(min)

/**
 * The line under a shelf, starting at the focused poster's left edge. Its space is always there, so nothing
 * moves. Only this composable reads [card], and the row's position is read while placing, so it follows the
 * row without recomposing.
 */
@Composable
fun ShelfCaption(card: State<MediaCardModel?>, row: LazyListState, startPadding: Dp, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().height(CaptionHeight), contentAlignment = Alignment.CenterStart) {
        val focused = card.value ?: return@Box
        CaptionText(
            focused,
            Modifier.layout { measurable, constraints ->
                val min = startPadding.roundToPx()
                val right = constraints.maxWidth - SlateSize.edgeEnd.roundToPx()
                val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = right - min))
                layout(constraints.maxWidth, placeable.height) {
                    val info = row.layoutInfo
                    val left = info.visibleItemsInfo.firstOrNull { it.key == focused.itemKey }
                        ?.let { it.offset - info.viewportStartOffset } ?: min
                    placeable.place(captionX(left, placeable.width, min, right), 0)
                }
            },
        )
    }
}

/**
 * The same line under a poster in a grid. It is wider than its cell, so [cellLeft] and [gridWidth], both in
 * pixels, say how far it may reach.
 */
@Composable
fun GridCaption(card: MediaCardModel, cellLeft: Int, gridWidth: Int, modifier: Modifier = Modifier) {
    CaptionText(
        card,
        modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = gridWidth.coerceAtLeast(constraints.minWidth)))
            layout(constraints.maxWidth, placeable.height) {
                placeable.place(captionX(cellLeft, placeable.width, 0, gridWidth) - cellLeft, 0)
            }
        },
    )
}

/** One type-pure shelf: heading, row, and the line that names the focused poster. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ShelfRowSection(
    row: ShelfRowModel,
    onVodClick: (MediaCardModel) -> Unit,
    onLiveClick: (LiveCardModel) -> Unit,
    onVodFocus: (MediaCardModel) -> Unit = {},
    onLiveFocus: (LiveCardModel) -> Unit = {},
    modifier: Modifier = Modifier,
    /** When provided, Continue cards resume playback on click. Holding OK opens a card's menu. */
    onContinueClick: ((MediaCardModel) -> Unit)? = null,
    rowListState: LazyListState? = null,
    cardFocusRequesterForKey: ((key: String) -> FocusRequester?)? = null,
    title: String = displayRowTitle(row.title),
    count: String = "",
    /** Room kept above the shelf when it is scrolled into view. */
    topMargin: Dp = SlateSize.edgeTop,
    /** Left edge of the heading and the first card. */
    startPadding: Dp = SlateSize.edgeStart,
) {
    val isLive = row.cardStyle == ShelfCardStyle.LIVE_16_9
    if ((isLive && row.liveItems.isEmpty()) || (!isLive && row.vodItems.isEmpty())) {
        return
    }

    val listState = rowListState ?: remember { shelfRowState() }
    val scope = rememberCoroutineScope()
    var shelfSize by remember { mutableStateOf(IntSize.Zero) }
    val topMarginPx = with(LocalDensity.current) { topMargin.toPx() }
    // A focused card asks to be shown; the page hears it as the whole shelf, with its heading and caption.
    // Two requests would compete, and the page would settle in one place or the other.
    val currentMargin = rememberUpdatedState(topMarginPx)
    val wholeShelf = remember {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect =
                Rect(localRect.left, -currentMargin.value, localRect.right, shelfSize.height.toFloat())

            override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
        }
    }
    val captioned = !isLive
    val dateLines = remember(row.vodItems) {
        when {
            !captioned || row.vodItems.all { it.dateLabel.isBlank() } -> 0
            row.vodItems.any { " · " in it.dateLabel } -> 2
            else -> 1
        }
    }
    val focusedCard = remember { mutableStateOf<MediaCardModel?>(null) }
    // Only a provider's own shelf carries its colour block
    val providerAccent = remember(row.title, row.accentHex) {
        row.accentHex.takeIf { hex ->
            ProviderBits.MAJOR_PROVIDERS.any { it.accentHex == hex && row.title.contains(it.label) }
        }
    }

    val menu = LocalCardMenu.current
    val cardShelf = when {
        row.cardStyle == ShelfCardStyle.CONTINUE_16_9 -> if (onContinueClick != null) CardShelf.CONTINUE else CardShelf.HISTORY
        row.id.startsWith("lib_saved") || row.id.startsWith("saved_") || row.id.startsWith("lib_waiting_") -> CardShelf.SAVED
        else -> CardShelf.OTHER
    }
    val onCardClick = onContinueClick.takeIf { row.cardStyle == ShelfCardStyle.CONTINUE_16_9 } ?: onVodClick
    fun openMenu(card: MediaCardModel): (() -> Unit)? =
        menu?.let { { it.open(card, cardShelf, onlyCard = row.vodItems.size == 1) } }
    val keeper = rememberShelfFocusKeeper(row.vodItems.map { it.itemKey })

    fun onCardFocused(index: Int) {
        row.vodItems.getOrNull(index)?.takeIf { !isLive }?.let { keeper.onCardFocused(it.itemKey) }
        if (index == 0 && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > 0) {
            scope.launch { listState.scrollToItem(0) }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewResponder(wholeShelf)
            .onSizeChanged { shelfSize = it }
            .onFocusChanged {
                if (!it.hasFocus) {
                    focusedCard.value = null
                    keeper.onShelfLostFocus()
                }
            }
            .focusGroup(),
    ) {
        GroupHeading(
            title = title,
            count = count,
            accentHex = providerAccent,
            modifier = Modifier.padding(start = startPadding, end = SlateSize.edgeEnd),
        )

        RowScroll { LazyRow(
            state = listState,
            contentPadding = PaddingValues(
                start = startPadding,
                end = SlateSize.edgeEnd,
                top = SlateSpace.s10,
                // The dates make the shelf taller, so it gives back a little here to clear the screen's edge
                bottom = if (dateLines > 0) SlateSpace.s4 else SlateSpace.s8,
            ),
            horizontalArrangement = Arrangement.spacedBy(SlateSize.posterGap),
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
                                    onCardFocused(index)
                                    onLiveFocus(liveCard)
                                }
                            },
                            modifier = cardModifier,
                        )
                    }
                }

                // Watched titles are the same posters, with their progress along the bottom edge
                ShelfCardStyle.CONTINUE_16_9, ShelfCardStyle.POSTER_2_3 -> {
                    itemsIndexed(row.vodItems, key = { _, it -> it.itemKey }, contentType = { _, _ -> ShelfCardStyle.POSTER_2_3 }) { index, card ->
                        val cardModifier = keeper.modifier(card.itemKey).then(
                            cardFocusRequesterForKey?.invoke(card.itemKey)
                                ?.let { Modifier.focusRequester(it) }
                                ?: Modifier,
                        )
                        PosterCard2x3(
                            card = card,
                            onClick = { onCardClick(card) },
                            onLongClick = openMenu(card),
                            onFocusChanged = { focused ->
                                if (focused) {
                                    focusedCard.value = card
                                    onCardFocused(index)
                                    onVodFocus(card)
                                }
                            },
                            modifier = cardModifier,
                            dateLines = dateLines,
                        )
                    }
                }
            }
        } }

        if (captioned) {
            ShelfCaption(focusedCard, listState, startPadding)
        }
    }
}

internal fun updateProblem(error: String?): String =
    error.orEmpty().let { if (it.startsWith("Couldn't")) it else "Couldn't update: $it" }

/** One quiet line while the catalogue syncs or after it fails. It floats; it never pushes content. */
@Composable
fun SlateSyncStatusStrip(
    syncProgress: SyncProgress,
    modifier: Modifier = Modifier,
) {
    val error = syncProgress.error
    if (!syncProgress.isRunning && error.isNullOrBlank()) return
    val colors = SlateTheme.colors
    Text(
        text = if (syncProgress.isRunning) {
            syncProgress.detail.ifBlank { syncProgress.stage }
        } else {
            updateProblem(error)
        },
        style = SlateTheme.typography.metaTabular,
        color = colors.inkSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .background(colors.rail, SlateShapes.md)
            .padding(horizontal = SlateSpace.s8, vertical = SlateSpace.s4),
    )
}

fun MediaCardModel.toHeroStageModel(): HeroStageModel {
    val episode = cleanEpisodeLabel(episodeLabel)
    return HeroStageModel(
        itemKey = itemKey,
        mediaType = mediaType,
        title = title,
        providerLabel = providerName,
        providerAccentHex = providerAccentHex,
        typeLabel = if (mediaType == MediaType.SERIES) "Series" else "Movie",
        rating = rating,
        year = year,
        lengthLabel = episode.ifBlank { if (mediaType == MediaType.MOVIE) formatRuntime(runtime) else "" },
        qualityBadge = qualityBadge,
        synopsis = synopsis,
        playLabel = if (progressFraction > 0.02f) "Resume" else "Play",
        sourceCount = sourceCount,
        techReadout = techReadout,
        backdropUrl = backdropUrl.ifBlank { posterUrl },
        isLive = false,
    )
}

fun LiveCardModel.toHeroStageModel(): HeroStageModel = HeroStageModel(
    itemKey = channelKey,
    mediaType = MediaType.LIVE_TV,
    title = nowTitle.ifBlank { channelName },
    providerLabel = channelName,
    providerAccentHex = 0xFFE5483B,
    typeLabel = "",
    rating = 0f,
    year = 0,
    lengthLabel = remainingLabel,
    qualityBadge = qualityLabel,
    synopsis = nowDescription,
    playLabel = "Watch",
    sourceCount = 1,
    techReadout = if (nextTitle.isNotBlank()) "Next: $nextTitle" else "",
    backdropUrl = backdropUrl,
    isLive = true,
    liveChannel = this,
)
