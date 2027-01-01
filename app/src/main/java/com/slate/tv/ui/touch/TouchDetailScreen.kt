package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.DownloadState
import com.slate.tv.data.download.downloadState
import com.slate.tv.data.download.downloadStatus
import com.slate.tv.data.download.fraction
import com.slate.tv.data.download.nextUnwatched
import com.slate.tv.domain.DvrFormatting
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PersonKey
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.ui.components.LocalDownloads
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.LocalRetryNetwork
import com.slate.tv.ui.components.MenuAction
import com.slate.tv.ui.components.PremiumLockIcon
import com.slate.tv.ui.components.SizedImage
import com.slate.tv.ui.components.cleanSynopsis
import com.slate.tv.ui.screens.CastFace
import com.slate.tv.ui.screens.PersonPhoto
import com.slate.tv.ui.screens.TrailerPlayer
import com.slate.tv.ui.screens.castFaces
import com.slate.tv.ui.screens.comingLine
import com.slate.tv.ui.screens.episodeActions
import com.slate.tv.ui.screens.isResuming
import com.slate.tv.ui.screens.keepingSeasons
import com.slate.tv.ui.screens.minutesLeft
import com.slate.tv.ui.screens.playLabel
import com.slate.tv.ui.screens.sourceDetail
import com.slate.tv.ui.screens.sourceName
import com.slate.tv.ui.screens.startSeason
import com.slate.tv.ui.screens.titleFacts
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

/** Items of the one-column page above the first episode: picture, actions, words, season tabs. */
private const val ABOVE_EPISODES = 4

/** What the page's buttons do. */
internal class TitleActionsTouch(
    val play: () -> Unit,
    val startOver: () -> Unit,
    val toggleSave: () -> Unit,
    val toggleReminder: () -> Unit,
    val setWatched: (Boolean) -> Unit,
    val vote: (Int) -> Unit,
    val removeFromContinue: () -> Unit,
    val showTrailer: () -> Unit,
    val showSources: () -> Unit,
    val showMore: () -> Unit,
    val showDownloadMenu: () -> Unit,
    val showSeasonMenu: () -> Unit,
)

