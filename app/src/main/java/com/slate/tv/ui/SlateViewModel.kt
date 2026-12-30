package com.slate.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.slate.tv.BuildConfig
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.domain.ChannelListRef
import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.KidsLiveGate
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.NavDestination
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface PinPromptState {
    val title: String
    val subtitle: String
    val verifyProfileId: Long

    fun withSubtitle(subtitle: String): PinPromptState

    data class SwitchProfile(
        val target: ProfileModel,
        override val verifyProfileId: Long,
        val verifyViaSwitch: Boolean,
        override val title: String,
        override val subtitle: String,
    ) : PinPromptState {
        override fun withSubtitle(subtitle: String) = copy(subtitle = subtitle)
    }

    data class OpenSettings(
        override val verifyProfileId: Long,
        override val title: String,
        override val subtitle: String,
    ) : PinPromptState {
        override fun withSubtitle(subtitle: String) = copy(subtitle = subtitle)
    }

    data class EditKidsLive(
        val target: ProfileModel,
        override val verifyProfileId: Long,
        override val title: String,
        override val subtitle: String,
    ) : PinPromptState {
        override fun withSubtitle(subtitle: String) = copy(subtitle = subtitle)
    }
}

data class SlateUiState(
    val activeDestination: NavDestination = NavDestination.HOME,
    val detailStack: List<String> = emptyList(),
    val activePlayback: PlaybackRequest? = null,
    val lastPlayedKey: String? = null,
    val showQrSetup: Boolean = false,
    val showProfiles: Boolean = false,
    /** Non-null while the full-screen Slate Premium buy overlay is open. */
    val premiumFeature: PremiumFeature? = null,
    /** Kids profile whose Live TV allowlist a parent is editing; only set after the PIN gate. */
    val kidsLiveEditor: ProfileModel? = null,
    val pinPrompt: PinPromptState? = null,
    /** Profile whose forgotten PIN is being replaced from a phone; shown over the PIN pad. */
    val pinResetFor: ProfileModel? = null,
    val pinErrorMessage: String? = null,
    val pinErrorNonce: Int = 0,
    val isBootstrapping: Boolean = true,
    /** Set on offline cold start or "Open downloads" so Library opens straight to Offline. */
    val openLibraryOffline: Boolean = false,
    /** Slate started on a profile with a PIN: nothing behind the PIN pad or the picker is shown until one is unlocked. */
    val startLocked: Boolean = false,
    val refreshNonce: Int = 0,
    val bannerMessage: String? = null,
)

private const val EXIT_SAVE_TIMEOUT_MS = 1_000L

