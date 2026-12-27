package com.slate.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PersonKey
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SourceOption
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.ui.components.holdsSideways
import com.slate.tv.ui.components.LocalRailFocusRequester
import com.slate.tv.ui.components.RowScroll
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.IconActionButton
import com.slate.tv.ui.components.LocalFocusMemory
import com.slate.tv.ui.components.RatingActions
import com.slate.tv.ui.components.MetaLine
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SizedImage
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateActionRow
import com.slate.tv.ui.components.SlateBottomPanel
import com.slate.tv.ui.components.SlateChoice
import com.slate.tv.ui.components.SlateChoiceList
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SlateTab
import com.slate.tv.ui.components.cleanSynopsis
import com.slate.tv.ui.components.formatRuntime
import com.slate.tv.ui.components.progressLine
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Detail covers the rail, so its left edge includes the rail's width. */
private val DetailEdge = SlateSize.railCollapsed + SlateSize.edgeStart
private val MovieHeaderHeight = 460.dp
private val SeriesHeaderHeight = 312.dp
/** What follows the header, a frame apart: nothing, the cast, More like this. */
private val BELOW_HEADER = listOf(0, 1, 2)

/**
 * A title: full-bleed picture, words and actions on it, then episodes (series), cast and More like this.
 * One that isn't out yet has a date and "Remind me" in place of playing.
 * Technical source detail lives only in More sources.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(
    itemKey: String,
    repository: SlateRepositoryContract,
    refreshNonce: Int,
    onBack: () -> Unit,
    onPlayItem: (itemKey: String, sourceIndex: Int, episode: EpisodeModel?) -> Unit,
    onOpenRelated: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** Coming back from a title or person opened here: its key on the Detail stack, to focus its card again. */
    restoreRelatedKey: String? = null,
    onStartOver: ((itemKey: String, sourceIndex: Int) -> Unit)? = null,
    onSavedChanged: () -> Unit = {},
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    val playRequester = remember { FocusRequester() }
    val sourcesRequester = remember { FocusRequester() }
    val relatedRestoreRequester = remember { FocusRequester() }
    val seasonRequester = remember { FocusRequester() }
    val episodeRequester = remember { FocusRequester() }
    val trailerRequester = remember { FocusRequester() }
    val relatedRowState = remember(itemKey) { LazyListState() }
    val castRowState = remember(itemKey) { LazyListState() }
    var showTrailer by remember(itemKey) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val headerFocus = remember { booleanArrayOf(false) }
    val scrollSpec = rememberTopHeldScrollSpec(listState, headerFocus)

    var isLoading by remember(itemKey) { mutableStateOf(true) }
    var detail by remember(itemKey) { mutableStateOf<TitleDetailModel?>(null) }
    var sourceIndex by remember(itemKey) { mutableIntStateOf(0) }
    var showSources by remember(itemKey) { mutableStateOf(false) }
    var selectedSeason by remember(itemKey) { mutableIntStateOf(1) }
    var menuEpisode by remember(itemKey) { mutableStateOf<EpisodeModel?>(null) }
    val focusMemory = LocalFocusMemory.current

    // Something was marked: show it in place, without moving the season or the chosen source
    fun change(write: suspend () -> Unit) {
        scope.launch {
            write()
            repository.getTitleDetail(itemKey)?.let { fresh ->
                // A provider that doesn't answer must not take the episodes off the page
                detail = if (fresh.seasons.isEmpty()) fresh.copy(seasons = detail?.seasons.orEmpty()) else fresh
                onSavedChanged()
            }
        }
    }

    LaunchedEffect(itemKey, refreshNonce) {
        isLoading = detail == null
        val before = detail
        val loaded = repository.getTitleDetail(itemKey)
        detail = loaded
        if (loaded != null) {
            // A later reload keeps the chosen source, and the chosen season unless the next episode moved
            if (before == null) sourceIndex = loaded.sources.indexOfFirst { it.isPrimary }.coerceAtLeast(0)
            if (loaded.seasons.isNotEmpty() && before?.resumeEpisodeId != loaded.resumeEpisodeId) {
                selectedSeason = loaded.seasons.entries
                    .firstOrNull { (_, eps) -> eps.any { it.episodeId == loaded.resumeEpisodeId } }
                    ?.key
                    ?: loaded.seasons.keys.minOrNull() ?: 1
            }
        }
        isLoading = false
    }

    LaunchedEffect(detail?.card?.itemKey) {
        if (detail == null) return@LaunchedEffect
        withFrameNanos { }
        val restorePerson = PersonKey.personId(restoreRelatedKey)
        val faceIdx = castFaces(detail?.people.orEmpty()).indexOfFirst { it.personId == restorePerson }
        if (faceIdx >= 0) {
            listState.scrollToItem(if (detail?.seasons.isNullOrEmpty()) 1 else 2) // the item after header and episodes
            castRowState.scrollToItem(faceIdx)
            repeat(6) {
                withFrameNanos { }
                if (runCatching { relatedRestoreRequester.requestFocus() }.isSuccess) return@LaunchedEffect
            }
        }
        val restoreIdx = detail?.relatedPlayable.orEmpty().indexOfFirst { it.itemKey == restoreRelatedKey }
        if (restoreRelatedKey != null && restoreIdx >= 0) {
            // Unwinding More like this: land on the card that launched the child title
            listState.scrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
            relatedRowState.scrollToItem(restoreIdx)
            repeat(6) {
                withFrameNanos { }
                if (runCatching { relatedRestoreRequester.requestFocus() }.isSuccess) return@LaunchedEffect
            }
        }
        runCatching { playRequester.requestFocus() }
        withFrameNanos { }
        listState.scrollToItem(0) // focusing Play must not scroll the title off the top
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        val model = detail
        when {
            isLoading -> SlateLoadingState(message = "Loading…", modifier = Modifier.padding(start = SlateSize.railCollapsed))
            model == null -> SlateEmptyState(
                title = "Not available",
                subtitle = "This title is no longer in your playlist.",
                actionLabel = "Back",
                onAction = onBack,
                modifier = Modifier.padding(start = SlateSize.railCollapsed),
            )
            else -> {
                val card = model.card
                val resumeEpisode = model.seasons.values.flatten()
                    .firstOrNull { it.episodeId == model.resumeEpisodeId }
                val isSeries = model.seasons.isNotEmpty()

                DetailPicture(card.backdropUrl.ifBlank { if (model.isUpcoming) "" else card.posterUrl }, listState)

                // The words and buttons first, then the shelves below them
                val below = BELOW_HEADER.arriving(key = itemKey, whole = restoreRelatedKey != null).last()
                val faces = remember(model.people) { castFaces(model.people) }
                CompositionLocalProvider(LocalBringIntoViewSpec provides scrollSpec, LocalRailFocusRequester provides null) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                    ) {
                        item(key = "header", contentType = "header") {
                            DetailHeader(
                                model = model,
                                resumeEpisode = resumeEpisode,
                                playRequester = playRequester,
                                sourcesRequester = sourcesRequester,
                                trailerRequester = trailerRequester,
                                onShowTrailer = { showTrailer = true },
                                modifier = Modifier
                                    .height(if (isSeries) SeriesHeaderHeight else MovieHeaderHeight)
                                    .onFocusChanged { headerFocus[0] = it.hasFocus },
                                onPlay = { onPlayItem(card.itemKey, sourceIndex, resumeEpisode) },
                                onStartOver = onStartOver?.let { startOver -> { startOver(card.itemKey, sourceIndex) } },
                                onToggleSave = {
                                    scope.launch {
                                        val saved = repository.toggleSaved(card.itemKey, card.mediaType)
                                        detail = model.copy(isSaved = saved)
                                        onSavedChanged()
                                    }
                                },
                                onToggleReminder = {
                                    // For an owned title with nothing more to wait for, the button leaves
                                    if (!model.canRemind) runCatching { playRequester.requestFocus() }
                                    scope.launch {
                                        val on = repository.toggleReminder(card.itemKey)
                                        detail = detail?.copy(isReminded = on)
                                        onSavedChanged()
                                    }
                                },
                                onShowSources = { showSources = true },
                                onSetWatched = { watched -> change { repository.setWatched(card.itemKey, null, watched) } },
                                onVote = { vote -> change { repository.setVote(card.itemKey, card.mediaType, vote) } },
                                onRemoveFromContinue = {
                                    // The button leaves with the row's entry
                                    runCatching { playRequester.requestFocus() }
                                    change { repository.removeFromContinueWatching(card.itemKey) }
                                },
                            )
                        }

                        if (isSeries) {
                            item(key = "episodes", contentType = "episodes") {
                                EpisodeBrowser(
                                    model = model,
                                    selectedSeason = selectedSeason,
                                    onSelectSeason = { selectedSeason = it },
                                    seasonRequester = seasonRequester,
                                    episodeRequester = episodeRequester,
                                    onPlay = { onPlayItem(card.itemKey, sourceIndex, it) },
                                    onMenu = { menuEpisode = it },
                                )
                            }
                        }

                        if (below >= 1 && faces.isNotEmpty()) {
                            item(key = "cast", contentType = "cast") {
                                CastShelf(
                                    faces = faces,
                                    onOpen = { onOpenRelated(PersonKey.of(it)) },
                                    rowState = castRowState,
                                    restoreId = PersonKey.personId(restoreRelatedKey),
                                    restoreRequester = relatedRestoreRequester,
                                    startPadding = DetailEdge,
                                )
                            }
                        }

                        if (below >= 2 && model.relatedPlayable.isNotEmpty()) {
                            item(key = "more_like_this", contentType = "related") {
                                val row = remember(model.relatedPlayable) {
                                    ShelfRowModel(
                                        id = "related",
                                        title = "More like this",
                                        mediaType = card.mediaType,
                                        accentHex = 0L,
                                        sortCue = "",
                                        cardStyle = ShelfCardStyle.POSTER_2_3,
                                        vodItems = model.relatedPlayable,
                                    )
                                }
                                ShelfRowSection(
                                    row = row,
                                    onVodClick = { onOpenRelated(it.itemKey) },
                                    onLiveClick = {},
                                    rowListState = relatedRowState,
                                    cardFocusRequesterForKey = { key ->
                                        relatedRestoreRequester.takeIf { key == restoreRelatedKey }
                                    },
                                    startPadding = DetailEdge,
                                )
                            }
                        }
                    }
                }

                if (showTrailer) {
                    TrailerPlayer(
                        videoId = model.trailerId,
                        onClose = {
                            showTrailer = false
                            scope.launch {
                                withFrameNanos { }
                                runCatching { trailerRequester.requestFocus() }
                            }
                        },
                    )
                }

                menuEpisode?.let { episode ->
                    val restoreFocus = remember(episode.episodeId) { focusMemory?.bookmark() }
                    fun closeMenu() {
                        menuEpisode = null
                        scope.launch {
                            withFrameNanos { }
                            restoreFocus?.invoke()
                        }
                    }
                    EpisodeMenu(
                        episode = episode,
                        inOrder = model.seasons.entries.sortedBy { it.key }.flatMap { it.value },
                        onPlay = {
                            menuEpisode = null
                            onPlayItem(card.itemKey, sourceIndex, episode)
                        },
                        onSetWatched = { watched ->
                            closeMenu()
                            change { repository.setWatched(card.itemKey, episode, watched) }
                        },
                        onDismiss = ::closeMenu,
                    )
                }

                if (showSources) {
                    SourcesPanel(
                        sources = model.sources,
                        selectedIndex = sourceIndex,
                        onChoose = { index ->
                            sourceIndex = index
                            showSources = false
                            onPlayItem(card.itemKey, index, resumeEpisode)
                        },
                        onDismiss = {
                            showSources = false
                            scope.launch {
                                withFrameNanos { }
                                runCatching { sourcesRequester.requestFocus() }
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * While a header button has focus the page sits at the top. The TV default would scroll each focused
 * button up to its pivot, taking the title off the screen.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberTopHeldScrollSpec(listState: LazyListState, headerFocus: BooleanArray): BringIntoViewSpec {
    val pivot = LocalBringIntoViewSpec.current
    return remember(pivot, listState, headerFocus) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
                !headerFocus[0] -> pivot.calculateScrollDistance(offset, size, containerSize)
                listState.firstVisibleItemIndex > 0 -> -containerSize
                else -> -listState.firstVisibleItemScrollOffset.toFloat()
            }
        }
    }
}

/** The picture stays put and dims as the list scrolls over it (draw phase only). */
@Composable
private fun DetailPicture(url: String, listState: LazyListState) {
    val canvas = SlateTheme.colors.canvas
    if (url.isBlank()) return
    SizedImage(
        url = url,
        widthPx = 1920,
        heightPx = 1080,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val scrolled = if (listState.firstVisibleItemIndex > 0) {
                    1f
                } else {
                    (listState.firstVisibleItemScrollOffset / size.height * 3f).coerceIn(0f, 1f)
                }
                alpha = 1f - 0.75f * scrolled
            }
            .drawWithCache {
                val left = Brush.horizontalGradient(
                    0f to canvas,
                    0.32f to canvas.copy(alpha = 0.86f),
                    0.58f to canvas.copy(alpha = 0.42f),
                    0.85f to Color.Transparent,
                )
                val top = size.height * 0.4f
                val bottom = Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.55f to canvas.copy(alpha = 0.72f),
                    1f to canvas,
                    startY = top,
                    endY = size.height,
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(left)
                    drawRect(bottom, Offset(0f, top), Size(size.width, size.height - top))
                }
            },
    )
}

