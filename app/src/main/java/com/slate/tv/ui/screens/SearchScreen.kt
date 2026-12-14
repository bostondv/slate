package com.slate.tv.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Mic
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
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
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
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateTheme
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class SearchFilter(val label: String) {
    ALL("All"),
    MOVIES("Movies"),
    SERIES("Series"),
    LIVE("Live"),
}

/**
 * Instant FTS4 local search bar + type filter chips (All, Movies, Series, Live) + grouped pure rows.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    repository: SlateRepositoryContract,
    onOpenDetail: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()

    var field by remember { mutableStateOf(TextFieldValue("")) }
    val query = field.text
    var filter by remember { mutableStateOf(SearchFilter.ALL) }
    var isSearching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(SearchResultsModel()) }
    var isInputFocused by remember { mutableStateOf(false) }
    var searchHistory by remember { mutableStateOf<List<String>>(emptyList()) }
    var voiceStatusMessage by remember { mutableStateOf<String?>(null) }
    val voiceFocusRequester = remember { FocusRequester() }
    val searchInputFocusRequester = remember { FocusRequester() }
    val filterRowFocusRequester = remember { FocusRequester() }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) {
                voiceStatusMessage = null
                field = TextFieldValue(spoken, TextRange(spoken.length))
                if (spoken.length >= 2) {
                    coroutineScope.launch {
                        searchHistory = repository.recordSearchQuery(spoken)
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { voiceFocusRequester.requestFocus() }
        searchHistory = repository.getSearchHistory()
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
                        sortCue = channelLabel(results.liveChannels.size),
                        cardStyle = ShelfCardStyle.LIVE_16_9,
                        liveItems = results.liveChannels,
                    ),
                )
            }
        }
    }

    val filteredHits = when (filter) {
        SearchFilter.ALL -> results.movies.size + results.series.size + results.liveChannels.size
        SearchFilter.MOVIES -> results.movies.size
        SearchFilter.SERIES -> results.series.size
        SearchFilter.LIVE -> results.liveChannels.size
    }
    val intFormat = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val carouselStates = rememberCarouselScrollStates(pageKey = query.trim() to filter)
    val onVodClick = remember(onOpenDetail, query) {
        { card: MediaCardModel ->
            val trimmed = query.trim()
            if (trimmed.length >= 2) {
                coroutineScope.launch {
                    searchHistory = repository.recordSearchQuery(trimmed)
                }
            }
            onOpenDetail(card.itemKey)
        }
    }
    val onLiveClick = remember(onPlayLive, query) {
        { live: LiveCardModel ->
            val trimmed = query.trim()
            if (trimmed.length >= 2) {
                coroutineScope.launch {
                    searchHistory = repository.recordSearchQuery(trimmed)
                }
            }
            onPlayLive(live.channelKey)
        }
    }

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
                val formatted = intFormat.format(filteredHits)
                Text(
                    text = if (filteredHits == 1) "$formatted result" else "$formatted results",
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
                SlateActionButton(
                    onClick = {
                        voiceStatusMessage = null
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                            )
                            putExtra(
                                RecognizerIntent.EXTRA_PROMPT,
                                "Search movies, series, or live channels",
                            )
                        }
                        runCatching { voiceLauncher.launch(intent) }.onFailure {
                            voiceStatusMessage = "Voice search isn't available on this device — type to search."
                            runCatching { searchInputFocusRequester.requestFocus() }
                        }
                    },
                    primary = true,
                    contentPadding = PaddingValues(horizontal = SlateSpace.s16, vertical = SlateSpace.s12),
                    modifier = Modifier
                        .height(48.dp)
                        .focusRequester(voiceFocusRequester)
                        .focusProperties { down = filterRowFocusRequester },
                ) { ink ->
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = "Voice search",
                        tint = ink,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Voice",
                        style = SlateTheme.typography.cardTitle,
                        color = ink,
                        maxLines = 1,
                    )
                }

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
                            onValueChange = {
                                voiceStatusMessage = null
                                field = it
                            },
                            singleLine = true,
                            textStyle = SlateTheme.typography.cardTitle.copy(color = colors.inkPrimary),
                            cursorBrush = SolidColor(colors.inkPrimary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val trimmed = field.text.trim()
                                    if (trimmed.length >= 2) {
                                        coroutineScope.launch {
                                            searchHistory = repository.recordSearchQuery(trimmed)
                                        }
                                    }
                                    focusManager.moveFocus(FocusDirection.Down)
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchInputFocusRequester)
                                .focusProperties { down = filterRowFocusRequester }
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
                        onClick = {
                            runCatching { searchInputFocusRequester.requestFocus() }
                            field = TextFieldValue("")
                        },
                        primary = false,
                        contentPadding = PaddingValues(horizontal = SlateSpace.s14, vertical = SlateSpace.s12),
                        modifier = Modifier
                            .height(48.dp)
                            .focusProperties { down = filterRowFocusRequester },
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

            voiceStatusMessage?.let { status ->
                Text(
                    text = status,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                    maxLines = 2,
                )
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
                        modifier = if (filter == option) {
                            Modifier.focusRequester(filterRowFocusRequester)
                        } else {
                            Modifier
                        },
                    )
                }
            }
        }

        when {
            query.trim().length < 2 -> {
                if (searchHistory.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s12),
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Recent Searches",
                                style = SlateTheme.typography.cardTitle,
                                color = colors.inkSecondary,
                                maxLines = 1,
                            )
                            SlateActionButton(
                                onClick = {
                                    runCatching { searchInputFocusRequester.requestFocus() }
                                    coroutineScope.launch {
                                        repository.clearSearchHistory()
                                        searchHistory = emptyList()
                                    }
                                },
                                primary = false,
                                contentPadding = PaddingValues(
                                    horizontal = SlateSpace.s14,
                                    vertical = SlateSpace.s8,
                                ),
                            ) { ink ->
                                Text(
                                    text = "Clear",
                                    style = SlateTheme.typography.metaTabular,
                                    color = ink,
                                    maxLines = 1,
                                )
                            }
                        }

                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                        ) {
                            searchHistory.forEach { item ->
                                SlateFocusableCard(
                                    onClick = {
                                        runCatching { searchInputFocusRequester.requestFocus() }
                                        voiceStatusMessage = null
                                        field = TextFieldValue(item, TextRange(item.length))
                                        coroutineScope.launch {
                                            searchHistory = repository.recordSearchQuery(item)
                                        }
                                    },
                                    shape = SlateShapes.md,
                                    containerColor = colors.card,
                                    unfocusedBorderColor = colors.hairlineCard,
                                    focusScale = 1.03f,
                                ) { isFocused ->
                                    Row(
                                        modifier = Modifier.padding(
                                            horizontal = SlateSpace.s14,
                                            vertical = SlateSpace.s10,
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.History,
                                            contentDescription = null,
                                            tint = if (isFocused) colors.inkPrimary else colors.inkMuted,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = item,
                                            style = SlateTheme.typography.metaTabular,
                                            color = if (isFocused) colors.inkPrimary else colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Press Voice or type at least 2 characters to search movies, series, and live channels.",
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkMuted,
                        modifier = Modifier.padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s8),
                    )
                }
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

private fun channelLabel(count: Int) = if (count == 1) "1 channel" else "$count channels"
