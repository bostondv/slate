import AVFoundation
import AVKit
import Observation
import SwiftUI
import UIKit

/// Native Apple `AVPlayer` engine with asynchronous `AVMediaSelectionGroup` track discovery,
/// strict synchronous teardown, and `AVPictureInPictureController` integration via a persistent `AVPlayerLayer`.
@MainActor
@Observable
public final class AVPlayerEngine: SlatePlaybackEngine {
    public let engineKind: SlatePlaybackEngineKind = .avPlayer

    public private(set) var player: AVPlayer?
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

    public var isPiPPossible: Bool = false
    public var isPiPActive: Bool = false

    public var playbackRate: Float = 1.0 {
        didSet {
            if let player, isPlaying {
                player.rate = playbackRate
            }
        }
    }

    public var aspectMode: SlateAspectMode = .fit

    public var onEnded: (() -> Void)?
    public var onError: ((String) -> Void)?
    public var onPiPClosedWithoutRestore: (() -> Void)?
    public var onPiPRestoreRequested: (() -> Void)?

    // Weakly attached PiP controller owned by the persistent AVPlayerLayer host view.
    fileprivate weak var pipController: AVPictureInPictureController?

    private var currentItem: AVPlayerItem?
    private var timeObserverToken: Any?
    private var statusObservation: NSKeyValueObservation?
    private var timeControlObservation: NSKeyValueObservation?
    private var loadedRangesObservation: NSKeyValueObservation?
    private var presentationSizeObservation: NSKeyValueObservation?
    private var endObserver: NSObjectProtocol?
    private var failObserver: NSObjectProtocol?
    private var tracksTask: Task<Void, Never>?
    private var pendingStartPositionMs: Int64 = 0
    private var pendingAutoPlay: Bool = true
    private var didApplyInitialSeek: Bool = false
    private var audibleGroup: AVMediaSelectionGroup?
    private var legibleGroup: AVMediaSelectionGroup?
    private var audibleOptions: [AVMediaSelectionOption] = []
    private var legibleOptions: [AVMediaSelectionOption] = []
    private var generation: UInt64 = 0

    public init() {}

    public func load(url: URL, startPositionMs: Int64, autoPlay: Bool) {
        stopAndTeardown()

        generation &+= 1
        let activeGeneration = generation

        pendingStartPositionMs = max(0, startPositionMs)
        pendingAutoPlay = autoPlay
        didApplyInitialSeek = false
        hasEnded = false
        errorMessage = nil
        isBuffering = true
        isPaused = !autoPlay
        positionMs = max(0, startPositionMs)
        durationMs = 0
        bufferedMs = 0
        videoSize = .zero
        audioTracks = []
        subtitleTracks = []
        selectedAudioTrackId = nil
        selectedSubtitleTrackId = nil
        audibleGroup = nil
        legibleGroup = nil
        audibleOptions = []
        legibleOptions = []

        let asset = AVURLAsset(url: url, options: [
            AVURLAssetPreferPreciseDurationAndTimingKey: true,
        ])
        let item = AVPlayerItem(asset: asset)
        item.preferredForwardBufferDuration = 12
        currentItem = item

        let avPlayer = AVPlayer(playerItem: item)
        avPlayer.allowsExternalPlayback = true
        avPlayer.usesExternalPlaybackWhileExternalScreenIsActive = true
        avPlayer.automaticallyWaitsToMinimizeStalling = true
        player = avPlayer

        attachObservers(to: avPlayer, item: item, generation: activeGeneration)

        if autoPlay {
            avPlayer.playImmediately(atRate: playbackRate)
        }
    }

    public func play() {
        guard let player else { return }
        hasEnded = false
        isPaused = false
        player.playImmediately(atRate: playbackRate)
    }

    public func pause() {
        guard let player else { return }
        player.pause()
        isPlaying = false
        isPaused = true
    }