/** A title's page, shown inside the shell. */
@Composable
fun TouchDetailScreen(env: TouchEnv, itemKey: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val repository = env.repository
    val uiState by viewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    var loading by remember(itemKey) { mutableStateOf(true) }
    var detail by remember(itemKey) { mutableStateOf<TitleDetailModel?>(null) }
    // -1 until chosen, or taken from what the title loads with
    var sourceIndex by rememberSaveable(itemKey) { mutableIntStateOf(-1) }
    var season by rememberSaveable(itemKey) { mutableIntStateOf(-1) }
    var resumeSeen by rememberSaveable(itemKey) { mutableStateOf<String?>(null) }

    LaunchedEffect(itemKey, uiState.refreshNonce) {
        loading = detail == null
        val loaded = repository.getTitleDetail(itemKey)
        detail = loaded
        if (loaded != null) {
            if (sourceIndex < 0) sourceIndex = loaded.sources.indexOfFirst { it.isPrimary }.coerceAtLeast(0)
            // A later reload keeps the chosen season unless the next episode moved
            if (loaded.seasons.isNotEmpty() && (season < 0 || resumeSeen != loaded.resumeEpisodeId)) {
                season = startSeason(loaded)
                resumeSeen = loaded.resumeEpisodeId
            }
        }
        loading = false
    }

    // The rest of "More like this" arrives after the page
    var similar by remember(itemKey) { mutableStateOf<List<MediaCardModel>>(emptyList()) }
    LaunchedEffect(itemKey, uiState.refreshNonce, detail?.relatedPlayable) {
        similar = repository.moreLikeThis(itemKey, detail?.relatedPlayable ?: return@LaunchedEffect)
    }

    // Something was marked: show it in place, without moving the season or the chosen source
    fun change(write: suspend () -> Unit) {
        scope.launch {
            write()
            repository.getTitleDetail(itemKey)?.let { fresh ->
                detail = fresh.keepingSeasons(detail)
                viewModel.onSavedChanged()
            }
        }
    }

    val model = detail
    if (loading || model == null) {
        val online = LocalIsOnline.current
        val retry = LocalRetryNetwork.current
        Column(modifier.fillMaxSize()) {
            TouchPageHeader(title = "", onBack = onBack)
            when {
                loading -> TouchLoading(Modifier.weight(1f).fillMaxWidth())
                !online -> TouchEmptyState(
                    title = "You're offline",
                    body = "This title isn't cached offline. Saved downloads stay ready in Library.",
                    modifier = Modifier.weight(1f),
                    actionLabel = "Try again",
                    onAction = { retry?.invoke() },
                    secondaryLabel = if (env.openDownloads != null) "Open downloads" else null,
                    onSecondary = env.openDownloads,
                )
                else -> TouchEmptyState(
                    title = "Not available",
                    body = "This title is no longer in your playlist.",
                    modifier = Modifier.weight(1f),
                    actionLabel = "Back",
                    onAction = onBack,
                )
            }
        }
        return
    }

    val card = model.card
    val source = sourceIndex.coerceAtLeast(0)
    val resumeEpisode = model.seasons.values.flatten().firstOrNull { it.episodeId == model.resumeEpisodeId }

    var showTrailer by rememberSaveable(itemKey) { mutableStateOf(false) }
    var showSources by rememberSaveable(itemKey) { mutableStateOf(false) }
    var showMore by remember(itemKey) { mutableStateOf(false) }
    var downloadMenu by remember(itemKey) { mutableStateOf(false) }
    var seasonMenu by remember(itemKey) { mutableStateOf(false) }
    var menuEpisode by remember(itemKey) { mutableStateOf<EpisodeModel?>(null) }

    val actions = TitleActionsTouch(
        play = { viewModel.playVod(card.itemKey, source, resumeEpisode) },
        startOver = { viewModel.playVodFromBeginning(card.itemKey, source) },
        toggleSave = {
            scope.launch {
                val saved = repository.toggleSaved(card.itemKey, card.mediaType)
                detail = detail?.copy(isSaved = saved)
                viewModel.onSavedChanged()
            }
        },
        toggleReminder = {
            scope.launch {
                val on = repository.toggleReminder(card.itemKey)
                detail = detail?.copy(isReminded = on)
                viewModel.onSavedChanged()
            }
        },
        setWatched = { watched -> change { repository.setWatched(card.itemKey, null, watched) } },
        vote = { vote -> change { repository.setVote(card.itemKey, card.mediaType, vote) } },
        removeFromContinue = { change { repository.removeFromContinueWatching(card.itemKey) } },
        showTrailer = { showTrailer = true },
        showSources = { showSources = true },
        showMore = { showMore = true },
        showDownloadMenu = { downloadMenu = true },
        showSeasonMenu = { seasonMenu = true },
    )

    TouchDetailPage(
        model = model,
        season = season,
        onSeason = { season = it },
        sourceIndex = source,
        actions = actions,
        onBack = onBack,
        onOpen = viewModel::openDetail,
        onPlayEpisode = { viewModel.playVod(card.itemKey, source, it) },
        onEpisodeMenu = { menuEpisode = it },
        modifier = modifier,
        similar = similar,
    )

    val downloads = LocalDownloads.current
    if (showTrailer) TrailerPlayer(videoId = model.trailerId, onClose = { showTrailer = false }, touch = true)

    if (showSources) {
        TouchMenuSheet(
            title = "Sources",
            actions = model.sources.mapIndexed { index, option ->
                val line = listOf(sourceName(option, index), sourceDetail(option)).filter { it.isNotBlank() }.joinToString(" · ")
                MenuAction(line, checked = index == source) {
                    sourceIndex = index
                    showSources = false
                    viewModel.playVod(card.itemKey, index, resumeEpisode)
                }
            },
            onDismiss = { showSources = false },
        )
    }

    if (showMore) {
        fun then(action: () -> Unit) = {
            showMore = false
            action()
        }
        val tablet = LocalFormFactor.current == FormFactor.TABLET
        TouchMenuSheet(
            title = card.title,
            actions = listOfNotNull(
                MenuAction("Start over", onChoose = then(actions.startOver))
                    .takeIf { !tablet && !model.isUpcoming && isResuming(model, resumeEpisode) },
                MenuAction("Sources", onChoose = then(actions.showSources)).takeIf { model.sources.size > 1 },
                MenuAction("Thumbs down", checked = model.vote < 0, onChoose = then { actions.vote(if (model.vote < 0) 0 else -1) }),
                MenuAction("Remove from Continue Watching", onChoose = then(actions.removeFromContinue))
                    .takeIf { model.inContinueWatching },
                MenuAction("Download next 3 unwatched", locked = downloads?.premium == false, onChoose = then {
                    downloads?.download(card.itemKey, nextUnwatched(model.seasons, model.resumeEpisodeId), source)
                }).takeIf { tablet && model.seasons.isNotEmpty() && downloads != null && (downloads.premium || downloads.canOffer) },
            ),
            onDismiss = { showMore = false },
        )
    }

    if (downloadMenu && downloads != null) {
        TouchMenuSheet(
            title = card.title,
            actions = downloads.choices(downloads.row(card.itemKey)).map { choice ->
                MenuAction(choice.label, locked = downloads.locked(choice)) {
                    downloadMenu = false
                    downloads.perform(choice, card.itemKey, sourceIndex = source)
                }
            },
            onDismiss = { downloadMenu = false },
        )
    }

    if (seasonMenu && downloads != null) {
        val episodes = model.seasons[season].orEmpty()
        TouchMenuSheet(
            title = card.title,
            actions = listOf(
                MenuAction(if (season == 0) "Download specials" else "Download season $season", locked = !downloads.premium) {
                    seasonMenu = false
                    downloads.download(card.itemKey, episodes.filter { downloads.row(card.itemKey, it.episodeId) == null }, source)
                },
                MenuAction("Download next 3 unwatched", locked = !downloads.premium) {
                    seasonMenu = false
                    downloads.download(card.itemKey, nextUnwatched(model.seasons, model.resumeEpisodeId), source)
                },
            ),
            onDismiss = { seasonMenu = false },
        )
    }

    menuEpisode?.let { episode ->
        TouchMenuSheet(
            title = "S${episode.seasonNumber} E${episode.episodeNumber} · ${episode.title}",
            actions = episodeActions(
                episode = episode,
                inOrder = model.seasons.entries.sortedBy { it.key }.flatMap { it.value },
                onPlay = {
                    menuEpisode = null
                    viewModel.playVod(card.itemKey, source, episode)
                },
                onSetWatched = { watched ->
                    menuEpisode = null
                    change { repository.setWatched(card.itemKey, episode, watched) }
                },
                downloadActions = downloads?.let { ui ->
                    ui.choices(ui.row(card.itemKey, episode.episodeId)).map { choice ->
                        MenuAction(choice.label, locked = ui.locked(choice)) {
                            menuEpisode = null
                            ui.perform(choice, card.itemKey, episode, source)
                        }
                    }
                }.orEmpty(),
            ),
            onDismiss = { menuEpisode = null },
        )
    }
}

