import SwiftUI

public struct DetailScreenView: View {
    public let itemKey: String

    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var detail: SwiftItemDetail?
    @State private var seasons: [SwiftSeason] = []
    @State private var streams: [SwiftStreamOption] = []
    @State private var moreLikeThis: [SwiftMediaItem] = []
    @State private var selectedSeasonNumber: Int = 1
    @State private var selectedSourceIndex: Int = 0
    @State private var isLoading = true
    @State private var isSaved = false
    @State private var vote = 0
    @State private var isWatched = false
    @State private var scrollOffset: CGFloat = 0

    @State private var showSourcesSheet = false
    @State private var showMoreSheet = false
    @State private var showPremiumSheet = false
    @State private var episodeForMenu: SwiftEpisode?

    public init(itemKey: String) {
        self.itemKey = itemKey
    }

    private var activeSeasonEpisodes: [SwiftEpisode] {
        seasons.first(where: { $0.seasonNumber == selectedSeasonNumber })?.episodes
            ?? seasons.first?.episodes
            ?? []
    }

    private var resumeEpisode: SwiftEpisode? {
        guard let detail, detail.resumeSeasonNumber > 0, detail.resumeEpisodeNumber > 0 else {
            return nil
        }
        return seasons.flatMap(\.episodes).first {
            $0.seasonNumber == detail.resumeSeasonNumber && $0.episodeNumber == detail.resumeEpisodeNumber
        }
    }

    private var resumeProgress: Double {
        guard let detail else { return 0 }
        if detail.resumeDurationMs > 0 {
            return min(max(Double(detail.resumePositionMs) / Double(detail.resumeDurationMs), 0), 1)
        }
        return detail.item.progressFraction
    }

    private var isResuming: Bool {
        guard let detail else { return false }
        return detail.resumePositionMs > 15_000 || resumeProgress > 0.02
    }

