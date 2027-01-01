package com.slate.tv.ui.touch

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.SearchResultsModel
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.ui.components.LocalCardMenu
import com.slate.tv.ui.components.formatRuntime
import com.slate.tv.ui.screens.SEARCH_DEBOUNCE_MS
import com.slate.tv.ui.screens.SEARCH_MIN_QUERY
import com.slate.tv.ui.screens.SearchContentState
import com.slate.tv.ui.screens.extractSpokenQuery
import com.slate.tv.ui.screens.searchContentState
import com.slate.tv.ui.screens.searchWithOnNow
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val VOICE_UNAVAILABLE = "Voice search isn't available on this device."

/** Search: the keyboard opens, results follow what is typed, grouped by type; recent searches until then. */
@Composable
fun TouchSearchScreen(env: TouchEnv, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val repository = env.repository
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }

    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf(SearchResultsModel()) }
    var onNow by remember { mutableStateOf<Map<String, GuideProgrammeModel>>(emptyMap()) }
    var history by remember { mutableStateOf<List<String>>(emptyList()) }
    var picks by remember { mutableStateOf<List<ShelfRowModel>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var voiceMessage by remember { mutableStateOf<String?>(null) }

    fun record(text: String) {
        val trimmed = text.trim()
        if (trimmed.length >= SEARCH_MIN_QUERY) scope.launch { history = repository.recordSearchQuery(trimmed) }
    }

    fun run(text: String) {
        focusManager.clearFocus()
        voiceMessage = null
        query = text
        record(text)
    }

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            extractSpokenQuery(result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS))?.let(::run)
        }
    }

    fun startVoice() {
        voiceMessage = null
        focusManager.clearFocus()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        try {
            voice.launch(intent)
        } catch (_: ActivityNotFoundException) {
            voiceMessage = VOICE_UNAVAILABLE
        }
    }

    LaunchedEffect(Unit) { history = repository.getSearchHistory() }
    val nonce = env.viewModel.uiState.collectAsState().value.refreshNonce
    LaunchedEffect(nonce) { picks = repository.searchPicks() }
    // The keyboard is for a new search, not for coming back to one
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        error = null
        if (trimmed.length < SEARCH_MIN_QUERY) {
            searching = false
            results = SearchResultsModel(query = trimmed)
            onNow = emptyMap()
            return@LaunchedEffect
        }
        searching = true
        delay(SEARCH_DEBOUNCE_MS)
        try {
            val (found, programmes) = searchWithOnNow(repository, trimmed)
            onNow = programmes
            results = found
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            results = SearchResultsModel(query = trimmed)
            onNow = emptyMap()
            error = "Couldn't search right now. Try again."
        } finally {
            searching = false
        }
    }

    val hasResults = results.movies.isNotEmpty() || results.series.isNotEmpty() || results.liveChannels.isNotEmpty()
    // Results are for the text on screen, not for what was typed a moment ago
    val upToDate = results.query.trim() == query.trim()
    val loading = searching || (query.trim().length >= SEARCH_MIN_QUERY && !upToDate && error == null)

    Column(modifier.fillMaxSize()) {
        TouchSearchBar(
            query = query,
            onQuery = {
                voiceMessage = null
                query = it
            },
            onDone = { run(query) },
            onVoice = ::startVoice,
            onBack = onBack,
            focus = focus,
        )
        voiceMessage?.let { Hint(it) }
        TouchSearchContent(
            state = searchContentState(query, history.isNotEmpty(), loading, hasResults, error),
            results = results,
            onNow = onNow,
            history = history,
            picks = picks,
            onPlayVod = { env.viewModel.playVod(it) },
            onOpen = {
                focusManager.clearFocus()
                record(query)
                env.viewModel.openDetail(it)
            },
            onPlayLive = {
                focusManager.clearFocus()
                record(query)
                env.viewModel.playLive(it)
            },
            onRun = ::run,
            onClearHistory = {
                scope.launch {
                    repository.clearSearchHistory()
                    history = emptyList()
                }
            },
        )
    }
}

