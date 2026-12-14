package com.slate.tv.player

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.slate.tv.data.remote.ExternalSubtitleResult
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateRadius
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import java.util.Locale

// TiviMate-inspired matte side drawer for Source, Audio, and Subtitles + OpenSubtitles selection.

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
    onSearchOpenSubtitles: () -> Unit,
    onSelectExternalSubtitle: (ExternalSubtitleResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val headerCue = when (drawer) {
        PlayerDrawer.SOURCES -> "${request.sources.size} available"
        PlayerDrawer.AUDIO -> {
            val count = uiState.audioTracks.size
            if (count == 1) "1 track" else "$count tracks"
        }
        PlayerDrawer.SUBTITLES -> when {
            !uiState.activeExternalSubtitleLabel.isNullOrBlank() && uiState.subtitlesEnabled -> "External active"
            uiState.subtitlesEnabled && uiState.subtitleTracks.any { it.isSelected } -> "Active"
            else -> "Off"
        }
    }

    Column(
        modifier = modifier
            .width(396.dp)
            .fillMaxHeight()
            .clip(SlateShapes.lg)
            .background(SlatePlayerColors.SurfaceRail)
            .border(1.dp, SlatePlayerColors.HairlineRail, SlateShapes.lg)
            .trapFocus()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (keyEvent.nativeKeyEvent.keyCode) {
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT,
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
            .padding(SlateSpace.s20),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = drawer.title,
                color = SlatePlayerColors.InkPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.015).em,
            )
            Text(
                text = headerCue,
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = SlatePlayerColors.InkMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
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
                        modifier = Modifier
                            .fillMaxSize()
                            .focusGroup(),
                    ) {
                        itemsIndexed(
                            items = request.sources,
                            key = { index, source -> "source_${source.sourceId}_$index" },
                        ) { index, source ->
                            val isSelected = index == uiState.activeSourceIndex
                            val isFailed = isSelected && !uiState.errorMessage.isNullOrBlank()
                            val badges = buildList {
                                if (source.qualityLabel.isNotBlank()) add(DrawerBadge(source.qualityLabel))
                                if (source.languageTag.isNotBlank()) add(DrawerBadge(source.languageTag))
                                if (source.isCam) add(DrawerBadge("CAM", textColor = SlatePlayerColors.InkMuted))
                                if (isFailed) add(DrawerBadge("FAILED", textColor = SlatePlayerColors.StateLive))
                            }
                            DrawerOptionRow(
                                title = source.label,
                                subtitle = if (isFailed) "Stream error — select another source" else "",
                                badges = badges,
                                isSelected = isSelected && !isFailed,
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
                        modifier = Modifier
                            .fillMaxSize()
                            .focusGroup(),
                    ) {
                        itemsIndexed(
                            items = uiState.audioTracks,
                            key = { index, track -> "audio_${track.groupIndex}_${track.trackIndex}_$index" },
                        ) { index, track ->
                            val badges = buildList {
                                if (track.language.isNotBlank()) add(DrawerBadge(track.language))
                                formatChannels(track.channels)?.let { add(DrawerBadge(it)) }
                                if (track.codec.isNotBlank()) add(DrawerBadge(track.codec, SlatePlayerColors.InkSecondary))
                            }
                            DrawerOptionRow(
                                title = track.label,
                                subtitle = if (track.isSupported) "" else "Unsupported codec",
                                badges = badges,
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
                val activeExternal = uiState.activeExternalSubtitleLabel
                val hasActiveExternal = uiState.subtitlesEnabled && !activeExternal.isNullOrBlank()
                val selectedEmbeddedIdx = if (uiState.subtitlesEnabled && !hasActiveExternal) {
                    uiState.subtitleTracks.indexOfFirst { it.isSelected }
                } else {
                    -1
                }
                val selectedExternalIdx = if (hasActiveExternal) {
                    uiState.externalSubtitles.indexOfFirst { matchesActiveExternalSubtitle(it, activeExternal) }
                } else {
                    -1
                }
                val noneSelected = !uiState.subtitlesEnabled || (selectedEmbeddedIdx < 0 && !hasActiveExternal)
                val focusOnOff = noneSelected || (selectedEmbeddedIdx < 0 && selectedExternalIdx < 0)

                val searchButtonFocusRequester = remember { FocusRequester() }
                val firstExternalResultFocusRequester = remember { FocusRequester() }
                var awaitSearchCompletion by remember { mutableStateOf(false) }

                LaunchedEffect(uiState.isSearchingSubtitles, uiState.externalSubtitles.size, uiState.subtitleSearchError) {
                    if (uiState.isSearchingSubtitles) {
                        awaitSearchCompletion = true
                    } else if (awaitSearchCompletion) {
                        awaitSearchCompletion = false
                        val target = if (uiState.externalSubtitles.isNotEmpty()) {
                            firstExternalResultFocusRequester
                        } else {
                            searchButtonFocusRequester
                        }
                        repeat(8) {
                            withFrameNanos { }
                            if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
                        }
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                    modifier = Modifier
                        .fillMaxSize()
                        .focusGroup(),
                ) {
                    item(key = "sub_off") {
                        DrawerOptionRow(
                            title = "Off",
                            subtitle = "",
                            isSelected = noneSelected,
                            modifier = if (focusOnOff) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            },
                            onClick = onDisableSubtitles,
                        )
                    }

                    if (request.mediaType != MediaType.LIVE_TV) {
                        item(key = "sub_os_search") {
                            DrawerSearchButton(
                                label = if (uiState.externalSubtitles.isEmpty()) {
                                    "Search OpenSubtitles"
                                } else {
                                    "Search OpenSubtitles Again"
                                },
                                isSearching = uiState.isSearchingSubtitles,
                                modifier = Modifier.focusRequester(searchButtonFocusRequester),
                                onClick = onSearchOpenSubtitles,
                            )
                        }

                        if (uiState.isSearchingSubtitles) {
                            item(key = "sub_os_loading") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(SlateShapes.md)
                                        .background(SlatePlayerColors.SurfaceCard)
                                        .border(1.dp, SlatePlayerColors.HairlineSubtle, SlateShapes.md)
                                        .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s12),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
                                ) {
                                    CircularProgressIndicator(
                                        color = SlatePlayerColors.InkPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "Searching OpenSubtitles…",
                                        color = SlatePlayerColors.InkSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }

                        val searchErr = uiState.subtitleSearchError
                        if (!searchErr.isNullOrBlank() && !uiState.isSearchingSubtitles) {
                            item(key = "sub_os_error") {
                                val isNoResults = searchErr.contains("No subtitles", ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(SlateShapes.md)
                                        .background(SlatePlayerColors.SurfaceCard)
                                        .border(1.dp, SlatePlayerColors.HairlineSubtle, SlateShapes.md)
                                        .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s12),
                                ) {
                                    Text(
                                        text = searchErr,
                                        color = if (isNoResults) SlatePlayerColors.InkSecondary else SlatePlayerColors.StateLive,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }

                        if (uiState.externalSubtitles.isNotEmpty()) {
                            item(key = "sub_os_divider") {
                                Column(modifier = Modifier.fillMaxWidth().padding(top = SlateSpace.s6)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "OPENSUBTITLES",
                                            color = SlatePlayerColors.InkSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            letterSpacing = 0.08.em,
                                        )
                                        Text(
                                            text = if (uiState.externalSubtitles.size == 1) {
                                                "1 result"
                                            } else {
                                                "${uiState.externalSubtitles.size} results"
                                            },
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            color = SlatePlayerColors.InkMuted,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }

                            itemsIndexed(
                                items = uiState.externalSubtitles,
                                key = { _, result -> "sub_os_${result.fileId}" },
                            ) { index, result ->
                                val isSelected = index == selectedExternalIdx
                                val displayTitle = result.releaseName.ifBlank { result.fileName }
                                val badges = buildList {
                                    add(DrawerBadge(result.language.ifBlank { "EN" }.uppercase(Locale.US)))
                                    add(DrawerBadge(formatDownloads(result.downloadCount), SlatePlayerColors.InkSecondary))
                                    if (result.hearingImpaired) {
                                        add(DrawerBadge("HI", SlatePlayerColors.InkMuted))
                                    }
                                }
                                val rowModifier = Modifier
                                    .then(
                                        if (index == 0) {
                                            Modifier.focusRequester(firstExternalResultFocusRequester)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .then(
                                        if (!focusOnOff && selectedEmbeddedIdx < 0 && index == selectedExternalIdx) {
                                            Modifier.focusRequester(firstItemFocusRequester)
                                        } else {
                                            Modifier
                                        },
                                    )
                                DrawerOptionRow(
                                    title = displayTitle,
                                    subtitle = "",
                                    badges = badges,
                                    isSelected = isSelected,
                                    modifier = rowModifier,
                                    onClick = { onSelectExternalSubtitle(result) },
                                )
                            }
                        }
                    }

                    itemsIndexed(
                        items = uiState.subtitleTracks,
                        key = { index, track -> "sub_emb_${track.groupIndex}_${track.trackIndex}_$index" },
                    ) { index, track ->
                        val badges = buildList {
                            if (track.language.isNotBlank() && !track.label.equals(track.language, ignoreCase = true)) {
                                add(DrawerBadge(track.language))
                            }
                            if (track.codec.isNotBlank()) add(DrawerBadge(track.codec, SlatePlayerColors.InkSecondary))
                        }
                        DrawerOptionRow(
                            title = track.label,
                            subtitle = if (track.isSupported) "" else "Unsupported format",
                            badges = badges,
                            isSelected = index == selectedEmbeddedIdx,
                            modifier = if (!focusOnOff && index == selectedEmbeddedIdx) {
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

private data class DrawerBadge(
    val text: String,
    val textColor: Color = SlatePlayerColors.InkPrimary,
)

@Composable
private fun DrawerOptionRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badges: List<DrawerBadge> = emptyList(),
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
            .archivalFocusBorder(
                isFocused = isFocused,
                cornerRadius = SlateRadius.md,
                unfocusedColor = if (isSelected) SlatePlayerColors.HairlineRail else SlatePlayerColors.HairlineCard,
                focusedColor = SlatePlayerColors.InkPrimary,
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
            if (badges.isNotEmpty()) {
                Spacer(modifier = Modifier.height(5.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(SlateSpace.s6),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    badges.forEach { badge ->
                        Box(
                            modifier = Modifier
                                .clip(SlateShapes.sm)
                                .background(SlatePlayerColors.Canvas.copy(alpha = 0.72f))
                                .border(1.dp, SlatePlayerColors.HairlineSubtle, SlateShapes.sm)
                                .padding(horizontal = SlateSpace.s6, vertical = SlateSpace.s2),
                        ) {
                            Text(
                                text = badge.text.uppercase(Locale.US),
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                color = badge.textColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.05.em,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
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
private fun DrawerSearchButton(
    label: String,
    isSearching: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }

    val containerColor = when {
        isFocused -> SlatePlayerColors.CtaPrimaryBg
        else -> SlatePlayerColors.SurfaceElevated
    }
    val contentColor = if (isFocused) {
        SlatePlayerColors.CtaPrimaryInk
    } else {
        SlatePlayerColors.InkPrimary
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(SlateShapes.md)
            .background(containerColor)
            .archivalFocusBorder(
                isFocused = isFocused,
                cornerRadius = SlateRadius.md,
                unfocusedColor = SlatePlayerColors.HairlineRail,
                focusedColor = SlatePlayerColors.InkPrimary,
            )
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = { if (!isSearching) onClick() })
            .padding(horizontal = SlateSpace.s14),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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

private fun formatChannels(channels: Int): String? = when (channels) {
    1 -> "1.0"
    2 -> "2.0"
    6 -> "5.1"
    8 -> "7.1"
    in 3..5, 7 -> "${channels}CH"
    else -> null
}

private fun formatDownloads(count: Int): String = when {
    count >= 1_000_000 -> "%.1fM DL".format(Locale.US, count / 1_000_000f)
    count >= 1_000 -> "%.1fK DL".format(Locale.US, count / 1_000f)
    else -> "$count DL"
}

private fun matchesActiveExternalSubtitle(
    result: ExternalSubtitleResult,
    activeLabel: String?,
): Boolean {
    if (activeLabel.isNullOrBlank()) return false
    val candidateName = result.releaseName.ifBlank { result.fileName }
    if (candidateName.isBlank()) return false
    val snippet = candidateName.take(20)
    return activeLabel.contains(snippet, ignoreCase = true) ||
        (result.fileName.isNotBlank() && activeLabel.contains(result.fileName.take(20), ignoreCase = true))
}
