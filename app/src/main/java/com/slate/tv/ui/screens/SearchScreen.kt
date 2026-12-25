package com.slate.tv.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.text.format.DateFormat
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.SpaceBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.SearchResultsModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.player.ChannelLogo
import com.slate.tv.ui.components.LocalCardMenu
import com.slate.tv.ui.components.focusWhen
import com.slate.tv.ui.components.rememberAsLastFocused
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val DEBOUNCE_MS = 200L
private const val MIN_QUERY = 2
private const val OUT_OF_VIEW_PX = 10_000

private sealed interface ResultGroup {
    val title: String
    val size: Int

    data class Titles(override val title: String, val cards: List<MediaCardModel>) : ResultGroup {
        override val size get() = cards.size
    }

    data class Channels(val channels: List<LiveCardModel>) : ResultGroup {
        override val title = "Live TV"
        override val size get() = channels.size
    }
}

/**
 * Voice first, one row of the app's own keys, then recent searches or results grouped by type.
 * D-pad movement is [searchMove]; a hardware keyboard types directly.
 */
@Composable
fun SearchScreen(
    repository: SlateRepositoryContract,
    onOpenDetail: (String) -> Unit,
    onPlayLive: (String) -> Unit,
    modifier: Modifier = Modifier,
    covered: Boolean = false,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var focus by remember { mutableStateOf(SearchFocus()) }
    var results by remember { mutableStateOf(SearchResultsModel()) }
    var onNow by remember { mutableStateOf<Map<String, GuideProgrammeModel>>(emptyMap()) }
    var history by remember { mutableStateOf<List<String>>(emptyList()) }
    var listening by remember { mutableStateOf(false) }
    var voiceMessage by remember { mutableStateOf<String?>(null) }
    // Set by voice and history, which should land on the results once they arrive
    var focusResults by remember { mutableStateOf(false) }
    var hasFocus by remember { mutableStateOf(false) }
    val consumedKeys = remember { mutableSetOf<Int>() }

    fun record(text: String) {
        val trimmed = text.trim()
        if (trimmed.length >= MIN_QUERY) scope.launch { history = repository.recordSearchQuery(trimmed) }
    }

    fun run(text: String) {
        query = text
        focusResults = true
        focus = focus.copy(zone = SearchZone.MIC, group = 0, item = 0)
        record(text)
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        listening = false
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) run(spoken)
        }
    }

    fun startVoice() {
        voiceMessage = null
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Search movies, series, or live channels")
        }
        listening = true
        runCatching { voiceLauncher.launch(intent) }.onFailure {
            listening = false
            voiceMessage = "Voice search isn't available on this device. Use the letters below."
        }
    }

    LaunchedEffect(Unit) { history = repository.getSearchHistory() }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.length < MIN_QUERY) {
            results = SearchResultsModel(query = trimmed)
            return@LaunchedEffect
        }
        delay(DEBOUNCE_MS)
        val found = repository.search(trimmed)
        val now = System.currentTimeMillis()
        val epgIds = found.liveChannels.map { it.epgChannelId }.filter { it.isNotBlank() }
        onNow = repository.getGuideProgrammes(epgIds, now, now + 1).mapValues { it.value.first() }
        results = found
    }

    val showingResults = query.isNotEmpty()
    val groups = remember(results) {
        listOf(
            ResultGroup.Titles("Movies", results.movies),
            ResultGroup.Titles("Series", results.series),
            ResultGroup.Channels(results.liveChannels),
        ).filter { it.size > 0 }
    }
    // Results are for the text on screen, not for what was typed a moment ago
    val upToDate = results.query.trim() == query.trim()

    LaunchedEffect(results, focusResults) {
        if (!focusResults || !upToDate || query.isEmpty()) return@LaunchedEffect
        focusResults = false
        if (groups.isNotEmpty()) focus = focus.copy(zone = SearchZone.LIST, group = 0, item = 0)
    }

    val menu = LocalCardMenu.current
    // The result OK is down on, until it is released or held
    var pressed by remember { mutableStateOf<MediaCardModel?>(null) }

    fun context() = SearchContext(
        showingResults = showingResults,
        groupSizes = groups.map { it.size },
        historySize = history.size,
    )

    fun edit(text: String) {
        voiceMessage = null
        focusResults = false
        query = text
        focus = focus.copy(group = 0, item = 0)
    }

    fun press(key: SearchKey) {
        when (key) {
            is SearchKey.Letter -> edit(query + key.char)
            SearchKey.Space -> if (query.isNotEmpty() && !query.endsWith(" ")) edit("$query ")
            SearchKey.Delete -> if (query.isNotEmpty()) edit(query.dropLast(1))
            SearchKey.Numbers -> Unit
        }
    }

    fun perform(action: SearchAction) {
        when (action) {
            SearchAction.Voice -> startVoice()
            is SearchAction.Press -> press(action.key)
            is SearchAction.OpenResult -> {
                val group = groups.getOrNull(action.group) ?: return
                record(query)
                when (group) {
                    is ResultGroup.Titles -> group.cards.getOrNull(action.item)?.let { onOpenDetail(it.itemKey) }
                    is ResultGroup.Channels ->
                        group.channels.getOrNull(action.item)?.let { onPlayLive(it.channelKey) }
                }
            }
            is SearchAction.RunHistory -> history.getOrNull(action.index)?.let { run(it) }
            SearchAction.ClearHistory -> {
                focus = SearchFocus()
                scope.launch {
                    repository.clearSearchHistory()
                    history = emptyList()
                }
            }
        }
    }

    fun move(direction: SearchDirection, from: SearchFocus = focus): Boolean {
        val outcome = searchMove(from, direction, context())
        focus = outcome.focus
        outcome.action?.let { perform(it) }
        return outcome.handled
    }

    fun resultAt(at: SearchFocus): MediaCardModel? {
        if (at.zone != SearchZone.LIST || !showingResults) return null
        return (groups.getOrNull(at.group) as? ResultGroup.Titles)?.cards?.getOrNull(at.item)
    }

    fun handleKey(event: AndroidKeyEvent): Boolean {
        val direction = when (event.keyCode) {
            AndroidKeyEvent.KEYCODE_DPAD_UP -> SearchDirection.UP
            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> SearchDirection.DOWN
            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> SearchDirection.LEFT
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> SearchDirection.RIGHT
            AndroidKeyEvent.KEYCODE_DPAD_CENTER,
            AndroidKeyEvent.KEYCODE_ENTER,
            AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
            -> SearchDirection.OK
            else -> null
        }
        if (direction != null) {
            // A result opens on release, so holding OK can open its menu instead
            val held = if (direction == SearchDirection.OK) resultAt(focus) else null
            if (held != null) {
                if (event.repeatCount == 0) {
                    pressed = held
                } else if (pressed != null) {
                    pressed = null
                    menu?.open(held)
                }
                return true
            }
            // Holding OK must not repeat a letter or reopen a title
            if (direction == SearchDirection.OK && event.repeatCount > 0) return true
            return move(direction)
        }
        if (event.keyCode == AndroidKeyEvent.KEYCODE_DEL) {
            press(SearchKey.Delete)
            return true
        }
        val typed = event.unicodeChar.toChar()
        when {
            typed.isLetterOrDigit() -> edit(query + typed)
            typed == ' ' -> press(SearchKey.Space)
            else -> return false
        }
        return true
    }

    // A loading Detail has nothing focusable yet, so focus alone can't tell that Back belongs to it
    BackHandler(enabled = !covered && hasFocus && query.isNotEmpty()) {
        edit("")
        focus = SearchFocus()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .onFocusChanged { hasFocus = it.hasFocus }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (covered) return@onPreviewKeyEvent false
                when (event.type) {
                    KeyEventType.KeyDown -> handleKey(native).also { if (it) consumedKeys.add(native.keyCode) }
                    KeyEventType.KeyUp -> {
                        if (pressed != null) {
                            pressed = null
                            move(SearchDirection.OK)
                        }
                        consumedKeys.remove(native.keyCode)
                    }
                    else -> false
                }
            },
    ) {
        Header(
            query = query,
            listening = listening,
            micActive = focus.zone == SearchZone.MIC,
            onMicFocused = { focus = focus.copy(zone = SearchZone.MIC) },
            onMic = { move(SearchDirection.OK, focus.copy(zone = SearchZone.MIC)) },
        )
        KeyRow(
            focus = focus,
            onFocused = { focus = focus.copy(zone = SearchZone.KEYS, key = it) },
            onClick = { move(SearchDirection.OK, focus.copy(zone = SearchZone.KEYS, key = it)) },
        )
        voiceMessage?.let { Hint(it) }

        when {
            !showingResults && history.isEmpty() -> Hint("Find movies, series and live channels.")
            !showingResults -> History(
                entries = history,
                focused = focus.item.takeIf { focus.zone == SearchZone.LIST },
                onFocused = { focus = focus.copy(zone = SearchZone.LIST, item = it) },
                onClick = { move(SearchDirection.OK, focus.copy(zone = SearchZone.LIST, item = it)) },
            )
            query.trim().length < MIN_QUERY -> Hint("Keep typing.")
            groups.isEmpty() -> {
                if (upToDate) Hint("No matches for \"${query.trim()}\".")
            }
            else -> Results(
                groups = groups,
                onNow = onNow,
                focus = focus,
                onFocused = { group, item -> focus = focus.copy(zone = SearchZone.LIST, group = group, item = item) },
                onClick = { group, item ->
                    move(SearchDirection.OK, focus.copy(zone = SearchZone.LIST, group = group, item = item))
                },
            )
        }
    }
}