    public func seek(toMs ms: Int64) {
        guard let player else { return }
        let clampedMs = durationMs > 0 ? min(max(0, ms), durationMs) : max(0, ms)
        let target = CMTime(value: clampedMs, timescale: 1000)
        positionMs = clampedMs
        hasEnded = false
        player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                if self.isPlaying {
                    self.player?.rate = self.playbackRate
                }
            }
        }
    }

    public func selectAudioTrack(id: String) {
        guard let item = currentItem, let group = audibleGroup else { return }
        guard let track = audioTracks.first(where: { $0.id == id }),
              track.optionIndex >= 0,
              track.optionIndex < audibleOptions.count else {
            return
        }
        item.select(audibleOptions[track.optionIndex], in: group)
        selectedAudioTrackId = id
    }

    public func selectSubtitleTrack(id: String?) {
        guard let item = currentItem, let group = legibleGroup else { return }
        guard let id else {
            item.select(nil, in: group)
            selectedSubtitleTrackId = nil
            return
        }
        guard let track = subtitleTracks.first(where: { $0.id == id }),
              track.optionIndex >= 0,
              track.optionIndex < legibleOptions.count else {
            return
        }
        item.select(legibleOptions[track.optionIndex], in: group)
        selectedSubtitleTrackId = id
    }

    public func startPictureInPicture() {
        guard let pip = pipController, pip.isPictureInPicturePossible else { return }
        pip.startPictureInPicture()
    }

    public func stopPictureInPicture() {
        guard let pip = pipController, pip.isPictureInPictureActive else { return }
        pip.stopPictureInPicture()
    }

    /// Strict synchronous teardown ensuring no lingering IPTV HTTP connection, PiP window, or observers remain.
    public func stopAndTeardown() {
        generation &+= 1
        tracksTask?.cancel()
        tracksTask = nil

        if let pip = pipController, pip.isPictureInPictureActive {
            pip.stopPictureInPicture()
        }
        isPiPActive = false
        isPiPPossible = false

        if let token = timeObserverToken, let existingPlayer = player {
            existingPlayer.removeTimeObserver(token)
        }
        timeObserverToken = nil

        statusObservation?.invalidate()
        statusObservation = nil
        timeControlObservation?.invalidate()
        timeControlObservation = nil
        loadedRangesObservation?.invalidate()
        loadedRangesObservation = nil
        presentationSizeObservation?.invalidate()
        presentationSizeObservation = nil

        if let endObserver {
            NotificationCenter.default.removeObserver(endObserver)
        }
        endObserver = nil
        if let failObserver {
            NotificationCenter.default.removeObserver(failObserver)
        }
        failObserver = nil

        if let existingPlayer = player {
            existingPlayer.pause()
            existingPlayer.replaceCurrentItem(with: nil)
        }
        currentItem = nil
        player = nil

        audibleGroup = nil
        legibleGroup = nil
        audibleOptions = []
        legibleOptions = []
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

    // MARK: - Observers & Track Discovery

    private func attachObservers(to avPlayer: AVPlayer, item: AVPlayerItem, generation activeGeneration: UInt64) {
        let interval = CMTime(value: 250, timescale: 1000)
        timeObserverToken = avPlayer.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            Task { @MainActor [weak self] in
                guard let self, self.generation == activeGeneration else { return }
                let secs = CMTimeGetSeconds(time)
                if secs.isFinite && secs >= 0 {
                    self.positionMs = Int64(secs * 1000.0)
                }
                if let itemDuration = self.currentItem?.duration {
                    let durSecs = CMTimeGetSeconds(itemDuration)
                    if durSecs.isFinite && durSecs > 0 {
                        self.durationMs = Int64(durSecs * 1000.0)
                    }
                }
            }
        }

        statusObservation = item.observe(\.status, options: [.new, .initial]) { [weak self] observedItem, _ in
            let status = observedItem.status
            let errText = observedItem.error?.localizedDescription
            Task { @MainActor [weak self] in
                guard let self, self.generation == activeGeneration else { return }
                switch status {
                case .readyToPlay:
                    let durSecs = CMTimeGetSeconds(observedItem.duration)
                    if durSecs.isFinite && durSecs > 0 {
                        self.durationMs = Int64(durSecs * 1000.0)
                    }
                    self.errorMessage = nil
                    if !self.didApplyInitialSeek && self.pendingStartPositionMs > 0 {
                        self.didApplyInitialSeek = true
                        self.seek(toMs: self.pendingStartPositionMs)
                    }
                    if self.pendingAutoPlay {
                        self.player?.playImmediately(atRate: self.playbackRate)
                    }
                    self.loadTracks(from: observedItem, generation: activeGeneration)
                case .failed:
                    let msg = errText ?? "Unable to play this stream with AVPlayer."
                    self.errorMessage = msg
                    self.isBuffering = false
                    self.isPlaying = false
                    self.onError?(msg)
                case .unknown:
                    break
                @unknown default:
                    break
                }
            }
        }

        timeControlObservation = avPlayer.observe(\.timeControlStatus, options: [.new, .initial]) { [weak self] observedPlayer, _ in
            let status = observedPlayer.timeControlStatus
            Task { @MainActor [weak self] in
                guard let self, self.generation == activeGeneration else { return }
                switch status {
                case .playing:
                    self.isPlaying = true
                    self.isBuffering = false
                    self.isPaused = false
                case .waitingToPlayAtSpecifiedRate:
                    self.isPlaying = false
                    self.isBuffering = true
                case .paused:
                    self.isPlaying = false
                    self.isBuffering = false
                    self.isPaused = true
                @unknown default:
                    break
                }
            }
        }

        loadedRangesObservation = item.observe(\.loadedTimeRanges, options: [.new]) { [weak self] observedItem, _ in
            let maxEndMs: Int64 = observedItem.loadedTimeRanges
                .compactMap { rangeValue -> Int64? in
                    let range = rangeValue.timeRangeValue
                    let end = CMTimeGetSeconds(CMTimeRangeGetEnd(range))
                    return (end.isFinite && end > 0) ? Int64(end * 1000.0) : nil
                }
                .max() ?? 0
            Task { @MainActor [weak self] in
                guard let self, self.generation == activeGeneration else { return }
                self.bufferedMs = maxEndMs
            }
        }

        presentationSizeObservation = item.observe(\.presentationSize, options: [.new, .initial]) { [weak self] observedItem, _ in
            let size = observedItem.presentationSize
            Task { @MainActor [weak self] in
                guard let self, self.generation == activeGeneration else { return }
                if size.width > 0 && size.height > 0 {
                    self.videoSize = size
                }
            }
        }

        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.generation == activeGeneration else { return }
                self.hasEnded = true
                self.isPlaying = false
                self.isPaused = true
                self.isBuffering = false
                self.onEnded?()
            }
        }

        failObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemFailedToPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] notification in
            let err = notification.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? NSError
            let msg = err?.localizedDescription ?? "Stream playback interrupted."
            Task { @MainActor [weak self] in
                guard let self, self.generation == activeGeneration else { return }
                self.errorMessage = msg
                self.isPlaying = false
                self.isBuffering = false
                self.onError?(msg)
            }
        }
    }

    private func loadTracks(from item: AVPlayerItem, generation activeGeneration: UInt64) {
        tracksTask?.cancel()
        tracksTask = Task { [weak self] in
            let asset = item.asset
            guard let characteristics = try? await asset.load(.availableMediaCharacteristicsWithMediaSelectionOptions) else {
                return
            }
            guard !Task.isCancelled else { return }

            var discoveredAudible: AVMediaSelectionGroup?
            var discoveredLegible: AVMediaSelectionGroup?

            if characteristics.contains(.audible) {
                discoveredAudible = try? await asset.loadMediaSelectionGroup(for: .audible)
            }
            if characteristics.contains(.legible) {
                discoveredLegible = try? await asset.loadMediaSelectionGroup(for: .legible)
            }
            guard !Task.isCancelled else { return }

            await MainActor.run { [weak self] in
                guard let self, self.generation == activeGeneration, self.currentItem === item else { return }

                self.audibleGroup = discoveredAudible
                self.legibleGroup = discoveredLegible

                if let group = discoveredAudible {
                    self.audibleOptions = group.options
                    let selected = item.currentMediaSelection.selectedMediaOption(in: group)
                    self.audioTracks = group.options.enumerated().map { idx, opt in
                        let lang = opt.extendedLanguageTag ?? opt.locale?.language.languageCode?.identifier ?? ""
                        let name = opt.displayName
                        return SlateMediaTrack(
                            id: "av-audio-\(idx)",
                            displayName: name.isEmpty ? "Track \(idx + 1)" : name,
                            language: lang,
                            detail: lang.uppercased(),
                            optionIndex: idx
                        )
                    }
                    if let selected, let idx = group.options.firstIndex(of: selected) {
                        self.selectedAudioTrackId = "av-audio-\(idx)"
                    } else if let first = self.audioTracks.first {
                        self.selectedAudioTrackId = first.id
                    }
                } else {
                    self.audibleOptions = []
                    self.audioTracks = []
                    self.selectedAudioTrackId = nil
                }

                if let group = discoveredLegible {
                    self.legibleOptions = group.options
                    let selected = item.currentMediaSelection.selectedMediaOption(in: group)
                    self.subtitleTracks = group.options.enumerated().map { idx, opt in
                        let lang = opt.extendedLanguageTag ?? opt.locale?.language.languageCode?.identifier ?? ""
                        let name = opt.displayName
                        return SlateMediaTrack(
                            id: "av-sub-\(idx)",
                            displayName: name.isEmpty ? "Subtitle \(idx + 1)" : name,
                            language: lang,
                            detail: lang.uppercased(),
                            optionIndex: idx
                        )
                    }
                    if let selected, let idx = group.options.firstIndex(of: selected) {
                        self.selectedSubtitleTrackId = "av-sub-\(idx)"
                    } else {
                        self.selectedSubtitleTrackId = nil
                    }
                } else {
                    self.legibleOptions = []
                    self.subtitleTracks = []
                    self.selectedSubtitleTrackId = nil
                }
            }
        }
    }
}

