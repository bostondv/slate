package com.slate.tv.player

import com.slate.tv.domain.ChannelListRef
import com.slate.tv.domain.SkipSegment
import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.slate.tv.BuildConfig
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.LocalRefocusTick
import com.slate.tv.ui.components.focusWhen
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.videolan.libvlc.util.VLCVideoLayout

internal const val OSD_AUTO_HIDE_MS = 4_500L
private const val LIVE_CLOCK_MS = 15_000L
private const val LIVE_PAST_MS = 6 * 3_600_000L
private const val LIVE_AHEAD_MS = 12 * 3_600_000L
private const val SEEK_LABEL_MS = 1_400L
internal const val POST_END_NEXT_COUNTDOWN_SEC = 5
internal const val PROGRESS_SAVE_INTERVAL_MS = 15_000L

private const val TYPED_NUMBER_WAIT_MS = 1_500L
private const val SKIP_OFFER_MS = 10_000L
private const val SKIP_LAST_MS = 2_000L
private val OkKeys = setOf(
    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
    AndroidKeyEvent.KEYCODE_ENTER,
    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
)

/** Adds a digit; a leading zero or a sixth digit starts a new number. */
internal fun typedNumber(typed: String, digit: Int): String =
    if (typed.length >= 5 || typed == "0") digit.toString() else typed + digit