    public var body: some View {
        GeometryReader { geo in
            let isSeries = !seasons.isEmpty
            let twoPane = isSeries && geo.size.width >= 720 && geo.size.width > geo.size.height
            let paneWidth = min(580, geo.size.width * 0.48)
            let heroHeight: CGFloat = twoPane
                ? max(260, geo.size.height * 0.62)
                : max(280, min(formFactor.isTablet ? 440 : 380, geo.size.height * 0.65))
            let headerOpaque = scrollOffset < -120

            ZStack(alignment: .topLeading) {
                SlateColors.canvas.ignoresSafeArea()

                if isLoading && detail == nil {
                    VStack {
                        SlateSpinner(size: 40)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if let detail {
                    if twoPane {
                        HStack(spacing: 0) {
                            ScrollView(.vertical, showsIndicators: false) {
                                LazyVStack(alignment: .leading, spacing: SlateSpace.s12) {
                                    scrollProbe
                                    heroSection(detail: detail, height: heroHeight)
                                    actionsSection(detail: detail)
                                    wordsSection(detail: detail)
                                    if !detail.people.isEmpty {
                                        castShelf(people: detail.people)
                                    }
                                    if !moreLikeThis.isEmpty {
                                        moreLikeThisShelf(items: moreLikeThis, mediaType: detail.item.mediaType)
                                    }
                                }
                                .padding(.bottom, SlateSpace.s32)
                            }
                            .coordinateSpace(name: "detailScroll")
                            .onPreferenceChange(BrowseScrollOffsetKey.self) { scrollOffset = $0 }
                            .frame(maxWidth: .infinity, maxHeight: .infinity)

                            Rectangle()
                                .fill(SlateColors.hairlineSubtle)
                                .frame(width: SlateSize.hairline)

                            episodesPane(detail: detail)
                                .frame(width: paneWidth)
                                .frame(maxHeight: .infinity)
                        }
                    } else {
                        ScrollView(.vertical, showsIndicators: false) {
                            LazyVStack(alignment: .leading, spacing: SlateSpace.s12) {
                                scrollProbe
                                heroSection(detail: detail, height: heroHeight)
                                actionsSection(detail: detail)
                                wordsSection(detail: detail)

                                if isSeries {
                                    seasonHeaderSection(detail: detail, compact: true)
                                    episodesList(detail: detail)
                                }

                                if !detail.people.isEmpty {
                                    castShelf(people: detail.people)
                                }

                                if !moreLikeThis.isEmpty {
                                    moreLikeThisShelf(items: moreLikeThis, mediaType: detail.item.mediaType)
                                }
                            }
                            .padding(.bottom, SlateSpace.s32)
                        }
                        .coordinateSpace(name: "detailScroll")
                        .onPreferenceChange(BrowseScrollOffsetKey.self) { scrollOffset = $0 }
                    }

                    // Overlay back / title / more header
                    HStack(spacing: SlateSpace.s8) {
                        TouchIconButton(
                            systemImage: "chevron.left",
                            accessibilityLabel: "Back",
                            action: { store.popDetail() }
                        )

                        if headerOpaque && !twoPane {
                            Text(detail.item.title)
                                .font(SlateFont.section)
                                .foregroundStyle(SlateColors.inkPrimary)
                                .lineLimit(1)
                        }

                        Spacer()

                        if !formFactor.isTablet {
                            TouchIconButton(
                                systemImage: "ellipsis",
                                accessibilityLabel: "More options",
                                action: { showMoreSheet = true }
                            )
                        }
                    }
                    .padding(.horizontal, SlateSpace.s8)
                    .padding(.vertical, SlateSpace.s4)
                    .frame(width: twoPane ? geo.size.width - paneWidth : geo.size.width)
                    .background(
                        (headerOpaque ? SlateColors.canvas : SlateColors.canvas.opacity(0))
                            .animation(reduceMotion ? nil : .easeInOut(duration: 0.16), value: headerOpaque)
                    )
                } else {
                    VStack(spacing: 0) {
                        HStack {
                            TouchIconButton(
                                systemImage: "chevron.left",
                                accessibilityLabel: "Back",
                                action: { store.popDetail() }
                            )
                            Spacer()
                        }
                        .padding(.horizontal, SlateSpace.s8)

                        TouchEmptyState(
                            title: "Not available",
                            message: "This title is no longer in your playlist.",
                            actionTitle: "Back",
                            onAction: { store.popDetail() }
                        )
                    }
                }
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .sheet(isPresented: $showSourcesSheet) {
            sourcesSheet
        }
        .sheet(isPresented: $showMoreSheet) {
            moreSheet
        }
        .sheet(isPresented: $showPremiumSheet) {
            premiumSheet
        }
        .sheet(item: $episodeForMenu) { episode in
            episodeMenuSheet(episode: episode)
        }
        .task(id: itemKey) {
            await loadDetail()
        }
    }

    private var scrollProbe: some View {
        GeometryReader { proxy in
            Color.clear.preference(
                key: BrowseScrollOffsetKey.self,
                value: proxy.frame(in: .named("detailScroll")).minY
            )
        }
        .frame(height: 0)
    }

    // MARK: - Hero Backdrop

    private func heroSection(detail: SwiftItemDetail, height: CGFloat) -> some View {
        let item = detail.item
        let url = item.backdropURL ?? item.posterURL
        let edge = touchEdge(for: formFactor)

        return ZStack(alignment: .bottomLeading) {
            SlateColors.canvas

            if let url {
                GeometryReader { proxy in
                    AsyncImage(url: url) { phase in
                        if case .success(let image) = phase {
                            image
                                .resizable()
                                .scaledToFill()
                        }
                    }
                    .frame(width: proxy.size.width, height: proxy.size.height)
                    .clipped()
                }
            }

            // Top & bottom scrims fading cleanly to #0C0C0E
            LinearGradient(
                stops: [
                    .init(color: SlateColors.canvas.opacity(0.6), location: 0.0),
                    .init(color: SlateColors.heroScrimClear, location: 0.30),
                    .init(color: SlateColors.heroScrimClear, location: 0.48),
                    .init(color: SlateColors.canvas, location: 1.0),
                ],
                startPoint: .top,
                endPoint: .bottom
            )

            VStack(alignment: .leading, spacing: SlateSpace.s6) {
                Text(item.title)
                    .font(formFactor.isTablet ? SlateFont.heroLarge : SlateFont.hero)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(3)
                    .accessibilityAddTraits(.isHeader)

                TouchRatedText(
                    facts: BrowseFormatHelpers.detailFacts(detail: detail),
                    rating: item.rating,
                    font: SlateFont.body,
                    lineLimit: 2
                )
            }
            .frame(maxWidth: 640, alignment: .leading)
            .padding(.horizontal, edge)
            .padding(.top, 96)
            .padding(.bottom, SlateSpace.s8)
        }
        .frame(maxWidth: .infinity)
        .frame(minHeight: height)
        .clipped()
    }

    // MARK: - Actions Row

    private func actionsSection(detail: SwiftItemDetail) -> some View {
        let edge = touchEdge(for: formFactor)
        let isPhone = !formFactor.isTablet
        let playTitle: String = {
            if let ep = resumeEpisode, isResuming {
                return "Resume S\(ep.seasonNumber) E\(ep.episodeNumber)"
            }
            if isResuming {
                return "Resume"
            }
            return "Play"
        }()

        let existingDownload = BrowseDownloadHelpers.find(
            in: store.downloads,
            itemKey: detail.item.itemKey
        )

        return VStack(alignment: .leading, spacing: SlateSpace.s12) {
            if isPhone {
                TouchPrimaryButton(playTitle, systemImage: "play.fill", fullWidth: true) {
                    playItem(detail: detail, startFromBeginning: false)
                }
            } else {
                HStack(spacing: SlateSpace.s12) {
                    TouchPrimaryButton(playTitle, systemImage: "play.fill") {
                        playItem(detail: detail, startFromBeginning: false)
                    }
                    .frame(minWidth: 220)

                    if isResuming {
                        TouchSecondaryButton("Start over", systemImage: "arrow.counterclockwise") {
                            playItem(detail: detail, startFromBeginning: true)
                        }
                    }
                }
            }

            if resumeProgress > 0.01 {
                TouchProgressStrip(progress: resumeProgress, isLive: false)
                    .frame(maxWidth: isPhone ? .infinity : 260)
            }

            HStack(spacing: isPhone ? 0 : SlateSpace.s12) {
                iconAction(
                    systemImage: isSaved ? "bookmark.fill" : "bookmark",
                    label: isSaved ? "Saved" : "Save",
                    isActive: isSaved,
                    expand: isPhone
                ) {
                    Task {
                        let next = await store.toggleSaved(item: detail.item)
                        isSaved = next
                        store.showToast(next ? "Saved to Library" : "Removed from Saved")
                    }
                }

                iconAction(
                    systemImage: isWatched ? "checkmark.circle.fill" : "checkmark.circle",
                    label: "Watched",
                    isActive: isWatched,
                    expand: isPhone
                ) {
                    Task {
                        let next = !isWatched
                        isWatched = next
                        let duration = detail.resumeDurationMs > 0
                            ? detail.resumeDurationMs
                            : Int64(max(detail.item.runtimeMinutes, 1)) * 60_000
                        await store.saveWatchProgress(
                            itemKey: detail.item.itemKey,
                            mediaType: detail.item.mediaType,
                            title: detail.item.title,
                            posterUrl: detail.item.posterUrl,
                            positionMs: next ? duration : 0,
                            durationMs: next ? duration : 0
                        )
                        store.showToast(next ? "Marked watched" : "Marked unwatched")
                    }
                }

                iconAction(
                    systemImage: vote > 0 ? "hand.thumbsup.fill" : "hand.thumbsup",
                    label: "Like",
                    isActive: vote > 0,
                    expand: isPhone
                ) {
                    Task {
                        let next = vote > 0 ? 0 : 1
                        vote = next
                        await store.setVote(itemKey: detail.item.itemKey, vote: next)
                    }
                }

                if detail.item.mediaType == .movie {
                    let dlIcon: String = {
                        if let existingDownload {
                            switch existingDownload.state.uppercased() {
                            case "DOWNLOADED", "COMPLETED", "COMPLETE": return "checkmark.circle"
                            case "FAILED", "ERROR": return "exclamationmark.circle"
                            case "PAUSED": return "pause.circle"
                            default: return "arrow.down.circle"
                            }
                        }
                        return store.isPremium ? "arrow.down" : "lock"
                    }()

                    iconAction(
                        systemImage: dlIcon,
                        label: existingDownload != nil ? "Downloaded" : "Download",
                        isActive: existingDownload?.state.uppercased() == "DOWNLOADED",
                        expand: isPhone
                    ) {
                        enqueueMovieDownload(detail: detail)
                    }
                }

                if streams.count > 1 {
                    iconAction(
                        systemImage: "square.stack",
                        label: "Sources",
                        isActive: false,
                        expand: isPhone
                    ) {
                        showSourcesSheet = true
                    }
                }

                if !isPhone {
                    iconAction(
                        systemImage: "ellipsis",
                        label: "More",
                        isActive: false,
                        expand: false
                    ) {
                        showMoreSheet = true
                    }
                }
            }

            if let existingDownload, existingDownload.state.uppercased() != "DOWNLOADED" {
                VStack(alignment: .leading, spacing: SlateSpace.s4) {
                    Text(BrowseDownloadHelpers.statusLabel(for: existingDownload))
                        .font(SlateFont.meta)
                        .foregroundStyle(existingDownload.state.uppercased() == "FAILED" ? SlateColors.stateLive : SlateColors.inkSecondary)

                    if existingDownload.state.uppercased() == "DOWNLOADING" {
                        TouchProgressStrip(progress: existingDownload.progress, isLive: false)
                    }
                }
            }
        }
        .padding(.horizontal, edge)
    }

    private func iconAction(
        systemImage: String,
        label: String,
        isActive: Bool,
        expand: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(spacing: SlateSpace.s4) {
                Image(systemName: systemImage)
                    .font(.system(size: 20, weight: .medium))
                    .foregroundStyle(isActive ? SlateColors.inkPrimary : SlateColors.inkSecondary)
                    .frame(height: 24)

                Text(label)
                    .font(SlateFont.caption)
                    .foregroundStyle(isActive ? SlateColors.inkPrimary : SlateColors.inkSecondary)
                    .lineLimit(1)
            }
            .padding(.horizontal, SlateSpace.s8)
            .frame(maxWidth: expand ? .infinity : nil, minHeight: SlateSize.minTouchTarget)
            .contentShape(Rectangle())
        }
        .buttonStyle(SlatePressButtonStyle())
    }

    // MARK: - Synopsis & Cast Text

    private func wordsSection(detail: SwiftItemDetail) -> some View {
        let edge = touchEdge(for: formFactor)

        return VStack(alignment: .leading, spacing: SlateSpace.s8) {
            if let ep = resumeEpisode, isResuming {
                Text("Up next: S\(ep.seasonNumber) E\(ep.episodeNumber)" + (ep.title.isEmpty ? "" : " · \(ep.title)"))
                    .font(SlateFont.rowTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
            }

            let synopsis = BrowseFormatHelpers.cleanSynopsis(detail.overview)
            if !synopsis.isEmpty {
                Text(synopsis)
                    .font(SlateFont.body)
                    .foregroundStyle(SlateColors.inkSecondary)
            }

            if detail.people.isEmpty && !detail.cast.isEmpty {
                Text(detail.cast.prefix(6).joined(separator: " · "))
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkMuted)
            }
        }
        .frame(maxWidth: 680, alignment: .leading)
        .padding(.horizontal, edge)
    }

    // MARK: - Cast Shelf (104×156pt)

    private func castShelf(people: [SwiftPerson]) -> some View {
        let edge = touchEdge(for: formFactor)

        return VStack(alignment: .leading, spacing: 0) {
            TouchSectionHeader(title: "Cast", accent: SlateColors.inkPrimary)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: SlateSpace.s12) {
                    ForEach(people) { person in
                        Button {
                            store.pushDetail(.person(name: person.name))
                        } label: {
                            VStack(alignment: .leading, spacing: SlateSpace.s6) {
                                PersonPortraitView(
                                    name: person.name,
                                    photoURL: person.photoURL,
                                    width: 104,
                                    height: 156
                                )

                                Text(person.name)
                                    .font(SlateFont.meta)
                                    .foregroundStyle(SlateColors.inkPrimary)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)

                                let sub = person.character.isEmpty ? person.role.capitalized : person.character
                                if !sub.isEmpty {
                                    Text(sub)
                                        .font(SlateFont.caption)
                                        .foregroundStyle(SlateColors.inkMuted)
                                        .lineLimit(1)
                                }
                            }
                            .frame(width: 104, alignment: .leading)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, edge)
                .padding(.vertical, SlateSpace.s4)
            }
        }
    }

    private func moreLikeThisShelf(items: [SwiftMediaItem], mediaType: SlateMediaType) -> some View {
        let shelf = BrowseShelfModel(
            id: "related",
            title: "More like this",
            mediaType: mediaType,
            accentHex: 0,
            sortCue: "",
            vodItems: items
        )
        return TouchFeedShelf(
            shelf: shelf,
            onOpenDetail: { key in
                store.pushDetail(.item(itemKey: key))
            },
            onPlayVod: { item in
                store.pushDetail(.item(itemKey: item.itemKey))
            },
            onPlayLive: { _ in },
            onToggleSave: { item in
                Task {
                    let saved = await store.toggleSaved(item: item)
                    store.showToast(saved ? "Saved to Library" : "Removed from Saved")
                }
            },
            onRemoveContinueWatching: { _ in },
            savedKeys: Set(store.savedItems.map(\.itemKey)),
            continueWatchingKeys: Set(store.continueWatching.map(\.itemKey)),
            downloads: store.downloads
        )
    }

    // MARK: - Seasons & Episodes

    private func episodesPane(detail: SwiftItemDetail) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            seasonHeaderSection(detail: detail, compact: false)

            Rectangle()
                .fill(SlateColors.hairlineSubtle)
                .frame(height: SlateSize.hairline)

            ScrollView(.vertical, showsIndicators: false) {
                episodesList(detail: detail)
                    .padding(.bottom, SlateSpace.s32)
            }
        }
        .padding(.top, SlateSpace.s12)
    }

