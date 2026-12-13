package com.slate.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import java.util.Locale

/**
 * Single-baseline row header (Saville 14x6dp solid block + rowHeading + quiet inline type tag + right-aligned sortCue).
 * Strictly zero kickers above headings.
 */
@Composable
fun ShelfHeader(
    title: String,
    mediaType: MediaType,
    accentHex: Long,
    sortCue: String,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val typeLabel = when (mediaType) {
        MediaType.LIVE_TV -> "LIVE TV"
        MediaType.MOVIE -> "MOVIES"
        MediaType.SERIES -> "SERIES"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = SlateSpace.s36),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = SlateSize.savilleBlockWidth, height = SlateSize.savilleBlockHeight)
                .background(Color(accentHex)),
        )
        Spacer(modifier = Modifier.width(SlateSpace.s10))
        Text(
            text = title,
            style = SlateTheme.typography.rowHeading,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.width(SlateSpace.s10))
        Text(
            text = typeLabel,
            style = SlateTheme.typography.techReadout,
            color = colors.inkMuted,
            maxLines = 1,
        )

        Spacer(modifier = Modifier.weight(1f))

        if (sortCue.isNotBlank()) {
            Text(
                text = sortCue,
                style = SlateTheme.typography.metaTabular,
                color = colors.inkMuted,
                maxLines = 1,
            )
        }
    }
}

/**
 * Strict 2:3 vertical un-tinted TMDB poster card (7 across on 16:9).
 * Coil sized to w342, 6dp radius, 1dp #27272E border at rest, 2dp solid #F4F2EC + 1.04x on D-pad focus.
 */
@Composable
fun PosterCard2x3(
    card: MediaCardModel,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current
    var imageFailed by remember(card.posterUrl) { mutableStateOf(false) }

    SlateFocusableCard(
        onClick = onClick,
        onFocusChanged = onFocusChanged,
        modifier = modifier
            .width(SlateSize.posterWidth)
            .aspectRatio(2f / 3f),
    ) {
        if (card.posterUrl.isNotBlank() && !imageFailed) {
            val posterRequest = remember(card.posterUrl) {
                ImageRequest.Builder(context)
                    .data(card.posterUrl)
                    .size(342, 513)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = posterRequest,
                contentDescription = card.title,
                contentScale = ContentScale.Crop,
                onError = { imageFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // Honest matte fallback when poster is missing
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.card),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(SlateSize.hairline)
                        .background(colors.subtleHighlight),
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(SlateSpace.s12),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 20.dp, height = 4.dp)
                            .background(Color(card.providerAccentHex)),
                    )
                    Text(
                        text = card.title,
                        style = SlateTheme.typography.cardTitle,
                        color = colors.inkPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (card.year > 0) {
                        Text(
                            text = card.year.toString(),
                            style = SlateTheme.typography.metaTabular,
                            color = colors.inkMuted,
                        )
                    }
                }
            }
        }

        // Subtle bottom legibility scrim only when bottom badge or resume progress bar is present
        if (card.hasNewEpisode || card.progressFraction > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(52.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            1.0f to colors.canvas.copy(alpha = 0.82f),
                        ),
                    ),
            )
        }

        // Top-left archival rating badge (gold reserved exclusively for star ratings)
        if (card.rating > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(SlateSpace.s6)
                    .clip(SlateShapes.sm)
                    .background(colors.surfaceOverlay)
                    .border(SlateSize.hairline, colors.hairlineCard, SlateShapes.sm)
                    .padding(horizontal = SlateSpace.s5, vertical = SlateSpace.s2),
            ) {
                Text(
                    text = String.format(Locale.US, "★ %.1f", card.rating),
                    style = SlateTheme.typography.techReadout,
                    color = colors.stateRating,
                    maxLines = 1,
                )
            }
        }

        // Top-right archival quality badge (e.g., 4K / HDR)
        if (card.qualityBadge.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(SlateSpace.s6)
                    .clip(SlateShapes.sm)
                    .background(colors.surfaceOverlay)
                    .border(SlateSize.hairline, colors.hairlineCard, SlateShapes.sm)
                    .padding(horizontal = SlateSpace.s5, vertical = SlateSpace.s2),
            ) {
                Text(
                    text = card.qualityBadge,
                    style = SlateTheme.typography.techReadout,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
            }
        }

        // Crisp bone-white archival NEW EP stamp at bottom-left
        if (card.hasNewEpisode) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(
                        start = SlateSpace.s6,
                        bottom = if (card.progressFraction > 0f) SlateSpace.s8 else SlateSpace.s6,
                    )
                    .clip(SlateShapes.sm)
                    .background(colors.ctaPrimaryBg)
                    .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
            ) {
                Text(
                    text = "NEW EP",
                    style = SlateTheme.typography.techReadout.copy(fontWeight = FontWeight.Bold),
                    color = colors.ctaPrimaryInk,
                    maxLines = 1,
                )
            }
        }

        if (card.progressFraction > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(SlateSize.progressBarHeight)
                    .background(colors.hairlineCard),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(card.progressFraction.coerceIn(0.02f, 1f))
                        .fillMaxHeight()
                        .background(colors.inkPrimary),
                )
            }
        }
    }
}

