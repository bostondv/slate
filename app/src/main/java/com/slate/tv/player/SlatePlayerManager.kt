package com.slate.tv.player

import com.slate.tv.data.download.isDownloadUrl
import com.slate.tv.data.drive.DriveAuthInterceptor
import com.slate.tv.data.drive.DriveDisconnectedException
import com.slate.tv.data.remote.downloadToCache
import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.slate.tv.data.remote.ExternalSubtitleResult
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.data.source.MediaSourceUri
import com.slate.tv.data.source.SourceSubtitle
import kotlinx.coroutines.NonCancellable
import com.slate.tv.data.remote.SubtitleClient
import com.slate.tv.data.remote.providerErrorMessage
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.SourceOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal const val NO_SUBTITLES_ONLINE = "No subtitles found online"

/** "en" as "English"; blank when unknown. */
internal fun languageName(code: String): String {
    val cleaned = code.trim()
    if (cleaned.isEmpty() || cleaned.equals("und", ignoreCase = true)) return ""
    val display = Locale.forLanguageTag(cleaned).getDisplayLanguage(Locale.ENGLISH)
    return if (display.isNullOrBlank() || display.equals(cleaned, ignoreCase = true)) cleaned.uppercase(Locale.US) else display
}

/**
 * Selectable audio or subtitle track exposed to the 10-foot OSD.
 */
data class TrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val language: String,
    val codec: String,
    val channels: Int,
    val isSelected: Boolean,
    val isSupported: Boolean,
)

/**
 * Reactive playback UI state consumed by [PlayerScreen].
 */
data class PlayerUiState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    /** Paused on purpose (not buffering, ended or failed). */
    val isPaused: Boolean = false,
    /** The stream played to its end. */
    val hasEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val activeSourceIndex: Int = 0,
    val activeSourceLabel: String = "",
    val videoQualityLabel: String = "",
    val audioTracks: List<TrackOption> = emptyList(),
    val subtitleTracks: List<TrackOption> = emptyList(),
    val subtitlesEnabled: Boolean = true,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val showNextEpisodePrompt: Boolean = false,
    val nextEpisodeCountdownSec: Int = 0,
    val episodeEnded: Boolean = false,
    val liveChannelUnreachable: Boolean = false,
    val usingVlcFallback: Boolean = false,
    val externalSubtitles: List<ExternalSubtitleResult> = emptyList(),
    val isSearchingSubtitles: Boolean = false,
    val subtitleSearchError: String? = null,
    /** The track name of the online subtitle attached to this video, showing or not. */
    val externalSubtitleLabel: String? = null,
    /** The online subtitle on screen now. */
    val activeExternalFileId: Int? = null,
    val speed: Float = 1f,
    val pictureSize: PictureSize = PictureSize.FIT,
    /** Positive shows subtitles later. */
    val subtitleDelayMs: Long = 0L,
    /** Displayed width over height of the video; 0 until known. */
    val videoAspect: Float = 0f,
    /** Surround audio may be passed through to a receiver untouched. */
    val audioPassthrough: Boolean = false,
)

/**
 * SLATE Jetpack Media3 + Jellyfin FFmpeg Playback Engine.
 *
 * Enforces strict single-connection IPTV safety (synchronous teardown before opening
 * any new stream + configurable live channel zap debounce), exponential-backoff live
 * reconnection, automatic VOD non-CAM source failover, and passive stream telemetry.
 */
