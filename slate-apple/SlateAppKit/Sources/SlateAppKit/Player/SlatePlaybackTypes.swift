import Foundation
import CoreGraphics

// MARK: - Engine & Aspect Enums

public enum SlatePlaybackEngineKind: String, CaseIterable, Identifiable, Sendable {
    case avPlayer = "avplayer"
    case vlcKit = "vlc"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .avPlayer: return "AVPlayer"
        case .vlcKit: return "VLCKit"
        }
    }

    public var detail: String {
        switch self {
        case .avPlayer: return "Native Apple playback · PiP, AirPlay, Atmos"
        case .vlcKit: return "LGPL fallback · MKV, AVI, MPEG-TS, exotic audio"
        }
    }
}

public enum SlateAspectMode: String, CaseIterable, Identifiable, Sendable {
    case fit = "fit"
    case fill = "fill"
    case zoom = "zoom"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .fit: return "Fit"
        case .fill: return "Fill"
        case .zoom: return "Zoom"
        }
    }
}

public enum SlateSleepOption: Int, CaseIterable, Identifiable, Sendable {
    case off = 0
    case min15 = 15
    case min30 = 30
    case min60 = 60
    case endOfProgram = -1

    public var id: Int { rawValue }

    public var displayName: String {
        switch self {
        case .off: return "Off"
        case .min15: return "15 minutes"
        case .min30: return "30 minutes"
        case .min60: return "60 minutes"
        case .endOfProgram: return "End of current"
        }
    }
}

public enum SlatePlayerPanel: String, Identifiable, Sendable {
    case channels
    case episodes
    case subtitles
    case audio
    case settings

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .channels: return "Channels"
        case .episodes: return "Episodes"
        case .subtitles: return "Subtitles"
        case .audio: return "Audio"
        case .settings: return "Settings"
        }
    }
}

// MARK: - Media Tracks

public struct SlateMediaTrack: Identifiable, Hashable, Sendable {
    public let id: String
    public let displayName: String
    public let language: String
    public let detail: String
    public let optionIndex: Int
    public let vlcTrackIndex: Int32

    public init(
        id: String,
        displayName: String,
        language: String = "",
        detail: String = "",
        optionIndex: Int = -1,
        vlcTrackIndex: Int32 = -1
    ) {
        self.id = id
        self.displayName = displayName
        self.language = language
        self.detail = detail
        self.optionIndex = optionIndex
        self.vlcTrackIndex = vlcTrackIndex
    }
}

// MARK: - Playback Engine Abstraction

@MainActor
public protocol SlatePlaybackEngine: AnyObject {
    var engineKind: SlatePlaybackEngineKind { get }
    var isPlaying: Bool { get }
    var isBuffering: Bool { get }
    var isPaused: Bool { get }
    var hasEnded: Bool { get }
    var positionMs: Int64 { get }
    var durationMs: Int64 { get }
    var bufferedMs: Int64 { get }
    var videoSize: CGSize { get }
    var errorMessage: String? { get }
    var audioTracks: [SlateMediaTrack] { get }
    var subtitleTracks: [SlateMediaTrack] { get }
    var selectedAudioTrackId: String? { get }
    var selectedSubtitleTrackId: String? { get }
    var playbackRate: Float { get set }
    var aspectMode: SlateAspectMode { get set }

    var onEnded: (() -> Void)? { get set }
    var onError: ((String) -> Void)? { get set }

    func load(url: URL, startPositionMs: Int64, autoPlay: Bool)
    func play()
    func pause()
    func seek(toMs ms: Int64)
    func selectAudioTrack(id: String)
    func selectSubtitleTrack(id: String?)
    func stopAndTeardown()
}

// MARK: - Formatting Helpers

public enum SlateTimeFormatter {
    public static func timecode(ms: Int64) -> String {
        let clamped = max(0, ms) / 1000
        let hours = clamped / 3600
        let minutes = (clamped % 3600) / 60
        let seconds = clamped % 60
        if hours > 0 {
            return String(format: "%d:%02d:%02d", hours, minutes, seconds)
        }
        return String(format: "%d:%02d", minutes, seconds)
    }

    public static func seekFlash(seconds: Int) -> String {
        if seconds >= 0 {
            return "+\(seconds)s"
        }
        return "−\(abs(seconds))s"
    }

    public static func clock(epochMs: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(epochMs) / 1000.0)
        return clockFormatter.string(from: date)
    }

    public static func formatBytes(_ bytes: Int64) -> String {
        guard bytes > 0 else { return "0 MB" }
        return byteFormatter.string(fromByteCount: bytes)
    }

    public static func shortDuration(_ label: String) -> String {
        let trimmed = label.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        if let mins = Int(trimmed) {
            return "\(mins) min"
        }
        return trimmed
    }

    private static let clockFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "h:mm a"
        return f
    }()

    private static let byteFormatter: ByteCountFormatter = {
        let f = ByteCountFormatter()
        f.allowedUnits = [.useGB, .useMB, .useKB]
        f.countStyle = .file
        return f
    }()
}
