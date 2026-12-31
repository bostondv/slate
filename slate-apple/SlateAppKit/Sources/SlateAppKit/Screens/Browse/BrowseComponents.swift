import SwiftUI

// MARK: - Hero Banner

/// Full-bleed Saville Hero matching `TouchHero.kt`.
/// - Phone: `420pt` (or `280pt` compact), full-bleed fill with bottom `#0C0C0E` scrim.
/// - Tablet: `440pt` (or `280pt` compact), backdrop aligned trailing `68%` width with left & bottom `#0C0C0E` scrims.
/// - Height is capped at `72%` of available container height with a `240pt` minimum.
struct TouchHeroView: View {
    let hero: BrowseHeroModel
    let containerHeight: CGFloat
    let compact: Bool
    let onPlay: () -> Void
    let onDetails: (() -> Void)?

    @Environment(\.touchFormFactor) private var formFactor

    init(
        hero: BrowseHeroModel,
        containerHeight: CGFloat = 800,
        compact: Bool = false,
        onPlay: @escaping () -> Void,
        onDetails: (() -> Void)? = nil
    ) {
        self.hero = hero
        self.containerHeight = containerHeight
        self.compact = compact
        self.onPlay = onPlay
        self.onDetails = onDetails
    }

    private var resolvedHeight: CGFloat {
        let base: CGFloat = compact ? 280 : (formFactor.isTablet ? 440 : 420)
        let cap = containerHeight > 0 ? containerHeight * 0.72 : base
        return max(240, min(base, cap))
    }

    var body: some View {
        let isTablet = formFactor.isTablet
        let edge = touchEdge(for: formFactor)

        ZStack(alignment: .bottomLeading) {
            SlateColors.canvas

            backdropLayer(isTablet: isTablet)

            VStack(alignment: .leading, spacing: SlateSpace.s8) {
                Text(hero.title)
                    .font(isTablet && !compact ? SlateFont.heroLarge : SlateFont.hero)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(2)
                    .accessibilityAddTraits(.isHeader)

                TouchRatedText(
                    facts: BrowseFormatHelpers.heroFacts(hero),
                    rating: hero.rating,
                    font: SlateFont.body,
                    lineLimit: 2
                )

                if !hero.synopsis.isEmpty && !compact {
                    Text(BrowseFormatHelpers.cleanSynopsis(hero.synopsis))
                        .font(SlateFont.body)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(isTablet ? 3 : 2)
                }

                HStack(spacing: SlateSpace.s12) {
                    TouchPrimaryButton(
                        hero.playLabel.isEmpty ? "Play" : hero.playLabel,
                        systemImage: "play.fill",
                        action: onPlay
                    )

                    if !hero.isLive, let onDetails {
                        TouchSecondaryButton("Details", action: onDetails)
                    }
                }
                .padding(.top, SlateSpace.s6)
            }
            .frame(maxWidth: isTablet ? 560 : .infinity, alignment: .leading)
            .padding(.horizontal, edge)
            .padding(.top, compact ? SlateSpace.s32 : (isTablet ? SlateSpace.s48 : 88))
            .padding(.bottom, SlateSpace.s16)
        }
        .frame(maxWidth: .infinity)
        .frame(minHeight: resolvedHeight)
        .clipped()
    }

