import SwiftUI
import UIKit

/// Native iPhone & iPad player screen with persistent video surface across rotation,
/// inline/split/fullscreen layouts, PiP, AirPlay, VLCKit fallback, skip segments,
/// Up Next countdown, screen lock, sheets, error prompt, and still-watching guard.
///
/// Strictly NO DVR / recording controls.
public struct PlayerContainerView: View {
    public let request: SwiftPlaybackRequest

    @Environment(SlateStore.self) private var store
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var controller = SlatePlayerController()
    @State private var controlsVisible: Bool = true
    @State private var isScrubbing: Bool = false
    @State private var chosenFullscreen: Bool? = nil
    @State private var openPanel: SlatePlayerPanel? = nil
    @State private var selectedSeasonIndex: Int = 0
    @State private var selectedChannelGroupIndex: Int = 0
    @State private var seekFlashSeconds: Int = 0
    @State private var seekFlashNonce: Int = 0
    @State private var autoHideNonce: Int = 0
    @State private var lastStartedRequestId: String = ""

    private let sideListWidth: CGFloat = 372
    private let autoHideSeconds: Double = 4.0

    public init(request: SwiftPlaybackRequest) {
        self.request = request
    }

    public var body: some View {
        GeometryReader { geo in
            let safeInsets = geo.safeAreaInsets
            let isLandscape = geo.size.width > geo.size.height
            let isPhoneClass = min(geo.size.width, geo.size.height) < TouchFormFactor.tabletMinWidth
            let isFullScreen: Bool = {
                if let chosenFullscreen { return chosenFullscreen }
                if isPhoneClass && isLandscape { return true }
                return false
            }()
            let isSplit = !isFullScreen && isLandscape && geo.size.width >= 840
            let isWideSheet = isLandscape && geo.size.width >= TouchFormFactor.tabletMinWidth

            let videoWidth: CGFloat = isSplit ? max(geo.size.width - sideListWidth, 320) : geo.size.width
            let videoHeight: CGFloat = {
                if isFullScreen { return geo.size.height }
                let ideal = videoWidth * 9.0 / 16.0
                let cap = max(geo.size.height - safeInsets.top, 200) * (isSplit ? 0.64 : 0.48)
                return min(ideal, cap)
            }()
            let videoTopPadding: CGFloat = isFullScreen ? 0 : safeInsets.top

            ZStack(alignment: .topLeading) {
                SlateColors.canvas.ignoresSafeArea()

                // 1. SINGLE PERSISTENT VIDEO SURFACE (never recreated on rotation)
                videoSurface(width: videoWidth, height: videoHeight, top: videoTopPadding)
                    .zIndex(1)

                // 2. Gesture hit layer (single tap toggles chrome, double tap left/right skips ±10s)
                if !controller.isLocked && controller.errorMessage == nil && !controller.showStillWatching {
                    videoGestureLayer(width: videoWidth, height: videoHeight, top: videoTopPadding)
                        .zIndex(2)
                }

                // 3. Inline controls + buffering + seek flash + Skip Intro/Credits
                if !isFullScreen {
                    inlineVideoOverlays(width: videoWidth, height: videoHeight, top: videoTopPadding)
                        .zIndex(3)

                    inlineBelowContent(
                        geo: geo,
                        videoWidth: videoWidth,
                        videoTop: videoTopPadding + videoHeight,
                        isSplit: isSplit
                    )
                    .zIndex(2)
                } else {
                    fullscreenOverlays(geo: geo, safeInsets: safeInsets)
                        .zIndex(3)
                }

                // 4. Floating Up Next countdown card
                if controller.shouldShowUpNext,
                   let next = controller.nextEpisode,
                   openPanel == nil,
                   !controller.isLocked {
                    VStack {
                        Spacer()
                        HStack {
                            Spacer()
                            UpNextCard(
                                episode: next,
                                secondsRemaining: controller.upNextCountdownSeconds,
                                onPlayNow: { controller.playEpisode(next) },
                                onCancel: { controller.cancelUpNext() }
                            )
                        }
                    }
                    .padding(.horizontal, SlateSpace.s16)
                    .padding(.bottom, (isFullScreen && controlsVisible) ? 136 : max(safeInsets.bottom, SlateSpace.s16))
                    .zIndex(10)
                }

                // 5. Sheets (bottom sheet on phone, 340pt trailing panel on wide landscape)
                if let panel = openPanel, !controller.isLocked {
                    sheetView(for: panel, isSidePanel: isWideSheet)
                        .padding(.top, isWideSheet ? safeInsets.top : 0)
                        .zIndex(20)
                }

                // 6. Error prompt ("Can't play this")
                if let error = controller.errorMessage, openPanel == nil, !controller.showStillWatching {
                    PlayerPrompt(
                        title: "Can't play this",
                        message: error,
                        seeThrough: false
                    ) {
                        TouchPrimaryButton("Try again", systemImage: "arrow.clockwise", fullWidth: true) {
                            controller.retry()
                        }

                        if controller.activeEngineKind == .avPlayer {
                            TouchSecondaryButton(
                                VLCKitFallbackEngine.isAvailable ? "Switch to VLCKit" : "VLCKit (not linked)",
                                systemImage: "cpu",
                                isEnabled: VLCKitFallbackEngine.isAvailable,
                                fullWidth: true
                            ) {
                                controller.switchEngine(to: .vlcKit)
                            }
                        } else if controller.currentRequest?.driveFileId == nil {
                            TouchSecondaryButton("Switch to AVPlayer", systemImage: "cpu", fullWidth: true) {
                                controller.switchEngine(to: .avPlayer)
                            }
                        }

                        if controller.sources.count > 1 {
                            TouchSecondaryButton("Switch source", systemImage: "slider.horizontal.3", fullWidth: true) {
                                openPanel = .settings
                            }
                        }

                        TouchSecondaryButton("Close", systemImage: "xmark", fullWidth: true) {
                            closePlayer()
                        }
                    }
                    .zIndex(30)
                }

                // 7. "Still watching?" prompt
                if controller.showStillWatching {
                    PlayerPrompt(
                        title: "Still watching?",
                        message: controller.currentRequest?.title ?? request.title,
                        seeThrough: !controller.stillWatchingReleasedStream
                    ) {
                        TouchPrimaryButton("Keep watching", systemImage: "play.fill", fullWidth: true) {
                            controller.keepWatching()
                        }
                        TouchSecondaryButton("Stop", systemImage: "xmark", fullWidth: true) {
                            closePlayer()
                        }
                    }
                    .zIndex(31)
                }

                // 8. Screen lock overlay
                if controller.isLocked {
                    LockOverlay(
                        showHint: controller.showLockHint,
                        onTapWhileLocked: { controller.tapWhileLocked() },
                        onUnlock: {
                            controller.unlockScreen()
                            bumpAutoHide()
                        }
                    )
                    .zIndex(40)
                }
            }
        }
        .statusBarHidden(chosenFullscreen == true)
        .task(id: request.id) {
            if lastStartedRequestId != request.id {
                lastStartedRequestId = request.id
                controlsVisible = true
                openPanel = nil
                controller.play(request: request, store: store)
                syncSeasonIndex()
                bumpAutoHide()
            }
        }
        .task(id: autoHideKey) {
            guard controlsVisible,
                  controller.isPlaying,
                  openPanel == nil,
                  !isScrubbing,
                  controller.errorMessage == nil,
                  !controller.showStillWatching else {
                return
            }
            try? await Task.sleep(for: .seconds(autoHideSeconds))
            guard !Task.isCancelled else { return }
            if reduceMotion {
                controlsVisible = false
            } else {
                withAnimation(.easeOut(duration: 0.2)) {
                    controlsVisible = false
                }
            }
        }
        .task(id: seekFlashNonce) {
            guard seekFlashSeconds != 0 else { return }
            try? await Task.sleep(for: .milliseconds(1400))
            guard !Task.isCancelled else { return }
            seekFlashSeconds = 0
        }
        .onChange(of: controller.seasons.count) { _, _ in
            syncSeasonIndex()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background && !store.autoPiP {
                controller.pauseForBackground()
            } else if phase == .active {
                controller.recordUserActivity()
                controller.updateIdleTimer()
            }
        }
        .onDisappear {
            controller.stopAndTeardown()
        }
    }

