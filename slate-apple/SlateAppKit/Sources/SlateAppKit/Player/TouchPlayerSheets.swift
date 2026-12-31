import SwiftUI

// MARK: - Sheet Shell (Bottom Sheet on Phone / 340pt Trailing Panel on Wide Landscape)

public struct PlayerSheetContainer<HeaderExtras: View, Content: View>: View {
    public let title: String
    public let isSidePanel: Bool
    public let onClose: () -> Void
    private let headerExtras: () -> HeaderExtras
    private let content: () -> Content

    public init(
        title: String,
        isSidePanel: Bool,
        onClose: @escaping () -> Void,
        @ViewBuilder headerExtras: @escaping () -> HeaderExtras,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.title = title
        self.isSidePanel = isSidePanel
        self.onClose = onClose
        self.headerExtras = headerExtras
        self.content = content
    }

    public var body: some View {
        GeometryReader { geo in
            ZStack(alignment: isSidePanel ? .trailing : .bottom) {
                Color.black.opacity(0.42)
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture(perform: onClose)

                VStack(spacing: 0) {
                    HStack(spacing: SlateSpace.s8) {
                        Text(title)
                            .font(SlateFont.section)
                            .foregroundStyle(SlateColors.inkPrimary)
                            .lineLimit(1)
                            .padding(.leading, SlateSpace.s16)
                            .accessibilityAddTraits(.isHeader)

                        Spacer(minLength: SlateSpace.s8)

                        TouchIconButton(
                            systemImage: "xmark",
                            accessibilityLabel: "Close",
                            action: onClose
                        )
                    }
                    .padding(.top, SlateSpace.s8)
                    .padding(.trailing, SlateSpace.s4)

                    headerExtras()

                    Rectangle()
                        .fill(SlateColors.hairlineSubtle)
                        .frame(height: SlateSize.hairline)

                    content()
                        .frame(maxWidth: .infinity, maxHeight: isSidePanel ? .infinity : nil)
                }
                .frame(
                    width: isSidePanel ? min(340, geo.size.width * 0.6) : geo.size.width,
                    height: isSidePanel ? geo.size.height : nil
                )
                .frame(maxHeight: isSidePanel ? geo.size.height : geo.size.height * 0.75)
                .background(
                    RoundedRectangle(cornerRadius: isSidePanel ? SlateRadius.md : SlateRadius.xl)
                        .fill(SlateColors.rail)
                )
                .clipShape(RoundedRectangle(cornerRadius: isSidePanel ? SlateRadius.md : SlateRadius.xl))
                .contentShape(Rectangle())
                .onTapGesture {}
            }
        }
    }
}

public extension PlayerSheetContainer where HeaderExtras == EmptyView {
    init(
        title: String,
        isSidePanel: Bool,
        onClose: @escaping () -> Void,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.init(
            title: title,
            isSidePanel: isSidePanel,
            onClose: onClose,
            headerExtras: { EmptyView() },
            content: content
        )
    }
}

// MARK: - Sheet Choice Row

public struct PlayerSheetChoiceRow: View {
    public let label: String
    public let detail: String
    public let selected: Bool
    public let action: () -> Void

    public init(
        label: String,
        detail: String = "",
        selected: Bool,
        action: @escaping () -> Void
    ) {
        self.label = label
        self.detail = detail
        self.selected = selected
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            HStack(spacing: SlateSpace.s12) {
                Image(systemName: "checkmark")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(SlateColors.inkPrimary)
                    .frame(width: 22, height: 22)
                    .opacity(selected ? 1 : 0)

                VStack(alignment: .leading, spacing: SlateSpace.s2) {
                    Text(label)
                        .font(SlateFont.button)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)

                    if !detail.isEmpty {
                        Text(detail)
                            .font(SlateFont.meta)
                            .foregroundStyle(SlateColors.inkSecondary)
                            .lineLimit(2)
                    }
                }

                Spacer(minLength: SlateSpace.s4)
            }
            .padding(.horizontal, SlateSpace.s16)
            .padding(.vertical, SlateSpace.s10)
            .frame(maxWidth: .infinity, minHeight: SlateSize.buttonMinHeight, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
    }
}

// MARK: - Channel Row & Sheet Content

public struct PlayerChannelRowView: View {
    public let channel: SwiftLiveChannel
    public let isSelected: Bool
    public let onTap: () -> Void

    public init(channel: SwiftLiveChannel, isSelected: Bool, onTap: @escaping () -> Void) {
        self.channel = channel
        self.isSelected = isSelected
        self.onTap = onTap
    }

