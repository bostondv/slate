package com.slate.tv.domain

import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.VodCategoryEntity
import kotlinx.coroutines.flow.StateFlow

/**
 * Architectural boundary between the Data/Domain Engine and the Compose TV UI + Player layers.
 */
interface SlateRepositoryContract {
    val syncProgress: StateFlow<SyncProgress>
    val activePlaylist: StateFlow<PlaylistConfigEntity?>
    val allPlaylists: StateFlow<List<PlaylistConfigEntity>>
    val playbackSettings: StateFlow<PlaybackSettings>
    val activeProfileId: StateFlow<Long>
    val activeProfile: StateFlow<ProfileModel?>
    val allProfiles: StateFlow<List<ProfileModel>>

    suspend fun bootstrapInitialState()
    suspend fun saveXtreamPlaylist(
        name: String,
        host: String,
        username: String,
        password: String,
        preferredLanguage: String = "EN",
    ): PlaylistConfigEntity

    suspend fun saveM3uPlaylist(
        name: String,
        m3uUrl: String,
        xmltvUrl: String,
        preferredLanguage: String = "EN",
    ): PlaylistConfigEntity

    suspend fun saveStalkerPlaylist(
        name: String,
        portalUrl: String,
        macAddress: String,
        xmltvUrl: String = "",
        preferredLanguage: String = "EN",
    ): PlaylistConfigEntity = throw UnsupportedOperationException("Stalker playlists are not supported")

    /** Connects a personal source (Plex, Jellyfin, Emby, SMB) through its adapter and stores it. */
    suspend fun saveSourcePlaylist(
        protocol: String,
        name: String,
        fields: Map<String, String>,
        preferredLanguage: String = "EN",
    ): PlaylistConfigEntity = throw UnsupportedOperationException("$protocol sources are not supported")

    /** Resolves protocol-specific stream URIs (such as `stalker://`) into playable HTTP URLs just before playback. */
    suspend fun resolveStreamUrl(streamUrl: String): String = streamUrl

    suspend fun syncAll(forceSnapshotRefresh: Boolean = false)
    suspend fun syncPlaylist(playlistId: Long) {}

    // Discovery & Row Engine
    suspend fun buildHomeFeed(): Pair<HeroStageModel?, List<ShelfRowModel>>

    /**
     * What "More like this" adds after [shown], the title's own related titles. Asked for separately so those
     * never wait for it.
     */
    suspend fun moreLikeThis(itemKey: String, shown: List<MediaCardModel>): List<MediaCardModel> = emptyList()

    /** "Picks for You" for movies and for series, for Search before anything is typed. */
    suspend fun searchPicks(): List<ShelfRowModel> = emptyList()

    /** A catalogue grid's "Recommended" order: [cards] as they came, moved a little by taste. */
    suspend fun recommendedOrder(cards: List<MediaCardModel>): List<MediaCardModel> = cards

    /** "Reset recommendations": the active profile's history, saves and votes so far stop shaping what is suggested. */
    suspend fun resetRecommendations() {}

    /** Last feed built this process, so Home can paint instantly while it rebuilds. */
    val cachedHomeFeed: Pair<HeroStageModel?, List<ShelfRowModel>>? get() = null

    /** Home as this profile last saw it, from disk, with what's on now looked up fresh. */
    suspend fun loadSavedHomeFeed(): Pair<HeroStageModel?, List<ShelfRowModel>>? = null

    /** Last Discover shelves built this process, so Movies and Series can paint instantly while they rebuild. */
    fun cachedDiscoverFeed(mediaType: MediaType): Pair<HeroStageModel?, List<ShelfRowModel>>? = null

    /** The last full channel list, shown while a fresh one loads. */
    fun cachedLiveChannels(): List<LiveCardModel>? = null
    suspend fun buildCatalogSectionFeed(mediaType: MediaType, subTab: CatalogSubTab, genreId: Int? = null, providerBit: Long? = null, categoryId: String? = null): Pair<HeroStageModel?, List<ShelfRowModel>>

