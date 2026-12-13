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

// Side drawer for source, audio and subtitle selection.

@Composable
internal fun PlayerSideDrawer(
    drawer: PlayerDrawer,
    request: PlaybackRequest,
    uiState: PlayerUiState,
    firstItemFocusRequester: FocusRequester,
    onSelectSource: (Int) -> Unit,
    onSelectAudio: (groupIndex: Int, trackIndex: Int) -> Unit,
    onSelectSubtitle: (groupIndex: Int, trackIndex: Int) -> Unit,
    onDisableSubtitles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(380.dp)
            .fillMaxHeight()
            .clip(SlateShapes.lg)
            .background(SlatePlayerColors.SurfaceRail)
            .border(1.dp, SlatePlayerColors.HairlineCard, SlateShapes.lg)
            .padding(SlateSpace.s20),
    ) {
        Text(
            text = drawer.title,
            color = SlatePlayerColors.InkPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Press Back to close",
            color = SlatePlayerColors.InkMuted,
            fontSize = 12.sp,
        )
        Spacer(modifier = Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(SlatePlayerColors.HairlineSubtle),
        )
        Spacer(modifier = Modifier.height(12.dp))

        when (drawer) {
            PlayerDrawer.SOURCES -> {
                if (request.sources.isEmpty()) {
                    DrawerEmptyText("No sources available", firstItemFocusRequester)
                } else {
                    val focusTargetIdx = uiState.activeSourceIndex.takeIf { it in request.sources.indices } ?: 0
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(request.sources) { index, source ->
                            val isSelected = index == uiState.activeSourceIndex
                            val subtitle = listOf(source.qualityLabel, source.languageTag, if (source.isCam) "CAM" else "")
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                            DrawerOptionRow(
                                title = source.label,
                                subtitle = subtitle,
                                isSelected = isSelected,
                                modifier = if (index == focusTargetIdx) {
                                    Modifier.focusRequester(firstItemFocusRequester)
                                } else {
                                    Modifier
                                },
                                onClick = { onSelectSource(index) },
                            )
                        }
                    }
                }
            }
            PlayerDrawer.AUDIO -> {
                if (uiState.audioTracks.isEmpty()) {
                    DrawerEmptyText("No selectable audio tracks detected", firstItemFocusRequester)
                } else {
                    val focusTargetIdx = uiState.audioTracks.indexOfFirst { it.isSelected }.takeIf { it >= 0 } ?: 0
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(uiState.audioTracks) { index, track ->
                            DrawerOptionRow(
                                title = track.label,
                                subtitle = if (track.isSupported) "" else "Unsupported codec",
                                isSelected = track.isSelected,
                                modifier = if (index == focusTargetIdx) {
                                    Modifier.focusRequester(firstItemFocusRequester)
                                } else {
                                    Modifier
                                },
                                onClick = { onSelectAudio(track.groupIndex, track.trackIndex) },
                            )
                        }
                    }
                }
            }
            PlayerDrawer.SUBTITLES -> {
                val noneSelected = !uiState.subtitlesEnabled || uiState.subtitleTracks.none { it.isSelected }
                val selectedSubIdx = uiState.subtitleTracks.indexOfFirst { uiState.subtitlesEnabled && it.isSelected }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item {
                        DrawerOptionRow(
                            title = "Off",
                            subtitle = "Disable subtitles",
                            isSelected = noneSelected,
                            modifier = if (noneSelected || selectedSubIdx < 0) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            },
                            onClick = onDisableSubtitles,
                        )
                    }
                    itemsIndexed(uiState.subtitleTracks) { index, track ->
                        DrawerOptionRow(
                            title = track.label,
                            subtitle = if (track.isSupported) "" else "Unsupported format",
                            isSelected = uiState.subtitlesEnabled && track.isSelected,
                            modifier = if (!noneSelected && index == selectedSubIdx) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            },
                            onClick = { onSelectSubtitle(track.groupIndex, track.trackIndex) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DrawerOptionRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(SlateShapes.md)
            .background(
                when {
                    isFocused -> SlatePlayerColors.SurfaceElevated
                    isSelected -> SlatePlayerColors.SurfaceCard
                    else -> SlatePlayerColors.SurfaceRail
                },
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) SlatePlayerColors.InkPrimary else SlatePlayerColors.HairlineCard,
                shape = SlateShapes.md,
            )
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = SlateSpace.s10)) {
            Text(
                text = title,
                color = SlatePlayerColors.InkPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    color = SlatePlayerColors.InkSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Selected",
                tint = SlatePlayerColors.InkPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun DrawerEmptyText(
    message: String,
    focusRequester: FocusRequester,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .focusable()
            .padding(vertical = SlateSpace.s12),
    ) {
        Text(
            text = message,
            color = SlatePlayerColors.InkSecondary,
            fontSize = 14.sp,
        )
    }
}
