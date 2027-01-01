import Foundation
import SlateCore

// MARK: - Navigation & Media Enums

public enum SlateDestination: String, CaseIterable, Identifiable, Hashable, Sendable {
    case home
    case liveTv
    case movies
    case series
    case library
    case search
    case settings

    public var id: String { rawValue }

    /// Primary navigation destinations shown in the phone tab bar and tablet rail.
    public static let primaryTabs: [SlateDestination] = [
        .home, .liveTv, .movies, .series, .library,
    ]

    public var label: String {
        switch self {
        case .home: return "Home"
        case .liveTv: return "Live TV"
        case .movies: return "Movies"
        case .series: return "Series"
        case .library: return "Library"
        case .search: return "Search"
        case .settings: return "Settings"
        }
    }

    public var systemImage: String {
        switch self {
        case .home: return "house"
        case .liveTv: return "tv"
        case .movies: return "film"
        case .series: return "play.tv"
        case .library: return "bookmark"
        case .search: return "magnifyingglass"
        case .settings: return "gearshape"
        }
    }

    public var activeSystemImage: String {
        switch self {
        case .home: return "house.fill"
        case .liveTv: return "tv.fill"
        case .movies: return "film.fill"
        case .series: return "play.tv.fill"
        case .library: return "bookmark.fill"
        case .search: return "magnifyingglass"
        case .settings: return "gearshape.fill"
        }
    }
}

public enum SlateMediaType: String, CaseIterable, Hashable, Sendable {
    case liveTv = "LIVE_TV"
    case movie = "MOVIE"
    case series = "SERIES"

    public init(raw: String) {
        switch raw.uppercased() {
        case "LIVE_TV", "LIVE": self = .liveTv
        case "SERIES", "SHOW", "TV": self = .series
        default: self = .movie
        }
    }

    public var displayLabel: String {
        switch self {
        case .liveTv: return "LIVE TV"
        case .movie: return "MOVIE"
        case .series: return "SERIES"
        }
    }
}

public enum DetailRoute: Hashable, Sendable {
    case item(itemKey: String)
    case person(name: String)
}

public enum OverlayRoute: Identifiable, Hashable, Sendable {
    case profiles
    case setup(isAddingSource: Bool)
    case linkDevice
    case premium
    case pinPad(profile: SwiftProfile)
    case kidsLiveEditor(profile: SwiftProfile)

    public var id: String {
        switch self {
        case .profiles: return "profiles"
        case .setup(let isAdding): return "setup-\(isAdding)"
        case .linkDevice: return "linkDevice"
        case .premium: return "premium"
        case .pinPad(let profile): return "pinPad-\(profile.id)"
        case .kidsLiveEditor(let profile): return "kidsLiveEditor-\(profile.id)"
        }
    }
}

// MARK: - Playlist & Sync DTOs

public struct SwiftPlaylist: Identifiable, Hashable, Sendable {
    public let id: Int64
    public let name: String
    public let protocolName: String
    public let serverUrl: String
    public let username: String
    public let m3uUrl: String
    public let xmltvUrl: String
    public let isActive: Bool
    public let lastSyncEpochMs: Int64
    public let vodCount: Int
    public let seriesCount: Int
    public let liveCount: Int
    public let priority: Int

    public init(
        id: Int64,
        name: String,
        protocolName: String,
        serverUrl: String,
        username: String,
        m3uUrl: String,
        xmltvUrl: String,
        isActive: Bool,
        lastSyncEpochMs: Int64,
        vodCount: Int,
        seriesCount: Int,
        liveCount: Int,
        priority: Int
    ) {
        self.id = id
        self.name = name
        self.protocolName = protocolName
        self.serverUrl = serverUrl
        self.username = username
        self.m3uUrl = m3uUrl
        self.xmltvUrl = xmltvUrl
        self.isActive = isActive
        self.lastSyncEpochMs = lastSyncEpochMs
        self.vodCount = vodCount
        self.seriesCount = seriesCount
        self.liveCount = liveCount
        self.priority = priority
    }