private fun searchText(size: Int, weight: FontWeight = FontWeight.Medium) =
    TextStyle(fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = weight, fontFeatureSettings = "tnum")

/** Focus and click wiring shared by everything on this screen. */
@Composable
private fun Modifier.searchTarget(active: Boolean, onFocused: () -> Unit, onClick: () -> Unit): Modifier =
    rememberAsLastFocused()
        .focusWhen(active)
        .onFocusChanged { if (it.isFocused) onFocused() }
        .clickable(onClick = onClick)

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = searchText(18),
        color = SlateTheme.colors.inkSecondary,
        modifier = Modifier.padding(start = SlateSize.edgeStart, top = SlateSpace.s32),
    )
}

@Composable
private fun Header(query: String, listening: Boolean, micActive: Boolean, onMicFocused: () -> Unit, onMic: () -> Unit) {
    val colors = SlateTheme.colors
    var micFocused by remember { mutableStateOf(false) }
    val title = TextStyle(
        fontSize = 44.sp,
        lineHeight = 56.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.03).em,
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = SlateSize.edgeStart, end = SlateSize.edgeEnd, top = SlateSpace.s24),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s18),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(if (micFocused) colors.ctaPrimaryBg else colors.cardElevated)
                .onFocusChanged { micFocused = it.isFocused }
                .searchTarget(micActive, onMicFocused, onMic),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Mic,
                contentDescription = "Voice search",
                tint = if (micFocused) colors.ctaPrimaryInk else colors.inkPrimary,
                modifier = Modifier.size(28.dp),
            )
        }
        Row {
            Text(
                text = when {
                    listening -> "Listening…"
                    query.isEmpty() -> "Search"
                    else -> query
                },
                style = title,
                color = if (query.isEmpty() && !listening) colors.inkMuted else colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (query.isNotEmpty() && !listening) {
                Text("|", style = title.copy(fontWeight = FontWeight.ExtraLight), color = colors.inkSecondary)
            }
        }
    }
}