    /** Movies or Series → Streaming: the page of the service with [providerBit]. */
    suspend fun buildServiceFeed(mediaType: MediaType, providerBit: Long): ServiceFeed
    suspend fun buildLibraryFeed(subTab: LibrarySubTab): List<ShelfRowModel>
    suspend fun getVodCategories(mediaType: MediaType): List<VodCategoryEntity>
    /** Total playable titles of [mediaType] in active playlists (matched or not), Kids-filtered when a Kids profile is active. */
    suspend fun getVodCount(mediaType: MediaType): Int = 0
    suspend fun getLiveCategories(): List<LiveCategoryEntity>

    /** Writes the favorites' order; [channelKeys] is every favorite on screen. */
    suspend fun orderFavorites(channelKeys: List<String>) {}

    /** The profile's own channel groups. Empty for Kids, which has none. */
    suspend fun getOwnGroups(): List<OwnGroupModel> = emptyList()

    /** The new group's id, null when it can't be made. */
    suspend fun createOwnGroup(name: String): Long? = null
    suspend fun renameOwnGroup(groupId: Long, name: String) {}
    suspend fun deleteOwnGroup(groupId: Long) {}
    suspend fun moveOwnGroup(groupId: Long, up: Boolean) {}

    /** False when the group is full. */
    suspend fun setInOwnGroup(groupId: Long, channelKey: String, member: Boolean): Boolean = false

    /** Writes a group's order; [channelKeys] is every channel on screen. */
    suspend fun orderOwnGroup(groupId: Long, channelKeys: List<String>) {}

    suspend fun getChannelPicker(): ChannelPickerModel = ChannelPickerModel()

    /** Every channel group of the turned-on playlists, hidden ones included. Empty for Kids, which has its own list. */
    suspend fun getChannelGroups(): List<ChannelGroupModel> = emptyList()

    /** Hidden groups leave Live TV, the guide, Home and Search for this profile. Favorites in them stay. */
    suspend fun setChannelGroupsHidden(groups: Collection<ChannelGroupModel>, hidden: Boolean) = Unit
    /** [categoryId] is a [com.slate.tv.data.db.CategoryKey], since category ids repeat across playlists. */
    suspend fun getLiveChannels(subTab: LiveSubTab, categoryId: String? = null): List<LiveCardModel>

    /** Channels that have guide data, favorites first. Adult channels are excluded. */
    /** Recap and intro times for an episode; empty when unknown or turned off. */
    suspend fun getSkipSegments(request: PlaybackRequest): List<SkipSegment> = emptyList()

    suspend fun getGuideChannels(): List<GuideChannelModel> = emptyList()

    /** The channel a number on the remote stands for, if this profile may watch it. */
    suspend fun findChannelByNumber(number: Int): GuideChannelModel? = null

    /** Guide entries overlapping [startMs, endMs) keyed by epgChannelId, in start order. */
    suspend fun getGuideProgrammes(
        epgChannelIds: List<String>,
        startMs: Long,
        endMs: Long,
    ): Map<String, List<GuideProgrammeModel>> = emptyMap()

    /** Provider timeshift stream for a past programme, or null when the channel has no archive. */
    suspend fun buildCatchUpPlaybackRequest(
        channelKey: String,
        programme: GuideProgrammeModel,
    ): PlaybackRequest? = null

    // Detail, Search & Mutations
    /** A title in the playlist, or one that isn't out yet ([TitleDetailModel.isUpcoming]). Null when it is neither. */
    suspend fun getTitleDetail(itemKey: String): TitleDetailModel?
    suspend fun buildPlaybackRequestForItem(itemKey: String, sourceIndex: Int = 0, episode: EpisodeModel? = null): PlaybackRequest?
    suspend fun buildPlaybackRequestForLive(channelKey: String): PlaybackRequest?

    /** Episodes of a series by season, for the player's previous/next buttons and episode list. */
    suspend fun getSeriesEpisodes(itemKey: String): Map<Int, List<EpisodeModel>> = emptyMap()
    suspend fun search(query: String): SearchResultsModel
    suspend fun getSearchHistory(): List<String> = emptyList()
    suspend fun recordSearchQuery(query: String): List<String> = emptyList()
    suspend fun clearSearchHistory() {}

