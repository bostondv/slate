@file:OptIn(ExperimentalLayoutApi::class)

package com.slate.tv.ui.touch

import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.ViewCarousel
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.slate.tv.BuildConfig
import com.slate.tv.domain.ChannelListRef
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.player.ChannelGroup
import com.slate.tv.player.EpisodeEndEffects
import com.slate.tv.player.LiveChannelReports
import com.slate.tv.player.MatchFrameRate
import com.slate.tv.player.OSD_AUTO_HIDE_MS
import com.slate.tv.player.PanelChoice
import com.slate.tv.player.PanelColumn
import com.slate.tv.player.PlayerChip
import com.slate.tv.player.PlayerControl
import com.slate.tv.player.PlayerKind
import com.slate.tv.player.PlayerSurface
import com.slate.tv.player.ProgressAutoSave
import com.slate.tv.player.SleepOption
import com.slate.tv.player.SleepTimer
import com.slate.tv.player.SleepTimerEffects
import com.slate.tv.player.SlatePlayerManager
import com.slate.tv.player.StillWatching
import com.slate.tv.player.StillWatchingAsk
import com.slate.tv.player.StillWatchingTimers
import com.slate.tv.player.applyPanelChoice
import com.slate.tv.player.canReplay
import com.slate.tv.player.liveProgrammes
import com.slate.tv.player.loadChannelGroups
import com.slate.tv.player.panelColumns
import com.slate.tv.player.playerControls
import com.slate.tv.player.playerKind
import com.slate.tv.player.previousEpisode
import com.slate.tv.player.rememberEpisodeEnd
import com.slate.tv.player.rememberLiveNow
import com.slate.tv.player.rememberSkipOffer
import com.slate.tv.player.rememberWallClock
import com.slate.tv.player.resumeAfterAsk
import com.slate.tv.player.saveIfWatched
import com.slate.tv.player.seekLabel
import com.slate.tv.player.shortDuration
import com.slate.tv.player.streamTriggerKey
import com.slate.tv.ui.PlayerActions
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SEEK_FLASH_MS = 1_400L
private val SIDE_LIST_WIDTH = 372.dp