    public var body: some View {
        Button(action: onTap) {
            HStack(spacing: SlateSpace.s12) {
                TouchChannelLogo(url: channel.logoURL, name: channel.name, size: 42)

                VStack(alignment: .leading, spacing: SlateSpace.s2) {
                    HStack(spacing: SlateSpace.s6) {
                        if channel.channelNum > 0 {
                            Text("\(channel.channelNum)")
                                .font(SlateFont.caption)
                                .foregroundStyle(SlateColors.inkMuted)
                        }
                        Text(channel.name)
                            .font(SlateFont.rowTitle)
                            .foregroundStyle(SlateColors.inkPrimary)
                            .lineLimit(1)
                    }

                    if !channel.nowTitle.isEmpty {
                        Text(channel.nowTitle)
                            .font(SlateFont.meta)
                            .foregroundStyle(SlateColors.inkSecondary)
                            .lineLimit(1)
                    }
                }

                Spacer(minLength: SlateSpace.s8)

                if isSelected {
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
            .padding(.horizontal, SlateSpace.s16)
            .padding(.vertical, SlateSpace.s8)
            .frame(minHeight: 56)
            .background(isSelected ? SlateColors.cardElevated : Color.clear)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }
}

public struct PlayerChannelsListView: View {
    public let channels: [SwiftLiveChannel]
    public let currentChannelKey: String?
    public let onSelect: (SwiftLiveChannel) -> Void

    public init(
        channels: [SwiftLiveChannel],
        currentChannelKey: String?,
        onSelect: @escaping (SwiftLiveChannel) -> Void
    ) {
        self.channels = channels
        self.currentChannelKey = currentChannelKey
        self.onSelect = onSelect
    }

    public var body: some View {
        if channels.isEmpty {
            Text("No channels in this group.")
                .font(SlateFont.meta)
                .foregroundStyle(SlateColors.inkMuted)
                .padding(SlateSpace.s20)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            LazyVStack(spacing: 0) {
                ForEach(channels) { channel in
                    PlayerChannelRowView(
                        channel: channel,
                        isSelected: channel.channelKey == currentChannelKey,
                        onTap: { onSelect(channel) }
                    )
                }
            }
        }
    }
}

// MARK: - Episode Row & List Content

public struct PlayerEpisodeRowView: View {
    public let episode: SwiftEpisode
    public let isCurrent: Bool
    public let onTap: () -> Void

    public init(episode: SwiftEpisode, isCurrent: Bool, onTap: @escaping () -> Void) {
        self.episode = episode
        self.isCurrent = isCurrent
        self.onTap = onTap
    }

    public var body: some View {
        Button(action: onTap) {
            HStack(spacing: SlateSpace.s12) {
                ZStack {
                    SlateColors.cardElevated

                    Text("\(episode.episodeNumber)")
                        .font(SlateFont.section)
                        .foregroundStyle(SlateColors.inkMuted)

                    if let stillURL = episode.stillURL {
                        AsyncImage(url: stillURL) { phase in
                            if case .success(let img) = phase {
                                img.resizable().scaledToFill()
                            }
                        }
                    }
                }
                .frame(width: 96, height: 54)
                .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))

                VStack(alignment: .leading, spacing: SlateSpace.s2) {
                    Text("\(episode.episodeNumber). \(episode.title)")
                        .font(SlateFont.rowTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(2)

                    Text(isCurrent ? "Playing now" : SlateTimeFormatter.shortDuration(episode.durationLabel))
                        .font(SlateFont.meta)
                        .foregroundStyle(isCurrent ? SlateColors.inkPrimary : SlateColors.inkSecondary)
                        .lineLimit(1)
                }

                Spacer(minLength: SlateSpace.s4)
            }
            .padding(.horizontal, SlateSpace.s16)
            .padding(.vertical, SlateSpace.s8)
            .frame(minHeight: 68)
            .background(isCurrent ? SlateColors.cardElevated : Color.clear)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isCurrent ? [.isSelected] : [])
    }
}

public struct PlayerEpisodesListView: View {
    public let episodes: [SwiftEpisode]
    public let currentSeason: Int
    public let currentEpisode: Int
    public let onSelect: (SwiftEpisode) -> Void

    public init(
        episodes: [SwiftEpisode],
        currentSeason: Int,
        currentEpisode: Int,
        onSelect: @escaping (SwiftEpisode) -> Void
    ) {
        self.episodes = episodes
        self.currentSeason = currentSeason
        self.currentEpisode = currentEpisode
        self.onSelect = onSelect
    }

    public var body: some View {
        if episodes.isEmpty {
            Text("No episodes available.")
                .font(SlateFont.meta)
                .foregroundStyle(SlateColors.inkMuted)
                .padding(SlateSpace.s20)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            LazyVStack(spacing: 0) {
                ForEach(episodes.sorted { $0.episodeNumber < $1.episodeNumber }) { episode in
                    PlayerEpisodeRowView(
                        episode: episode,
                        isCurrent: episode.seasonNumber == currentSeason && episode.episodeNumber == currentEpisode,
                        onTap: { onSelect(episode) }
                    )
                }
            }
        }
    }
}

// MARK: - Subtitles Sheet Content

public struct PlayerSubtitlesSheetContent: View {
    public let controller: SlatePlayerController

    public init(controller: SlatePlayerController) {
        self.controller = controller
    }

    public var body: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(alignment: .leading, spacing: 0) {
                PlayerSheetChoiceRow(
                    label: "Off",
                    selected: controller.selectedSubtitleTrackId == nil && controller.selectedOnlineSubtitleId == nil
                ) {
                    controller.selectSubtitleTrack(id: nil)
                }

                if !controller.subtitleTracks.isEmpty {
                    sheetSectionHeader("Embedded tracks")
                    ForEach(controller.subtitleTracks) { track in
                        PlayerSheetChoiceRow(
                            label: track.displayName,
                            detail: track.detail,
                            selected: controller.selectedSubtitleTrackId == track.id
                        ) {
                            controller.selectSubtitleTrack(id: track.id)
                        }
                    }
                }

                if !controller.isLive {
                    sheetSectionHeader("Online search (OpenSubtitles)")
                    if controller.isSearchingSubtitles {
                        HStack(spacing: SlateSpace.s10) {
                            ProgressView()
                                .tint(SlateColors.inkPrimary)
                            Text("Searching subtitles…")
                                .font(SlateFont.meta)
                                .foregroundStyle(SlateColors.inkSecondary)
                        }
                        .padding(.horizontal, SlateSpace.s16)
                        .padding(.vertical, SlateSpace.s14)
                    } else if !controller.onlineSubtitles.isEmpty {
                        ForEach(controller.onlineSubtitles) { sub in
                            let detailParts = [
                                sub.language.uppercased(),
                                sub.hearingImpaired ? "HI" : nil,
                                sub.releaseName.isEmpty ? nil : sub.releaseName,
                            ].compactMap { $0 }
                            PlayerSheetChoiceRow(
                                label: sub.fileName.isEmpty ? sub.releaseName : sub.fileName,
                                detail: detailParts.joined(separator: " · "),
                                selected: controller.selectedOnlineSubtitleId == sub.fileId
                            ) {
                                controller.markOnlineSubtitleSelected(sub)
                            }
                        }
                    } else {
                        Text(controller.subtitleSearchError ?? "No online subtitles available.")
                            .font(SlateFont.meta)
                            .foregroundStyle(SlateColors.inkMuted)
                            .padding(.horizontal, SlateSpace.s16)
                            .padding(.vertical, SlateSpace.s12)
                    }
                }
            }
            .padding(.bottom, SlateSpace.s24)
        }
        .onAppear {
            controller.searchOnlineSubtitlesIfNeeded()
        }
    }

