import AVFoundation
import CoreGraphics
import Foundation
import MediaPlayer
import Observation
import UIKit

/// Central playback coordinator enforcing single-connection IPTV slot safety,
/// AVAudioSession lifecycle, Now Playing / remote commands, watch-progress persistence,
/// PiP, fallback engine routing, skip segments, Up Next, sleep timer, and still-watching guard.
@MainActor
@Observable
public final class SlatePlayerController {
    // MARK: - Engines

    public let avEngine = AVPlayerEngine()
    public let vlcEngine = VLCKitFallbackEngine()
    public private(set) var activeEngineKind: SlatePlaybackEngineKind = .avPlayer

    public var activeEngine: any SlatePlaybackEngine {
        activeEngineKind == .vlcKit ? vlcEngine : avEngine
    }

    // MARK: - Request & Metadata

    public private(set) var currentRequest: SwiftPlaybackRequest?
    public private(set) var sources: [SwiftStreamOption] = []
    public private(set) var activeSourceIndex: Int = 0
    public private(set) var seasons: [SwiftSeason] = []
    public private(set) var skipSegments: [SwiftSkipSegment] = []
    public private(set) var dismissedSkipIds: Set<String> = []

    // MARK: - Online Subtitles

    public private(set) var onlineSubtitles: [SwiftSubtitleResult] = []
    public private(set) var isSearchingSubtitles: Bool = false
    public private(set) var subtitleSearchError: String?
    public private(set) var selectedOnlineSubtitleId: Int?
    private var didAttemptSubtitleSearch: Bool = false

    // MARK: - Settings & Controls

    public var playbackRate: Float = 1.0 {
        didSet {
            avEngine.playbackRate = playbackRate
            vlcEngine.playbackRate = playbackRate
            updateNowPlaying()
        }
    }

    public var aspectMode: SlateAspectMode = .fit {
        didSet {
            avEngine.aspectMode = aspectMode
            vlcEngine.aspectMode = aspectMode
            store?.defaultAspectMode = aspectMode.rawValue
        }
    }

    public var sleepOption: SlateSleepOption = .off {
        didSet {
            configureSleepTimer()
        }
    }

    // MARK: - Screen Lock

    public var isLocked: Bool = false
    public var showLockHint: Bool = false
    private var lockHintTask: Task<Void, Never>?

    // MARK: - Error / Still Watching / Up Next

    public private(set) var errorMessage: String?
    public private(set) var showStillWatching: Bool = false
    public private(set) var stillWatchingReleasedStream: Bool = false
    public private(set) var upNextCancelled: Bool = false
    public private(set) var upNextCountdownSeconds: Int = 10

    // MARK: - Live TV State

    public private(set) var lastChannel: SwiftLiveChannel?
    public private(set) var currentChannel: SwiftLiveChannel?
    public var isFavoriteChannel: Bool = false

    // MARK: - Convenience Forwarded State

    public var isPlaying: Bool { activeEngine.isPlaying }
    public var isBuffering: Bool { activeEngine.isBuffering }
    public var isPaused: Bool { activeEngine.isPaused }
    public var hasEnded: Bool { activeEngine.hasEnded }
    public var positionMs: Int64 { activeEngine.positionMs }
    public var durationMs: Int64 { activeEngine.durationMs }
    public var bufferedMs: Int64 { activeEngine.bufferedMs }
    public var audioTracks: [SlateMediaTrack] { activeEngine.audioTracks }
    public var subtitleTracks: [SlateMediaTrack] { activeEngine.subtitleTracks }
    public var selectedAudioTrackId: String? { activeEngine.selectedAudioTrackId }
    public var selectedSubtitleTrackId: String? { activeEngine.selectedSubtitleTrackId }
    public var isPiPPossible: Bool { activeEngineKind == .avPlayer && avEngine.isPiPPossible }
    public var isPiPActive: Bool { avEngine.isPiPActive }

    public var isLive: Bool {
        currentRequest?.mediaType == .liveTv
    }

    public var isSeries: Bool {
        currentRequest?.mediaType == .series
    }

    public var activeSkipSegment: SwiftSkipSegment? {
        guard !isLive else { return nil }
        let pos = positionMs
        return skipSegments.first { segment in
            !dismissedSkipIds.contains(segment.id) &&
                pos >= segment.startMs &&
                pos < segment.endMs
        }
    }

