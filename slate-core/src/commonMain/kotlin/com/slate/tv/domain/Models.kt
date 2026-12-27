package com.slate.tv.domain

enum class MediaType {
    LIVE_TV,
    MOVIE,
    SERIES,
}

enum class NavDestination(val label: String) {
    SEARCH("Search"),
    HOME("Home"),
    LIVE_TV("Live TV"),
    MOVIES("Movies"),
    SERIES("Series"),
    LIBRARY("Library"),
    RECORDINGS("Recordings"),
    SETTINGS("Settings"),
}

enum class CatalogSubTab(val label: String) {
    DISCOVER("Discover"),
    GENRES("Genres"),
    PROVIDERS("Streaming"),
    SAVED("Saved"),
    HISTORY("History"),
    FOLDERS("Browse All"),
}

enum class LiveSubTab(val label: String) {
    GUIDE("Guide"),
    FAVORITES("Favorites"),
    RECENT("Recent"),
    CATEGORIES("Categories"),
    ALL("All"),
}

enum class LibrarySubTab(val label: String) {
    CONTINUE("Continue"),
    SAVED("Saved"),
    HISTORY("History"),
    FAV_CHANNELS("Channels"),
}

data class MediaCardModel(
    val itemKey: String,
    val mediaType: MediaType,
    val tmdbId: Int?,
    val title: String,
    val year: Int,
    val rating: Float,
    val runtime: Int,
    val posterUrl: String,
    val backdropUrl: String,
    val qualityBadge: String,
    val sourceCount: Int,
    val providerName: String = "",
    val providerAccentHex: Long = 0xFF3B82F6,
    val synopsis: String = "",
    val techReadout: String = "",
    val progressFraction: Float = 0f,
    val episodeLabel: String = "",
    val hasNewEpisode: Boolean = false,
    val certification: String = "",
    /** A day to show under the title: when it comes out, or when its next episode airs. "" for most cards. */
    val dateLabel: String = "",
    val isReminded: Boolean = false,
)

data class LiveCardModel(
    val channelKey: String,
    val streamId: String,
    val channelNum: Int,
    val channelName: String,
    val categoryId: String,
    val categoryName: String,
    val logoUrl: String,
    val streamUrl: String,
    val isFavorite: Boolean,
    val nowTitle: String,
    val nowDescription: String,
    val nextTitle: String,
    val remainingLabel: String,
    val progressFraction: Float,
    val qualityLabel: String,
    val backdropUrl: String = "", // populated ONLY when EPG high-confidence matches TMDB
    val matchedVodItemKey: String? = null,
    val hasGuide: Boolean = false, // a real (non-placeholder) programme is on now
    val isDead: Boolean = false,
    val epgChannelId: String = "",
    /** Days of provider archive; 0 when the channel has no catch-up. */
    val catchUpDays: Int = 0,
)

enum class ShelfCardStyle {
    POSTER_2_3,
    CONTINUE_16_9,
    LIVE_16_9,
}

data class ShelfRowModel(
    val id: String,
    val title: String,
    val mediaType: MediaType, // Strict purity: every row is exclusively LIVE_TV, MOVIE, or SERIES
    val accentHex: Long,
    val sortCue: String,
    val cardStyle: ShelfCardStyle,
    val vodItems: List<MediaCardModel> = emptyList(),
    val liveItems: List<LiveCardModel> = emptyList(),
)

data class HeroStageModel(
    val itemKey: String,
    val mediaType: MediaType,
    val title: String,
    val providerLabel: String,
    val providerAccentHex: Long,
    val typeLabel: String,
    val rating: Float,
    val year: Int,
    val lengthLabel: String,
    val qualityBadge: String,
    val synopsis: String,
    val playLabel: String,
    val sourceCount: Int,
    val techReadout: String,
    val backdropUrl: String,
    val isLive: Boolean = false,
    val liveChannel: LiveCardModel? = null,
)

/** A channel row in the Guide grid. */
data class GuideChannelModel(
    val channelKey: String,
    val epgChannelId: String,
    val channelNum: Int,
    val name: String,
    val logoUrl: String,
    val isFavorite: Boolean,
    /** Days of provider archive; 0 when the channel has no catch-up. */
    val catchUpDays: Int,
)

data class KidsLiveCategoryModel(
    val key: String,
    val playlistId: Long,
    val categoryId: String,
    val name: String,
)

data class KidsLiveChannelModel(
    val categoryKey: String,
    val channel: GuideChannelModel,
)

/** Everything a parent may allow for a Kids profile. Adult content is never listed. */
data class KidsLiveEditorModel(
    val categories: List<KidsLiveCategoryModel> = emptyList(),
    val channels: List<KidsLiveChannelModel> = emptyList(),
    val allowlist: KidsLiveAllowlist = KidsLiveAllowlist(),
)

data class GuideProgrammeModel(
    val epgChannelId: String,
    val title: String,
    val description: String,
    val startMs: Long,
    val endMs: Long,
)

data class SourceOption(
    val sourceId: String,
    val streamUrl: String,
    val label: String,
    val rawTitle: String,
    val languageTag: String,
    val qualityLabel: String,
    val isCam: Boolean,
    val isPrimary: Boolean,
)

data class EpisodeModel(
    val episodeId: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val overview: String,
    val durationLabel: String,
    val stillUrl: String,
    val streamUrl: String,
    val progressFraction: Float = 0f,
    val completed: Boolean = false,
)