    private func sheetSectionHeader(_ title: String) -> some View {
        Text(title)
            .font(SlateFont.caption.weight(.semibold))
            .foregroundStyle(SlateColors.inkMuted)
            .padding(.horizontal, SlateSpace.s16)
            .padding(.top, SlateSpace.s14)
            .padding(.bottom, SlateSpace.s4)
    }
}

// MARK: - Audio Sheet Content

public struct PlayerAudioSheetContent: View {
    public let controller: SlatePlayerController

    public init(controller: SlatePlayerController) {
        self.controller = controller
    }

    public var body: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(alignment: .leading, spacing: 0) {
                if controller.audioTracks.isEmpty {
                    Text("No alternate audio tracks detected.")
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkMuted)
                        .padding(SlateSpace.s16)
                } else {
                    ForEach(controller.audioTracks) { track in
                        PlayerSheetChoiceRow(
                            label: track.displayName,
                            detail: track.detail,
                            selected: controller.selectedAudioTrackId == track.id
                        ) {
                            controller.selectAudioTrack(id: track.id)
                        }
                    }
                }
            }
            .padding(.bottom, SlateSpace.s24)
        }
    }
}

// MARK: - Settings Sheet Content

public struct PlayerSettingsSheetContent: View {
    public let controller: SlatePlayerController
    @Environment(SlateStore.self) private var store