@Composable
internal fun TouchSearchBar(
    query: String,
    onQuery: (String) -> Unit,
    onDone: () -> Unit,
    onVoice: () -> Unit,
    onBack: () -> Unit,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val phone = LocalFormFactor.current == FormFactor.PHONE
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = if (phone) SlateSpace.s4 else touchEdge(), end = touchEdge(), top = SlateSpace.s8, bottom = SlateSpace.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (phone) TouchIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
        TouchTextField(
            value = query,
            onValueChange = onQuery,
            placeholder = "Search",
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onDone() }),
            modifier = Modifier.widthIn(max = 720.dp).weight(1f, fill = false).focusRequester(focus),
            leading = { Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.inkSecondary) },
            trailing = {
                Row {
                    if (query.isNotEmpty()) TouchIconButton(Icons.Rounded.Close, "Clear", { onQuery("") })
                    TouchIconButton(Icons.Rounded.Mic, "Voice search", onVoice)
                }
            },
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = TouchType.body,
        color = SlateTheme.colors.inkSecondary,
        modifier = Modifier.padding(horizontal = touchEdge(), vertical = SlateSpace.s12),
    )
}

/** Everything under the field. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TouchSearchContent(
    state: SearchContentState,
    results: SearchResultsModel,
    onNow: Map<String, GuideProgrammeModel>,
    history: List<String>,
    onOpen: (itemKey: String) -> Unit,
    onPlayLive: (channelKey: String) -> Unit,
    onRun: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
    /** Shown under the recent searches before anything is typed. */
    picks: List<ShelfRowModel> = emptyList(),
    onPlayVod: (itemKey: String) -> Unit = {},
) {
    val tablet = LocalFormFactor.current == FormFactor.TABLET
    val listState = rememberLazyListState()
    val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding()

    fun LazyListScope.recent() {
        if (history.isEmpty()) return
        item(key = "recent") { TouchSectionHeading("Recent searches") }
        if (tablet) {
            item(key = "recent_chips") {
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = touchEdge()),
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                ) {
                    history.forEach { TouchChip(it, selected = false, onClick = { onRun(it) }) }
                    TouchSecondaryButton("Clear history", onClearHistory)
                }
            }
        } else {
            items(history, key = { "history_$it" }) { entry ->
                TouchListRow(
                    title = entry,
                    onClick = { onRun(entry) },
                    leading = { Icon(Icons.Outlined.History, contentDescription = null, tint = SlateTheme.colors.inkSecondary) },
                )
            }
            item(key = "clear_history") { TouchSecondaryButton("Clear history", onClearHistory, Modifier.padding(start = SlateSpace.s4)) }
        }
    }

    fun LazyListScope.picks() {
        items(picks, key = { it.id }) { row ->
            TouchFeedShelf(row = row, onOpen = onOpen, onPlayVod = onPlayVod, onPlayLive = onPlayLive)
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = maxWidth
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = keyboard + SlateSpace.s24)) {
            when (state) {
                SearchContentState.EmptyHistory ->
                    if (picks.isEmpty()) item { Hint("Find movies, series and live channels.") } else picks()
                SearchContentState.History -> {
                    recent()
                    picks()
                }
                SearchContentState.TooShort -> item { Hint("Keep typing.") }
                SearchContentState.Loading -> item { TouchLoading(Modifier.fillMaxWidth().heightIn(min = 120.dp)) }
                is SearchContentState.Error -> item { Hint(state.message) }
                is SearchContentState.NoMatches -> item { Hint("No matches for \"${state.query}\".") }
                SearchContentState.Results -> {
                    if (tablet) {
                        tabletTitles(results, width >= 840.dp, onOpen)
                    } else {
                        phoneTitles("Movies", results.movies, onOpen)
                        phoneTitles("Series", results.series, onOpen)
                    }
                    if (results.liveChannels.isNotEmpty()) {
                        item(key = "live") { TouchSectionHeading("Live TV", count = results.liveChannels.size.toString()) }
                        val across = if (!tablet) 1 else if (width >= 960.dp) 3 else 2
                        items(results.liveChannels.chunked(across), key = { "live_" + it.first().channelKey }) { channels ->
                            Row(Modifier.fillMaxWidth()) {
                                channels.forEach { channel ->
                                    ChannelResult(channel, onNow[channel.epgChannelId], { onPlayLive(channel.channelKey) }, Modifier.weight(1f))
                                }
                                repeat(across - channels.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    if (tablet) recent()
                }
            }
        }
    }
}

/** Movies beside series where there is room for both, else one over the other. */
private fun LazyListScope.tabletTitles(results: SearchResultsModel, sideBySide: Boolean, onOpen: (String) -> Unit) {
    val groups = listOf("Movies" to results.movies, "Series" to results.series).filter { it.second.isNotEmpty() }
    if (sideBySide && groups.size == 2) {
        item(key = "titles") {
            Row(Modifier.fillMaxWidth()) {
                groups.forEach { (title, cards) -> PosterResults(title, cards, onOpen, Modifier.weight(1f)) }
            }
        }
    } else {
        items(groups, key = { it.first }) { (title, cards) -> PosterResults(title, cards, onOpen) }
    }
}

@Composable
private fun PosterResults(title: String, cards: List<MediaCardModel>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    TouchShelf(title, modifier, count = cards.size.toString()) {
        items(cards, key = { it.itemKey }) { card ->
            Column(Modifier.width(150.dp)) {
                TouchPoster(card, onClick = { onOpen(card.itemKey) }, width = 150.dp, caption = card.title)
                TouchRatedText(card.year.takeIf { it > 0 }?.toString().orEmpty(), card.rating, style = TouchType.caption, maxLines = 1)
            }
        }
    }
}

private fun LazyListScope.phoneTitles(title: String, cards: List<MediaCardModel>, onOpen: (String) -> Unit) {
    if (cards.isEmpty()) return
    item(key = title) { TouchSectionHeading(title, count = cards.size.toString()) }
    items(cards, key = { it.itemKey }) { card -> TitleResult(card, { onOpen(card.itemKey) }) }
}

@Composable
private fun TitleResult(card: MediaCardModel, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    val menu = LocalCardMenu.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .touchClickable(onHold = menu?.let { m -> { m.open(card) } }, onClick = onClick)
            .padding(horizontal = touchEdge(), vertical = SlateSpace.s6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        TouchArtwork(card.posterUrl, card.title, Modifier.size(54.dp, 81.dp))
        Column(Modifier.weight(1f)) {
            Text(card.title, style = TouchType.button, color = colors.inkPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val facts = listOf(
                card.year.takeIf { it > 0 }?.toString().orEmpty(),
                if (card.mediaType == MediaType.MOVIE) formatRuntime(card.runtime) else "",
            ).filter { it.isNotBlank() }.joinToString(" · ")
            TouchRatedText(facts, card.rating, Modifier.padding(top = SlateSpace.s2))
        }
    }
}

/** A channel found: what is on, then its number and name, and "On now" or the time it started. */
@Composable
private fun ChannelResult(
    channel: LiveCardModel,
    programme: GuideProgrammeModel?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val time = remember(context) { DateFormat.getTimeFormat(context) }
    val name = listOfNotNull(channel.channelNum.takeIf { it > 0 }?.toString(), channel.channelName).joinToString(" ")
    Box(modifier) {
        TouchListRow(
            title = programme?.title ?: channel.channelName,
            subtitle = listOfNotNull(name, programme?.let { time.format(Date(it.startMs)) }).joinToString(" · "),
            onClick = onClick,
            leading = { TouchChannelLogo(channel.logoUrl, channel.channelName) },
        )
    }
}
