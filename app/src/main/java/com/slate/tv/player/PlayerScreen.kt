package com.slate.tv.player

import android.view.KeyEvent as AndroidKeyEvent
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

internal object SlatePlayerColors {
    val Canvas = Color(0xFF0C0C0E)
    val SurfaceRail = Color(0xFF141417)
    val SurfaceCard = Color(0xFF111114)
    val SurfaceElevated = Color(0xFF1A1A1F)
    val HairlineSubtle = Color(0xFF222228)
    val HairlineCard = Color(0xFF26262C)
    val InkPrimary = Color(0xFFF4F2EC)
    val InkSecondary = Color(0xFF9A9AA2)
    val InkMuted = Color(0xFF868692)
    val CtaPrimaryBg = Color(0xFFF4F2EC)
    val CtaPrimaryInk = Color(0xFF0C0C0E)
    val StateLive = Color(0xFFE5483B)
    val BufferedTrack = Color(0xFF4A4A54)
}

internal enum class PlayerDrawer(val title: String) {
    SOURCES("Sources"),
    AUDIO("Audio Tracks"),
    SUBTITLES("Subtitles"),
}

internal const val OSD_AUTO_HIDE_MS = 4_500L
internal const val PROGRESS_SAVE_INTERVAL_MS = 15_000L
internal const val SEEK_SHORT_MS = 10_000L
internal const val SEEK_LONG_MS = 30_000L

