import Foundation
import SwiftUI

// MARK: - Catalog Tabs & Sorting

public enum CatalogSubTab: Int, CaseIterable, Identifiable, Sendable {
    case discover = 0
    case genres = 1
    case streaming = 2
    case all = 3

    public var id: Int { rawValue }

    public var title: String {
        switch self {
        case .discover: return "Discover"
        case .genres: return "Genres"
        case .streaming: return "Streaming"
        case .all: return "All"
        }
    }

    public static var titles: [String] {
        allCases.map(\.title)
    }
}

public enum CatalogSort: String, CaseIterable, Identifiable, Sendable {
    case newest
    case topRated
    case alphabetical
    case recommended

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .newest: return "Newest first"
        case .topRated: return "Top rated"
        case .alphabetical: return "A to Z"
        case .recommended: return "Recommended"
        }
    }

    /// Sort key accepted by `SlateAppleCore.getVodItems`.
    public var coreSortKey: String {
        switch self {
        case .newest: return "newest"
        case .topRated: return "rating"
        case .alphabetical: return "title"
        case .recommended: return "quality"
        }
    }

    public func sort(_ items: [SwiftMediaItem]) -> [SwiftMediaItem] {
        switch self {
        case .newest:
            return items.sorted {
                if $0.releaseDate != $1.releaseDate {
                    return $0.releaseDate > $1.releaseDate
                }
                return $0.year > $1.year
            }
        case .topRated:
            return items.sorted { $0.rating > $1.rating }
        case .alphabetical:
            return items.sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending }
        case .recommended:
            return items
        }
    }
}

// MARK: - Genre & Streaming Filter Picks

struct BrowseFilterPick: Identifiable, Hashable, Sendable {
    let id: String
    let label: String
    let keywords: [String]
    let accentHex: UInt32?

    init(id: String, label: String, keywords: [String] = [], accentHex: UInt32? = nil) {
        self.id = id
        self.label = label
        self.keywords = keywords
        self.accentHex = accentHex
    }

    func matchesCategoryName(_ name: String) -> Bool {
        if id.isEmpty { return true }
        let normalized = name.lowercased()
        return keywords.contains { normalized.contains($0) }
    }
}

enum BrowseFilterCatalog {
    static let movieGenres: [BrowseFilterPick] = [
        BrowseFilterPick(id: "", label: "All"),
        BrowseFilterPick(id: "action", label: "Action", keywords: ["action"]),
        BrowseFilterPick(id: "adventure", label: "Adventure", keywords: ["adventure"]),
        BrowseFilterPick(id: "animation", label: "Animation", keywords: ["animat", "anime", "cartoon"]),
        BrowseFilterPick(id: "comedy", label: "Comedy", keywords: ["comedy", "comed"]),
        BrowseFilterPick(id: "crime", label: "Crime", keywords: ["crime", "mafia", "gangster"]),
        BrowseFilterPick(id: "documentary", label: "Documentary", keywords: ["docu"]),
        BrowseFilterPick(id: "drama", label: "Drama", keywords: ["drama"]),
        BrowseFilterPick(id: "family", label: "Family", keywords: ["family", "kids", "children"]),
        BrowseFilterPick(id: "fantasy", label: "Fantasy", keywords: ["fantasy"]),
        BrowseFilterPick(id: "horror", label: "Horror", keywords: ["horror", "scary"]),
        BrowseFilterPick(id: "mystery", label: "Mystery", keywords: ["mystery"]),
        BrowseFilterPick(id: "romance", label: "Romance", keywords: ["roman"]),
        BrowseFilterPick(id: "scifi", label: "Sci-Fi", keywords: ["sci-fi", "scifi", "science fiction"]),
        BrowseFilterPick(id: "thriller", label: "Thriller", keywords: ["thriller", "suspense"]),
        BrowseFilterPick(id: "western", label: "Western", keywords: ["western"]),
    ]

    static let seriesGenres: [BrowseFilterPick] = [
        BrowseFilterPick(id: "", label: "All"),
        BrowseFilterPick(id: "action", label: "Action & Adventure", keywords: ["action", "adventure"]),
        BrowseFilterPick(id: "animation", label: "Animation", keywords: ["animat", "anime"]),
        BrowseFilterPick(id: "comedy", label: "Comedy", keywords: ["comedy", "sitcom"]),
        BrowseFilterPick(id: "crime", label: "Crime", keywords: ["crime"]),
        BrowseFilterPick(id: "documentary", label: "Documentary", keywords: ["docu"]),
        BrowseFilterPick(id: "drama", label: "Drama", keywords: ["drama"]),
        BrowseFilterPick(id: "family", label: "Family", keywords: ["family", "kids"]),
        BrowseFilterPick(id: "mystery", label: "Mystery", keywords: ["mystery"]),
        BrowseFilterPick(id: "reality", label: "Reality", keywords: ["reality"]),
        BrowseFilterPick(id: "scifi", label: "Sci-Fi & Fantasy", keywords: ["sci-fi", "scifi", "fantasy"]),
    ]

