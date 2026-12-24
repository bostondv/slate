package com.slate.tv.player

import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.ui.theme.SlateColorTokens
import com.slate.tv.ui.theme.SlateRadius
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Player cards over the picture: up next, playback error, small status label.

internal object SlatePlayerColors {
    private val tokens = SlateColorTokens()
    val Canvas = tokens.canvas
    val SurfaceRail = tokens.rail
    val SurfaceCard = tokens.card
    val SurfaceElevated = tokens.cardElevated
    val HairlineSubtle = tokens.hairlineSubtle
    val HairlineCard = tokens.hairlineCard
    val HairlineRail = tokens.hairlineRail
    val InkPrimary = tokens.inkPrimary
    val InkSecondary = tokens.inkSecondary
    val InkMuted = tokens.inkMuted
    val CtaPrimaryBg = tokens.ctaPrimaryBg
    val CtaPrimaryInk = tokens.ctaPrimaryInk
    val StateLive = tokens.stateLive
}

internal fun Modifier.archivalFocusBorder(
    isFocused: Boolean,
    cornerRadius: Dp = SlateRadius.md,
    unfocusedColor: Color = SlatePlayerColors.HairlineCard,
    focusedColor: Color = SlatePlayerColors.InkPrimary,
): Modifier = drawWithContent {
    drawContent()
    val strokeColor = if (isFocused) focusedColor else unfocusedColor
    if (strokeColor != Color.Transparent) {
        val strokePx = (if (isFocused) 2.dp else 1.dp).toPx()
        val inset = strokePx / 2f
        val radiusPx = cornerRadius.toPx()
        drawRoundRect(
            color = strokeColor,
            topLeft = Offset(inset, inset),
            size = Size(size.width - strokePx, size.height - strokePx),
            cornerRadius = CornerRadius(radiusPx, radiusPx),
            style = Stroke(width = strokePx),
        )
    }
}

@Composable
internal fun OsdActionButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = false,
    hasActiveBadge: Boolean = false,
) {
    var isFocused by remember { mutableStateOf(false) }
    val reducedMotion = SlateTheme.isReducedMotion

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.03f else 1f,
        animationSpec = if (reducedMotion) snap() else tween(150),
        label = "osdBtnScale",
    )

    val containerColor = when {
        isFocused && isPrimary -> SlatePlayerColors.CtaPrimaryBg
        isFocused -> SlatePlayerColors.SurfaceElevated
        isPrimary -> SlatePlayerColors.SurfaceElevated
        else -> SlatePlayerColors.SurfaceRail.copy(alpha = 0.68f)
    }
    val contentColor = if (isFocused && isPrimary) {
        SlatePlayerColors.CtaPrimaryInk
    } else {
        SlatePlayerColors.InkPrimary
    }

    Row(
        modifier = modifier
            .height(42.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(SlateShapes.md)
            .background(containerColor)
            .archivalFocusBorder(
                isFocused = isFocused,
                cornerRadius = SlateRadius.md,
                unfocusedColor = if (isPrimary) SlatePlayerColors.HairlineCard else Color.Transparent,
                focusedColor = SlatePlayerColors.InkPrimary,
            )
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = SlateSpace.s14),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = TextStyle(fontFeatureSettings = "tnum"),
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        if (hasActiveBadge) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(contentColor),
            )
        }
    }
}

/** Small label over the picture: status, buffering and skip feedback. */
/** Looks pressed-ready because OK acts on it without moving focus. */
@Composable
internal fun SkipChip(text: String, modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    Row(
        modifier = modifier
            .clip(SlateShapes.md)
            .background(colors.ctaPrimaryBg)
            .padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        Icon(Icons.Rounded.FastForward, contentDescription = null, tint = colors.ctaPrimaryInk, modifier = Modifier.size(20.dp))
        Text(text = text, style = playerText(16, FontWeight.Bold), color = colors.ctaPrimaryInk)
    }
}