    public var currentEpisode: SwiftEpisode? {
        guard let req = currentRequest, req.mediaType == .series else { return nil }
        for season in seasons where season.seasonNumber == req.seasonNum {
            if let ep = season.episodes.first(where: { $0.episodeNumber == req.episodeNum }) {
                return ep
            }
        }
        return nil
    }

    public var previousEpisode: SwiftEpisode? {
        guard let req = currentRequest, req.mediaType == .series else { return nil }
        let flat = seasons.sorted { $0.seasonNumber < $1.seasonNumber }
            .flatMap { season in season.episodes.sorted { $0.episodeNumber < $1.episodeNumber } }
        guard let idx = flat.firstIndex(where: {
            $0.seasonNumber == req.seasonNum && $0.episodeNumber == req.episodeNum
        }), idx > 0 else {
            return nil
        }
        return flat[idx - 1]
    }

    public var nextEpisode: SwiftEpisode? {
        guard let req = currentRequest, req.mediaType == .series else { return nil }
        let flat = seasons.sorted { $0.seasonNumber < $1.seasonNumber }
            .flatMap { season in season.episodes.sorted { $0.episodeNumber < $1.episodeNumber } }
        guard let idx = flat.firstIndex(where: {
            $0.seasonNumber == req.seasonNum && $0.episodeNumber == req.episodeNum
        }), idx + 1 < flat.count else {
            return nil
        }
        return flat[idx + 1]
    }

    public var shouldShowUpNext: Bool {
        guard isSeries, nextEpisode != nil, !upNextCancelled, !showStillWatching, errorMessage == nil, sleepOption != .endOfProgram else {
            return false
        }
        if hasEnded { return true }
        guard durationMs > 60_000 else { return false }
        let remaining = durationMs - positionMs
        return remaining > 0 && remaining <= 20_000
    }

    // MARK: - Private Lifecycle

    private weak var store: SlateStore?
    private var progressTask: Task<Void, Never>?
    private var sleepTask: Task<Void, Never>?
    private var upNextTask: Task<Void, Never>?
    private var idleMonitorTask: Task<Void, Never>?
    private var metadataTask: Task<Void, Never>?
    private var driveProxy: DriveProxy?
    /// iOS can drop the proxy's socket while suspended, so the next resume reopens it.
    private var driveNeedsReopen = false
    private var subtitleTask: Task<Void, Never>?
    private var interruptionObserver: NSObjectProtocol?
    private var routeChangeObserver: NSObjectProtocol?
    private var remoteTargetsInstalled = false
    private var didAttemptAutoFallback = false
    private var lastActivityDate = Date()
    private var consecutiveEpisodesPlayed = 0
    private var lastPersistedPositionMs: Int64 = -1

    public init() {
        wireEngineCallbacks()
    }

    deinit {
        // Ensure idle timer is never stuck disabled if deallocated unexpectedly.
        let mainIsIdleResetNeeded = true
        if mainIsIdleResetNeeded {
            DispatchQueue.main.async {
                UIApplication.shared.isIdleTimerDisabled = false
            }
        }
    }

    // MARK: - Public Playback API

