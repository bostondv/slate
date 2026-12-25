package com.slate.tv.ui.components

import coil.memory.MemoryCache
import coil.imageLoader
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** A thin progress line inside the bottom edge of a picture or card. */
fun Modifier.progressLine(
    fraction: Float,
    fill: Color,
    track: Color,
    height: Dp = 3.dp,
    inset: Dp = 0.dp,
): Modifier = drawWithContent {
    drawContent()
    if (fraction > 0f) {
        val h = height.toPx()
        val x = inset.toPx()
        val y = size.height - h - x
        val width = size.width - x * 2
        drawRect(track, Offset(x, y), Size(width, h))
        drawRect(fill, Offset(x, y), Size(width * fraction.coerceIn(0.02f, 1f), h))
    }
}

private fun imageKey(url: String, widthPx: Int, heightPx: Int) = MemoryCache.Key("$url#${widthPx}x$heightPx")

/** The picture if it is already in memory, so a card can draw it without starting a request. */
@Composable
fun rememberLoadedImage(url: String, widthPx: Int, heightPx: Int): ImageBitmap? {
    val context = LocalContext.current
    return remember(url, widthPx, heightPx) {
        if (url.isBlank()) null else context.imageLoader.memoryCache?.get(imageKey(url, widthPx, heightPx))?.bitmap?.asImageBitmap()
    }
}

/** An image decoded at the size it is drawn, never larger. */
@Composable
fun SizedImage(
    url: String,
    widthPx: Int,
    heightPx: Int,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    contentDescription: String? = null,
    onError: () -> Unit = {},
) {
    val loaded = rememberLoadedImage(url, widthPx, heightPx)
    if (loaded != null) {
        Image(bitmap = loaded, contentDescription = contentDescription, contentScale = contentScale, modifier = modifier)
        return
    }
    // Once started a load is never taken back, so only cards that haven't started watch the key
    val started = remember(url) { booleanArrayOf(false) }
    if (!started[0] && HeldScroll.active) return
    started[0] = true

    val context = LocalContext.current
    val request = remember(url, widthPx, heightPx) {
        ImageRequest.Builder(context)
            .data(url)
            .size(widthPx, heightPx)
            .memoryCacheKey(imageKey(url, widthPx, heightPx))
            .crossfade(false)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = contentScale,
        onError = { onError() },
        modifier = modifier,
    )
}

/**
 * A bare 2:3 poster. Name, year, length and rating appear under the row, not on the picture. On a shelf of
 * dates, [dateLines] lines are kept under every poster for [MediaCardModel.dateLabel].
 */
@Composable
fun PosterCard2x3(
    card: MediaCardModel,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    dateLines: Int = 0,
    onLongClick: (() -> Unit)? = null,
) {
    if (dateLines == 0) {
        Poster(card, onClick, onFocusChanged, modifier, onLongClick)
        return
    }
    Column(modifier = Modifier.width(SlateSize.posterWidth)) {
        Poster(card, onClick, onFocusChanged, modifier, onLongClick)
        Text(
            // "S23 E7 · January 7" is wider than a poster, so each part has its own line
            text = card.dateLabel.replace(" · ", "\n"),
            style = SlateTheme.typography.metaTabular,
            color = SlateTheme.colors.inkSecondary,
            minLines = dateLines,
            maxLines = dateLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = SlateSpace.s6),
        )
    }
}

