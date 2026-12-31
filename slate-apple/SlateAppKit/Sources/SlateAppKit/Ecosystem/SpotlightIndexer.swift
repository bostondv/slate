import Foundation
#if canImport(CoreSpotlight)
import CoreSpotlight
import UniformTypeIdentifiers
#endif

/// Indexes local SLATE catalog items (Movies, Series, Live channels) into CoreSpotlight
/// and parses `CSSearchableItemActivityIdentifier` back to an in-app navigation target.
public final class SpotlightIndexer: Sendable {
    public static let shared = SpotlightIndexer()

    public enum Domain {
        public static let movies = "fyi.getslate.spotlight.movies"
        public static let series = "fyi.getslate.spotlight.series"
        public static let live = "fyi.getslate.spotlight.live"

        public static let all: [String] = [movies, series, live]
    }

    public enum IdentifierPrefix {
        public static let item = "slate://item/"
        public static let live = "slate://live/"
    }

    public enum Target: Equatable, Sendable {
        case item(itemKey: String)
        case liveChannel(channelKey: String)
    }

    private let maxIndexedPerBatch: Int

    public init(maxIndexedPerBatch: Int = 250) {
        self.maxIndexedPerBatch = maxIndexedPerBatch
    }

    // MARK: - Identifier Parsing

    /// Builds a unique Spotlight activity identifier for a movie or series.
    public static func identifier(forItemKey itemKey: String) -> String {
        "\(IdentifierPrefix.item)\(itemKey)"
    }

    /// Builds a unique Spotlight activity identifier for a live channel.
    public static func identifier(forChannelKey channelKey: String) -> String {
        "\(IdentifierPrefix.live)\(channelKey)"
    }

    /// Parses a `CSSearchableItemActivityIdentifier` string back into a SLATE route target.
    public static func parseTarget(fromActivityIdentifier identifier: String) -> Target? {
        if identifier.hasPrefix(IdentifierPrefix.item) {
            let key = String(identifier.dropFirst(IdentifierPrefix.item.count))
            return key.isEmpty ? nil : .item(itemKey: key)
        }
        if identifier.hasPrefix(IdentifierPrefix.live) {
            let key = String(identifier.dropFirst(IdentifierPrefix.live.count))
            return key.isEmpty ? nil : .liveChannel(channelKey: key)
        }
        return nil
    }

    #if canImport(CoreSpotlight)
    /// Extracts a `Target` directly from an incoming `NSUserActivity` (e.g., `onContinueUserActivity`).
    public static func parseTarget(from userActivity: NSUserActivity) -> Target? {
        guard userActivity.activityType == CSSearchableItemActionType,
              let identifier = userActivity.userInfo?[CSSearchableItemActivityIdentifier] as? String else {
            return nil
        }
        return parseTarget(fromActivityIdentifier: identifier)
    }
    #endif

    // MARK: - Indexing

    /// Indexes VOD movies/series and Live TV channels into CoreSpotlight.
    public func indexCatalog(
        items: [SwiftMediaItem],
        liveChannels: [SwiftLiveChannel]
    ) async {
        #if canImport(CoreSpotlight)
        guard CSSearchableIndex.isIndexingAvailable() else { return }

        var searchableItems: [CSSearchableItem] = []

        for item in items.prefix(maxIndexedPerBatch) {
            let isMovie = item.mediaType == .movie
            let attributeSet = CSSearchableItemAttributeSet(contentType: isMovie ? .movie : .audiovisualContent)
            attributeSet.title = item.title
            attributeSet.contentDescription = description(for: item)
            attributeSet.keywords = keywords(for: item)
            if let posterURL = item.posterURL {
                attributeSet.thumbnailURL = posterURL
            }

            let domain = isMovie ? Domain.movies : Domain.series
            let searchable = CSSearchableItem(
                uniqueIdentifier: Self.identifier(forItemKey: item.itemKey),
                domainIdentifier: domain,
                attributeSet: attributeSet
            )
            searchableItems.append(searchable)
        }

        for channel in liveChannels.prefix(maxIndexedPerBatch) {
            let attributeSet = CSSearchableItemAttributeSet(contentType: .audiovisualContent)
            attributeSet.title = channel.name
            if !channel.nowTitle.isEmpty {
                attributeSet.contentDescription = "Live now: \(channel.nowTitle)"
            } else if !channel.categoryName.isEmpty {
                attributeSet.contentDescription = "Live TV · \(channel.categoryName)"
            } else {
                attributeSet.contentDescription = "Live TV channel"
            }
            attributeSet.keywords = keywords(for: channel)
            if let logoURL = channel.logoURL {
                attributeSet.thumbnailURL = logoURL
            }

            let searchable = CSSearchableItem(
                uniqueIdentifier: Self.identifier(forChannelKey: channel.channelKey),
                domainIdentifier: Domain.live,
                attributeSet: attributeSet
            )
            searchableItems.append(searchable)
        }

        guard !searchableItems.isEmpty else { return }
        await index(searchableItems)
        #endif
    }

    /// Indexes the contents currently loaded in `SlateStore` (home shelves, saved items, and live channels).
    @MainActor
    public func indexStore(_ store: SlateStore) async {
        var uniqueItems: [String: SwiftMediaItem] = [:]
        for shelf in store.homeFeed.shelves {
            for item in shelf.vodItems {
                uniqueItems[item.itemKey] = item
            }
        }
        for item in store.savedItems {
            uniqueItems[item.itemKey] = item
        }
        await indexCatalog(
            items: Array(uniqueItems.values),
            liveChannels: store.liveChannels
        )
    }

    /// Deletes indexed items for specific domains (e.g., when a playlist is removed or profiles switch).
    public func removeDomains(_ domains: [String] = Domain.all) async {
        #if canImport(CoreSpotlight)
        guard CSSearchableIndex.isIndexingAvailable(), !domains.isEmpty else { return }
        try? await CSSearchableIndex.default().deleteSearchableItems(withDomainIdentifiers: domains)
        #endif
    }

    /// Clears all SLATE entries from CoreSpotlight.
    public func removeAll() async {
        await removeDomains(Domain.all)
    }

    // MARK: - Helpers

    #if canImport(CoreSpotlight)
    private func index(_ items: [CSSearchableItem]) async {
        try? await CSSearchableIndex.default().indexSearchableItems(items)
    }
    #endif

    private func description(for item: SwiftMediaItem) -> String {
        var parts: [String] = [item.mediaType == .movie ? "Movie" : "Series"]
        if item.year > 0 {
            parts.append(String(item.year))
        }
        if !item.categoryName.isEmpty {
            parts.append(item.categoryName)
        }
        if !item.qualityLabel.isEmpty {
            parts.append(item.qualityLabel)
        }
        return parts.joined(separator: " · ")
    }

    private func keywords(for item: SwiftMediaItem) -> [String] {
        var terms: [String] = ["SLATE", item.title]
        terms.append(item.mediaType == .movie ? "movie" : "series")
        terms.append(item.mediaType == .movie ? "film" : "tv show")
        if !item.categoryName.isEmpty {
            terms.append(item.categoryName)
        }
        if item.year > 0 {
            terms.append(String(item.year))
        }
        if !item.qualityLabel.isEmpty {
            terms.append(item.qualityLabel)
        }
        return terms
    }

    private func keywords(for channel: SwiftLiveChannel) -> [String] {
        var terms: [String] = ["SLATE", "live", "live tv", "channel", channel.name]
        if !channel.categoryName.isEmpty {
            terms.append(channel.categoryName)
        }
        if !channel.nowTitle.isEmpty {
            terms.append(channel.nowTitle)
        }
        return terms
    }
}