    private var autoHideKey: String {
        "\(controlsVisible)-\(controller.isPlaying)-\(openPanel?.rawValue ?? "none")-\(isScrubbing)-\(autoHideNonce)"
    }

    // MARK: - Video Surface

    private func videoSurface(width: CGFloat, height: CGFloat, top: CGFloat) -> some View {
        ZStack {
            Color.black
            if controller.activeEngineKind == .vlcKit {
                VLCVideoView(engine: controller.vlcEngine)
            } else {
                PersistentAVPlayerView(
                    engine: controller.avEngine,
                    aspectMode: controller.aspectMode,
                    autoPiP: store.autoPiP
                )
            }
        }
        .frame(width: width, height: height)
        .clipped()
        .offset(y: top)
    }

    // MARK: - Gesture Layer (Single tap toggles chrome, double tap skips ±10s)

    private func videoGestureLayer(width: CGFloat, height: CGFloat, top: CGFloat) -> some View {
        HStack(spacing: 0) {
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture(count: 2) {
                    if !controller.isLive {
                        skipBy(-10)
                    } else {
                        toggleControls()
                    }
                }
                .onTapGesture(count: 1) {
                    toggleControls()
                }

            Color.clear
                .contentShape(Rectangle())
                .onTapGesture(count: 2) {
                    if !controller.isLive {
                        skipBy(10)
                    } else {
                        toggleControls()
                    }
                }
                .onTapGesture(count: 1) {
                    toggleControls()
                }
        }
        .frame(width: width, height: height)
        .offset(y: top)
    }