/** One control under or over the picture. */
private class Control(
    val icon: ImageVector,
    val label: String,
    val picked: Boolean = false,
    val locked: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Playback on a phone or tablet. The picture sits over (or beside) what is on and the channel or episode
 * list, or fills the screen; it stays one and the same view through both, and through picture-in-picture,
 * so turning the device never restarts the stream. The session itself is the TV player's (PlayerSession).
 */
@Composable
internal fun TouchPlayerScreen(
    env: TouchEnv,
    request: PlaybackRequest,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    TouchPlayer(env.playerManager, env.repository, request, actions, modifier)
}

@Composable
internal fun TouchPlayer(
    playerManager: SlatePlayerManager,
    repository: SlateRepositoryContract,
    request: PlaybackRequest,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    val uiState by playerManager.uiState.collectAsState()
    val exoPlayer by playerManager.playerFlow.collectAsState()
    val settings by repository.playbackSettings.collectAsState()

    val latestState by rememberUpdatedState(uiState)
    val latestRequest by rememberUpdatedState(request)
    val latestActions by rememberUpdatedState(actions)

    val colors = SlateTheme.colors
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val kind = playerKind(request)
    val isLive = kind == PlayerKind.LIVE
    val seekable = request.mediaType != MediaType.LIVE_TV || request.isCatchUp
    val streamKey = remember(request) { streamTriggerKey(request) }

    var panel by remember { mutableStateOf<TouchPanel?>(null) }
    var drilled by remember { mutableStateOf<PanelColumn?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var touches by remember { mutableIntStateOf(0) }
    var scrubbing by remember { mutableStateOf(false) }
    var lock by remember { mutableStateOf(PlayerLock()) }
    var chosenFull by remember { mutableStateOf<Boolean?>(null) }
    var turnedByButton by remember { mutableStateOf(false) }
    var skippedSeconds by remember { mutableIntStateOf(0) }
    var skipNonce by remember { mutableIntStateOf(0) }
    var videoBounds by remember { mutableStateOf<android.graphics.Rect?>(null) }

    var sleep by remember { mutableStateOf(SleepTimer()) }
    var sleepEndsAtMs by remember { mutableLongStateOf(0L) }
    val stillWatching = remember { StillWatching(SystemClock::elapsedRealtime) }
    var stillAsk by remember { mutableStateOf<StillWatchingAsk?>(null) }
    var seasons by remember(request.itemKey) { mutableStateOf<Map<Int, List<EpisodeModel>>>(emptyMap()) }
    var seasonTab by remember(request.itemKey) { mutableIntStateOf(-1) }

    // Live: the channel being watched, the one before it, and what is on around now
    val channel = request.liveChannel?.takeIf { request.mediaType == MediaType.LIVE_TV }
    var tunedChannel by remember { mutableStateOf<LiveCardModel?>(null) }
    var lastChannel by remember { mutableStateOf<LiveCardModel?>(null) }
    var favorite by remember(channel?.channelKey) { mutableStateOf(channel?.isFavorite == true) }
    LaunchedEffect(channel?.channelKey) {
        val tuned = channel ?: return@LaunchedEffect
        if (tunedChannel != null && tunedChannel?.channelKey != tuned.channelKey) lastChannel = tunedChannel
        tunedChannel = tuned
    }
    val live = rememberLiveNow(repository, channel)
    val nowMs = live.nowMs
    val programmes = liveProgrammes(live.schedule, nowMs)
    val clock = rememberWallClock()

    fun performCleanExit() {
        saveIfWatched(latestRequest, latestState, latestActions.onSaveProgress)
        playerManager.stopAndRelease()
        latestActions.onExit()
    }

    val episodeEnd = rememberEpisodeEnd(request)

    fun playNext(next: EpisodeModel) {
        val state = latestState
        if (state.durationMs > 0L) {
            val position = if (state.episodeEnded) state.durationMs else state.positionMs
            latestActions.onSaveProgress(position, state.durationMs)
        }
        latestActions.onPlayNextEpisode(next)
    }

    LaunchedEffect(streamKey) {
        stillAsk = null
        panel = null
        drilled = null
        controlsVisible = true
        playerManager.play(request)
    }
    LaunchedEffect(request.itemKey, request.mediaType) {
        if (request.mediaType == MediaType.SERIES) seasons = repository.getSeriesEpisodes(request.itemKey)
    }

    val underWay = isUnderWay(uiState.isPlaying, uiState.isBuffering, uiState.isPaused)
    // The screen stays on only while something is playing
    DisposableEffect(view) {
        val before = view.keepScreenOn
        onDispose {
            view.keepScreenOn = before
            saveIfWatched(latestRequest, latestState, latestActions.onSaveProgress)
            playerManager.stopAndRelease()
        }
    }
    LaunchedEffect(underWay) { view.keepScreenOn = underWay }

    // Out of sight (and not in the small window): let go of the only provider connection until the app returns
    DisposableEffect(view) {
        val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    saveIfWatched(latestRequest, latestState, latestActions.onSaveProgress)
                    playerManager.releaseForBackground()
                }
                Lifecycle.Event.ON_START -> {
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

    ProgressAutoSave(request, { latestState }, { position, duration -> latestActions.onSaveProgress(position, duration) })
    LiveChannelReports(request, uiState, { latestState }, actions.onLiveWatchObserved) { latestActions.onLiveChannelDead(it) }

    val sleepAtEnd = sleep.option == SleepOption.END
    SleepTimerEffects(sleep, sleepEndsAtMs, uiState.hasEnded) { performCleanExit() }
    EpisodeEndEffects(episodeEnd, request, uiState, sleepAtEnd) {
        // Nothing may be streaming while the question waits, so ask before the next episode opens
        val next = request.nextEpisode ?: return@EpisodeEndEffects
        if (settings.askStillWatching && stillWatching.askBeforeNextEpisode()) {
            val state = latestState
            if (state.durationMs > 0L) latestActions.onSaveProgress(state.durationMs, state.durationMs)
            stillAsk = StillWatchingAsk(released = true)
            panel = null
            playerManager.releaseStream()
        } else {
            playNext(next)
        }
    }
    StillWatchingTimers(
        stillWatching = stillWatching,
        request = request,
        askEnabled = settings.askStillWatching,
        ask = stillAsk,
        setAsk = { stillAsk = it },
        latestState = { latestState },
        playerManager = playerManager,
        onAsk = { panel = null },
    )

    fun keepWatching() {
        val ask = stillAsk ?: return
        stillAsk = null
        stillWatching.pressed()
        resumeAfterAsk(ask, request, playerManager) { request.nextEpisode?.let(::playNext) }
    }

    fun playPause() {
        if (stillAsk != null) keepWatching() else playerManager.togglePlayPause()
    }

    val error = uiState.errorMessage
    // A question or a failure needs an answer, so the lock gives way to it
    LaunchedEffect(stillAsk != null, error != null) {
        if (stillAsk != null || error != null) lock = lock.on(LockEvent.NEEDS_ANSWER)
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
        canFavorite = channel != null && !actions.isKidsProfile,
        canRecord = channel != null && !actions.isKidsProfile && actions.onToggleRecord != null,
        hasPrevious = previous != null,
        hasNext = next != null,
        hasEpisodes = seasons.isNotEmpty(),
        hasSubtitles = !isLive || uiState.subtitleTracks.isNotEmpty(),
        hasAudio = uiState.audioTracks.isNotEmpty(),
    )
    val seasonNumbers = seasons.keys.sorted()
    val shownSeason = seasonTab.takeIf { it >= 0 } ?: seasonNumbers.indexOf(request.seasonNumber).coerceAtLeast(0)
    val seasonEpisodes = seasonNumbers.getOrNull(shownSeason)?.let { seasons[it] }.orEmpty().sortedBy { it.episodeNumber }

    val onlineSubtitles = !isLive && BuildConfig.CLOUD_HOST.isNotBlank()
    val columns = panelColumns(
        kind,
        request.sources,
        uiState,
        sleep.option,
        canSleepToEnd = !isLive || programmes.current != null,
        onlineSearch = onlineSubtitles,
        subtitleSize = settings.subtitleSize,
        subtitleStyle = settings.subtitleStyle,
    )

    fun choose(choice: PanelChoice) {
        applyPanelChoice(choice, playerManager, uiState, settings, repository, scope) { option ->
            sleepEndsAtMs = if (isLive) programmes.current?.endMs ?: 0L else 0L
            sleep = SleepTimer(option, System.currentTimeMillis())
        }
        if (choice is PanelChoice.Source) panel = null
    }

    // Online subtitles are looked up as the list opens; a file is downloaded only when one is chosen
    val subtitlesOpen = panel == TouchPanel.SUBTITLES
    LaunchedEffect(subtitlesOpen, onlineSubtitles, request) {
        val untried = uiState.externalSubtitles.isEmpty() && uiState.subtitleSearchError == null && !uiState.isSearchingSubtitles
        if (subtitlesOpen && onlineSubtitles && untried) playerManager.searchOnlineSubtitles()
    }

    fun tune(channelKey: String) {
        panel = null
        if (channelKey != channel?.channelKey) latestActions.onPlayLive(channelKey)
    }

    fun replay(programme: GuideProgrammeModel?) {
        val tuned = channel ?: return
        if (programme == null || !tuned.canReplay(programme, nowMs)) return
        panel = null
        scope.launch { repository.buildCatchUpPlaybackRequest(tuned.channelKey, programme)?.let(latestActions.onPlayRequest) }
    }

    fun playEpisode(episode: EpisodeModel) {
        panel = null
        if (episode.episodeId != request.episodeId) playNext(episode)
    }

    fun open(which: TouchPanel) {
        drilled = null
        panel = which
    }

    fun skipBy(deltaMs: Long) {
        playerManager.seekBy(deltaMs)
        val seconds = (deltaMs / 1_000L).toInt()
        skippedSeconds = if (skippedSeconds > 0 == seconds > 0) skippedSeconds + seconds else seconds
        skipNonce++
    }
    LaunchedEffect(skipNonce) {
        delay(SEEK_FLASH_MS)
        skippedSeconds = 0
    }

    // Channel groups and the open group's channels, for the list beside the picture and the channel sheet
    var groups by remember { mutableStateOf<List<ChannelGroup>>(emptyList()) }
    var groupTab by remember { mutableIntStateOf(-1) }
    val groupChannels = remember { mutableStateMapOf<Int, List<LiveCardModel>>() }
    val minute = nowMs / 60_000L
    LaunchedEffect(isLive) {
        if (isLive) groups = loadChannelGroups(repository)
    }
    // Opens on the viewer's own list they came from, else on Favorites when the current channel is one
    LaunchedEffect(groups, groupTab) {
        if (groups.isEmpty() || groupTab >= 0) return@LaunchedEffect
        val from = actions.channelList?.takeIf { it.isOwn }?.let { ref ->
            val tab = groups.indexOfFirst { it.subTab == ref.subTab && it.categoryKey == ref.categoryKey }
            tab.takeIf {
                tab >= 0 && repository.getLiveChannels(ref.subTab, ref.categoryKey).any { it.channelKey == channel?.channelKey }
            }
        }
        groupTab = from ?: if (favorite) 0 else 1
    }
    LaunchedEffect(groups, groupTab, channel?.channelKey, favorite, minute) {
        val group = groups.getOrNull(groupTab) ?: return@LaunchedEffect
        groupChannels[groupTab] = repository.getLiveChannels(group.subTab, group.categoryKey)
    }

    fun pickChannel(item: LiveCardModel) {
        val list = groupChannels[groupTab]
        val group = groups.getOrNull(groupTab)
        if (list != null && group != null) latestActions.onChannelList(list, ChannelListRef(group.subTab, group.categoryKey))
        tune(item.channelKey)
    }

    val skip = rememberSkipOffer(repository, request, uiState.positionMs)

    val inPip = rememberPictureInPicture(
        allowed = pipAllowed(supported = true, playing = underWay, error = error, asking = stillAsk != null),
        paused = uiState.isPaused,
        videoAspect = uiState.videoAspect,
        videoBounds = videoBounds,
        onPlayPause = ::playPause,
        onClosed = ::performCleanExit,
    )
    MediaButtonSession(
        buttons = MediaButtons(
            onPlay = { if (latestState.isPaused || stillAsk != null) playPause() },
            onPause = { if (!latestState.isPaused && stillAsk == null) playPause() },
            onToggle = ::playPause,
            onNext = { if (isLive) latestActions.onZapChannel(1) else next?.let(::playEpisode) },
            onPrevious = { if (isLive) latestActions.onZapChannel(-1) else previous?.let(::playEpisode) },
            onSeekBy = { if (seekable) playerManager.seekBy(it) },
        ),
        paused = uiState.isPaused,
        positionMs = { latestState.positionMs },
    )
    VlcAudioGuard(
        active = uiState.usingVlcFallback && stillAsk?.released != true,
        paused = { latestState.isPaused },
        togglePlay = { playerManager.togglePlayPause() },
    )

    val turnsWithDevice = LocalConfiguration.current.smallestScreenWidthDp < 600
    val turn = rememberScreenTurn(lock.locked)
    val screenReader = remember(context) {
        context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
    }

    // Controls leave the picture alone after a moment of playback
    LaunchedEffect(controlsVisible, uiState.isPlaying, touches, panel, scrubbing, error) {
        if (controlsVisible && uiState.isPlaying && panel == null && !scrubbing && error == null && !screenReader) {
            delay(OSD_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .pointerInput(Unit) {
                // Any touch counts as someone watching, and holds the controls up
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    stillWatching.pressed()
                    touches++
                }
            },
    ) {
        val landscape = maxWidth > maxHeight
        val full = inPip || isFullScreen(turnsWithDevice, landscape, chosenFull, isLive)
        val split = !full && landscape && maxWidth >= 840.dp
        val wide = landscape && maxWidth >= 600.dp
        val top = if (full) 0.dp else WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
        val sides = if (full) {
            Modifier
        } else {
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        }

        LaunchedEffect(full) { if (!full && turn.forced == null) turnedByButton = false }
        HideSystemBars(full && !inPip)

        fun enterFull() {
            if (turnsWithDevice) {
                turn.force(landscape = true)
                turnedByButton = true
            } else {
                chosenFull = true
            }
        }

        fun leaveFull() {
            if (turnsWithDevice) {
                turn.force(landscape = false)
                turnedByButton = false
            } else {
                chosenFull = false
            }
        }

        /** Back and the on-screen arrow: out of the list, then out of the full screen that was asked for, then out. */
        fun back() {
            when {
                lock.locked -> lock = lock.on(LockEvent.BACK)
                stillAsk != null -> performCleanExit()
                drilled != null && panel != null -> drilled = null
                panel != null -> panel = null
                error != null -> performCleanExit()
                full && (if (turnsWithDevice) turnedByButton else chosenFull == true) -> leaveFull()
                else -> performCleanExit()
            }
        }
        BackHandler {
            stillWatching.pressed()
            back()
        }

        fun toggleFavorite() {
            val tuned = channel ?: return
            scope.launch {
                favorite = repository.toggleFavoriteChannel(tuned.channelKey)
                latestActions.onFavoriteChanged()
            }
        }

        fun control(action: PlayerControl, inFull: Boolean): Control? = when (action) {
            PlayerControl.START_OVER -> Control(Icons.AutoMirrored.Rounded.Undo, "Start over") { playerManager.seekTo(0L) }
            PlayerControl.LIVE_START_OVER -> Control(Icons.Outlined.History, "Start over") {
                if (canReplayNow) replay(programmes.current) else onDemandCopy?.let(latestActions.onWatchFromBeginningVod)
            }
            PlayerControl.FAVORITE -> Control(
                if (favorite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                "Favorite",
                onClick = ::toggleFavorite,
            )
            PlayerControl.RECORD -> Control(
                Icons.Outlined.FiberManualRecord,
                if (actions.isRecordingChannel) "Stop recording" else "Record",
                locked = actions.recordLocked,
            ) { channel?.let { latestActions.onToggleRecord?.invoke(it, programmes.current) } }
            PlayerControl.LAST_CHANNEL -> Control(Icons.AutoMirrored.Rounded.Undo, "Last channel") {
                lastChannel?.let { tune(it.channelKey) }
            }
            PlayerControl.CHANNELS -> Control(Icons.Outlined.Tv, "Channels", panel == TouchPanel.CHANNELS) {
                open(TouchPanel.CHANNELS)
            }.takeIf { inFull }
            PlayerControl.GUIDE -> Control(Icons.Outlined.CalendarMonth, "Guide", panel == TouchPanel.GUIDE) {
                open(TouchPanel.GUIDE)
            }
            PlayerControl.EPISODES -> Control(Icons.Outlined.ViewCarousel, "Episodes", panel == TouchPanel.EPISODES) {
                seasonTab = -1
                open(TouchPanel.EPISODES)
            }.takeIf { inFull }
            PlayerControl.SUBTITLES -> Control(Icons.Outlined.ClosedCaption, "Subtitles", panel == TouchPanel.SUBTITLES) {
                open(TouchPanel.SUBTITLES)
            }
            PlayerControl.AUDIO -> Control(Icons.Outlined.GraphicEq, "Audio", panel == TouchPanel.AUDIO) {
                open(TouchPanel.AUDIO)
            }
            PlayerControl.SOURCE -> Control(Icons.Outlined.Tune, "Settings", panel == TouchPanel.SETTINGS) {
                open(TouchPanel.SETTINGS)
            }
            // These sit in the middle of the picture
            PlayerControl.BACK_10, PlayerControl.PLAY_PAUSE, PlayerControl.FORWARD_10,
            PlayerControl.PREVIOUS_EPISODE, PlayerControl.NEXT_EPISODE,
            -> null
        }

        val isEpisode = kind == PlayerKind.SERIES
        val currentEpisode = seasons.values.flatten().firstOrNull { it.episodeId == request.episodeId }
        val local = request.sources.getOrNull(uiState.activeSourceIndex)?.streamUrl?.startsWith("file:") == true
        val title = when {
            isLive -> programmes.current?.title ?: channel?.nowTitle?.ifBlank { channel.channelName } ?: request.title
            isEpisode -> currentEpisode?.title ?: request.subtitle.substringAfter("· ")
            else -> request.title
        }
        val detail = listOfNotNull(
            "${request.title} · Season ${request.seasonNumber}, Episode ${request.episodeNumber}".takeIf { isEpisode },
            request.subtitle.takeIf { !isEpisode && !isLive && it.isNotBlank() },
            channel?.let { listOfNotNull(it.channelNum.takeIf { n -> n > 0 }?.toString(), it.channelName).joinToString(" ") },
            "Playing from this ${if (turnsWithDevice) "phone" else "tablet"}".takeIf { local },
            "VLC engine".takeIf { uiState.usingVlcFallback },
        ).joinToString(" · ")

        val videoWidth = if (split) maxWidth - SIDE_LIST_WIDTH else maxWidth
        val videoHeight = if (full) {
            maxHeight
        } else {
            (videoWidth * 9f / 16f).coerceAtMost((maxHeight - top) * if (split) 0.64f else 0.5f)
        }
        val frame = sides.padding(top = top).size(videoWidth, videoHeight)

        // The same view full screen, beside the list and in the small window
        Box(
            frame.background(colors.canvas).onGloballyPositioned { coordinates ->
                if (inPip) return@onGloballyPositioned
                val bounds = coordinates.boundsInWindow()
                videoBounds = android.graphics.Rect(
                    bounds.left.toInt(), bounds.top.toInt(), bounds.right.toInt(), bounds.bottom.toInt(),
                )
            },
        ) {
            PlayerSurface(
                playerManager = playerManager,
                uiState = uiState,
                exoPlayer = exoPlayer,
                settings = settings,
                subtitleLift = if (full && controlsVisible && !inPip && !lock.locked) 110.dp else 0.dp,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (inPip) return@BoxWithConstraints

        val chrome = controlsVisible && error == null && stillAsk == null && !lock.locked
        val canSkip by rememberUpdatedState(seekable)
        // Tap shows or hides the controls; a double tap at either side skips
        Box(
            frame.pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { offset ->
                        val jump = doubleTapSkipMs(offset.x, size.width.toFloat(), canSkip)
                        if (jump != null) skipBy(jump) else controlsVisible = !controlsVisible
                    },
                    onTap = { controlsVisible = !controlsVisible },
                )
            },
        )

        val transport: @Composable (Modifier) -> Unit = { place ->
            Row(
                modifier = place,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (full) SlateSpace.s36 else SlateSpace.s8),
            ) {
                if (isLive) TransportButton(Icons.Outlined.SkipPrevious, "Previous channel", { actions.onZapChannel(-1) })
                if (previous != null) TransportButton(Icons.Outlined.SkipPrevious, "Previous episode", { playEpisode(previous) })
                if (seekable) TransportButton(Icons.Outlined.Replay10, "Back 10 seconds", { skipBy(-SKIP_TAP_MS) })
                TransportButton(
                    if (uiState.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    if (uiState.isPaused) "Play" else "Pause",
                    { playerManager.togglePlayPause() },
                    large = true,
                )
                if (seekable) TransportButton(Icons.Outlined.Forward10, "Forward 10 seconds", { skipBy(SKIP_TAP_MS) })
                if (next != null) TransportButton(Icons.Outlined.SkipNext, "Next episode", { playEpisode(next) })
                if (isLive) TransportButton(Icons.Outlined.SkipNext, "Next channel", { actions.onZapChannel(1) })
            }
        }
        val timeline: @Composable (Modifier) -> Unit = { place ->
            if (isLive) {
                TouchLiveTimeline(
                    programmes = programmes,
                    nowMs = nowMs,
                    fallbackTitle = channel?.nowTitle.orEmpty(),
                    clock = clock,
                    onReplayPrevious = programmes.previous
                        ?.takeIf { channel?.canReplay(it, nowMs) == true }
                        ?.let { { replay(it) } },
                    modifier = place,
                )
            } else {
                ScrubBar(
                    positionMs = uiState.positionMs,
                    durationMs = uiState.durationMs,
                    bufferedMs = uiState.bufferedPositionMs,
                    onSeek = { playerManager.seekTo(it) },
                    onScrubbing = { scrubbing = it },
                    modifier = place,
                )
            }
        }

        Box(frame) {
            val status = uiState.statusMessage
            if (chrome && !full) {
                Box(Modifier.fillMaxSize().background(colors.canvas.copy(alpha = 0.45f)))
                TouchIconButton(Icons.Rounded.KeyboardArrowDown, "Close player", ::performCleanExit, Modifier.align(Alignment.TopStart))
                transport(Modifier.align(Alignment.Center))
                Row(Modifier.align(Alignment.BottomEnd)) {
                    if (PlayerControl.SUBTITLES in controls) {
                        TouchIconButton(Icons.Outlined.ClosedCaption, "Subtitles", { open(TouchPanel.SUBTITLES) })
                    }
                    TouchIconButton(Icons.Rounded.Fullscreen, "Full screen", ::enterFull)
                }
            }
            if (status.isNullOrBlank() && uiState.isBuffering && error == null) {
                if (!chrome) SlateSpinner()
            } else if (!status.isNullOrBlank() && error == null) {
                PlayerChip(
                    text = status,
                    showSpinner = uiState.isBuffering,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = SlateSpace.s48),
                )
            }
            if (skippedSeconds != 0) {
                PlayerChip(
                    text = seekLabel(skippedSeconds),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (full) 150.dp else SlateSpace.s8),
                )
            }
            val offer = skip.segment
            if (offer != null && error == null && stillAsk == null && panel == null && !lock.locked) {
                TouchPrimaryButton(
                    label = offer.label,
                    icon = Icons.Rounded.FastForward,
                    onClick = {
                        skip.segment = null
                        playerManager.seekTo(offer.endMs)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = SlateSpace.s16, bottom = if (full && chrome) 150.dp else SlateSpace.s48),
                )
            }
        }

        if (chrome && full) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to colors.canvas.copy(alpha = 0.85f),
                        0.3f to Color.Transparent,
                        0.55f to Color.Transparent,
                        1f to colors.canvas.copy(alpha = 0.92f),
                    ),
                ),
            )
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = SlateSpace.s16)) {
                Row(Modifier.fillMaxWidth().align(Alignment.TopStart).padding(top = SlateSpace.s8)) {
                    TouchIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", ::back)
                    Column(Modifier.weight(1f).padding(horizontal = SlateSpace.s8)) {
                        Text(
                            title,
                            style = TouchType.pageTitle.copy(fontSize = TouchType.pageTitle.fontSize * 0.8f),
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                        if (detail.isNotBlank()) {
                            Text(detail, style = TouchType.meta, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TouchIconButton(Icons.Outlined.Lock, "Lock screen", {
                        panel = null
                        lock = lock.on(LockEvent.LOCK)
                    })
                    TouchIconButton(Icons.Rounded.FullscreenExit, "Exit full screen", ::leaveFull)
                }
                transport(Modifier.align(Alignment.Center))
                Column(Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(bottom = SlateSpace.s8)) {
                    timeline(Modifier.fillMaxWidth())
                    val left = listOf(
                        PlayerControl.START_OVER, PlayerControl.LIVE_START_OVER, PlayerControl.FAVORITE,
                        PlayerControl.RECORD, PlayerControl.LAST_CHANNEL,
                    )
                    val buttons: @Composable (List<PlayerControl>) -> Unit = { wanted ->
                        FlowRow {
                            wanted.filter { it in controls }.mapNotNull { control(it, inFull = true) }.forEach {
                                PlayerControlButton(it.icon, it.label, it.onClick, picked = it.picked, locked = it.locked)
                            }
                        }
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        buttons(left)
                        buttons(
                            listOf(
                                PlayerControl.CHANNELS, PlayerControl.GUIDE, PlayerControl.EPISODES,
                                PlayerControl.SUBTITLES, PlayerControl.AUDIO, PlayerControl.SOURCE,
                            ),
                        )
                    }
                }
            }
        }

        // What is on, under or beside the picture
        if (!full) {
            val header: @Composable () -> Unit = {
                WatchHeader(
                    title = title,
                    detail = detail,
                    channel = channel,
                    live = isLive,
                    clockText = clock(nowMs).takeIf { split && isLive },
                )
                timeline(Modifier.fillMaxWidth().padding(horizontal = touchEdge()))
                val order = listOf(
                    PlayerControl.START_OVER, PlayerControl.LIVE_START_OVER, PlayerControl.FAVORITE,
                    PlayerControl.RECORD, PlayerControl.LAST_CHANNEL, PlayerControl.GUIDE,
                    PlayerControl.SUBTITLES, PlayerControl.AUDIO, PlayerControl.SOURCE,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = SlateSpace.s8, vertical = SlateSpace.s4),
                    horizontalArrangement = Arrangement.SpaceAround,
                ) {
                    order.filter { it in controls }.mapNotNull { control(it, inFull = false) }.forEach {
                        TouchIconAction(
                            it.icon,
                            it.label,
                            it.onClick,
                            on = if (it.label == "Favorite") favorite else null,
                            locked = it.locked,
                        )
                    }
                }
            }
            val seasonsTabs: @Composable () -> Unit = {
                TouchTabs(seasonNumbers.map { "Season $it" }, shownSeason, { seasonTab = it }, plain = true)
            }
            val channelTabs: @Composable () -> Unit = {
                TouchTabs(groups.map { it.label }, groupTab, { groupTab = it }, plain = true)
            }
            val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val rows: LazyListScope.() -> Unit = {
                if (isLive) {
                    channelRows(groupChannels[groupTab], channel?.channelKey, ::pickChannel)
                } else if (isEpisode) {
                    episodeRows(seasonEpisodes, request.episodeId, ::playEpisode)
                }
            }
            if (split) {
                Column(
                    sides
                        .padding(top = top + videoHeight)
                        .width(videoWidth)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = bottom),
                ) { header() }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .width(SIDE_LIST_WIDTH)
                        .fillMaxSize()
                        .background(colors.rail)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)),
                ) {
                    Column {
                        if (isLive) channelTabs() else if (isEpisode) seasonsTabs()
                        LazyColumn(contentPadding = PaddingValues(bottom = bottom), content = rows)
                    }
                }
            } else {
                LazyColumn(
                    modifier = sides.padding(top = top + videoHeight).fillMaxSize(),
                    contentPadding = PaddingValues(bottom = bottom),
                ) {
                    item { header() }
                    if (isLive) item { channelTabs() } else if (isEpisode) item { seasonsTabs() }
                    rows()
                }
            }
        }

        // Next episode, in the last seconds or counting down after the end
        val upNext = next?.takeIf {
            !episodeEnd.cancelled && !sleepAtEnd && stillAsk == null && error == null &&
                panel == null && !lock.locked && episodeEnd.showsPrompt(uiState)
        }
        if (upNext != null) {
            UpNextCard(
                episode = upNext,
                seconds = episodeEnd.promptSeconds(uiState),
                onPlay = { playNext(upNext) },
                onCancel = { episodeEnd.cancelled = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(SlateSpace.s16)
                    .padding(bottom = if (full && chrome) 130.dp else 0.dp),
            )
        }

        val open = panel
        if (open != null && !lock.locked) {
            val view = touchPanel(columns, open, drilled)
            val sheetTitle = when (open) {
                TouchPanel.EPISODES -> "Episodes"
                TouchPanel.CHANNELS -> "Channels"
                TouchPanel.GUIDE -> "Guide"
                else -> view.title
            }
            PlayerSheet(
                title = sheetTitle,
                side = wide,
                onClose = { panel = null },
                onBack = { drilled = null }.takeIf { view.canGoBack && drilled != null },
                modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
                tabs = when (open) {
                    TouchPanel.EPISODES -> {
                        { TouchTabs(seasonNumbers.map { "Season $it" }, shownSeason, { seasonTab = it }, plain = true) }
                    }
                    TouchPanel.CHANNELS -> {
                        { TouchTabs(groups.map { it.label }, groupTab, { groupTab = it }, plain = true) }
                    }
                    else -> null
                },
            ) {
                when (open) {
                    TouchPanel.EPISODES -> episodeRows(seasonEpisodes, request.episodeId, ::playEpisode)
                    TouchPanel.CHANNELS -> channelRows(groupChannels[groupTab], channel?.channelKey, ::pickChannel)
                    TouchPanel.GUIDE -> guideRows(live.schedule, nowMs, channel, clock, ::replay) { panel = null }
                    else -> {
                        items(view.rows) { row ->
                            SheetChoice(row.label, row.detail, row.selected) { choose(row.choice) }
                        }
                        items(view.links) { link -> SheetLink(link.title, link.value) { drilled = link.column } }
                        val note = view.note ?: "Nothing to choose here.".takeIf { view.rows.isEmpty() && view.links.isEmpty() }
                        if (note != null) item { SheetNote(note) }
                    }
                }
            }
        }

        if (error != null && panel == null && stillAsk == null) {
            PlayerPrompt("Can't play this", error, seeThrough = false) {
                TouchPrimaryButton("Try again", { playerManager.retryCurrentSource() }, Modifier.fillMaxWidth())
                TouchSecondaryButton(
                    if (uiState.usingVlcFallback) "Try the Media3 player" else "Try the VLC player",
                    { playerManager.togglePlaybackEngine() },
                )
                if (request.sources.size > 1) {
                    TouchSecondaryButton("Switch source", {
                        drilled = PanelColumn.SOURCE
                        panel = TouchPanel.SETTINGS
                    })
                }
                TouchSecondaryButton("Close", ::performCleanExit)
            }
        }

        stillAsk?.let { ask ->
            PlayerPrompt("Still watching?", request.title, seeThrough = !ask.released) {
                TouchPrimaryButton("Keep watching", ::keepWatching, Modifier.fillMaxWidth())
                TouchSecondaryButton("Stop", ::performCleanExit)
            }
        }

        if (lock.locked) {
            LockOverlay(lock, { lock = lock.on(it) }, alwaysShowPadlock = screenReader)
        }
    }

    if (settings.matchFrameRate) {
        MatchFrameRate(playerManager, "$streamKey:${uiState.activeSourceIndex}:${uiState.usingVlcFallback}")
    }
}