// MARK: - Persistent AVPlayerLayer Host (never restarts stream on rotation)

public struct PersistentAVPlayerView: UIViewRepresentable {
    public let engine: AVPlayerEngine
    public let aspectMode: SlateAspectMode
    public let autoPiP: Bool

    public init(engine: AVPlayerEngine, aspectMode: SlateAspectMode, autoPiP: Bool) {
        self.engine = engine
        self.aspectMode = aspectMode
        self.autoPiP = autoPiP
    }

    public func makeCoordinator() -> Coordinator {
        Coordinator(engine: engine)
    }

    public func makeUIView(context: Context) -> PlayerLayerUIView {
        let view = PlayerLayerUIView()
        view.backgroundColor = .black
        view.playerLayer.player = engine.player
        view.playerLayer.videoGravity = videoGravity(for: aspectMode)
        context.coordinator.attachPiP(to: view.playerLayer, autoPiP: autoPiP)
        return view
    }

    public func updateUIView(_ uiView: PlayerLayerUIView, context: Context) {
        context.coordinator.engine = engine
        if uiView.playerLayer.player !== engine.player {
            uiView.playerLayer.player = engine.player
        }
        let targetGravity = videoGravity(for: aspectMode)
        if uiView.playerLayer.videoGravity != targetGravity {
            uiView.playerLayer.videoGravity = targetGravity
        }
        context.coordinator.updateAutoPiP(autoPiP)
    }

