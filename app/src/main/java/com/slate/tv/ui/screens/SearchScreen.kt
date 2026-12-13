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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.SearchResultsModel
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateFilterChip
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateTheme
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.delay

enum class SearchFilter(val label: String) {
    ALL("All"),
    MOVIES("Movies"),
    SERIES("Series"),
    LIVE("Live"),
}

/**
 * Instant FTS4 local search bar + type filter chips (All, Movies, Series, Live) + grouped pure rows.
 */
@Composable
fun SearchScreen(
    repository: SlateRepositoryContract,
    onOpenDetail: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val focusManager = LocalFocusManager.current

    var field by remember { mutableStateOf(TextFieldValue("")) }
    val query = field.text
    var filter by remember { mutableStateOf(SearchFilter.ALL) }
    var isSearching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(SearchResultsModel()) }
    var isInputFocused by remember { mutableStateOf(false) }
    val searchInputFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { searchInputFocusRequester.requestFocus() }
    }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            results = SearchResultsModel(query = trimmed)
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        delay(200)
        results = repository.search(trimmed)
        isSearching = false
    }

    val resultRows = remember(results, filter) {
        buildList {
            if ((filter == SearchFilter.ALL || filter == SearchFilter.MOVIES) && results.movies.isNotEmpty()) {
                add(
                    ShelfRowModel(
                        id = "search_movies",
                        title = "Movies",
                        mediaType = MediaType.MOVIE,
                        accentHex = 0xFF3B82F6,
                        sortCue = matchLabel(results.movies.size),
                        cardStyle = ShelfCardStyle.POSTER_2_3,
                        vodItems = results.movies,
                    ),
                )
            }
            if ((filter == SearchFilter.ALL || filter == SearchFilter.SERIES) && results.series.isNotEmpty()) {
                add(
                    ShelfRowModel(
                        id = "search_series",
                        title = "Series",
                        mediaType = MediaType.SERIES,
                        accentHex = 0xFF8B5CF6,
                        sortCue = matchLabel(results.series.size),
                        cardStyle = ShelfCardStyle.POSTER_2_3,
                        vodItems = results.series,
                    ),
                )
            }
            if ((filter == SearchFilter.ALL || filter == SearchFilter.LIVE) && results.liveChannels.isNotEmpty()) {
                add(
                    ShelfRowModel(
                        id = "search_live",
                        title = "Live Channels",
                        mediaType = MediaType.LIVE_TV,
                        accentHex = 0xFFE5483B,
                        sortCue = "${results.liveChannels.size} channels",
                        cardStyle = ShelfCardStyle.LIVE_16_9,
                        liveItems = results.liveChannels,
                    ),
                )
            }
        }
    }

    val totalHits = results.movies.size + results.series.size + results.liveChannels.size
    val intFormat = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val carouselStates = rememberCarouselScrollStates(pageKey = query.trim() to filter)
    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onLiveClick = remember(onPlayLive) { { live: LiveCardModel -> onPlayLive(live.channelKey) } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = SlateSpace.s36,
                    end = SlateSpace.s36,
                    top = SlateSpace.s24,
                    bottom = SlateSpace.s12,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = SlateSize.savilleBlockWidth, height = SlateSize.savilleBlockHeight)
                        .background(colors.inkPrimary),
                )
                Text(
                    text = "Search",
                    style = SlateTheme.typography.rowHeading,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
            }

            if (query.trim().length >= 2 && !isSearching) {
                val formatted = intFormat.format(totalHits)
                Text(
                    text = if (totalHits == 1) "$formatted result" else "$formatted results",
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkMuted,
                    maxLines = 1,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s8),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(SlateShapes.md)
                        .background(colors.card)
                        .border(
                            width = if (isInputFocused) 2.dp else 1.dp,
                            color = if (isInputFocused) colors.focusBorder else colors.hairlineCard,
                            shape = SlateShapes.md,
                        )
                        .padding(horizontal = SlateSpace.s14),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "Search",
                        tint = if (isInputFocused) colors.inkPrimary else colors.inkSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Search movies, series, or live channels…",
                                style = SlateTheme.typography.bodySynopsis,
                                color = colors.inkMuted,
                            )
                        }
                        BasicTextField(
                            value = field,
                            onValueChange = { field = it },
                            singleLine = true,
                            textStyle = SlateTheme.typography.cardTitle.copy(color = colors.inkPrimary),
                            cursorBrush = SolidColor(colors.inkPrimary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focusManager.moveFocus(FocusDirection.Down) }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchInputFocusRequester)
                                .onFocusChanged { isInputFocused = it.isFocused }
                                // D-pad must be able to leave the field: Up/Down always, Left/Right at the text edges
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    val sel = field.selection
                                    val direction = when (event.key) {
                                        Key.DirectionDown -> FocusDirection.Down
                                        Key.DirectionUp -> FocusDirection.Up
                                        Key.DirectionLeft -> if (sel.collapsed && sel.start == 0) FocusDirection.Left else null
                                        Key.DirectionRight -> if (sel.collapsed && sel.end == field.text.length) FocusDirection.Right else null
                                        else -> null
                                    }
                                    direction != null && focusManager.moveFocus(direction)
                                },
                        )
                    }
                }

                if (query.isNotEmpty()) {
                    SlateActionButton(
                        onClick = { field = TextFieldValue("") },
                        primary = false,
                        contentPadding = PaddingValues(horizontal = SlateSpace.s14, vertical = SlateSpace.s12),
                    ) { ink ->
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear",
                            tint = ink,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Clear",
                            style = SlateTheme.typography.cardTitle,
                            color = ink,
                        )
                    }
                }
            }

            LazyRow(
                modifier = Modifier.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                items(SearchFilter.entries, key = { it.name }, contentType = { "chip" }) { option ->
                    SlateFilterChip(
                        label = option.label,
                        selected = filter == option,
                        onClick = { filter = option },
                    )
                }
            }
        }

        when {
            query.trim().length < 2 -> {
                Text(
                    text = "Type at least 2 characters to search movies, series, and live channels.",
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkMuted,
                    modifier = Modifier.padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s8),
                )
            }

            isSearching -> {
                SlateLoadingState(message = "Searching…")
            }

            resultRows.isEmpty() -> {
                SlateEmptyState(
                    title = "No Matches for \"${query.trim()}\"",
                    subtitle = "Try another title, actor, or channel name, or switch filter to All.",
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = SlateSpace.s8, bottom = SlateSpace.s44),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s24),
                ) {
                    items(resultRows, key = { it.id }, contentType = { it.cardStyle }) { row ->
                        ShelfRowSection(
                            row = row,
                            onVodClick = onVodClick,
                            onLiveClick = onLiveClick,
                            rowListState = carouselStates.stateFor(row.id),
                        )
                    }
                }
            }
        }
    }
}

private fun matchLabel(count: Int) = if (count == 1) "1 match" else "$count matches"
