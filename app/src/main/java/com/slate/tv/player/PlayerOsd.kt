package com.slate.tv.player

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
import com.slate.tv.ui.theme.SlateRadius
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// On-screen display: top/bottom bars, seek bar, live broadcast dock, status pills, up-next card.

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
internal fun PlayerTopBar(
    request: PlaybackRequest,
    uiState: PlayerUiState,
    modifier: Modifier = Modifier,
) {
    val resolvedSubtitle = remember(request) {
        when {
            request.subtitle.isNotBlank() -> request.subtitle
            request.seasonNumber > 0 || request.episodeNumber > 0 ->
                "S%02dE%02d".format(Locale.US, request.seasonNumber, request.episodeNumber)
            else -> request.liveChannel?.nowTitle.orEmpty()
        }
    }

    var clockText by remember { mutableStateOf(formatWallClock()) }
    LaunchedEffect(Unit) {
        while (isActive) {
            clockText = formatWallClock()
            delay(30_000L)
        }
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = SlateSpace.s24)) {
            Text(
                text = request.title,
                color = SlatePlayerColors.InkPrimary,
                fontSize = 28.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.025).em,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (resolvedSubtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = resolvedSubtitle,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    color = SlatePlayerColors.InkSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
        ) {
            if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp) {
                LiveBadgePill()
            } else if (request.isCatchUp) {
                ArchivalTechPill(text = "CATCH-UP")
            }
            if (uiState.usingVlcFallback) {
                ArchivalTechPill(text = "VLC ENGINE")
            }
            if (uiState.videoQualityLabel.isNotBlank() && uiState.videoQualityLabel != "VLC") {
                ArchivalTechPill(text = uiState.videoQualityLabel)
            }
            val externalSub = uiState.activeExternalSubtitleLabel
            if (!externalSub.isNullOrBlank() && uiState.subtitlesEnabled) {
                val shortSub = externalSub.substringBefore(" · ").ifBlank { "EXT" }.take(12)
                ArchivalTechPill(text = "CC · $shortSub")
            }
            if (uiState.activeSourceLabel.isNotBlank() && request.sources.size > 1) {
                ArchivalTechPill(
                    text = uiState.activeSourceLabel,
                    textColor = SlatePlayerColors.InkSecondary,
                )
            }
            ArchivalTechPill(
                text = clockText,
                textColor = SlatePlayerColors.InkPrimary,
            )
        }
    }
}