/**
 * Honest 16:9 matte #111114 logo-forward Live TV broadcast card.
 * Features a subtle top-edge inner hairline, optional 32% dark-scrimmed TMDB backdrop ONLY when
 * matched backdropUrl is non-empty, crisp LIVE dot + tabular time readout, and 2dp flush live bar.
 */
@Composable
fun LiveTvCard16x9(
    liveCard: LiveCardModel,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current
    var logoFailed by remember(liveCard.logoUrl) { mutableStateOf(false) }

    SlateFocusableCard(
        onClick = onClick,
        onFocusChanged = onFocusChanged,
        containerColor = colors.card,
        modifier = modifier
            .width(SlateSize.liveCardWidth)
            .aspectRatio(16f / 9f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (liveCard.isDead) 0.55f else 1f),
        ) {
            // Optional 32% opacity dark-scrimmed TMDB backdrop ONLY when matched backdropUrl is non-empty
            if (liveCard.backdropUrl.isNotBlank()) {
                val backdropRequest = remember(liveCard.backdropUrl) {
                    ImageRequest.Builder(context)
                        .data(liveCard.backdropUrl)
                        .size(480, 270)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = backdropRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.32f),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to colors.card.copy(alpha = 0.52f),
                                1.0f to colors.card.copy(alpha = 0.94f),
                            ),
                        ),
                )
            }

            // Subtle top-edge inner hairline for architectural broadcast card craft
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(SlateSize.hairline)
                    .background(colors.subtleHighlight),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = SlateSpace.s12,
                        end = SlateSpace.s12,
                        top = SlateSpace.s10,
                        bottom = SlateSpace.s10,
                    ),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top row: auto-padded channel logo + archival quality badge + ● LIVE / OFFLINE pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ChannelLogoBadge(
                        channelName = liveCard.channelName,
                        channelNum = liveCard.channelNum,
                        logoUrl = liveCard.logoUrl,
                        logoFailed = logoFailed,
                        onLogoError = { logoFailed = true },
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(end = SlateSpace.s8),
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                    ) {
                        if (!liveCard.isDead && liveCard.qualityLabel.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(SlateShapes.sm)
                                    .background(colors.surfaceOverlay)
                                    .border(SlateSize.hairline, colors.hairlineCard, SlateShapes.sm)
                                    .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                            ) {
                                Text(
                                    text = liveCard.qualityLabel,
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                )
                            }
                        }

                        if (liveCard.isDead) {
                            Box(
                                modifier = Modifier
                                    .clip(SlateShapes.sm)
                                    .background(colors.cardElevated)
                                    .border(SlateSize.hairline, colors.hairlineCard, SlateShapes.sm)
                                    .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                            ) {
                                Text(
                                    text = "OFFLINE",
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.inkMuted,
                                    maxLines = 1,
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .clip(SlateShapes.sm)
                                    .background(colors.stateLive.copy(alpha = 0.16f))
                                    .border(SlateSize.hairline, colors.stateLive.copy(alpha = 0.48f), SlateShapes.sm)
                                    .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(SlateSpace.s5)
                                        .clip(CircleShape)
                                        .background(colors.stateLive),
                                )
                                Text(
                                    text = "LIVE",
                                    style = SlateTheme.typography.techReadout,
                                    color = colors.stateLive,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                // Bottom content: Bold current show title + tabular time & Up Next readout
                Column(verticalArrangement = Arrangement.spacedBy(SlateSpace.s3)) {
                    Text(
                        text = liveCard.nowTitle.ifBlank { liveCard.channelName },
                        style = SlateTheme.typography.cardTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    val subParts = buildList {
                        if (liveCard.remainingLabel.isNotBlank()) add(liveCard.remainingLabel)
                        if (liveCard.nextTitle.isNotBlank()) add("Next: ${liveCard.nextTitle}")
                    }.joinToString(" · ")

                    Text(
                        text = subParts.ifBlank {
                            buildString {
                                if (liveCard.channelNum > 0) append("${liveCard.channelNum} · ")
                                append(liveCard.categoryName.ifBlank { liveCard.channelName })
                            }
                        },
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Flush 2dp flat #E5483B live progress bar at bottom edge (omitted when channel is dead)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(SlateSize.progressBarHeight)
                    .background(colors.hairlineCard),
            ) {
                val fill = if (liveCard.isDead) 0f else liveCard.progressFraction.coerceIn(0f, 1f)
                if (fill > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fill)
                            .fillMaxHeight()
                            .background(colors.stateLive),
                    )
                }
            }
        }
    }
}