@Composable
private fun WatchHeader(title: String, detail: String, channel: LiveCardModel?, live: Boolean, clockText: String?) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = touchEdge(), vertical = SlateSpace.s14),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        if (channel != null) TouchChannelLogo(channel.logoUrl, channel.channelName, size = 52.dp)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = TouchType.pageTitle,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            val line = buildAnnotatedString {
                append(detail)
                if (live) {
                    if (detail.isNotBlank()) append(" · ")
                    withStyle(SpanStyle(color = colors.stateLive, fontWeight = FontWeight.Bold)) { append("● LIVE") }
                }
            }
            if (line.isNotEmpty()) Text(line, style = TouchType.body, color = colors.inkSecondary)
        }
        if (clockText != null) Text(clockText, style = TouchType.section, color = colors.inkPrimary)
    }
}

@Composable
private fun SheetNote(text: String) {
    Text(
        text,
        style = TouchType.meta,
        color = SlateTheme.colors.inkMuted,
        modifier = Modifier.padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s12),
    )
}

private fun LazyListScope.channelRows(channels: List<LiveCardModel>?, playing: String?, onPick: (LiveCardModel) -> Unit) {
    if (channels != null && channels.isEmpty()) item { SheetNote("No channels in this group") }
    items(channels.orEmpty(), key = { it.channelKey }) { channel ->
        TouchChannelRow(
            channel,
            onClick = { onPick(channel) },
            selected = channel.channelKey == playing,
            compact = true,
        )
    }
}