@Composable
internal fun PlayerBottomBar(
    request: PlaybackRequest,
    uiState: PlayerUiState,
    seekBarFocused: Boolean,
    onSeekBarFocusChanged: (Boolean) -> Unit,
    playPauseFocusRequester: FocusRequester,
    sourcesFocusRequester: FocusRequester,
    audioFocusRequester: FocusRequester,
    subtitlesFocusRequester: FocusRequester,
    onTogglePlayPause: () -> Unit,
    onSeekDelta: (Long) -> Unit,
    onZapChannel: ((Int) -> Unit)?,
    onOpenDrawer: (PlayerDrawer) -> Unit,
    onToggleEngine: () -> Unit,
    onPlayNextEpisode: () -> Unit,
    onWatchFromBeginningVod: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val isLiveBroadcast = request.mediaType == MediaType.LIVE_TV && !request.isCatchUp
    val subtitlesActive = uiState.subtitlesEnabled &&
        (uiState.subtitleTracks.any { it.isSelected } || !uiState.activeExternalSubtitleLabel.isNullOrBlank())

    Column(modifier = modifier) {
        if (isLiveBroadcast) {
            LiveNowNextStrip(request = request)
        } else {
            VodSeekBar(
                positionMs = uiState.positionMs,
                durationMs = uiState.durationMs,
                bufferedPositionMs = uiState.bufferedPositionMs,
                isFocused = seekBarFocused,
                onFocusChanged = onSeekBarFocusChanged,
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
        ) {
            OsdActionButton(
                label = if (uiState.isPlaying) "Pause" else "Play",
                icon = if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                isPrimary = true,
                modifier = Modifier.focusRequester(playPauseFocusRequester),
                onClick = onTogglePlayPause,
            )

            if (!isLiveBroadcast) {
                OsdActionButton(
                    label = "-10s",
                    icon = Icons.Rounded.Replay10,
                    onClick = { onSeekDelta(-SEEK_SHORT_MS) },
                )
                OsdActionButton(
                    label = "+10s",
                    icon = Icons.Rounded.Forward10,
                    onClick = { onSeekDelta(+SEEK_SHORT_MS) },
                )
            } else if (onZapChannel != null) {
                OsdActionButton(
                    label = "Ch -",
                    icon = Icons.Rounded.KeyboardArrowDown,
                    onClick = { onZapChannel(-1) },
                )
                OsdActionButton(
                    label = "Ch +",
                    icon = Icons.Rounded.KeyboardArrowUp,
                    onClick = { onZapChannel(+1) },
                )
            }

            if (request.sources.size > 1) {
                OsdActionButton(
                    label = "Sources (${request.sources.size})",
                    icon = Icons.Rounded.Layers,
                    modifier = Modifier.focusRequester(sourcesFocusRequester),
                    onClick = { onOpenDrawer(PlayerDrawer.SOURCES) },
                )
            }

            OsdActionButton(
                label = "Audio",
                icon = Icons.Rounded.Audiotrack,
                modifier = Modifier.focusRequester(audioFocusRequester),
                onClick = { onOpenDrawer(PlayerDrawer.AUDIO) },
            )

            OsdActionButton(
                label = "Subtitles",
                icon = Icons.Rounded.ClosedCaption,
                hasActiveBadge = subtitlesActive,
                modifier = Modifier.focusRequester(subtitlesFocusRequester),
                onClick = { onOpenDrawer(PlayerDrawer.SUBTITLES) },
            )

            OsdActionButton(
                label = if (uiState.usingVlcFallback) "Media3" else "VLC",
                icon = Icons.Rounded.Replay,
                onClick = onToggleEngine,
            )

            val hasMatchedVod = isLiveBroadcast &&
                !request.liveChannel?.matchedVodItemKey.isNullOrBlank()
            if (hasMatchedVod && onWatchFromBeginningVod != null) {
                Spacer(modifier = Modifier.weight(1f))
                OsdActionButton(
                    label = "Watch from Beginning (VOD)",
                    icon = Icons.Rounded.Replay,
                    onClick = onWatchFromBeginningVod,
                )
            } else if (request.nextEpisode != null) {
                Spacer(modifier = Modifier.weight(1f))
                OsdActionButton(
                    label = if (uiState.showNextEpisodePrompt) {
                        "Play Next (${uiState.nextEpisodeCountdownSec}s)"
                    } else {
                        "Play Next"
                    },
                    icon = Icons.Rounded.SkipNext,
                    isPrimary = uiState.showNextEpisodePrompt,
                    onClick = onPlayNextEpisode,
                )
            }
        }
    }
}

@Composable
internal fun LiveNowNextStrip(request: PlaybackRequest) {
    val channel = request.liveChannel
    val progress = (channel?.progressFraction ?: 0f).coerceIn(0f, 1f)
    val programmeTitle = channel?.nowTitle?.ifBlank { request.title } ?: request.title
    val channelName = channel?.channelName.orEmpty().takeIf {
        it.isNotBlank() && !it.equals(programmeTitle, ignoreCase = true)
    }.orEmpty()

    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = SlateSpace.s10),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = SlateSpace.s16),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                if (channel != null && channel.channelNum > 0) {
                    Box(
                        modifier = Modifier
                            .clip(SlateShapes.sm)
                            .background(SlatePlayerColors.SurfaceCard)
                            .border(1.dp, SlatePlayerColors.HairlineCard, SlateShapes.sm)
                            .padding(horizontal = SlateSpace.s8, vertical = SlateSpace.s3),
                    ) {
                        Text(
                            text = "CH %03d".format(Locale.US, channel.channelNum),
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            color = SlatePlayerColors.InkPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.05.em,
                        )
                    }
                }
                if (channelName.isNotBlank()) {
                    Text(
                        text = channelName,
                        color = SlatePlayerColors.InkSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "·",
                        color = SlatePlayerColors.InkMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = programmeTitle,
                    color = SlatePlayerColors.InkPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
            ) {
                if (!channel?.remainingLabel.isNullOrBlank()) {
                    Text(
                        text = channel?.remainingLabel.orEmpty(),
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        color = SlatePlayerColors.InkPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                if (!channel?.nextTitle.isNullOrBlank()) {
                    Text(
                        text = "UP NEXT · ${channel?.nextTitle}",
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        color = SlatePlayerColors.InkSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 280.dp),
                    )
                }
            }
        }

        // Flush live progress bar along bottom edge
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(SlatePlayerColors.HairlineCard),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(if (progress > 0f) progress else 1f)
                    .fillMaxHeight()
                    .background(SlatePlayerColors.StateLive),
            )
        }
    }
}

