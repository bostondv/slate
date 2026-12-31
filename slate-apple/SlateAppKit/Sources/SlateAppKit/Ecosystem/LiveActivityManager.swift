import Foundation
import Observation
#if canImport(ActivityKit)
import ActivityKit
#endif

// MARK: - Activity Attributes

#if canImport(ActivityKit)
/// Shared ActivityKit attributes for SLATE Live Activities (Dynamic Island + Lock Screen).
/// Supports Live TV now-playing and active offline downloads (no DVR/recording).
public struct SlateLiveActivityAttributes: ActivityAttributes {
    public enum Kind: String, Codable, Hashable, Sendable {
        case liveTv
        case download
    }

    public struct ContentState: Codable, Hashable, Sendable {
        public var title: String
        public var subtitle: String
        public var progress: Double
        public var isLive: Bool
        public var isPaused: Bool
        public var statusLabel: String

        public init(
            title: String,
            subtitle: String = "",
            progress: Double = 0,
            isLive: Bool = false,
            isPaused: Bool = false,
            statusLabel: String = ""
        ) {
            self.title = title
            self.subtitle = subtitle
            self.progress = min(max(progress, 0), 1)
            self.isLive = isLive
            self.isPaused = isPaused
            self.statusLabel = statusLabel
        }
    }

    public var kind: Kind
    public var identifier: String

    public init(kind: Kind, identifier: String) {
        self.kind = kind
        self.identifier = identifier
    }
}
#endif

// MARK: - Live Activity Manager

/// Manages starting, updating, and ending SLATE Live Activities.
/// Gracefully becomes a no-op when Live Activities are disabled or unsupported (e.g., Simulator without widget extension).
@MainActor
@Observable
public final class LiveActivityManager {
    public static let shared = LiveActivityManager()

    public private(set) var activeLiveTvActivityId: String?
    public private(set) var activeDownloadActivityIds: [Int64: String] = [:]
    public private(set) var lastError: String?

    public var areActivitiesEnabled: Bool {
        #if canImport(ActivityKit)
        ActivityAuthorizationInfo().areActivitiesEnabled
        #else
        false
        #endif
    }

    public init() {}

    // MARK: - Live TV Now Playing

    public func startOrUpdateLiveTv(
        channelKey: String,
        channelName: String,
        programTitle: String,
        progress: Double,
        isPaused: Bool = false
    ) async {
        #if canImport(ActivityKit)
        guard areActivitiesEnabled else { return }

        let state = SlateLiveActivityAttributes.ContentState(
            title: programTitle.isEmpty ? channelName : programTitle,
            subtitle: channelName,
            progress: progress,
            isLive: true,
            isPaused: isPaused,
            statusLabel: isPaused ? "PAUSED" : "LIVE"
        )

        if let existingId = activeLiveTvActivityId,
           let activity = Activity<SlateLiveActivityAttributes>.activities.first(where: { $0.id == existingId }) {
            let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(300))
            await activity.update(content)
            return
        }

        let attributes = SlateLiveActivityAttributes(kind: .liveTv, identifier: channelKey)
        let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(300))

        do {
            let activity = try Activity<SlateLiveActivityAttributes>.request(
                attributes: attributes,
                content: content,
                pushType: nil
            )
            activeLiveTvActivityId = activity.id
            lastError = nil
        } catch {
            lastError = error.localizedDescription
        }
        #endif
    }

    public func endLiveTv() async {
        #if canImport(ActivityKit)
        guard let existingId = activeLiveTvActivityId else { return }
        activeLiveTvActivityId = nil
        if let activity = Activity<SlateLiveActivityAttributes>.activities.first(where: { $0.id == existingId }) {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
        #endif
    }

    // MARK: - Offline Downloads

    public func startOrUpdateDownload(
        downloadId: Int64,
        title: String,
        progress: Double,
        statusLabel: String = "Downloading"
    ) async {
        #if canImport(ActivityKit)
        guard areActivitiesEnabled else { return }

        let clamped = min(max(progress, 0), 1)
        let percent = Int((clamped * 100).rounded())
        let state = SlateLiveActivityAttributes.ContentState(
            title: title,
            subtitle: "\(percent)%",
            progress: clamped,
            isLive: false,
            isPaused: false,
            statusLabel: statusLabel
        )

        if let existingId = activeDownloadActivityIds[downloadId],
           let activity = Activity<SlateLiveActivityAttributes>.activities.first(where: { $0.id == existingId }) {
            let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(120))
            await activity.update(content)
            return
        }

        let attributes = SlateLiveActivityAttributes(kind: .download, identifier: "download-\(downloadId)")
        let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(120))

        do {
            let activity = try Activity<SlateLiveActivityAttributes>.request(
                attributes: attributes,
                content: content,
                pushType: nil
            )
            activeDownloadActivityIds[downloadId] = activity.id
            lastError = nil
        } catch {
            lastError = error.localizedDescription
        }
        #endif
    }

    public func endDownload(downloadId: Int64, completedTitle: String? = nil) async {
        #if canImport(ActivityKit)
        guard let existingId = activeDownloadActivityIds.removeValue(forKey: downloadId) else { return }
        if let activity = Activity<SlateLiveActivityAttributes>.activities.first(where: { $0.id == existingId }) {
            if let completedTitle {
                let finalState = SlateLiveActivityAttributes.ContentState(
                    title: completedTitle,
                    subtitle: "Ready offline",
                    progress: 1.0,
                    isLive: false,
                    isPaused: false,
                    statusLabel: "DONE"
                )
                let finalContent = ActivityContent(state: finalState, staleDate: nil)
                await activity.end(finalContent, dismissalPolicy: .after(.now.addingTimeInterval(4)))
            } else {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
        }
        #endif
    }

    // MARK: - Cleanup

    public func endAll() async {
        #if canImport(ActivityKit)
        activeLiveTvActivityId = nil
        activeDownloadActivityIds.removeAll()
        for activity in Activity<SlateLiveActivityAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
        #endif
    }
}