private fun LazyListScope.episodeRows(episodes: List<EpisodeModel>, playing: String, onPlay: (EpisodeModel) -> Unit) {
    items(episodes, key = { it.episodeId }) { episode ->
        TouchListRow(
            title = "${episode.episodeNumber}. ${episode.title}",
            subtitle = if (episode.episodeId == playing) "Playing now" else shortDuration(episode.durationLabel),
            onClick = { onPlay(episode) },
            leading = {
                TouchArtwork(
                    episode.stillUrl,
                    episode.episodeNumber.toString(),
                    Modifier.width(96.dp).height(54.dp),
                    widthPx = 192,
                    heightPx = 108,
                )
            },
        )
    }
}

/** The channel's own schedule: an earlier show the provider still holds can be watched again. */
private fun LazyListScope.guideRows(
    schedule: List<GuideProgrammeModel>,
    nowMs: Long,
    channel: LiveCardModel?,
    clock: (Long) -> String,
    onReplay: (GuideProgrammeModel) -> Unit,
    onWatchNow: () -> Unit,
) {
    val shown = schedule.filter { it.endMs > nowMs || channel?.canReplay(it, nowMs) == true }
    if (shown.isEmpty()) item { SheetNote("No guide information") }
    items(shown, key = { "${it.startMs}:${it.title}" }) { programme ->
        val past = programme.endMs <= nowMs
        val now = !past && programme.startMs <= nowMs
        TouchListRow(
            title = programme.title,
            subtitle = listOfNotNull(
                "${clock(programme.startMs)} – ${clock(programme.endMs)}",
                "Now".takeIf { now },
                "Watch again".takeIf { past },
            ).joinToString(" · "),
            onClick = {
                if (past) onReplay(programme) else if (now) onWatchNow()
            },
        )
    }
}

@Composable
private fun UpNextCard(
    episode: EpisodeModel,
    seconds: Int,
    onPlay: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val number = if (episode.seasonNumber > 0 || episode.episodeNumber > 0) {
        "S${episode.seasonNumber} E${episode.episodeNumber} · "
    } else {
        ""
    }
    Column(
        modifier = modifier
            .widthIn(max = 340.dp)
            .background(colors.rail, SlateShapes.lg)
            .pointerInput(Unit) { detectTapGestures {} }
            .padding(SlateSpace.s14),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        Text("Up next in ${seconds}s", style = TouchType.caption, color = colors.inkSecondary)
        Text(number + episode.title, style = TouchType.rowTitle, color = colors.inkPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8)) {
            TouchPrimaryButton("Play now", onPlay, Modifier.heightIn(min = 48.dp))
            TouchSecondaryButton("Cancel", onCancel)
        }
    }
}