@Composable
internal fun VodSeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedPositionMs: Long,
    isFocused: Boolean,
    onFocusChanged: (Boolean) -> Unit,
) {
    val hasValidDuration = durationMs > 0L
    val playedFraction = if (hasValidDuration) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedFraction = if (hasValidDuration) {
        (bufferedPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val remainingMs = if (hasValidDuration) (durationMs - positionMs).coerceAtLeast(0L) else 0L
    val reducedMotion = SlateTheme.isReducedMotion

    val hintAlpha by animateFloatAsState(
        targetValue = if (isFocused) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(150),
        label = "seekHintAlpha",
    )

    // Fixed geometry container: padding and height NEVER change on focus (zero layout shift).
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SlateShapes.md)
            .background(
                if (isFocused) {
                    SlatePlayerColors.SurfaceRail.copy(alpha = 0.60f)
                } else {
                    Color.Transparent
                },
            )
            .archivalFocusBorder(
                isFocused = isFocused,
                cornerRadius = SlateRadius.md,
                unfocusedColor = Color.Transparent,
                focusedColor = SlatePlayerColors.InkPrimary,
            )
            .onFocusChanged { onFocusChanged(it.isFocused) }
            .focusable()
            .padding(horizontal = SlateSpace.s12, vertical = SlateSpace.s10),
    ) {
        // Fixed 16.dp tall track Box — thumb and focus track thickness draw without shifting layout.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val trackHeightPx = (if (isFocused) 6.dp else 4.dp).toPx()
                val trackTop = (size.height - trackHeightPx) / 2f
                val cornerPx = trackHeightPx / 2f
                val trackCorner = CornerRadius(cornerPx, cornerPx)

                // Base track
                drawRoundRect(
                    color = SlatePlayerColors.HairlineCard,
                    topLeft = Offset(0f, trackTop),
                    size = Size(size.width, trackHeightPx),
                    cornerRadius = trackCorner,
                )

                // Buffered track
                val bufferedWidth = (size.width * bufferedFraction).coerceIn(0f, size.width)
                if (bufferedWidth > 0f) {
                    drawRoundRect(
                        color = SlatePlayerColors.BufferedTrack,
                        topLeft = Offset(0f, trackTop),
                        size = Size(bufferedWidth, trackHeightPx),
                        cornerRadius = trackCorner,
                    )
                }

                // Played track
                val playedWidth = (size.width * playedFraction).coerceIn(0f, size.width)
                if (playedWidth > 0f) {
                    drawRoundRect(
                        color = SlatePlayerColors.InkPrimary,
                        topLeft = Offset(0f, trackTop),
                        size = Size(playedWidth, trackHeightPx),
                        cornerRadius = trackCorner,
                    )
                }

                // Crisp circular bone-white thumb
                val thumbRadius = (if (isFocused) 6.5.dp else 4.dp).toPx()
                val thumbX = playedWidth.coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius))
                drawCircle(
                    color = SlatePlayerColors.InkPrimary,
                    radius = thumbRadius,
                    center = Offset(thumbX, size.height / 2f),
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatTimecode(positionMs),
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = SlatePlayerColors.InkPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "◄ / ► Seek 10s",
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = SlatePlayerColors.InkMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.graphicsLayer { alpha = hintAlpha },
            )
            Text(
                text = if (durationMs > 0L) {
                    "-${formatTimecode(remainingMs)}  /  ${formatTimecode(durationMs)}"
                } else {
                    "--:--"
                },
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = SlatePlayerColors.InkSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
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

@Composable
internal fun LiveBadgePill() {
    Row(
        modifier = Modifier
            .clip(SlateShapes.sm)
            .background(SlatePlayerColors.SurfaceRail)
            .border(1.dp, SlatePlayerColors.HairlineCard, SlateShapes.sm)
            .padding(horizontal = SlateSpace.s10, vertical = SlateSpace.s5),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(SlatePlayerColors.StateLive),
        )
        Text(
            text = "LIVE",
            color = SlatePlayerColors.StateLive,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.08.em,
        )
    }
}

