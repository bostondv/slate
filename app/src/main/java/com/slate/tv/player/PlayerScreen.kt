package com.slate.tv.player

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.videolan.libvlc.util.VLCVideoLayout

internal object SlatePlayerColors {
    val Canvas = Color(0xFF0C0C0E)
    val SurfaceRail = Color(0xFF141417)
    val SurfaceCard = Color(0xFF111114)
    val SurfaceElevated = Color(0xFF1C1C21)
    val HairlineSubtle = Color(0xFF222228)
    val HairlineCard = Color(0xFF26262C)
    val HairlineRail = Color(0xFF2A2A30)
    val InkPrimary = Color(0xFFF4F2EC)
    val InkSecondary = Color(0xFFA1A1AA)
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
internal const val VOD_HANDOFF_TOAST_MS = 8_000L
internal const val POST_END_NEXT_COUNTDOWN_SEC = 5
internal const val PROGRESS_SAVE_INTERVAL_MS = 15_000L
internal const val SEEK_SHORT_MS = 10_000L
internal const val SEEK_LONG_MS = 30_000L

/**
 * Full-screen 10-foot Compose TV player backed by [SlatePlayerManager] and Media3 [PlayerView].
 *
 * Implements SLATE's archival matte OSD (`#0C0C0E` scrims, `#F4F2EC` 2dp solid focus borders,
 * `#E5483B` live indicator), TiviMate-grade living-room transport controls, D-pad focus routing
 * with zero layout shift, quick Source/Audio/Subtitle + OpenSubtitles drawers, Next Episode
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
    onLiveChannelDead: ((channelKey: String) -> Unit)? = null,
    onWatchFromBeginningVod: ((vodItemKey: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val uiState by playerManager.uiState.collectAsState()
    val exoPlayer by playerManager.playerFlow.collectAsState()
    val reducedMotion = SlateTheme.isReducedMotion

    val latestState by rememberUpdatedState(uiState)
    val latestRequest by rememberUpdatedState(request)
    val latestOnSave by rememberUpdatedState(onSaveProgress)
    val latestOnExit by rememberUpdatedState(onExit)
    val latestOnPlayNextEpisode by rememberUpdatedState(onPlayNextEpisode)
    val latestOnLiveChannelDead by rememberUpdatedState(onLiveChannelDead)
    val latestOnWatchFromBeginningVod by rememberUpdatedState(onWatchFromBeginningVod)

    var osdVisible by remember { mutableStateOf(true) }
    var activeDrawer by remember { mutableStateOf<PlayerDrawer?>(null) }
    var pendingDrawerRestore by remember { mutableStateOf<PlayerDrawer?>(null) }
    var interactionTick by remember { mutableLongStateOf(0L) }
    var seekHudLabel by remember { mutableStateOf<String?>(null) }
    var seekHudTick by remember { mutableLongStateOf(0L) }
    var seekBarFocused by remember { mutableStateOf(false) }
    var nextEpisodeCardFocused by remember { mutableStateOf(false) }
    var vodHandoffPillFocused by remember { mutableStateOf(false) }

    val canvasFocusRequester = remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val sourcesFocusRequester = remember { FocusRequester() }
    val audioFocusRequester = remember { FocusRequester() }
    val subtitlesFocusRequester = remember { FocusRequester() }
    val drawerFocusRequester = remember { FocusRequester() }
    val retryFocusRequester = remember { FocusRequester() }
    val nextEpisodePlayFocusRequester = remember { FocusRequester() }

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

    val isSeekableStream = request.mediaType != MediaType.LIVE_TV || request.isCatchUp

    // Start playback whenever the target item / episode / channel / initial source changes
    val streamTriggerKey = remember(request) {
        "${request.mediaType}:${request.itemKey}:${request.episodeId}:${request.initialSourceIndex}:${request.liveChannel?.channelKey.orEmpty()}:${request.sources.firstOrNull()?.streamUrl.orEmpty()}"
    }

    val matchedVodItemKey = remember(request) {
        request.liveChannel?.matchedVodItemKey?.takeIf { it.isNotBlank() }
    }
    val canHandoffToVod = request.mediaType == MediaType.LIVE_TV && !request.isCatchUp && matchedVodItemKey != null

    var showVodHandoffPill by remember(streamTriggerKey) { mutableStateOf(canHandoffToVod) }
    var vodToastExpired by remember(streamTriggerKey) { mutableStateOf(false) }
    var reportedDeadChannelKey by remember(streamTriggerKey) { mutableStateOf<String?>(null) }

    var nextEpisodeCancelled by remember(streamTriggerKey) { mutableStateOf(false) }
    var postEndCountdownSec by remember(streamTriggerKey) { mutableIntStateOf(0) }
    var hadPreEndPrompt by remember(streamTriggerKey) { mutableStateOf(false) }

    fun triggerWatchFromBeginningVod() {
        val vodKey = matchedVodItemKey ?: return
        val callback = latestOnWatchFromBeginningVod ?: return
        showVodHandoffPill = false
        playerManager.stopAndRelease()
        callback(vodKey)
    }

    fun triggerPlayNextEpisode(next: EpisodeModel) {
        val state = latestState
        if (state.durationMs > 0L) {
            val savePos = if (state.episodeEnded) state.durationMs else state.positionMs
            latestOnSave(savePos, state.durationMs)
        }
        latestOnPlayNextEpisode?.invoke(next)
    }

    LaunchedEffect(streamTriggerKey) {
        activeDrawer = null
        pendingDrawerRestore = null
        osdVisible = true
        seekBarFocused = false
        nextEpisodeCardFocused = false
        vodHandoffPillFocused = false
        bumpInteraction()
        playerManager.play(request)
    }

    // Auto-dismiss the 8-second tune-in Live-to-VOD handoff pill once elapsed and unfocused
    LaunchedEffect(streamTriggerKey, canHandoffToVod) {
        if (canHandoffToVod) {
            showVodHandoffPill = true
            vodToastExpired = false
            delay(VOD_HANDOFF_TOAST_MS)
            vodToastExpired = true
            if (!vodHandoffPillFocused) {
                showVodHandoffPill = false
            }
        } else {
            showVodHandoffPill = false
        }
    }
    LaunchedEffect(vodToastExpired, vodHandoffPillFocused) {
        if (vodToastExpired && !vodHandoffPillFocused) {
            showVodHandoffPill = false
        }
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
    LaunchedEffect(request.itemKey, request.episodeId, request.mediaType, request.isCatchUp) {
        if (request.mediaType == MediaType.LIVE_TV || request.isCatchUp) return@LaunchedEffect
        while (isActive) {
            delay(PROGRESS_SAVE_INTERVAL_MS)
            val state = latestState
            if (state.durationMs > 0L && state.positionMs > 0L) {
                latestOnSave(state.positionMs, state.durationMs)
            }
        }
    }

    // Record observed Live TV watch quality once playback settles (clears isDead)
    LaunchedEffect(request.liveChannel?.channelKey, uiState.isPlaying, uiState.videoQualityLabel) {
        val channelKey = request.liveChannel?.channelKey
        if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp && channelKey != null && uiState.isPlaying) {
            if (uiState.videoQualityLabel.isNotBlank()) {
                onLiveWatchObserved?.invoke(channelKey, uiState.videoQualityLabel)
            } else {
                delay(2_000L)
                onLiveWatchObserved?.invoke(channelKey, latestState.videoQualityLabel)
            }
        }
    }

    // Report dead Live TV channel once on permanent HTTP error or exhausted reconnects
    LaunchedEffect(streamTriggerKey, uiState.liveChannelUnreachable) {
        val channelKey = request.liveChannel?.channelKey
        if (
            request.mediaType == MediaType.LIVE_TV &&
            !request.isCatchUp &&
            !channelKey.isNullOrBlank() &&
            uiState.liveChannelUnreachable &&
            reportedDeadChannelKey != channelKey
        ) {
            reportedDeadChannelKey = channelKey
            latestOnLiveChannelDead?.invoke(channelKey)
        }
    }

    // Track whether the 15s pre-end prompt was shown, and handle end-of-episode countdown/advance
    LaunchedEffect(uiState.showNextEpisodePrompt) {
        if (uiState.showNextEpisodePrompt) {
            hadPreEndPrompt = true
        } else if (!uiState.episodeEnded) {
            nextEpisodeCardFocused = false
        }
    }

    LaunchedEffect(streamTriggerKey, uiState.episodeEnded, nextEpisodeCancelled, request.nextEpisode?.episodeId) {
        val next = request.nextEpisode
        if (!uiState.episodeEnded || next == null || nextEpisodeCancelled) {
            postEndCountdownSec = 0
            return@LaunchedEffect
        }
        if (hadPreEndPrompt) {
            postEndCountdownSec = 0
            triggerPlayNextEpisode(next)
        } else {
            for (sec in POST_END_NEXT_COUNTDOWN_SEC downTo 1) {
                postEndCountdownSec = sec
                delay(1_000L)
                if (nextEpisodeCancelled) {
                    postEndCountdownSec = 0
                    return@LaunchedEffect
                }
            }
            postEndCountdownSec = 0
            if (!nextEpisodeCancelled) {
                triggerPlayNextEpisode(next)
            }
        }
    }

    val nextEpisodeCountdownSec = when {
        uiState.showNextEpisodePrompt -> uiState.nextEpisodeCountdownSec
        uiState.episodeEnded && postEndCountdownSec > 0 -> postEndCountdownSec
        else -> 0
    }
    val activeNextEpisode: EpisodeModel? = request.nextEpisode?.takeIf {
        !nextEpisodeCancelled &&
            (uiState.showNextEpisodePrompt || (uiState.episodeEnded && postEndCountdownSec > 0)) &&
            activeDrawer == null &&
            uiState.errorMessage == null
    }
    val showNextEpisodeCard = activeNextEpisode != null

    // Route focus predictably across Drawer / Error / OSD / Up Next / Root canvas.
    // Retries across frames so focus reliably attaches when transitioning from DetailScreen.
    LaunchedEffect(osdVisible, activeDrawer, uiState.errorMessage, showNextEpisodeCard, streamTriggerKey) {
        val osdTarget = when (pendingDrawerRestore) {
            PlayerDrawer.SOURCES -> if (request.sources.size > 1) sourcesFocusRequester else playPauseFocusRequester
            PlayerDrawer.AUDIO -> audioFocusRequester
            PlayerDrawer.SUBTITLES -> subtitlesFocusRequester
            null -> playPauseFocusRequester
        }
        val target = when {
            activeDrawer != null -> drawerFocusRequester
            uiState.errorMessage != null -> retryFocusRequester
            osdVisible -> osdTarget
            showNextEpisodeCard -> nextEpisodePlayFocusRequester
            else -> canvasFocusRequester
        }
        if (activeDrawer == null) {
            pendingDrawerRestore = null
        }
        repeat(8) {
            withFrameNanos { }
            if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }

    // Back: drawer -> hide OSD -> cancel Up Next card -> stop & exit cleanly
    BackHandler(enabled = true) {
        when {
            activeDrawer != null -> {
                activeDrawer = null
                bumpInteraction()
            }
            osdVisible && uiState.errorMessage == null -> {
                osdVisible = false
            }
            showNextEpisodeCard -> {
                nextEpisodeCancelled = true
                nextEpisodeCardFocused = false
            }
            else -> {
                performCleanExit()
            }
        }
    }

    fun triggerSeek(deltaMs: Long) {
        if (!isSeekableStream) return
        playerManager.seekBy(deltaMs)
        val sec = (deltaMs / 1_000L).toInt()
        seekHudLabel = if (sec >= 0) "+${sec}s" else "${sec}s"
        seekHudTick++
        bumpInteraction()
    }

    val fadeEnter = if (reducedMotion) fadeIn(snap()) else fadeIn(tween(150))
    val fadeExit = if (reducedMotion) fadeOut(snap()) else fadeOut(tween(150))
    val canvasFocusable = !osdVisible && activeDrawer == null && uiState.errorMessage == null && !showNextEpisodeCard

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SlatePlayerColors.Canvas)
            // onPreviewKeyEvent wraps the whole player so keys from any child focus target (canvas sink, OSD, drawers) bubble through it
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val native = keyEvent.nativeKeyEvent
                val keyCode = native.keyCode
                val repeat = native.repeatCount

                when (keyCode) {
                    AndroidKeyEvent.KEYCODE_CHANNEL_UP -> {
                        if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp && onZapChannel != null) {
                            onZapChannel(+1)
                            true
                        } else {
                            false
                        }
                    }
                    AndroidKeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp && onZapChannel != null) {
                            onZapChannel(-1)
                            true
                        } else {
                            false
                        }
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
                            if (seekBarFocused && isSeekableStream) {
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
                        if (nextEpisodeCardFocused && showNextEpisodeCard) {
                            when (keyCode) {
                                AndroidKeyEvent.KEYCODE_DPAD_LEFT,
                                AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
                                AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                                AndroidKeyEvent.KEYCODE_ENTER,
                                AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> return@onPreviewKeyEvent false
                            }
                        }
                        if (vodHandoffPillFocused && showVodHandoffPill) {
                            when (keyCode) {
                                AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                                AndroidKeyEvent.KEYCODE_ENTER,
                                AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> return@onPreviewKeyEvent false
                            }
                        }
                        when (keyCode) {
                            AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                            AndroidKeyEvent.KEYCODE_ENTER,
                            AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                osdVisible = true
                                bumpInteraction()
                                true
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                                if (isSeekableStream) {
                                    if (repeat == 0) triggerSeek(-SEEK_SHORT_MS)
                                    else if (repeat % 4 == 1) triggerSeek(-SEEK_LONG_MS)
                                } else {
                                    osdVisible = true
                                    bumpInteraction()
                                }
                                true
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                                if (isSeekableStream) {
                                    if (repeat == 0) triggerSeek(+SEEK_SHORT_MS)
                                    else if (repeat % 4 == 1) triggerSeek(+SEEK_LONG_MS)
                                } else {
                                    osdVisible = true
                                    bumpInteraction()
                                }
                                true
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                                if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp && onZapChannel != null) {
                                    onZapChannel(+1)
                                } else {
                                    osdVisible = true
                                    bumpInteraction()
                                }
                                true
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                                if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp && onZapChannel != null) {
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
        // Dedicated child focus target when OSD, drawers, errors, and Up Next are hidden so key events
        // reliably bubble up to the parent Box's onPreviewKeyEvent on Compose TV.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(canvasFocusRequester)
                .focusable(enabled = canvasFocusable),
        )

        // Video Surface: Media3 PlayerView by default, or LibVLC VLCVideoLayout when fallback is active
        if (uiState.usingVlcFallback) {
            AndroidView(
                factory = { ctx ->
                    VLCVideoLayout(ctx).apply {
                        isFocusable = false
                        isFocusableInTouchMode = false
                        playerManager.vlcEngine.attachLayout(this)
                    }
                },
                update = { vlcLayout ->
                    playerManager.vlcEngine.attachLayout(vlcLayout)
                },
                onRelease = {
                    playerManager.vlcEngine.detachLayout()
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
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
        }

        // OSD Scrims + Top/Bottom Bars
        AnimatedVisibility(
            visible = osdVisible && uiState.errorMessage == null,
            enter = fadeEnter,
            exit = fadeExit,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    SlatePlayerColors.Canvas.copy(alpha = 0.92f),
                                    SlatePlayerColors.Canvas.copy(alpha = 0.50f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )

                // Bottom scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(264.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    SlatePlayerColors.Canvas.copy(alpha = 0.60f),
                                    SlatePlayerColors.Canvas.copy(alpha = 0.96f),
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
                        .padding(horizontal = SlateSpace.s44, vertical = 28.dp),
                )

                PlayerBottomBar(
                    request = request,
                    uiState = uiState,
                    seekBarFocused = seekBarFocused,
                    onSeekBarFocusChanged = { seekBarFocused = it },
                    playPauseFocusRequester = playPauseFocusRequester,
                    sourcesFocusRequester = sourcesFocusRequester,
                    audioFocusRequester = audioFocusRequester,
                    subtitlesFocusRequester = subtitlesFocusRequester,
                    onTogglePlayPause = {
                        playerManager.togglePlayPause()
                        bumpInteraction()
                    },
                    onSeekDelta = { delta -> triggerSeek(delta) },
                    onZapChannel = onZapChannel,
                    onOpenDrawer = { drawer ->
                        pendingDrawerRestore = drawer
                        activeDrawer = drawer
                        bumpInteraction()
                    },
                    onToggleEngine = {
                        playerManager.togglePlaybackEngine()
                        bumpInteraction()
                    },
                    onPlayNextEpisode = {
                        request.nextEpisode?.let { triggerPlayNextEpisode(it) }
                    },
                    onWatchFromBeginningVod = if (canHandoffToVod) {
                        { triggerWatchFromBeginningVod() }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = SlateSpace.s44, vertical = 28.dp),
                )
            }
        }

        // Transient status pill (e.g. "Reconnecting (1/3)...", "Switched to backup source")
        val statusText = uiState.statusMessage
        val showCenterBuffering = statusText.isNullOrBlank() && uiState.isBuffering && uiState.errorMessage == null
        if (!statusText.isNullOrBlank() && uiState.errorMessage == null) {
            StatusBadgePill(
                text = statusText,
                showSpinner = uiState.isBuffering,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = SlateSpace.s32),
            )
        }

        // Center-stacked Buffering & Seek feedback pills so they never overlap
        val seekBadge = seekHudLabel
        val showSeekBadge = !seekBadge.isNullOrBlank() && uiState.errorMessage == null
        if (showCenterBuffering || showSeekBadge) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s12),
            ) {
                if (showCenterBuffering) {
                    StatusBadgePill(
                        text = "Buffering…",
                        showSpinner = true,
                    )
                }
                if (showSeekBadge) {
                    SeekFeedbackPill(
                        deltaLabel = seekBadge.orEmpty(),
                        positionMs = uiState.positionMs,
                        durationMs = uiState.durationMs,
                    )
                }
            }
        }

        // Tune-in 8s Live-to-VOD handoff pill
        AnimatedVisibility(
            visible = canHandoffToVod && showVodHandoffPill && activeDrawer == null && uiState.errorMessage == null,
            enter = fadeEnter,
            exit = fadeExit,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = SlateSpace.s44,
                    bottom = if (osdVisible) 188.dp else 36.dp,
                ),
        ) {
            VodHandoffToastPill(
                onFocusChanged = { vodHandoffPillFocused = it },
                onClick = { triggerWatchFromBeginningVod() },
            )
        }

        // Next Episode Floating Card (final 15s or post-end countdown)
        if (activeNextEpisode != null) {
            NextEpisodeCard(
                nextEpisode = activeNextEpisode,
                countdownSec = nextEpisodeCountdownSec,
                playNextFocusRequester = nextEpisodePlayFocusRequester,
                onFocusChanged = { nextEpisodeCardFocused = it },
                onPlayNext = { triggerPlayNextEpisode(activeNextEpisode) },
                onCancel = {
                    nextEpisodeCancelled = true
                    nextEpisodeCardFocused = false
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = SlateSpace.s44,
                        bottom = if (osdVisible) 188.dp else 36.dp,
                    ),
            )
        }

        // Quick Track / Source / OpenSubtitles Selection Drawer
        val drawer = activeDrawer
        if (drawer != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SlatePlayerColors.Canvas.copy(alpha = 0.58f))
                    .trapFocus(),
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
                    onSearchOpenSubtitles = {
                        playerManager.searchOpenSubtitles()
                        bumpInteraction()
                    },
                    onSelectExternalSubtitle = { result ->
                        playerManager.selectExternalSubtitle(result)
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
                usingVlcFallback = uiState.usingVlcFallback,
                retryFocusRequester = retryFocusRequester,
                onRetry = { playerManager.retryCurrentSource() },
                onTryVlc = { playerManager.togglePlaybackEngine() },
                onOpenSources = {
                    activeDrawer = PlayerDrawer.SOURCES
                },
                onExit = { performCleanExit() },
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}
