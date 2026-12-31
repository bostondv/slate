import SwiftUI
import UIKit

// MARK: - Player Control Pill Button

/// Control over the picture: icon and label; solid bone-white fill when its sheet is open.
public struct PlayerControlButton: View {
    public let systemImage: String
    public let label: String
    public let picked: Bool
    public let action: () -> Void

    public init(
        systemImage: String,
        label: String,
        picked: Bool = false,
        action: @escaping () -> Void
    ) {
        self.systemImage = systemImage
        self.label = label
        self.picked = picked
        self.action = action
    }

    public var body: some View {
        let ink = picked ? SlateColors.ctaPrimaryInk : SlateColors.inkPrimary
        Button(action: action) {
            HStack(spacing: SlateSpace.s8) {
                Image(systemName: systemImage)
                    .font(.system(size: 16, weight: .semibold))
                Text(label)
                    .font(SlateFont.meta.weight(.bold))
                    .lineLimit(1)
            }
            .foregroundStyle(ink)
            .padding(.horizontal, SlateSpace.s12)
            .frame(minHeight: SlateSize.minTouchTarget)
            .background(
                RoundedRectangle(cornerRadius: SlateRadius.md)
                    .fill(picked ? SlateColors.ctaPrimaryBg : Color.clear)
            )
            .contentShape(RoundedRectangle(cornerRadius: SlateRadius.md))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(picked ? [.isSelected] : [])
    }
}

// MARK: - Transport Button

/// Round transport button: `72pt` for center Play/Pause, `56pt` for Prev / ±10s / Next.
public struct TransportButton: View {
    public let systemImage: String
    public let accessibilityLabel: String
    public let isLarge: Bool
    public let isEnabled: Bool
    public let action: () -> Void

    public init(
        systemImage: String,
        accessibilityLabel: String,
        isLarge: Bool = false,
        isEnabled: Bool = true,
        action: @escaping () -> Void
    ) {
        self.systemImage = systemImage
        self.accessibilityLabel = accessibilityLabel
        self.isLarge = isLarge
        self.isEnabled = isEnabled
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: isLarge ? 36 : 24, weight: .semibold))
                .foregroundStyle(SlateColors.inkPrimary.opacity(isEnabled ? 1.0 : 0.35))
                .frame(width: isLarge ? 72 : 56, height: isLarge ? 72 : 56)
                .background(
                    Circle()
                        .fill(isLarge ? SlateColors.canvas.opacity(0.45) : Color.clear)
                )
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(!isEnabled)
        .accessibilityLabel(accessibilityLabel)
    }
}

// MARK: - VOD Scrub Bar

/// Position, buffered track, and draggable thumb. Seeks only when the drag ends or on tap.
/// Uses tabular numerals for elapsed and remaining timecodes.
public struct ScrubBar: View {
    public let positionMs: Int64
    public let durationMs: Int64
    public let bufferedMs: Int64
    public let onSeek: (Int64) -> Void
    public let onScrubbing: (Bool) -> Void

    @State private var draggedFraction: Double?

    public init(
        positionMs: Int64,
        durationMs: Int64,
        bufferedMs: Int64,
        onSeek: @escaping (Int64) -> Void,
        onScrubbing: @escaping (Bool) -> Void
    ) {
        self.positionMs = positionMs
        self.durationMs = durationMs
        self.bufferedMs = bufferedMs
        self.onSeek = onSeek
        self.onScrubbing = onScrubbing
    }

    public var body: some View {
        let playedFraction: Double = {
            if let draggedFraction { return draggedFraction }
            guard durationMs > 0 else { return 0 }
            return min(max(Double(positionMs) / Double(durationMs), 0), 1)
        }()
        let bufferedFraction: Double = {
            guard durationMs > 0 else { return 0 }
            return min(max(Double(bufferedMs) / Double(durationMs), 0), 1)
        }()
        let shownMs: Int64 = {
            if let draggedFraction, durationMs > 0 {
                return Int64(Double(durationMs) * draggedFraction)
            }
            return positionMs
        }()
        let remainingMs = max(0, durationMs - shownMs)

        HStack(spacing: SlateSpace.s12) {
            Text(SlateTimeFormatter.timecode(ms: shownMs))
                .font(SlateFont.meta.weight(.semibold))
                .foregroundStyle(SlateColors.inkPrimary)
                .frame(minWidth: 44, alignment: .leading)

            GeometryReader { geo in
                let width = max(geo.size.width, 1)
                let thumbSize: CGFloat = draggedFraction != nil ? 22 : 16

                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(SlateColors.inkPrimary.opacity(0.26))
                        .frame(height: 4)

                    Capsule()
                        .fill(SlateColors.inkPrimary.opacity(0.32))
                        .frame(width: width * bufferedFraction, height: 4)

                    Capsule()
                        .fill(SlateColors.inkPrimary)
                        .frame(width: width * playedFraction, height: 4)

                    Circle()
                        .fill(SlateColors.inkPrimary)
                        .frame(width: thumbSize, height: thumbSize)
                        .offset(x: max(0, min(width - thumbSize, width * playedFraction - thumbSize / 2)))
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            if draggedFraction == nil {
                                onScrubbing(true)
                            }
                            draggedFraction = min(max(Double(value.location.x / width), 0), 1)
                        }
                        .onEnded { value in
                            let finalFraction = min(max(Double(value.location.x / width), 0), 1)
                            draggedFraction = nil
                            onScrubbing(false)
                            if durationMs > 0 {
                                onSeek(Int64(Double(durationMs) * finalFraction))
                            }
                        }
                )
            }
            .frame(height: SlateSize.minTouchTarget)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Playback position")
            .accessibilityValue("\(SlateTimeFormatter.timecode(ms: shownMs)) of \(SlateTimeFormatter.timecode(ms: durationMs))")
            .accessibilityAdjustableAction { direction in
                guard durationMs > 0 else { return }
                let delta: Int64 = direction == .increment ? 10_000 : -10_000
                onSeek(min(max(0, positionMs + delta), durationMs))
            }