@Composable
internal fun ArchivalTechPill(
    text: String,
    textColor: Color = SlatePlayerColors.InkPrimary,
) {
    Box(
        modifier = Modifier
            .clip(SlateShapes.sm)
            .background(SlatePlayerColors.SurfaceRail)
            .border(1.dp, SlatePlayerColors.HairlineCard, SlateShapes.sm)
            .padding(horizontal = SlateSpace.s10, vertical = SlateSpace.s5),
    ) {
        Text(
            text = text.uppercase(Locale.US),
            style = TextStyle(fontFeatureSettings = "tnum"),
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.06.em,
            maxLines = 1,
        )
    }
}

@Composable
internal fun StatusBadgePill(
    text: String,
    showSpinner: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(SlateShapes.md)
            .background(SlatePlayerColors.SurfaceRail.copy(alpha = 0.94f))
            .border(1.dp, SlatePlayerColors.HairlineCard, SlateShapes.md)
            .padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
    ) {
        if (showSpinner) {
            CircularProgressIndicator(
                color = SlatePlayerColors.InkPrimary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = text,
            style = TextStyle(fontFeatureSettings = "tnum"),
            color = SlatePlayerColors.InkPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
internal fun SeekFeedbackPill(
    deltaLabel: String,
    positionMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(SlateShapes.md)
            .background(SlatePlayerColors.SurfaceRail.copy(alpha = 0.94f))
            .border(1.dp, SlatePlayerColors.HairlineCard, SlateShapes.md)
            .padding(horizontal = SlateSpace.s18, vertical = SlateSpace.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        Text(
            text = deltaLabel,
            style = TextStyle(fontFeatureSettings = "tnum"),
            color = SlatePlayerColors.InkPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        if (durationMs > 0L) {
            Text(
                text = "${formatTimecode(positionMs)} / ${formatTimecode(durationMs)}",
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = SlatePlayerColors.InkSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun VodHandoffToastPill(
    onFocusChanged: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    val reducedMotion = SlateTheme.isReducedMotion
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.03f else 1f,
        animationSpec = if (reducedMotion) snap() else tween(150),
        label = "vodHandoffScale",
    )

    Row(
        modifier = modifier
            .height(42.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(SlateShapes.md)
            .background(
                if (isFocused) SlatePlayerColors.SurfaceElevated else SlatePlayerColors.SurfaceRail.copy(alpha = 0.96f),
            )
            .archivalFocusBorder(
                isFocused = isFocused,
                cornerRadius = SlateRadius.md,
                unfocusedColor = SlatePlayerColors.HairlineCard,
                focusedColor = SlatePlayerColors.InkPrimary,
            )
            .onFocusChanged {
                isFocused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            .clickable(onClick = onClick)
            .padding(horizontal = SlateSpace.s16),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        Icon(
            imageVector = Icons.Rounded.Replay,
            contentDescription = "Watch from Beginning (VOD)",
            tint = SlatePlayerColors.InkPrimary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "Watch from Beginning (VOD)",
            color = SlatePlayerColors.InkPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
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

internal fun formatTimecode(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1_000L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
    } else {
        "%02d:%02d".format(Locale.US, minutes, seconds)
    }
}

private fun formatWallClock(): String {
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
}