    init(_ dto: ApplePlaylist) {
        self.init(
            id: dto.id,
            name: dto.name,
            protocolName: dto.protocol,
            serverUrl: dto.serverUrl,
            username: dto.username,
            m3uUrl: dto.m3uUrl,
            xmltvUrl: dto.xmltvUrl,
            isActive: dto.isActive,
            lastSyncEpochMs: dto.lastSyncEpochMs,
            vodCount: Int(dto.vodCount),
            seriesCount: Int(dto.seriesCount),
            liveCount: Int(dto.liveCount),
            priority: Int(dto.priority)
        )
    }
}

public struct SwiftSyncResult: Hashable, Sendable {
    public let totalVodCount: Int
    public let matchedVodCount: Int
    public let totalLiveCount: Int
    public let partialErrors: [String]

    init(_ dto: AppleSyncResult) {
        self.totalVodCount = Int(dto.totalVodCount)
        self.matchedVodCount = Int(dto.matchedVodCount)
        self.totalLiveCount = Int(dto.totalLiveCount)
        self.partialErrors = dto.partialErrors
    }
}

// MARK: - Profile

public struct SwiftProfile: Identifiable, Hashable, Sendable {
    public let id: Int64
    public let name: String
    public let isKids: Bool
    public let hasPin: Bool
    public let pinHash: String
    public let accentHex: UInt64
    public let avatarKey: String

    public init(
        id: Int64,
        name: String,
        isKids: Bool,
        hasPin: Bool,
        pinHash: String,
        accentHex: UInt64,
        avatarKey: String
    ) {
        self.id = id
        self.name = name
        self.isKids = isKids
        self.hasPin = hasPin
        self.pinHash = pinHash
        self.accentHex = accentHex
        self.avatarKey = avatarKey
    }

    init(_ dto: AppleProfile) {
        self.init(
            id: dto.id,
            name: dto.name,
            isKids: dto.isKids,
            hasPin: dto.hasPin,
            pinHash: dto.pinHash,
            accentHex: UInt64(bitPattern: dto.accentHex),
            avatarKey: dto.avatarKey
        )
    }
}

// MARK: - Categories

public struct SwiftLiveCategory: Identifiable, Hashable, Sendable {
    public var id: String { key }
    public let key: String
    public let playlistId: Int64
    public let categoryId: String
    public let name: String

    public init(key: String, playlistId: Int64, categoryId: String, name: String) {
        self.key = key
        self.playlistId = playlistId
        self.categoryId = categoryId
        self.name = name
    }

    init(_ dto: AppleCategory) {
        self.init(
            key: dto.key,
            playlistId: dto.playlistId,
            categoryId: dto.categoryId,
            name: dto.name
        )
    }
}

public struct SwiftVodCategory: Identifiable, Hashable, Sendable {
    public var id: String { key }
    public let key: String
    public let playlistId: Int64
    public let categoryId: String
    public let name: String

    public init(key: String, playlistId: Int64, categoryId: String, name: String) {
        self.key = key
        self.playlistId = playlistId
        self.categoryId = categoryId
        self.name = name
    }

    init(_ dto: AppleCategory) {
        self.init(
            key: dto.key,
            playlistId: dto.playlistId,
            categoryId: dto.categoryId,
            name: dto.name
        )
    }
}

// MARK: - Media & Home Feed

public struct SwiftMediaItem: Identifiable, Hashable, Sendable {
    public var id: String { itemKey }
    public let itemKey: String
    public let mediaType: SlateMediaType
    public let tmdbId: Int
    public let title: String
    public let year: Int
    public let releaseDate: String
    public let rating: Double
    public let runtimeMinutes: Int
    public let categoryId: String
    public let categoryName: String
    public let posterUrl: String
    public let backdropUrl: String
    public let qualityLabel: String
    public let sourceCount: Int
    public let certification: String
    public let progressFraction: Double
    public let episodeLabel: String