            Text("−\(SlateTimeFormatter.timecode(ms: remainingMs))")
                .font(SlateFont.meta.weight(.semibold))
                .foregroundStyle(SlateColors.inkPrimary)
                .frame(minWidth: 50, alignment: .trailing)
        }
    }
}

// MARK: - Live TV Timeline

/// Live indicator (`● LIVE`), red progress bar, program title, and start/end times.
public struct TouchLiveTimeline: View {
    public let programTitle: String
    public let startEpochMs: Int64?
    public let endEpochMs: Int64?
    public let progressFraction: Double

    public init(
        programTitle: String,
        startEpochMs: Int64? = nil,
        endEpochMs: Int64? = nil,
        progressFraction: Double
    ) {
        self.programTitle = programTitle
        self.startEpochMs = startEpochMs
        self.endEpochMs = endEpochMs
        self.progressFraction = min(max(progressFraction, 0), 1)
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s6) {
            HStack(spacing: SlateSpace.s8) {
                HStack(spacing: SlateSpace.s4) {
                    Circle()
                        .fill(SlateColors.stateLive)
                        .frame(width: 7, height: 7)
                    Text("LIVE")
                        .font(SlateFont.caption.weight(.bold))
                        .foregroundStyle(SlateColors.stateLive)
                }

                Text(programTitle.isEmpty ? "Live broadcast" : programTitle)
                    .font(SlateFont.meta.weight(.semibold))
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(1)

                Spacer(minLength: SlateSpace.s8)

                if let startEpochMs, let endEpochMs, endEpochMs > startEpochMs {
                    Text("\(SlateTimeFormatter.clock(epochMs: startEpochMs)) – \(SlateTimeFormatter.clock(epochMs: endEpochMs))")
                        .font(SlateFont.caption)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(1)
                }
            }

            TouchProgressStrip(progress: progressFraction, isLive: true, height: 4)
                .clipShape(Capsule())
        }
        .accessibilityElement(children: .combine)
    }
}

// MARK: - Status / Seek Flash Chip

public struct PlayerChip: View {
    public let text: String
    public let showSpinner: Bool

    public init(text: String, showSpinner: Bool = false) {
        self.text = text
        self.showSpinner = showSpinner
    }

    public var body: some View {
        HStack(spacing: SlateSpace.s8) {
            if showSpinner {
                ProgressView()
                    .tint(SlateColors.inkPrimary)
                    .scaleEffect(0.8)
            }
            Text(text)
                .font(SlateFont.meta.weight(.semibold))
                .foregroundStyle(SlateColors.inkPrimary)
                .lineLimit(1)
        }
        .padding(.horizontal, SlateSpace.s14)
        .padding(.vertical, SlateSpace.s8)
        .background(
            RoundedRectangle(cornerRadius: SlateRadius.md)
                .fill(SlateColors.surfaceOverlay)
                .overlay(
                    RoundedRectangle(cornerRadius: SlateRadius.md)
                        .stroke(SlateColors.hairlineCard, lineWidth: SlateSize.hairline)
                )
        )
    }
}

// MARK: - Screen Lock Overlay

/// Full-screen touch blocker with an `80pt` circular padlock and hold-to-unlock progress ring + haptic feedback.
public struct LockOverlay: View {
    public let showHint: Bool
    public let onTapWhileLocked: () -> Void
    public let onUnlock: () -> Void

    @State private var isHolding = false
    @State private var holdProgress: Double = 0
    @State private var holdTask: Task<Void, Never>?

    private let holdDurationSeconds: TimeInterval = 1.0

    public init(
        showHint: Bool,
        onTapWhileLocked: @escaping () -> Void,
        onUnlock: @escaping () -> Void
    ) {
        self.showHint = showHint
        self.onTapWhileLocked = onTapWhileLocked
        self.onUnlock = onUnlock
    }