    private func seasonHeaderSection(detail: SwiftItemDetail, compact: Bool) -> some View {
        let seasonTabs = seasons.map { $0.seasonNumber == 0 ? "Specials" : "Season \($0.seasonNumber)" }
        let selectedIndex = seasons.firstIndex(where: { $0.seasonNumber == selectedSeasonNumber }) ?? 0

        return HStack(spacing: SlateSpace.s8) {
            TouchTabStrip(
                tabs: seasonTabs,
                selectedIndex: selectedIndex,
                useRgbBar: false,
                onSelect: { index in
                    if seasons.indices.contains(index) {
                        selectedSeasonNumber = seasons[index].seasonNumber
                    }
                }
            )

            if !compact {
                TouchSecondaryButton(
                    "Download season",
                    systemImage: store.isPremium ? "arrow.down" : "lock"
                ) {
                    enqueueSeasonDownload(detail: detail)
                }
                .padding(.trailing, SlateSpace.s12)
            }
        }
    }

    private func episodesList(detail: SwiftItemDetail) -> some View {
        let edge = touchEdge(for: formFactor)

        return LazyVStack(spacing: 0) {
            ForEach(activeSeasonEpisodes) { episode in
                let dlRow = BrowseDownloadHelpers.find(
                    in: store.downloads,
                    itemKey: detail.item.itemKey,
                    season: episode.seasonNumber,
                    episode: episode.episodeNumber
                )

                HStack(alignment: .top, spacing: SlateSpace.s12) {
                    Button {
                        Task {
                            await BrowsePlaybackHelpers.playVodItem(
                                store: store,
                                itemKey: detail.item.itemKey,
                                episode: episode
                            )
                        }
                    } label: {
                        HStack(alignment: .top, spacing: SlateSpace.s12) {
                            ZStack {
                                SlateColors.cardElevated
                                Text("\(episode.episodeNumber)")
                                    .font(SlateFont.section)
                                    .foregroundStyle(SlateColors.inkMuted)

                                if let url = episode.stillURL {
                                    AsyncImage(url: url) { phase in
                                        if case .success(let image) = phase {
                                            image
                                                .resizable()
                                                .scaledToFill()
                                        }
                                    }
                                }
                            }
                            .frame(width: 112, height: 63)
                            .clipped()
                            .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))

                            VStack(alignment: .leading, spacing: SlateSpace.s4) {
                                HStack(spacing: SlateSpace.s6) {
                                    Text("E\(episode.episodeNumber)")
                                        .font(SlateFont.caption)
                                        .foregroundStyle(SlateColors.inkMuted)
                                    if !episode.durationLabel.isEmpty {
                                        Text("· \(episode.durationLabel)")
                                            .font(SlateFont.caption)
                                            .foregroundStyle(SlateColors.inkMuted)
                                    }
                                    if let dlRow {
                                        Image(systemName: BrowseDownloadHelpers.badge(for: dlRow).systemImage)
                                            .font(.system(size: 10, weight: .bold))
                                            .foregroundStyle(BrowseDownloadHelpers.badge(for: dlRow).tint)
                                    }
                                }

                                Text(episode.title.isEmpty ? "Episode \(episode.episodeNumber)" : episode.title)
                                    .font(SlateFont.rowTitle)
                                    .foregroundStyle(SlateColors.inkPrimary)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)

                                if !episode.overview.isEmpty {
                                    Text(episode.overview)
                                        .font(SlateFont.caption)
                                        .foregroundStyle(SlateColors.inkSecondary)
                                        .lineLimit(2)
                                        .multilineTextAlignment(.leading)
                                }
                            }

                            Spacer(minLength: 0)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(SlatePressButtonStyle())

                    TouchIconButton(
                        systemImage: "ellipsis",
                        accessibilityLabel: "Episode options",
                        tint: SlateColors.inkSecondary,
                        action: { episodeForMenu = episode }
                    )
                }
                .padding(.horizontal, edge)
                .padding(.vertical, SlateSpace.s10)

                Rectangle()
                    .fill(SlateColors.hairlineSubtle)
                    .frame(height: SlateSize.hairline)
                    .padding(.leading, edge)
            }
        }
    }

    // MARK: - Sheets

    private var sourcesSheet: some View {
        BrowseMenuSheetView(
            title: "Sources",
            actions: streams.enumerated().map { index, option in
                BrowseSheetAction(
                    BrowseFormatHelpers.sourceLabel(option, index: index),
                    subtitle: option.rawTitle,
                    isSelected: index == selectedSourceIndex
                ) {
                    selectedSourceIndex = index
                    showSourcesSheet = false
                    if let detail {
                        playItem(detail: detail, startFromBeginning: false)
                    }
                }
            },
            onDismiss: { showSourcesSheet = false }
        )
        .presentationDetents([.medium, .large])
    }

    private var moreSheet: some View {
        let title = detail?.item.title ?? "Options"
        var actions: [BrowseSheetAction] = []

        if let detail {
            if !formFactor.isTablet && isResuming {
                actions.append(BrowseSheetAction("Start over", systemImage: "arrow.counterclockwise") {
                    showMoreSheet = false
                    playItem(detail: detail, startFromBeginning: true)
                })
            }

            if streams.count > 1 {
                actions.append(BrowseSheetAction("Sources", systemImage: "square.stack") {
                    showMoreSheet = false
                    showSourcesSheet = true
                })
            }

            actions.append(BrowseSheetAction(
                "Thumbs down",
                systemImage: vote < 0 ? "hand.thumbsdown.fill" : "hand.thumbsdown",
                isSelected: vote < 0
            ) {
                showMoreSheet = false
                Task {
                    let next = vote < 0 ? 0 : -1
                    vote = next
                    await store.setVote(itemKey: detail.item.itemKey, vote: next)
                }
            })

            if isResuming {
                actions.append(BrowseSheetAction(
                    "Remove from Continue Watching",
                    systemImage: "xmark.circle",
                    isDestructive: true
                ) {
                    showMoreSheet = false
                    Task {
                        await store.removeFromContinueWatching(itemKey: detail.item.itemKey)
                        store.showToast("Removed from Continue Watching")
                    }
                })
            }

            if !seasons.isEmpty {
                actions.append(BrowseSheetAction(
                    selectedSeasonNumber == 0 ? "Download specials" : "Download season \(selectedSeasonNumber)",
                    systemImage: "arrow.down",
                    isLocked: !store.isPremium
                ) {
                    showMoreSheet = false
                    enqueueSeasonDownload(detail: detail)
                })
            }
        }

        return BrowseMenuSheetView(
            title: title,
            actions: actions,
            onDismiss: { showMoreSheet = false }
        )
        .presentationDetents([.medium])
    }

    private func episodeMenuSheet(episode: SwiftEpisode) -> some View {
        let title = "S\(episode.seasonNumber) E\(episode.episodeNumber)" +
            (episode.title.isEmpty ? "" : " · \(episode.title)")

        return BrowseMenuSheetView(
            title: title,
            actions: [
                BrowseSheetAction("Play", systemImage: "play.fill") {
                    episodeForMenu = nil
                    if let detail {
                        Task {
                            await BrowsePlaybackHelpers.playVodItem(
                                store: store,
                                itemKey: detail.item.itemKey,
                                episode: episode
                            )
                        }
                    }
                },
                BrowseSheetAction(
                    "Download episode",
                    systemImage: "arrow.down",
                    isLocked: !store.isPremium
                ) {
                    episodeForMenu = nil
                    if let detail {
                        enqueueEpisodeDownload(detail: detail, episode: episode)
                    }
                },
            ],
            onDismiss: { episodeForMenu = nil }
        )
        .presentationDetents([.medium])
    }

    private var premiumSheet: some View {
        VStack(spacing: SlateSpace.s16) {
            Image(systemName: "lock.fill")
                .font(.system(size: 28, weight: .semibold))
                .foregroundStyle(SlateColors.inkPrimary)

            Text("Downloads require Premium")
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)

            Text("Save movies and episodes for offline playback with SLATE Premium.")
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)

            TouchPrimaryButton("View Premium", fullWidth: true) {
                showPremiumSheet = false
                store.activeOverlay = .premium
            }

            TouchSecondaryButton("Not now") {
                showPremiumSheet = false
            }
        }
        .padding(SlateSpace.s24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(SlateColors.card.ignoresSafeArea())
        .presentationDetents([.medium])
        .presentationBackground(SlateColors.card)
    }

    // MARK: - Actions & Loading

    private func loadDetail() async {
        isLoading = true
        defer { isLoading = false }

        async let detailTask = store.getItemDetail(itemKey: itemKey)
        async let streamsTask = store.getStreamsForItem(itemKey: itemKey)
        let (loadedDetail, loadedStreams) = await (detailTask, streamsTask)

        detail = loadedDetail
        if let loadedDetail {
            isSaved = loadedDetail.isSaved
            vote = loadedDetail.vote
            isWatched = loadedDetail.resumeDurationMs > 0 &&
                Double(loadedDetail.resumePositionMs) / Double(loadedDetail.resumeDurationMs) >= 0.9
            streams = loadedStreams.isEmpty ? loadedDetail.sources : loadedStreams
            selectedSourceIndex = streams.firstIndex(where: \.isPrimary) ?? 0

            if loadedDetail.item.mediaType == .series {
                let loadedSeasons = await store.getEpisodesForSeries(itemKey: itemKey)
                seasons = loadedSeasons
                if loadedDetail.resumeSeasonNumber > 0,
                   loadedSeasons.contains(where: { $0.seasonNumber == loadedDetail.resumeSeasonNumber }) {
                    selectedSeasonNumber = loadedDetail.resumeSeasonNumber
                } else if let first = loadedSeasons.first {
                    selectedSeasonNumber = first.seasonNumber
                }
            }

            moreLikeThis = await store.getMoreLikeThis(itemKey: itemKey, shownKeys: [])
        }
    }

    private func playItem(detail: SwiftItemDetail, startFromBeginning: Bool) {
        let preferred = streams.indices.contains(selectedSourceIndex) ? streams[selectedSourceIndex] : nil
        Task {
            await BrowsePlaybackHelpers.playVodItem(
                store: store,
                itemKey: detail.item.itemKey,
                startFromBeginning: startFromBeginning,
                preferredStream: preferred,
                episode: startFromBeginning ? nil : resumeEpisode
            )
        }
    }

    private func enqueueMovieDownload(detail: SwiftItemDetail) {
        guard store.isPremium else {
            showPremiumSheet = true
            return
        }
        guard let stream = streams.indices.contains(selectedSourceIndex) ? streams[selectedSourceIndex] : streams.first else {
            store.showToast("No stream available to download", isError: true)
            return
        }
        Task {
            let id = await store.enqueueDownload(
                itemKey: detail.item.itemKey,
                title: detail.item.title,
                mediaType: detail.item.mediaType,
                streamUrl: stream.streamUrl,
                posterUrl: detail.item.posterUrl,
                playlistId: stream.playlistId
            )
            store.showToast(id != nil ? "Download queued" : "Could not queue download", isError: id == nil)
        }
    }

    private func enqueueEpisodeDownload(detail: SwiftItemDetail, episode: SwiftEpisode) {
        guard store.isPremium else {
            showPremiumSheet = true
            return
        }
        Task {
            let id = await store.enqueueDownload(
                itemKey: detail.item.itemKey,
                title: "\(detail.item.title) · S\(episode.seasonNumber) E\(episode.episodeNumber)",
                mediaType: .series,
                streamUrl: episode.streamUrl,
                posterUrl: detail.item.posterUrl,
                seasonNum: episode.seasonNumber,
                episodeNum: episode.episodeNumber,
                playlistId: streams.first?.playlistId ?? 0
            )
            store.showToast(id != nil ? "Episode queued for download" : "Could not queue download", isError: id == nil)
        }
    }

    private func enqueueSeasonDownload(detail: SwiftItemDetail) {
        guard store.isPremium else {
            showPremiumSheet = true
            return
        }
        let episodes = activeSeasonEpisodes
        guard !episodes.isEmpty else { return }
        Task {
            var count = 0
            for episode in episodes {
                let alreadyQueued = BrowseDownloadHelpers.find(
                    in: store.downloads,
                    itemKey: detail.item.itemKey,
                    season: episode.seasonNumber,
                    episode: episode.episodeNumber
                ) != nil
                if alreadyQueued { continue }

                if await store.enqueueDownload(
                    itemKey: detail.item.itemKey,
                    title: "\(detail.item.title) · S\(episode.seasonNumber) E\(episode.episodeNumber)",
                    mediaType: .series,
                    streamUrl: episode.streamUrl,
                    posterUrl: detail.item.posterUrl,
                    seasonNum: episode.seasonNumber,
                    episodeNum: episode.episodeNumber,
                    playlistId: streams.first?.playlistId ?? 0
                ) != nil {
                    count += 1
                }
            }
            store.showToast(count > 0 ? "Queued \(count) episodes" : "Season already queued")
        }
    }
}