    // MARK: - Inline Video Overlays

    private func inlineVideoOverlays(width: CGFloat, height: CGFloat, top: CGFloat) -> some View {
        ZStack {
            if controlsVisible && !controller.isLocked && controller.errorMessage == nil && !controller.showStillWatching {
                Color.black.opacity(0.45)
                    .allowsHitTesting(false)

                // Top bar: Close + AirPlay + PiP
                VStack {
                    HStack {
                        TouchIconButton(
                            systemImage: "chevron.down",
                            accessibilityLabel: "Close player",
                            action: closePlayer
                        )
                        Spacer()
                        if controller.isPiPPossible {
                            TouchIconButton(
                                systemImage: "pip.enter",
                                accessibilityLabel: "Picture in Picture",
                                action: { controller.startPictureInPicture() }
                            )
                        }
                        AirPlayRoutePicker()
                            .frame(width: SlateSize.minTouchTarget, height: SlateSize.minTouchTarget)
                    }
                    .padding(.horizontal, SlateSpace.s4)
                    Spacer()
                }

                // Center transport row
                transportRow(isFullScreen: false)

                // Bottom-right quick actions: Subtitles + Fullscreen
                VStack {
                    Spacer()
                    HStack {
                        Spacer()
                        if !controller.isLive || !controller.subtitleTracks.isEmpty {
                            TouchIconButton(
                                systemImage: "captions.bubble",
                                accessibilityLabel: "Subtitles",
                                action: { openPanel = .subtitles }
                            )
                        }
                        TouchIconButton(
                            systemImage: "arrow.up.left.and.arrow.down.right",
                            accessibilityLabel: "Full screen",
                            action: { enterFullscreen() }
                        )
                    }
                    .padding(.horizontal, SlateSpace.s4)
                }
            }

            if controller.isBuffering && controller.errorMessage == nil && !controller.showStillWatching {
                PlayerChip(text: "Loading…", showSpinner: true)
                    .offset(y: controlsVisible ? -height * 0.34 : 0)
                    .allowsHitTesting(false)
            }

            if seekFlashSeconds != 0 {
                VStack {
                    Spacer()
                    PlayerChip(text: SlateTimeFormatter.seekFlash(seconds: seekFlashSeconds))
                        .padding(.bottom, SlateSpace.s12)
                }
                .allowsHitTesting(false)
            }

            if let skip = controller.activeSkipSegment,
               !controller.isLocked,
               controller.errorMessage == nil,
               !controller.showStillWatching,
               openPanel == nil {
                VStack {
                    Spacer()
                    HStack {
                        Spacer()
                        TouchPrimaryButton(skip.label, systemImage: "forward.fill") {
                            controller.dismissSkipSegment(skip)
                        }
                    }
                    .padding(.trailing, SlateSpace.s12)
                    .padding(.bottom, controlsVisible ? SlateSpace.s48 : SlateSpace.s12)
                }
            }
        }
        .frame(width: width, height: height)
        .offset(y: top)
    }

    // MARK: - Inline Below Video (Header, Timeline, Actions, List)