    /** "Remind me", apart from saving. Returns whether the title is reminded of now. */
    suspend fun toggleReminder(itemKey: String): Boolean = false

    suspend fun toggleSaved(itemKey: String, mediaType: MediaType): Boolean
    suspend fun toggleFavoriteChannel(channelKey: String): Boolean

    /** Null for an unknown person, and when a Kids profile may see none of their titles. */
    suspend fun getPerson(personId: Int): PersonDetailModel? = null

    /** Null for a title that is neither in the playlist nor coming, or that a Kids profile may not see. */
    suspend fun getTitleState(itemKey: String): TitleState? = null

    /** 1 up, -1 down, 0 to take it back. */
    suspend fun setVote(itemKey: String, mediaType: MediaType, vote: Int) {}

    /** Takes a title off Continue Watching until it is watched again. History keeps it. */
    suspend fun removeFromContinueWatching(itemKey: String) {}

    /** A film, a whole series ([episode] null) or one episode. */
    suspend fun setWatched(itemKey: String, episode: EpisodeModel?, watched: Boolean) {}
    suspend fun recordVodProgress(
        itemKey: String,
        mediaType: MediaType,
        title: String,
        posterUrl: String,
        backdropUrl: String,
        positionMs: Long,
        durationMs: Long,
        seasonNumber: Int = 0,
        episodeNumber: Int = 0,
        episodeId: String = "",
        episodeTitle: String = "",
    )
    suspend fun recordLiveWatch(channelKey: String, observedQuality: String = "")
    suspend fun markSourceFailed(sourceId: String, errorCode: Int)
    suspend fun markLiveChannelDead(channelKey: String, isDead: Boolean) {}
    suspend fun updatePlaybackSettings(settings: PlaybackSettings)
    suspend fun getSnapshotStats(): Pair<Int, Long> // (catalogCount, lastUpdatedEpochMs)
    suspend fun getSavedCount(mediaType: MediaType): Int

    // Phase 3: Multi-Playlist Management
    suspend fun setPlaylistEnabled(playlistId: Long, enabled: Boolean) {}
    suspend fun setPlaylistPriority(playlistId: Long, priority: Int) {}
    suspend fun deletePlaylist(playlistId: Long) {}

    // Phase 3: Profiles & Kids Mode
    suspend fun switchProfile(profileId: Long, pin: String? = null): Boolean = false
    suspend fun verifyProfilePin(profileId: Long, pin: String): Boolean = true
    /** Wait left after too many wrong PINs; while above 0 every PIN is refused. */
    fun pinLockRemainingMs(profileId: Long): Long = 0L
    suspend fun createProfile(
        name: String,
        isKids: Boolean,
        pin: String? = null,
        accentHex: Long = 0xFF3B82F6L,
        character: String = "",
    ): ProfileModel? = null
    suspend fun setProfileLook(profileId: Long, accentHex: Long, character: String) {}
    suspend fun renameProfile(profileId: Long, name: String) {}
    suspend fun deleteProfile(profileId: Long): Boolean = false
    suspend fun setProfilePin(profileId: Long, pin: String?) {}
    /** Replaces a forgotten PIN for someone who knows a playlist's password (or M3U address). Null when done, else why not. */
    suspend fun resetProfilePin(profileId: Long, playlistSecret: String, newPin: String): String? = "Not available"
    suspend fun setKidsChannelApproved(profileId: Long, channelKey: String, approved: Boolean) {}
    suspend fun setKidsCategoryApproved(profileId: Long, playlistId: Long, categoryId: String, approved: Boolean) {}
    suspend fun getKidsLiveEditor(profileId: Long): KidsLiveEditorModel = KidsLiveEditorModel()

    // Phase 3: User-Owned Sync / Backup
    suspend fun exportEncryptedBackup(passphrase: String): String = ""
    suspend fun importEncryptedBackup(payload: String, passphrase: String): Boolean = false
}
