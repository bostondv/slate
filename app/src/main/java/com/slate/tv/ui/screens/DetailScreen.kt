package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import com.slate.tv.ui.components.stripTrailingEllipsis
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Gallery-grade full-bleed Detail view (BOZ-16):
 * Full-bleed 16:9 backdrop (Alignment.Center), two-column editorial hero with right-anchored
 * framed 2:3 archival poster, expandable Source/Quality Picker, refined Genres & Cast strip,
 * Series Season & Episode Browser, and Playable-Only "More Like This".
 */
@Composable
fun DetailScreen(
    itemKey: String,
    repository: SlateRepositoryContract,
    refreshNonce: Int,
    onBack: () -> Unit,
    onPlayItem: (itemKey: String, sourceIndex: Int, episode: EpisodeModel?) -> Unit,
    onOpenRelated: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** When unwinding from a "More Like This" title, the related card (by item key) that launched it. */
    restoreRelatedKey: String? = null,
) {
    val colors = SlateTheme.colors
    val scope = rememberCoroutineScope()
    val playFocusRequester = remember { FocusRequester() }
    val relatedRestoreRequester = remember { FocusRequester() }
    val relatedRowState = rememberLazyListState()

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
    val selectedSeasonFocusRequester = remember { FocusRequester() }
    val seasonRowState = rememberLazyListState()
    LaunchedEffect(detail?.card?.itemKey) {
        if (detail != null) {
            withFrameNanos { }
            val relatedList = detail?.relatedPlayable.orEmpty()
            val restoreIdx = relatedList.indexOfFirst { it.itemKey == restoreRelatedKey }
            if (restoreRelatedKey != null && restoreIdx >= 0) {
                // Unwinding More Like This: land on the card that launched the child title.
                listState.scrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
                relatedRowState.scrollToItem(restoreIdx)
                repeat(6) {
                    withFrameNanos { }
                    if (runCatching { relatedRestoreRequester.requestFocus() }.isSuccess) return@LaunchedEffect
                }
            }
            runCatching { playFocusRequester.requestFocus() }
            withFrameNanos { }
            listState.scrollToItem(0) // focusing Play must not scroll the title off the top
        }
    }
    LaunchedEffect(selectedSeason, detail?.seasons) {
        val seasonNumbers = detail?.seasons?.keys?.sorted().orEmpty()
        val idx = seasonNumbers.indexOf(selectedSeason)
        if (idx >= 0) {
            seasonRowState.animateScrollToItem(idx)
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
                    // Top full-bleed gallery hero stage
                    item(key = "detail_header", contentType = "detail_hero") {
                        DetailHeroHeader(
                            model = model,
                            activeSource = activeSource,
                            resumeEpisode = resumeEpisode,
                            sourcesExpanded = sourcesExpanded,
                            playFocusRequester = playFocusRequester,
                            modifier = Modifier.onFocusChanged { focusState ->
                                if (focusState.hasFocus &&
                                    (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
                                ) {
                                    scope.launch { listState.scrollToItem(0) }
                                }
                            },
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

                    // Expandable Source & Quality Picker
                    if (sourcesExpanded && model.sources.size > 1) {
                        item(key = "source_picker", contentType = "source_picker") {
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

                    // Compact archival Genres & Cast editorial strip
                    if (model.genres.isNotEmpty() || model.cast.isNotEmpty()) {
                        item(key = "cast_genres", contentType = "cast_genres") {
                            GenresAndCastSection(
                                genres = model.genres,
                                cast = model.cast,
                            )
                        }
                    }

                    // Series Season & Episode Browser
                    if (model.seasons.isNotEmpty()) {
                        val seasonNumbers = model.seasons.keys.sorted()
                        val episodes = model.seasons[selectedSeason].orEmpty()

                        item(key = "season_tabs", contentType = "season_tabs") {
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
                                    sortCue = "${seasonNumbers.size} ${if (seasonNumbers.size == 1) "Season" else "Seasons"} · ${episodes.size} Ep",
                                    showMediaTypeTag = false,
                                )

                                LazyRow(
                                    state = seasonRowState,
                                    contentPadding = PaddingValues(horizontal = SlateSpace.s36),
                                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                                ) {
                                    items(
                                        items = seasonNumbers,
                                        key = { it },
                                        contentType = { "season_chip" },
                                    ) { seasonNum ->
                                        SlateFilterChip(
                                            label = "Season $seasonNum",
                                            selected = selectedSeason == seasonNum,
                                            onClick = { selectedSeason = seasonNum },
                                            modifier = if (selectedSeason == seasonNum) {
                                                Modifier.focusRequester(selectedSeasonFocusRequester)
                                            } else {
                                                Modifier
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        itemsIndexed(
                            items = episodes,
                            key = { _, ep -> ep.episodeId },
                            contentType = { _, _ -> "episode_row" },
                        ) { index, episode ->
                            EpisodeRowCard(
                                episode = episode,
                                onClick = {
                                    onPlayItem(card.itemKey, selectedSourceIndex, episode)
                                },
                                modifier = Modifier
                                    .padding(horizontal = SlateSpace.s36)
                                    .then(
                                        if (index == 0 && selectedSeason in seasonNumbers) {
                                            Modifier.focusProperties { up = selectedSeasonFocusRequester }
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                    }

                    // Playable-Only "More Like This" horizontal shelf
                    if (model.relatedPlayable.isNotEmpty()) {
                        item(key = "more_like_this", contentType = "related_shelf") {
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
                                    sortCue = "",
                                    showMediaTypeTag = false,
                                )

                                LazyRow(
                                    state = relatedRowState,
                                    contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s6),
                                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
                                ) {
                                    items(
                                        items = model.relatedPlayable,
                                        key = { it.itemKey },
                                        contentType = { "related_poster" },
                                    ) { related ->
                                        PosterCard2x3(
                                            card = related,
                                            onClick = { onOpenRelated(related.itemKey) },
                                            onFocusChanged = {},
                                            modifier = if (related.itemKey == restoreRelatedKey) {
                                                Modifier.focusRequester(relatedRestoreRequester)
                                            } else {
                                                Modifier
                                            },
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
    resumeEpisode: EpisodeModel?,
    sourcesExpanded: Boolean,
    playFocusRequester: FocusRequester,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onToggleSave: () -> Unit,
    onToggleSourcesExpanded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current
    val card = model.card
    val backdrop = card.backdropUrl.ifBlank { card.posterUrl }

    val techReadout = remember(card.techReadout, activeSource, model.sources.size) {
        buildTechReadout(card.techReadout, activeSource, model.sources.size)
    }

    val playLabel = remember(model.resumePositionMs, resumeEpisode) {
        when {
            resumeEpisode != null -> String.format(
                Locale.US,
                "Resume S%02dE%02d",
                resumeEpisode.seasonNumber,
                resumeEpisode.episodeNumber,
            )
            model.resumePositionMs > 0L -> "Resume"
            else -> "Play"
        }
    }

    val lengthLabel = remember(card.mediaType, card.runtime, model.seasons.size) {
        when {
            card.mediaType == MediaType.SERIES && model.seasons.isNotEmpty() -> {
                val count = model.seasons.size
                "$count ${if (count == 1) "Season" else "Seasons"}"
            }
            card.runtime >= 60 -> {
                val hours = card.runtime / 60
                val mins = card.runtime % 60
                if (mins > 0) "${hours}h ${mins}m" else "${hours}h"
            }
            card.runtime > 0 -> "${card.runtime}m"
            else -> ""
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(400.dp)
                .background(colors.canvas),
        ) {
            // Full-bleed 16:9 backdrop with Alignment.Center for equal top/bottom cropping
            if (backdrop.isNotBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(backdrop)
                        .crossfade(false)
                        .build(),
                    contentDescription = card.title,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Smooth horizontal editorial scrim into canvas across left 45%
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.00f to colors.canvas,
                            0.28f to colors.canvas.copy(alpha = 0.94f),
                            0.45f to colors.canvas.copy(alpha = 0.80f),
                            0.72f to colors.canvas.copy(alpha = 0.42f),
                            1.00f to colors.canvas.copy(alpha = 0.22f),
                        ),
                    ),
            )

            // Subtle top vignette for Back pill legibility over bright skies
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to colors.canvas.copy(alpha = 0.58f),
                            1.0f to Color.Transparent,
                        ),
                    ),
            )

            // Smooth vertical scrim into canvas across bottom 140dp
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.55f to colors.canvas.copy(alpha = 0.68f),
                            1.0f to colors.canvas,
                        ),
                    ),
            )

            // Top-left clean Back pill
            SlateActionButton(
                onClick = onBack,
                primary = false,
                contentPadding = PaddingValues(horizontal = SlateSpace.s14, vertical = SlateSpace.s8),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = SlateSpace.s36, top = SlateSpace.s24),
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

            // Balanced two-column hero composition: Left editorial + Right framed 2:3 poster
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = SlateSpace.s36, vertical = SlateSpace.s24),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s32),
            ) {
                // Left editorial column
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
                    Text(
                        text = card.title,
                        style = SlateTheme.typography.displayHero,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    // Single-line tabular metadata strip
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                    ) {
                        var hasPreceding = false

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
                                maxLines = 1,
                            )
                            hasPreceding = true
                        }

                        if (card.rating > 0f) {
                            if (hasPreceding) MetadataDot()
                            Text(
                                text = String.format(Locale.US, "★ %.1f", card.rating),
                                style = SlateTheme.typography.metaTabular,
                                color = colors.stateRating,
                                maxLines = 1,
                            )
                            hasPreceding = true
                        }

                        if (card.year > 0) {
                            if (hasPreceding) MetadataDot()
                            Text(
                                text = card.year.toString(),
                                style = SlateTheme.typography.metaTabular,
                                color = colors.inkSecondary,
                                maxLines = 1,
                            )
                            hasPreceding = true
                        }

                        if (lengthLabel.isNotBlank()) {
                            if (hasPreceding) MetadataDot()
                            Text(
                                text = lengthLabel,
                                style = SlateTheme.typography.metaTabular,
                                color = colors.inkSecondary,
                                maxLines = 1,
                            )
                            hasPreceding = true
                        }

                        if (model.certification.isNotBlank()) {
                            if (hasPreceding) MetadataDot()
                            Box(
                                modifier = Modifier
                                    .clip(SlateShapes.sm)
                                    .background(colors.card)
                                    .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                                    .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                            ) {
                                Text(
                                    text = model.certification,
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                )
                            }
                            hasPreceding = true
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
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // Clean 3-line synopsis
                    val synopsis = stripTrailingEllipsis(model.overview.ifBlank { card.synopsis })
                    if (synopsis.isNotBlank()) {
                        Text(
                            text = synopsis,
                            style = SlateTheme.typography.bodySynopsis,
                            color = colors.inkSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 640.dp),
                        )
                    }

                    Spacer(modifier = Modifier.height(SlateSpace.s2))

                    // Primary action row
                    Row(
                        modifier = Modifier.focusGroup(),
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
                                text = playLabel,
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

                        if (model.sources.size > 1) {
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
                    }

                    // Quiet uppercase technical stream readout (only when multiple sources exist)
                    if (model.sources.size > 1 && techReadout.isNotBlank()) {
                        Text(
                            text = techReadout,
                            style = SlateTheme.typography.techReadout,
                            color = colors.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Right framed 2:3 archival poster
                if (card.posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(card.posterUrl)
                            .size(342, 513)
                            .crossfade(false)
                            .build(),
                        contentDescription = card.title,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.Center,
                        modifier = Modifier
                            .width(164.dp)
                            .aspectRatio(2f / 3f)
                            .clip(SlateShapes.md)
                            .background(colors.card)
                            .border(1.dp, colors.hairlineCard, SlateShapes.md),
                    )
                }
            }
        }

        // Architectural stage bottom rule
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairlineSubtle),
        )
    }
}

@Composable
private fun MetadataDot() {
    Text(
        text = "·",
        style = SlateTheme.typography.metaTabular,
        color = SlateTheme.colors.inkMuted,
    )
}

private fun buildTechReadout(
    cardTechReadout: String,
    activeSource: SourceOption?,
    sourceCount: Int,
): String {
    if (activeSource == null) return cardTechReadout.uppercase(Locale.US)
    val parts = buildList {
        add(if (activeSource.isPrimary) "AUTO-SOURCE" else "SELECTED SOURCE")
        if (activeSource.qualityLabel.isNotBlank()) add(activeSource.qualityLabel.uppercase(Locale.US))
        if (activeSource.languageTag.isNotBlank()) add(activeSource.languageTag.uppercase(Locale.US))
        if (sourceCount > 1) add("${sourceCount - 1} FAILOVER ${if (sourceCount == 2) "LINK" else "LINKS"} READY")
    }
    return parts.joinToString(" · ")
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
            .padding(SlateSpace.s18)
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "AVAILABLE SOURCES · ${sources.size}",
                style = SlateTheme.typography.techReadout,
                color = colors.inkSecondary,
            )
            Text(
                text = "SELECT A STREAM TO PLAY",
                style = SlateTheme.typography.techReadout,
                color = colors.inkMuted,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            sources.forEachIndexed { index, source ->
                val isSelected = index == selectedIndex
                val rankLabel = String.format(Locale.US, "#%02d", index + 1)

                SlateFocusableCard(
                    onClick = { onSelectSource(index) },
                    containerColor = if (isSelected) colors.cardElevated else colors.card,
                    unfocusedBorderColor = if (isSelected) colors.inkSecondary else colors.hairlineCard,
                    focusScale = 1.015f,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s12),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
                    ) {
                        // Source rank
                        Text(
                            text = rankLabel,
                            style = SlateTheme.typography.techReadout,
                            color = colors.inkMuted,
                        )

                        // Quality badge
                        if (source.qualityLabel.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(SlateShapes.sm)
                                    .background(colors.rail)
                                    .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                                    .padding(horizontal = SlateSpace.s8, vertical = SlateSpace.s3),
                            ) {
                                Text(
                                    text = source.qualityLabel.uppercase(Locale.US),
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                )
                            }
                        }

                        // Language badge
                        if (source.languageTag.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(SlateShapes.sm)
                                    .background(colors.rail)
                                    .border(1.dp, colors.hairlineCard, SlateShapes.sm)
                                    .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s3),
                            ) {
                                Text(
                                    text = source.languageTag.uppercase(Locale.US),
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                )
                            }
                        }

                        // Label & raw stream title
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(SlateSpace.s2),
                        ) {
                            Text(
                                text = source.label.ifBlank { "Source ${index + 1}" },
                                style = SlateTheme.typography.cardTitle,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (source.rawTitle.isNotBlank()) {
                                Text(
                                    text = source.rawTitle,
                                    style = SlateTheme.typography.metaTabular,
                                    color = colors.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Priority / quality flags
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

                        // Active checkmark
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = "Active source",
                                tint = colors.inkPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GenresAndCastSection(
    genres: List<String>,
    cast: List<String>,
) {
    val colors = SlateTheme.colors
    val genresText = remember(genres) { genres.joinToString(" · ") }
    val castText = remember(cast) { cast.take(10).joinToString(" · ") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SlateSpace.s36),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        if (genresText.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
            ) {
                Text(
                    text = "GENRES",
                    style = SlateTheme.typography.techReadout,
                    color = colors.inkMuted,
                    modifier = Modifier
                        .width(68.dp)
                        .padding(top = SlateSpace.s2),
                )
                Text(
                    text = genresText,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (castText.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
            ) {
                Text(
                    text = "STARRING",
                    style = SlateTheme.typography.techReadout,
                    color = colors.inkMuted,
                    modifier = Modifier
                        .width(68.dp)
                        .padding(top = SlateSpace.s2),
                )
                Text(
                    text = castText,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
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
    val episodeCode = remember(episode.seasonNumber, episode.episodeNumber) {
        String.format(Locale.US, "S%02d · E%02d", episode.seasonNumber, episode.episodeNumber)
    }

    SlateFocusableCard(
        onClick = onClick,
        containerColor = colors.card,
        focusScale = 1.015f,
        modifier = modifier
            .fillMaxWidth()
            .height(99.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 16:9 episode still (176x99dp, Alignment.Center, ContentScale.Crop)
            Box(
                modifier = Modifier
                    .width(176.dp)
                    .height(99.dp)
                    .background(colors.cardElevated),
                contentAlignment = Alignment.Center,
            ) {
                if (episode.stillUrl.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(episode.stillUrl)
                            .size(352, 198)
                            .crossfade(false)
                            .build(),
                        contentDescription = episode.title,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Crisp episode code badge over still (S01 · E01)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(SlateSpace.s8)
                            .clip(SlateShapes.xs)
                            .background(colors.surfaceOverlay)
                            .border(1.dp, colors.hairlineCard, SlateShapes.xs)
                            .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                    ) {
                        Text(
                            text = episodeCode,
                            style = SlateTheme.typography.techReadout,
                            color = colors.inkPrimary,
                        )
                    }
                } else {
                    Text(
                        text = episodeCode,
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkMuted,
                    )
                }

                // Flush bottom watch-progress bar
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

            // Editorial episode metadata column
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = SlateSpace.s18, vertical = SlateSpace.s12),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                ) {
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
                            maxLines = 1,
                        )
                    }
                }

                if (episode.overview.isNotBlank()) {
                    Spacer(modifier = Modifier.height(SlateSpace.s6))
                    Text(
                        text = stripTrailingEllipsis(episode.overview),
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