@OptIn(UnstableApi::class)
class SlatePlayerManager(
    context: Context,
    initialSettings: PlaybackSettings = PlaybackSettings(),
    private val onSourceFailed: ((sourceId: String, errorCode: Int) -> Unit)? = null,
    private val onLiveChannelDead: ((channelKey: String) -> Unit)? = null,
    private val resolveStreamUrl: suspend (String) -> String = { it },
    /** Called before a stream connects with its source id, and with null once none is open. */
    private val onConnectionUse: (String?) -> Unit = {},
    private val resolveSubtitles: suspend (String) -> List<SourceSubtitle> = { emptyList() },
    private val releaseStreamUrl: suspend (String) -> Unit = {},
    private val driveAuth: DriveAuthInterceptor? = null,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .apply { if (driveAuth != null) addInterceptor(driveAuth) }
        .build()

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _playerFlow = MutableStateFlow<ExoPlayer?>(null)
    val playerFlow: StateFlow<ExoPlayer?> = _playerFlow.asStateFlow()

    private var settings: PlaybackSettings = initialSettings
    private val frameRate = FrameRateEstimator()
    private var exoPlayer: ExoPlayer? = null
    private var currentRequest: PlaybackRequest? = null
    private var currentPassthroughMode: Boolean = initialSettings.preferAudioPassthrough

    private val subtitleClient: SubtitleClient = SubtitleClient(okHttpClient = okHttpClient)

    private var zapJob: Job? = null
    private var resolveJob: Job? = null

    /** The address last resolved from a personal source, until it is released. */
    private var heldUrl: String? = null

    /** The personal source's subtitle files for the stream being prepared. */
    private var sideSubtitles: List<SourceSubtitle> = emptyList()
    private var reconnectJob: Job? = null
    private var lastResolvedUrl: String = ""
    private var tickerJob: Job? = null
    private var statusBannerJob: Job? = null
    private var subtitleJob: Job? = null

    // Chosen in the player's settings panel; they last until the player closes.
    private var speed: Float = 1f
    private var pictureSize: PictureSize = PictureSize.FIT
    private var subtitleDelayMs: Long = 0L

    /** Read by [SubtitleDelayRenderer] on the playback thread. */
    @Volatile
    private var subtitleDelayUs: Long = 0L

    private var reconnectAttempts: Int = 0
    private var liveEndRestarts: Int = 0
    private var playingSinceMs: Long = 0L
    private var inBackground: Boolean = false
    private var lastKnownPositionMs: Long = 0L
    private var observedVideoSize: VideoSize = VideoSize.UNKNOWN
    private val failedSourceIndices = mutableSetOf<Int>()
    private var liveDeadReportedForCurrentStream: Boolean = false
    private var vlcFallbackAttemptedForCurrentSource: Boolean = false
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var loudnessSessionId: Int = C.AUDIO_SESSION_ID_UNSET

    val vlcEngine: VlcFallbackEngine = VlcFallbackEngine(
        context = appContext,
        onPlayingChanged = { playing ->
            if (_uiState.value.usingVlcFallback) {
                if (playing) markPlaying()
                _uiState.update {
                    it.copy(
                        isPlaying = playing,
                        isPaused = if (playing) false else it.isPaused,
                        hasEnded = if (playing) false else it.hasEnded,
                        isBuffering = if (playing) false else it.isBuffering,
                    )
                }
            }
        },
        onVideoAspect = { aspect ->
            if (_uiState.value.usingVlcFallback) {
                _uiState.update { it.copy(videoAspect = aspect) }
            }
        },
        onPaused = {
            if (_uiState.value.usingVlcFallback) {
                _uiState.update { it.copy(isPaused = true) }
            }
        },
        onBufferingChanged = { buffering ->
            if (_uiState.value.usingVlcFallback) {
                _uiState.update { it.copy(isBuffering = buffering) }
            }
        },
        onTimeChanged = { posMs, durMs ->
            if (_uiState.value.usingVlcFallback) {
                val request = currentRequest
                if (request != null && request.mediaType != MediaType.LIVE_TV && posMs > 0L) {
                    lastKnownPositionMs = posMs
                }
                _uiState.update { state ->
                    val (showNext, countdown) = if (request != null) {
                        computeNextEpisodeState(request, posMs, durMs)
                    } else {
                        false to 0
                    }
                    state.copy(
                        positionMs = posMs,
                        durationMs = durMs,
                        showNextEpisodePrompt = showNext,
                        nextEpisodeCountdownSec = countdown,
                    )
                }
            }
        },
        onTracksChanged = { audio, subtitles ->
            if (_uiState.value.usingVlcFallback) {
                _uiState.update {
                    it.copy(
                        audioTracks = audio,
                        subtitleTracks = subtitles,
                        subtitlesEnabled = subtitles.any { t -> t.isSelected },
                    )
                }
            }
        },
        onEnded = {
            if (_uiState.value.usingVlcFallback && !restartEndedLive()) {
                val request = currentRequest
                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        isPaused = false,
                        hasEnded = true,
                        isBuffering = false,
                        episodeEnded = request?.mediaType == MediaType.SERIES && request.nextEpisode != null,
                    )
                }
            }
        },
        onError = { msg ->
            if (_uiState.value.usingVlcFallback) {
                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        statusMessage = null,
                        errorMessage = msg,
                    )
                }
            }
        },
    )

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayer ?: return
            val request = currentRequest
            when (playbackState) {
                Player.STATE_IDLE -> {
                    _uiState.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = false,
                        )
                    }
                }
                Player.STATE_BUFFERING -> {
                    _uiState.update {
                        it.copy(
                            isBuffering = true,
                            hasEnded = false,
                            episodeEnded = false,
                        )
                    }
                }
                Player.STATE_READY -> {
                    markPlaying()
                    if (reconnectAttempts > 0) {
                        reconnectAttempts = 0
                        clearReconnectingStatus()
                    }
                    syncLoudnessEnhancer(player)
                    syncPositionsFromPlayer(player)
                    _uiState.update {
                        it.copy(
                            isBuffering = false,
                            isPlaying = player.isPlaying,
                            errorMessage = null,
                            isPaused = !player.playWhenReady,
                            hasEnded = false,
                            episodeEnded = false,
                            liveChannelUnreachable = false,
                        )
                    }
                    startPositionTicker()
                }
                Player.STATE_ENDED -> {
                    stopPositionTicker()
                    if (restartEndedLive()) return
                    val hasNext = request?.mediaType != MediaType.LIVE_TV && request?.nextEpisode != null
                    _uiState.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = false,
                            isPaused = false,
                            hasEnded = true,
                            episodeEnded = hasNext,
                            showNextEpisodePrompt = false,
                            nextEpisodeCountdownSec = 0,
                        )
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val player = exoPlayer ?: return
            if (isPlaying && reconnectAttempts > 0) {
                reconnectAttempts = 0
                clearReconnectingStatus()
            }
            _uiState.update {
                it.copy(
                    isPlaying = isPlaying,
                    liveChannelUnreachable = if (isPlaying) false else it.liveChannelUnreachable,
                )
            }
            if (isPlaying) {
                startPositionTicker()
            } else {
                syncPositionsFromPlayer(player)
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val player = exoPlayer ?: return
            if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) {
                _uiState.update { it.copy(isPaused = !playWhenReady) }
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            val player = exoPlayer ?: return
            syncLoudnessEnhancer(player, audioSessionId)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            observedVideoSize = videoSize
            if (videoSize.height > 0) {
                val aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                _uiState.update { it.copy(videoAspect = aspect) }
            }
            val tracks = exoPlayer?.currentTracks ?: Tracks.EMPTY
            updateVideoQualityLabel(tracks, videoSize)
        }

        override fun onTracksChanged(tracks: Tracks) {
            updateTrackLists(tracks)
            updateVideoQualityLabel(tracks, observedVideoSize)
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlaybackError(error)
        }
    }

    /**
     * Updates playback settings (passthrough mode, zap debounce, preferred audio/subtitle languages,
     * and loudness normalization). Rebuilds the underlying [ExoPlayer] if audio passthrough mode changes.
     */
    fun updateSettings(newSettings: PlaybackSettings) {
        runOnMain {
            val passthroughChanged = newSettings.preferAudioPassthrough != currentPassthroughMode
            val audioLanguageChanged =
                !newSettings.preferredAudioLanguage.equals(settings.preferredAudioLanguage, ignoreCase = true) ||
                    !newSettings.preferredLanguage.equals(settings.preferredLanguage, ignoreCase = true)
            val subtitleLanguageChanged =
                !newSettings.preferredSubtitleLanguage.equals(settings.preferredSubtitleLanguage, ignoreCase = true)
            val loudnessChanged =
                newSettings.enableLoudnessNormalization != settings.enableLoudnessNormalization
            settings = newSettings

            val existing = exoPlayer
            existing?.matchFrameRate(newSettings.matchFrameRate)
            if (existing != null) {
                if (passthroughChanged) {
                    val resumeRequest = currentRequest
                    val resumeIdx = _uiState.value.activeSourceIndex
                    val resumePos = if (resumeRequest?.mediaType == MediaType.LIVE_TV) 0L else lastKnownPositionMs
                    teardownPlayerSync()
                    ensurePlayer()
                    if (resumeRequest != null) {
                        val updatedRequest = resumeRequest.copy(
                            initialSourceIndex = resumeIdx,
                            startPositionMs = resumePos,
                        )
                        play(updatedRequest)
                    }
                } else {
                    if (audioLanguageChanged || subtitleLanguageChanged) {
                        applyTrackLanguagePreferences(existing, newSettings)
                        if (subtitleLanguageChanged) {
                            val subEnabled = newSettings.preferredSubtitleLanguage.isNotBlank()
                            _uiState.update { state ->
                                state.copy(
                                    subtitlesEnabled = subEnabled,
                                    subtitleTracks = if (subEnabled) {
                                        state.subtitleTracks
                                    } else {
                                        state.subtitleTracks.map { it.copy(isSelected = false) }
                                    },
                                )
                            }
                        }
                    }
                    if (loudnessChanged) {
                        syncLoudnessEnhancer(existing)
                    }
                }
            }
        }
    }

    /**
     * Opens a stream for Live TV or VOD while enforcing strict single-connection IPTV safety.
     *
     * Cancels any pending zap/reconnect job and synchronously invokes `stop()` + `clearMediaItems()`
     * before preparing the next source. Live TV channel switches are debounced by [PlaybackSettings.zapDebounceMs].
     */
    fun play(request: PlaybackRequest) {
        runOnMain {
            zapJob?.cancel()
            zapJob = null
            resolveJob?.cancel()
            resolveJob = null
            reconnectJob?.cancel()
            reconnectJob = null
            statusBannerJob?.cancel()
            statusBannerJob = null
            cancelSubtitleJob()
            stopPositionTicker()

            // Subtitle timing belongs to one file; speed never applies to live TV
            val sameItem = currentRequest?.itemKey == request.itemKey && currentRequest?.episodeId == request.episodeId
            if (!sameItem) applySubtitleDelay(0L)
            if (request.mediaType == MediaType.LIVE_TV) speed = 1f

            if (inBackground) {
                // Nothing may connect now; reopenAfterBackground opens this instead
                currentRequest = request
                lastKnownPositionMs = request.startPositionMs.coerceAtLeast(0L)
                _uiState.update {
                    it.copy(activeSourceIndex = resolveInitialSourceIndex(request), usingVlcFallback = false, errorMessage = null)
                }
                return@runOnMain
            }

            val player = ensurePlayer()
            // Strict single-connection IPTV safety: close active sockets synchronously first.
            vlcEngine.stopAndRelease()
            player.stop()
            player.clearMediaItems()

            currentRequest = request
            reconnectAttempts = 0
            liveEndRestarts = 0
            failedSourceIndices.clear()
            liveDeadReportedForCurrentStream = false
            vlcFallbackAttemptedForCurrentSource = false
            observedVideoSize = VideoSize.UNKNOWN

            if (request.sources.isEmpty()) {
                _uiState.value = sessionState().copy(
                    errorMessage = "No playable sources available.",
                )
                return@runOnMain
            }

            val initialIdx = resolveInitialSourceIndex(request)
            val initialSource = request.sources.getOrNull(initialIdx)
            if (initialSource == null || initialSource.streamUrl.isBlank()) {
                _uiState.value = sessionState().copy(
                    errorMessage = "Invalid stream URL.",
                )
                return@runOnMain
            }

            val startPos = if (request.mediaType == MediaType.LIVE_TV) 0L else request.startPositionMs.coerceAtLeast(0L)
            lastKnownPositionMs = startPos

            _uiState.value = sessionState().copy(
                isPlaying = false,
                isBuffering = true,
                positionMs = startPos,
                durationMs = 0L,
                bufferedPositionMs = 0L,
                activeSourceIndex = initialIdx,
                activeSourceLabel = initialSource.label,
                videoQualityLabel = "",
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                subtitlesEnabled = !player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT),
                statusMessage = null,
                errorMessage = null,
                showNextEpisodePrompt = false,
                nextEpisodeCountdownSec = 0,
                episodeEnded = false,
            )

            val debounceMs = if (request.mediaType == MediaType.LIVE_TV) {
                settings.zapDebounceMs.coerceAtLeast(0L)
            } else {
                0L
            }

            if (debounceMs > 0L) {
                zapJob = scope.launch {
                    delay(debounceMs)
                    prepareSource(initialSource, startPos)
                }
            } else {
                prepareSource(initialSource, startPos)
            }
        }
    }

    private fun cancelSubtitleJob() {
        subtitleJob?.cancel()
        subtitleJob = null
        _uiState.update { it.copy(isSearchingSubtitles = false) }
    }

    /** A stream opened again comes without the online subtitle that was attached to it, so it can be chosen again. */
    private fun forgetExternalSubtitle() = _uiState.update { it.copy(externalSubtitleLabel = null, activeExternalFileId = null) }

    private fun sessionState() = PlayerUiState(
        speed = speed,
        pictureSize = pictureSize,
        subtitleDelayMs = subtitleDelayMs,
        audioPassthrough = currentPassthroughMode,
    )

    fun setSpeed(value: Float) {
        runOnMain {
            speed = value
            exoPlayer?.setPlaybackSpeed(value)
            vlcEngine.changeRate(value)
            _uiState.update { it.copy(speed = value) }
        }
    }

    fun setPictureSize(size: PictureSize) {
        runOnMain {
            pictureSize = size
            vlcEngine.setPictureSize(size)
            // Media3 reads it from the UI state: the PlayerView owns the resize mode
            _uiState.update { it.copy(pictureSize = size) }
        }
    }

    fun setSubtitleDelay(delayMs: Long) {
        runOnMain {
            applySubtitleDelay(delayMs)
            _uiState.update { it.copy(subtitleDelayMs = delayMs) }
        }
    }

    private fun applySubtitleDelay(delayMs: Long) {
        subtitleDelayMs = delayMs
        subtitleDelayUs = delayMs * 1_000L
        vlcEngine.setSubtitleDelay(delayMs)
    }

    /** Toggles play/pause on the active player instance. */
    fun togglePlayPause() {
        runOnMain {
            if (_uiState.value.usingVlcFallback) {
                vlcEngine.togglePlayPause()
                return@runOnMain
            }
            val player = exoPlayer ?: return@runOnMain
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
                player.playWhenReady = true
                player.play()
                return@runOnMain
            }
            if (player.isPlaying || player.playWhenReady) {
                player.pause()
            } else {
                player.play()
            }
        }
    }

    /** Seeks relative to the current playback position by [deltaMs]. */
    fun seekBy(deltaMs: Long) {
        runOnMain {
            val request = currentRequest ?: return@runOnMain
            if (_uiState.value.usingVlcFallback) {
                if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp) return@runOnMain
                vlcEngine.seekBy(deltaMs)
                return@runOnMain
            }
            val player = exoPlayer ?: return@runOnMain
            if (request.mediaType == MediaType.LIVE_TV && !player.isCurrentMediaItemSeekable) {
                return@runOnMain
            }
            val current = player.currentPosition.coerceAtLeast(0L)
            seekTo(current + deltaMs)
        }
    }

    /** Seeks to an absolute position [posMs], clamped to `[0, durationMs]`. */
    fun seekTo(posMs: Long) {
        runOnMain {
            val request = currentRequest ?: return@runOnMain
            if (_uiState.value.usingVlcFallback) {
                if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp) return@runOnMain
                vlcEngine.seekTo(posMs)
                return@runOnMain
            }
            val player = exoPlayer ?: return@runOnMain
            if (request.mediaType == MediaType.LIVE_TV && !player.isCurrentMediaItemSeekable) {
                return@runOnMain
            }
            val rawDuration = player.duration
            val clamped = if (rawDuration != C.TIME_UNSET && rawDuration > 0L) {
                posMs.coerceIn(0L, rawDuration)
            } else {
                posMs.coerceAtLeast(0L)
            }
            player.seekTo(clamped)
            lastKnownPositionMs = clamped
            _uiState.update { state ->
                val dur = state.durationMs
                val (showNext, countdown) = computeNextEpisodeState(request, clamped, dur)
                state.copy(
                    positionMs = clamped,
                    showNextEpisodePrompt = showNext,
                    nextEpisodeCountdownSec = countdown,
                )
            }
        }
    }

    /** Switches playback explicitly to the source at [index] in the current [PlaybackRequest]. */
    fun switchSource(index: Int) {
        runOnMain {
            val request = currentRequest ?: return@runOnMain
            val targetSource = request.sources.getOrNull(index) ?: return@runOnMain
            if (targetSource.streamUrl.isBlank()) return@runOnMain

            zapJob?.cancel()
            zapJob = null
            reconnectJob?.cancel()
            reconnectJob = null
            cancelSubtitleJob()
            reconnectAttempts = 0
            liveEndRestarts = 0

            val player = ensurePlayer()
            val resumePos = if (request.mediaType == MediaType.LIVE_TV) {
                0L
            } else {
                maxOf(player.currentPosition.coerceAtLeast(0L), lastKnownPositionMs)
            }

            vlcEngine.stopAndRelease()
            player.stop()
            player.clearMediaItems()

            liveDeadReportedForCurrentStream = false
            vlcFallbackAttemptedForCurrentSource = false
            _uiState.update {
                it.copy(
                    isBuffering = true,
                    isPlaying = false,
                    activeSourceIndex = index,
                    activeSourceLabel = targetSource.label,
                    videoQualityLabel = "",
                    errorMessage = null,
                    liveChannelUnreachable = false,
                    usingVlcFallback = false,
                )
            }
            showTransientStatus("Switched to ${targetSource.label}")
            prepareSource(targetSource, resumePos)
        }
    }

    /** Retries the currently active source after an error or drop. */
    fun retryCurrentSource() {
        runOnMain {
            val request = currentRequest ?: return@runOnMain
            val activeIdx = _uiState.value.activeSourceIndex
            val source = request.sources.getOrNull(activeIdx) ?: return@runOnMain
            reconnectJob?.cancel()
            reconnectJob = null
            cancelSubtitleJob()
            reconnectAttempts = 0
            liveEndRestarts = 0

            val resumePos = if (request.mediaType == MediaType.LIVE_TV) 0L else lastKnownPositionMs
            if (_uiState.value.usingVlcFallback) {
                startVlcForSource(source, resumePos, "Retrying with VLC engine")
                return@runOnMain
            }

            val player = ensurePlayer()
            vlcEngine.stopAndRelease()
            player.stop()
            player.clearMediaItems()

            liveDeadReportedForCurrentStream = false
            vlcFallbackAttemptedForCurrentSource = false
            _uiState.update {
                it.copy(
                    isBuffering = true,
                    errorMessage = null,
                    statusMessage = null,
                    liveChannelUnreachable = false,
                    usingVlcFallback = false,
                )
            }
            prepareSource(source, resumePos)
        }
    }

    /** Manually toggles between Media3 and LibVLC for the current stream. */
    fun togglePlaybackEngine() {
        runOnMain {
            val request = currentRequest ?: return@runOnMain
            val source = request.sources.getOrNull(_uiState.value.activeSourceIndex) ?: return@runOnMain
            if (source.streamUrl.isBlank()) return@runOnMain

            val resumePos = if (request.mediaType == MediaType.LIVE_TV && !request.isCatchUp) {
                0L
            } else {
                lastKnownPositionMs
            }

            if (_uiState.value.usingVlcFallback) {
                vlcEngine.stopAndRelease()
                val player = ensurePlayer()
                player.stop()
                player.clearMediaItems()
                vlcFallbackAttemptedForCurrentSource = false
                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = true,
                        errorMessage = null,
                        usingVlcFallback = false,
                        audioTracks = emptyList(),
                        subtitleTracks = emptyList(),
                    )
                }
                showTransientStatus("Switched to Media3 engine")
                prepareSource(source, resumePos, honorPreferredEngine = false)
            } else {
                startVlcForSource(source, resumePos, "Switched to VLC engine")
            }
        }
    }

    private fun startVlcForSource(
        source: SourceOption,
        startPositionMs: Long,
        bannerMessage: String,
        playWhenReady: Boolean = true,
    ) {
        zapJob?.cancel()
        zapJob = null
        resolveJob?.cancel()
        resolveJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        stopPositionTicker()
        playingSinceMs = 0L

        // Strict single-connection IPTV safety: synchronously close Media3 socket before opening VLC
        exoPlayer?.let {
            runCatching { it.stop() }
            runCatching { it.clearMediaItems() }
        }
        vlcFallbackAttemptedForCurrentSource = true
        onConnectionUse(source.sourceId)
        forgetExternalSubtitle()
        _uiState.update {
            it.copy(
                isPlaying = false,
                isBuffering = true,
                errorMessage = null,
                liveChannelUnreachable = false,
                usingVlcFallback = true,
                videoQualityLabel = "VLC",
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
            )
        }
        showTransientStatus(bannerMessage)
        vlcEngine.subtitleOptions = vlcSubtitleOptions(settings.subtitleSize, settings.subtitleStyle)
        withResolvedUrl(source) { playableUrl ->
            vlcEngine.play(playableUrl, startPositionMs, playWhenReady, sideSubtitles.map { it.url })
        }
    }

    /** Selects a specific audio track from [PlayerUiState.audioTracks]. */
    fun selectAudioTrack(groupIndex: Int, trackIndex: Int) {
        runOnMain {
            if (_uiState.value.usingVlcFallback || groupIndex == VlcFallbackEngine.VLC_TRACK_GROUP) {
                vlcEngine.selectAudioTrack(trackIndex)
                return@runOnMain
            }
            val player = exoPlayer ?: return@runOnMain
            val group = player.currentTracks.groups.getOrNull(groupIndex) ?: return@runOnMain
            if (group.type != C.TRACK_TYPE_AUDIO || trackIndex !in 0 until group.length) return@runOnMain

            val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(trackIndex))
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .addOverride(override)
                .build()
        }
    }

    /**
     * Selects a specific subtitle track from [PlayerUiState.subtitleTracks],
     * or disables subtitles when negative indices are supplied.
     */
    fun selectSubtitleTrack(groupIndex: Int, trackIndex: Int) {
        runOnMain {
            if (_uiState.value.usingVlcFallback || groupIndex == VlcFallbackEngine.VLC_TRACK_GROUP) {
                if (trackIndex < 0) vlcEngine.disableSubtitles() else vlcEngine.selectSubtitleTrack(trackIndex)
                _uiState.update { it.copy(activeExternalFileId = null, subtitlesEnabled = trackIndex >= 0) }
                return@runOnMain
            }
            if (groupIndex < 0 || trackIndex < 0) {
                disableSubtitles()
                return@runOnMain
            }
            val player = exoPlayer ?: return@runOnMain
            val group = player.currentTracks.groups.getOrNull(groupIndex) ?: return@runOnMain
            if (group.type != C.TRACK_TYPE_TEXT || trackIndex !in 0 until group.length) return@runOnMain

            val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(trackIndex))
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .addOverride(override)
                .build()

            _uiState.update { it.copy(subtitlesEnabled = true, activeExternalFileId = null) }
        }
    }

    /** Disables all text/subtitle track rendering. */
    fun disableSubtitles() {
        runOnMain {
            if (_uiState.value.usingVlcFallback) {
                vlcEngine.disableSubtitles()
                _uiState.update { it.copy(activeExternalFileId = null, subtitlesEnabled = false) }
                return@runOnMain
            }
            val player = exoPlayer ?: return@runOnMain
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()

            _uiState.update { state ->
                state.copy(
                    subtitlesEnabled = false,
                    activeExternalFileId = null,
                    subtitleTracks = state.subtitleTracks.map { it.copy(isSelected = false) },
                )
            }
        }
    }

    /** Searches online for external subtitle tracks matching the current title. */
    fun searchOnlineSubtitles() {
        runOnMain {
            val request = currentRequest ?: return@runOnMain
            if (request.mediaType == MediaType.LIVE_TV) {
                _uiState.update {
                    it.copy(
                        isSearchingSubtitles = false,
                        subtitleSearchError = "Online subtitles are available for Movies & Series.",
                    )
                }
                return@runOnMain
            }
            subtitleJob?.cancel()
            _uiState.update {
                it.copy(
                    isSearchingSubtitles = true,
                    subtitleSearchError = null,
                )
            }
            val lang = settings.preferredSubtitleLanguage.ifBlank {
                settings.preferredAudioLanguage.ifBlank { "en" }
            }.lowercase(Locale.US)
            subtitleJob = scope.launch {
                suspend fun search(language: String) = subtitleClient.search(
                    tmdbId = request.tmdbId,
                    query = request.title,
                    mediaType = request.mediaType,
                    seasonNumber = request.seasonNumber,
                    episodeNumber = request.episodeNumber,
                    language = language,
                )
                // One search covers the viewer's language in depth, the other finds which languages exist at all
                val searchResult = runCatching {
                    coroutineScope {
                        val every = async { runCatching { search("") }.getOrDefault(emptyList()) }
                        (search(lang) + every.await()).distinctBy { it.fileId }
                    }
                }
                searchResult.onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            externalSubtitles = results,
                            isSearchingSubtitles = false,
                            subtitleSearchError = if (results.isEmpty()) NO_SUBTITLES_ONLINE else null,
                        )
                    }
                }.onFailure { err ->
                    // Another video or source took over; its state is not this job's to write
                    if (err is CancellationException) throw err
                    _uiState.update {
                        it.copy(
                            isSearchingSubtitles = false,
                            subtitleSearchError = err.message ?: "Subtitle search failed.",
                        )
                    }
                }
            }
        }
    }

    /** Downloads and attaches an external subtitle track to the active playback engine. */
    fun selectExternalSubtitle(result: ExternalSubtitleResult) {
        runOnMain {
            val request = currentRequest ?: return@runOnMain
            val source = request.sources.getOrNull(_uiState.value.activeSourceIndex) ?: return@runOnMain
            subtitleJob?.cancel()
            _uiState.update {
                it.copy(
                    isSearchingSubtitles = true,
                    subtitleSearchError = null,
                )
            }
            subtitleJob = scope.launch {
                val downloadResult = runCatching {
                    subtitleClient.downloadToCache(
                        fileId = result.fileId,
                        fileName = result.fileName,
                        cacheDir = appContext.cacheDir,
                        downloadPath = result.downloadPath,
                    )
                }
                downloadResult.onSuccess { file ->
                    applyExternalSubtitleFile(source, result, file)
                }.onFailure { err ->
                    // Another video or source took over; its state is not this job's to write
                    if (err is CancellationException) throw err
                    _uiState.update {
                        it.copy(
                            isSearchingSubtitles = false,
                            subtitleSearchError = err.message ?: "Failed to download subtitle.",
                        )
                    }
                }
            }
        }
    }

    private fun applyExternalSubtitleFile(
        source: SourceOption,
        result: ExternalSubtitleResult,
        file: File,
    ) {
        val langName = languageName(result.language).ifBlank { result.language.uppercase(Locale.US) }
        val label = listOf(langName, result.releaseName.ifBlank { result.fileName })
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .take(48)
        val uri = Uri.fromFile(file)

        if (_uiState.value.usingVlcFallback) {
            vlcEngine.addSubtitleTrack(uri)
            _uiState.update {
                it.copy(
                    isSearchingSubtitles = false,
                    subtitlesEnabled = true,
                    externalSubtitleLabel = label,
                    activeExternalFileId = result.fileId,
                    subtitleSearchError = null,
                )
            }
            showTransientStatus("Loaded subtitle: ${result.language.uppercase(Locale.US)}")
            return
        }

        val player = ensurePlayer()
        val resumePos = maxOf(player.currentPosition.coerceAtLeast(0L), lastKnownPositionMs)
        val wasPlaying = player.playWhenReady
        val mimeType = if (file.name.endsWith(".vtt", ignoreCase = true)) {
            MimeTypes.TEXT_VTT
        } else {
            MimeTypes.APPLICATION_SUBRIP
        }
        val langTag = result.language.ifBlank { "en" }
        val subtitleConfig = MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(mimeType)
            .setLanguage(langTag)
            .setLabel(label)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()

        val mediaItem = MediaItem.Builder()
            .setUri(lastResolvedUrl.ifBlank { source.streamUrl })
            .setMediaId(source.sourceId)
            .setSubtitleConfigurations(listOf(subtitleConfig) + sideSubtitles.map { it.toConfiguration() })
            .build()

        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setPreferredTextLanguage(langTag)
            .build()

        player.setMediaItem(mediaItem, resumePos)
        player.playWhenReady = wasPlaying
        player.prepare()

        _uiState.update {
            it.copy(
                isSearchingSubtitles = false,
                subtitlesEnabled = true,
                externalSubtitleLabel = label,
                activeExternalFileId = result.fileId,
                subtitleSearchError = null,
            )
        }
        showTransientStatus("Loaded subtitle: ${langTag.uppercase(Locale.US)}")
    }

    /** Gives up the provider connection while the app is out of sight, keeping the playback session. */
    fun releaseForBackground() {
        runOnMain {
            val request = currentRequest ?: return@runOnMain
            val nothingOpen = exoPlayer == null && !_uiState.value.usingVlcFallback && zapJob?.isActive != true
            if (inBackground || nothingOpen) return@runOnMain
            inBackground = true
            zapJob?.cancel()
            zapJob = null
            resolveJob?.cancel()
            resolveJob = null
            reconnectJob?.cancel()
            reconnectJob = null
            cancelSubtitleJob()
            stopPositionTicker()
            if (request.mediaType != MediaType.LIVE_TV || request.isCatchUp) {
                exoPlayer?.currentPosition?.takeIf { it > 0L }?.let { lastKnownPositionMs = it }
            }
            vlcEngine.stopAndRelease(keepLayout = true)
            teardownPlayerSync()
            releaseHeld()
            onConnectionUse(null)
            _uiState.update { it.copy(isPlaying = false, isBuffering = false, statusMessage = null) }
        }
    }

    fun reopenAfterBackground() {
        runOnMain {
            if (!inBackground) return@runOnMain
            inBackground = false
            val request = currentRequest ?: return@runOnMain
            // A stream that had already failed stays on its error card
            if (_uiState.value.errorMessage != null) return@runOnMain
            val source = request.sources.getOrNull(_uiState.value.activeSourceIndex) ?: return@runOnMain
            if (source.streamUrl.isBlank()) return@runOnMain

            reconnectAttempts = 0
            liveEndRestarts = 0
            val resume = resumeAfterBackground(request.mediaType, request.isCatchUp, lastKnownPositionMs)
            lastKnownPositionMs = resume.positionMs
            _uiState.update {
                it.copy(isBuffering = true, isPaused = !resume.playWhenReady, positionMs = resume.positionMs)
            }
            if (_uiState.value.usingVlcFallback) {
                startVlcForSource(source, resume.positionMs, "Reopening with VLC engine", resume.playWhenReady)
            } else {
                prepareSource(source, resume.positionMs, playWhenReady = resume.playWhenReady)
            }
        }
    }

    /** Synchronously stops playback, clears media items, and releases the player and internal jobs. */
    fun stopAndRelease() {
        runOnMain {
            inBackground = false
            zapJob?.cancel()
            zapJob = null
            resolveJob?.cancel()
            resolveJob = null
            reconnectJob?.cancel()
            reconnectJob = null
            statusBannerJob?.cancel()
            statusBannerJob = null
            cancelSubtitleJob()
            stopPositionTicker()
            lastResolvedUrl = ""

            vlcEngine.stopAndRelease()
            teardownPlayerSync()
            releaseHeld()
            onConnectionUse(null)
            releaseLoudnessEnhancer()
            currentRequest = null
            speed = 1f
            pictureSize = PictureSize.FIT
            applySubtitleDelay(0L)
            liveEndRestarts = 0
            vlcEngine.changeRate(1f)
            vlcEngine.setPictureSize(PictureSize.FIT)
            reconnectAttempts = 0
            failedSourceIndices.clear()
            liveDeadReportedForCurrentStream = false
            vlcFallbackAttemptedForCurrentSource = false
            _uiState.value = PlayerUiState()
        }
    }

    /** The playing video's frame rate, or null while it can't be told. */
    fun videoFrameRate(): Float? =
        if (_uiState.value.usingVlcFallback) {
            vlcEngine.videoFrameRate()
        } else {
            exoPlayer?.videoFormat?.frameRate?.takeIf { it > 0f } ?: frameRate.estimate()
        }

    /** With frame rate matching on, the window picks the display mode; Media3 must not also ask. */
    private fun ExoPlayer.matchFrameRate(on: Boolean) {
        videoChangeFrameRateStrategy = if (on) {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        } else {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
        }
    }

    /**
     * Closes the stream and the provider connection while the player stays on screen. Unlike
     * [stopAndRelease], speed, picture size and subtitle timing are kept for when [play] is called again.
     */
    fun releaseStream() {
        runOnMain {
            inBackground = false
            zapJob?.cancel()
            resolveJob?.cancel()
            reconnectJob?.cancel()
            statusBannerJob?.cancel()
            cancelSubtitleJob()
            stopPositionTicker()
            lastResolvedUrl = ""
            vlcEngine.stopAndRelease()
            teardownPlayerSync()
            releaseHeld()
            onConnectionUse(null)
            _uiState.value = sessionState()
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        val existing = exoPlayer
        if (existing != null) return existing

        val renderersMode = if (settings.preferAudioPassthrough) {
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
        } else {
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
        }
        currentPassthroughMode = settings.preferAudioPassthrough

        val renderersFactory = object : DefaultRenderersFactory(appContext) {
            override fun buildTextRenderers(
                context: Context,
                output: TextOutput,
                outputLooper: Looper,
                extensionRendererMode: Int,
                out: ArrayList<Renderer>,
            ) {
                val built = ArrayList<Renderer>()
                super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, built)
                built.forEach { renderer -> out.add(SubtitleDelayRenderer(renderer) { subtitleDelayUs }) }
            }
        }
            .setExtensionRendererMode(renderersMode)
            .setEnableDecoderFallback(true)

        val httpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(REALISTIC_USER_AGENT)
        val dataSourceFactory = DefaultDataSource.Factory(appContext, httpDataSourceFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        val trackSelector = DefaultTrackSelector(appContext)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                MIN_BUFFER_MS,
                MAX_BUFFER_MS,
                BUFFER_FOR_PLAYBACK_MS,
                BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
            )
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(appContext, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also { created ->
                applyTrackLanguagePreferences(created, settings)
                created.matchFrameRate(settings.matchFrameRate)
                created.setVideoFrameMetadataListener { presentationTimeUs, _, _, _ -> frameRate.add(presentationTimeUs) }
                created.addListener(playerListener)
                exoPlayer = created
                _playerFlow.value = created
                syncLoudnessEnhancer(created)
            }
    }

    private fun teardownPlayerSync() {
        releaseLoudnessEnhancer()
        val player = exoPlayer ?: return
        player.removeListener(playerListener)
        player.stop()
        player.clearMediaItems()
        player.release()
        exoPlayer = null
        _playerFlow.value = null
    }

    private fun prepareSource(
        source: SourceOption,
        startPositionMs: Long,
        honorPreferredEngine: Boolean = true,
        playWhenReady: Boolean = true,
    ) {
        playingSinceMs = 0L
        onConnectionUse(source.sourceId)
        if (honorPreferredEngine && settings.preferVlcEngine && !vlcFallbackAttemptedForCurrentSource) {
            startVlcForSource(source, startPositionMs, "Playing with VLC engine", playWhenReady)
            return
        }
        forgetExternalSubtitle()
        withResolvedUrl(source) { playableUrl ->
            val player = ensurePlayer()
            val mediaItem = MediaItem.Builder()
                .setUri(playableUrl)
                .setMediaId(source.sourceId)
                .setSubtitleConfigurations(sideSubtitles.map { it.toConfiguration() })
                .build()

            frameRate.reset()
            player.setMediaItem(mediaItem)
            player.setPlaybackSpeed(speed)
            if (startPositionMs > 0L && currentRequest?.let { it.mediaType != MediaType.LIVE_TV || it.isCatchUp } == true) {
                player.seekTo(startPositionMs)
            }
            player.playWhenReady = playWhenReady
            player.prepare()
        }
    }

    private fun withResolvedUrl(source: SourceOption, onReady: (String) -> Unit) {
        resolveJob?.cancel()
        resolveJob = null
        val rawUrl = source.streamUrl
        val previous = heldUrl
        heldUrl = null
        sideSubtitles = emptyList()
        val held = MediaSourceUri.parse(rawUrl) != null || isDownloadUrl(rawUrl)
        if (!rawUrl.startsWith("${StalkerClient.SCHEME}://") && !held) {
            release(previous)
            lastResolvedUrl = rawUrl
            onReady(rawUrl)
            return
        }
        resolveJob = scope.launch {
            try {
                // Freed first, so a server with one tuner can open the next channel
                previous?.let { withContext(NonCancellable + Dispatchers.IO) { releaseStreamUrl(it) } }
                // Not cancellable: an address that was opened has to be seen to be released
                val job = coroutineContext.job
                val resolved = withContext(NonCancellable) {
                    withContext(Dispatchers.IO) { resolveStreamUrl(rawUrl) }
                        .also { if (!job.isActive || inBackground) release(it) }
                }
                if (!isActive || inBackground) return@launch
                if (held) {
                    heldUrl = resolved
                    sideSubtitles = resolveSubtitles(rawUrl)
                }
                lastResolvedUrl = resolved
                onReady(resolved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isActive) return@launch
                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = providerErrorMessage(e),
                    )
                }
            }
        }
    }

    private fun release(url: String?) {
        if (url != null) scope.launch(Dispatchers.IO) { releaseStreamUrl(url) }
    }

    private fun releaseHeld() {
        release(heldUrl)
        heldUrl = null
    }

    private fun SourceSubtitle.toConfiguration() = MediaItem.SubtitleConfiguration.Builder(Uri.parse(url))
        .setMimeType(mimeType)
        .setLanguage(language.ifBlank { null })
        .setLabel(label.ifBlank { null })
        .build()

    private fun markPlaying() {
        if (playingSinceMs == 0L) playingSinceMs = SystemClock.elapsedRealtime()
    }

    /** A live feed has no end, so a clean one is a dropped connection: reopen it, a few times at most. */
    private fun restartEndedLive(): Boolean {
        val request = currentRequest ?: return false
        if (request.mediaType != MediaType.LIVE_TV || request.isCatchUp) return false
        val source = request.sources.getOrNull(_uiState.value.activeSourceIndex) ?: return false
        if (source.streamUrl.isBlank()) return false

        val onVlc = _uiState.value.usingVlcFallback
        val playedMs = if (playingSinceMs == 0L) 0L else SystemClock.elapsedRealtime() - playingSinceMs
        val attempt = liveRestartAttempt(liveEndRestarts, playedMs, RECONNECT_BACKOFF_MS.size)

        // Strict single-connection IPTV safety: close the finished stream before waiting
        if (onVlc) {
            vlcEngine.stopAndRelease(keepLayout = true)
        } else {
            exoPlayer?.stop()
            exoPlayer?.clearMediaItems()
        }

        if (attempt == null) {
            reportDeadChannel(request)
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    statusMessage = null,
                    errorMessage = "This channel stopped sending.",
                    liveChannelUnreachable = true,
                )
            }
            return true
        }

        liveEndRestarts = attempt
        _uiState.update {
            it.copy(
                isPlaying = false,
                isBuffering = true,
                errorMessage = null,
                statusMessage = "Reconnecting ($attempt/${RECONNECT_BACKOFF_MS.size})...",
            )
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(RECONNECT_BACKOFF_MS[attempt - 1])
            if (onVlc) {
                startVlcForSource(source, 0L, "Reconnecting with VLC engine")
            } else {
                prepareSource(source, 0L)
            }
        }
        return true
    }

    private fun reportDeadChannel(request: PlaybackRequest) {
        if (liveDeadReportedForCurrentStream) return
        liveDeadReportedForCurrentStream = true
        request.liveChannel?.channelKey
            ?.takeIf { it.isNotBlank() }
            ?.let { channelKey -> onLiveChannelDead?.invoke(channelKey) }
    }

    private fun handlePlaybackError(error: PlaybackException) {
        val request = currentRequest ?: return
        val player = exoPlayer ?: return

        if (request.mediaType == MediaType.LIVE_TV) {
            val httpStatus = extractHttpStatusCode(error.cause)
            val isPermanentHttp = httpStatus != null && httpStatus in PERMANENT_DEAD_HTTP_CODES
            if (!isPermanentHttp && isTransientLiveError(error) && reconnectAttempts < RECONNECT_BACKOFF_MS.size) {
                val attempt = reconnectAttempts + 1
                reconnectAttempts = attempt
                val delayMs = RECONNECT_BACKOFF_MS[attempt - 1]

                player.stop()
                player.clearMediaItems()

                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = true,
                        errorMessage = null,
                        statusMessage = "Reconnecting ($attempt/${RECONNECT_BACKOFF_MS.size})...",
                    )
                }

                reconnectJob?.cancel()
                reconnectJob = scope.launch {
                    delay(delayMs)
                    val activeSource = request.sources.getOrNull(_uiState.value.activeSourceIndex)
                    if (activeSource != null && activeSource.streamUrl.isNotBlank()) {
                        prepareSource(activeSource, 0L)
                    } else {
                        _uiState.update {
                            it.copy(
                                isBuffering = false,
                                statusMessage = null,
                                errorMessage = formatPlaybackError(error),
                            )
                        }
                    }
                }
            } else {
                val activeSource = request.sources.getOrNull(_uiState.value.activeSourceIndex)
                if (!isPermanentHttp && !vlcFallbackAttemptedForCurrentSource && activeSource != null && activeSource.streamUrl.isNotBlank() && isDecoderOrParsingError(error)) {
                    startVlcForSource(activeSource, 0L, "Codec fallback · Switched to VLC")
                    return
                }
                val exhaustedReconnects = reconnectAttempts >= RECONNECT_BACKOFF_MS.size
                val isDeadChannel = isPermanentHttp || exhaustedReconnects
                if (isDeadChannel) reportDeadChannel(request)
                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        statusMessage = null,
                        errorMessage = formatPlaybackError(error),
                        liveChannelUnreachable = isDeadChannel,
                    )
                }
            }
            return
        }

        // MOVIE / SERIES: mark failed source and auto-failover to next clean (non-CAM) SourceOption
        val currentIdx = _uiState.value.activeSourceIndex
        failedSourceIndices.add(currentIdx)
        request.sources.getOrNull(currentIdx)?.let { failed ->
            if (!failed.sourceId.startsWith("drive:")) {
                onSourceFailed?.invoke(failed.sourceId, extractErrorCode(error))
            }
        }

        val nextCleanIdx = findNextCleanSourceIndex(request.sources, currentIdx, failedSourceIndices)
        if (nextCleanIdx != null) {
            val backup = request.sources[nextCleanIdx]
            val resumePos = maxOf(lastKnownPositionMs, request.startPositionMs)

            player.stop()
            player.clearMediaItems()

            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = true,
                    activeSourceIndex = nextCleanIdx,
                    activeSourceLabel = backup.label,
                    videoQualityLabel = "",
                    errorMessage = null,
                )
            }
            showTransientStatus("Switched to backup source")
            prepareSource(backup, resumePos)
        } else {
            val activeSource = request.sources.getOrNull(currentIdx)
            val httpCode = extractHttpStatusCode(error.cause)
            val isPermanentHttp = httpCode == 401 || httpCode == 403 || httpCode == 404 || httpCode == 410
            if (!isPermanentHttp && !vlcFallbackAttemptedForCurrentSource && activeSource != null && activeSource.streamUrl.isNotBlank()) {
                val resumePos = maxOf(lastKnownPositionMs, request.startPositionMs)
                startVlcForSource(activeSource, resumePos, "Codec fallback · Switched to VLC")
                return
            }
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    statusMessage = null,
                    errorMessage = formatPlaybackError(error),
                )
            }
        }
    }

    private fun isDecoderOrParsingError(error: PlaybackException): Boolean {
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> true
            else -> false
        }
    }

    private fun resolveInitialSourceIndex(request: PlaybackRequest): Int {
        val requested = request.initialSourceIndex
        if (requested in request.sources.indices && request.sources[requested].streamUrl.isNotBlank()) {
            return requested
        }
        val firstClean = request.sources.indexOfFirst { !it.isCam && it.streamUrl.isNotBlank() }
        if (firstClean >= 0) return firstClean
        return request.sources.indexOfFirst { it.streamUrl.isNotBlank() }.coerceAtLeast(0)
    }

    private fun findNextCleanSourceIndex(
        sources: List<SourceOption>,
        currentIndex: Int,
        failed: Set<Int>,
    ): Int? {
        if (sources.isEmpty()) return null
        for (offset in 1..sources.size) {
            val candidateIdx = (currentIndex + offset) % sources.size
            val candidate = sources[candidateIdx]
            if (candidateIdx !in failed && !candidate.isCam && candidate.streamUrl.isNotBlank()) {
                return candidateIdx
            }
        }
        return null
    }

    private fun isTransientLiveError(error: PlaybackException): Boolean {
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_TIMEOUT -> true
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
                val code = extractHttpStatusCode(error.cause) ?: 0
                code in 500..599 || code == 429 || code == 408
            }
            else -> hasTransientCause(error.cause)
        }
    }

    private fun hasTransientCause(throwable: Throwable?): Boolean {
        var cursor = throwable
        var depth = 0
        while (cursor != null && depth < 6) {
            if (cursor is EOFException || cursor is SocketTimeoutException || cursor is UnknownHostException) {
                return true
            }
            if (cursor is HttpDataSource.InvalidResponseCodeException) {
                return cursor.responseCode in 500..599 || cursor.responseCode == 429 || cursor.responseCode == 408
            }
            if (cursor is IOException && cursor !is HttpDataSource.InvalidResponseCodeException) {
                return true
            }
            cursor = cursor.cause
            depth++
        }
        return false
    }

    private fun extractHttpStatusCode(throwable: Throwable?): Int? {
        var cursor = throwable
        var depth = 0
        while (cursor != null && depth < 6) {
            if (cursor is HttpDataSource.InvalidResponseCodeException) {
                return cursor.responseCode
            }
            cursor = cursor.cause
            depth++
        }
        return null
    }

    private fun extractErrorCode(error: PlaybackException): Int {
        return extractHttpStatusCode(error.cause) ?: error.errorCode
    }

    private fun formatPlaybackError(error: PlaybackException): String {
        val isDrive = currentRequest?.sources?.getOrNull(_uiState.value.activeSourceIndex)
            ?.sourceId?.startsWith("drive:") == true
        val hasDisconnectedCause = generateSequence(error.cause) { it.cause }.take(6)
            .any { it is DriveDisconnectedException }
        val httpCode = extractHttpStatusCode(error.cause)
        if (hasDisconnectedCause || (isDrive && httpCode == 401)) {
            return "Reconnect Google Drive to play this recording."
        }
        if (isDrive && (httpCode == 404 || httpCode == 410)) {
            return "This recording was removed from Google Drive."
        }
        if (isDrive && httpCode == 403) {
            return "Google Drive denied access to this recording."
        }
        return if (httpCode != null) {
            // Providers often mark channels as recorded that aren't
            if (currentRequest?.isCatchUp == true && httpCode in 400..499) {
                "Your provider has no recording of this show."
            } else {
                "Stream unavailable (HTTP $httpCode)."
            }
        } else {
            when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                PlaybackException.ERROR_CODE_TIMEOUT -> "Network connection timed out."
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FAILED -> "Unsupported audio or video codec."
                else -> "Playback interrupted (${error.errorCodeName})."
            }
        }
    }

    private fun startPositionTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                val player = exoPlayer ?: break
                syncPositionsFromPlayer(player)
                delay(POSITION_TICK_MS)
            }
        }
    }

    private fun stopPositionTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun syncPositionsFromPlayer(player: ExoPlayer) {
        val request = currentRequest ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val rawDuration = player.duration
        val duration = if (rawDuration == C.TIME_UNSET || rawDuration < 0L) 0L else rawDuration
        val buffered = player.bufferedPosition.coerceAtLeast(0L)

        if (request.mediaType != MediaType.LIVE_TV && pos > 0L) {
            lastKnownPositionMs = pos
        }

        val (showNext, countdown) = computeNextEpisodeState(request, pos, duration)
        _uiState.update {
            it.copy(
                positionMs = pos,
                durationMs = duration,
                bufferedPositionMs = buffered,
                showNextEpisodePrompt = showNext,
                nextEpisodeCountdownSec = countdown,
            )
        }
    }

    private fun computeNextEpisodeState(
        request: PlaybackRequest,
        positionMs: Long,
        durationMs: Long,
    ): Pair<Boolean, Int> {
        if (request.mediaType == MediaType.LIVE_TV || request.nextEpisode == null) {
            return false to 0
        }
        if (durationMs <= MIN_EPISODE_DURATION_FOR_NEXT_MS) {
            return false to 0
        }
        val remainingMs = durationMs - positionMs
        return if (remainingMs in 1L..NEXT_EPISODE_WINDOW_MS) {
            val sec = ((remainingMs + 999L) / 1000L).toInt().coerceIn(1, 15)
            true to sec
        } else {
            false to 0
        }
    }

    private fun updateTrackLists(tracks: Tracks) {
        val audio = mutableListOf<TrackOption>()
        val subtitles = mutableListOf<TrackOption>()

        tracks.groups.forEachIndexed { groupIndex, group ->
            when (group.type) {
                C.TRACK_TYPE_AUDIO -> {
                    for (trackIdx in 0 until group.length) {
                        val format = group.getTrackFormat(trackIdx)
                        audio += formatToTrackOption(
                            groupIndex = groupIndex,
                            trackIndex = trackIdx,
                            format = format,
                            isSelected = group.isTrackSelected(trackIdx),
                            isSupported = group.isTrackSupported(trackIdx),
                            fallbackIndex = audio.size + 1,
                            isSubtitle = false,
                        )
                    }
                }
                C.TRACK_TYPE_TEXT -> {
                    for (trackIdx in 0 until group.length) {
                        val format = group.getTrackFormat(trackIdx)
                        subtitles += formatToTrackOption(
                            groupIndex = groupIndex,
                            trackIndex = trackIdx,
                            format = format,
                            isSelected = group.isTrackSelected(trackIdx),
                            isSupported = group.isTrackSupported(trackIdx),
                            fallbackIndex = subtitles.size + 1,
                            isSubtitle = true,
                        )
                    }
                }
            }
        }

        val textDisabled = exoPlayer?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
        _uiState.update {
            it.copy(
                audioTracks = audio,
                subtitleTracks = subtitles,
                subtitlesEnabled = !textDisabled,
            )
        }
    }

    private fun formatToTrackOption(
        groupIndex: Int,
        trackIndex: Int,
        format: Format,
        isSelected: Boolean,
        isSupported: Boolean,
        fallbackIndex: Int,
        isSubtitle: Boolean,
    ): TrackOption {
        val langCode = format.language.orEmpty()
        val displayLang = languageName(langCode)
        val codec = mapCodecLabel(format.sampleMimeType, format.codecs)
        val channels = format.channelCount.takeIf { it > 0 } ?: 0

        val parts = mutableListOf<String>()
        val explicitLabel = format.label?.trim().orEmpty()
        if (explicitLabel.isNotEmpty() && !explicitLabel.equals(langCode, ignoreCase = true)) {
            parts += explicitLabel
        } else if (displayLang.isNotEmpty()) {
            parts += displayLang
        } else {
            parts += if (isSubtitle) "Subtitle $fallbackIndex" else "Track $fallbackIndex"
        }

        if (isSubtitle) {
            if ((format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0) {
                parts += "Forced"
            } else if ((format.roleFlags and C.ROLE_FLAG_CAPTION) != 0) {
                parts += "CC"
            }
            if (codec.isNotEmpty()) parts += codec
        } else {
            val channelLabel = when (channels) {
                1 -> "Mono"
                2 -> "Stereo"
                6 -> "5.1"
                8 -> "7.1"
                else -> if (channels > 0) "${channels}ch" else ""
            }
            val techSuffix = listOf(codec, channelLabel).filter { it.isNotEmpty() }.joinToString(" ")
            if (techSuffix.isNotEmpty()) parts += techSuffix
        }

        return TrackOption(
            groupIndex = groupIndex,
            trackIndex = trackIndex,
            label = parts.joinToString(" · "),
            language = displayLang.ifEmpty { langCode.uppercase(Locale.US) },
            codec = codec,
            channels = channels,
            isSelected = isSelected,
            isSupported = isSupported,
        )
    }

    private fun updateVideoQualityLabel(tracks: Tracks, videoSize: VideoSize) {
        var selectedFormat: Format? = null
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_VIDEO) {
                for (i in 0 until group.length) {
                    if (group.isTrackSelected(i)) {
                        selectedFormat = group.getTrackFormat(i)
                        break
                    }
                }
                if (selectedFormat != null) break
            }
        }

        val width = maxOf(
            videoSize.width.takeIf { it > 0 } ?: 0,
            selectedFormat?.width?.takeIf { it > 0 } ?: 0,
        )
        val height = maxOf(
            videoSize.height.takeIf { it > 0 } ?: 0,
            selectedFormat?.height?.takeIf { it > 0 } ?: 0,
        )

        if (width <= 0 && height <= 0) {
            _uiState.update { it.copy(videoQualityLabel = "") }
            return
        }

        val resTier = when {
            width >= 3800 || height >= 2100 -> "4K"
            width >= 2500 || height >= 1400 -> "1440p"
            width >= 1900 || height >= 1060 -> "1080p"
            width >= 1260 || height >= 700 -> "720p"
            height > 0 -> "${height}p"
            else -> ""
        }

        val fps = selectedFormat?.frameRate?.takeIf { it > 0f }?.roundToInt() ?: 0
        val resWithFps = if (resTier.isNotEmpty() && fps >= 48) {
            "$resTier$fps"
        } else {
            resTier
        }

        val transfer = selectedFormat?.colorInfo?.colorTransfer ?: Format.NO_VALUE
        val hdrTag = when (transfer) {
            C.COLOR_TRANSFER_ST2084, C.COLOR_TRANSFER_HLG -> "HDR"
            else -> ""
        }

        val codecTag = mapCodecLabel(selectedFormat?.sampleMimeType, selectedFormat?.codecs)
        val label = listOf(resWithFps, hdrTag, codecTag)
            .filter { it.isNotEmpty() }
            .joinToString(" · ")

        _uiState.update { it.copy(videoQualityLabel = label) }
    }

    private fun mapCodecLabel(mimeType: String?, codecs: String?): String {
        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        val raw = codecs?.lowercase(Locale.US).orEmpty()
        return when {
            mime == MimeTypes.VIDEO_H265 || raw.startsWith("hvc") || raw.startsWith("hev") -> "HEVC"
            mime == MimeTypes.VIDEO_H264 || raw.startsWith("avc") -> "H.264"
            mime == MimeTypes.VIDEO_AV1 || raw.startsWith("av01") -> "AV1"
            mime == MimeTypes.VIDEO_VP9 || raw.startsWith("vp9") -> "VP9"
            mime == MimeTypes.AUDIO_E_AC3 || mime == MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3"
            mime == MimeTypes.AUDIO_AC3 -> "AC-3"
            mime == MimeTypes.AUDIO_DTS || mime == MimeTypes.AUDIO_DTS_HD || mime == MimeTypes.AUDIO_DTS_X -> "DTS"
            mime == MimeTypes.AUDIO_TRUEHD -> "TrueHD"
            mime == MimeTypes.AUDIO_FLAC -> "FLAC"
            mime == MimeTypes.AUDIO_AAC -> "AAC"
            mime == MimeTypes.AUDIO_OPUS -> "Opus"
            mime == MimeTypes.AUDIO_MPEG -> "MP3"
            mime == MimeTypes.APPLICATION_SUBRIP -> "SRT"
            mime == MimeTypes.TEXT_VTT -> "VTT"
            mime == MimeTypes.TEXT_SSA -> "ASS"
            mime == MimeTypes.APPLICATION_PGS -> "PGS"
            else -> ""
        }
    }

    private fun applyTrackLanguagePreferences(player: ExoPlayer, currentSettings: PlaybackSettings) {
        val audioLang = currentSettings.preferredAudioLanguage.trim()
        val subtitleLang = currentSettings.preferredSubtitleLanguage.trim()
        val builder = player.trackSelectionParameters.buildUpon()

        if (audioLang.isNotEmpty()) {
            builder.setPreferredAudioLanguage(audioLang)
        } else if (currentSettings.preferredLanguage.isNotBlank()) {
            builder.setPreferredAudioLanguages(*preferredLanguageCodes(currentSettings.preferredLanguage))
        } else {
            builder.setPreferredAudioLanguage(null)
        }

        if (subtitleLang.isEmpty()) {
            builder
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .setPreferredTextLanguage(null)
        } else {
            builder
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setPreferredTextLanguage(subtitleLang)
        }

        player.trackSelectionParameters = builder.build()
    }

    private fun syncLoudnessEnhancer(
        player: ExoPlayer,
        sessionIdOverride: Int = player.audioSessionId,
    ) {
        // Bypass LoudnessEnhancer automatically whenever HDMI audio passthrough is enabled.
        if (!settings.enableLoudnessNormalization || settings.preferAudioPassthrough) {
            releaseLoudnessEnhancer()
            return
        }
        if (sessionIdOverride == C.AUDIO_SESSION_ID_UNSET || sessionIdOverride <= 0) {
            return
        }
        if (loudnessEnhancer != null && loudnessSessionId == sessionIdOverride) {
            runCatching {
                loudnessEnhancer?.setTargetGain(LOUDNESS_TARGET_GAIN_MB)
                loudnessEnhancer?.enabled = true
            }
            return
        }
        releaseLoudnessEnhancer()
        runCatching {
            LoudnessEnhancer(sessionIdOverride).apply {
                setTargetGain(LOUDNESS_TARGET_GAIN_MB)
                enabled = true
            }
        }.onSuccess { enhancer ->
            loudnessEnhancer = enhancer
            loudnessSessionId = sessionIdOverride
        }.onFailure {
            loudnessEnhancer = null
            loudnessSessionId = C.AUDIO_SESSION_ID_UNSET
        }
    }

    private fun releaseLoudnessEnhancer() {
        val enhancer = loudnessEnhancer ?: return
        loudnessEnhancer = null
        loudnessSessionId = C.AUDIO_SESSION_ID_UNSET
        runCatching { enhancer.enabled = false }
        runCatching { enhancer.release() }
    }

    private fun preferredLanguageCodes(code: String): Array<String> {
        return when (code.trim().uppercase(Locale.US)) {
            "EN", "ENG", "" -> arrayOf("en", "eng")
            "ES", "SPA" -> arrayOf("es", "spa")
            "FR", "FRA", "FRE" -> arrayOf("fr", "fra", "fre")
            "DE", "DEU", "GER" -> arrayOf("de", "deu", "ger")
            "PT", "POR" -> arrayOf("pt", "por")
            "IT", "ITA" -> arrayOf("it", "ita")
            else -> arrayOf(code.trim().lowercase(Locale.US))
        }
    }

    private fun showTransientStatus(message: String) {
        statusBannerJob?.cancel()
        _uiState.update { it.copy(statusMessage = message) }
        statusBannerJob = scope.launch {
            delay(STATUS_BANNER_DURATION_MS)
            _uiState.update { current ->
                if (current.statusMessage == message) current.copy(statusMessage = null) else current
            }
        }
    }

    private fun clearReconnectingStatus() {
        statusBannerJob?.cancel()
        _uiState.update { current ->
            if (current.statusMessage?.startsWith("Reconnecting") == true) {
                current.copy(statusMessage = null)
            } else {
                current
            }
        }
    }

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    companion object {
        private const val REALISTIC_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Google TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        private const val CONNECT_TIMEOUT_SEC = 15L
        private const val READ_TIMEOUT_SEC = 30L

        private const val MIN_BUFFER_MS = 15_000
        private const val MAX_BUFFER_MS = 50_000
        private const val BUFFER_FOR_PLAYBACK_MS = 2_500
        private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 5_000

        private const val POSITION_TICK_MS = 500L
        private const val STATUS_BANNER_DURATION_MS = 3_500L
        private const val NEXT_EPISODE_WINDOW_MS = 15_000L
        private const val MIN_EPISODE_DURATION_FOR_NEXT_MS = 60_000L
        private const val LOUDNESS_TARGET_GAIN_MB = 450

        private val PERMANENT_DEAD_HTTP_CODES = setOf(401, 403, 404, 410)
        private val RECONNECT_BACKOFF_MS = longArrayOf(500L, 1_500L, 3_000L)
    }
}