    public var posterURL: URL? { URL(string: posterUrl) }
    public var backdropURL: URL? { URL(string: backdropUrl) }

    public init(
        itemKey: String,
        mediaType: SlateMediaType,
        tmdbId: Int = 0,
        title: String,
        year: Int = 0,
        releaseDate: String = "",
        rating: Double = 0,
        runtimeMinutes: Int = 0,
        categoryId: String = "",
        categoryName: String = "",
        posterUrl: String = "",
        backdropUrl: String = "",
        qualityLabel: String = "",
        sourceCount: Int = 1,
        certification: String = "",
        progressFraction: Double = 0,
        episodeLabel: String = ""
    ) {
        self.itemKey = itemKey
        self.mediaType = mediaType
        self.tmdbId = tmdbId
        self.title = title
        self.year = year
        self.releaseDate = releaseDate
        self.rating = rating
        self.runtimeMinutes = runtimeMinutes
        self.categoryId = categoryId
        self.categoryName = categoryName
        self.posterUrl = posterUrl
        self.backdropUrl = backdropUrl
        self.qualityLabel = qualityLabel
        self.sourceCount = sourceCount
        self.certification = certification
        self.progressFraction = progressFraction
        self.episodeLabel = episodeLabel
    }

    init(_ dto: AppleMediaItem) {
        self.init(
            itemKey: dto.itemKey,
            mediaType: SlateMediaType(raw: dto.mediaType),
            tmdbId: Int(dto.tmdbId),
            title: dto.title,
            year: Int(dto.year),
            releaseDate: dto.releaseDate,
            rating: dto.rating,
            runtimeMinutes: Int(dto.runtimeMinutes),
            categoryId: dto.categoryId,
            categoryName: dto.categoryName,
            posterUrl: dto.posterUrl,
            backdropUrl: dto.backdropUrl,
            qualityLabel: dto.qualityLabel,
            sourceCount: Int(dto.sourceCount),
            certification: dto.certification,
            progressFraction: dto.progressFraction,
            episodeLabel: dto.episodeLabel
        )
    }
}

public struct SwiftLiveChannel: Identifiable, Hashable, Sendable {
    public var id: String { channelKey }
    public let channelKey: String
    public let playlistId: Int64
    public let streamId: String
    public let channelNum: Int
    public let name: String
    public let categoryId: String
    public let categoryName: String
    public let logoUrl: String
    public let epgChannelId: String
    public let streamUrl: String
    public let isFavorite: Bool
    public let lastWatchedAtMs: Int64
    public let watchCount: Int
    public let observedQuality: String
    public let tvArchive: Bool
    public let tvArchiveDays: Int
    public let nowTitle: String
    public let nowDescription: String
    public let nextTitle: String
    public let remainingLabel: String
    public let progressFraction: Double

    public var logoURL: URL? { URL(string: logoUrl) }

    public init(
        channelKey: String,
        playlistId: Int64,
        streamId: String,
        channelNum: Int,
        name: String,
        categoryId: String,
        categoryName: String,
        logoUrl: String,
        epgChannelId: String,
        streamUrl: String,
        isFavorite: Bool,
        lastWatchedAtMs: Int64,
        watchCount: Int,
        observedQuality: String,
        tvArchive: Bool,
        tvArchiveDays: Int,
        nowTitle: String = "",
        nowDescription: String = "",
        nextTitle: String = "",
        remainingLabel: String = "",
        progressFraction: Double = 0
    ) {
        self.channelKey = channelKey
        self.playlistId = playlistId
        self.streamId = streamId
        self.channelNum = channelNum
        self.name = name
        self.categoryId = categoryId
        self.categoryName = categoryName
        self.logoUrl = logoUrl
        self.epgChannelId = epgChannelId
        self.streamUrl = streamUrl
        self.isFavorite = isFavorite
        self.lastWatchedAtMs = lastWatchedAtMs
        self.watchCount = watchCount
        self.observedQuality = observedQuality
        self.tvArchive = tvArchive
        self.tvArchiveDays = tvArchiveDays
        self.nowTitle = nowTitle
        self.nowDescription = nowDescription
        self.nextTitle = nextTitle
        self.remainingLabel = remainingLabel
        self.progressFraction = progressFraction
    }

