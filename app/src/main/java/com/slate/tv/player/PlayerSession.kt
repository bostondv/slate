package com.slate.tv.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.SkipSegment
import com.slate.tv.domain.SlateRepositoryContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 * What a playback session does whichever player draws it: the TV one (PlayerScreen) and the touch one
 * (ui/touch) share these, so the two cannot drift.
 */

private const val LIVE_CLOCK_MS = 15_000L
private const val LIVE_PAST_MS = 6 * 3_600_000L
private const val LIVE_AHEAD_MS = 12 * 3_600_000L
private const val SKIP_OFFER_MS = 10_000L
private const val SKIP_LAST_MS = 2_000L

/** Changes when a different stream should be opened: another item, episode, channel or first source. */
internal fun streamTriggerKey(request: PlaybackRequest): String =
    "${request.mediaType}:${request.itemKey}:${request.episodeId}:${request.initialSourceIndex}:${request.liveChannel?.channelKey.orEmpty()}:${request.sources.firstOrNull()?.streamUrl.orEmpty()}"

internal fun playerKind(request: PlaybackRequest): PlayerKind = when {
    request.isCatchUp -> PlayerKind.CATCH_UP
    request.mediaType == MediaType.LIVE_TV -> PlayerKind.LIVE
    request.mediaType == MediaType.SERIES -> PlayerKind.SERIES
    else -> PlayerKind.MOVIE
}

/** Keeps the place in a film or episode; live TV and catch-up have none worth keeping. */
internal fun saveIfWatched(request: PlaybackRequest, state: PlayerUiState, save: (Long, Long) -> Unit) {
    if (request.mediaType != MediaType.LIVE_TV && !request.isCatchUp && state.durationMs > 0L && state.positionMs > 0L) {
        save(state.positionMs, state.durationMs)
    }
}

/** The guide around now on the channel being watched, on a clock that ticks while it is shown. */
@Stable
internal class LiveNow {
    var nowMs by mutableLongStateOf(System.currentTimeMillis())
    var schedule by mutableStateOf<List<GuideProgrammeModel>>(emptyList())
}

@Composable
internal fun rememberLiveNow(repository: SlateRepositoryContract, channel: LiveCardModel?): LiveNow {
    // Another channel starts with an empty guide
    val live = remember(channel?.channelKey) { LiveNow() }
    LaunchedEffect(channel?.channelKey) {
        if (channel == null) return@LaunchedEffect
        while (isActive) {
            live.nowMs = System.currentTimeMillis()
            val epgId = channel.epgChannelId
            // Reload when the loaded guide runs out of upcoming shows
            if (epgId.isNotBlank() && live.schedule.none { it.startMs > live.nowMs }) {
                live.schedule = repository.getGuideProgrammes(listOf(epgId), live.nowMs - LIVE_PAST_MS, live.nowMs + LIVE_AHEAD_MS)[epgId]
                    .orEmpty()
            }
            delay(LIVE_CLOCK_MS)
        }
    }
    return live
}

/** Periodic VOD progress saver every 15s. */
@Composable
internal fun ProgressAutoSave(
    request: PlaybackRequest,
    latestState: () -> PlayerUiState,
    save: (Long, Long) -> Unit,
) {
    LaunchedEffect(request.itemKey, request.episodeId, request.mediaType, request.isCatchUp) {
        if (request.mediaType == MediaType.LIVE_TV || request.isCatchUp) return@LaunchedEffect
        while (isActive) {
            delay(PROGRESS_SAVE_INTERVAL_MS)
            val state = latestState()
            if (state.durationMs > 0L && state.positionMs > 0L) {
                save(state.positionMs, state.durationMs)
            }
        }
    }
}