@Composable
fun ChannelLogoBadge(
    channelName: String,
    channelNum: Int,
    logoUrl: String,
    logoFailed: Boolean,
    onLogoError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current

    if (logoUrl.isNotBlank() && !logoFailed) {
        Box(
            modifier = modifier
                .height(28.dp)
                .widthIn(min = 36.dp, max = 92.dp)
                .clip(SlateShapes.sm)
                .background(colors.cardElevated.copy(alpha = 0.88f))
                .border(SlateSize.hairline, colors.hairlineSubtle, SlateShapes.sm)
                .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s3),
            contentAlignment = Alignment.CenterStart,
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(logoUrl)
                    .size(180, 72)
                    .crossfade(false)
                    .build(),
                contentDescription = channelName,
                contentScale = ContentScale.Fit,
                onError = { onLogoError() },
                modifier = Modifier.fillMaxHeight(),
            )
        }
    } else {
        Box(
            modifier = modifier
                .height(26.dp)
                .widthIn(max = 140.dp)
                .clip(SlateShapes.sm)
                .background(colors.cardElevated)
                .border(SlateSize.hairline, colors.hairlineCard, SlateShapes.sm)
                .padding(horizontal = 7.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val label = if (channelNum > 0) "$channelNum $channelName" else channelName
            Text(
                text = label,
                style = SlateTheme.typography.techReadout,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 16:9 Continue Watching still card with episode label and 2dp bone-white resume progress bar.
 */
@Composable
fun ContinueWatchingCard16x9(
    card: MediaCardModel,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val context = LocalContext.current
    val imageUrl = card.backdropUrl.ifBlank { card.posterUrl }
    var imageFailed by remember(imageUrl) { mutableStateOf(false) }

    SlateFocusableCard(
        onClick = onClick,
        onFocusChanged = onFocusChanged,
        containerColor = colors.card,
        modifier = modifier
            .width(SlateSize.liveCardWidth)
            .aspectRatio(16f / 9f),
    ) {
        if (imageUrl.isNotBlank() && !imageFailed) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(imageUrl)
                    .size(480, 270)
                    .crossfade(false)
                    .build(),
                contentDescription = card.title,
                contentScale = ContentScale.Crop,
                onError = { imageFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.42f to colors.canvas.copy(alpha = 0.36f),
                        1.0f to colors.canvas.copy(alpha = 0.94f),
                    ),
                ),
        )

        // Subtle top-edge inner hairline
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(SlateSize.hairline)
                .background(colors.subtleHighlight),
        )

        if (card.qualityBadge.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(SlateSpace.s8)
                    .clip(SlateShapes.sm)
                    .background(colors.surfaceOverlay)
                    .border(SlateSize.hairline, colors.hairlineCard, SlateShapes.sm)
                    .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
            ) {
                Text(
                    text = card.qualityBadge,
                    style = SlateTheme.typography.techReadout,
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = SlateSpace.s12, vertical = SlateSpace.s10),
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s2),
        ) {
            Text(
                text = card.title,
                style = SlateTheme.typography.cardTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.episodeLabel.isNotBlank()) {
                Text(
                    text = card.episodeLabel,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Flush 2dp bone-white resume progress bar
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(SlateSize.progressBarHeight)
                .background(colors.hairlineCard),
        ) {
            val fill = card.progressFraction.coerceIn(0.02f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth(fill)
                    .fillMaxHeight()
                    .background(colors.inkPrimary),
            )
        }
    }
}