    init(_ dto: AppleLiveChannel) {
        self.init(
            channelKey: dto.channelKey,
            playlistId: dto.playlistId,
            streamId: dto.streamId,
            channelNum: Int(dto.channelNum),
            name: dto.name,
            categoryId: dto.categoryId,
            categoryName: dto.categoryName,
            logoUrl: dto.logoUrl,
            epgChannelId: dto.epgChannelId,
            streamUrl: dto.streamUrl,
            isFavorite: dto.isFavorite,
            lastWatchedAtMs: dto.lastWatchedAtMs,
            watchCount: Int(dto.watchCount),
            observedQuality: dto.observedQuality,
            tvArchive: dto.tvArchive,
            tvArchiveDays: Int(dto.tvArchiveDays),
            nowTitle: dto.nowTitle,
            nowDescription: dto.nowDescription,
            nextTitle: dto.nextTitle,
            remainingLabel: dto.remainingLabel,
            progressFraction: dto.progressFraction
        )
    }
}

public struct SwiftEpgProgram: Identifiable, Hashable, Sendable {
    public let id: Int64
    public let epgChannelId: String
    public let title: String
    public let description: String
    public let startEpochMs: Int64
    public let endEpochMs: Int64
    public let iconUrl: String

    public init(
        id: Int64,
        epgChannelId: String,
        title: String,
        description: String,
        startEpochMs: Int64,
        endEpochMs: Int64,
        iconUrl: String
    ) {
        self.id = id
        self.epgChannelId = epgChannelId
        self.title = title
        self.description = description
        self.startEpochMs = startEpochMs
        self.endEpochMs = endEpochMs
        self.iconUrl = iconUrl
    }

    init(_ dto: AppleEpgProgramme) {
        self.init(
            id: dto.id,
            epgChannelId: dto.epgChannelId,
            title: dto.title,
            description: dto.description_,
            startEpochMs: dto.startEpochMs,
            endEpochMs: dto.endEpochMs,
            iconUrl: dto.iconUrl
        )
    }
}

public struct SwiftHero: Identifiable, Hashable, Sendable {
    public var id: String { itemKey }
    public let itemKey: String
    public let mediaType: SlateMediaType
    public let title: String
    public let providerLabel: String
    public let providerAccentHex: UInt64
    public let typeLabel: String
    public let rating: Double
    public let year: Int
    public let lengthLabel: String
    public let qualityBadge: String
    public let synopsis: String
    public let playLabel: String
    public let sourceCount: Int
    public let backdropUrl: String
    public let isLive: Bool

    public var backdropURL: URL? { URL(string: backdropUrl) }

    init(_ dto: AppleHero) {
        self.itemKey = dto.itemKey
        self.mediaType = SlateMediaType(raw: dto.mediaType)
        self.title = dto.title
        self.providerLabel = dto.providerLabel
        self.providerAccentHex = UInt64(bitPattern: dto.providerAccentHex)
        self.typeLabel = dto.typeLabel
        self.rating = dto.rating
        self.year = Int(dto.year)
        self.lengthLabel = dto.lengthLabel
        self.qualityBadge = dto.qualityBadge
        self.synopsis = dto.synopsis
        self.playLabel = dto.playLabel
        self.sourceCount = Int(dto.sourceCount)
        self.backdropUrl = dto.backdropUrl
        self.isLive = dto.isLive
    }
}

public struct SwiftHomeShelf: Identifiable, Hashable, Sendable {
    public let id: String
    public let title: String
    public let mediaType: SlateMediaType
    public let accentHex: UInt64
    public let sortCue: String
    public let cardStyle: String
    public let vodItems: [SwiftMediaItem]
    public let liveItems: [SwiftLiveChannel]