    public func play(request: SwiftPlaybackRequest, store: SlateStore) {
        self.store = store

        // Save progress of any previous item before tearing down.
        if let prev = currentRequest, prev.id != request.id {
            saveProgressNow(force: false)
        }

        // Strict single-connection IPTV slot safety: tear down EVERYTHING before opening a new stream.
        stopAndTeardown()

        // Track previous live channel for "Last channel" button.
        if request.mediaType == .liveTv, let chKey = request.channelKey {
            if let existing = currentChannel, existing.channelKey != chKey {
                lastChannel = existing
            }
            let matched = store.liveChannels.first(where: { $0.channelKey == chKey })
            currentChannel = matched
            isFavoriteChannel = matched?.isFavorite ?? false
        } else {
            currentChannel = nil
            isFavoriteChannel = false
        }

        currentRequest = request
        sources = []
        activeSourceIndex = 0
        seasons = []
        skipSegments = []
        dismissedSkipIds = []
        onlineSubtitles = []
        subtitleSearchError = nil
        selectedOnlineSubtitleId = nil
        didAttemptSubtitleSearch = false
        errorMessage = nil
        showStillWatching = false
        stillWatchingReleasedStream = false
        upNextCancelled = false
        upNextCountdownSeconds = 10
        didAttemptAutoFallback = false
        lastPersistedPositionMs = -1
        lastActivityDate = Date()

        // Restore aspect preference.
        aspectMode = SlateAspectMode(rawValue: store.defaultAspectMode) ?? .fit

        configureAudioSession()
        installSystemObservers()
        installRemoteCommands()

        guard let streamURL = resolvePlaybackURL(for: request) else {
            errorMessage = request.isOffline
                ? "The downloaded file could not be found on this device."
                : "No playable stream URL was found for this item."
            updateIdleTimer()
            return
        }

        // Determine engine based on user preference, container extension, and VLCKit availability.
        let targetEngine = selectInitialEngine(for: streamURL.absoluteString, store: store)
        activeEngineKind = targetEngine
        let startMs = request.mediaType == .liveTv ? 0 : max(0, request.startPositionMs)

        vlcEngine.knownDurationMs = request.driveFileId != nil ? request.durationMs : 0
        activeEngine.playbackRate = playbackRate
        activeEngine.aspectMode = aspectMode
        activeEngine.load(url: streamURL, startPositionMs: startMs, autoPlay: true)

        updateIdleTimer()
        updateNowPlaying()
        startProgressAutoSave()
        startIdleMonitor()
        configureSleepTimer()
        loadAncillaryMetadata(for: request, store: store)
    }

    public func togglePlayPause() {
        recordUserActivity()
        if showStillWatching {
            keepWatching()
            return
        }
        if isPlaying || isBuffering {
            activeEngine.pause()
            saveProgressNow(force: true)
        } else if driveNeedsReopen {
            retry()
            return
        } else {
            activeEngine.play()
        }
        updateIdleTimer()
        updateNowPlaying()
    }

    public func pauseForBackground() {
        if activeEngineKind == .avPlayer && avEngine.isPiPActive {
            return
        }
        saveProgressNow(force: true)
        activeEngine.pause()
        driveNeedsReopen = currentRequest?.driveFileId != nil
        updateIdleTimer()
        updateNowPlaying()
    }

    public func seek(toMs ms: Int64) {
        recordUserActivity()
        guard !isLive else { return }
        activeEngine.seek(toMs: ms)
        updateNowPlaying()
    }

    public func seekBy(ms deltaMs: Int64) {
        recordUserActivity()
        guard !isLive else { return }
        seek(toMs: positionMs + deltaMs)
    }

    public func startOver() {
        recordUserActivity()
        seek(toMs: 0)
    }

    public func retry() {
        guard let request = currentRequest, let store else { return }
        let resumePos = isLive ? 0 : positionMs
        let updated = rebuildRequest(request, streamUrl: currentStreamUrlString(request), startPositionMs: resumePos)
        play(request: updated, store: store)
    }

    public func switchEngine(to kind: SlatePlaybackEngineKind) {
        guard let request = currentRequest else { return }
        if kind == .vlcKit && !VLCKitFallbackEngine.isAvailable {
            errorMessage = "VLCKit is not linked in this build. Only AVPlayer is available."
            return
        }
        let resumePos = isLive ? 0 : positionMs
        let urlString = currentStreamUrlString(request)
        // A Drive recording is MPEG-TS, which only VLCKit plays
        if request.driveFileId != nil && kind != .vlcKit { return }
        let resolved = request.driveFileId != nil
            ? resolvePlaybackURL(for: request)
            : resolveURL(from: urlString, isOffline: request.isOffline, localFilePath: request.localFilePath)
        guard let url = resolved else {
            errorMessage = "No valid stream URL available."
            return
        }

        // Strict teardown before switching engines.
        saveProgressNow(force: false)
        avEngine.stopAndTeardown()
        vlcEngine.stopAndTeardown()

        activeEngineKind = kind
        errorMessage = nil
        didAttemptAutoFallback = true

        configureAudioSession()
        activeEngine.playbackRate = playbackRate
        activeEngine.aspectMode = aspectMode
        activeEngine.load(url: url, startPositionMs: resumePos, autoPlay: true)
        updateIdleTimer()
        updateNowPlaying()
    }

    public func toggleEngine() {
        switchEngine(to: activeEngineKind == .avPlayer ? .vlcKit : .avPlayer)
    }