    public var body: some View {
        ZStack {
            Color.black.opacity(0.001)
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture {
                    onTapWhileLocked()
                }

            if showHint || isHolding {
                VStack(spacing: SlateSpace.s10) {
                    ZStack {
                        Circle()
                            .fill(SlateColors.surfaceOverlay)
                            .frame(width: 80, height: 80)

                        Circle()
                            .stroke(SlateColors.hairlineRail, lineWidth: 4)
                            .frame(width: 72, height: 72)

                        Circle()
                            .trim(from: 0, to: holdProgress)
                            .stroke(SlateColors.inkPrimary, style: StrokeStyle(lineWidth: 4, lineCap: .round))
                            .rotationEffect(.degrees(-90))
                            .frame(width: 72, height: 72)

                        Image(systemName: "lock.fill")
                            .font(.system(size: 28, weight: .semibold))
                            .foregroundStyle(SlateColors.inkPrimary)
                    }
                    .contentShape(Circle())
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { _ in
                                if !isHolding {
                                    startHold()
                                }
                            }
                            .onEnded { _ in
                                cancelHold()
                            }
                    )
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel("Screen locked")
                    .accessibilityHint("Hold to unlock")
                    .accessibilityAddTraits(.isButton)
                    .accessibilityAction(named: "Unlock") {
                        onUnlock()
                    }

                    Text("Hold to unlock")
                        .font(SlateFont.meta.weight(.semibold))
                        .foregroundStyle(SlateColors.inkPrimary)
                        .padding(.horizontal, SlateSpace.s12)
                        .padding(.vertical, SlateSpace.s6)
                        .background(
                            RoundedRectangle(cornerRadius: SlateRadius.md)
                                .fill(SlateColors.surfaceOverlay)
                        )
                }
            }
        }
        .onDisappear {
            cancelHold()
        }
    }

    private func startHold() {
        isHolding = true
        holdProgress = 0
        holdTask?.cancel()
        let startDate = Date()
        holdTask = Task { @MainActor in
            while !Task.isCancelled {
                let elapsed = Date().timeIntervalSince(startDate)
                let fraction = min(max(elapsed / holdDurationSeconds, 0), 1)
                holdProgress = fraction
                if fraction >= 1 {
                    let generator = UIImpactFeedbackGenerator(style: .medium)
                    generator.impactOccurred()
                    isHolding = false
                    holdProgress = 0
                    onUnlock()
                    return
                }
                try? await Task.sleep(for: .milliseconds(16))
            }
        }
    }

    private func cancelHold() {
        holdTask?.cancel()
        holdTask = nil
        isHolding = false
        holdProgress = 0
    }
}

// MARK: - Up Next Card

/// Floating countdown card (`max 340pt`, `#141417` rail background) for series episodes.
public struct UpNextCard: View {
    public let episode: SwiftEpisode
    public let secondsRemaining: Int
    public let onPlayNow: () -> Void
    public let onCancel: () -> Void

    public init(
        episode: SwiftEpisode,
        secondsRemaining: Int,
        onPlayNow: @escaping () -> Void,
        onCancel: @escaping () -> Void
    ) {
        self.episode = episode
        self.secondsRemaining = secondsRemaining
        self.onPlayNow = onPlayNow
        self.onCancel = onCancel
    }

    public var body: some View {
        let epPrefix = (episode.seasonNumber > 0 || episode.episodeNumber > 0)
            ? "S\(episode.seasonNumber) E\(episode.episodeNumber) · "
            : ""

        VStack(alignment: .leading, spacing: SlateSpace.s8) {
            Text("Up next in \(max(0, secondsRemaining))s")
                .font(SlateFont.caption)
                .foregroundStyle(SlateColors.inkSecondary)

            Text("\(epPrefix)\(episode.title)")
                .font(SlateFont.rowTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .lineLimit(2)

            HStack(spacing: SlateSpace.s8) {
                TouchPrimaryButton("Play now", systemImage: "play.fill", action: onPlayNow)
                TouchSecondaryButton("Cancel", action: onCancel)
            }
        }
        .padding(SlateSpace.s14)
        .frame(maxWidth: 340, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: SlateRadius.lg)
                .fill(SlateColors.rail)
                .overlay(
                    RoundedRectangle(cornerRadius: SlateRadius.lg)
                        .stroke(SlateColors.hairlineCard, lineWidth: SlateSize.hairline)
                )
        )
    }
}

// MARK: - Full-Screen Prompt (Error / Still Watching)

public struct PlayerPrompt<Actions: View>: View {
    public let title: String
    public let message: String
    public let seeThrough: Bool
    private let actions: () -> Actions

    public init(
        title: String,
        message: String,
        seeThrough: Bool = false,
        @ViewBuilder actions: @escaping () -> Actions
    ) {
        self.title = title
        self.message = message
        self.seeThrough = seeThrough
        self.actions = actions
    }

    public var body: some View {
        ZStack {
            (seeThrough ? SlateColors.canvas.opacity(0.84) : SlateColors.canvas)
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture {}

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: SlateSpace.s10) {
                    Text(title)
                        .font(SlateFont.pageTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .multilineTextAlignment(.center)

                    Text(message)
                        .font(SlateFont.body)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .multilineTextAlignment(.center)

                    VStack(spacing: SlateSpace.s8) {
                        actions()
                    }
                    .padding(.top, SlateSpace.s10)
                }
                .frame(maxWidth: 420)
                .padding(SlateSpace.s24)
            }
        }
    }
}
