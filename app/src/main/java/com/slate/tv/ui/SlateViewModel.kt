package com.slate.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.slate.tv.BuildConfig
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.NavDestination
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SlateUiState(
    val activeDestination: NavDestination = NavDestination.HOME,
    val detailStack: List<String> = emptyList(),
    val activePlayback: PlaybackRequest? = null,
    val showQrSetup: Boolean = false,
    val isBootstrapping: Boolean = true,
    val refreshNonce: Int = 0,
    val bannerMessage: String? = null,
)

class SlateViewModel(
    private val repository: SlateRepositoryContract,
) : ViewModel() {

    val syncProgress: StateFlow<SyncProgress> = repository.syncProgress
    val activePlaylist: StateFlow<PlaylistConfigEntity?> = repository.activePlaylist
    val playbackSettings: StateFlow<PlaybackSettings> = repository.playbackSettings

    private val _uiState = MutableStateFlow(SlateUiState())
    val uiState: StateFlow<SlateUiState> = _uiState.asStateFlow()

    private var cachedLiveChannels: List<LiveCardModel> = emptyList()

    init {
        viewModelScope.launch {
            repository.bootstrapInitialState()
            val hasPlaylist = repository.activePlaylist.value != null
            _uiState.update {
                it.copy(
                    isBootstrapping = false,
                    showQrSetup = !hasPlaylist,
                )
            }
        }

        // Auto-dismiss onboarding QR overlay as soon as a playlist arrives (e.g. via phone Wi-Fi push)
        viewModelScope.launch {
            var previousId: Long? = null
            repository.activePlaylist.collect { playlist ->
                if (playlist != null && previousId == null) {
                    _uiState.update { state ->
                        if (state.showQrSetup) {
                            state.copy(
                                showQrSetup = false,
                                activeDestination = NavDestination.HOME,
                                refreshNonce = state.refreshNonce + 1,
                            )
                        } else {
                            state.copy(refreshNonce = state.refreshNonce + 1)
                        }
                    }
                }
                previousId = playlist?.id
            }
        }
    }

    fun selectDestination(destination: NavDestination) {
        _uiState.update {
            it.copy(
                activeDestination = destination,
                detailStack = emptyList(),
            )
        }
    }

    fun openDetail(itemKey: String) {
        if (itemKey.isBlank()) return
        _uiState.update { state ->
            if (state.detailStack.lastOrNull() == itemKey) state
            else state.copy(detailStack = state.detailStack + itemKey)
        }
    }

    fun popDetail() {
        _uiState.update { state ->
            if (state.detailStack.isEmpty()) state
            else state.copy(detailStack = state.detailStack.dropLast(1))
        }
    }

    fun openQrSetup() {
        _uiState.update { it.copy(showQrSetup = true) }
    }

    fun closeQrSetup() {
        if (activePlaylist.value == null) return
        _uiState.update { it.copy(showQrSetup = false) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun updateCachedLiveChannels(channels: List<LiveCardModel>) {
        cachedLiveChannels = channels
    }

    fun loadDevEnvPlaylist() {
        if (BuildConfig.DEV_XTREAM_HOST.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                repository.saveXtreamPlaylist(
                    name = "Dev Xtream",
                    host = BuildConfig.DEV_XTREAM_HOST,
                    username = BuildConfig.DEV_XTREAM_USER,
                    password = BuildConfig.DEV_XTREAM_PASS,
                    preferredLanguage = playbackSettings.value.preferredLanguage,
                )
                _uiState.update { it.copy(showQrSetup = false, activeDestination = NavDestination.HOME) }
                repository.syncAll(forceSnapshotRefresh = false)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(bannerMessage = err.message ?: "Failed to load dev playlist")
                }
            }
        }
    }

    fun playVod(
        itemKey: String,
        sourceIndex: Int = 0,
        episode: EpisodeModel? = null,
    ) {
        viewModelScope.launch {
            val request = repository.buildPlaybackRequestForItem(
                itemKey = itemKey,
                sourceIndex = sourceIndex,
                episode = episode,
            )
            if (request != null) {
                _uiState.update { it.copy(activePlayback = request) }
            } else {
                _uiState.update { it.copy(bannerMessage = "No playable stream found for this title") }
            }
        }
    }

    /** Plays a request built elsewhere (e.g. a catch-up replay from the Guide). */
    fun playRequest(request: PlaybackRequest) {
        _uiState.update { it.copy(activePlayback = request) }
    }

    fun playLive(channelKey: String) {
        viewModelScope.launch {
            if (cachedLiveChannels.isEmpty()) {
                cachedLiveChannels = repository.getLiveChannels(LiveSubTab.ALL)
            }
            val request = repository.buildPlaybackRequestForLive(channelKey)
            if (request != null) {
                _uiState.update { it.copy(activePlayback = request) }
                repository.recordLiveWatch(channelKey)
            } else {
                _uiState.update { it.copy(bannerMessage = "Unable to open Live stream") }
            }
        }
    }

    fun savePlaybackProgress(positionMs: Long, durationMs: Long) {
        val current = _uiState.value.activePlayback ?: return
        if (current.mediaType == MediaType.LIVE_TV || durationMs <= 0L) return

        viewModelScope.launch {
            repository.recordVodProgress(
                itemKey = current.itemKey,
                mediaType = current.mediaType,
                title = current.title,
                posterUrl = current.posterUrl,
                backdropUrl = current.backdropUrl,
                positionMs = positionMs,
                durationMs = durationMs,
                seasonNumber = current.seasonNumber,
                episodeNumber = current.episodeNumber,
                episodeId = current.episodeId,
                episodeTitle = current.subtitle,
            )
        }
    }

    fun playNextEpisode(episode: EpisodeModel) {
        val current = _uiState.value.activePlayback ?: return
        playVod(
            itemKey = current.itemKey,
            sourceIndex = current.initialSourceIndex,
            episode = episode,
        )
    }

    fun zapLiveChannel(delta: Int) {
        val current = _uiState.value.activePlayback ?: return
        val currentKey = current.liveChannel?.channelKey ?: current.itemKey
        viewModelScope.launch {
            if (cachedLiveChannels.isEmpty()) {
                cachedLiveChannels = repository.getLiveChannels(LiveSubTab.ALL)
            }
            if (cachedLiveChannels.isEmpty()) return@launch
            val currentIdx = cachedLiveChannels.indexOfFirst { it.channelKey == currentKey }
            val nextIdx = if (currentIdx < 0) {
                0
            } else {
                Math.floorMod(currentIdx + delta, cachedLiveChannels.size)
            }
            val targetChannel = cachedLiveChannels[nextIdx]
            val nextRequest = repository.buildPlaybackRequestForLive(targetChannel.channelKey)
            if (nextRequest != null) {
                _uiState.update { it.copy(activePlayback = nextRequest) }
                repository.recordLiveWatch(targetChannel.channelKey)
            }
        }
    }

    fun recordLiveWatchObserved(channelKey: String, observedQuality: String) {
        viewModelScope.launch {
            repository.recordLiveWatch(channelKey, observedQuality)
        }
    }

    fun exitPlayback() {
        _uiState.update {
            // VOD exits refresh Continue Watching; live exits would only reorder the row under focus
            val wasLive = it.activePlayback?.mediaType == MediaType.LIVE_TV
            it.copy(
                activePlayback = null,
                refreshNonce = if (wasLive) it.refreshNonce else it.refreshNonce + 1,
            )
        }
    }

    class Factory(
        private val repository: SlateRepositoryContract,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SlateViewModel(repository) as T
        }
    }
}