@Composable
private fun Poster(
    card: MediaCardModel,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier,
    onLongClick: (() -> Unit)?,
) {
    val colors = SlateTheme.colors
    var imageFailed by remember(card.posterUrl) { mutableStateOf(false) }
    val posterReady = rememberLoadedImage(card.posterUrl, 232, 348) != null

    SlateFocusableCard(
        onClick = onClick,
        onFocusChanged = onFocusChanged,
        onLongClick = onLongClick,
        containerColor = colors.cardElevated,
        modifier = modifier
            .width(SlateSize.posterWidth)
            .aspectRatio(2f / 3f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .progressLine(card.progressFraction, colors.inkPrimary, colors.canvas.copy(alpha = 0.6f), inset = 6.dp),
        ) {
            // The title stands in while the poster loads, and for good when there is none
            if (!posterReady) {
                Text(
                    text = card.title,
                    style = SlateTheme.typography.cardTitle,
                    color = colors.inkSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(SlateSpace.s10),
                )
            }
            if (card.posterUrl.isNotBlank() && !imageFailed) {
                SizedImage(
                    url = card.posterUrl,
                    widthPx = 232,
                    heightPx = 348,
                    contentDescription = card.title,
                    onError = { imageFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/**
 * The channel card, the same one as the player's channel row: logo top left, number top right,
 * show title at the bottom, a thin red progress line inside the bottom edge.
 */
@Composable
fun LiveTvCard16x9(
    liveCard: LiveCardModel,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var logoFailed by remember(liveCard.logoUrl) { mutableStateOf(false) }

    SlateFocusableCard(
        onClick = onClick,
        onFocusChanged = onFocusChanged,
        containerColor = colors.cardElevated,
        modifier = modifier
            .width(SlateSize.liveCardWidth)
            .aspectRatio(16f / 9f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (liveCard.isDead) 0.5f else 1f)
                .progressLine(
                    if (liveCard.isDead) 0f else liveCard.progressFraction,
                    colors.stateLive,
                    colors.inkPrimary.copy(alpha = 0.22f),
                    inset = 10.dp,
                ),
        ) {
            ChannelLogoBadge(
                channelName = liveCard.channelName,
                channelNum = liveCard.channelNum,
                logoUrl = liveCard.logoUrl,
                logoFailed = logoFailed,
                onLogoError = { logoFailed = true },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(SlateSpace.s10),
            )
            if (liveCard.channelNum > 0) {
                Text(
                    text = liveCard.channelNum.toString(),
                    style = SlateTheme.typography.rowText,
                    color = colors.inkPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(SlateSpace.s10),
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = SlateSpace.s10, end = SlateSpace.s10, bottom = SlateSpace.s18),
            ) {
                Text(
                    text = if (liveCard.hasGuide) liveCard.nowTitle else liveCard.channelName,
                    style = SlateTheme.typography.rowText,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (liveCard.isDead) "Offline" else liveCard.channelName,
                    style = SlateTheme.typography.metaTabular,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A channel logo on its own light tile, scaled to fit. Without one, a small dot stands in. */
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
    Box(
        modifier = modifier.size(36.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (logoUrl.isNotBlank() && !logoFailed) {
            SizedImage(
                url = logoUrl,
                widthPx = 72,
                heightPx = 72,
                contentScale = ContentScale.Fit,
                contentDescription = channelName,
                onError = onLogoError,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(SlateShapes.md)
                    .background(colors.inkPrimary)
                    .padding(SlateSpace.s3),
            )
        } else {
            Text(
                text = channelName.trim().take(2).uppercase(),
                style = SlateTheme.typography.rowText,
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }
    }
}

/** A still from where you stopped, with its name and a resume line. */
@Composable
fun ContinueWatchingCard16x9(
    card: MediaCardModel,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = SlateTheme.colors
    val imageUrl = card.backdropUrl.ifBlank { card.posterUrl }
    var imageFailed by remember(imageUrl) { mutableStateOf(false) }
    val hasImage = imageUrl.isNotBlank() && !imageFailed

    SlateFocusableCard(
        onClick = onClick,
        onFocusChanged = onFocusChanged,
        onLongClick = onLongClick,
        containerColor = colors.cardElevated,
        modifier = modifier
            .width(SlateSize.liveCardWidth)
            .aspectRatio(16f / 9f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .progressLine(card.progressFraction, colors.inkPrimary, colors.inkPrimary.copy(alpha = 0.26f), inset = 8.dp),
        ) {
            if (hasImage) {
                SizedImage(
                    url = imageUrl,
                    widthPx = 416,
                    heightPx = 234,
                    contentDescription = card.title,
                    onError = { imageFailed = true },
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val scrim = Brush.verticalGradient(
                                0.35f to Color.Transparent,
                                1f to colors.canvas.copy(alpha = 0.92f),
                            )
                            onDrawWithContent {
                                drawContent()
                                drawRect(scrim)
                            }
                        },
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = SlateSpace.s10, end = SlateSpace.s10, bottom = SlateSpace.s16),
            ) {
                Text(
                    text = card.title,
                    style = SlateTheme.typography.rowText,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val episode = cleanEpisodeLabel(card.episodeLabel)
                if (episode.isNotBlank()) {
                    Text(
                        text = episode,
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