    init(_ dto: AppleShelfRow) {
        self.id = dto.id
        self.title = dto.title
        self.mediaType = SlateMediaType(raw: dto.mediaType)
        self.accentHex = UInt64(bitPattern: dto.accentHex)
        self.sortCue = dto.sortCue
        self.cardStyle = dto.cardStyle
        self.vodItems = dto.vodItems.map(SwiftMediaItem.init)
        self.liveItems = dto.liveItems.map(SwiftLiveChannel.init)
    }
}

public struct SwiftHomeFeed: Hashable, Sendable {
    public let hero: SwiftHero?
    public let shelves: [SwiftHomeShelf]

    public init(hero: SwiftHero? = nil, shelves: [SwiftHomeShelf] = []) {
        self.hero = hero
        self.shelves = shelves
    }

    init(_ dto: AppleHomeFeed) {
        self.hero = dto.hero.map(SwiftHero.init)
        self.shelves = dto.rows.map(SwiftHomeShelf.init)
    }
}

// MARK: - Detail, Episodes, People & Streams

public struct SwiftStreamOption: Identifiable, Hashable, Sendable {
    public var id: String { sourceId }
    public let sourceId: String
    public let playlistId: Int64
    public let streamId: String
    public let streamUrl: String
    public let rawTitle: String
    public let languageTag: String
    public let qualityLabel: String
    public let containerExtension: String
    public let isCam: Bool
    public let isPrimary: Bool

    init(_ dto: AppleStreamOption) {
        self.sourceId = dto.sourceId
        self.playlistId = dto.playlistId
        self.streamId = dto.streamId
        self.streamUrl = dto.streamUrl
        self.rawTitle = dto.rawTitle
        self.languageTag = dto.languageTag
        self.qualityLabel = dto.qualityLabel
        self.containerExtension = dto.containerExtension
        self.isCam = dto.isCam
        self.isPrimary = dto.isPrimary
    }
}

public struct SwiftEpisode: Identifiable, Hashable, Sendable {
    public var id: String { episodeId }
    public let episodeId: String
    public let seasonNumber: Int
    public let episodeNumber: Int
    public let title: String
    public let overview: String
    public let durationLabel: String
    public let stillUrl: String
    public let streamUrl: String
    public let containerExtension: String

    public var stillURL: URL? { URL(string: stillUrl) }

    init(_ dto: AppleEpisode) {
        self.episodeId = dto.episodeId
        self.seasonNumber = Int(dto.seasonNumber)
        self.episodeNumber = Int(dto.episodeNumber)
        self.title = dto.title
        self.overview = dto.overview
        self.durationLabel = dto.durationLabel
        self.stillUrl = dto.stillUrl
        self.streamUrl = dto.streamUrl
        self.containerExtension = dto.containerExtension
    }
}

public struct SwiftSeason: Identifiable, Hashable, Sendable {
    public var id: Int { seasonNumber }
    public let seasonNumber: Int
    public let episodes: [SwiftEpisode]

    init(_ dto: AppleSeason) {
        self.seasonNumber = Int(dto.seasonNumber)
        self.episodes = dto.episodes.map(SwiftEpisode.init)
    }
}

public struct SwiftPerson: Identifiable, Hashable, Sendable {
    public var id: Int { personId }
    public let personId: Int
    public let name: String
    public let photoUrl: String
    public let role: String
    public let character: String

    public var photoURL: URL? { URL(string: photoUrl) }

    init(_ dto: ApplePerson) {
        self.personId = Int(dto.personId)
        self.name = dto.name
        self.photoUrl = dto.photoUrl
        self.role = dto.role
        self.character = dto.character
    }
}

public struct SwiftItemDetail: Identifiable, Hashable, Sendable {
    public var id: String { item.itemKey }
    public let item: SwiftMediaItem
    public let overview: String
    public let genres: [String]
    public let cast: [String]
    public let people: [SwiftPerson]
    public let trailerYoutubeId: String
    public let isSaved: Bool
    public let vote: Int
    public let resumePositionMs: Int64
    public let resumeDurationMs: Int64
    public let resumeSeasonNumber: Int
    public let resumeEpisodeNumber: Int
    public let resumeEpisodeTitle: String
    public let sources: [SwiftStreamOption]