@Composable
private fun KeyRow(focus: SearchFocus, onFocused: (Int) -> Unit, onClick: (Int) -> Unit) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 28.dp, end = 40.dp, top = SlateSpace.s12),
    ) {
        searchKeys(focus.numbers).forEachIndexed { index, key ->
            var focused by remember { mutableStateOf(false) }
            val ink = if (focused) colors.ctaPrimaryInk else colors.inkPrimary
            Box(
                modifier = Modifier
                    .then(if (key is SearchKey.Letter) Modifier.weight(1f) else Modifier.width(46.dp))
                    .height(46.dp)
                    .clip(SlateShapes.sm)
                    .background(if (focused) colors.ctaPrimaryBg else Color.Transparent)
                    .onFocusChanged { focused = it.isFocused }
                    .searchTarget(
                        active = focus.zone == SearchZone.KEYS && focus.key == index,
                        onFocused = { onFocused(index) },
                        onClick = { onClick(index) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                when (key) {
                    is SearchKey.Letter -> Text(key.char.toString(), style = searchText(18), color = ink)
                    SearchKey.Numbers -> Text(if (focus.numbers) "abc" else "123", style = searchText(14), color = ink)
                    SearchKey.Space -> Icon(Icons.Outlined.SpaceBar, "Space", Modifier.size(20.dp), tint = ink)
                    SearchKey.Delete ->
                        Icon(Icons.AutoMirrored.Outlined.Backspace, "Delete", Modifier.size(20.dp), tint = ink)
                }
            }
        }
    }
}

@Composable
private fun History(entries: List<String>, focused: Int?, onFocused: (Int) -> Unit, onClick: (Int) -> Unit) {
    Column(modifier = Modifier.padding(start = 20.dp, end = SlateSpace.s32, top = SlateSpace.s24)) {
        Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s18)) {
            for (column in 0..1) {
                Column(modifier = Modifier.weight(1f)) {
                    entries.indices.drop(column * HISTORY_COLUMN).take(HISTORY_COLUMN).forEach { index ->
                        HistoryRow(
                            text = entries[index],
                            icon = true,
                            active = focused == index,
                            onFocused = { onFocused(index) },
                            onClick = { onClick(index) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        HistoryRow(
            text = "Clear history",
            icon = false,
            active = focused == entries.size,
            onFocused = { onFocused(entries.size) },
            onClick = { onClick(entries.size) },
            modifier = Modifier.padding(top = SlateSpace.s8),
        )
    }
}

@Composable
private fun HistoryRow(
    text: String,
    icon: Boolean,
    active: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .height(46.dp)
            .clip(SlateShapes.md)
            .background(if (focused) colors.ctaPrimaryBg else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .searchTarget(active, onFocused, onClick)
            .padding(horizontal = SlateSpace.s16),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s16),
    ) {
        val ink = if (focused) colors.ctaPrimaryInk else colors.inkPrimary
        if (icon) {
            Icon(
                Icons.Outlined.History,
                contentDescription = null,
                tint = if (focused) colors.ctaPrimaryInk else colors.inkSecondary,
                modifier = Modifier.size(19.dp),
            )
        }
        Text(
            text = text,
            style = searchText(if (icon) 21 else 16),
            color = if (icon || focused) ink else colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Groups above the focused one are left out, so the focused group is always at the top. */
@Composable
private fun Results(
    groups: List<ResultGroup>,
    onNow: Map<String, GuideProgrammeModel>,
    focus: SearchFocus,
    onFocused: (group: Int, item: Int) -> Unit,
    onClick: (group: Int, item: Int) -> Unit,
) {
    val colors = SlateTheme.colors
    val current = focus.group.coerceIn(0, groups.lastIndex)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = SlateSpace.s8)
            .clipToBounds()
            .wrapContentHeight(align = Alignment.Top, unbounded = true),
    ) {
        groups.forEachIndexed { groupIndex, group ->
            val isCurrent = groupIndex == current
            val item = if (isCurrent) focus.item.coerceIn(0, group.size - 1) else 0
            val visible = if (group is ResultGroup.Channels) 3 else 6
            val rowState = rememberLazyListState()
            LaunchedEffect(item, group.size) {
                rowState.scrollToItem((item - 1).coerceAtMost(group.size - visible).coerceAtLeast(0))
            }
            fun active(index: Int) = focus.zone == SearchZone.LIST && isCurrent && index == item

            // Groups above stay composed, only moved out of view: removing the focused poster
            // would drop focus back to the mic before the next group could take it
            Column(modifier = Modifier.movedOutOfView(groupIndex < current)) {
            Row(
                modifier = Modifier.padding(start = SlateSize.edgeStart, top = SlateSpace.s12, bottom = SlateSpace.s10),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(group.title, style = searchText(20, FontWeight.Bold), color = colors.inkPrimary)
                Text("${group.size}", style = searchText(17), color = colors.inkSecondary)
            }
            LazyRow(
                state = rowState,
                contentPadding = PaddingValues(start = SlateSize.edgeStart, end = SlateSize.edgeEnd),
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s16),
            ) {
                when (group) {
                    is ResultGroup.Titles -> itemsIndexed(group.cards, key = { _, card -> card.itemKey }) { index, card ->
                        Poster(card, active(index), { onFocused(groupIndex, index) }, { onClick(groupIndex, index) })
                    }
                    is ResultGroup.Channels -> itemsIndexed(group.channels, key = { _, it -> it.channelKey }) { index, channel ->
                        ChannelResult(
                            channel = channel,
                            programme = onNow[channel.epgChannelId],
                            active = active(index),
                            onFocused = { onFocused(groupIndex, index) },
                            onClick = { onClick(groupIndex, index) },
                        )
                    }
                }
            }
            if (isCurrent && group is ResultGroup.Titles) {
                group.cards.getOrNull(item)?.let { TitleDetail(it) }
            }
            }
        }
    }
}

private fun Modifier.movedOutOfView(hidden: Boolean): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, if (hidden) 0 else placeable.height) {
        placeable.place(0, if (hidden) -OUT_OF_VIEW_PX else 0)
    }
}

@Composable
private fun Poster(card: MediaCardModel, active: Boolean, onFocused: () -> Unit, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(width = 120.dp, height = 180.dp)
            .clip(SlateShapes.md)
            .background(colors.cardElevated)
            .border(SlateSize.focusBorder, if (focused) colors.focusBorder else Color.Transparent, SlateShapes.md)
            .semantics { contentDescription = card.title }
            .onFocusChanged { focused = it.isFocused }
            .searchTarget(active, onFocused, onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (card.posterUrl.isBlank()) {
            Text(
                text = card.title,
                style = searchText(15),
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
                maxLines = 4,
                modifier = Modifier.padding(SlateSpace.s8),
            )
        } else {
            AsyncImage(
                model = card.posterUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().padding(SlateSize.focusBorder),
            )
        }
    }
}

@Composable
private fun TitleDetail(card: MediaCardModel) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier.padding(start = SlateSize.edgeStart, end = SlateSize.edgeEnd, top = SlateSpace.s10),
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = card.title,
            style = searchText(18, FontWeight.SemiBold),
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        val facts = listOfNotNull(
            card.year.takeIf { it > 0 }?.toString(),
            card.runtime.takeIf { it > 0 && card.mediaType == MediaType.MOVIE }?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" },
        ).joinToString(" · ")
        if (facts.isNotEmpty()) Text(facts, style = searchText(16), color = colors.inkSecondary, maxLines = 1)
        if (card.rating > 0f) {
            Text("★ %.1f".format(Locale.US, card.rating), style = searchText(16), color = colors.stateRating)
        }
    }
}

@Composable
private fun ChannelResult(
    channel: LiveCardModel,
    programme: GuideProgrammeModel?,
    active: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current
    val timeFormat = remember(context) { DateFormat.getTimeFormat(context) }
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .size(width = 280.dp, height = 84.dp)
            .clip(SlateShapes.md)
            .background(colors.cardElevated)
            .border(SlateSize.focusBorder, if (focused) colors.focusBorder else Color.Transparent, SlateShapes.md)
            .onFocusChanged { focused = it.isFocused }
            .searchTarget(active, onFocused, onClick)
            .padding(horizontal = SlateSpace.s14),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        ChannelLogo(url = channel.logoUrl, size = 54.dp)
        Column {
            Text(
                text = programme?.title ?: channel.channelName,
                style = searchText(17, FontWeight.SemiBold),
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    programme?.let { timeFormat.format(Date(it.startMs)) },
                    listOfNotNull(channel.channelNum.takeIf { it > 0 }?.toString(), channel.channelName)
                        .joinToString(" "),
                ).joinToString(" · "),
                style = searchText(15),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