    public func switchSource(at index: Int) {
        guard index >= 0, index < sources.count, let request = currentRequest, let store else { return }
        saveProgressNow(force: false)
        activeSourceIndex = index
        let selected = sources[index]
        let resumePos = isLive ? 0 : positionMs
        let updated = rebuildRequest(request, streamUrl: selected.streamUrl, startPositionMs: resumePos)
        currentRequest = updated

        avEngine.stopAndTeardown()
        vlcEngine.stopAndTeardown()

        guard let url = URL(string: selected.streamUrl) else {
            errorMessage = "Invalid URL for the selected source."
            return
        }
        errorMessage = nil
        didAttemptAutoFallback = false
        activeEngineKind = selectInitialEngine(for: selected.streamUrl, store: store)
        activeEngine.playbackRate = playbackRate
        activeEngine.aspectMode = aspectMode
        activeEngine.load(url: url, startPositionMs: resumePos, autoPlay: true)
        updateIdleTimer()
        updateNowPlaying()
    }

    public func selectAudioTrack(id: String) {
        recordUserActivity()
        activeEngine.selectAudioTrack(id: id)
    }

    public func selectSubtitleTrack(id: String?) {
        recordUserActivity()
        selectedOnlineSubtitleId = nil
        activeEngine.selectSubtitleTrack(id: id)
    }

    public func dismissSkipSegment(_ segment: SwiftSkipSegment) {
        recordUserActivity()
        dismissedSkipIds.insert(segment.id)
        seek(toMs: segment.endMs)
    }

    public func cancelUpNext() {
        recordUserActivity()
        upNextCancelled = true
        upNextTask?.cancel()
        upNextTask = nil
    }

    public func playEpisode(_ episode: SwiftEpisode) {
        guard let req = currentRequest, let store else { return }
        saveProgressNow(force: true)
        consecutiveEpisodesPlayed += 1
        let nextReq = SwiftPlaybackRequest(
            itemKey: req.itemKey,
            title: req.title,
            subtitle: "S\(episode.seasonNumber) E\(episode.episodeNumber) · \(episode.title)",
            mediaType: .series,
            streamUrl: episode.streamUrl,
            posterUrl: req.posterUrl,
            backdropUrl: req.backdropUrl,
            startPositionMs: 0,
            durationMs: 0,
            seasonNum: episode.seasonNumber,
            episodeNum: episode.episodeNumber,
            episodeTitle: episode.title,
            channelKey: nil,
            playlistId: req.playlistId,
            tmdbId: req.tmdbId,
            imdbId: req.imdbId
        )
        play(request: nextReq, store: store)
    }

    public func playLiveChannel(_ channel: SwiftLiveChannel) {
        guard let store else { return }
        let nextReq = SwiftPlaybackRequest(
            itemKey: channel.channelKey,
            title: channel.name,
            subtitle: channel.nowTitle,
            mediaType: .liveTv,
            streamUrl: channel.streamUrl,
            posterUrl: channel.logoUrl,
            channelKey: channel.channelKey,
            playlistId: channel.playlistId
        )
        play(request: nextReq, store: store)
    }

    public func toggleFavoriteChannel() {
        guard let channel = currentChannel, let store else { return }
        recordUserActivity()
        Task {
            let next = await store.toggleFavoriteChannel(channelKey: channel.channelKey)
            isFavoriteChannel = next
            if let refreshed = store.liveChannels.first(where: { $0.channelKey == channel.channelKey }) {
                currentChannel = refreshed
            }
        }
    }

    public func searchOnlineSubtitlesIfNeeded() {
        guard !isLive, !didAttemptSubtitleSearch, !isSearchingSubtitles, currentRequest?.driveFileId == nil else { return }
        guard let req = currentRequest, let store else { return }
        didAttemptSubtitleSearch = true
        isSearchingSubtitles = true
        subtitleSearchError = nil

        subtitleTask?.cancel()
        subtitleTask = Task { [weak self] in
            let results = await store.searchSubtitles(
                imdbId: req.imdbId,
                title: req.title,
                season: req.seasonNum,
                episode: req.episodeNum,
                lang: store.defaultSubtitleLang
            )
            guard let self, !Task.isCancelled else { return }
            self.onlineSubtitles = results
            self.isSearchingSubtitles = false
            if results.isEmpty {
                self.subtitleSearchError = "No matching online subtitles found."
            }
        }
    }

