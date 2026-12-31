import AppIntents
import Foundation

// MARK: - Intent Notification Bridge

public extension Notification.Name {
    static let slateIntentSearchRequested = Notification.Name("fyi.getslate.intent.search")
    static let slateIntentOpenLiveTvRequested = Notification.Name("fyi.getslate.intent.openLiveTv")
}

/// Coordinates handoff from App Intents into the active `SlateStore` scene.
@MainActor
public final class SlateIntentCoordinator {
    public static let shared = SlateIntentCoordinator()

    public private(set) var pendingSearchQuery: String?
    public private(set) var pendingOpenLiveTv: Bool = false
    public private(set) var pendingChannelName: String?

    private init() {}

    public func requestSearch(query: String) {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        pendingSearchQuery = trimmed
        NotificationCenter.default.post(
            name: .slateIntentSearchRequested,
            object: nil,
            userInfo: ["query": trimmed]
        )
    }

    public func requestOpenLiveTv(channelName: String? = nil) {
        let cleaned = channelName?.trimmingCharacters(in: .whitespacesAndNewlines)
        pendingOpenLiveTv = true
        pendingChannelName = (cleaned?.isEmpty == true) ? nil : cleaned
        var userInfo: [AnyHashable: Any] = [:]
        if let pendingChannelName {
            userInfo["channelName"] = pendingChannelName
        }
        NotificationCenter.default.post(
            name: .slateIntentOpenLiveTvRequested,
            object: nil,
            userInfo: userInfo
        )
    }

    public func consumePending(into store: SlateStore) {
        if let query = pendingSearchQuery {
            pendingSearchQuery = nil
            store.recordRecentSearch(query)
            store.openSearch()
        } else if pendingOpenLiveTv {
            pendingOpenLiveTv = false
            pendingChannelName = nil
            store.selectTab(.liveTv)
        }
    }
}

// MARK: - App Intents

/// Opens SLATE directly to Search with a spoken or Spotlight query.
public struct SearchSlateIntent: AppIntent {
    public static let title: LocalizedStringResource = "Search SLATE"
    public static let description = IntentDescription(
        "Search your SLATE movies, series, and live TV channels."
    )
    public static let openAppWhenRun: Bool = true

    @Parameter(title: "Query", requestValueDialog: "What would you like to search for?")
    public var query: String

    public init() {}

    public init(query: String) {
        self.query = query
    }

    public func perform() async throws -> some IntentResult {
        await MainActor.run {
            SlateIntentCoordinator.shared.requestSearch(query: query)
        }
        return .result()
    }
}

/// Opens SLATE directly to Live TV.
public struct OpenLiveTvIntent: AppIntent {
    public static let title: LocalizedStringResource = "Open Live TV"
    public static let description = IntentDescription(
        "Open the Live TV guide in SLATE."
    )
    public static let openAppWhenRun: Bool = true

    @Parameter(title: "Channel")
    public var channelName: String?

    public init() {}

    public init(channelName: String? = nil) {
        self.channelName = channelName
    }

    public func perform() async throws -> some IntentResult {
        await MainActor.run {
            SlateIntentCoordinator.shared.requestOpenLiveTv(channelName: channelName)
        }
        return .result()
    }
}

// MARK: - App Shortcuts

public struct SlateShortcuts: AppShortcutsProvider {
    public static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: OpenLiveTvIntent(),
            phrases: [
                "Open Live TV in \(.applicationName)",
                "Watch Live TV in \(.applicationName)",
            ],
            shortTitle: "Open Live TV",
            systemImageName: "tv"
        )
        AppShortcut(
            intent: SearchSlateIntent(),
            phrases: [
                "Search \(.applicationName)",
                "Search in \(.applicationName)",
            ],
            shortTitle: "Search SLATE",
            systemImageName: "magnifyingglass"
        )
    }
}
