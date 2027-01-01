import CoreGraphics
import Foundation
import Observation
import SwiftUI
import UIKit

#if canImport(MobileVLCKit)
import MobileVLCKit
#endif

/// Dynamically linked LGPL `MobileVLCKit` fallback engine.
///
/// When `MobileVLCKit.xcframework` is present at compile time, drives `VLCMediaPlayer` natively
/// for MKV, AVI, MPEG-TS, and exotic audio codecs. When absent, cleanly reports `isAvailable == false`
/// and surfaces a clear engine-switch message without breaking compilation.
@MainActor
@Observable
public final class VLCKitFallbackEngine: NSObject, SlatePlaybackEngine {
    public let engineKind: SlatePlaybackEngineKind = .vlcKit

    public static var isAvailable: Bool {
        #if canImport(MobileVLCKit)
        return true
        #else
        return false
        #endif
    }

    /// Extensions that commonly require VLCKit instead of AVPlayer.
    private static let vlcPreferredExtensions: Set<String> = [
        "mkv", "avi", "ts", "m2ts", "mts", "wmv", "flv", "rmvb", "ogm", "divx", "webm",
    ]

    public static func prefersVLC(for urlString: String) -> Bool {
        guard isAvailable else { return false }
        let cleaned = urlString.split(separator: "?", maxSplits: 1).first.map(String.init) ?? urlString
        let ext = (cleaned as NSString).pathExtension.lowercased()
        return vlcPreferredExtensions.contains(ext)
    }

    public private(set) var isPlaying: Bool = false
    public private(set) var isBuffering: Bool = false
    public private(set) var isPaused: Bool = false
    public private(set) var hasEnded: Bool = false
    public private(set) var positionMs: Int64 = 0
    public private(set) var durationMs: Int64 = 0
    public private(set) var bufferedMs: Int64 = 0
    public private(set) var videoSize: CGSize = .zero
    public private(set) var errorMessage: String?

    public private(set) var audioTracks: [SlateMediaTrack] = []
    public private(set) var subtitleTracks: [SlateMediaTrack] = []
    public private(set) var selectedAudioTrackId: String?
    public private(set) var selectedSubtitleTrackId: String?

    /// Length from metadata, for a stream VLC can't measure (a recording served over HTTP). 0 when unknown.
    var knownDurationMs: Int64 = 0

    public var playbackRate: Float = 1.0 {
        didSet {
            #if canImport(MobileVLCKit)
            vlcPlayer?.rate = playbackRate
            #endif
        }
    }

    public var aspectMode: SlateAspectMode = .fit {
        didSet {
            #if canImport(MobileVLCKit)
            applyAspectMode()
            #endif
        }
    }

    public var onEnded: (() -> Void)?
    public var onError: ((String) -> Void)?

    #if canImport(MobileVLCKit)
    fileprivate var vlcPlayer: VLCMediaPlayer?
    private weak var attachedDrawable: UIView?
    private var pendingStartPositionMs: Int64 = 0
    private var didApplyInitialSeek = false
    #endif

    public override init() {
        super.init()
    }

    #if canImport(MobileVLCKit)
    fileprivate func attachDrawable(_ view: UIView) {
        attachedDrawable = view
        vlcPlayer?.drawable = view
        applyAspectMode()
    }

    fileprivate func detachDrawable(_ view: UIView) {
        if attachedDrawable === view {
            attachedDrawable = nil
            vlcPlayer?.drawable = nil
        }
    }

    private func applyAspectMode() {
        guard let vlcPlayer else { return }
        switch aspectMode {
        case .fit:
            vlcPlayer.videoCropGeometry = nil
            vlcPlayer.videoAspectRatio = nil
        case .fill, .zoom:
            let size = attachedDrawable?.bounds.size ?? .zero
            if size.width > 0 && size.height > 0 {
                let ratio = String(format: "%d:%d", Int(size.width), Int(size.height))
                ratio.withCString { cStr in
                    vlcPlayer.videoCropGeometry = UnsafeMutablePointer(mutating: cStr)
                }
            }
        }
    }

