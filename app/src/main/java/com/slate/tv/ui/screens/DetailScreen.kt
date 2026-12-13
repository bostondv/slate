package com.slate.tv.ui.screens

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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SourceOption
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.ui.components.PosterCard2x3
import com.slate.tv.ui.components.ShelfHeader
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateFilterChip
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Full-bleed Detail view: backdrop header, synopsis, cast pills, Save toggle,
 * Collapsed Source/Quality Picker, Season & Episode Picker (Series), and Playable-Only "More Like This".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    itemKey: String,
    repository: SlateRepositoryContract,
    refreshNonce: Int,
    onBack: () -> Unit,
    onPlayItem: (itemKey: String, sourceIndex: Int, episode: EpisodeModel?) -> Unit,
    onOpenRelated: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    val playFocusRequester = remember { FocusRequester() }

    var isLoading by remember(itemKey) { mutableStateOf(true) }
    var detail by remember(itemKey) { mutableStateOf<TitleDetailModel?>(null) }
    var selectedSourceIndex by remember(itemKey) { mutableIntStateOf(0) }
    var sourcesExpanded by remember(itemKey) { mutableStateOf(false) }
    var selectedSeason by remember(itemKey) { mutableIntStateOf(1) }

    LaunchedEffect(itemKey, refreshNonce) {
        isLoading = detail == null
        val loaded = repository.getTitleDetail(itemKey)
        detail = loaded
        if (loaded != null) {
            val primaryIdx = loaded.sources.indexOfFirst { it.isPrimary }.takeIf { it >= 0 } ?: 0
            selectedSourceIndex = primaryIdx
            if (loaded.seasons.isNotEmpty()) {
                val resumeSeason = loaded.seasons.entries
                    .firstOrNull { (_, eps) -> eps.any { it.episodeId == loaded.resumeEpisodeId } }
                    ?.key
                selectedSeason = resumeSeason ?: loaded.seasons.keys.minOrNull() ?: 1
            }
        }
        isLoading = false
    }

    val listState = rememberLazyListState()
    LaunchedEffect(detail?.card?.itemKey) {
        if (detail != null) {
            runCatching { playFocusRequester.requestFocus() }
            listState.scrollToItem(0) // focusing Play must not scroll the title off the top
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        when {
            isLoading -> {
                SlateLoadingState(message = "Loading details…")
            }

            detail == null -> {
                SlateEmptyState(
                    title = "Title Unavailable",
                    subtitle = "This item is no longer available in your active playlist.",
                    actionLabel = "Back",
                    onAction = onBack,
                )
            }

            else -> {
                val model = detail!!
                val card = model.card
                val activeSource = model.sources.getOrNull(selectedSourceIndex) ?: model.sources.firstOrNull()
                val resumeEpisode = model.seasons.values.flatten()
                    .firstOrNull { it.episodeId == model.resumeEpisodeId }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 52.dp),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s24),
                ) {
                    // Top full-bleed backdrop + poster + synopsis + cast + primary actions
                    item(key = "detail_header") {
                        DetailHeroHeader(
                            model = model,
                            activeSource = activeSource,
                            sourcesExpanded = sourcesExpanded,
                            playFocusRequester = playFocusRequester,
                            onBack = onBack,
                            onPlay = {
                                onPlayItem(card.itemKey, selectedSourceIndex, resumeEpisode)
                            },
                            onToggleSave = {
                                scope.launch {
                                    val saved = repository.toggleSaved(card.itemKey, card.mediaType)
                                    detail = model.copy(isSaved = saved)
                                }
                            },
                            onToggleSourcesExpanded = {
                                sourcesExpanded = !sourcesExpanded
                            },
                        )
                    }

                    // Collapsed/Expandable Source & Quality Picker
                    if (sourcesExpanded && model.sources.isNotEmpty()) {
                        item(key = "source_picker") {
                            SourcePickerSection(
                                sources = model.sources,
                                selectedIndex = selectedSourceIndex,
                                onSelectSource = { index ->
                                    selectedSourceIndex = index
                                    onPlayItem(card.itemKey, index, resumeEpisode)
                                },
                            )
                        }
                    }

                    // Cast & Genres row
                    if (model.cast.isNotEmpty() || model.genres.isNotEmpty()) {
                        item(key = "cast_genres") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = SlateSpace.s36),
                                verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                            ) {
                                if (model.genres.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                                    ) {
                                        model.genres.forEach { genre ->
                                            MetadataPill(label = genre, accent = false)
                                        }
                                    }
                                }
                                if (model.cast.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                                    ) {
                                        model.cast.take(10).forEach { person ->
                                            MetadataPill(label = person, accent = true)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Season & Episode Picker (for Series)
                    if (model.seasons.isNotEmpty()) {
                        val seasonNumbers = model.seasons.keys.sorted()
                        val episodes = model.seasons[selectedSeason].orEmpty()

                        item(key = "season_tabs") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusGroup(),
                                verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                            ) {
                                ShelfHeader(
                                    title = "Episodes",
                                    mediaType = MediaType.SERIES,
                                    accentHex = card.providerAccentHex,
                                    sortCue = "${seasonNumbers.size} Seasons",
                                )

                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = SlateSpace.s36),
                                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                                ) {
                                    items(seasonNumbers, key = { it }) { seasonNum ->
                                        SlateFilterChip(
                                            label = "Season $seasonNum",
                                            selected = selectedSeason == seasonNum,
                                            onClick = { selectedSeason = seasonNum },
                                        )
                                    }
                                }
                            }
                        }

                        items(episodes, key = { it.episodeId }) { episode ->
                            EpisodeRowCard(
                                episode = episode,
                                onClick = {
                                    onPlayItem(card.itemKey, selectedSourceIndex, episode)
                                },
                                modifier = Modifier.padding(horizontal = SlateSpace.s36),
                            )
                        }
                    }

                    // Playable-Only "More Like This" row
                    if (model.relatedPlayable.isNotEmpty()) {
                        item(key = "more_like_this") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusGroup(),
                                verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                            ) {
                                ShelfHeader(
                                    title = "More Like This",
                                    mediaType = card.mediaType,
                                    accentHex = card.providerAccentHex,
                                    sortCue = "Playable in library",
                                )

                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s6),
                                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
                                ) {
                                    items(model.relatedPlayable, key = { it.itemKey }) { related ->
                                        PosterCard2x3(
                                            card = related,
                                            onClick = { onOpenRelated(related.itemKey) },
                                            onFocusChanged = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailHeroHeader(
    model: TitleDetailModel,
    activeSource: SourceOption?,
    sourcesExpanded: Boolean,
    playFocusRequester: FocusRequester,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onToggleSave: () -> Unit,
    onToggleSourcesExpanded: () -> Unit,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current
    val card = model.card
    val backdrop = card.backdropUrl.ifBlank { card.posterUrl }

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(370.dp)
                .background(colors.canvas),
        ) {
            if (backdrop.isNotBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(backdrop)
                        .crossfade(false)
                        .build(),
                    contentDescription = card.title,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.CenterEnd,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.00f to colors.canvas,
                            0.36f to colors.canvas.copy(alpha = 0.94f),
                            0.62f to colors.canvas.copy(alpha = 0.65f),
                            1.00f to colors.canvas.copy(alpha = 0.25f),
                        ),
                    ),
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            1.0f to colors.canvas,
                        ),
                    ),
            )

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = SlateSpace.s36, vertical = 26.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                if (card.posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(card.posterUrl)
                            .size(342, 513)
                            .crossfade(false)
                            .build(),
                        contentDescription = card.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(150.dp)
                            .aspectRatio(2f / 3f)
                            .clip(SlateShapes.md)
                            .border(1.dp, colors.hairlineCard, SlateShapes.md),
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = 680.dp),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
                    Text(
                        text = card.title,
                        style = SlateTheme.typography.displayHero,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                    ) {
                        if (card.providerName.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(Color(card.providerAccentHex), SlateShapes.hairline),
                            )
                            Text(
                                text = card.providerName,
                                style = SlateTheme.typography.metaTabular,
                                color = colors.inkPrimary,
                            )
                            Text("·", style = SlateTheme.typography.metaTabular, color = colors.inkMuted)
                        }

                        if (card.rating > 0f) {
                            Text(
                                text = String.format(Locale.US, "★ %.1f", card.rating),
                                style = SlateTheme.typography.metaTabular,
                                color = colors.stateRating,
                            )
                            Text("·", style = SlateTheme.typography.metaTabular, color = colors.inkMuted)
                        }

                        if (card.year > 0) {
                            Text(
                                text = card.year.toString(),
                                style = SlateTheme.typography.metaTabular,
                                color = colors.inkSecondary,
                            )
                        }

                        if (card.runtime > 0) {
                            Text("·", style = SlateTheme.typography.metaTabular, color = colors.inkMuted)
                            Text(
                                text = "${card.runtime}m",
                                style = SlateTheme.typography.metaTabular,
                                color = colors.inkSecondary,
                            )
                        }

                        if (model.certification.isNotBlank()) {
                            Text("·", style = SlateTheme.typography.metaTabular, color = colors.inkMuted)
                            Text(
                                text = model.certification,
                                style = SlateTheme.typography.metaTabular,
                                color = colors.inkSecondary,
                            )
                        }

                        val qLabel = activeSource?.qualityLabel?.ifBlank { card.qualityBadge } ?: card.qualityBadge
                        if (qLabel.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(SlateShapes.sm)
                                    .background(colors.cardElevated)
                                    .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                                    .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                            ) {
                                Text(
                                    text = qLabel,
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.inkPrimary,
                                )
                            }
                        }
                    }

                    val syn = model.overview.ifBlank { card.synopsis }
                    if (syn.isNotBlank()) {
                        Text(
                            text = syn,
                            style = SlateTheme.typography.bodySynopsis,
                            color = colors.inkSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                    ) {
                        SlateActionButton(
                            onClick = onPlay,
                            primary = true,
                            modifier = Modifier.focusRequester(playFocusRequester),
                        ) { ink ->
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = ink,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (model.resumePositionMs > 0L) "Resume" else "Play",
                                style = SlateTheme.typography.cardTitle,
                                color = ink,
                            )
                        }

                        SlateActionButton(
                            onClick = onToggleSave,
                            primary = false,
                            selected = model.isSaved,
                        ) { ink ->
                            Icon(
                                imageVector = if (model.isSaved) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = null,
                                tint = ink,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = if (model.isSaved) "Saved" else "Save",
                                style = SlateTheme.typography.cardTitle,
                                color = ink,
                            )
                        }

                        if (model.sources.isNotEmpty()) {
                            SlateActionButton(
                                onClick = onToggleSourcesExpanded,
                                primary = false,
                                selected = sourcesExpanded,
                            ) { ink ->
                                Text(
                                    text = "Sources (${model.sources.size})",
                                    style = SlateTheme.typography.cardTitle,
                                    color = ink,
                                )
                                Icon(
                                    imageVector = if (sourcesExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    contentDescription = null,
                                    tint = ink,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }

                        SlateActionButton(
                            onClick = onBack,
                            primary = false,
                        ) { ink ->
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = null,
                                tint = ink,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Back",
                                style = SlateTheme.typography.cardTitle,
                                color = ink,
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairlineSubtle),
        )
    }
}

@Composable
private fun SourcePickerSection(
    sources: List<SourceOption>,
    selectedIndex: Int,
    onSelectSource: (Int) -> Unit,
) {
    val colors = SlateTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SlateSpace.s36)
            .clip(SlateShapes.lg)
            .background(colors.rail)
            .border(1.dp, colors.hairlineRail, SlateShapes.lg)
            .padding(SlateSpace.s16)
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        Text(
            text = "AVAILABLE SOURCES · SELECT TO PLAY",
            style = SlateTheme.typography.techReadout,
            color = colors.inkMuted,
        )

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
        ) {
            itemsIndexed(sources, key = { _, s -> s.sourceId }) { index, source ->
                val isSelected = index == selectedIndex
                SlateFocusableCard(
                    onClick = { onSelectSource(index) },
                    containerColor = if (isSelected) colors.cardElevated else colors.card,
                    focusScale = 1.02f,
                    modifier = Modifier.width(260.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(SlateSpace.s12),
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = source.label.ifBlank { "Source ${index + 1}" },
                                style = SlateTheme.typography.cardTitle,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (source.isPrimary) {
                                Text(
                                    text = "AUTO",
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.rgbGreen,
                                )
                            } else if (source.isCam) {
                                Text(
                                    text = "CAM",
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.stateLive,
                                )
                            }
                        }
                        Text(
                            text = listOfNotNull(
                                source.qualityLabel.ifBlank { null },
                                source.languageTag.ifBlank { null },
                            ).joinToString(" · "),
                            style = SlateTheme.typography.metaTabular,
                            color = colors.inkSecondary,
                        )
                        if (source.rawTitle.isNotBlank()) {
                            Text(
                                text = source.rawTitle,
                                style = SlateTheme.typography.techReadout,
                                color = colors.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRowCard(
    episode: EpisodeModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current

    SlateFocusableCard(
        onClick = onClick,
        containerColor = colors.card,
        focusScale = 1.015f,
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 16:9 still thumbnail
            Box(
                modifier = Modifier
                    .width(156.dp)
                    .fillMaxHeight()
                    .background(colors.cardElevated),
                contentAlignment = Alignment.Center,
            ) {
                if (episode.stillUrl.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(episode.stillUrl)
                            .size(320, 180)
                            .crossfade(false)
                            .build(),
                        contentDescription = episode.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = "S${episode.seasonNumber}E${episode.episodeNumber}",
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkMuted,
                    )
                }

                if (episode.progressFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(colors.hairlineCard),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(episode.progressFraction.coerceIn(0.02f, 1f))
                                .fillMaxHeight()
                                .background(colors.inkPrimary),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s10),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s4),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                ) {
                    val code = String.format(
                        Locale.US,
                        "S%02dE%02d",
                        episode.seasonNumber,
                        episode.episodeNumber,
                    )
                    Text(
                        text = code,
                        style = SlateTheme.typography.techReadout,
                        color = colors.inkMuted,
                    )
                    Text(
                        text = episode.title,
                        style = SlateTheme.typography.cardTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (episode.completed) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = "Watched",
                            tint = colors.rgbGreen,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    if (episode.durationLabel.isNotBlank()) {
                        Text(
                            text = episode.durationLabel,
                            style = SlateTheme.typography.metaTabular,
                            color = colors.inkMuted,
                        )
                    }
                }

                if (episode.overview.isNotBlank()) {
                    Text(
                        text = episode.overview,
                        style = SlateTheme.typography.bodySynopsis,
                        color = colors.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetadataPill(
    label: String,
    accent: Boolean,
) {
    val colors = SlateTheme.colors
    Box(
        modifier = Modifier
            .clip(SlateShapes.sm)
            .background(if (accent) colors.card else colors.cardElevated)
            .border(1.dp, colors.hairlineCard, SlateShapes.sm)
            .padding(horizontal = 9.dp, vertical = SlateSpace.s4),
    ) {
        Text(
            text = label,
            style = SlateTheme.typography.metaTabular,
            color = if (accent) colors.inkSecondary else colors.inkPrimary,
            maxLines = 1,
        )
    }
}