    init(_ dto: AppleItemDetail) {
        self.item = SwiftMediaItem(dto.item)
        self.overview = dto.overview
        self.genres = dto.genres
        self.cast = dto.cast
        self.people = dto.people.map(SwiftPerson.init)
        self.trailerYoutubeId = dto.trailerYoutubeId
        self.isSaved = dto.isSaved
        self.vote = Int(dto.vote)
        self.resumePositionMs = dto.resumePositionMs
        self.resumeDurationMs = dto.resumeDurationMs
        self.resumeSeasonNumber = Int(dto.resumeSeasonNumber)
        self.resumeEpisodeNumber = Int(dto.resumeEpisodeNumber)
        self.resumeEpisodeTitle = dto.resumeEpisodeTitle
        self.sources = dto.sources.map(SwiftStreamOption.init)
    }
}

// MARK: - History, Search, Custom Groups, Downloads

public struct SwiftWatchHistoryItem: Identifiable, Hashable, Sendable {
    public var id: String { itemKey }
    public let itemKey: String
    public let mediaType: SlateMediaType
    public let title: String
    public let posterUrl: String
    public let backdropUrl: String
    public let positionMs: Int64
    public let durationMs: Int64
    public let progressFraction: Double
    public let completed: Bool
    public let seasonNumber: Int
    public let episodeNumber: Int
    public let episodeTitle: String
    public let lastWatchedAtMs: Int64

    public var posterURL: URL? { URL(string: posterUrl) }
    public var backdropURL: URL? { URL(string: backdropUrl) }

    init(_ dto: AppleWatchHistoryItem) {
        self.itemKey = dto.itemKey
        self.mediaType = SlateMediaType(raw: dto.mediaType)
        self.title = dto.title
        self.posterUrl = dto.posterUrl
        self.backdropUrl = dto.backdropUrl
        self.positionMs = dto.positionMs
        self.durationMs = dto.durationMs
        self.progressFraction = dto.progressFraction
        self.completed = dto.completed
        self.seasonNumber = Int(dto.seasonNumber)
        self.episodeNumber = Int(dto.episodeNumber)
        self.episodeTitle = dto.episodeTitle
        self.lastWatchedAtMs = dto.lastWatchedAtMs
    }
}

public struct SwiftSearchResults: Hashable, Sendable {
    public let query: String
    public let movies: [SwiftMediaItem]
    public let series: [SwiftMediaItem]
    public let liveChannels: [SwiftLiveChannel]

    public var isEmpty: Bool {
        movies.isEmpty && series.isEmpty && liveChannels.isEmpty
    }

    public init(
        query: String = "",
        movies: [SwiftMediaItem] = [],
        series: [SwiftMediaItem] = [],
        liveChannels: [SwiftLiveChannel] = []
    ) {
        self.query = query
        self.movies = movies
        self.series = series
        self.liveChannels = liveChannels
    }

    init(_ dto: AppleSearchResults) {
        self.query = dto.query
        self.movies = dto.movies.map(SwiftMediaItem.init)
        self.series = dto.series.map(SwiftMediaItem.init)
        self.liveChannels = dto.liveChannels.map(SwiftLiveChannel.init)
    }
}

public struct SwiftCustomGroup: Identifiable, Hashable, Sendable {
    public let id: Int64
    public let profileId: Int64
    public let name: String
    public let sortOrder: Int
    public let channelKeys: [String]

    init(_ dto: AppleCustomGroup) {
        self.id = dto.id
        self.profileId = dto.profileId
        self.name = dto.name
        self.sortOrder = Int(dto.sortOrder)
        self.channelKeys = dto.channelKeys
    }
}