    private func refreshTracks() {
        guard let player = vlcPlayer else { return }

        if let names = player.audioTrackNames as? [String],
           let indexes = player.audioTrackIndexes as? [NSNumber] {
            var tracks: [SlateMediaTrack] = []
            for (offset, idxNum) in indexes.enumerated() {
                let idx = idxNum.int32Value
                if idx < 0 { continue }
                let label = offset < names.count ? names[offset] : "Track \(offset + 1)"
                tracks.append(
                    SlateMediaTrack(
                        id: "vlc-audio-\(idx)",
                        displayName: label,
                        vlcTrackIndex: idx
                    )
                )
            }
            audioTracks = tracks
            let currentIdx = player.currentAudioTrackIndex
            selectedAudioTrackId = currentIdx >= 0 ? "vlc-audio-\(currentIdx)" : tracks.first?.id
        }

        if let names = player.videoSubTitlesNames as? [String],
           let indexes = player.videoSubTitlesIndexes as? [NSNumber] {
            var tracks: [SlateMediaTrack] = []
            for (offset, idxNum) in indexes.enumerated() {
                let idx = idxNum.int32Value
                if idx < 0 { continue }
                let label = offset < names.count ? names[offset] : "Subtitle \(offset + 1)"
                tracks.append(
                    SlateMediaTrack(
                        id: "vlc-sub-\(idx)",
                        displayName: label,
                        vlcTrackIndex: idx
                    )
                )
            }
            subtitleTracks = tracks
            let currentIdx = player.currentVideoSubTitleIndex
            selectedSubtitleTrackId = currentIdx >= 0 ? "vlc-sub-\(currentIdx)" : nil
        }
    }
    #endif

    public func load(url: URL, startPositionMs: Int64, autoPlay: Bool) {
        stopAndTeardown()

        #if canImport(MobileVLCKit)
        let player = VLCMediaPlayer(options: [
            "--network-caching=1500",
            "--no-drop-late-frames",
            "--no-skip-frames",
        ])
        player.delegate = self
        if let drawable = attachedDrawable {
            player.drawable = drawable
        }
        let media = VLCMedia(url: url)
        player.media = media
        player.rate = playbackRate

        vlcPlayer = player
        pendingStartPositionMs = max(0, startPositionMs)
        didApplyInitialSeek = false
        hasEnded = false
        errorMessage = nil
        isBuffering = true
        isPaused = !autoPlay
        positionMs = max(0, startPositionMs)

        if autoPlay {
            player.play()
        }
        applyAspectMode()
        #else
        isBuffering = false
        isPlaying = false
        isPaused = false
        let message = "VLCKit is not linked in this build. Switch to AVPlayer or try another stream source."
        errorMessage = message
        onError?(message)
        #endif
    }

    public func play() {
        #if canImport(MobileVLCKit)
        vlcPlayer?.play()
        isPaused = false
        #endif
    }

    public func pause() {
        #if canImport(MobileVLCKit)
        vlcPlayer?.pause()
        isPlaying = false
        isPaused = true
        #endif
    }

    public func seek(toMs ms: Int64) {
        #if canImport(MobileVLCKit)
        guard let player = vlcPlayer else { return }
        let clampedMs = durationMs > 0 ? min(max(0, ms), durationMs) : max(0, ms)
        if (player.media?.length.intValue ?? 0) > 0 || knownDurationMs <= 0 {
            player.time = VLCTime(int: Int32(clamping: clampedMs))
        } else {
            player.position = Float(Double(clampedMs) / Double(knownDurationMs))
        }
        positionMs = clampedMs
        hasEnded = false
        #endif
    }

    public func selectAudioTrack(id: String) {
        #if canImport(MobileVLCKit)
        guard let track = audioTracks.first(where: { $0.id == id }) else { return }
        vlcPlayer?.currentAudioTrackIndex = track.vlcTrackIndex
        selectedAudioTrackId = id
        #endif
    }