class SlateViewModel(
    private val repository: SlateRepositoryContract,
    private val isOnline: StateFlow<Boolean> = MutableStateFlow(true),
    private val canOpenOffline: Boolean = false,
) : ViewModel() {

    val syncProgress: StateFlow<SyncProgress> = repository.syncProgress
    val activePlaylist: StateFlow<PlaylistConfigEntity?> = repository.activePlaylist
    val allPlaylists: StateFlow<List<PlaylistConfigEntity>> = repository.allPlaylists
    val playbackSettings: StateFlow<PlaybackSettings> = repository.playbackSettings
    val activeProfile: StateFlow<ProfileModel?> = repository.activeProfile
    val allProfiles: StateFlow<List<ProfileModel>> = repository.allProfiles

    private val _uiState = MutableStateFlow(SlateUiState())
    val uiState: StateFlow<SlateUiState> = _uiState.asStateFlow()

    private var cachedLiveChannels: List<LiveCardModel> = emptyList()
    /** The list channel up/down is stepping through. */
    var channelList = ChannelListRef(LiveSubTab.ALL)
        private set
    private var progressSaveJob: Job? = null
    private var favoritesChanged = false

    /**
     * The phone and tablet setup form stays up after saving, to say how loading went. Without this the first
     * playlist to arrive closes setup.
     */
    var holdSetupOpen = false

    init {
        viewModelScope.launch {
            repository.bootstrapInitialState()
            val hasPlaylist = repository.activePlaylist.value != null || repository.allPlaylists.value.isNotEmpty()
            val locked = repository.activeProfile.value?.takeIf { it.hasPin }
            val startOffline = !isOnline.value && canOpenOffline
            _uiState.update {
                it.copy(
                    isBootstrapping = false,
                    showQrSetup = !hasPlaylist && !startOffline,
                    activeDestination = if (startOffline) NavDestination.LIBRARY else it.activeDestination,
                    openLibraryOffline = startOffline,
                    startLocked = locked != null,
                    showProfiles = locked != null,
                    pinPrompt = locked?.let(::unlockPrompt),
                )
            }
        }

        // Auto-dismiss onboarding QR overlay as soon as a playlist arrives (e.g. via phone Wi-Fi push or Room flow)
        viewModelScope.launch {
            var previousId: Long? = null
            repository.activePlaylist.collect { playlist ->
                if (playlist != null) {
                    _uiState.update { state ->
                        if (state.showQrSetup && !holdSetupOpen) {
                            state.copy(
                                showQrSetup = false,
                                activeDestination = NavDestination.HOME,
                                refreshNonce = state.refreshNonce + 1,
                            )
                        } else if (previousId == null) {
                            state.copy(refreshNonce = state.refreshNonce + 1)
                        } else {
                            state
                        }
                    }
                }
                previousId = playlist?.id
            }
        }
    }

    fun selectDestination(destination: NavDestination) {
        val currentProfile = activeProfile.value
        if (destination == NavDestination.SETTINGS && currentProfile?.isKids == true) {
            val pinHolder = if (currentProfile.hasPin) {
                currentProfile
            } else {
                allProfiles.value.firstOrNull { !it.isKids && it.hasPin }
            }
            if (pinHolder != null) {
                _uiState.update {
                    it.copy(
                        pinPrompt = PinPromptState.OpenSettings(
                            verifyProfileId = pinHolder.id,
                            title = "Enter ${pinHolder.name}'s PIN",
                            subtitle = "To open Settings",
                        ),
                        pinErrorMessage = null,
                    )
                }
                return
            }
        }

        _uiState.update {
            it.copy(
                activeDestination = destination,
                detailStack = emptyList(),
                showProfiles = false,
            )
        }
    }

    fun openDownloads() {
        _uiState.update {
            it.copy(
                activeDestination = NavDestination.LIBRARY,
                openLibraryOffline = true,
                detailStack = emptyList(),
                showProfiles = false,
            )
        }
    }

    fun consumeOpenLibraryOffline() {
        _uiState.update { if (!it.openLibraryOffline) it else it.copy(openLibraryOffline = false) }
    }

    fun openProfiles() {
        _uiState.update { it.copy(showProfiles = true) }
    }

    fun closeProfiles() {
        _uiState.update { if (it.startLocked) it else it.copy(showProfiles = false) }
    }

    fun openPremium(feature: PremiumFeature = PremiumFeature.GENERAL) {
        if (activeProfile.value?.isKids == true) return
        _uiState.update { it.copy(premiumFeature = feature) }
    }

    fun closePremium() {
        _uiState.update { it.copy(premiumFeature = null) }
    }

    private fun unlockPrompt(target: ProfileModel) = PinPromptState.SwitchProfile(
        target = target,
        verifyProfileId = target.id,
        verifyViaSwitch = true,
        title = "Enter ${target.name}'s PIN",
        subtitle = "This profile is locked",
    )

    fun requestSwitchProfile(target: ProfileModel) {
        val current = activeProfile.value
        if (target.id == current?.id && !_uiState.value.startLocked) {
            _uiState.update { it.copy(showProfiles = false) }
            return
        }

        if (target.hasPin) {
            _uiState.update {
                it.copy(
                    pinPrompt = unlockPrompt(target),
                    pinErrorMessage = null,
                )
            }
            return
        }

        if (current?.isKids == true && !target.isKids) {
            val guardian = if (current.hasPin) {
                current
            } else {
                allProfiles.value.firstOrNull { !it.isKids && it.hasPin }
            }
            if (guardian != null) {
                _uiState.update {
                    it.copy(
                        pinPrompt = PinPromptState.SwitchProfile(
                            target = target,
                            verifyProfileId = guardian.id,
                            verifyViaSwitch = false,
                            title = "Enter ${guardian.name}'s PIN",
                            subtitle = "To switch to ${target.name}",
                        ),
                        pinErrorMessage = null,
                    )
                }
                return
            }
        }

        viewModelScope.launch {
            val switched = repository.switchProfile(target.id, null)
            if (switched) {
                applyProfileSwitched(target)
            } else {
                _uiState.update { it.copy(bannerMessage = "Unable to switch profile") }
            }
        }
    }

    fun requestEditKidsLive(target: ProfileModel) {
        if (!target.isKids) return
        when (val gate = KidsLiveGate.resolve(activeProfile.value, target, allProfiles.value)) {
            KidsLiveGate.Open -> _uiState.update { it.copy(kidsLiveEditor = target) }
            is KidsLiveGate.RequirePin -> _uiState.update {
                it.copy(
                    pinPrompt = PinPromptState.EditKidsLive(
                        target = target,
                        verifyProfileId = gate.guardian.id,
                        title = "Enter ${gate.guardian.name}'s PIN",
                        subtitle = "To choose channels for ${target.name}",
                    ),
                    pinErrorMessage = null,
                )
            }
            KidsLiveGate.Blocked -> _uiState.update {
                it.copy(bannerMessage = "A parent can add channels from their own profile")
            }
        }
    }

    fun closeKidsLiveEditor() {
        forgetChannelList()
        _uiState.update { it.copy(kidsLiveEditor = null, refreshNonce = it.refreshNonce + 1) }
    }

    fun submitPinPrompt(pin: String) {
        val prompt = _uiState.value.pinPrompt ?: return
        viewModelScope.launch {
            when (prompt) {
                is PinPromptState.SwitchProfile -> {
                    val ok = if (prompt.verifyViaSwitch) {
                        repository.switchProfile(prompt.target.id, pin)
                    } else {
                        repository.verifyProfilePin(prompt.verifyProfileId, pin) &&
                            repository.switchProfile(prompt.target.id, null)
                    }
                    if (ok) {
                        applyProfileSwitched(prompt.target)
                    } else {
                        _uiState.update {
                            it.copy(
                                pinErrorMessage = "That PIN isn't right. Try again.",
                                pinErrorNonce = it.pinErrorNonce + 1,
                            )
                        }
                    }
                }

                is PinPromptState.EditKidsLive -> {
                    if (repository.verifyProfilePin(prompt.verifyProfileId, pin)) {
                        _uiState.update {
                            it.copy(pinPrompt = null, pinErrorMessage = null, kidsLiveEditor = prompt.target)
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                pinErrorMessage = "That PIN isn't right. Try again.",
                                pinErrorNonce = it.pinErrorNonce + 1,
                            )
                        }
                    }
                }

                is PinPromptState.OpenSettings -> {
                    val ok = repository.verifyProfilePin(prompt.verifyProfileId, pin)
                    if (ok) {
                        _uiState.update {
                            it.copy(
                                pinPrompt = null,
                                pinErrorMessage = null,
                                showProfiles = false,
                                activeDestination = NavDestination.SETTINGS,
                                detailStack = emptyList(),
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                pinErrorMessage = "That PIN isn't right. Try again.",
                                pinErrorNonce = it.pinErrorNonce + 1,
                            )
                        }
                    }
                }
            }
        }
    }

    fun requestPinReset() {
        val profile = allProfiles.value.firstOrNull { it.id == _uiState.value.pinPrompt?.verifyProfileId } ?: return
        _uiState.update { it.copy(pinResetFor = profile, pinErrorMessage = null) }
    }

    fun closePinReset() {
        _uiState.update { it.copy(pinResetFor = null) }
    }

    fun onPinReset(profileId: Long) {
        _uiState.update {
            if (it.pinResetFor?.id != profileId) return@update it
            it.copy(pinResetFor = null, pinPrompt = it.pinPrompt?.withSubtitle("PIN changed. Enter the new one."))
        }
    }

    fun dismissPinPrompt() {
        _uiState.update { it.copy(pinPrompt = null, pinErrorMessage = null) }
    }

    private fun applyProfileSwitched(target: ProfileModel) {
        forgetChannelList()
        _uiState.update { state ->
            val nextDestination = if (target.isKids && state.activeDestination == NavDestination.SETTINGS) {
                NavDestination.HOME
            } else {
                state.activeDestination
            }
            state.copy(
                activeDestination = nextDestination,
                detailStack = emptyList(),
                lastPlayedKey = null,
                startLocked = false,
                showProfiles = false,
                premiumFeature = if (target.isKids) null else state.premiumFeature,
                pinPrompt = null,
                pinErrorMessage = null,
                refreshNonce = state.refreshNonce + 1,
                bannerMessage = if (state.startLocked) null else "Switched to ${target.name}",
            )
        }
    }

    fun createProfile(
        name: String,
        isKids: Boolean,
        pin: String?,
        accentHex: Long,
        character: String,
    ) {
        viewModelScope.launch {
            val created = repository.createProfile(name, isKids, pin, accentHex, character)
            _uiState.update {
                it.copy(
                    bannerMessage = if (created != null) {
                        "Created profile ${created.name}"
                    } else {
                        "Unable to create profile"
                    },
                )
            }
        }
    }

    fun deleteProfile(profile: ProfileModel) {
        viewModelScope.launch {
            val wasActive = profile.id == activeProfile.value?.id
            val deleted = repository.deleteProfile(profile.id)
            if (deleted) {
                if (wasActive) {
                    repository.switchProfile(1L, null)
                    forgetChannelList()
                }
                _uiState.update {
                    it.copy(
                        refreshNonce = if (wasActive) it.refreshNonce + 1 else it.refreshNonce,
                        bannerMessage = "Deleted profile ${profile.name}",
                    )
                }
            } else {
                _uiState.update { it.copy(bannerMessage = "Default profile cannot be deleted") }
            }
        }
    }

    fun setProfileLook(profile: ProfileModel, accentHex: Long, character: String) {
        viewModelScope.launch { repository.setProfileLook(profile.id, accentHex, character) }
    }

    fun renameProfile(profile: ProfileModel, name: String) {
        viewModelScope.launch { repository.renameProfile(profile.id, name) }
    }

    fun updateProfilePin(profile: ProfileModel, pin: String?) {
        viewModelScope.launch {
            repository.setProfilePin(profile.id, pin)
            val message = if (pin.isNullOrBlank()) {
                "Removed PIN for ${profile.name}"
            } else {
                "Updated PIN for ${profile.name}"
            }
            _uiState.update { it.copy(bannerMessage = message) }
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
            if (state.detailStack.isEmpty()) return@update state
            val left = state.detailStack.dropLast(1)
            // The screen underneath stayed open, so it still lists what was saved before
            val reload = savedChanged && left.isEmpty()
            state.copy(detailStack = left, refreshNonce = if (reload) state.refreshNonce + 1 else state.refreshNonce)
        }
        if (_uiState.value.detailStack.isEmpty()) savedChanged = false
    }

    private var savedChanged = false

    /** A title was saved, marked or rated on its page. */
    fun onSavedChanged() {
        savedChanged = true
    }

    /** A card's menu changed what screens list. */
    fun onActivityChanged() {
        _uiState.update { it.copy(refreshNonce = it.refreshNonce + 1) }
    }

    fun openQrSetup() {
        _uiState.update { it.copy(showQrSetup = true) }
    }

    /** The setup form's playlist loaded: on to Home. */
    fun finishSetup() {
        holdSetupOpen = false
        _uiState.update {
            it.copy(showQrSetup = false, activeDestination = NavDestination.HOME, refreshNonce = it.refreshNonce + 1)
        }
    }

    fun closeQrSetup() {
        if (activePlaylist.value == null) return
        holdSetupOpen = false
        _uiState.update { it.copy(showQrSetup = false) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun clearLastPlayedKey() {
        _uiState.update { it.copy(lastPlayedKey = null) }
    }

    fun updateCachedLiveChannels(channels: List<LiveCardModel>, list: ChannelListRef = ChannelListRef(LiveSubTab.ALL)) {
        cachedLiveChannels = channels
        channelList = list
    }

    private fun forgetChannelList() = updateCachedLiveChannels(emptyList())

    /** The list's channels, or every channel when the list no longer has [channelKey]. */
    private suspend fun loadChannelList(channelKey: String) {
        if (cachedLiveChannels.isEmpty()) {
            cachedLiveChannels = repository.getLiveChannels(channelList.subTab, channelList.categoryKey)
        }
        if (channelList.subTab != LiveSubTab.ALL && cachedLiveChannels.none { it.channelKey == channelKey }) {
            updateCachedLiveChannels(repository.getLiveChannels(LiveSubTab.ALL))
        }
    }

    /** A favorite picked outside Live TV: channel up/down then steps through the favorites. */
    fun playFavorite(channelKey: String) {
        viewModelScope.launch {
            val list = ChannelListRef(LiveSubTab.FAVORITES)
            updateCachedLiveChannels(repository.getLiveChannels(list.subTab), list)
            playLive(channelKey)
        }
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
                _uiState.update {
                    it.copy(
                        activePlayback = request,
                        lastPlayedKey = request.itemKey,
                    )
                }
            } else {
                _uiState.update { it.copy(bannerMessage = "No playable stream found for this title") }
            }
        }
    }

    /** Start over, or the handoff from Live TV to the matched title. */
    fun playVodFromBeginning(itemKey: String, sourceIndex: Int = 0) {
        if (itemKey.isBlank()) return
        viewModelScope.launch {
            val request = repository.buildPlaybackRequestForItem(
                itemKey = itemKey,
                sourceIndex = sourceIndex,
                episode = null,
            )
            if (request != null) {
                _uiState.update {
                    it.copy(
                        activePlayback = request.copy(startPositionMs = 0L),
                        lastPlayedKey = request.itemKey,
                    )
                }
            } else {
                _uiState.update { it.copy(bannerMessage = "No playable VOD stream found") }
            }
        }
    }

    /** Plays a request built elsewhere (e.g. a catch-up replay from the Guide). */
    fun playRequest(request: PlaybackRequest) {
        val playedKey = request.liveChannel?.channelKey ?: request.itemKey
        _uiState.update {
            it.copy(
                activePlayback = request,
                lastPlayedKey = playedKey,
            )
        }
    }

    fun showBanner(message: String) {
        _uiState.update { it.copy(bannerMessage = message) }
    }

    fun playLive(channelKey: String) {
        viewModelScope.launch {
            loadChannelList(channelKey)
            val request = repository.buildPlaybackRequestForLive(channelKey)
            if (request != null) {
                _uiState.update {
                    it.copy(
                        activePlayback = request,
                        lastPlayedKey = request.liveChannel?.channelKey ?: channelKey,
                    )
                }
                repository.recordLiveWatch(channelKey)
            } else {
                _uiState.update { it.copy(bannerMessage = "Unable to open Live stream") }
            }
        }
    }

    fun markLiveChannelDead(channelKey: String) {
        if (channelKey.isBlank()) return
        cachedLiveChannels = cachedLiveChannels.map { channel ->
            if (channel.channelKey == channelKey) channel.copy(isDead = true) else channel
        }
        viewModelScope.launch {
            repository.markLiveChannelDead(channelKey, true)
        }
    }

    fun savePlaybackProgress(positionMs: Long, durationMs: Long) {
        val current = _uiState.value.activePlayback ?: return
        if (current.mediaType == MediaType.LIVE_TV || durationMs <= 0L) return

        progressSaveJob = viewModelScope.launch {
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

    /** Channel up and down follow the last list seen; call when what belongs in it, or its order, changed. */
    fun forgetChannelOrder() {
        cachedLiveChannels = emptyList()
    }

    fun zapLiveChannel(delta: Int) {
        val current = _uiState.value.activePlayback ?: return
        val currentKey = current.liveChannel?.channelKey ?: current.itemKey
        viewModelScope.launch {
            if (cachedLiveChannels.isEmpty()) loadChannelList(currentKey)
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
                _uiState.update {
                    it.copy(
                        activePlayback = nextRequest,
                        lastPlayedKey = targetChannel.channelKey,
                    )
                }
                repository.recordLiveWatch(targetChannel.channelKey)
            }
        }
    }

    fun recordLiveWatchObserved(channelKey: String, observedQuality: String) {
        viewModelScope.launch {
            repository.recordLiveWatch(channelKey, observedQuality)
        }
    }

    /** A channel was starred from the player, so Live TV reloads when it closes. */
    fun onFavoriteChanged() {
        favoritesChanged = true
    }

    fun exitPlayback() {
        viewModelScope.launch {
            // Continue Watching reloads on close, so let the final progress write land first.
            // Bounded: a long catalog sync transaction must not strand the user in the player.
            withTimeoutOrNull(EXIT_SAVE_TIMEOUT_MS) { progressSaveJob?.join() }
            _uiState.update {
                val playback = it.activePlayback ?: return@update it
                // VOD exits refresh Continue Watching; live exits must NOT nuke/reorder Home's Live row
                val wasLive = playback.mediaType == MediaType.LIVE_TV
                it.copy(
                    activePlayback = null,
                    refreshNonce = if (wasLive && !favoritesChanged) it.refreshNonce else it.refreshNonce + 1,
                )
            }
            favoritesChanged = false
        }
    }

    class Factory(
        private val repository: SlateRepositoryContract,
        private val isOnline: StateFlow<Boolean> = MutableStateFlow(true),
        private val canOpenOffline: Boolean = false,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SlateViewModel(repository, isOnline, canOpenOffline) as T
        }
    }
}