public struct SwiftDownloadItem: Identifiable, Hashable, Sendable {
    public let id: Int64
    public let itemKey: String
    public let title: String
    public let mediaType: SlateMediaType
    public let streamUrl: String
    public let posterUrl: String
    public let seasonNumber: Int
    public let episodeNumber: Int
    public let playlistId: Int64
    public let state: String
    public let downloadedBytes: Int64
    public let totalBytes: Int64
    public let localPath: String
    public let error: String
    public let createdAtMs: Int64

    public var posterURL: URL? { URL(string: posterUrl) }
    public var progress: Double {
        guard totalBytes > 0 else { return 0 }
        return min(max(Double(downloadedBytes) / Double(totalBytes), 0), 1)
    }

    init(_ dto: AppleDownload) {
        self.id = dto.id
        self.itemKey = dto.itemKey
        self.title = dto.title
        self.mediaType = SlateMediaType(raw: dto.mediaType)
        self.streamUrl = dto.streamUrl
        self.posterUrl = dto.posterUrl
        self.seasonNumber = Int(dto.seasonNumber)
        self.episodeNumber = Int(dto.episodeNumber)
        self.playlistId = dto.playlistId
        self.state = dto.state
        self.downloadedBytes = dto.downloadedBytes
        self.totalBytes = dto.totalBytes
        self.localPath = dto.localPath
        self.error = dto.error
        self.createdAtMs = dto.createdAtMs
    }
}

// MARK: - Cloud & Entitlements

public struct SwiftCloudConfig: Hashable, Sendable {
    public let limitsEnforced: Bool
    public let premiumAvailable: Bool
    public let trialDays: Int
    public let accountUrl: String
    public let priceMonthly: String
    public let priceYearly: String
    public let priceLifetime: String

    init(_ dto: AppleCloudConfig) {
        self.limitsEnforced = dto.limitsEnforced
        self.premiumAvailable = dto.premiumAvailable
        self.trialDays = Int(dto.trialDays)
        self.accountUrl = dto.accountUrl
        self.priceMonthly = dto.priceMonthly
        self.priceYearly = dto.priceYearly
        self.priceLifetime = dto.priceLifetime
    }
}

public struct SwiftCloudDevice: Identifiable, Hashable, Sendable {
    public let id: String
    public let name: String
    public let model: String
    public let lastSeen: Int64
    public let isThisDevice: Bool

    init(_ dto: AppleLinkedDevice) {
        self.id = dto.id
        self.name = dto.name
        self.model = dto.model
        self.lastSeen = dto.lastSeen
        self.isThisDevice = dto.isThisDevice
    }
}

public struct SwiftEntitlement: Hashable, Sendable {
    public let accountId: String
    public let deviceId: String
    public let premium: Bool
    public let maxDevices: Int
    public let maxPlaylists: Int
    public let premiumUntil: Int64
    public let issuedAt: Int64
    public let expiresAt: Int64

    init(_ dto: AppleEntitlement) {
        self.accountId = dto.accountId
        self.deviceId = dto.deviceId
        self.premium = dto.premium
        self.maxDevices = Int(dto.maxDevices)
        self.maxPlaylists = Int(dto.maxPlaylists)
        self.premiumUntil = dto.premiumUntil
        self.issuedAt = dto.issuedAt
        self.expiresAt = dto.expiresAt
    }
}

public struct SwiftDeviceLinkSession: Sendable {
    public let code: String
    public let displayCode: String
    public let checkNumber: String
    public let pollToken: String
    public let qrContent: String
    public let typedUrl: String
    public let expiresAtMs: Int64
    public let intervalMs: Int64
    let keyPair: EcKeyPair

    init(_ dto: AppleDeviceLinkStart) {
        self.code = dto.code
        self.displayCode = dto.displayCode
        self.checkNumber = dto.checkNumber
        self.pollToken = dto.pollToken
        self.qrContent = dto.qrContent
        self.typedUrl = dto.typedUrl
        self.expiresAtMs = dto.expiresAtMs
        self.intervalMs = dto.intervalMs
        self.keyPair = dto.keyPair
    }
}