    private func inlineBelowContent(
        geo: GeometryProxy,
        videoWidth: CGFloat,
        videoTop: CGFloat,
        isSplit: Bool
    ) -> some View {
        let bottomInset = geo.safeAreaInsets.bottom

        return ZStack(alignment: .topLeading) {
            if isSplit {
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(alignment: .leading, spacing: 0) {
                        watchHeader(showClock: controller.isLive)
                        timelineBar(horizontalPadding: SlateSpace.s20)
                        inlineActionStrip
                    }
                    .padding(.bottom, bottomInset + SlateSpace.s16)
                }
                .frame(width: videoWidth, height: max(geo.size.height - videoTop, 0))
                .offset(y: videoTop)

                // Trailing 372pt side list for wide landscape
                VStack(spacing: 0) {
                    sideListTabs
                    ScrollView(.vertical, showsIndicators: false) {
                        sideListRows
                            .padding(.bottom, bottomInset + SlateSpace.s20)
                    }
                }
                .frame(width: sideListWidth, height: geo.size.height)
                .padding(.top, geo.safeAreaInsets.top)
                .background(SlateColors.rail)
                .offset(x: geo.size.width - sideListWidth)
            } else {
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(alignment: .leading, spacing: 0) {
                        watchHeader(showClock: false)
                        timelineBar(horizontalPadding: SlateSpace.s16)
                        inlineActionStrip
                        Rectangle()
                            .fill(SlateColors.hairlineSubtle)
                            .frame(height: SlateSize.hairline)
                            .padding(.top, SlateSpace.s4)
                        sideListTabs
                        sideListRows
                    }
                    .padding(.bottom, bottomInset + SlateSpace.s24)
                }
                .frame(width: geo.size.width, height: max(geo.size.height - videoTop, 0))
                .offset(y: videoTop)
            }
        }
    }

    // MARK: - Fullscreen Overlays

    private func fullscreenOverlays(geo: GeometryProxy, safeInsets: EdgeInsets) -> some View {
        let showChrome = controlsVisible && !controller.isLocked && controller.errorMessage == nil && !controller.showStillWatching

        return ZStack {
            if showChrome {
                LinearGradient(
                    stops: [
                        .init(color: SlateColors.canvas.opacity(0.86), location: 0.0),
                        .init(color: .clear, location: 0.30),
                        .init(color: .clear, location: 0.56),
                        .init(color: SlateColors.canvas.opacity(0.92), location: 1.0),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .ignoresSafeArea()
                .allowsHitTesting(false)

                VStack {
                    // Top header row
                    HStack(spacing: SlateSpace.s8) {
                        TouchIconButton(
                            systemImage: "chevron.left",
                            accessibilityLabel: "Back",
                            action: handleBackAction
                        )

                        VStack(alignment: .leading, spacing: SlateSpace.s2) {
                            Text(displayTitle)
                                .font(SlateFont.pageTitle)
                                .foregroundStyle(SlateColors.inkPrimary)
                                .lineLimit(1)
                                .accessibilityAddTraits(.isHeader)

                            if !displaySubtitle.isEmpty {
                                Text(displaySubtitle)
                                    .font(SlateFont.meta)
                                    .foregroundStyle(SlateColors.inkSecondary)
                                    .lineLimit(1)
                            }
                        }

                        Spacer(minLength: SlateSpace.s8)

                        if controller.isPiPPossible {
                            TouchIconButton(
                                systemImage: "pip.enter",
                                accessibilityLabel: "Picture in Picture",
                                action: { controller.startPictureInPicture() }
                            )
                        }

                        AirPlayRoutePicker()
                            .frame(width: SlateSize.minTouchTarget, height: SlateSize.minTouchTarget)

                        TouchIconButton(
                            systemImage: "lock",
                            accessibilityLabel: "Lock screen",
                            action: {
                                openPanel = nil
                                controller.lockScreen()
                            }
                        )

                        TouchIconButton(
                            systemImage: "arrow.down.right.and.arrow.up.left",
                            accessibilityLabel: "Exit full screen",
                            action: { exitFullscreen() }
                        )
                    }
                    .padding(.top, max(safeInsets.top, SlateSpace.s8))
                    .padding(.horizontal, max(safeInsets.leading, SlateSpace.s16))

                    Spacer()

                    // Center transport
                    transportRow(isFullScreen: true)

                    Spacer()

                    // Bottom timeline + control strip
                    VStack(spacing: SlateSpace.s4) {
                        timelineBar(horizontalPadding: 0)

                        HStack(spacing: SlateSpace.s4) {
                            if !controller.isLive {
                                PlayerControlButton(systemImage: "arrow.counterclockwise", label: "Start over") {
                                    controller.startOver()
                                    bumpAutoHide()
                                }
                            } else if controller.currentChannel != nil {
                                PlayerControlButton(
                                    systemImage: controller.isFavoriteChannel ? "star.fill" : "star",
                                    label: "Favorite"
                                ) {
                                    controller.toggleFavoriteChannel()
                                }
                                if let last = controller.lastChannel {
                                    PlayerControlButton(systemImage: "arrow.uturn.backward", label: "Last") {
                                        controller.playLiveChannel(last)
                                    }
                                }
                            }

                            Spacer(minLength: SlateSpace.s8)

                            if controller.isLive {
                                PlayerControlButton(
                                    systemImage: "tv",
                                    label: "Channels",
                                    picked: openPanel == .channels
                                ) {
                                    openPanel = .channels
                                }
                            } else if !controller.seasons.isEmpty {
                                PlayerControlButton(
                                    systemImage: "list.bullet.rectangle",
                                    label: "Episodes",
                                    picked: openPanel == .episodes
                                ) {
                                    openPanel = .episodes
                                }
                            }

                            if !controller.isLive || !controller.subtitleTracks.isEmpty {
                                PlayerControlButton(
                                    systemImage: "captions.bubble",
                                    label: "Subtitles",
                                    picked: openPanel == .subtitles
                                ) {
                                    openPanel = .subtitles
                                }
                            }

                            if !controller.audioTracks.isEmpty {
                                PlayerControlButton(
                                    systemImage: "waveform",
                                    label: "Audio",
                                    picked: openPanel == .audio
                                ) {
                                    openPanel = .audio
                                }
                            }

                            PlayerControlButton(
                                systemImage: "slider.horizontal.3",
                                label: "Settings",
                                picked: openPanel == .settings
                            ) {
                                openPanel = .settings
                            }
                        }
                    }
                    .padding(.horizontal, max(safeInsets.leading, SlateSpace.s16))
                    .padding(.bottom, max(safeInsets.bottom, SlateSpace.s10))
                }
            }

            if controller.isBuffering && controller.errorMessage == nil && !controller.showStillWatching {
                VStack {
                    PlayerChip(text: "Loading…", showSpinner: true)
                        .padding(.top, max(safeInsets.top, SlateSpace.s12) + 56)
                    Spacer()
                }
                .allowsHitTesting(false)
            }

            if seekFlashSeconds != 0 {
                VStack {
                    Spacer()
                    PlayerChip(text: SlateTimeFormatter.seekFlash(seconds: seekFlashSeconds))
                        .padding(.bottom, showChrome ? 148 : max(safeInsets.bottom, SlateSpace.s24))
                }
                .allowsHitTesting(false)
            }

            if let skip = controller.activeSkipSegment,
               !controller.isLocked,
               controller.errorMessage == nil,
               !controller.showStillWatching,
               openPanel == nil {
                VStack {
                    Spacer()
                    HStack {
                        Spacer()
                        TouchPrimaryButton(skip.label, systemImage: "forward.fill") {
                            controller.dismissSkipSegment(skip)
                        }
                    }
                    .padding(.trailing, max(safeInsets.trailing, SlateSpace.s20))
                    .padding(.bottom, showChrome ? 148 : max(safeInsets.bottom, SlateSpace.s24))
                }
            }
        }
        .frame(width: geo.size.width, height: geo.size.height)
    }

    // MARK: - Transport Row

    private func transportRow(isFullScreen: Bool) -> some View {
        let gap: CGFloat = isFullScreen ? SlateSpace.s28 : SlateSpace.s8
        return HStack(spacing: gap) {
            if controller.isLive {
                TransportButton(
                    systemImage: "backward.end.fill",
                    accessibilityLabel: "Previous channel",
                    isEnabled: adjacentChannel(offset: -1) != nil
                ) {
                    if let prev = adjacentChannel(offset: -1) {
                        controller.playLiveChannel(prev)
                    }
                }
            } else if let prev = controller.previousEpisode {
                TransportButton(
                    systemImage: "backward.end.fill",
                    accessibilityLabel: "Previous episode"
                ) {
                    controller.playEpisode(prev)
                }
            }

            if !controller.isLive {
                TransportButton(
                    systemImage: "gobackward.10",
                    accessibilityLabel: "Back 10 seconds"
                ) {
                    skipBy(-10)
                }
            }

            TransportButton(
                systemImage: (controller.isPlaying || controller.isBuffering) ? "pause.fill" : "play.fill",
                accessibilityLabel: (controller.isPlaying || controller.isBuffering) ? "Pause" : "Play",
                isLarge: true
            ) {
                controller.togglePlayPause()
                bumpAutoHide()
            }

            if !controller.isLive {
                TransportButton(
                    systemImage: "goforward.10",
                    accessibilityLabel: "Forward 10 seconds"
                ) {
                    skipBy(10)
                }
            }

            if controller.isLive {
                TransportButton(
                    systemImage: "forward.end.fill",
                    accessibilityLabel: "Next channel",
                    isEnabled: adjacentChannel(offset: 1) != nil
                ) {
                    if let next = adjacentChannel(offset: 1) {
                        controller.playLiveChannel(next)
                    }
                }
            } else if let next = controller.nextEpisode {
                TransportButton(
                    systemImage: "forward.end.fill",
                    accessibilityLabel: "Next episode"
                ) {
                    controller.playEpisode(next)
                }
            }
        }
    }

    // MARK: - Header & Timeline

    private func watchHeader(showClock: Bool) -> some View {
        HStack(spacing: SlateSpace.s14) {
            if let ch = controller.currentChannel {
                TouchChannelLogo(url: ch.logoURL, name: ch.name, size: 52)
            }

            VStack(alignment: .leading, spacing: SlateSpace.s2) {
                Text(displayTitle)
                    .font(SlateFont.pageTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(2)
                    .accessibilityAddTraits(.isHeader)

                if !displaySubtitle.isEmpty || controller.isLive {
                    HStack(spacing: SlateSpace.s6) {
                        if !displaySubtitle.isEmpty {
                            Text(displaySubtitle)
                                .font(SlateFont.body)
                                .foregroundStyle(SlateColors.inkSecondary)
                                .lineLimit(1)
                        }
                        if controller.isLive {
                            if !displaySubtitle.isEmpty {
                                Text("·")
                                    .foregroundStyle(SlateColors.inkMuted)
                            }
                            HStack(spacing: SlateSpace.s4) {
                                Circle()
                                    .fill(SlateColors.stateLive)
                                    .frame(width: 6, height: 6)
                                Text("LIVE")
                                    .font(SlateFont.caption.weight(.bold))
                                    .foregroundStyle(SlateColors.stateLive)
                            }
                        }
                    }
                }
            }

            Spacer(minLength: SlateSpace.s8)

            if showClock {
                Text(SlateTimeFormatter.clock(epochMs: Int64(Date().timeIntervalSince1970 * 1000)))
                    .font(SlateFont.section)
                    .foregroundStyle(SlateColors.inkPrimary)
            }
        }
        .padding(.horizontal, SlateSpace.s16)
        .padding(.vertical, SlateSpace.s14)
    }

    @ViewBuilder
    private func timelineBar(horizontalPadding: CGFloat) -> some View {
        if controller.isLive {
            let now = Int64(Date().timeIntervalSince1970 * 1000)
            let epgId = controller.currentChannel?.epgChannelId ?? ""
            let currentProgram = store.epgByChannel[epgId]?.first { $0.startEpochMs <= now && $0.endEpochMs > now }
            let progress: Double = {
                if let p = currentProgram, p.endEpochMs > p.startEpochMs {
                    return Double(now - p.startEpochMs) / Double(p.endEpochMs - p.startEpochMs)
                }
                return controller.currentChannel?.progressFraction ?? 0
            }()
            TouchLiveTimeline(
                programTitle: currentProgram?.title ?? controller.currentChannel?.nowTitle ?? "",
                startEpochMs: currentProgram?.startEpochMs,
                endEpochMs: currentProgram?.endEpochMs,
                progressFraction: progress
            )
            .padding(.horizontal, horizontalPadding)
            .padding(.vertical, SlateSpace.s6)
        } else {
            ScrubBar(
                positionMs: controller.positionMs,
                durationMs: max(controller.durationMs, controller.currentRequest?.durationMs ?? 0),
                bufferedMs: controller.bufferedMs,
                onSeek: { ms in
                    controller.seek(toMs: ms)
                    bumpAutoHide()
                },
                onScrubbing: { scrubbing in
                    isScrubbing = scrubbing
                    if !scrubbing { bumpAutoHide() }
                }
            )
            .padding(.horizontal, horizontalPadding)
        }
    }

    private var inlineActionStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: SlateSpace.s4) {
                if !controller.isLive {
                    inlineAction(systemImage: "arrow.counterclockwise", label: "Start over") {
                        controller.startOver()
                    }
                } else {
                    if controller.currentChannel != nil {
                        inlineAction(
                            systemImage: controller.isFavoriteChannel ? "star.fill" : "star",
                            label: "Favorite"
                        ) {
                            controller.toggleFavoriteChannel()
                        }
                    }
                    if let last = controller.lastChannel {
                        inlineAction(systemImage: "arrow.uturn.backward", label: "Last") {
                            controller.playLiveChannel(last)
                        }
                    }
                }

                if !controller.isLive || !controller.subtitleTracks.isEmpty {
                    inlineAction(systemImage: "captions.bubble", label: "Subtitles") {
                        openPanel = .subtitles
                    }
                }

                if !controller.audioTracks.isEmpty {
                    inlineAction(systemImage: "waveform", label: "Audio") {
                        openPanel = .audio
                    }
                }

                inlineAction(systemImage: "slider.horizontal.3", label: "Settings") {
                    openPanel = .settings
                }

                inlineAction(systemImage: "lock", label: "Lock") {
                    openPanel = nil
                    controller.lockScreen()
                }
            }
            .padding(.horizontal, SlateSpace.s12)
            .padding(.vertical, SlateSpace.s6)
        }
    }

    private func inlineAction(systemImage: String, label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: SlateSpace.s4) {
                Image(systemName: systemImage)
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(SlateColors.inkPrimary)
                Text(label)
                    .font(SlateFont.caption)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .lineLimit(1)
            }
            .frame(minWidth: 64, minHeight: SlateSize.minTouchTarget)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    // MARK: - Side List / Inline List (Channels for Live, Episodes for Series)

    private var channelGroupLabels: [String] {
        var labels = ["Favorites", "All"]
        labels.append(contentsOf: store.liveCategories.prefix(12).map(\.name))
        return labels
    }

    private func channelsForGroup(index: Int) -> [SwiftLiveChannel] {
        if index == 0 {
            return store.liveChannels.filter(\.isFavorite)
        }
        if index == 1 {
            return store.liveChannels
        }
        let catIndex = index - 2
        if store.liveCategories.indices.contains(catIndex) {
            let catId = store.liveCategories[catIndex].categoryId
            return store.liveChannels.filter { $0.categoryId == catId }
        }
        return store.liveChannels
    }

    @ViewBuilder
    private var sideListTabs: some View {
        if controller.isLive {
            TouchTabStrip(
                tabs: channelGroupLabels,
                selectedIndex: min(selectedChannelGroupIndex, max(channelGroupLabels.count - 1, 0)),
                useRgbBar: false
            ) { idx in
                selectedChannelGroupIndex = idx
            }
        } else if controller.isSeries && !controller.seasons.isEmpty {
            let sortedSeasons = controller.seasons.sorted { $0.seasonNumber < $1.seasonNumber }
            TouchTabStrip(
                tabs: sortedSeasons.map { "Season \($0.seasonNumber)" },
                selectedIndex: min(selectedSeasonIndex, max(sortedSeasons.count - 1, 0)),
                useRgbBar: false
            ) { idx in
                selectedSeasonIndex = idx
            }
        }
    }

    @ViewBuilder
    private var sideListRows: some View {
        if controller.isLive {
            PlayerChannelsListView(
                channels: channelsForGroup(index: selectedChannelGroupIndex),
                currentChannelKey: controller.currentChannel?.channelKey
            ) { channel in
                controller.playLiveChannel(channel)
            }
        } else if controller.isSeries && !controller.seasons.isEmpty {
            let sortedSeasons = controller.seasons.sorted { $0.seasonNumber < $1.seasonNumber }
            let clamped = min(selectedSeasonIndex, max(sortedSeasons.count - 1, 0))
            let req = controller.currentRequest ?? request
            PlayerEpisodesListView(
                episodes: sortedSeasons[clamped].episodes,
                currentSeason: req.seasonNum,
                currentEpisode: req.episodeNum
            ) { episode in
                controller.playEpisode(episode)
            }
        }
    }

    // MARK: - Sheets

    @ViewBuilder
    private func sheetView(for panel: SlatePlayerPanel, isSidePanel: Bool) -> some View {
        switch panel {
        case .channels:
            PlayerSheetContainer(
                title: panel.title,
                isSidePanel: isSidePanel,
                onClose: { openPanel = nil },
                headerExtras: {
                    TouchTabStrip(
                        tabs: channelGroupLabels,
                        selectedIndex: min(selectedChannelGroupIndex, max(channelGroupLabels.count - 1, 0)),
                        useRgbBar: false
                    ) { idx in
                        selectedChannelGroupIndex = idx
                    }
                }
            ) {
                ScrollView(.vertical, showsIndicators: false) {
                    PlayerChannelsListView(
                        channels: channelsForGroup(index: selectedChannelGroupIndex),
                        currentChannelKey: controller.currentChannel?.channelKey
                    ) { channel in
                        openPanel = nil
                        controller.playLiveChannel(channel)
                    }
                }
            }

        case .episodes:
            let sortedSeasons = controller.seasons.sorted { $0.seasonNumber < $1.seasonNumber }
            let clamped = min(selectedSeasonIndex, max(sortedSeasons.count - 1, 0))
            let req = controller.currentRequest ?? request
            PlayerSheetContainer(
                title: panel.title,
                isSidePanel: isSidePanel,
                onClose: { openPanel = nil },
                headerExtras: {
                    if !sortedSeasons.isEmpty {
                        TouchTabStrip(
                            tabs: sortedSeasons.map { "Season \($0.seasonNumber)" },
                            selectedIndex: clamped,
                            useRgbBar: false
                        ) { idx in
                            selectedSeasonIndex = idx
                        }
                    }
                }
            ) {
                ScrollView(.vertical, showsIndicators: false) {
                    PlayerEpisodesListView(
                        episodes: sortedSeasons.isEmpty ? [] : sortedSeasons[clamped].episodes,
                        currentSeason: req.seasonNum,
                        currentEpisode: req.episodeNum
                    ) { episode in
                        openPanel = nil
                        controller.playEpisode(episode)
                    }
                }
            }

        case .subtitles:
            PlayerSheetContainer(
                title: panel.title,
                isSidePanel: isSidePanel,
                onClose: { openPanel = nil }
            ) {
                PlayerSubtitlesSheetContent(controller: controller)
            }

        case .audio:
            PlayerSheetContainer(
                title: panel.title,
                isSidePanel: isSidePanel,
                onClose: { openPanel = nil }
            ) {
                PlayerAudioSheetContent(controller: controller)
            }

        case .settings:
            PlayerSheetContainer(
                title: panel.title,
                isSidePanel: isSidePanel,
                onClose: { openPanel = nil }
            ) {
                PlayerSettingsSheetContent(controller: controller)
            }
        }
    }

    // MARK: - Helpers

    private var displayTitle: String {
        let req = controller.currentRequest ?? request
        if controller.isLive {
            return controller.currentChannel?.nowTitle.isEmpty == false
                ? (controller.currentChannel?.nowTitle ?? req.title)
                : req.title
        }
        if controller.isSeries, let ep = controller.currentEpisode {
            return ep.title
        }
        return req.title
    }

    private var displaySubtitle: String {
        let req = controller.currentRequest ?? request
        var parts: [String] = []
        if controller.isSeries {
            parts.append("\(req.title) · S\(req.seasonNum) E\(req.episodeNum)")
        } else if controller.isLive, let ch = controller.currentChannel {
            let chPrefix = ch.channelNum > 0 ? "\(ch.channelNum) \(ch.name)" : ch.name
            parts.append(chPrefix)
        } else if !req.subtitle.isEmpty {
            parts.append(req.subtitle)
        }
        if req.isOffline {
            parts.append("Offline")
        }
        if controller.activeEngineKind == .vlcKit {
            parts.append("VLCKit")
        }
        return parts.joined(separator: " · ")
    }

    private func toggleControls() {
        controller.recordUserActivity()
        if reduceMotion {
            controlsVisible.toggle()
        } else {
            withAnimation(.easeInOut(duration: 0.18)) {
                controlsVisible.toggle()
            }
        }
        if controlsVisible {
            bumpAutoHide()
        }
    }

    private func bumpAutoHide() {
        autoHideNonce &+= 1
    }

    private func skipBy(_ seconds: Int) {
        controller.seekBy(ms: Int64(seconds) * 1000)
        if (seekFlashSeconds > 0 && seconds > 0) || (seekFlashSeconds < 0 && seconds < 0) {
            seekFlashSeconds += seconds
        } else {
            seekFlashSeconds = seconds
        }
        seekFlashNonce &+= 1
        bumpAutoHide()
    }

    private func adjacentChannel(offset: Int) -> SwiftLiveChannel? {
        guard let current = controller.currentChannel else { return nil }
        let list = store.liveChannels
        guard let idx = list.firstIndex(where: { $0.channelKey == current.channelKey }) else { return nil }
        let nextIdx = idx + offset
        guard list.indices.contains(nextIdx) else { return nil }
        return list[nextIdx]
    }

    private func syncSeasonIndex() {
        let sorted = controller.seasons.sorted { $0.seasonNumber < $1.seasonNumber }
        let req = controller.currentRequest ?? request
        if let idx = sorted.firstIndex(where: { $0.seasonNumber == req.seasonNum }) {
            selectedSeasonIndex = idx
        }
    }

    private func enterFullscreen() {
        chosenFullscreen = true
        if UIDevice.current.userInterfaceIdiom == .phone {
            requestOrientation(.landscape)
        }
        bumpAutoHide()
    }

    private func exitFullscreen() {
        chosenFullscreen = false
        if UIDevice.current.userInterfaceIdiom == .phone {
            requestOrientation(.portrait)
        }
        bumpAutoHide()
    }

    private func handleBackAction() {
        if openPanel != nil {
            openPanel = nil
        } else if chosenFullscreen == true {
            exitFullscreen()
        } else {
            closePlayer()
        }
    }

    private func closePlayer() {
        if UIDevice.current.userInterfaceIdiom == .phone && chosenFullscreen == true {
            requestOrientation(.portrait)
        }
        controller.saveAndClose()
    }

    private func requestOrientation(_ mask: UIInterfaceOrientationMask) {
        guard let scene = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .first else {
            return
        }
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask))
    }
}