data class TitleDetailModel(
    val card: MediaCardModel,
    val overview: String,
    val cast: List<String>,
    val genres: List<String>,
    val certification: String,
    val isSaved: Boolean,
    val sources: List<SourceOption>,
    val seasons: Map<Int, List<EpisodeModel>> = emptyMap(),
    val relatedPlayable: List<MediaCardModel> = emptyList(),
    val resumePositionMs: Long = 0L,
    val resumeEpisodeId: String = "",
    /** Whose rating it is, when it isn't viewers' own: "critics". */
    val ratingNote: String = "",
    /** Cast in billing order, then directors or creators. Empty when the catalogue has none. */
    val people: List<PersonModel> = emptyList(),
    /** YouTube video id, "" when there is no trailer or the profile may not see it. */
    val trailerId: String = "",
    /** YYYY-MM-DD for a title that isn't in the playlist and isn't out yet; it has no sources. "" for all others. */
    val releaseDate: String = "",
    /** Studio, network or service. Only filled for a title that isn't out yet. */
    val company: String = "",
    /** "S23 E7 · Thursday 7 January", "" when no episode is announced. */
    val nextEpisodeLabel: String = "",
    /** 1 thumbs up, -1 thumbs down, 0 neither. */
    val vote: Int = 0,
    /** A finished film, or a series finished to its last episode. */
    val isWatched: Boolean = false,
    val inContinueWatching: Boolean = false,
    val isReminded: Boolean = false,
    /** Not out yet, or a show with a new season on the way. */
    val canRemind: Boolean = false,
) {
    val isUpcoming: Boolean get() = releaseDate.isNotEmpty()
}

/** What a card's menu needs to know about a title. */
data class TitleState(
    val title: String,
    val mediaType: MediaType,
    val isSaved: Boolean,
    val vote: Int,
    val isWatched: Boolean,
    /** Play picks up where it was left. */
    val canResume: Boolean,
    /** The episode a series would resume, or null when it has not been started. */
    val resumeEpisode: EpisodeModel? = null,
    /** Not in the playlist yet: there is nothing to play or mark, only a reminder to set. */
    val isUpcoming: Boolean = false,
    val isReminded: Boolean = false,
    val canRemind: Boolean = false,
)

enum class PersonRole { CAST, DIRECTOR, CREATOR }

data class PersonModel(
    val personId: Int,
    val name: String,
    val photoUrl: String,
    val role: PersonRole,
    /** The part they play, "" when unknown. */
    val character: String = "",
)

/** Someone's titles that this playlist has. */
data class PersonDetailModel(
    val personId: Int,
    val name: String,
    val photoUrl: String,
    val films: List<MediaCardModel>,
    val series: List<MediaCardModel>,
)

/** A recap or intro the viewer can jump past. */
data class SkipSegment(val label: String, val startMs: Long, val endMs: Long)

data class PlaybackRequest(
    val itemKey: String,
    val title: String,
    val subtitle: String,
    val mediaType: MediaType,
    val sources: List<SourceOption>,
    val initialSourceIndex: Int = 0,
    val startPositionMs: Long = 0L,
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    val episodeId: String = "",
    val nextEpisode: EpisodeModel? = null,
    val liveChannel: LiveCardModel? = null,
    /** Replay of a past programme from the provider archive: seekable, but never saved as history. */
    val isCatchUp: Boolean = false,
    val tmdbId: Int? = null,
)

data class SyncProgress(
    val isRunning: Boolean = false,
    val stage: String = "",
    val detail: String = "",
    val snapshotCount: Int = 0,
    val matchedVodCount: Int = 0,
    val totalVodCount: Int = 0,
    val liveCount: Int = 0,
    val lastSyncMs: Long = 0,
    val error: String? = null,
)

data class SearchResultsModel(
    val query: String = "",
    val movies: List<MediaCardModel> = emptyList(),
    val series: List<MediaCardModel> = emptyList(),
    val liveChannels: List<LiveCardModel> = emptyList(),
)

data class PlaybackSettings(
    val preferAudioPassthrough: Boolean = false,
    val zapDebounceMs: Long = 200L,
    val preferredLanguage: String = "EN",
    val preferredAudioLanguage: String = "en",
    val preferredSubtitleLanguage: String = "", // "" = Off by default
    val enableLoudnessNormalization: Boolean = false,
    /** Default to the LibVLC engine instead of Media3 for every stream. */
    val preferVlcEngine: Boolean = false,
    val offerSkipIntro: Boolean = true,
    val askStillWatching: Boolean = true,
    /** Switch the screen's refresh rate to suit the video. About this TV, so never synced or backed up. */
    val matchFrameRate: Boolean = false,
    val subtitleSize: SubtitleSize = SubtitleSize.MEDIUM,
    val subtitleStyle: SubtitleStyle = SubtitleStyle.STANDARD,
)

enum class SubtitleSize(val label: String) {
    SMALL("Small"), MEDIUM("Medium"), LARGE("Large"), EXTRA_LARGE("Extra large")
}

/** [STANDARD] is the TV's caption style, or the player's own look when that isn't set. */
enum class SubtitleStyle(val label: String) {
    STANDARD("Standard"), OUTLINE("White outline"), BOX("White on black"), YELLOW("Yellow outline")
}

/** A stored enum name, or [fallback] for one this version does not know. */
inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: fallback

/** Channel groups that read the same, for example one per playlist, are one row and are hidden together. */
data class ChannelGroupModel(val label: String, val names: Set<String>, val channels: Int, val hidden: Boolean)

data class ProfileModel(
    val id: Long,
    val name: String,
    val isKids: Boolean,
    val hasPin: Boolean,
    val accentHex: Long,
    /** A kids profile's character by name, or "" for the one that goes with its colour. */
    val character: String = "",
)

data class TraktStatus(
    val isConfigured: Boolean = false,
    val isLinked: Boolean = false,
    val username: String = "",
    val pendingUserCode: String = "",
    val verificationUrl: String = "",
)