/** "Coming Friday, December 18, 2026", or that a title already out isn't in the playlist. */
internal fun comingLine(releaseDate: String, today: LocalDate = LocalDate.now()): String {
    val date = runCatching { LocalDate.parse(releaseDate) }.getOrNull() ?: return "Coming soon"
    if (date.isBefore(today)) return "Not in your playlist yet"
    return "Coming " + date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.US))
}

/** Minutes left in what Play would resume, or 0 when it can't be told. */
private fun minutesLeft(model: TitleDetailModel, episode: EpisodeModel?): Pair<Int, Float> {
    val watchedMin = model.resumePositionMs / 60_000f
    if (watchedMin <= 0f) return 0 to 0f
    val fraction = episode?.progressFraction?.takeIf { it > 0f }
        ?: model.card.runtime.takeIf { episode == null && it > 0 }?.let { watchedMin / it }
        ?: return 0 to 0f
    val left = (watchedMin / fraction.coerceAtMost(1f) - watchedMin).toInt()
    return left.coerceAtLeast(0) to fraction.coerceIn(0f, 1f)
}

@Composable
private fun DetailHeader(
    model: TitleDetailModel,
    resumeEpisode: EpisodeModel?,
    playRequester: FocusRequester,
    sourcesRequester: FocusRequester,
    trailerRequester: FocusRequester,
    onShowTrailer: () -> Unit,
    onPlay: () -> Unit,
    onStartOver: (() -> Unit)?,
    onToggleSave: () -> Unit,
    onToggleReminder: () -> Unit,
    onShowSources: () -> Unit,
    onSetWatched: (Boolean) -> Unit,
    onVote: (Int) -> Unit,
    onRemoveFromContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val card = model.card
    val resuming = resumeEpisode != null || model.resumePositionMs > 0L
    val (left, fraction) = minutesLeft(model, resumeEpisode)
    val playLabel = if (!resuming) {
        "Play"
    } else {
        listOfNotNull(
            "Resume" + resumeEpisode?.let { " S${it.seasonNumber} E${it.episodeNumber}" }.orEmpty(),
            formatRuntime(left).takeIf { it.isNotBlank() }?.let { "$it left" },
        ).joinToString(" · ")
    }
    val meta = listOf(
        card.year.takeIf { it > 0 }?.toString().orEmpty(),
        if (card.mediaType == MediaType.SERIES && model.seasons.isNotEmpty()) {
            "${model.seasons.size} ${if (model.seasons.size == 1) "season" else "seasons"}"
        } else {
            formatRuntime(card.runtime)
        },
        model.certification,
        model.genres.take(3).joinToString(", "),
        model.company,
    ).filter { it.isNotBlank() }.joinToString(" · ")

    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
        if (model.isUpcoming && card.backdropUrl.isBlank() && card.posterUrl.isNotBlank()) {
            // No wide picture yet, and the poster is often only the name: shown whole, not behind the words
            SizedImage(
                url = card.posterUrl,
                widthPx = 480,
                heightPx = 720,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = SlateSize.edgeEnd, bottom = SlateSpace.s16)
                    .size(240.dp, 360.dp)
                    .clip(SlateShapes.md),
            )
        }
        Column(
            modifier = Modifier
                .padding(start = DetailEdge, bottom = SlateSpace.s16)
                .widthIn(max = 560.dp),
        ) {
            Text(
                text = card.title,
                style = SlateTheme.typography.displayHero,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(SlateSpace.s8))
            MetaLine(text = meta, rating = card.rating, ratingNote = model.ratingNote)
            if (model.isUpcoming) {
                Spacer(Modifier.height(SlateSpace.s8))
                Text(
                    text = remember(model.releaseDate) { comingLine(model.releaseDate) },
                    style = SlateTheme.typography.rowHeading,
                    color = colors.inkPrimary,
                )
            } else if (model.nextEpisodeLabel.isNotBlank()) {
                Spacer(Modifier.height(SlateSpace.s8))
                Text(
                    text = "Next episode: ${model.nextEpisodeLabel}",
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val synopsis = cleanSynopsis(model.overview.ifBlank { card.synopsis })
            if (synopsis.isNotBlank()) {
                Spacer(Modifier.height(SlateSpace.s8))
                Text(
                    text = synopsis,
                    style = SlateTheme.typography.bodySynopsis,
                    color = colors.inkSecondary,
                    // The series header is short; the next episode takes one of its lines
                    maxLines = if (model.nextEpisodeLabel.isNotBlank() && model.seasons.isNotEmpty()) 2 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // The cast shelf below says it better when the catalogue knows the people
            if (model.people.isEmpty() && model.cast.isNotEmpty()) {
                Spacer(Modifier.height(SlateSpace.s8))
                Text(
                    text = model.cast.take(6).joinToString(" · "),
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (model.isUpcoming) {
                Spacer(Modifier.height(SlateSpace.s8))
                Text(
                    text = if (model.isReminded) {
                        "You'll see it on Home and Library when it arrives."
                    } else {
                        "Set a reminder to see it on Home and Library when it arrives."
                    },
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkMuted,
                )
            }
            Spacer(Modifier.height(SlateSpace.s16))
            val trailerButton: @Composable () -> Unit = {
                if (model.trailerId.isNotBlank()) {
                    SlateActionButton(onClick = onShowTrailer, modifier = Modifier.focusRequester(trailerRequester)) { ink ->
                        ActionLabel("Trailer", ink, Icons.Outlined.Movie)
                    }
                }
            }
            // Wider than the words above it
            val saveButton: @Composable () -> Unit = {
                SlateActionButton(onClick = onToggleSave) { ink ->
                    ActionLabel(
                        if (model.isSaved) "Saved" else "Save",
                        ink,
                        if (model.isSaved) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                    )
                }
            }
            val remindButton: @Composable (Modifier) -> Unit = { remindModifier ->
                SlateActionButton(
                    onClick = onToggleReminder,
                    modifier = remindModifier.semantics { selected = model.isReminded },
                ) { ink ->
                    ActionLabel(
                        if (model.isReminded) "Reminder set" else "Remind me",
                        ink,
                        if (model.isReminded) Icons.Outlined.NotificationsActive else Icons.Outlined.Notifications,
                    )
                }
            }
            SlateActionRow(modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true)) {
                if (model.isUpcoming) {
                    // Takes the first focus, where Play would
                    remindButton(Modifier.focusRequester(playRequester))
                    saveButton()
                    trailerButton()
                    return@SlateActionRow
                }
                SlateActionButton(
                    onClick = onPlay,
                    modifier = Modifier
                        .focusRequester(playRequester)
                        .drawBehind {
                            if (fraction <= 0f) return@drawBehind
                            val inset = SlateSpace.s14.toPx()
                            val width = size.width - inset * 2
                            val y = size.height + 3.dp.toPx()
                            val height = 2.dp.toPx()
                            drawRect(colors.inkPrimary.copy(alpha = 0.26f), Offset(inset, y), Size(width, height))
                            drawRect(colors.inkPrimary, Offset(inset, y), Size(width * fraction, height))
                        },
                ) { ink -> ActionLabel(playLabel, ink, Icons.Rounded.PlayArrow) }
                if (resuming && onStartOver != null) {
                    IconActionButton(Icons.Outlined.Replay, "Start over", onStartOver)
                }
                trailerButton()
                saveButton()
                if (model.canRemind || model.isReminded) remindButton(Modifier)
                RatingActions(model, onSetWatched, onVote)
                if (model.inContinueWatching) {
                    IconActionButton(Icons.Outlined.RemoveCircleOutline, "Remove from Continue Watching", onRemoveFromContinue)
                }
                if (model.sources.size > 1) {
                    IconActionButton(
                        Icons.Outlined.Layers,
                        "More sources",
                        onShowSources,
                        modifier = Modifier.focusRequester(sourcesRequester),
                    )
                }
            }
        }
    }
}

/** Season tabs over a row of episode stills; moving down lands on the episode to watch next. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun EpisodeBrowser(
    model: TitleDetailModel,
    selectedSeason: Int,
    onSelectSeason: (Int) -> Unit,
    seasonRequester: FocusRequester,
    episodeRequester: FocusRequester,
    onPlay: (EpisodeModel) -> Unit,
    onMenu: (EpisodeModel) -> Unit,
) {
    val seasons = remember(model.seasons) { model.seasons.keys.sorted() }
    val episodes = model.seasons[selectedSeason].orEmpty()
    val next = remember(episodes, model.resumeEpisodeId) {
        episodes.indexOfFirst { it.episodeId == model.resumeEpisodeId }.takeIf { it >= 0 }
            ?: episodes.indexOfFirst { !it.completed }.coerceAtLeast(0)
    }
    val rowState = remember(selectedSeason) { LazyListState((next).coerceAtLeast(0)) }
    val seasonState = remember { LazyListState((seasons.indexOf(selectedSeason) - 2).coerceAtLeast(0)) }

    Column(modifier = Modifier.fillMaxWidth()) {
        RowScroll { LazyRow(
            state = seasonState,
            modifier = Modifier
                .focusProperties { enter = { seasonRequester } }
                .holdsSideways(),
            contentPadding = PaddingValues(start = DetailEdge - SlateSpace.s12, end = SlateSize.edgeEnd),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4),
        ) {
            items(seasons, key = { it }) { season ->
                SlateTab(
                    label = if (season == 0) "Specials" else "Season $season",
                    selected = season == selectedSeason,
                    onClick = { onSelectSeason(season) },
                    modifier = if (season == selectedSeason) Modifier.focusRequester(seasonRequester) else Modifier,
                )
            }
        } }
        RowScroll { LazyRow(
            state = rowState,
            modifier = Modifier
                // Only for arriving by D-pad: a closing menu returns to the card it came from
                .focusProperties {
                    enter = {
                        if (it == FocusDirection.Down || it == FocusDirection.Up) episodeRequester else FocusRequester.Default
                    }
                }
                .holdsSideways(),
            contentPadding = PaddingValues(
                start = DetailEdge,
                end = SlateSize.edgeEnd,
                top = SlateSpace.s12,
                bottom = SlateSpace.s8,
            ),
            horizontalArrangement = Arrangement.spacedBy(SlateSize.posterGap),
        ) {
            items(episodes, key = { it.episodeId }) { episode ->
                EpisodeCard(
                    episode = episode,
                    onClick = { onPlay(episode) },
                    onLongClick = { onMenu(episode) },
                    modifier = if (episodes.getOrNull(next) === episode) {
                        Modifier.focusRequester(episodeRequester)
                    } else {
                        Modifier
                    },
                )
            }
        } }
    }
}

@Composable
private fun EpisodeCard(
    episode: EpisodeModel,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    Column(modifier = Modifier.width(SlateSize.liveCardWidth)) {
        SlateFocusableCard(
            onClick = onClick,
            onLongClick = onLongClick,
            containerColor = colors.cardElevated,
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .progressLine(
                        if (episode.completed) 0f else episode.progressFraction,
                        colors.inkPrimary,
                        colors.inkPrimary.copy(alpha = 0.26f),
                        inset = 8.dp,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Episode ${episode.episodeNumber}",
                    style = SlateTheme.typography.cardTitle,
                    color = colors.inkSecondary,
                    textAlign = TextAlign.Center,
                )
                if (episode.stillUrl.isNotBlank()) {
                    SizedImage(
                        url = episode.stillUrl,
                        widthPx = 416,
                        heightPx = 234,
                        contentDescription = episode.title,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        Text(
            text = "${episode.episodeNumber}. ${episode.title}",
            style = SlateTheme.typography.cardTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = SlateSpace.s10),
        )
        Text(
            text = listOf(episode.durationLabel, if (episode.completed) "Watched" else "")
                .filter { it.isNotBlank() }
                .joinToString(" · "),
            style = SlateTheme.typography.metaTabular,
            color = colors.inkMuted,
            maxLines = 1,
        )
    }
}

@Composable
private fun SourcesPanel(
    sources: List<SourceOption>,
    selectedIndex: Int,
    onChoose: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val choices = remember(sources) {
        sources.mapIndexed { index, source ->
            SlateChoice(
                key = index.toString(),
                label = source.rawTitle.ifBlank { source.label.ifBlank { "Source ${index + 1}" } },
                detail = listOf(
                    source.qualityLabel,
                    source.languageTag.uppercase(Locale.US),
                    if (source.isCam) "Camera recording" else "",
                    if (source.isPrimary) "Recommended" else "",
                ).filter { it.isNotBlank() }.joinToString(" · "),
            )
        }
    }
    SlateBottomPanel(onDismiss = onDismiss) {
        SlateChoiceList(
            title = "Sources",
            choices = choices,
            selectedKey = selectedIndex.toString(),
            onChoose = { onChoose(it.toInt()) },
            modifier = Modifier
                .widthIn(max = 640.dp)
                .heightIn(max = 260.dp),
        )
    }
}