/**
 * Full-screen 10-foot Compose TV player backed by [SlatePlayerManager] and Media3 [PlayerView].
 *
 * Implements SLATE's archival matte OSD (`#0C0C0E` scrims, `#F4F2EC` 2dp solid focus borders,
 * `#E5483B` live indicator), D-pad navigation, quick Source/Audio/Subtitle drawers, Next Episode
 * prompt, periodic VOD progress saving, and synchronous teardown on exit.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    request: PlaybackRequest,
    playerManager: SlatePlayerManager,
    onExit: () -> Unit,
    onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    onPlayNextEpisode: ((EpisodeModel) -> Unit)? = null,
    onZapChannel: ((delta: Int) -> Unit)? = null,
    onLiveWatchObserved: ((channelKey: String, observedQuality: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val uiState by playerManager.uiState.collectAsState()
    val exoPlayer by playerManager.playerFlow.collectAsState()

    val latestState by rememberUpdatedState(uiState)
    val latestRequest by rememberUpdatedState(request)
    val latestOnSave by rememberUpdatedState(onSaveProgress)
    val latestOnExit by rememberUpdatedState(onExit)

    var osdVisible by remember { mutableStateOf(true) }
    var activeDrawer by remember { mutableStateOf<PlayerDrawer?>(null) }
    var interactionTick by remember { mutableLongStateOf(0L) }
    var seekHudLabel by remember { mutableStateOf<String?>(null) }
    var seekHudTick by remember { mutableLongStateOf(0L) }
    var seekBarFocused by remember { mutableStateOf(false) }
    var nextEpisodeCtaFocused by remember { mutableStateOf(false) }

    val canvasFocusRequester = remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val drawerFocusRequester = remember { FocusRequester() }
    val retryFocusRequester = remember { FocusRequester() }

    val view = LocalView.current

    fun bumpInteraction() {
        interactionTick++
    }

    fun performCleanExit() {
        val state = latestState
        val req = latestRequest
        if (req.mediaType != MediaType.LIVE_TV && !req.isCatchUp && state.durationMs > 0L && state.positionMs > 0L) {
            latestOnSave(state.positionMs, state.durationMs)
        }
        playerManager.stopAndRelease()
        latestOnExit()
    }

    // Start playback whenever the target item / episode / channel / initial source changes
    val streamTriggerKey = remember(request) {
        "${request.mediaType}:${request.itemKey}:${request.episodeId}:${request.initialSourceIndex}:${request.liveChannel?.channelKey.orEmpty()}:${request.sources.firstOrNull()?.streamUrl.orEmpty()}"
    }
    LaunchedEffect(streamTriggerKey) {
        activeDrawer = null
        osdVisible = true
        bumpInteraction()
        playerManager.play(request)
    }

    // Keep screen awake during playback and synchronously release on leave
    DisposableEffect(view) {
        val previousKeepScreenOn = view.keepScreenOn
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = previousKeepScreenOn
            val state = latestState
            val req = latestRequest
            if (req.mediaType != MediaType.LIVE_TV && !req.isCatchUp && state.durationMs > 0L && state.positionMs > 0L) {
                latestOnSave(state.positionMs, state.durationMs)
            }
            playerManager.stopAndRelease()
        }
    }

    // Auto-hide OSD after 4.5s of inactivity while playing
    LaunchedEffect(osdVisible, uiState.isPlaying, activeDrawer, uiState.errorMessage, interactionTick) {
        if (osdVisible && uiState.isPlaying && activeDrawer == null && uiState.errorMessage == null) {
            delay(OSD_AUTO_HIDE_MS)
            osdVisible = false
        }
    }

    // Clear transient seek feedback badge after 1.4s
    LaunchedEffect(seekHudTick) {
        if (seekHudLabel != null) {
            delay(1_400L)
            seekHudLabel = null
        }
    }

    // Periodic VOD progress saver every 15s
    LaunchedEffect(request.itemKey, request.episodeId, request.mediaType) {
        if (request.mediaType == MediaType.LIVE_TV || request.isCatchUp) return@LaunchedEffect
        while (isActive) {
            delay(PROGRESS_SAVE_INTERVAL_MS)
            val state = latestState
            if (state.durationMs > 0L && state.positionMs > 0L) {
                latestOnSave(state.positionMs, state.durationMs)
            }
        }
    }

    // Record observed Live TV watch quality once playback settles
    LaunchedEffect(request.liveChannel?.channelKey, uiState.isPlaying, uiState.videoQualityLabel) {
        val channelKey = request.liveChannel?.channelKey
        if (request.mediaType == MediaType.LIVE_TV && channelKey != null && uiState.isPlaying) {
            if (uiState.videoQualityLabel.isNotBlank()) {
                onLiveWatchObserved?.invoke(channelKey, uiState.videoQualityLabel)
            } else {
                delay(2_000L)
                onLiveWatchObserved?.invoke(channelKey, latestState.videoQualityLabel)
            }
        }
    }

    // Auto-advance to next episode when current episode finishes
    LaunchedEffect(uiState.episodeEnded, request.nextEpisode?.episodeId) {
        val next = request.nextEpisode
        if (uiState.episodeEnded && next != null && onPlayNextEpisode != null) {
            if (latestState.durationMs > 0L) {
                latestOnSave(latestState.durationMs, latestState.durationMs)
            }
            onPlayNextEpisode(next)
        }
    }

    // Route focus predictably across Drawer / Error / OSD / Root canvas
    LaunchedEffect(osdVisible, activeDrawer, uiState.errorMessage) {
        withFrameNanos { }
        when {
            activeDrawer != null -> runCatching { drawerFocusRequester.requestFocus() }
            uiState.errorMessage != null -> runCatching { retryFocusRequester.requestFocus() }
            osdVisible -> runCatching { playPauseFocusRequester.requestFocus() }
            else -> runCatching { canvasFocusRequester.requestFocus() }
        }
    }

    // Back: drawer -> hide OSD -> stop & exit cleanly
    BackHandler(enabled = true) {
        when {
            activeDrawer != null -> {
                activeDrawer = null
                bumpInteraction()
            }
            osdVisible && uiState.errorMessage == null -> {
                osdVisible = false
            }
            else -> {
                performCleanExit()
            }
        }
    }

    fun triggerSeek(deltaMs: Long) {
        if (request.mediaType == MediaType.LIVE_TV) return
        playerManager.seekBy(deltaMs)
        val sec = (deltaMs / 1_000L).toInt()
        seekHudLabel = if (sec >= 0) "+${sec}s" else "${sec}s"
        seekHudTick++
        bumpInteraction()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SlatePlayerColors.Canvas)
            .focusRequester(canvasFocusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val native = keyEvent.nativeKeyEvent
                val keyCode = native.keyCode
                val repeat = native.repeatCount

                when (keyCode) {
                    AndroidKeyEvent.KEYCODE_CHANNEL_UP -> {
                        if (request.mediaType == MediaType.LIVE_TV && onZapChannel != null) {
                            onZapChannel(+1)
                            true
                        } else false
                    }
                    AndroidKeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        if (request.mediaType == MediaType.LIVE_TV && onZapChannel != null) {
                            onZapChannel(-1)
                            true
                        } else false
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    AndroidKeyEvent.KEYCODE_SPACE -> {
                        playerManager.togglePlayPause()
                        osdVisible = true
                        bumpInteraction()
                        true
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> {
                        if (!uiState.isPlaying) playerManager.togglePlayPause()
                        osdVisible = true
                        bumpInteraction()
                        true
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        if (uiState.isPlaying) playerManager.togglePlayPause()
                        osdVisible = true
                        bumpInteraction()
                        true
                    }
                    else -> {
                        if (uiState.errorMessage != null) {
                            return@onPreviewKeyEvent false
                        }
                        if (activeDrawer != null) {
                            bumpInteraction()
                            return@onPreviewKeyEvent false
                        }
                        if (osdVisible) {
                            bumpInteraction()
                            if (seekBarFocused && request.mediaType != MediaType.LIVE_TV) {
                                when (keyCode) {
                                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                                        if (repeat == 0) triggerSeek(-SEEK_SHORT_MS)
                                        else if (repeat % 4 == 1) triggerSeek(-SEEK_LONG_MS)
                                        return@onPreviewKeyEvent true
                                    }
                                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                                        if (repeat == 0) triggerSeek(+SEEK_SHORT_MS)
                                        else if (repeat % 4 == 1) triggerSeek(+SEEK_LONG_MS)
                                        return@onPreviewKeyEvent true
                                    }
                                }
                            }
                            return@onPreviewKeyEvent false
                        }

                        // OSD is hidden & no drawer open
                        when (keyCode) {
                            AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                            AndroidKeyEvent.KEYCODE_ENTER,
                            AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                if (nextEpisodeCtaFocused && uiState.showNextEpisodePrompt && request.nextEpisode != null) {
                                    false
                                } else {
                                    osdVisible = true
                                    bumpInteraction()
                                    true
                                }
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                                if (request.mediaType != MediaType.LIVE_TV) {
                                    if (repeat == 0) triggerSeek(-SEEK_SHORT_MS)
                                    else if (repeat % 4 == 1) triggerSeek(-SEEK_LONG_MS)
                                } else {
                                    osdVisible = true
                                    bumpInteraction()
                                }
                                true
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                                if (request.mediaType != MediaType.LIVE_TV) {
                                    if (repeat == 0) triggerSeek(+SEEK_SHORT_MS)
                                    else if (repeat % 4 == 1) triggerSeek(+SEEK_LONG_MS)
                                } else {
                                    osdVisible = true
                                    bumpInteraction()
                                }
                                true
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                                if (request.mediaType == MediaType.LIVE_TV && onZapChannel != null) {
                                    onZapChannel(+1)
                                } else {
                                    osdVisible = true
                                    bumpInteraction()
                                }
                                true
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                                if (request.mediaType == MediaType.LIVE_TV && onZapChannel != null) {
                                    onZapChannel(-1)
                                } else {
                                    osdVisible = true
                                    activeDrawer = when {
                                        request.sources.size > 1 -> PlayerDrawer.SOURCES
                                        uiState.audioTracks.isNotEmpty() -> PlayerDrawer.AUDIO
                                        else -> PlayerDrawer.SUBTITLES
                                    }
                                    bumpInteraction()
                                }
                                true
                            }
                            else -> false
                        }
                    }
                }
            },
    ) {
        // Media3 Video Surface (controller disabled; SLATE owns 10-foot OSD)
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setKeepContentOnPlayerReset(false)
                    setShutterBackgroundColor(android.graphics.Color.parseColor("#0C0C0E"))
                    isFocusable = false
                    isFocusableInTouchMode = false
                    player = exoPlayer
                }
            },
            update = { playerView ->
                if (playerView.player !== exoPlayer) {
                    playerView.player = exoPlayer
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // OSD Scrims + Top/Bottom Bars
        AnimatedVisibility(
            visible = osdVisible && uiState.errorMessage == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(176.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    SlatePlayerColors.Canvas.copy(alpha = 0.90f),
                                    SlatePlayerColors.Canvas.copy(alpha = 0.45f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )

                // Bottom scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(248.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    SlatePlayerColors.Canvas.copy(alpha = 0.55f),
                                    SlatePlayerColors.Canvas.copy(alpha = 0.94f),
                                ),
                            ),
                        ),
                )

                PlayerTopBar(
                    request = request,
                    uiState = uiState,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(horizontal = SlateSpace.s44, vertical = 30.dp),
                )

                PlayerBottomBar(
                    request = request,
                    uiState = uiState,
                    seekBarFocused = seekBarFocused,
                    onSeekBarFocusChanged = { seekBarFocused = it },
                    playPauseFocusRequester = playPauseFocusRequester,
                    onTogglePlayPause = {
                        playerManager.togglePlayPause()
                        bumpInteraction()
                    },
                    onSeekDelta = { delta -> triggerSeek(delta) },
                    onZapChannel = onZapChannel,
                    onOpenDrawer = { drawer ->
                        activeDrawer = drawer
                        bumpInteraction()
                    },
                    onPlayNextEpisode = {
                        val next = request.nextEpisode
                        if (next != null) {
                            if (uiState.durationMs > 0L) {
                                onSaveProgress(uiState.positionMs, uiState.durationMs)
                            }
                            onPlayNextEpisode?.invoke(next)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = SlateSpace.s44, vertical = 30.dp),
                )
            }
        }

        // Transient status pill (e.g. "Reconnecting (1/3)...", "Switched to backup source")
        val statusText = uiState.statusMessage
        if (!statusText.isNullOrBlank() && uiState.errorMessage == null) {
            StatusBadgePill(
                text = statusText,
                showSpinner = uiState.isBuffering,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = SlateSpace.s32),
            )
        } else if (uiState.isBuffering && uiState.errorMessage == null) {
            StatusBadgePill(
                text = "Buffering…",
                showSpinner = true,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Transient seek feedback pill when seeking with OSD hidden or on seekbar
        val seekBadge = seekHudLabel
        if (!seekBadge.isNullOrBlank() && uiState.errorMessage == null) {
            SeekFeedbackPill(
                deltaLabel = seekBadge,
                positionMs = uiState.positionMs,
                durationMs = uiState.durationMs,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = 64.dp),
            )
        }

        // Next Episode Floating Prompt (last 35s of an episode)
        val nextEp = request.nextEpisode
        if (uiState.showNextEpisodePrompt && nextEp != null && activeDrawer == null && uiState.errorMessage == null) {
            NextEpisodeCard(
                nextEpisode = nextEp,
                countdownSec = uiState.nextEpisodeCountdownSec,
                onFocusChanged = { nextEpisodeCtaFocused = it },
                onClick = {
                    if (uiState.durationMs > 0L) {
                        onSaveProgress(uiState.positionMs, uiState.durationMs)
                    }
                    onPlayNextEpisode?.invoke(nextEp)
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = SlateSpace.s44,
                        bottom = if (osdVisible) 188.dp else 36.dp,
                    ),
            )
        }

        // Quick Track / Source Selection Drawer
        val drawer = activeDrawer
        if (drawer != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SlatePlayerColors.Canvas.copy(alpha = 0.55f)),
            ) {
                PlayerSideDrawer(
                    drawer = drawer,
                    request = request,
                    uiState = uiState,
                    firstItemFocusRequester = drawerFocusRequester,
                    onSelectSource = { index ->
                        playerManager.switchSource(index)
                        activeDrawer = null
                        bumpInteraction()
                    },
                    onSelectAudio = { groupIndex, trackIndex ->
                        playerManager.selectAudioTrack(groupIndex, trackIndex)
                        activeDrawer = null
                        bumpInteraction()
                    },
                    onSelectSubtitle = { groupIndex, trackIndex ->
                        playerManager.selectSubtitleTrack(groupIndex, trackIndex)
                        activeDrawer = null
                        bumpInteraction()
                    },
                    onDisableSubtitles = {
                        playerManager.disableSubtitles()
                        activeDrawer = null
                        bumpInteraction()
                    },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = SlateSpace.s36, top = SlateSpace.s28, bottom = SlateSpace.s28),
                )
            }
        }

        // Error Recovery Card (hidden while user picks an alternate source in drawer)
        val errorMsg = uiState.errorMessage
        if (!errorMsg.isNullOrBlank() && activeDrawer == null) {
            PlaybackErrorOverlay(
                message = errorMsg,
                hasMultipleSources = request.sources.size > 1,
                retryFocusRequester = retryFocusRequester,
                onRetry = { playerManager.retryCurrentSource() },
                onOpenSources = {
                    activeDrawer = PlayerDrawer.SOURCES
                },
                onExit = { performCleanExit() },
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}
