import ActivityKit
import Foundation

/// Shared ActivityKit attributes for SLATE Live Activities (Live TV events & active Downloads).
/// Compiled into both the `Slate` app target and the `SlateWidgets` extension target.
public struct SlateLiveActivityAttributes: ActivityAttributes {
    public enum Kind: String, Codable, Hashable, Sendable {
        case liveTV
        case download
    }

    public struct ContentState: Codable, Hashable, Sendable {
        public var title: String
        public var subtitle: String
        /// Normalized progress in `0.0 ... 1.0`.
        public var progress: Double
        /// Optional status label (e.g. "LIVE", "Downloading", "Paused", "Failed").
        public var statusLabel: String
        public var isError: Bool
        public var startDate: Date?
        public var endDate: Date?

        public init(
            title: String,
            subtitle: String,
            progress: Double,
            statusLabel: String,
            isError: Bool = false,
            startDate: Date? = nil,
            endDate: Date? = nil
        ) {
            self.title = title
            self.subtitle = subtitle
            self.progress = min(max(progress, 0), 1)
            self.statusLabel = statusLabel
            self.isError = isError
            self.startDate = startDate
            self.endDate = endDate
        }
    }

    public var kind: Kind
    public var channelNumber: Int?
    public var identifier: String

    public init(kind: Kind, identifier: String, channelNumber: Int? = nil) {
        self.kind = kind
        self.identifier = identifier
        self.channelNumber = channelNumber
    }
}