/**
 * Full-screen 10-foot Compose TV player backed by [SlatePlayerManager] and Media3 [PlayerView].
 *
 * "Line" design: nothing on screen while watching, one timeline, one row of controls. Every D-pad key
 * goes through [remoteKey]; focus follows the resulting [RemoteState].
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    request: PlaybackRequest,
    playerManager: SlatePlayerManager,
    repository: SlateRepositoryContract,
    onExit: () -> Unit,
    onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    onPlayNextEpisode: ((EpisodeModel) -> Unit)? = null,
    onZapChannel: ((delta: Int) -> Unit)? = null,
    onLiveWatchObserved: ((channelKey: String, observedQuality: String) -> Unit)? = null,
    onLiveChannelDead: ((channelKey: String) -> Unit)? = null,
    onPlayLive: (channelKey: String) -> Unit = {},
    onPlayRequest: (PlaybackRequest) -> Unit = {},
    onFavoriteChanged: () -> Unit = {},
    /** The list the viewer started from, and a way to say they picked a channel from another one. */
    channelList: ChannelListRef? = null,
    onChannelList: (List<LiveCardModel>, ChannelListRef) -> Unit = { _, _ -> },
    /** Plays the on-demand copy of what is on, for channels without catch-up. */
    onWatchFromBeginningVod: (String) -> Unit = {},
    isRecordingChannel: Boolean = false,
    onToggleRecord: ((channel: LiveCardModel, currentProgramme: GuideProgrammeModel?) -> Unit)? = null,
    isKidsProfile: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val uiState by playerManager.uiState.collectAsState()
    val exoPlayer by playerManager.playerFlow.collectAsState()
    val settings by repository.playbackSettings.collectAsState()
    val reducedMotion = SlateTheme.isReducedMotion

    val latestState by rememberUpdatedState(uiState)
    val latestRequest by rememberUpdatedState(request)
    val latestOnSave by rememberUpdatedState(onSaveProgress)
    val latestOnExit by rememberUpdatedState(onExit)
    val latestOnPlayNextEpisode by rememberUpdatedState(onPlayNextEpisode)
    val latestOnLiveChannelDead by rememberUpdatedState(onLiveChannelDead)

    var remote by remember { mutableStateOf(RemoteState()) }
    var interactionTick by remember { mutableLongStateOf(0L) }
    var refocusTick by remember { mutableIntStateOf(0) }
    var sessionStarted by remember { mutableStateOf(false) }
    var sleep by remember { mutableStateOf(SleepTimer()) }
    var seasons by remember(request.itemKey) { mutableStateOf<Map<Int, List<EpisodeModel>>>(emptyMap()) }
    val consumedKeys = remember { mutableSetOf<Int>() }
    val scope = rememberCoroutineScope()

    // Live: the channel being watched, the one before it, and what is on around now
    val channel = request.liveChannel?.takeIf { request.mediaType == MediaType.LIVE_TV }
    var tunedChannel by remember { mutableStateOf<LiveCardModel?>(null) }
    var lastChannel by remember { mutableStateOf<LiveCardModel?>(null) }
    var favorite by remember(channel?.channelKey) { mutableStateOf(channel?.isFavorite == true) }
    var schedule by remember(channel?.channelKey) { mutableStateOf<List<GuideProgrammeModel>>(emptyList()) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var channelGroups by remember { mutableStateOf<List<ChannelGroup>>(emptyList()) }
    val groupChannels = remember { mutableStateMapOf<Int, List<LiveCardModel>>() }
    var sleepEndsAtMs by remember { mutableLongStateOf(0L) }
    var typed by remember { mutableStateOf("") }
    val stillWatching = remember { StillWatching(SystemClock::elapsedRealtime) }
    var stillAsk by remember { mutableStateOf<StillWatchingAsk?>(null) }
    var skipSegments by remember { mutableStateOf<List<SkipSegment>>(emptyList()) }
    var skipOffer by remember { mutableStateOf<SkipSegment?>(null) }
    var typedChannel by remember { mutableStateOf<String?>(null) }
    val programmes = liveProgrammes(schedule, nowMs)

    LaunchedEffect(channel?.channelKey) {
        val tuned = channel ?: return@LaunchedEffect
        if (tunedChannel != null && tunedChannel?.channelKey != tuned.channelKey) lastChannel = tunedChannel
        tunedChannel = tuned
    }
    LaunchedEffect(channel?.channelKey) {
        if (channel == null) return@LaunchedEffect
        while (isActive) {
            nowMs = System.currentTimeMillis()
            val epgId = channel.epgChannelId
            // Reload when the loaded guide runs out of upcoming shows
            if (epgId.isNotBlank() && schedule.none { it.startMs > nowMs }) {
                schedule = repository.getGuideProgrammes(listOf(epgId), nowMs - LIVE_PAST_MS, nowMs + LIVE_AHEAD_MS)[epgId]
                    .orEmpty()
            }
            delay(LIVE_CLOCK_MS)
        }
    }

    val canvasFocusRequester = remember { FocusRequester() }
    val retryFocusRequester = remember { FocusRequester() }
    val nextEpisodePlayFocusRequester = remember { FocusRequester() }

    val view = LocalView.current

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

    var reportedDeadChannelKey by remember(streamTriggerKey) { mutableStateOf<String?>(null) }

    var nextEpisodeCancelled by remember(streamTriggerKey) { mutableStateOf(false) }
    var postEndCountdownSec by remember(streamTriggerKey) { mutableIntStateOf(0) }
    var hadPreEndPrompt by remember(streamTriggerKey) { mutableStateOf(false) }

    fun triggerPlayNextEpisode(next: EpisodeModel) {
        val state = latestState
        if (state.durationMs > 0L) {
            val savePos = if (state.episodeEnded) state.durationMs else state.positionMs
            latestOnSave(savePos, state.durationMs)
        }
        latestOnPlayNextEpisode?.invoke(next)
    }

    LaunchedEffect(streamTriggerKey) {
        stillAsk = null
        // A channel change shows what's on; a new episode shows its title; the first VOD open stays clean
        remote = when {
            request.mediaType == MediaType.LIVE_TV -> RemoteState(level = PlayerLevel.LINE, zapBanner = true)
            sessionStarted -> RemoteState(level = PlayerLevel.LINE)
            else -> RemoteState()
        }
        sessionStarted = true
        playerManager.play(request)
    }

    LaunchedEffect(request.itemKey, request.mediaType) {
        if (request.mediaType == MediaType.SERIES) seasons = repository.getSeriesEpisodes(request.itemKey)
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

    // Home or another app only stops the activity: let go of the only provider connection until it returns.
    // Dialogs and the voice panel merely pause it, and leave playback alone.
    DisposableEffect(view) {
        val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    val state = latestState
                    val req = latestRequest
                    if (req.mediaType != MediaType.LIVE_TV && !req.isCatchUp && state.durationMs > 0L && state.positionMs > 0L) {
                        latestOnSave(state.positionMs, state.durationMs)
                    }
                    playerManager.releaseForBackground()
                }
                Lifecycle.Event.ON_START -> {
                    // Coming back is as good as an answer, unless the question already closed the stream
                    stillWatching.pressed()
                    if (stillAsk?.released == false) stillAsk = null
                    playerManager.reopenAfterBackground()
                }
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    // Hide the line and controls after a moment of playback. Panels and rows stay until Back.
    LaunchedEffect(remote.level, remote.zapBanner, uiState.isPlaying, uiState.errorMessage, interactionTick) {
        val hideable = remote.level == PlayerLevel.LINE || remote.level == PlayerLevel.CONTROLS
        if (hideable && uiState.isPlaying && uiState.errorMessage == null) {
            delay(OSD_AUTO_HIDE_MS)
            remote = remote.copy(level = PlayerLevel.WATCHING, zapBanner = false)
        }
    }

    LaunchedEffect(remote.seekSeconds) {
        if (remote.seekSeconds != 0) {
            delay(SEEK_LABEL_MS)
            remote = remote.copy(seekSeconds = 0)
        }
    }

    // A failure takes over the screen; the panel stays reachable from its "Switch Source"
    LaunchedEffect(uiState.errorMessage) {
        if (uiState.errorMessage != null) remote = remote.copy(level = PlayerLevel.WATCHING, zapBanner = false)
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
        }
    }

    // Sleep timer: "when this ends" closes the player instead of starting the next episode
    val sleepAtEnd = sleep.option == SleepOption.END
    LaunchedEffect(sleep) {
        val wait = sleep.option.minutes?.let { it * 60_000L }
            // A live stream never ends by itself, so "when this ends" is the show's end time
            ?: (sleepEndsAtMs - System.currentTimeMillis()).takeIf { sleepAtEnd && sleepEndsAtMs > 0L }
            ?: return@LaunchedEffect
        delay(wait)
        performCleanExit()
    }
    LaunchedEffect(sleepAtEnd, uiState.hasEnded) {
        if (sleepAtEnd && uiState.hasEnded) performCleanExit()
    }

    LaunchedEffect(streamTriggerKey, uiState.episodeEnded, nextEpisodeCancelled, request.nextEpisode?.episodeId, sleepAtEnd) {
        val next = request.nextEpisode
        if (!uiState.episodeEnded || next == null || nextEpisodeCancelled || sleepAtEnd) {
            postEndCountdownSec = 0
            return@LaunchedEffect
        }
        // Nothing may be streaming while the question waits, so ask before the next episode opens
        fun advance() {
            if (settings.askStillWatching && stillWatching.askBeforeNextEpisode()) {
                val state = latestState
                if (state.durationMs > 0L) latestOnSave(state.durationMs, state.durationMs)
                stillAsk = StillWatchingAsk(released = true)
                remote = RemoteState()
                playerManager.releaseStream()
            } else {
                triggerPlayNextEpisode(next)
            }
        }
        if (hadPreEndPrompt) {
            postEndCountdownSec = 0
            advance()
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
                advance()
            }
        }
    }

    // Live TV and catch-up left on for hours
    val timed = request.mediaType == MediaType.LIVE_TV || request.isCatchUp
    LaunchedEffect(timed, settings.askStillWatching, stillAsk == null) {
        if (!timed || !settings.askStillWatching || stillAsk != null) return@LaunchedEffect
        while (isActive) {
            delay(stillWatching.liveRemainingMs().coerceAtLeast(1_000L))
            val state = latestState
            if (stillWatching.liveRemainingMs() == 0L && !state.isPaused && state.errorMessage == null) break
        }
        remote = RemoteState()
        stillAsk = StillWatchingAsk(released = false)
    }
    // Unanswered: give the provider its connection back and leave the question up
    LaunchedEffect(stillAsk) {
        val ask = stillAsk ?: return@LaunchedEffect
        if (ask.released) return@LaunchedEffect
        delay(stillWatching.limits.answerMs)
        stillAsk = StillWatchingAsk(released = true, resumeAtMs = latestState.positionMs)
        playerManager.releaseStream()
    }
    // With nothing playing, the screen may sleep
    LaunchedEffect(stillAsk?.released) { view.keepScreenOn = stillAsk?.released != true }

    fun keepWatching() {
        val ask = stillAsk ?: return
        stillAsk = null
        stillWatching.pressed()
        if (!ask.released) return
        val next = request.nextEpisode
        if (request.mediaType == MediaType.SERIES && next != null) {
            triggerPlayNextEpisode(next)
        } else {
            playerManager.play(if (request.isCatchUp) request.copy(startPositionMs = ask.resumeAtMs) else request)
        }
    }

    val nextEpisodeCountdownSec = when {
        uiState.showNextEpisodePrompt -> uiState.nextEpisodeCountdownSec
        uiState.episodeEnded && postEndCountdownSec > 0 -> postEndCountdownSec
        else -> 0
    }
    val error = uiState.errorMessage
    val level = remote.level
    val activeNextEpisode: EpisodeModel? = request.nextEpisode?.takeIf {
        !nextEpisodeCancelled && !sleepAtEnd && stillAsk == null &&
            (uiState.showNextEpisodePrompt || (uiState.episodeEnded && postEndCountdownSec > 0)) &&
            (level == PlayerLevel.WATCHING || level == PlayerLevel.LINE || level == PlayerLevel.CONTROLS) &&
            error == null
    }
    val cardFocusWanted = activeNextEpisode != null && level == PlayerLevel.WATCHING

    LaunchedEffect(cardFocusWanted, refocusTick) {
        if (cardFocusWanted) {
            repeat(3) {
                withFrameNanos { }
                runCatching { nextEpisodePlayFocusRequester.requestFocus() }
            }
        }
    }
    LaunchedEffect(error, level) {
        if (error != null && level != PlayerLevel.PANEL) {
            repeat(3) {
                withFrameNanos { }
                runCatching { retryFocusRequester.requestFocus() }
            }
        }
    }
    val kind = when {
        request.isCatchUp -> PlayerKind.CATCH_UP
        request.mediaType == MediaType.LIVE_TV -> PlayerKind.LIVE
        request.mediaType == MediaType.SERIES -> PlayerKind.SERIES
        else -> PlayerKind.MOVIE
    }
    val previous = previousEpisode(seasons, request.episodeId)
    val next = request.nextEpisode
    val canReplayNow = channel?.canReplay(programmes.current, nowMs) == true
    // The match is for the show that was on when the channel was tuned, so it goes when the next one starts
    val onDemandCopy = channel?.matchedVodItemKey?.takeIf { key ->
        key.isNotBlank() && programmes.current.let { it == null || it.title.trim() == channel.nowTitle }
    }
    val controls = playerControls(
        kind = kind,
        hasLastChannel = lastChannel != null,
        canStartOver = canReplayNow || onDemandCopy != null,
        canFavorite = channel != null && !isKidsProfile,
        canRecord = channel != null && !isKidsProfile && onToggleRecord != null,
        hasPrevious = previous != null,
        hasNext = next != null,
        hasEpisodes = seasons.isNotEmpty(),
        hasSubtitles = kind != PlayerKind.LIVE || uiState.subtitleTracks.isNotEmpty(),
        hasAudio = uiState.audioTracks.isNotEmpty(),
    )
    val seasonNumbers = seasons.keys.sorted()
    fun episodesOn(tab: Int): List<EpisodeModel> =
        seasonNumbers.getOrNull(tab)?.let { seasons[it] }.orEmpty().sortedBy { it.episodeNumber }

    val onlineSubtitles = kind != PlayerKind.LIVE && BuildConfig.CLOUD_HOST.isNotBlank()
    val panel = panelColumns(
        kind,
        request.sources,
        uiState,
        sleep.option,
        canSleepToEnd = kind != PlayerKind.LIVE || programmes.current != null,
        onlineSearch = onlineSubtitles,
        subtitleSize = settings.subtitleSize,
        subtitleStyle = settings.subtitleStyle,
    )

    fun choose(choice: PanelChoice) {
        when (choice) {
            PanelChoice.SubtitlesOff -> playerManager.disableSubtitles()
            is PanelChoice.Subtitle -> playerManager.selectSubtitleTrack(choice.groupIndex, choice.trackIndex)
            is PanelChoice.External ->
                if (uiState.activeExternalFileId != choice.result.fileId) playerManager.selectExternalSubtitle(choice.result)
            PanelChoice.SearchOnline -> if (!uiState.isSearchingSubtitles) playerManager.searchOnlineSubtitles()
            is PanelChoice.Audio -> playerManager.selectAudioTrack(choice.groupIndex, choice.trackIndex)
            is PanelChoice.Source -> {
                playerManager.switchSource(choice.index)
                // Opened from the error card: get out of the way of the new source
                if (remote.returnTo == PlayerLevel.WATCHING) remote = remote.copy(level = PlayerLevel.WATCHING)
            }
            PanelChoice.SwitchEngine -> playerManager.togglePlaybackEngine()
            is PanelChoice.SubtitleSizeChoice -> scope.launch {
                repository.updatePlaybackSettings(settings.copy(subtitleSize = choice.size))
            }
            is PanelChoice.SubtitleStyleChoice -> scope.launch {
                repository.updatePlaybackSettings(settings.copy(subtitleStyle = choice.style))
            }
            is PanelChoice.Speed -> playerManager.setSpeed(choice.speed)
            is PanelChoice.Picture -> playerManager.setPictureSize(choice.size)
            is PanelChoice.Sleep -> {
                sleepEndsAtMs = if (kind == PlayerKind.LIVE) programmes.current?.endMs ?: 0L else 0L
                sleep = SleepTimer(choice.option, System.currentTimeMillis())
            }
            is PanelChoice.Timing -> playerManager.setSubtitleDelay(
                choice.stepMs?.let { uiState.subtitleDelayMs + it } ?: 0L,
            )
        }
    }

    fun context() = PlayerContext(
        kind = kind,
        controls = controls,
        paused = uiState.isPaused,
        seekable = isSeekableStream,
        columns = panel.map { it.info() },
        segments = programmes.segments,
        rail = if (kind == PlayerKind.LIVE) {
            RailInfo(tabs = channelGroups.size, items = groupChannels[remote.tab]?.size ?: 0)
        } else {
            RailInfo(tabs = seasonNumbers.size, items = episodesOn(remote.tab).size)
        },
        upNextShown = activeNextEpisode != null,
    )

    fun playEpisode(episode: EpisodeModel) {
        if (episode.episodeId != request.episodeId) triggerPlayNextEpisode(episode)
    }

    fun tune(channelKey: String) {
        if (channelKey == channel?.channelKey) {
            remote = remote.copy(level = PlayerLevel.LINE, segment = LiveSegment.NOW, zapBanner = false)
        } else {
            onPlayLive(channelKey)
        }
    }

    fun replay(programme: GuideProgrammeModel?) {
        val tuned = channel ?: return
        if (programme == null || !tuned.canReplay(programme, nowMs)) return
        scope.launch { repository.buildCatchUpPlaybackRequest(tuned.channelKey, programme)?.let(onPlayRequest) }
    }

    fun perform(action: PlayerAction) {
        when (action) {
            PlayerAction.Exit -> performCleanExit()
            PlayerAction.TogglePlay -> playerManager.togglePlayPause()
            is PlayerAction.Seek -> playerManager.seekBy(action.deltaMs)
            is PlayerAction.Zap -> onZapChannel?.invoke(action.delta)
            is PlayerAction.Activate -> when (action.control) {
                PlayerControl.START_OVER -> playerManager.seekTo(0L)
                PlayerControl.PLAY_PAUSE -> playerManager.togglePlayPause()
                PlayerControl.PREVIOUS_EPISODE -> previous?.let { playEpisode(it) }
                PlayerControl.NEXT_EPISODE -> next?.let { playEpisode(it) }
                PlayerControl.LAST_CHANNEL -> lastChannel?.let { tune(it.channelKey) }
                PlayerControl.LIVE_START_OVER ->
                    if (canReplayNow) replay(programmes.current) else onDemandCopy?.let(onWatchFromBeginningVod)
                PlayerControl.RECORD -> channel?.let {
                    onToggleRecord?.invoke(it, programmes.current)
                }
                PlayerControl.FAVORITE -> channel?.let {
                    scope.launch {
                        favorite = repository.toggleFavoriteChannel(it.channelKey)
                        onFavoriteChanged()
                    }
                }
                else -> Unit
            }
            is PlayerAction.PlayRailItem -> if (kind == PlayerKind.LIVE) {
                val list = groupChannels[action.tab]
                list?.getOrNull(action.item)?.let {
                    channelGroups.getOrNull(action.tab)?.let { group ->
                        onChannelList(list, ChannelListRef(group.subTab, group.categoryKey))
                    }
                    tune(it.channelKey)
                }
            } else {
                episodesOn(action.tab).getOrNull(action.item)?.let { playEpisode(it) }
            }
            PlayerAction.CancelUpNext -> nextEpisodeCancelled = true
            is PlayerAction.SelectRow ->
                panel.firstOrNull { it.column == action.column }?.rows?.getOrNull(action.row)?.let { choose(it.choice) }
            PlayerAction.ReplayPrevious -> replay(programmes.previous)
        }
    }

    fun apply(outcome: RemoteOutcome): Boolean {
        remote = outcome.state
        outcome.action?.let { perform(it) }
        return outcome.handled
    }

    fun dispatch(key: RemoteKey, repeat: Int = 0): Boolean {
        interactionTick++
        return apply(remoteKey(remote, key, context(), repeat))
    }

    fun click(state: RemoteState) {
        interactionTick++
        apply(remoteKey(state, RemoteKey.OK, context()))
    }

    // Online subtitles are looked up as the panel opens; a file is downloaded only when one is chosen
    val subtitlesOpen = level == PlayerLevel.PANEL && remote.column.opener == PlayerControl.SUBTITLES
    LaunchedEffect(subtitlesOpen, onlineSubtitles, request) {
        val untried = uiState.externalSubtitles.isEmpty() && uiState.subtitleSearchError == null && !uiState.isSearchingSubtitles
        if (subtitlesOpen && onlineSubtitles && untried) playerManager.searchOnlineSubtitles()
    }

    // The episode list opens on the episode that is playing
    LaunchedEffect(level, remote.tab, remote.item, seasonNumbers) {
        if (level != PlayerLevel.EPISODES || seasonNumbers.isEmpty()) return@LaunchedEffect
        val tab = remote.tab.takeIf { it >= 0 } ?: seasonNumbers.indexOf(request.seasonNumber).coerceAtLeast(0)
        val item = remote.item.takeIf { it >= 0 }
            ?: episodesOn(tab).indexOfFirst { it.episodeId == request.episodeId }.coerceAtLeast(0)
        if (tab != remote.tab || item != remote.item) remote = remote.copy(tab = tab, item = item)
    }

    // Channels open on the viewer's own list they came from, else on Favorites when the current channel is one
    LaunchedEffect(level, remote.tab, channelGroups) {
        if (level != PlayerLevel.CHANNELS) {
            groupChannels.clear()
            return@LaunchedEffect
        }
        if (channelGroups.isEmpty()) {
            channelGroups = loadChannelGroups(repository)
            return@LaunchedEffect
        }
        if (remote.tab < 0) {
            val from = channelList?.takeIf { it.isOwn }?.let { ref ->
                val tab = channelGroups.indexOfFirst { it.subTab == ref.subTab && it.categoryKey == ref.categoryKey }
                tab.takeIf {
                    tab >= 0 && repository.getLiveChannels(ref.subTab, ref.categoryKey)
                        .any { it.channelKey == channel?.channelKey }
                }
            }
            remote = remote.copy(tab = from ?: if (favorite) 0 else 1)
            return@LaunchedEffect
        }
        val group = channelGroups.getOrNull(remote.tab) ?: return@LaunchedEffect
        val list = groupChannels[remote.tab]
            ?: repository.getLiveChannels(group.subTab, group.categoryKey).also { groupChannels[remote.tab] = it }
        if (list.isEmpty()) {
            remote = remote.copy(onTabs = true, item = -1)
        } else if (remote.item < 0) {
            remote = remote.copy(item = list.indexOfFirst { it.channelKey == channel?.channelKey }.coerceAtLeast(0))
        }
    }

    LaunchedEffect(request.itemKey, request.episodeId) {
        skipSegments = emptyList()
        skipSegments = repository.getSkipSegments(request)
    }
    val segment = skipSegments.firstOrNull { uiState.positionMs in it.startMs until it.endMs - SKIP_LAST_MS }
    // Offered for a moment as the part starts, so it never sits over the picture or takes OK for long
    LaunchedEffect(segment) {
        skipOffer = segment
        delay(SKIP_OFFER_MS)
        skipOffer = null
    }

    // Digits on the remote: wait for the number to be finished, then go to that channel
    LaunchedEffect(typed) {
        if (typed.isEmpty()) return@LaunchedEffect
        typedChannel = null
        val found = typed.toIntOrNull()?.let { repository.findChannelByNumber(it) }
        typedChannel = found?.name ?: "No such channel"
        delay(TYPED_NUMBER_WAIT_MS)
        typed = ""
        found?.let { tune(it.channelKey) }
    }

    BackHandler(enabled = true) {
        stillWatching.pressed()
        when {
            stillAsk != null -> performCleanExit()
            typed.isNotEmpty() -> typed = ""
            error != null && remote.level == PlayerLevel.WATCHING -> performCleanExit()
            else -> dispatch(RemoteKey.BACK)
        }
    }

    fun handleKey(keyCode: Int, repeat: Int): Boolean {
        stillWatching.pressed()
        if (stillAsk != null) {
            when (keyCode) {
                // The buttons and Back take these themselves
                AndroidKeyEvent.KEYCODE_DPAD_LEFT, AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
                AndroidKeyEvent.KEYCODE_DPAD_UP, AndroidKeyEvent.KEYCODE_DPAD_DOWN,
                AndroidKeyEvent.KEYCODE_BACK,
                -> return false
                AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKeyEvent.KEYCODE_MEDIA_PLAY,
                AndroidKeyEvent.KEYCODE_MEDIA_PAUSE, AndroidKeyEvent.KEYCODE_SPACE,
                -> {
                    if (repeat == 0) keepWatching()
                    return true
                }
                // Changing channel answers the question by itself
                AndroidKeyEvent.KEYCODE_CHANNEL_UP, AndroidKeyEvent.KEYCODE_CHANNEL_DOWN -> Unit
                else -> return keyCode !in OkKeys
            }
        }
        val digit = when (keyCode) {
            in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> keyCode - AndroidKeyEvent.KEYCODE_0
            in AndroidKeyEvent.KEYCODE_NUMPAD_0..AndroidKeyEvent.KEYCODE_NUMPAD_9 -> keyCode - AndroidKeyEvent.KEYCODE_NUMPAD_0
            else -> null
        }
        if (digit != null && kind == PlayerKind.LIVE) {
            if (repeat == 0) typed = typedNumber(typed, digit)
            return true
        }
        when (keyCode) {
            AndroidKeyEvent.KEYCODE_LAST_CHANNEL -> {
                if (kind != PlayerKind.LIVE) return false
                lastChannel?.let { tune(it.channelKey) }
                return true
            }
            AndroidKeyEvent.KEYCODE_CHANNEL_UP, AndroidKeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (kind != PlayerKind.LIVE) return false
                interactionTick++
                return apply(zapTo(remote, if (keyCode == AndroidKeyEvent.KEYCODE_CHANNEL_UP) 1 else -1))
            }
            AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            AndroidKeyEvent.KEYCODE_SPACE,
            AndroidKeyEvent.KEYCODE_MEDIA_PLAY,
            AndroidKeyEvent.KEYCODE_MEDIA_PAUSE,
            -> {
                val wanted = when (keyCode) {
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> uiState.isPaused
                    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> !uiState.isPaused
                    else -> true
                }
                if (wanted) playerManager.togglePlayPause()
                interactionTick++
                if (remote.level == PlayerLevel.WATCHING && error == null) {
                    remote = remote.copy(level = PlayerLevel.LINE, segment = LiveSegment.NOW)
                }
                return true
            }
        }
        val offer = skipOffer
        if (offer != null && remote.level == PlayerLevel.WATCHING && error == null && keyCode in OkKeys) {
            if (repeat == 0) {
                skipOffer = null
                playerManager.seekTo(offer.endMs)
            }
            return true
        }
        // The error card drives itself with normal focus
        if (error != null && remote.level != PlayerLevel.PANEL) return false
        val key = when (keyCode) {
            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> RemoteKey.LEFT
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> RemoteKey.RIGHT
            AndroidKeyEvent.KEYCODE_DPAD_UP -> RemoteKey.UP
            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> RemoteKey.DOWN
            AndroidKeyEvent.KEYCODE_DPAD_CENTER,
            AndroidKeyEvent.KEYCODE_ENTER,
            AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
            -> RemoteKey.OK
            else -> return false
        }
        return dispatch(key, repeat)
    }

    val motion = if (reducedMotion) 0 else 180
    val fadeEnter = if (reducedMotion) fadeIn(snap()) else fadeIn(tween(motion))
    val fadeExit = if (reducedMotion) fadeOut(snap()) else fadeOut(tween(motion))
    val showLine = (level == PlayerLevel.LINE || level == PlayerLevel.CONTROLS) && error == null
    val showControls = level == PlayerLevel.CONTROLS && error == null
    val lineBottom by animateDpAsState(
        targetValue = if (showControls) 112.dp else 36.dp,
        animationSpec = if (reducedMotion) snap() else tween(motion),
        label = "lineBottom",
    )
    val currentEpisode = orderedEpisodes(seasons).firstOrNull { it.episodeId == request.episodeId }
    val colors = SlateTheme.colors

    CompositionLocalProvider(LocalRefocusTick provides refocusTick) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .onFocusChanged { if (!it.hasFocus) refocusTick++ }
            // Wraps every focus target so all keys pass through the state machine first
            .onPreviewKeyEvent { event ->
                val keyCode = event.nativeKeyEvent.keyCode
                when (event.type) {
                    KeyEventType.KeyDown -> handleKey(keyCode, event.nativeKeyEvent.repeatCount).also {
                        if (it) consumedKeys.add(keyCode)
                    }
                    // Swallow the release too, so it can't click whatever the press moved focus to
                    KeyEventType.KeyUp -> consumedKeys.remove(keyCode)
                    else -> false
                }
            },
    ) {
        // Holds focus while nothing else is on screen
        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(canvasFocusRequester)
                .focusWhen(level == PlayerLevel.WATCHING && !cardFocusWanted && error == null && stillAsk == null)
                .focusable(),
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
            val resize = when (uiState.pictureSize) {
                PictureSize.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                PictureSize.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                PictureSize.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
            // Keep subtitles above whatever covers the bottom of the picture
            val subtitleLift = with(LocalDensity.current) {
                when (level) {
                    PlayerLevel.PANEL -> 272.dp
                    PlayerLevel.LINE -> 150.dp
                    PlayerLevel.CONTROLS -> 230.dp
                    else -> 0.dp
                }.toPx()
            }
            val subtitleSize = settings.subtitleSize
            val subtitleStyle = settings.subtitleStyle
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
                    playerView.subtitleView?.applyLook(subtitleSize, subtitleStyle)
                    playerView.resizeMode = resize
                    playerView.subtitleView?.translationY = -subtitleLift
                    if (playerView.player !== exoPlayer) {
                        playerView.player = exoPlayer
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        AnimatedVisibility(
            visible = showLine,
            enter = fadeEnter,
            exit = fadeExit,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                PlayerScrim(
                    height = if (showControls) 340.dp else 250.dp,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = SlateSpace.s48, end = SlateSpace.s48, bottom = lineBottom),
                ) {
                    val engine = "VLC engine".takeIf { uiState.usingVlcFallback }
                    if (kind == PlayerKind.LIVE) {
                        if (channel != null) {
                            LiveLine(
                                channel = channel,
                                programmes = programmes,
                                favorite = favorite,
                                engine = engine,
                                nowMs = nowMs,
                                segment = remote.segment,
                                focused = level == PlayerLevel.LINE,
                                onSegment = { click(remote.copy(level = PlayerLevel.LINE, segment = it)) },
                            )
                        }
                    } else {
                        val isEpisode = kind == PlayerKind.SERIES
                        LineTitle(
                            title = if (isEpisode) {
                                currentEpisode?.title ?: request.subtitle.substringAfter("· ")
                            } else {
                                request.title
                            },
                            detail = listOfNotNull(
                                "${request.title} · Season ${request.seasonNumber}, Episode ${request.episodeNumber}"
                                    .takeIf { isEpisode },
                                request.subtitle.takeIf { kind == PlayerKind.CATCH_UP },
                                engine,
                            ).joinToString(" · "),
                        )
                        VodLine(
                            positionMs = uiState.positionMs,
                            durationMs = uiState.durationMs,
                            bufferedMs = uiState.bufferedPositionMs,
                            speed = uiState.speed,
                            seekSeconds = remote.seekSeconds,
                            focused = level == PlayerLevel.LINE,
                            onClick = { click(remote) },
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showControls,
            enter = fadeEnter,
            exit = fadeExit,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = PLAYER_CONTROLS_INSET, end = PLAYER_CONTROLS_INSET, bottom = 46.dp),
        ) {
            ControlsRow(
                controls = controls,
                focused = remote.control.takeIf { level == PlayerLevel.CONTROLS },
                paused = uiState.isPaused,
                favorite = favorite,
                recording = isRecordingChannel,
                reserveEpisodeSlots = kind == PlayerKind.SERIES && seasons.isNotEmpty(),
                label = { control ->
                    when (control) {
                        PlayerControl.START_OVER -> "Start over"
                        PlayerControl.PREVIOUS_EPISODE -> "Previous: ${previous?.title.orEmpty()}"
                        PlayerControl.BACK_10 -> "Back 10s"
                        PlayerControl.PLAY_PAUSE -> if (uiState.isPaused) "Play" else "Pause"
                        PlayerControl.FORWARD_10 -> "Forward 10s"
                        PlayerControl.NEXT_EPISODE -> "Next: ${next?.title.orEmpty()}"
                        PlayerControl.EPISODES -> "Episodes"
                        PlayerControl.RECORD -> if (isRecordingChannel) "Stop recording" else "Record"
                        PlayerControl.SUBTITLES -> "Subtitles"
                        PlayerControl.AUDIO -> "Audio"
                        PlayerControl.SOURCE -> "Settings"
                        PlayerControl.GUIDE -> "TV guide"
                        PlayerControl.CHANNELS -> "Channels"
                        PlayerControl.LAST_CHANNEL -> "Last: ${lastChannel?.channelName.orEmpty()}"
                        PlayerControl.LIVE_START_OVER -> "Start over"
                        PlayerControl.FAVORITE -> if (favorite) "Remove favorite" else "Favorite"
                    }
                },
                onClick = { click(remote.copy(level = PlayerLevel.CONTROLS, control = it)) },
            )
        }

        if (uiState.isPaused && !uiState.isBuffering && error == null &&
            (level == PlayerLevel.WATCHING || level == PlayerLevel.LINE || level == PlayerLevel.CONTROLS)
        ) {
            PauseBadge(modifier = Modifier.align(Alignment.TopCenter).padding(top = 187.dp))
        }

        if (level == PlayerLevel.EPISODES) {
            PlayerScrim(height = 430.dp, modifier = Modifier.align(Alignment.BottomCenter))
            EpisodeRail(
                seasons = seasonNumbers,
                episodes = episodesOn(remote.tab),
                playingId = request.episodeId,
                state = remote,
                onTab = { tab -> remote = remote.copy(tab = tab, item = -1, onTabs = false) },
                onPlay = { item -> click(remote.copy(item = item, onTabs = false)) },
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }

        if (level == PlayerLevel.CHANNELS) {
            PlayerScrim(height = 430.dp, modifier = Modifier.align(Alignment.BottomCenter))
            ChannelRail(
                groups = channelGroups,
                channels = groupChannels[remote.tab],
                state = remote,
                onTab = { tab -> remote = remote.copy(tab = tab, item = -1, onTabs = false) },
                onChannel = { item -> click(remote.copy(item = item, onTabs = false)) },
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }

        if (level == PlayerLevel.GUIDE) {
            PlayerGuide(
                repository = repository,
                channelKey = channel?.channelKey,
                isKidsProfile = isKidsProfile,
                onPlayLive = { tune(it) },
                onPlayRequest = onPlayRequest,
            )
        }

        val statusText = uiState.statusMessage
        if (!statusText.isNullOrBlank() && error == null) {
            PlayerChip(
                text = statusText,
                showSpinner = uiState.isBuffering,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = SlateSpace.s32),
            )
        }
        if (statusText.isNullOrBlank() && uiState.isBuffering && error == null && level != PlayerLevel.GUIDE) {
            PlayerChip(text = "Buffering…", showSpinner = true, modifier = Modifier.align(Alignment.Center))
        }
        if (level == PlayerLevel.WATCHING && remote.seekSeconds != 0 && error == null) {
            PlayerChip(
                text = seekLabel(remote.seekSeconds),
                large = true,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = SlateSpace.s48, bottom = SlateSpace.s44),
            )
        }

        skipOffer?.takeIf { level == PlayerLevel.WATCHING && error == null }?.let { offer ->
            SkipChip(
                text = offer.label,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = SlateSpace.s48, bottom = SlateSpace.s44),
            )
        }
        if (typed.isNotEmpty()) {
            PlayerChip(
                text = listOfNotNull(typed, typedChannel).joinToString("  "),
                large = true,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = SlateSpace.s48, top = SlateSpace.s44),
            )
        }

        // Next Episode Floating Card (final 15s or post-end countdown)
        if (activeNextEpisode != null) {
            NextEpisodeCard(
                nextEpisode = activeNextEpisode,
                countdownSec = nextEpisodeCountdownSec,
                playNextFocusRequester = nextEpisodePlayFocusRequester,
                onFocusChanged = {},
                onPlayNext = { triggerPlayNextEpisode(activeNextEpisode) },
                onCancel = { nextEpisodeCancelled = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = SlateSpace.s44,
                        bottom = when (level) {
                            PlayerLevel.CONTROLS -> 270.dp
                            PlayerLevel.LINE -> 190.dp
                            else -> 36.dp
                        },
                    ),
            )
        }

        if (level == PlayerLevel.PANEL) {
            PlayerPanel(
                columns = panel,
                state = remote,
                onChoose = { column, row ->
                    click(remote.copy(level = PlayerLevel.PANEL, column = column, row = row))
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // Error Recovery Card (hidden while user picks an alternate source in drawer)
        val errorMsg = uiState.errorMessage
        if (!errorMsg.isNullOrBlank() && level != PlayerLevel.PANEL) {
            PlaybackErrorOverlay(
                message = errorMsg,
                hasMultipleSources = request.sources.size > 1,
                usingVlcFallback = uiState.usingVlcFallback,
                retryFocusRequester = retryFocusRequester,
                onRetry = { playerManager.retryCurrentSource() },
                onTryVlc = { playerManager.togglePlaybackEngine() },
                onOpenSources = {
                    apply(openPanel(remote, PanelColumn.SOURCE, context(), PlayerLevel.WATCHING))
                },
                onExit = { performCleanExit() },
                modifier = Modifier.align(Alignment.Center),
            )
        }

        stillAsk?.let { ask ->
            StillWatchingPrompt(
                title = request.title,
                pictureBehind = !ask.released,
                onKeepWatching = ::keepWatching,
                onStop = ::performCleanExit,
            )
        }
    }
    }
    if (settings.matchFrameRate) {
        MatchFrameRate(playerManager, "$streamTriggerKey:${uiState.activeSourceIndex}:${uiState.usingVlcFallback}")
    }
}