/** Tells the catalogue how a live channel turned out: the quality it played at, or that it is dead. */
@Composable
internal fun LiveChannelReports(
    request: PlaybackRequest,
    uiState: PlayerUiState,
    latestState: () -> PlayerUiState,
    onWatched: ((channelKey: String, observedQuality: String) -> Unit)?,
    onDead: (channelKey: String) -> Unit,
) {
    val triggerKey = streamTriggerKey(request)
    var reportedDeadChannelKey by remember(triggerKey) { mutableStateOf<String?>(null) }

    // Record observed Live TV watch quality once playback settles (clears isDead)
    LaunchedEffect(request.liveChannel?.channelKey, uiState.isPlaying, uiState.videoQualityLabel) {
        val channelKey = request.liveChannel?.channelKey
        if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp && channelKey != null && uiState.isPlaying) {
            if (uiState.videoQualityLabel.isNotBlank()) {
                onWatched?.invoke(channelKey, uiState.videoQualityLabel)
            } else {
                delay(2_000L)
                onWatched?.invoke(channelKey, latestState().videoQualityLabel)
            }
        }
    }

    // Report dead Live TV channel once on permanent HTTP error or exhausted reconnects
    LaunchedEffect(triggerKey, uiState.liveChannelUnreachable) {
        val channelKey = request.liveChannel?.channelKey
        if (
            request.mediaType == MediaType.LIVE_TV &&
            !request.isCatchUp &&
            !channelKey.isNullOrBlank() &&
            uiState.liveChannelUnreachable &&
            reportedDeadChannelKey != channelKey
        ) {
            reportedDeadChannelKey = channelKey
            onDead(channelKey)
        }
    }
}

/** Sleep timer: "when this ends" closes the player instead of starting the next episode. */
@Composable
internal fun SleepTimerEffects(sleep: SleepTimer, sleepEndsAtMs: Long, hasEnded: Boolean, onSleep: () -> Unit) {
    val sleepAtEnd = sleep.option == SleepOption.END
    LaunchedEffect(sleep) {
        val wait = sleep.option.minutes?.let { it * 60_000L }
            // A live stream never ends by itself, so "when this ends" is the show's end time
            ?: (sleepEndsAtMs - System.currentTimeMillis()).takeIf { sleepAtEnd && sleepEndsAtMs > 0L }
            ?: return@LaunchedEffect
        delay(wait)
        onSleep()
    }
    LaunchedEffect(sleepAtEnd, hasEnded) {
        if (sleepAtEnd && hasEnded) onSleep()
    }
}

/** The end of an episode: the countdown to the next one, and whether the viewer called it off. */
@Stable
internal class EpisodeEnd {
    var cancelled by mutableStateOf(false)
    var countdownSec by mutableIntStateOf(0)
    var hadPreEndPrompt by mutableStateOf(false)

    /** Seconds to show on the up next card, or 0 while it isn't up. */
    fun promptSeconds(uiState: PlayerUiState): Int = when {
        uiState.showNextEpisodePrompt -> uiState.nextEpisodeCountdownSec
        uiState.episodeEnded && countdownSec > 0 -> countdownSec
        else -> 0
    }

    fun showsPrompt(uiState: PlayerUiState): Boolean =
        uiState.showNextEpisodePrompt || (uiState.episodeEnded && countdownSec > 0)
}

@Composable
internal fun rememberEpisodeEnd(request: PlaybackRequest): EpisodeEnd =
    remember(streamTriggerKey(request)) { EpisodeEnd() }

/** Tracks whether the 15s pre-end prompt was shown, and handles the end-of-episode countdown and advance. */
@Composable
internal fun EpisodeEndEffects(
    end: EpisodeEnd,
    request: PlaybackRequest,
    uiState: PlayerUiState,
    sleepAtEnd: Boolean,
    advance: () -> Unit,
) {
    LaunchedEffect(uiState.showNextEpisodePrompt) {
        if (uiState.showNextEpisodePrompt) {
            end.hadPreEndPrompt = true
        }
    }
    LaunchedEffect(streamTriggerKey(request), uiState.episodeEnded, end.cancelled, request.nextEpisode?.episodeId, sleepAtEnd) {
        val next = request.nextEpisode
        if (!uiState.episodeEnded || next == null || end.cancelled || sleepAtEnd) {
            end.countdownSec = 0
            return@LaunchedEffect
        }
        if (end.hadPreEndPrompt) {
            end.countdownSec = 0
            advance()
        } else {
            for (sec in POST_END_NEXT_COUNTDOWN_SEC downTo 1) {
                end.countdownSec = sec
                delay(1_000L)
                if (end.cancelled) {
                    end.countdownSec = 0
                    return@LaunchedEffect
                }
            }
            end.countdownSec = 0
            if (!end.cancelled) {
                advance()
            }
        }
    }
}

/**
 * Live TV and catch-up left on for hours: asks, then gives the provider its connection back if nobody
 * answers. [onAsk] clears whatever is over the picture.
 */
