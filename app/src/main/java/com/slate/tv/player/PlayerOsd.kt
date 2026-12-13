package com.slate.tv.player

import android.view.KeyEvent as AndroidKeyEvent
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

// On-screen display: top/bottom bars, seek bar, live strip, status pills, up-next card.

@Composable
internal fun PlayerTopBar(
    request: PlaybackRequest,
    uiState: PlayerUiState,
    modifier: Modifier = Modifier,
) {
    val resolvedSubtitle = remember(request) {
        if (request.subtitle.isNotBlank()) {
            request.subtitle
        } else {
            request.liveChannel?.nowTitle.orEmpty()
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
                lineHeight = 34.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.02).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (resolvedSubtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = resolvedSubtitle,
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
            if (request.mediaType == MediaType.LIVE_TV) {
                LiveBadgePill()
            }
            if (uiState.videoQualityLabel.isNotBlank()) {
                ArchivalTechPill(text = uiState.videoQualityLabel)
            }
            if (uiState.activeSourceLabel.isNotBlank() && request.sources.size > 1) {
                ArchivalTechPill(
                    text = uiState.activeSourceLabel,
                    textColor = SlatePlayerColors.InkSecondary,
                )
            }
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
    onTogglePlayPause: () -> Unit,
    onSeekDelta: (Long) -> Unit,
    onZapChannel: ((Int) -> Unit)?,
    onOpenDrawer: (PlayerDrawer) -> Unit,
    onPlayNextEpisode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        if (request.mediaType == MediaType.LIVE_TV) {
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

        Spacer(modifier = Modifier.height(16.dp))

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

            if (request.mediaType != MediaType.LIVE_TV) {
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

            if (request.sources.isNotEmpty()) {
                OsdActionButton(
                    label = if (request.sources.size > 1) "Sources (${request.sources.size})" else "Source",
                    icon = Icons.Rounded.Layers,
                    onClick = { onOpenDrawer(PlayerDrawer.SOURCES) },
                )
            }

            OsdActionButton(
                label = "Audio",
                icon = Icons.Rounded.Audiotrack,
                onClick = { onOpenDrawer(PlayerDrawer.AUDIO) },
            )

            OsdActionButton(
                label = "Subtitles",
                icon = Icons.Rounded.ClosedCaption,
                onClick = { onOpenDrawer(PlayerDrawer.SUBTITLES) },
            )

            if (request.nextEpisode != null) {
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
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val nowText = buildString {
                if (channel != null && channel.channelNum > 0) {
                    append("CH ${channel.channelNum} · ")
                }
                append(channel?.nowTitle?.ifBlank { request.title } ?: request.title)
            }
            Text(
                text = nowText,
                color = SlatePlayerColors.InkPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = SlateSpace.s16),
            )

            val rightMeta = buildString {
                if (!channel?.remainingLabel.isNullOrBlank()) {
                    append(channel?.remainingLabel)
                }
                if (!channel?.nextTitle.isNullOrBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append("Next: ${channel?.nextTitle}")
                }
            }
            if (rightMeta.isNotEmpty()) {
                Text(
                    text = rightMeta,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    color = SlatePlayerColors.InkSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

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
    val safeDuration = durationMs.coerceAtLeast(1L)
    val playedFraction = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val bufferedFraction = (bufferedPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SlateShapes.md)
            .then(
                if (isFocused) {
                    Modifier
                        .background(SlatePlayerColors.SurfaceRail.copy(alpha = 0.72f))
                        .border(2.dp, SlatePlayerColors.InkPrimary, SlateShapes.md)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = SlateSpace.s10, vertical = SlateSpace.s8)
            .onFocusChanged { onFocusChanged(it.isFocused) }
            .focusable(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isFocused) 6.dp else 4.dp)
                .clip(SlateShapes.xsPlus)
                .background(SlatePlayerColors.HairlineCard),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(bufferedFraction)
                    .fillMaxHeight()
                    .background(SlatePlayerColors.BufferedTrack),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(playedFraction)
                    .fillMaxHeight()
                    .background(SlatePlayerColors.InkPrimary),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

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
                fontWeight = FontWeight.Medium,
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
) {
    var isFocused by remember { mutableStateOf(false) }

    val containerColor = when {
        isFocused && isPrimary -> SlatePlayerColors.CtaPrimaryBg
        isFocused -> SlatePlayerColors.SurfaceElevated
        isPrimary -> SlatePlayerColors.SurfaceElevated
        else -> SlatePlayerColors.SurfaceRail
    }
    val contentColor = if (isFocused && isPrimary) {
        SlatePlayerColors.CtaPrimaryInk
    } else {
        SlatePlayerColors.InkPrimary
    }
    val borderColor = if (isFocused) SlatePlayerColors.InkPrimary else SlatePlayerColors.HairlineCard
    val borderWidth = if (isFocused) 2.dp else 1.dp

    Row(
        modifier = modifier
            .height(42.dp)
            .clip(SlateShapes.md)
            .background(containerColor)
            .border(borderWidth, borderColor, SlateShapes.md)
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
            letterSpacing = 0.08.sp,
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
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.06.sp,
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
internal fun NextEpisodeCard(
    nextEpisode: EpisodeModel,
    countdownSec: Int,
    onFocusChanged: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .width(340.dp)
            .clip(SlateShapes.lg)
            .background(SlatePlayerColors.SurfaceRail.copy(alpha = 0.96f))
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) SlatePlayerColors.InkPrimary else SlatePlayerColors.HairlineCard,
                shape = SlateShapes.lg,
            )
            .padding(SlateSpace.s16),
    ) {
        Text(
            text = "UP NEXT · ${countdownSec}S",
            style = TextStyle(fontFeatureSettings = "tnum"),
            color = SlatePlayerColors.InkMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.08.sp,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "S%02dE%02d · %s".format(
                nextEpisode.seasonNumber,
                nextEpisode.episodeNumber,
                nextEpisode.title,
            ),
            color = SlatePlayerColors.InkPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(SlateShapes.md)
                .background(SlatePlayerColors.CtaPrimaryBg)
                .border(
                    width = if (isFocused) 2.dp else 0.dp,
                    color = SlatePlayerColors.InkPrimary,
                    shape = SlateShapes.md,
                )
                .onFocusChanged {
                    isFocused = it.isFocused
                    onFocusChanged(it.isFocused)
                }
                .clickable(onClick = onClick)
                .padding(horizontal = SlateSpace.s14),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.SkipNext,
                contentDescription = "Play Next Episode",
                tint = SlatePlayerColors.CtaPrimaryInk,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Play Next",
                color = SlatePlayerColors.CtaPrimaryInk,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
internal fun PlaybackErrorOverlay(
    message: String,
    hasMultipleSources: Boolean,
    retryFocusRequester: FocusRequester,
    onRetry: () -> Unit,
    onOpenSources: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(min = 380.dp, max = 520.dp)
            .clip(SlateShapes.lg)
            .background(SlatePlayerColors.SurfaceRail)
            .border(1.dp, SlatePlayerColors.HairlineCard, SlateShapes.lg)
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