    public func selectSubtitleTrack(id: String?) {
        #if canImport(MobileVLCKit)
        guard let player = vlcPlayer else { return }
        guard let id else {
            player.currentVideoSubTitleIndex = -1
            selectedSubtitleTrackId = nil
            return
        }
        guard let track = subtitleTracks.first(where: { $0.id == id }) else { return }
        player.currentVideoSubTitleIndex = track.vlcTrackIndex
        selectedSubtitleTrackId = id
        #endif
    }

    public func stopAndTeardown() {
        #if canImport(MobileVLCKit)
        if let player = vlcPlayer {
            player.delegate = nil
            player.stop()
            player.media = nil
            player.drawable = nil
        }
        vlcPlayer = nil
        didApplyInitialSeek = false
        pendingStartPositionMs = 0
        #endif

        audioTracks = []
        subtitleTracks = []
        selectedAudioTrackId = nil
        selectedSubtitleTrackId = nil
        isPlaying = false
        isBuffering = false
        isPaused = false
        hasEnded = false
        errorMessage = nil
        positionMs = 0
        durationMs = 0
        bufferedMs = 0
        videoSize = .zero
    }
}

#if canImport(MobileVLCKit)
extension VLCKitFallbackEngine: VLCMediaPlayerDelegate {
    public nonisolated func mediaPlayerStateChanged(_ aNotification: Notification) {
        Task { @MainActor [weak self] in
            guard let self, let player = self.vlcPlayer else { return }
            switch player.state {
            case .opening, .buffering:
                self.isBuffering = true
            case .playing:
                self.isBuffering = false
                self.isPlaying = true
                self.isPaused = false
                self.errorMessage = nil
                if !self.didApplyInitialSeek && self.pendingStartPositionMs > 0 {
                    self.didApplyInitialSeek = true
                    self.seek(toMs: self.pendingStartPositionMs)
                }
                self.refreshTracks()
            case .paused:
                self.isBuffering = false
                self.isPlaying = false
                self.isPaused = true
            case .ended:
                self.isBuffering = false
                self.isPlaying = false
                self.isPaused = true
                self.hasEnded = true
                self.onEnded?()
            case .error:
                self.isBuffering = false
                self.isPlaying = false
                let message = "VLCKit could not play this stream."
                self.errorMessage = message
                self.onError?(message)
            case .stopped, .esAdded:
                if player.state == .esAdded {
                    self.refreshTracks()
                }
            @unknown default:
                break
            }
        }
    }

    public nonisolated func mediaPlayerTimeChanged(_ aNotification: Notification) {
        Task { @MainActor [weak self] in
            guard let self, let player = self.vlcPlayer else { return }
            let pos = Int64(player.time.intValue)
            // VLC reports "buffering" all through playback and may not follow it with "playing"
            if pos > self.positionMs && !self.isPaused {
                self.isBuffering = false
                self.isPlaying = true
            }
            if pos >= 0 {
                self.positionMs = pos
            }
            if let len = player.media?.length.intValue, len > 0 {
                self.durationMs = Int64(len)
            } else if self.knownDurationMs > 0 {
                self.durationMs = self.knownDurationMs
            }
            let vSize = player.videoSize
            if vSize.width > 0 && vSize.height > 0 {
                self.videoSize = vSize
            }
        }
    }
}
#endif

// MARK: - VLC Video Surface

public struct VLCVideoView: UIViewRepresentable {
    public let engine: VLCKitFallbackEngine

    public init(engine: VLCKitFallbackEngine) {
        self.engine = engine
    }

    public func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .black
        #if canImport(MobileVLCKit)
        engine.attachDrawable(view)
        #endif
        return view
    }

    public func updateUIView(_ uiView: UIView, context: Context) {
        #if canImport(MobileVLCKit)
        engine.attachDrawable(uiView)
        #endif
    }

    public static func dismantleUIView(_ uiView: UIView, coordinator: ()) {
        #if canImport(MobileVLCKit)
        // Engine clears drawable on teardown; nothing extra needed here.
        #endif
    }
}