@Composable
internal fun StillWatchingTimers(
    stillWatching: StillWatching,
    request: PlaybackRequest,
    askEnabled: Boolean,
    ask: StillWatchingAsk?,
    setAsk: (StillWatchingAsk) -> Unit,
    latestState: () -> PlayerUiState,
    playerManager: SlatePlayerManager,
    onAsk: () -> Unit,
) {
    val timed = request.mediaType == MediaType.LIVE_TV || request.isCatchUp
    LaunchedEffect(timed, askEnabled, ask == null) {
        if (!timed || !askEnabled || ask != null) return@LaunchedEffect
        while (isActive) {
            delay(stillWatching.liveRemainingMs().coerceAtLeast(1_000L))
            val state = latestState()
            if (stillWatching.liveRemainingMs() == 0L && !state.isPaused && state.errorMessage == null) break
        }
        onAsk()
        setAsk(StillWatchingAsk(released = false))
    }
    // Unanswered: give the provider its connection back and leave the question up
    LaunchedEffect(ask) {
        val open = ask ?: return@LaunchedEffect
        if (open.released) return@LaunchedEffect
        delay(stillWatching.limits.answerMs)
        setAsk(StillWatchingAsk(released = true, resumeAtMs = latestState().positionMs))
        playerManager.releaseStream()
    }
}

/** After "Keep watching": reopens whatever the question had closed. */
internal fun resumeAfterAsk(
    ask: StillWatchingAsk,
    request: PlaybackRequest,
    playerManager: SlatePlayerManager,
    playNext: () -> Unit,
) {
    if (!ask.released) return
    if (request.mediaType == MediaType.SERIES && request.nextEpisode != null) {
        playNext()
    } else {
        playerManager.play(if (request.isCatchUp) request.copy(startPositionMs = ask.resumeAtMs) else request)
    }
}

/** The intro or credits offered for skipping right now. */
@Stable
internal class SkipOffer {
    var segment by mutableStateOf<SkipSegment?>(null)
}

/** Offered for a moment as the part starts, so it never sits over the picture for long. */
@Composable
internal fun rememberSkipOffer(repository: SlateRepositoryContract, request: PlaybackRequest, positionMs: Long): SkipOffer {
    var segments by remember { mutableStateOf<List<SkipSegment>>(emptyList()) }
    val offer = remember { SkipOffer() }
    LaunchedEffect(request.itemKey, request.episodeId) {
        segments = emptyList()
        segments = repository.getSkipSegments(request)
    }
    val segment = segments.firstOrNull { positionMs in it.startMs until it.endMs - SKIP_LAST_MS }
    LaunchedEffect(segment) {
        offer.segment = segment
        delay(SKIP_OFFER_MS)
        offer.segment = null
    }
    return offer
}

/** Carries out a choice from the subtitle, audio and settings lists. */
internal fun applyPanelChoice(
    choice: PanelChoice,
    playerManager: SlatePlayerManager,
    uiState: PlayerUiState,
    settings: PlaybackSettings,
    repository: SlateRepositoryContract,
    scope: CoroutineScope,
    onSleep: (SleepOption) -> Unit,
) {
    when (choice) {
        PanelChoice.SubtitlesOff -> playerManager.disableSubtitles()
        is PanelChoice.Subtitle -> playerManager.selectSubtitleTrack(choice.groupIndex, choice.trackIndex)
        is PanelChoice.External ->
            if (uiState.activeExternalFileId != choice.result.fileId) playerManager.selectExternalSubtitle(choice.result)
        PanelChoice.SearchOnline -> if (!uiState.isSearchingSubtitles) playerManager.searchOnlineSubtitles()
        is PanelChoice.Audio -> playerManager.selectAudioTrack(choice.groupIndex, choice.trackIndex)
        is PanelChoice.Source -> playerManager.switchSource(choice.index)
        PanelChoice.SwitchEngine -> playerManager.togglePlaybackEngine()
        is PanelChoice.SubtitleSizeChoice -> scope.launch {
            repository.updatePlaybackSettings(settings.copy(subtitleSize = choice.size))
        }
        is PanelChoice.SubtitleStyleChoice -> scope.launch {
            repository.updatePlaybackSettings(settings.copy(subtitleStyle = choice.style))
        }
        is PanelChoice.Speed -> playerManager.setSpeed(choice.speed)
        is PanelChoice.Picture -> playerManager.setPictureSize(choice.size)
        is PanelChoice.Sleep -> onSleep(choice.option)
        is PanelChoice.Timing -> playerManager.setSubtitleDelay(
            choice.stepMs?.let { uiState.subtitleDelayMs + it } ?: 0L,
        )
    }
}