public struct SwiftDeviceLinkPollResult: Hashable, Sendable {
    public let status: String
    public let deviceId: String
    public let deviceToken: String
    public let entitlement: String
    public let emailHint: String
    public let householdSecretB64: String
    public let error: String

    init(_ dto: AppleDeviceLinkPoll) {
        self.status = dto.status
        self.deviceId = dto.deviceId
        self.deviceToken = dto.deviceToken
        self.entitlement = dto.entitlement
        self.emailHint = dto.emailHint
        self.householdSecretB64 = dto.householdSecretB64
        self.error = dto.error
    }
}

// MARK: - Subtitles & Skip Segments

public struct SwiftSubtitleResult: Identifiable, Hashable, Sendable {
    public var id: Int { fileId }
    public let fileId: Int
    public let fileName: String
    public let language: String
    public let releaseName: String
    public let downloadCount: Int
    public let hearingImpaired: Bool
    public let rating: Double
    public let downloadPath: String

    init(_ dto: AppleSubtitleResult) {
        self.fileId = Int(dto.fileId)
        self.fileName = dto.fileName
        self.language = dto.language
        self.releaseName = dto.releaseName
        self.downloadCount = Int(dto.downloadCount)
        self.hearingImpaired = dto.hearingImpaired
        self.rating = dto.rating
        self.downloadPath = dto.downloadPath
    }
}

public struct SwiftSkipSegment: Identifiable, Hashable, Sendable {
    public var id: String { "\(label)-\(startMs)-\(endMs)" }
    public let label: String
    public let startMs: Int64
    public let endMs: Int64

    init(_ dto: AppleSkipSegment) {
        self.label = dto.label
        self.startMs = dto.startMs
        self.endMs = dto.endMs
    }
}

// MARK: - Playback Request

public struct SwiftPlaybackRequest: Identifiable, Hashable, Sendable {
    public var id: String {
        if let channelKey, !channelKey.isEmpty {
            return "live-\(channelKey)"
        }
        return "\(itemKey)-S\(seasonNum)E\(episodeNum)-\(streamUrl)"
    }

    public let itemKey: String
    public let title: String
    public let subtitle: String
    public let mediaType: SlateMediaType
    public let streamUrl: String
    public let posterUrl: String
    public let backdropUrl: String
    public let startPositionMs: Int64
    public let durationMs: Int64
    public let seasonNum: Int
    public let episodeNum: Int
    public let episodeTitle: String
    public let channelKey: String?
    public let playlistId: Int64
    public let tmdbId: Int
    public let imdbId: String
    public let isOffline: Bool
    public let localFilePath: String?
    /// Set for a recording played from Google Drive.
    public let driveFileId: String?

    public init(
        itemKey: String,
        title: String,
        subtitle: String = "",
        mediaType: SlateMediaType,
        streamUrl: String,
        posterUrl: String = "",
        backdropUrl: String = "",
        startPositionMs: Int64 = 0,
        durationMs: Int64 = 0,
        seasonNum: Int = 0,
        episodeNum: Int = 0,
        episodeTitle: String = "",
        channelKey: String? = nil,
        playlistId: Int64 = 0,
        tmdbId: Int = 0,
        imdbId: String = "",
        isOffline: Bool = false,
        localFilePath: String? = nil,
        driveFileId: String? = nil
    ) {
        self.itemKey = itemKey
        self.title = title
        self.subtitle = subtitle
        self.mediaType = mediaType
        self.streamUrl = streamUrl
        self.posterUrl = posterUrl
        self.backdropUrl = backdropUrl
        self.startPositionMs = startPositionMs
        self.durationMs = durationMs
        self.seasonNum = seasonNum
        self.episodeNum = episodeNum
        self.episodeTitle = episodeTitle
        self.channelKey = channelKey
        self.playlistId = playlistId
        self.tmdbId = tmdbId
        self.imdbId = imdbId
        self.isOffline = isOffline
        self.localFilePath = localFilePath
        self.driveFileId = driveFileId
    }
}