/** The page itself: one column, or for a series in a wide window the title beside its episodes. */
@Composable
internal fun TouchDetailPage(
    model: TitleDetailModel,
    season: Int,
    onSeason: (Int) -> Unit,
    sourceIndex: Int,
    actions: TitleActionsTouch,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onPlayEpisode: (EpisodeModel) -> Unit,
    onEpisodeMenu: (EpisodeModel) -> Unit,
    modifier: Modifier = Modifier,
    /** Added to "More like this" after the title's own related titles. */
    similar: List<MediaCardModel> = emptyList(),
) {
    val colors = SlateTheme.colors
    val card = model.card
    val phone = LocalFormFactor.current == FormFactor.PHONE
    val downloads = LocalDownloads.current
    val isSeries = model.seasons.isNotEmpty()
    val seasons = remember(model.seasons) { model.seasons.keys.sorted() }
    val episodes = model.seasons[season].orEmpty()
    val faces = remember(model.people) { castFaces(model.people) }
    val offersDownloads = downloads != null && (downloads.premium || downloads.canOffer)

    // Held here so a turn of the device finds its place in either layout
    val page = rememberLazyListState()
    val episodeList = rememberLazyListState()

    val film = downloads?.takeIf { !isSeries && !model.isUpcoming && card.mediaType == MediaType.MOVIE }
    val filmRow = film?.row(card.itemKey)
    var fileSize by remember(card.itemKey, sourceIndex) { mutableStateOf<Long?>(null) }
    LaunchedEffect(card.itemKey, sourceIndex, film?.premium, filmRow == null) {
        if (filmRow == null) fileSize = film?.sizeOf(card.itemKey, sourceIndex)
    }

    fun LazyListScope.words(height: Dp) {
        item(key = "picture") { DetailPicture(model, height) }
        item(key = "actions") { DetailActions(model, actions, filmRow, fileSize, sourceIndex) }
        item(key = "words") { DetailWords(model) }
    }
    fun LazyListScope.below() {
        if (faces.isNotEmpty()) item(key = "cast") { CastRow(faces) { onOpen(PersonKey.of(it)) } }
        if (model.relatedPlayable.isNotEmpty() || similar.isNotEmpty()) {
            item(key = "related") {
                val row = remember(model.relatedPlayable, similar) {
                    ShelfRowModel(
                        id = "related",
                        title = "More like this",
                        mediaType = card.mediaType,
                        accentHex = 0L,
                        sortCue = "",
                        cardStyle = ShelfCardStyle.POSTER_2_3,
                        vodItems = model.relatedPlayable + similar,
                    )
                }
                TouchFeedShelf(row = row, onOpen = onOpen, onPlayVod = onOpen, onPlayLive = {})
            }
        }
    }
    fun LazyListScope.episodeRows() {
        items(episodes, key = { it.episodeId }) { episode ->
            TouchEpisodeRow(
                episode = episode,
                download = downloads?.row(card.itemKey, episode.episodeId),
                downloads = downloads,
                itemKey = card.itemKey,
                sourceIndex = sourceIndex,
                onPlay = { onPlayEpisode(episode) },
                onMenu = { onEpisodeMenu(episode) },
            )
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().background(colors.canvas)) {
        val twoPane = isSeries && maxWidth >= 720.dp && maxWidth > maxHeight
        val paneWidth = minOf(580.dp, maxWidth * 0.48f)
        val height = if (twoPane) maxOf(260.dp, maxHeight * 0.66f) else touchHeroHeight(compact = phone)

        var wasTwoPane by rememberSaveable { mutableStateOf(twoPane) }
        LaunchedEffect(twoPane) {
            if (wasTwoPane == twoPane) return@LaunchedEffect
            wasTwoPane = twoPane
            if (twoPane) {
                episodeList.scrollToItem((page.firstVisibleItemIndex - ABOVE_EPISODES).coerceAtLeast(0))
            } else if (episodeList.firstVisibleItemIndex > 0) {
                page.scrollToItem(episodeList.firstVisibleItemIndex + ABOVE_EPISODES)
            }
        }

        if (twoPane) {
            Row(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = page,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = PaddingValues(bottom = SlateSpace.s24),
                ) {
                    words(height)
                    below()
                }
                Column(Modifier.width(paneWidth).fillMaxHeight().statusBarsPadding().padding(top = SlateSpace.s16)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TouchSeasonTabs(seasons, season, onSeason, Modifier.weight(1f))
                        if (offersDownloads) {
                            TouchSecondaryButton(
                                "Download season",
                                {
                                    downloads?.download(
                                        card.itemKey,
                                        episodes.filter { downloads.row(card.itemKey, it.episodeId) == null },
                                        sourceIndex,
                                    )
                                },
                                icon = Icons.Rounded.ArrowDownward,
                            )
                        }
                    }
                    LazyColumn(state = episodeList, modifier = Modifier.weight(1f)) { episodeRows() }
                }
            }
        } else {
            LazyColumn(
                state = page,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = SlateSpace.s24),
            ) {
                words(height)
                if (isSeries) {
                    item(key = "seasons") { TouchSeasonTabs(seasons, season, onSeason) }
                    episodeRows()
                }
                below()
            }
        }

        val scrolled by remember { derivedStateOf { page.firstVisibleItemIndex > 0 } }
        TouchPageHeader(
            title = if (scrolled && !twoPane) card.title else "",
            onBack = onBack,
            modifier = Modifier
                .width(if (twoPane) maxWidth - paneWidth else maxWidth)
                .background(if (scrolled) colors.canvas else Color.Transparent),
        ) {
            if (phone) TouchIconButton(Icons.Outlined.MoreVert, "More options", actions.showMore)
        }
    }
}