@Composable
internal fun PlayerChip(
    text: String,
    modifier: Modifier = Modifier,
    showSpinner: Boolean = false,
    large: Boolean = false,
) {
    val colors = SlateTheme.colors
    Row(
        modifier = modifier
            .clip(SlateShapes.md)
            .background(colors.canvas)
            .padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
    ) {
        if (showSpinner) {
            CircularProgressIndicator(
                color = colors.inkPrimary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = text,
            style = playerText(if (large) 28 else 16, FontWeight.Bold),
            color = colors.inkPrimary,
        )
    }
}

@Composable
internal fun NextEpisodeCard(
    nextEpisode: EpisodeModel,
    countdownSec: Int,
    playNextFocusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onPlayNext: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var playNextFocused by remember { mutableStateOf(false) }
    var cancelFocused by remember { mutableStateOf(false) }

    val episodeHeader = if (nextEpisode.seasonNumber > 0 || nextEpisode.episodeNumber > 0) {
        "S%02dE%02d · %s".format(
            Locale.US,
            nextEpisode.seasonNumber,
            nextEpisode.episodeNumber,
            nextEpisode.title,
        )
    } else {
        nextEpisode.title
    }

    Column(
        modifier = modifier
            .width(360.dp)
            .clip(SlateShapes.lg)
            .background(SlatePlayerColors.SurfaceRail.copy(alpha = 0.96f))
            .border(1.dp, SlatePlayerColors.HairlineCard, SlateShapes.lg)
            .onFocusChanged { onFocusChanged(it.hasFocus) }
            .padding(SlateSpace.s16),
    ) {
        Text(
            text = "Up Next in ${countdownSec}s",
            style = TextStyle(fontFeatureSettings = "tnum"),
            color = SlatePlayerColors.InkSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.04.em,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = episodeHeader,
            color = SlatePlayerColors.InkPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(SlateShapes.md)
                    .background(SlatePlayerColors.CtaPrimaryBg)
                    .archivalFocusBorder(
                        isFocused = playNextFocused,
                        cornerRadius = SlateRadius.md,
                        unfocusedColor = Color.Transparent,
                        focusedColor = SlatePlayerColors.InkPrimary,
                    )
                    .focusRequester(playNextFocusRequester)
                    .onFocusChanged { playNextFocused = it.isFocused }
                    .clickable(onClick = onPlayNext)
                    .padding(horizontal = SlateSpace.s12),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Play Next Now",
                    tint = SlatePlayerColors.CtaPrimaryInk,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Play Next Now",
                    color = SlatePlayerColors.CtaPrimaryInk,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }

            Box(
                modifier = Modifier
                    .height(40.dp)
                    .clip(SlateShapes.md)
                    .background(
                        if (cancelFocused) SlatePlayerColors.SurfaceElevated else SlatePlayerColors.SurfaceCard,
                    )
                    .archivalFocusBorder(
                        isFocused = cancelFocused,
                        cornerRadius = SlateRadius.md,
                        unfocusedColor = SlatePlayerColors.HairlineCard,
                        focusedColor = SlatePlayerColors.InkPrimary,
                    )
                    .onFocusChanged { cancelFocused = it.isFocused }
                    .clickable(onClick = onCancel)
                    .padding(horizontal = SlateSpace.s16),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Cancel",
                    color = SlatePlayerColors.InkPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun PlaybackErrorOverlay(
    message: String,
    hasMultipleSources: Boolean,
    usingVlcFallback: Boolean,
    retryFocusRequester: FocusRequester,
    onRetry: () -> Unit,
    onTryVlc: () -> Unit,
    onOpenSources: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(min = 380.dp, max = 520.dp)
            .clip(SlateShapes.lg)
            .background(SlatePlayerColors.SurfaceRail)
            .border(1.dp, SlatePlayerColors.HairlineRail, SlateShapes.lg)
            .padding(SlateSpace.s24),
    ) {
        Text(
            text = "Playback Unavailable",
            color = SlatePlayerColors.InkPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = message,
            color = SlatePlayerColors.InkSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(modifier = Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10)) {
            OsdActionButton(
                label = "Retry",
                icon = Icons.Rounded.PlayArrow,
                isPrimary = true,
                modifier = Modifier.focusRequester(retryFocusRequester),
                onClick = onRetry,
            )
            OsdActionButton(
                label = if (usingVlcFallback) "Try Media3" else "Try VLC",
                icon = Icons.Rounded.Replay,
                onClick = onTryVlc,
            )
            if (hasMultipleSources) {
                OsdActionButton(
                    label = "Switch Source",
                    icon = Icons.Rounded.Layers,
                    onClick = onOpenSources,
                )
            }
            OsdActionButton(
                label = "Exit",
                icon = Icons.Rounded.Close,
                onClick = onExit,
            )
        }
    }
}