    private let speeds: [Float] = [0.5, 0.75, 1.0, 1.25, 1.5, 2.0]

    public init(controller: SlatePlayerController) {
        self.controller = controller
    }

    public var body: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(alignment: .leading, spacing: SlateSpace.s12) {
                // Playback engine
                sectionLabel("Engine")
                VStack(spacing: 0) {
                    ForEach(SlatePlaybackEngineKind.allCases) { kind in
                        let unavailable = kind == .vlcKit && !VLCKitFallbackEngine.isAvailable
                        PlayerSheetChoiceRow(
                            label: unavailable ? "\(kind.displayName) (not linked)" : kind.displayName,
                            detail: kind.detail,
                            selected: controller.activeEngineKind == kind
                        ) {
                            store.preferredEngine = kind.rawValue
                            controller.switchEngine(to: kind)
                        }
                        .opacity(unavailable ? 0.55 : 1.0)
                    }
                }

                // AirPlay handoff
                sectionLabel("AirPlay")
                HStack(spacing: SlateSpace.s12) {
                    Text("Output device")
                        .font(SlateFont.button)
                        .foregroundStyle(SlateColors.inkPrimary)
                    Spacer()
                    AirPlayRoutePicker()
                        .frame(width: SlateSize.minTouchTarget, height: SlateSize.minTouchTarget)
                }
                .padding(.horizontal, SlateSpace.s16)

                // Aspect ratio
                sectionLabel("Aspect ratio")
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: SlateSpace.s8) {
                        ForEach(SlateAspectMode.allCases) { mode in
                            TouchChip(title: mode.displayName, selected: controller.aspectMode == mode) {
                                controller.aspectMode = mode
                            }
                        }
                    }
                    .padding(.horizontal, SlateSpace.s16)
                }

                // Speed (VOD only)
                if !controller.isLive {
                    sectionLabel("Playback speed")
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: SlateSpace.s8) {
                            ForEach(speeds, id: \.self) { speed in
                                let label = speed == 1.0 ? "1×" : String(format: "%g×", speed)
                                TouchChip(title: label, selected: abs(controller.playbackRate - speed) < 0.01) {
                                    controller.playbackRate = speed
                                }
                            }
                        }
                        .padding(.horizontal, SlateSpace.s16)
                    }
                }

                // Sources
                if controller.sources.count > 1 {
                    sectionLabel("Source")
                    VStack(spacing: 0) {
                        ForEach(Array(controller.sources.enumerated()), id: \.offset) { idx, source in
                            let detailParts = [
                                source.qualityLabel.isEmpty ? nil : source.qualityLabel,
                                source.languageTag.isEmpty ? nil : source.languageTag.uppercased(),
                                source.containerExtension.isEmpty ? nil : source.containerExtension.uppercased(),
                            ].compactMap { $0 }
                            PlayerSheetChoiceRow(
                                label: source.rawTitle.isEmpty ? "Source \(idx + 1)" : source.rawTitle,
                                detail: detailParts.joined(separator: " · "),
                                selected: idx == controller.activeSourceIndex
                            ) {
                                controller.switchSource(at: idx)
                            }
                        }
                    }
                }

                // Sleep timer
                sectionLabel("Sleep timer")
                VStack(spacing: 0) {
                    ForEach(SlateSleepOption.allCases) { option in
                        PlayerSheetChoiceRow(
                            label: option.displayName,
                            selected: controller.sleepOption == option
                        ) {
                            controller.sleepOption = option
                        }
                    }
                }

                // Auto-PiP toggle
                sectionLabel("Picture in Picture")
                Toggle(isOn: Bindable(store).autoPiP) {
                    Text("Start PiP automatically")
                        .font(SlateFont.button)
                        .foregroundStyle(SlateColors.inkPrimary)
                }
                .tint(SlateColors.rgbBlue)
                .padding(.horizontal, SlateSpace.s16)
                .padding(.vertical, SlateSpace.s6)
            }
            .padding(.top, SlateSpace.s12)
            .padding(.bottom, SlateSpace.s24)
        }
    }

    private func sectionLabel(_ text: String) -> some View {
        Text(text)
            .font(SlateFont.caption.weight(.semibold))
            .foregroundStyle(SlateColors.inkMuted)
            .padding(.horizontal, SlateSpace.s16)
            .padding(.top, SlateSpace.s6)
    }
}