/** The wide picture with the name and facts at its foot. */
@Composable
private fun DetailPicture(model: TitleDetailModel, height: Dp) {
    val colors = SlateTheme.colors
    val card = model.card
    val tablet = LocalFormFactor.current == FormFactor.TABLET
    // A coming title's poster is often only its name: shown whole, not cropped behind the words
    val whole = model.isUpcoming && card.backdropUrl.isBlank()
    val url = card.backdropUrl.ifBlank { card.posterUrl }
    Box(Modifier.fillMaxWidth().heightIn(min = height), contentAlignment = Alignment.BottomStart) {
        Box(Modifier.matchParentSize()) {
            if (url.isNotBlank()) {
                SizedImage(
                    url = url,
                    widthPx = 1280,
                    heightPx = 720,
                    contentScale = if (whole) ContentScale.Fit else ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to colors.canvas.copy(alpha = 0.5f),
                            0.3f to Color.Transparent,
                            0.5f to Color.Transparent,
                            1f to colors.canvas,
                        ),
                    ),
                )
            }
        }
        Column(
            Modifier
                .widthIn(max = 640.dp)
                .padding(start = touchEdge(), end = touchEdge(), top = 112.dp, bottom = SlateSpace.s8),
        ) {
            Text(
                card.title,
                style = if (tablet) TouchType.heroLarge else TouchType.hero,
                color = colors.inkPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            TouchRatedText(
                titleFacts(model),
                card.rating,
                Modifier.padding(top = SlateSpace.s4),
                style = TouchType.body,
                note = model.ratingNote,
                maxLines = 3,
            )
            if (model.isUpcoming) {
                Text(
                    remember(model.releaseDate) { comingLine(model.releaseDate) },
                    style = TouchType.section,
                    color = colors.inkPrimary,
                    modifier = Modifier.padding(top = SlateSpace.s8),
                )
            }
        }
    }
}