    @ViewBuilder
    private func backdropLayer(isTablet: Bool) -> some View {
        GeometryReader { geo in
            if isTablet {
                ZStack(alignment: .trailing) {
                    SlateColors.canvas

                    if let url = hero.backdropURL {
                        AsyncImage(url: url) { phase in
                            if case .success(let image) = phase {
                                image
                                    .resizable()
                                    .scaledToFill()
                            }
                        }
                        .frame(width: geo.size.width * 0.68, height: geo.size.height)
                        .clipped()
                    }

                    // Left scrim fading cleanly from solid canvas into the trailing backdrop
                    LinearGradient(
                        stops: [
                            .init(color: SlateColors.canvas, location: 0.0),
                            .init(color: SlateColors.canvas, location: 0.28),
                            .init(color: SlateColors.heroScrimMid, location: 0.50),
                            .init(color: SlateColors.heroScrimClear, location: 0.78),
                        ],
                        startPoint: .leading,
                        endPoint: .trailing
                    )

                    // Bottom scrim grounding shelves below
                    LinearGradient(
                        stops: [
                            .init(color: SlateColors.heroScrimClear, location: 0.45),
                            .init(color: SlateColors.heroScrimMid, location: 0.78),
                            .init(color: SlateColors.canvas, location: 1.0),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
            } else {
                ZStack {
                    SlateColors.canvas

                    if let url = hero.backdropURL {
                        AsyncImage(url: url) { phase in
                            if case .success(let image) = phase {
                                image
                                    .resizable()
                                    .scaledToFill()
                            }
                        }
                        .frame(width: geo.size.width, height: geo.size.height)
                        .clipped()
                    }

                    // Subtle top scrim for transparent phone header legibility
                    LinearGradient(
                        stops: [
                            .init(color: SlateColors.canvas.opacity(0.65), location: 0.0),
                            .init(color: SlateColors.heroScrimClear, location: 0.28),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )

                    // Bottom scrim fading cleanly to canvas
                    LinearGradient(
                        stops: [
                            .init(color: SlateColors.heroScrimClear, location: 0.25),
                            .init(color: SlateColors.heroScrimMid, location: 0.62),
                            .init(color: SlateColors.canvas, location: 1.0),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
            }
        }
    }
}

// MARK: - Rated Metadata Line

/// Metadata line that places a `★ X.X` rating in `#F2C14E` (`SlateColors.stateRating`) beside facts.
struct TouchRatedText: View {
    let facts: String
    let rating: Double
    var font: Font = SlateFont.meta
    var lineLimit: Int = 1

    var body: some View {
        let hasRating = rating > 0.0
        let hasFacts = !facts.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty

        if hasFacts || hasRating {
            HStack(spacing: SlateSpace.s6) {
                if hasFacts {
                    Text(facts)
                        .font(font)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(lineLimit)
                }

                if hasFacts && hasRating {
                    Text("·")
                        .font(font)
                        .foregroundStyle(SlateColors.inkMuted)
                }

                if hasRating {
                    HStack(spacing: SlateSpace.s2) {
                        Text("★")
                            .font(font.weight(.semibold))
                            .foregroundStyle(SlateColors.stateRating)
                        Text(String(format: "%.1f", rating))
                            .font(font.weight(.semibold))
                            .foregroundStyle(SlateColors.inkPrimary)
                    }
                    .fixedSize()
                }
            }
        }
    }
}

// MARK: - Type-Pure Horizontal Shelf

/// Horizontal shelf strictly bound to one `SlateMediaType` (`LIVE_TV`, `MOVIE`, or `SERIES`).
struct TouchFeedShelf: View {
    let shelf: BrowseShelfModel
    let onOpenDetail: (String) -> Void
    let onPlayVod: (SwiftMediaItem) -> Void
    let onPlayLive: (SwiftLiveChannel) -> Void
    var onToggleSave: ((SwiftMediaItem) -> Void)?
    var onRemoveContinueWatching: ((String) -> Void)?
    var savedKeys: Set<String> = []
    var continueWatchingKeys: Set<String> = []
    var downloads: [SwiftDownloadItem] = []

    @Environment(\.touchFormFactor) private var formFactor

    var body: some View {
        let isContinueShelf = shelf.id.localizedCaseInsensitiveContains("continue")
        let hasLive = shelf.mediaType == .liveTv && !shelf.liveItems.isEmpty
        let hasVod = shelf.mediaType != .liveTv && !shelf.vodItems.isEmpty

        if hasLive || hasVod {
            VStack(alignment: .leading, spacing: 0) {
                TouchSectionHeader(
                    title: shelf.title,
                    accent: BrowseFormatHelpers.shelfAccentColor(for: shelf),
                    tag: shelf.mediaType.displayLabel,
                    trailing: shelf.sortCue.isEmpty ? nil : shelf.sortCue
                )

                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: SlateSpace.s12) {
                        if hasLive {
                            let cardWidth: CGFloat = formFactor.isTablet ? 240 : 208
                            ForEach(shelf.liveItems) { channel in
                                TouchLiveCard(
                                    channelName: channel.name,
                                    programTitle: channel.nowTitle,
                                    logoURL: channel.logoURL,
                                    channelNumber: channel.channelNum > 0 ? channel.channelNum : nil,
                                    progress: channel.progressFraction,
                                    width: cardWidth,
                                    onTap: { onPlayLive(channel) }
                                )
                            }
                        } else {
                            let posterWidth = touchPosterWidth(for: formFactor)
                            ForEach(shelf.vodItems) { item in
                                let isContinueItem = isContinueShelf || item.progressFraction > 0 || continueWatchingKeys.contains(item.itemKey)
                                let isSaved = savedKeys.contains(item.itemKey)
                                let badge = BrowseDownloadHelpers.badge(for: downloads, itemKey: item.itemKey)

                                TouchPosterCard(
                                    title: item.title,
                                    posterURL: item.posterURL,
                                    width: posterWidth,
                                    progress: item.progressFraction > 0 ? item.progressFraction : nil,
                                    downloadBadge: badge,
                                    caption: item.title,
                                    subcaption: itemSubcaption(item),
                                    onTap: {
                                        if isContinueShelf {
                                            onPlayVod(item)
                                        } else {
                                            onOpenDetail(item.itemKey)
                                        }
                                    }
                                ) {
                                    Button {
                                        onPlayVod(item)
                                    } label: {
                                        Label(item.progressFraction > 0 ? "Resume" : "Play", systemImage: "play.fill")
                                    }

                                    Button {
                                        onOpenDetail(item.itemKey)
                                    } label: {
                                        Label("Details", systemImage: "info.circle")
                                    }

                                    if let onToggleSave {
                                        Button {
                                            onToggleSave(item)
                                        } label: {
                                            Label(isSaved ? "Remove from Saved" : "Save", systemImage: isSaved ? "bookmark.slash" : "bookmark")
                                        }
                                    }

                                    if isContinueItem, let onRemoveContinueWatching {
                                        Button(role: .destructive) {
                                            onRemoveContinueWatching(item.itemKey)
                                        } label: {
                                            Label("Remove from Continue Watching", systemImage: "xmark.circle")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, touchEdge(for: formFactor))
                    .padding(.vertical, SlateSpace.s4)
                }
            }
        }
    }

    private func itemSubcaption(_ item: SwiftMediaItem) -> String? {
        if !item.episodeLabel.isEmpty { return item.episodeLabel }
        if item.year > 0 { return String(item.year) }
        return nil
    }
}

// MARK: - Person Portrait

/// Portrait photo with crisp initials fallback on `cardElevated`. Zero shadow or blur.
struct PersonPortraitView: View {
    let name: String
    let photoURL: URL?
    let width: CGFloat
    let height: CGFloat

    var body: some View {
        ZStack {
            SlateColors.cardElevated

            Text(BrowseFormatHelpers.initials(for: name))
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkMuted)

            if let photoURL {
                AsyncImage(url: photoURL) { phase in
                    if case .success(let image) = phase {
                        image
                            .resizable()
                            .scaledToFill()
                    }
                }
            }
        }
        .frame(width: width, height: height)
        .clipped()
        .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))
    }
}

// MARK: - Saville Action Sheet Container

struct BrowseSheetAction: Identifiable {
    let id = UUID()
    let title: String
    let subtitle: String?
    let systemImage: String?
    let isSelected: Bool
    let isLocked: Bool
    let isDestructive: Bool
    let action: () -> Void

    init(
        _ title: String,
        subtitle: String? = nil,
        systemImage: String? = nil,
        isSelected: Bool = false,
        isLocked: Bool = false,
        isDestructive: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.subtitle = subtitle
        self.systemImage = systemImage
        self.isSelected = isSelected
        self.isLocked = isLocked
        self.isDestructive = isDestructive
        self.action = action
    }
}

struct BrowseMenuSheetView: View {
    let title: String
    let actions: [BrowseSheetAction]
    let onDismiss: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(title)
                    .font(SlateFont.section)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(2)

                Spacer()

                TouchIconButton(
                    systemImage: "xmark",
                    accessibilityLabel: "Close",
                    tint: SlateColors.inkSecondary,
                    action: onDismiss
                )
            }
            .padding(.horizontal, SlateSpace.s20)
            .padding(.top, SlateSpace.s16)
            .padding(.bottom, SlateSpace.s8)

            Rectangle()
                .fill(SlateColors.hairlineSubtle)
                .frame(height: SlateSize.hairline)

            ScrollView {
                VStack(spacing: 0) {
                    ForEach(actions) { item in
                        Button {
                            item.action()
                        } label: {
                            HStack(spacing: SlateSpace.s12) {
                                if let systemImage = item.systemImage {
                                    Image(systemName: systemImage)
                                        .font(.system(size: 17, weight: .medium))
                                        .foregroundStyle(item.isDestructive ? SlateColors.stateLive : SlateColors.inkSecondary)
                                        .frame(width: 24)
                                }

                                VStack(alignment: .leading, spacing: SlateSpace.s2) {
                                    Text(item.title)
                                        .font(SlateFont.rowTitle)
                                        .foregroundStyle(item.isDestructive ? SlateColors.stateLive : SlateColors.inkPrimary)
                                        .lineLimit(2)

                                    if let subtitle = item.subtitle, !subtitle.isEmpty {
                                        Text(subtitle)
                                            .font(SlateFont.caption)
                                            .foregroundStyle(SlateColors.inkMuted)
                                            .lineLimit(1)
                                    }
                                }

                                Spacer()

                                if item.isLocked {
                                    Image(systemName: "lock.fill")
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundStyle(SlateColors.inkMuted)
                                } else if item.isSelected {
                                    Image(systemName: "checkmark")
                                        .font(.system(size: 15, weight: .semibold))
                                        .foregroundStyle(SlateColors.inkPrimary)
                                }
                            }
                            .padding(.horizontal, SlateSpace.s20)
                            .frame(minHeight: SlateSize.buttonMinHeight)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(SlatePressButtonStyle())

                        Rectangle()
                            .fill(SlateColors.hairlineSubtle)
                            .frame(height: SlateSize.hairline)
                            .padding(.leading, SlateSpace.s20)
                    }
                }
                .padding(.bottom, SlateSpace.s24)
            }
        }
        .background(SlateColors.card.ignoresSafeArea())
        .presentationDragIndicator(.visible)
        .presentationBackground(SlateColors.card)
    }
}

// MARK: - Wrapping Flow Layout (for iPad Search recent chips)

struct TouchFlowLayout: Layout {
    var spacing: CGFloat = SlateSpace.s8
    var lineSpacing: CGFloat = SlateSpace.s8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        var currentX: CGFloat = 0
        var currentY: CGFloat = 0
        var lineHeight: CGFloat = 0
        var totalWidth: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if currentX > 0 && currentX + size.width > maxWidth {
                currentX = 0
                currentY += lineHeight + lineSpacing
                lineHeight = 0
            }
            lineHeight = max(lineHeight, size.height)
            currentX += size.width + spacing
            totalWidth = max(totalWidth, currentX - spacing)
        }

        return CGSize(width: proposal.width ?? totalWidth, height: currentY + lineHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var currentX = bounds.minX
        var currentY = bounds.minY
        var lineHeight: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if currentX > bounds.minX && currentX + size.width > bounds.maxX {
                currentX = bounds.minX
                currentY += lineHeight + lineSpacing
                lineHeight = 0
            }
            subview.place(
                at: CGPoint(x: currentX, y: currentY),
                proposal: ProposedViewSize(width: size.width, height: size.height)
            )
            lineHeight = max(lineHeight, size.height)
            currentX += size.width + spacing
        }
    }
}

// MARK: - Helpers

enum BrowseDownloadHelpers {
    static func badge(
        for downloads: [SwiftDownloadItem],
        itemKey: String,
        season: Int = 0,
        episode: Int = 0
    ) -> TouchDownloadBadge? {
        guard let row = find(in: downloads, itemKey: itemKey, season: season, episode: episode) else {
            return nil
        }
        return badge(for: row)
    }

    static func find(
        in downloads: [SwiftDownloadItem],
        itemKey: String,
        season: Int = 0,
        episode: Int = 0
    ) -> SwiftDownloadItem? {
        downloads.first {
            $0.itemKey == itemKey && $0.seasonNumber == season && $0.episodeNumber == episode
        }
    }

    static func badge(for row: SwiftDownloadItem) -> TouchDownloadBadge {
        switch row.state.uppercased() {
        case "DOWNLOADED", "COMPLETED", "COMPLETE":
            return .downloaded
        case "DOWNLOADING", "RUNNING", "ACTIVE":
            return .downloading(progress: row.progress)
        case "PAUSED":
            return .paused
        case "FAILED", "ERROR":
            return .failed
        default:
            return .queued
        }
    }

    static func statusLabel(for row: SwiftDownloadItem) -> String {
        switch row.state.uppercased() {
        case "DOWNLOADED", "COMPLETED", "COMPLETE":
            return "Downloaded"
        case "DOWNLOADING", "RUNNING", "ACTIVE":
            return "Downloading · \(Int((row.progress * 100).rounded()))%"
        case "PAUSED":
            return "Paused"
        case "FAILED", "ERROR":
            return row.error.isEmpty ? "Download failed" : row.error
        default:
            return "Queued"
        }
    }
}

enum BrowsePlaybackHelpers {
    @MainActor
    static func playLive(store: SlateStore, channel: SwiftLiveChannel) {
        let subtitle = channel.nowTitle.isEmpty ? channel.categoryName : channel.nowTitle
        store.startPlayback(
            SwiftPlaybackRequest(
                itemKey: channel.channelKey,
                title: channel.name,
                subtitle: subtitle,
                mediaType: .liveTv,
                streamUrl: channel.streamUrl,
                posterUrl: channel.logoUrl,
                channelKey: channel.channelKey,
                playlistId: channel.playlistId
            )
        )
    }

    @MainActor
    static func playHero(store: SlateStore, hero: BrowseHeroModel) {
        Task {
            if hero.isLive {
                if let channel = store.liveChannels.first(where: { $0.channelKey == hero.itemKey }) {
                    playLive(store: store, channel: channel)
                } else {
                    store.selectTab(.liveTv)
                }
                return
            }
            await playVodItem(store: store, itemKey: hero.itemKey, startFromBeginning: false)
        }
    }

    @MainActor
    static func playVodItem(
        store: SlateStore,
        itemKey: String,
        startFromBeginning: Bool = false,
        preferredStream: SwiftStreamOption? = nil,
        episode: SwiftEpisode? = nil
    ) async {
        guard let detail = await store.getItemDetail(itemKey: itemKey) else {
            store.pushDetail(.item(itemKey: itemKey))
            return
        }

        let item = detail.item
        if item.mediaType == .series {
            let targetEpisode: SwiftEpisode?
            if let episode {
                targetEpisode = episode
            } else {
                let seasons = await store.getEpisodesForSeries(itemKey: itemKey)
                let allEpisodes = seasons.flatMap(\.episodes)
                if detail.resumeSeasonNumber > 0 && detail.resumeEpisodeNumber > 0 {
                    targetEpisode = allEpisodes.first {
                        $0.seasonNumber == detail.resumeSeasonNumber && $0.episodeNumber == detail.resumeEpisodeNumber
                    } ?? allEpisodes.first
                } else {
                    targetEpisode = allEpisodes.first
                }
            }

            guard let targetEpisode, !targetEpisode.streamUrl.isEmpty else {
                store.pushDetail(.item(itemKey: itemKey))
                return
            }

            let matchesResume = !startFromBeginning &&
                targetEpisode.seasonNumber == detail.resumeSeasonNumber &&
                targetEpisode.episodeNumber == detail.resumeEpisodeNumber
            let subtitle = "S\(targetEpisode.seasonNumber) E\(targetEpisode.episodeNumber)" +
                (targetEpisode.title.isEmpty ? "" : " · \(targetEpisode.title)")

            store.startPlayback(
                SwiftPlaybackRequest(
                    itemKey: item.itemKey,
                    title: item.title,
                    subtitle: subtitle,
                    mediaType: .series,
                    streamUrl: targetEpisode.streamUrl,
                    posterUrl: item.posterUrl,
                    backdropUrl: targetEpisode.stillUrl.isEmpty ? item.backdropUrl : targetEpisode.stillUrl,
                    startPositionMs: matchesResume ? detail.resumePositionMs : 0,
                    durationMs: matchesResume ? detail.resumeDurationMs : 0,
                    seasonNum: targetEpisode.seasonNumber,
                    episodeNum: targetEpisode.episodeNumber,
                    episodeTitle: targetEpisode.title,
                    playlistId: detail.sources.first?.playlistId ?? 0,
                    tmdbId: item.tmdbId
                )
            )
            return
        }

        let stream = preferredStream
            ?? detail.sources.first(where: \.isPrimary)
            ?? detail.sources.first
        guard let stream, !stream.streamUrl.isEmpty else {
            store.pushDetail(.item(itemKey: itemKey))
            return
        }

        store.startPlayback(
            SwiftPlaybackRequest(
                itemKey: item.itemKey,
                title: item.title,
                subtitle: item.year > 0 ? String(item.year) : "",
                mediaType: .movie,
                streamUrl: stream.streamUrl,
                posterUrl: item.posterUrl,
                backdropUrl: item.backdropUrl,
                startPositionMs: startFromBeginning ? 0 : detail.resumePositionMs,
                durationMs: detail.resumeDurationMs,
                playlistId: stream.playlistId,
                tmdbId: item.tmdbId
            )
        )
    }
}

enum BrowseFormatHelpers {
    private static let numberFormatter: NumberFormatter = {
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        return formatter
    }()

    static func formatCount(_ count: Int) -> String {
        numberFormatter.string(from: NSNumber(value: count)) ?? "\(count)"
    }

    static func formatRuntimeMinutes(_ minutes: Int) -> String {
        guard minutes > 0 else { return "" }
        let hours = minutes / 60
        let remaining = minutes % 60
        if hours > 0 && remaining > 0 {
            return "\(hours)h \(remaining)m"
        } else if hours > 0 {
            return "\(hours)h"
        } else {
            return "\(remaining)m"
        }
    }

    static func heroFacts(_ hero: BrowseHeroModel) -> String {
        var parts: [String] = []
        if !hero.typeLabel.isEmpty { parts.append(hero.typeLabel) }
        if hero.year > 0 { parts.append(String(hero.year)) }
        if !hero.lengthLabel.isEmpty { parts.append(hero.lengthLabel) }
        if !hero.qualityBadge.isEmpty { parts.append(hero.qualityBadge) }
        return parts.joined(separator: " · ")
    }

    static func detailFacts(detail: SwiftItemDetail) -> String {
        let item = detail.item
        var parts: [String] = []
        if item.year > 0 { parts.append(String(item.year)) }
        if !item.certification.isEmpty { parts.append(item.certification) }
        if item.mediaType == .movie && item.runtimeMinutes > 0 {
            parts.append(formatRuntimeMinutes(item.runtimeMinutes))
        }
        if !detail.genres.isEmpty {
            parts.append(detail.genres.prefix(3).joined(separator: ", "))
        }
        if !item.qualityLabel.isEmpty {
            parts.append(item.qualityLabel)
        }
        return parts.joined(separator: " · ")
    }

    static func shelfAccentColor(for shelf: BrowseShelfModel) -> Color {
        if shelf.accentHex != 0 {
            let rgb = UInt32(shelf.accentHex & 0x00FFFFFF)
            return Color(hex: rgb)
        }
        switch shelf.mediaType {
        case .liveTv: return SlateColors.stateLive
        case .movie: return SlateColors.accentMovie
        case .series: return SlateColors.accentSeries
        }
    }

    static func sourceLabel(_ option: SwiftStreamOption, index: Int) -> String {
        let title = option.qualityLabel.isEmpty ? "Source \(index + 1)" : option.qualityLabel
        var extras: [String] = []
        if !option.languageTag.isEmpty { extras.append(option.languageTag.uppercased()) }
        if !option.containerExtension.isEmpty { extras.append(option.containerExtension.uppercased()) }
        if option.isCam { extras.append("CAM") }
        return extras.isEmpty ? title : "\(title) · \(extras.joined(separator: " · "))"
    }

    static func cleanSynopsis(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "\n\n\n", with: "\n\n")
    }

    static func initials(for name: String) -> String {
        let words = name
            .split(whereSeparator: \.isWhitespace)
            .prefix(2)
        let letters = words.compactMap { $0.first.map { String($0).uppercased() } }
        return letters.isEmpty ? "S" : letters.joined()
    }
}
