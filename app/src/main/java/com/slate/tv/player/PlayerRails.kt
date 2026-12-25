package com.slate.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.ui.components.RowScroll
import com.slate.tv.ui.components.focusWhen
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

private val CARD_WIDTH = 226.dp

/** Tabs above one row of cards; used for episodes (seasons) and live channels (groups). */
@Composable
internal fun <T> PlayerRail(
    tabs: List<String>,
    cards: List<T>,
    state: RemoteState,
    onTab: (Int) -> Unit,
    onCard: (Int) -> Unit,
    modifier: Modifier = Modifier,
    card: @Composable (item: T, focused: Boolean) -> Unit,
) {
    val tabState = rememberLazyListState()
    val cardState = rememberLazyListState()
    LaunchedEffect(state.tab) {
        if (state.tab >= 0) tabState.scrollToItem((state.tab - 2).coerceAtLeast(0))
    }
    LaunchedEffect(state.tab, state.item, cards.size) {
        // Focus brings the row along smoothly. Only a card too far off to exist yet needs a jump.
        if (state.item >= 0 && cardState.layoutInfo.visibleItemsInfo.none { it.index == state.item }) {
            cardState.scrollToItem((state.item - 1).coerceAtLeast(0))
        }
    }
    Column(modifier = modifier.padding(bottom = SlateSpace.s36)) {
        RowScroll { LazyRow(
            state = tabState,
            contentPadding = PaddingValues(horizontal = SlateSpace.s36),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4),
        ) {
            itemsIndexed(tabs) { index, tab ->
                RailTab(
                    text = tab,
                    current = index == state.tab,
                    focused = state.onTabs && index == state.tab,
                    onClick = { onTab(index) },
                )
            }
        } }
        RowScroll { LazyRow(
            state = cardState,
            modifier = Modifier.fillMaxWidth().padding(top = SlateSpace.s18),
            contentPadding = PaddingValues(horizontal = SlateSpace.s48),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
        ) {
            itemsIndexed(cards) { index, item ->
                val focused = !state.onTabs && index == state.item
                Box(
                    modifier = Modifier
                        .width(CARD_WIDTH)
                        .focusWhen(focused)
                        .clickable { onCard(index) },
                ) {
                    card(item, focused)
                }
            }
        } }
    }
}

@Composable
private fun RailTab(text: String, current: Boolean, focused: Boolean, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    Text(
        text = text,
        style = playerText(14, FontWeight.SemiBold),
        color = when {
            focused -> colors.ctaPrimaryInk
            current -> colors.inkPrimary
            else -> colors.inkSecondary
        },
        maxLines = 1,
        modifier = Modifier
            .clip(SlateShapes.md)
            .background(if (focused) colors.ctaPrimaryBg else Color.Transparent)
            .drawBehind {
                if (current && !focused) {
                    val y = size.height - 1.dp.toPx()
                    drawLine(colors.inkPrimary, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                }
            }
            .focusWhen(focused)
            .clickable(onClick = onClick)
            .padding(horizontal = SlateSpace.s12, vertical = SlateSpace.s8),
    )
}

@Composable
internal fun railCardBorder(focused: Boolean): Modifier =
    Modifier.border(SlateSize.focusBorder, if (focused) SlateTheme.colors.focusBorder else Color.Transparent, SlateShapes.md)

@Composable
internal fun EpisodeRail(
    seasons: List<Int>,
    episodes: List<EpisodeModel>,
    playingId: String,
    state: RemoteState,
    onTab: (Int) -> Unit,
    onPlay: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    PlayerRail(
        tabs = seasons.map { "Season $it" },
        cards = episodes,
        state = state,
        onTab = onTab,
        onCard = onPlay,
        modifier = modifier,
    ) { episode, focused ->
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(127.dp)
                    .clip(SlateShapes.md)
                    .background(colors.cardElevated)
                    .then(railCardBorder(focused)),
                contentAlignment = Alignment.Center,
            ) {
                if (episode.stillUrl.isNotBlank()) {
                    AsyncImage(
                        model = episode.stillUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().height(127.dp).padding(SlateSize.focusBorder),
                    )
                } else {
                    Text("${episode.episodeNumber}", style = playerText(22, FontWeight.Bold), color = colors.inkMuted)
                }
            }
            Text(
                text = "${episode.episodeNumber}. ${episode.title}",
                style = playerText(14, FontWeight.SemiBold),
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = SlateSpace.s12),
            )
            Text(
                text = if (episode.episodeId == playingId) "Playing now" else shortDuration(episode.durationLabel),
                style = playerText(13, FontWeight.Normal),
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }
    }
}