/** The one white button, then the rest. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailActions(
    model: TitleDetailModel,
    actions: TitleActionsTouch,
    filmRow: DownloadEntity?,
    fileSize: Long?,
    sourceIndex: Int,
) {
    val colors = SlateTheme.colors
    val card = model.card
    val phone = LocalFormFactor.current == FormFactor.PHONE
    val downloads = LocalDownloads.current
    val isSeries = model.seasons.isNotEmpty()
    val resumeEpisode = model.seasons.values.flatten().firstOrNull { it.episodeId == model.resumeEpisodeId }
    val resuming = isResuming(model, resumeEpisode)
    val film = downloads?.takeIf { !isSeries && !model.isUpcoming && card.mediaType == MediaType.MOVIE }
    val remindLabel = if (model.isReminded) "Reminder set" else "Remind me"
    val remindIcon = if (model.isReminded) Icons.Outlined.NotificationsActive else Icons.Outlined.Notifications

    Column(Modifier.fillMaxWidth().padding(horizontal = touchEdge(), vertical = SlateSpace.s8)) {
        val wide = if (phone) Modifier.fillMaxWidth() else Modifier.widthIn(min = 240.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            if (model.isUpcoming) {
                TouchPrimaryButton(remindLabel, actions.toggleReminder, wide.semantics { selected = model.isReminded }, remindIcon)
            } else {
                TouchPrimaryButton(playLabel(model, resumeEpisode), actions.play, wide, Icons.Rounded.PlayArrow)
                if (!phone && resuming) TouchSecondaryButton("Start over", actions.startOver, icon = Icons.Outlined.Replay)
            }
        }
        val fraction = minutesLeft(model, resumeEpisode).second
        if (!model.isUpcoming && fraction > 0f) {
            TouchProgressStrip(fraction, (if (phone) Modifier else Modifier.width(240.dp)).padding(top = SlateSpace.s6))
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = SlateSpace.s10),
            horizontalArrangement = if (phone) Arrangement.SpaceBetween else Arrangement.spacedBy(SlateSpace.s12),
        ) {
            val each = if (phone) Modifier.weight(1f) else Modifier
            TouchIconAction(
                if (model.isSaved) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                if (model.isSaved) "Saved" else "Save",
                actions.toggleSave,
                each,
                on = model.isSaved,
            )
            if (model.trailerId.isNotBlank()) TouchIconAction(Icons.Outlined.Movie, "Trailer", actions.showTrailer, each)
            if (!model.isUpcoming) {
                TouchIconAction(
                    if (model.isWatched) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                    "Watched",
                    { actions.setWatched(!model.isWatched) },
                    each,
                    on = model.isWatched,
                )
            }
            val liked = model.vote > 0
            TouchIconAction(
                if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                "Like",
                { actions.vote(if (liked) 0 else 1) },
                each,
                on = liked,
            )
            if (film != null && film.choices(filmRow).isNotEmpty()) {
                val icon = when (filmRow?.downloadState) {
                    null -> if (film.premium) Icons.Rounded.ArrowDownward else PremiumLockIcon
                    DownloadState.DOWNLOADED -> Icons.Outlined.CheckCircle
                    DownloadState.FAILED -> Icons.Rounded.PriorityHigh
                    DownloadState.PAUSED -> Icons.Rounded.Pause
                    else -> Icons.Rounded.ArrowDownward
                }
                TouchIconAction(
                    icon,
                    downloadActionLabel(filmRow),
                    {
                        when (filmRow?.downloadState) {
                            null -> film.perform(DownloadChoice.DOWNLOAD, card.itemKey, sourceIndex = sourceIndex)
                            DownloadState.FAILED -> film.perform(DownloadChoice.RETRY, card.itemKey)
                            else -> actions.showDownloadMenu()
                        }
                    },
                    if (film.premium || filmRow != null) each else each.semantics { contentDescription = "Download, needs Premium" },
                )
            }
            if (phone && isSeries && downloads != null && (downloads.premium || downloads.canOffer)) {
                TouchIconAction(
                    if (downloads.premium) Icons.Rounded.ArrowDownward else PremiumLockIcon,
                    "Download",
                    actions.showSeasonMenu,
                    each,
                )
            }
            if (!phone) TouchIconAction(Icons.Outlined.MoreVert, "More", actions.showMore)
        }

        if (film != null) {
            if (filmRow != null && filmRow.downloadState != DownloadState.DOWNLOADED) {
                Text(
                    downloadStatus(filmRow),
                    style = TouchType.meta,
                    color = if (filmRow.downloadState == DownloadState.FAILED) colors.stateLive else colors.inkSecondary,
                )
                if (filmRow.downloadState == DownloadState.DOWNLOADING) {
                    TouchProgressStrip(filmRow.fraction ?: 0f, Modifier.padding(top = SlateSpace.s6))
                }
            } else if (filmRow == null && fileSize != null && film.choices(null).isNotEmpty()) {
                Text("${DvrFormatting.formatBytes(fileSize)} to download", style = TouchType.meta, color = colors.inkMuted)
            }
        }
        // A new season on the way, for a title that is otherwise here
        if (!model.isUpcoming && (model.canRemind || model.isReminded)) {
            TouchSecondaryButton(remindLabel, actions.toggleReminder, Modifier.semantics { selected = model.isReminded }, remindIcon)
        }
    }
}

@Composable
private fun DetailWords(model: TitleDetailModel) {
    val colors = SlateTheme.colors
    Column(
        Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = touchEdge(), vertical = SlateSpace.s4),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        if (!model.isUpcoming && model.nextEpisodeLabel.isNotBlank()) {
            Text(model.nextEpisodeLabel, style = TouchType.rowTitle, color = colors.inkPrimary)
        }
        val synopsis = cleanSynopsis(model.overview.ifBlank { model.card.synopsis })
        if (synopsis.isNotBlank()) Text(synopsis, style = TouchType.body, color = colors.inkSecondary)
        // The cast shelf below says it better when the catalogue knows the people
        if (model.people.isEmpty() && model.cast.isNotEmpty()) {
            Text(model.cast.take(6).joinToString(" · "), style = TouchType.meta, color = colors.inkMuted)
        }
        if (model.isUpcoming) {
            Text(
                if (model.isReminded) {
                    "You'll see it on Home and Library when it arrives."
                } else {
                    "Set a reminder to see it on Home and Library when it arrives."
                },
                style = TouchType.meta,
                color = colors.inkMuted,
            )
        }
    }
}

@Composable
private fun CastRow(faces: List<CastFace>, onOpen: (Int) -> Unit) {
    val colors = SlateTheme.colors
    TouchShelf("Cast") {
        items(faces, key = { it.personId }) { face ->
            Column(
                Modifier
                    .width(104.dp)
                    .touchClickable { onOpen(face.personId) }
                    .semantics(mergeDescendants = true) { contentDescription = "${face.name}, ${face.line}" },
            ) {
                PersonPhoto(
                    face.name,
                    face.photoUrl,
                    Modifier.size(104.dp, 156.dp).clip(SlateShapes.md).background(colors.cardElevated),
                )
                Text(
                    face.name,
                    style = TouchType.meta,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = SlateSpace.s6),
                )
                Text(face.line, style = TouchType.caption, color = colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