    public func markOnlineSubtitleSelected(_ result: SwiftSubtitleResult) {
        selectedOnlineSubtitleId = result.fileId
        store?.showToast("Selected subtitle: \(result.language.uppercased())")
    }

    public func startPictureInPicture() {
        guard activeEngineKind == .avPlayer else { return }
        avEngine.startPictureInPicture()
    }

    // MARK: - Screen Lock

    public func lockScreen() {
        isLocked = true
        showLockHint = true
        scheduleLockHintHide()
    }

    public func unlockScreen() {
        lockHintTask?.cancel()
        lockHintTask = nil
        isLocked = false
        showLockHint = false
    }

    public func tapWhileLocked() {
        guard isLocked else { return }
        showLockHint = true
        scheduleLockHintHide()
    }

    private func scheduleLockHintHide() {
        lockHintTask?.cancel()
        lockHintTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(2.5))
            guard let self, !Task.isCancelled else { return }
            self.showLockHint = false
        }
    }

    // MARK: - Still Watching

    public func recordUserActivity() {
        lastActivityDate = Date()
    }

    public func keepWatching() {
        showStillWatching = false
        let wasReleased = stillWatchingReleasedStream
        stillWatchingReleasedStream = false
        consecutiveEpisodesPlayed = 0
        recordUserActivity()

        if wasReleased {
            if let next = nextEpisode {
                playEpisode(next)
            } else {
                retry()
            }
        } else {
            activeEngine.play()
            updateIdleTimer()
        }
    }

    // MARK: - Clean Exit & Strict Teardown

    public func saveAndClose() {
        saveProgressNow(force: true)
        stopAndTeardown()
        store?.stopPlayback()
    }

    /// Strict synchronous teardown of ALL playback resources before opening another stream or closing.
    public func stopAndTeardown() {
        progressTask?.cancel()
        progressTask = nil
        sleepTask?.cancel()
        sleepTask = nil
        upNextTask?.cancel()
        upNextTask = nil
        idleMonitorTask?.cancel()
        idleMonitorTask = nil
        metadataTask?.cancel()
        metadataTask = nil
        subtitleTask?.cancel()
        subtitleTask = nil
        lockHintTask?.cancel()
        lockHintTask = nil

        avEngine.stopAndTeardown()
        vlcEngine.stopAndTeardown()
        driveProxy?.stop()
        driveProxy = nil
        driveNeedsReopen = false

        removeSystemObservers()
        removeRemoteCommands()
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        UIApplication.shared.isIdleTimerDisabled = false
    }

    // MARK: - Internal Helpers

    private func wireEngineCallbacks() {
        avEngine.onEnded = { [weak self] in
            self?.handlePlaybackEnded()
        }
        avEngine.onError = { [weak self] message in
            self?.handlePlaybackError(message, from: .avPlayer)
        }
        avEngine.onPiPClosedWithoutRestore = { [weak self] in
            self?.saveAndClose()
        }
        avEngine.onPiPRestoreRequested = { [weak self] in
            self?.recordUserActivity()
        }

        vlcEngine.onEnded = { [weak self] in
            self?.handlePlaybackEnded()
        }
        vlcEngine.onError = { [weak self] message in
            self?.handlePlaybackError(message, from: .vlcKit)
        }
    }

    private func handlePlaybackEnded() {
        // VLC reports a request Drive refused as an immediate end
        if currentRequest?.driveFileId != nil && positionMs == 0 {
            handlePlaybackError("", from: .vlcKit)
            return
        }
        updateIdleTimer()
        saveProgressNow(force: true)

        if sleepOption == .endOfProgram {
            saveAndClose()
            return
        }

        if isSeries, let next = nextEpisode, !upNextCancelled {
            if consecutiveEpisodesPlayed >= 3 {
                // Release the stream while waiting for confirmation.
                stillWatchingReleasedStream = true
                showStillWatching = true
                avEngine.stopAndTeardown()
                vlcEngine.stopAndTeardown()
                updateIdleTimer()
            } else {
                startUpNextCountdown(next: next)
            }
        }
    }

    private func handlePlaybackError(_ message: String, from kind: SlatePlaybackEngineKind) {
        updateIdleTimer()

        // Auto-fallback once from AVPlayer to VLCKit if available and not explicitly forced to AVPlayer.
        if kind == .avPlayer,
           !didAttemptAutoFallback,
           VLCKitFallbackEngine.isAvailable,
           store?.preferredEngine != SlatePlaybackEngineKind.avPlayer.rawValue {
            didAttemptAutoFallback = true
            switchEngine(to: .vlcKit)
            return
        }

        if currentRequest?.driveFileId != nil {
            if case .needsReconnect = store?.drive.connection {
                errorMessage = "Reconnect Google Drive to play this recording."
            } else {
                errorMessage = "Couldn't play this recording from Google Drive. Check the connection and try again."
            }
            return
        }

        errorMessage = message
    }

    private func startUpNextCountdown(next: SwiftEpisode) {
        upNextTask?.cancel()
        upNextCountdownSeconds = 10
        upNextTask = Task { [weak self] in
            for remaining in stride(from: 10, through: 1, by: -1) {
                guard let self, !Task.isCancelled else { return }
                self.upNextCountdownSeconds = remaining
                try? await Task.sleep(for: .seconds(1))
            }
            guard let self, !Task.isCancelled, !self.upNextCancelled else { return }
            self.playEpisode(next)
        }
    }

    private func selectInitialEngine(for urlString: String, store: SlateStore) -> SlatePlaybackEngineKind {
        if currentRequest?.driveFileId != nil { return .vlcKit }
        switch store.preferredEngine {
        case SlatePlaybackEngineKind.vlcKit.rawValue:
            return VLCKitFallbackEngine.isAvailable ? .vlcKit : .avPlayer
        case SlatePlaybackEngineKind.avPlayer.rawValue:
            return .avPlayer
        default:
            return VLCKitFallbackEngine.prefersVLC(for: urlString) ? .vlcKit : .avPlayer
        }
    }

    private func resolvePlaybackURL(for request: SwiftPlaybackRequest) -> URL? {
        if let fileId = request.driveFileId {
            return openDriveProxy(fileId: fileId)
        }
        return resolveURL(
            from: request.streamUrl,
            isOffline: request.isOffline,
            localFilePath: request.localFilePath
        )
    }

    private func openDriveProxy(fileId: String) -> URL? {
        driveProxy?.stop()
        driveProxy = nil
        guard let drive = store?.drive, let upstream = drive.mediaURL(fileId: fileId) else { return nil }
        driveProxy = DriveProxy(upstream: upstream) { forceRefresh in
            await drive.accessToken(forceRefresh: forceRefresh)
        }
        return driveProxy?.url
    }

    private func resolveURL(from remoteString: String, isOffline: Bool, localFilePath: String?) -> URL? {
        if isOffline, let localFilePath, !localFilePath.isEmpty {
            let fileURL = URL(fileURLWithPath: localFilePath)
            if FileManager.default.fileExists(atPath: fileURL.path) {
                return fileURL
            }
            return nil
        }
        if remoteString.hasPrefix("file://") {
            return URL(string: remoteString)
        }
        return URL(string: remoteString)
    }

    private func currentStreamUrlString(_ request: SwiftPlaybackRequest) -> String {
        if sources.indices.contains(activeSourceIndex) {
            return sources[activeSourceIndex].streamUrl
        }
        return request.streamUrl
    }

    private func rebuildRequest(_ request: SwiftPlaybackRequest, streamUrl: String, startPositionMs: Int64) -> SwiftPlaybackRequest {
        SwiftPlaybackRequest(
            itemKey: request.itemKey,
            title: request.title,
            subtitle: request.subtitle,
            mediaType: request.mediaType,
            streamUrl: streamUrl,
            posterUrl: request.posterUrl,
            backdropUrl: request.backdropUrl,
            startPositionMs: startPositionMs,
            durationMs: request.durationMs,
            seasonNum: request.seasonNum,
            episodeNum: request.episodeNum,
            episodeTitle: request.episodeTitle,
            channelKey: request.channelKey,
            playlistId: request.playlistId,
            tmdbId: request.tmdbId,
            imdbId: request.imdbId,
            isOffline: request.isOffline,
            localFilePath: request.localFilePath,
            driveFileId: request.driveFileId
        )
    }

    private func loadAncillaryMetadata(for request: SwiftPlaybackRequest, store: SlateStore) {
        metadataTask?.cancel()
        // A recording has no catalogue sources, skip times or guide of its own
        if request.driveFileId != nil { return }
        metadataTask = Task { [weak self] in
            if request.mediaType == .movie || request.mediaType == .series {
                async let loadedSources = store.getStreamsForItem(itemKey: request.itemKey)
                async let loadedSkips = store.fetchSkipTimes(
                    tmdbId: request.tmdbId,
                    season: request.seasonNum,
                    episode: request.episodeNum
                )
                async let loadedSeasons = Self.loadSeasonsIfNeeded(
                    mediaType: request.mediaType,
                    itemKey: request.itemKey,
                    store: store
                )
                let (s, skips, eps) = await (loadedSources, loadedSkips, loadedSeasons)
                guard let self, !Task.isCancelled, self.currentRequest?.id == request.id else { return }
                self.sources = s
                if let matchIdx = s.firstIndex(where: { $0.streamUrl == request.streamUrl }) {
                    self.activeSourceIndex = matchIdx
                }
                self.skipSegments = skips
                self.seasons = eps
            } else if let chKey = request.channelKey {
                let channel = store.liveChannels.first(where: { $0.channelKey == chKey })
                if let epgId = channel?.epgChannelId, !epgId.isEmpty {
                    let now = Int64(Date().timeIntervalSince1970 * 1000)
                    await store.loadEpg(for: [epgId], startMs: now - 3_600_000, endMs: now + 14_400_000)
                }
            }
        }
    }

    private static func loadSeasonsIfNeeded(
        mediaType: SlateMediaType,
        itemKey: String,
        store: SlateStore
    ) async -> [SwiftSeason] {
        guard mediaType == .series else { return [] }
        return await store.getEpisodesForSeries(itemKey: itemKey)
    }

    // MARK: - AVAudioSession

    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playback, mode: .moviePlayback, options: [])
            try session.setActive(true)
        } catch {
            // Audio session activation failure should not block UI rendering.
        }
    }

    private func installSystemObservers() {
        removeSystemObservers()

        interruptionObserver = NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { [weak self] notification in
            let typeRaw = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            let optionsRaw = notification.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
            Task { @MainActor [weak self] in
                guard let self, let typeRaw, let type = AVAudioSession.InterruptionType(rawValue: typeRaw) else {
                    return
                }
                switch type {
                case .began:
                    self.saveProgressNow(force: true)
                    self.activeEngine.pause()
                    self.updateIdleTimer()
                    self.updateNowPlaying()
                case .ended:
                    let opts = AVAudioSession.InterruptionOptions(rawValue: optionsRaw)
                    if opts.contains(.shouldResume) && !self.showStillWatching && self.errorMessage == nil {
                        self.activeEngine.play()
                        self.updateIdleTimer()
                        self.updateNowPlaying()
                    }
                @unknown default:
                    break
                }
            }
        }

        routeChangeObserver = NotificationCenter.default.addObserver(
            forName: AVAudioSession.routeChangeNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { [weak self] notification in
            let reasonRaw = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt
            Task { @MainActor [weak self] in
                guard let self, let reasonRaw, let reason = AVAudioSession.RouteChangeReason(rawValue: reasonRaw) else {
                    return
                }
                if reason == .oldDeviceUnavailable {
                    // Pause immediately on headphone unplug.
                    self.saveProgressNow(force: true)
                    self.activeEngine.pause()
                    self.updateIdleTimer()
                    self.updateNowPlaying()
                }
            }
        }
    }

    private func removeSystemObservers() {
        if let interruptionObserver {
            NotificationCenter.default.removeObserver(interruptionObserver)
        }
        interruptionObserver = nil
        if let routeChangeObserver {
            NotificationCenter.default.removeObserver(routeChangeObserver)
        }
        routeChangeObserver = nil
    }

    // MARK: - Now Playing & Remote Commands

    private func installRemoteCommands() {
        guard !remoteTargetsInstalled else { return }
        remoteTargetsInstalled = true
        let center = MPRemoteCommandCenter.shared()

        center.playCommand.isEnabled = true
        center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                if !self.isPlaying {
                    self.togglePlayPause()
                }
            }
            return .success
        }

        center.pauseCommand.isEnabled = true
        center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                if self.isPlaying || self.isBuffering {
                    self.togglePlayPause()
                }
            }
            return .success
        }

        center.togglePlayPauseCommand.isEnabled = true
        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.togglePlayPause()
            }
            return .success
        }

        center.skipForwardCommand.isEnabled = !isLive
        center.skipForwardCommand.preferredIntervals = [10]
        center.skipForwardCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.seekBy(ms: 10_000)
            }
            return .success
        }

        center.skipBackwardCommand.isEnabled = !isLive
        center.skipBackwardCommand.preferredIntervals = [10]
        center.skipBackwardCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.seekBy(ms: -10_000)
            }
            return .success
        }

        center.changePlaybackPositionCommand.isEnabled = !isLive
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let posEvent = event as? MPChangePlaybackPositionCommandEvent else {
                return .commandFailed
            }
            let targetMs = Int64(posEvent.positionTime * 1000.0)
            Task { @MainActor [weak self] in
                self?.seek(toMs: targetMs)
            }
            return .success
        }
    }

    private func removeRemoteCommands() {
        guard remoteTargetsInstalled else { return }
        remoteTargetsInstalled = false
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.removeTarget(nil)
        center.pauseCommand.removeTarget(nil)
        center.togglePlayPauseCommand.removeTarget(nil)
        center.skipForwardCommand.removeTarget(nil)
        center.skipBackwardCommand.removeTarget(nil)
        center.changePlaybackPositionCommand.removeTarget(nil)
    }

    public func updateNowPlaying() {
        guard let req = currentRequest else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: req.title,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(positionMs) / 1000.0,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? Double(playbackRate) : 0.0,
            MPNowPlayingInfoPropertyIsLiveStream: isLive,
        ]
        if !req.subtitle.isEmpty {
            info[MPMediaItemPropertyArtist] = req.subtitle
        }
        if !isLive && durationMs > 0 {
            info[MPMediaItemPropertyPlaybackDuration] = Double(durationMs) / 1000.0
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info

        let center = MPRemoteCommandCenter.shared()
        center.skipForwardCommand.isEnabled = !isLive
        center.skipBackwardCommand.isEnabled = !isLive
        center.changePlaybackPositionCommand.isEnabled = !isLive
    }

    // MARK: - Idle Timer & Timers

    public func updateIdleTimer() {
        let keepAwake = (isPlaying || isBuffering) && errorMessage == nil && !showStillWatching
        UIApplication.shared.isIdleTimerDisabled = keepAwake
    }

    private func startProgressAutoSave() {
        progressTask?.cancel()
        progressTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(15))
                guard let self, !Task.isCancelled else { return }
                if self.isPlaying {
                    self.saveProgressNow(force: false)
                    self.updateNowPlaying()
                }
                self.updateIdleTimer()
            }
        }
    }

    private func saveProgressNow(force: Bool) {
        // No resume position for Drive recordings: it isn't shared between devices
        guard let req = currentRequest, let store, req.mediaType != .liveTv, req.driveFileId == nil else { return }
        let pos = hasEnded && durationMs > 0 ? durationMs : positionMs
        let dur = max(durationMs, req.durationMs)
        guard dur > 0 || pos >= 5_000 else { return }
        if !force && abs(pos - lastPersistedPositionMs) < 3_000 { return }
        lastPersistedPositionMs = pos

        Task {
            await store.saveWatchProgress(
                itemKey: req.itemKey,
                mediaType: req.mediaType,
                title: req.title,
                posterUrl: req.posterUrl,
                positionMs: pos,
                durationMs: dur,
                seasonNum: req.seasonNum,
                episodeNum: req.episodeNum,
                episodeTitle: req.episodeTitle
            )
        }
    }

    private func configureSleepTimer() {
        sleepTask?.cancel()
        sleepTask = nil
        guard sleepOption.rawValue > 0 else { return }
        let minutes = sleepOption.rawValue
        sleepTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(minutes * 60))
            guard let self, !Task.isCancelled else { return }
            self.saveAndClose()
        }
    }

    private func startIdleMonitor() {
        idleMonitorTask?.cancel()
        idleMonitorTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(60))
                guard let self, !Task.isCancelled else { return }
                // Ask "Still watching?" after 3 hours of no touches during continuous playback.
                if self.isPlaying && !self.showStillWatching {
                    let idle = Date().timeIntervalSince(self.lastActivityDate)
                    if idle >= 3 * 3600 {
                        self.saveProgressNow(force: true)
                        self.stillWatchingReleasedStream = true
                        self.showStillWatching = true
                        self.avEngine.stopAndTeardown()
                        self.vlcEngine.stopAndTeardown()
                        self.updateIdleTimer()
                    }
                }
            }
        }
    }
}