    public static func dismantleUIView(_ uiView: PlayerLayerUIView, coordinator: Coordinator) {
        coordinator.detachPiP()
        uiView.playerLayer.player = nil
    }

    private func videoGravity(for mode: SlateAspectMode) -> AVLayerVideoGravity {
        switch mode {
        case .fit: return .resizeAspect
        case .fill: return .resizeAspectFill
        case .zoom: return .resizeAspectFill
        }
    }

    public final class PlayerLayerUIView: UIView {
        public override static var layerClass: AnyClass {
            AVPlayerLayer.self
        }

        public var playerLayer: AVPlayerLayer {
            // swiftlint:disable:next force_cast
            layer as! AVPlayerLayer
        }
    }

    @MainActor
    public final class Coordinator: NSObject, AVPictureInPictureControllerDelegate {
        var engine: AVPlayerEngine
        private var pipController: AVPictureInPictureController?
        private var possibleObservation: NSKeyValueObservation?
        private var restoredDuringPiP = false

        init(engine: AVPlayerEngine) {
            self.engine = engine
        }

        func attachPiP(to layer: AVPlayerLayer, autoPiP: Bool) {
            detachPiP()
            guard AVPictureInPictureController.isPictureInPictureSupported() else {
                engine.isPiPPossible = false
                return
            }
            guard let pip = AVPictureInPictureController(playerLayer: layer) else {
                engine.isPiPPossible = false
                return
            }
            pip.delegate = self
            if #available(iOS 14.2, *) {
                pip.canStartPictureInPictureAutomaticallyFromInline = autoPiP
            }
            pipController = pip
            engine.pipController = pip

            possibleObservation = pip.observe(\.isPictureInPicturePossible, options: [.new, .initial]) { [weak self] controller, _ in
                let possible = controller.isPictureInPicturePossible
                Task { @MainActor [weak self] in
                    self?.engine.isPiPPossible = possible
                }
            }
        }

        func updateAutoPiP(_ autoPiP: Bool) {
            guard let pip = pipController else { return }
            if #available(iOS 14.2, *) {
                if pip.canStartPictureInPictureAutomaticallyFromInline != autoPiP {
                    pip.canStartPictureInPictureAutomaticallyFromInline = autoPiP
                }
            }
        }

        func detachPiP() {
            possibleObservation?.invalidate()
            possibleObservation = nil
            pipController?.delegate = nil
            if engine.pipController === pipController {
                engine.pipController = nil
            }
            pipController = nil
        }

        // MARK: AVPictureInPictureControllerDelegate

        public nonisolated func pictureInPictureControllerWillStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
            Task { @MainActor [weak self] in
                self?.restoredDuringPiP = false
                self?.engine.isPiPActive = true
            }
        }

        public nonisolated func pictureInPictureControllerDidStopPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.engine.isPiPActive = false
                if !self.restoredDuringPiP {
                    self.engine.onPiPClosedWithoutRestore?()
                }
                self.restoredDuringPiP = false
            }
        }

        public nonisolated func pictureInPictureController(
            _ pictureInPictureController: AVPictureInPictureController,
            restoreUserInterfaceForPictureInPictureStopWithCompletionHandler completionHandler: @escaping (Bool) -> Void
        ) {
            Task { @MainActor [weak self] in
                self?.restoredDuringPiP = true
                self?.engine.onPiPRestoreRequested?()
                completionHandler(true)
            }
        }
    }
}