    static let streamingProviders: [BrowseFilterPick] = [
        BrowseFilterPick(id: "netflix", label: "Netflix", keywords: ["netflix", "nf "]),
        BrowseFilterPick(id: "apple", label: "Apple TV+", keywords: ["apple", "atp", "tv+"]),
        BrowseFilterPick(id: "max", label: "Max", keywords: ["hbo", "max"]),
        BrowseFilterPick(id: "disney", label: "Disney+", keywords: ["disney", "d+"]),
        BrowseFilterPick(id: "prime", label: "Prime Video", keywords: ["prime", "amazon", "amz"]),
        BrowseFilterPick(id: "hulu", label: "Hulu", keywords: ["hulu"]),
        BrowseFilterPick(id: "paramount", label: "Paramount+", keywords: ["paramount", "peacock", "showtime"]),
    ]

    static func providerAccent(for id: String) -> Color {
        switch id {
        case "netflix": return SlateColors.providerNetflix
        case "apple": return SlateColors.providerAppleTV
        case "max": return SlateColors.providerHboMax
        case "disney": return SlateColors.providerDisneyPlus
        case "prime": return SlateColors.providerPrimeVideo
        case "hulu": return SlateColors.providerHulu
        case "paramount": return SlateColors.providerParamountPeacock
        default: return SlateColors.inkPrimary
        }
    }
}

// MARK: - Local Display Models (avoid modifying Core DTO initializers)

struct BrowseHeroModel: Identifiable, Hashable, Sendable {
    var id: String { itemKey }
    let itemKey: String
    let mediaType: SlateMediaType
    let title: String
    let typeLabel: String
    let rating: Double
    let year: Int
    let lengthLabel: String
    let qualityBadge: String
    let synopsis: String
    let playLabel: String
    let backdropUrl: String
    let isLive: Bool

    var backdropURL: URL? { URL(string: backdropUrl) }

    init(hero: SwiftHero) {
        self.itemKey = hero.itemKey
        self.mediaType = hero.mediaType
        self.title = hero.title
        self.typeLabel = hero.typeLabel
        self.rating = hero.rating
        self.year = hero.year
        self.lengthLabel = hero.lengthLabel
        self.qualityBadge = hero.qualityBadge
        self.synopsis = hero.synopsis
        self.playLabel = hero.playLabel
        self.backdropUrl = hero.backdropUrl
        self.isLive = hero.isLive
    }

    init(item: SwiftMediaItem) {
        self.itemKey = item.itemKey
        self.mediaType = item.mediaType
        self.title = item.title
        self.typeLabel = item.mediaType.displayLabel
        self.rating = item.rating
        self.year = item.year
        self.lengthLabel = item.runtimeMinutes > 0 ? BrowseFormatHelpers.formatRuntimeMinutes(item.runtimeMinutes) : ""
        self.qualityBadge = item.qualityLabel
        self.synopsis = ""
        self.playLabel = "Play"
        self.backdropUrl = item.backdropUrl.isEmpty ? item.posterUrl : item.backdropUrl
        self.isLive = false
    }
}

struct BrowseShelfModel: Identifiable, Hashable, Sendable {
    let id: String
    let title: String
    let mediaType: SlateMediaType
    let accentHex: UInt64
    let sortCue: String
    let vodItems: [SwiftMediaItem]
    let liveItems: [SwiftLiveChannel]

    init(shelf: SwiftHomeShelf) {
        self.id = shelf.id
        self.title = shelf.title
        self.mediaType = shelf.mediaType
        self.accentHex = shelf.accentHex
        self.sortCue = shelf.sortCue
        self.vodItems = shelf.vodItems
        self.liveItems = shelf.liveItems
    }

    init(
        id: String,
        title: String,
        mediaType: SlateMediaType,
        accentHex: UInt64,
        sortCue: String,
        vodItems: [SwiftMediaItem] = [],
        liveItems: [SwiftLiveChannel] = []
    ) {
        self.id = id
        self.title = title
        self.mediaType = mediaType
        self.accentHex = accentHex
        self.sortCue = sortCue
        self.vodItems = vodItems
        self.liveItems = liveItems
    }
}

// MARK: - Scroll Offset Tracking

struct BrowseScrollOffsetKey: PreferenceKey {
    static var defaultValue: CGFloat = 0

    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = nextValue()
    }
}
