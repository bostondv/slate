import SwiftUI

public struct CatalogScreenView: View {
    public let mediaType: SlateMediaType

    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var selectedTab: CatalogSubTab = .discover
    @State private var categories: [SwiftVodCategory] = []
    @State private var totalCount: Int = 0
    @State private var selectedGenreId: String = ""
    @State private var selectedProviderId: String = BrowseFilterCatalog.streamingProviders.first?.id ?? "netflix"
    @State private var selectedCategoryKey: String? = nil
    @State private var sort: CatalogSort = .newest
    @State private var showSortSheet = false

    @State private var discoverHero: BrowseHeroModel?
    @State private var discoverShelves: [BrowseShelfModel] = []
    @State private var streamingShelves: [BrowseShelfModel] = []
    @State private var gridItems: [SwiftMediaItem] = []
    @State private var allPoolItems: [SwiftMediaItem] = []
    @State private var isLoading = false
    @State private var isLoadingMore = false
    @State private var hasMorePages = true

    private let pageSize = 60

    public init(mediaType: SlateMediaType) {
        self.mediaType = mediaType
    }

    private var headingTitle: String {
        mediaType == .series ? "SERIES" : "MOVIES"
    }

    private var accentColor: Color {
        mediaType == .series ? SlateColors.accentSeries : SlateColors.accentMovie
    }

    private var genrePicks: [BrowseFilterPick] {
        mediaType == .series ? BrowseFilterCatalog.seriesGenres : BrowseFilterCatalog.movieGenres
    }

    public var body: some View {
        VStack(spacing: 0) {
            TouchPageHeader(title: headingTitle) {
                if totalCount > 0 {
                    Text(BrowseFormatHelpers.formatCount(totalCount))
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                }
            }

            TouchTabStrip(
                tabs: CatalogSubTab.titles,
                selectedIndex: selectedTab.rawValue,
                useRgbBar: true,
                onSelect: { index in
                    if let next = CatalogSubTab(rawValue: index) {
                        selectedTab = next
                    }
                }
            )

            Rectangle()
                .fill(SlateColors.hairlineSubtle)
                .frame(height: SlateSize.hairline)

            Group {
                switch selectedTab {
                case .discover:
                    discoverContent
                case .genres:
                    browseLayout(picks: genrePicks, selectedId: selectedGenreId) { pickId in
                        selectedGenreId = pickId
                        Task { await loadFilteredGrid(reset: true) }
                    }
                case .streaming:
                    if !streamingShelves.isEmpty {
                        streamingShelvesLayout
                    } else {
                        browseLayout(picks: BrowseFilterCatalog.streamingProviders, selectedId: selectedProviderId) { pickId in
                            selectedProviderId = pickId
                            Task { await loadStreamingTab() }
                        }
                    }
                case .all:
                    allBrowseLayout
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .sheet(isPresented: $showSortSheet) {
            BrowseMenuSheetView(
                title: "Sort",
                actions: CatalogSort.allCases.map { choice in
                    BrowseSheetAction(
                        choice.title,
                        isSelected: choice == sort
                    ) {
                        sort = choice
                        showSortSheet = false
                        Task { await loadActiveTab(reset: true) }
                    }
                },
                onDismiss: { showSortSheet = false }
            )
            .presentationDetents([.medium])
        }
        .task(id: "\(mediaType.rawValue)-\(store.playlists.count)-\(store.activeProfileId)") {
            await loadInitialData()
        }
        .onChange(of: selectedTab) { _, _ in
            Task { await loadActiveTab(reset: true) }
        }
    }

    // MARK: - Discover Tab

    @ViewBuilder
    private var discoverContent: some View {
        let noun = mediaType == .series ? "series" : "movies"

        if isLoading && discoverShelves.isEmpty {
            loadingView
        } else if discoverShelves.isEmpty && discoverHero == nil {
            TouchEmptyState(
                title: totalCount > 0 ? "Nothing to discover yet" : "No \(noun) yet",
                message: totalCount > 0
                    ? "Your \(noun) are listed under All."
                    : "Titles from your playlist appear here after it syncs.",
                actionTitle: totalCount > 0 ? "Browse All" : nil,
                onAction: totalCount > 0 ? { selectedTab = .all } : nil
            )
        } else {
            let savedKeys = Set(store.savedItems.map(\.itemKey))
            let continueKeys = Set(store.continueWatching.map(\.itemKey))

            GeometryReader { geo in
                ScrollView(.vertical, showsIndicators: false) {
                    LazyVStack(alignment: .leading, spacing: SlateSpace.s8) {
                        if let hero = discoverHero {
                            TouchHeroView(
                                hero: hero,
                                containerHeight: geo.size.height,
                                compact: true,
                                onPlay: {
                                    BrowsePlaybackHelpers.playHero(store: store, hero: hero)
                                },
                                onDetails: {
                                    store.pushDetail(.item(itemKey: hero.itemKey))
                                }
                            )
                        }

                        ForEach(discoverShelves) { shelf in
                            TouchFeedShelf(
                                shelf: shelf,
                                onOpenDetail: { itemKey in
                                    store.pushDetail(.item(itemKey: itemKey))
                                },
                                onPlayVod: { item in
                                    Task {
                                        await BrowsePlaybackHelpers.playVodItem(store: store, itemKey: item.itemKey)
                                    }
                                },
                                onPlayLive: { channel in
                                    BrowsePlaybackHelpers.playLive(store: store, channel: channel)
                                },
                                onToggleSave: { item in
                                    Task {
                                        let saved = await store.toggleSaved(item: item)
                                        store.showToast(saved ? "Saved to Library" : "Removed from Saved")
                                    }
                                },
                                onRemoveContinueWatching: { itemKey in
                                    Task {
                                        await store.removeFromContinueWatching(itemKey: itemKey)
                                    }
                                },
                                savedKeys: savedKeys,
                                continueWatchingKeys: continueKeys,
                                downloads: store.downloads
                            )
                        }
                    }
                    .padding(.bottom, SlateSpace.s32)
                }
            }
        }
    }

    // MARK: - Genres / Streaming / All Layout

    @ViewBuilder
    private func browseLayout(
        picks: [BrowseFilterPick],
        selectedId: String,
        onSelect: @escaping (String) -> Void
    ) -> some View {
        if formFactor.isTablet {
            HStack(spacing: 0) {
                ScrollView(.vertical, showsIndicators: false) {
                    LazyVStack(alignment: .leading, spacing: 0) {
                        ForEach(picks) { pick in
                            sidebarPickRow(
                                label: pick.label,
                                isSelected: pick.id == selectedId,
                                accent: selectedTab == .streaming ? BrowseFilterCatalog.providerAccent(for: pick.id) : accentColor,
                                action: { onSelect(pick.id) }
                            )
                        }
                    }
                    .padding(.leading, touchEdge(for: formFactor))
                    .padding(.vertical, SlateSpace.s8)
                }
                .frame(width: 200)

                Rectangle()
                    .fill(SlateColors.hairlineSubtle)
                    .frame(width: SlateSize.hairline)

                posterGridContent
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        } else {
            VStack(spacing: 0) {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(spacing: SlateSpace.s8) {
                        ForEach(picks) { pick in
                            TouchChip(
                                title: pick.label,
                                selected: pick.id == selectedId,
                                action: { onSelect(pick.id) }
                            )
                        }
                    }
                    .padding(.horizontal, touchEdge(for: formFactor))
                    .padding(.vertical, SlateSpace.s8)
                }

                posterGridContent
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
    }

    @ViewBuilder
    private var allBrowseLayout: some View {
        let folderPicks: [BrowseFilterPick] = [BrowseFilterPick(id: "", label: "All")] +
            categories.map { BrowseFilterPick(id: $0.key, label: $0.name) }
        let activeId = selectedCategoryKey ?? ""

        browseLayout(picks: folderPicks, selectedId: activeId) { pickId in
            selectedCategoryKey = pickId.isEmpty ? nil : pickId
            Task { await loadAllGrid(reset: true) }
        }
    }

    private func sidebarPickRow(
        label: String,
        isSelected: Bool,
        accent: Color,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: SlateSpace.s8) {
                Rectangle()
                    .fill(isSelected ? accent : .clear)
                    .frame(width: 3, height: 22)

                Text(label)
                    .font(SlateFont.button)
                    .foregroundStyle(isSelected ? SlateColors.inkPrimary : SlateColors.inkSecondary)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)

                Spacer(minLength: 0)
            }
            .padding(.trailing, SlateSpace.s12)
            .frame(minHeight: SlateSize.buttonMinHeight)
            .contentShape(Rectangle())
        }
        .buttonStyle(SlatePressButtonStyle())
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    // MARK: - Adaptive Poster Grid

    @ViewBuilder
    private var posterGridContent: some View {
        if isLoading && gridItems.isEmpty {
            loadingView
        } else if gridItems.isEmpty {
            TouchEmptyState(
                title: "Nothing here yet",
                message: "No matching \(mediaType == .series ? "series" : "movies") found in your playlist."
            )
        } else {
            let minCardWidth: CGFloat = formFactor.isTablet ? 128 : 104
            let edge = touchEdge(for: formFactor)
            let columns = [GridItem(.adaptive(minimum: minCardWidth, maximum: minCardWidth + 44), spacing: SlateSpace.s12)]
            let savedKeys = Set(store.savedItems.map(\.itemKey))
            let noun = mediaType == .series ? "series" : (gridItems.count == 1 ? "movie" : "movies")

            VStack(spacing: 0) {
                HStack(spacing: SlateSpace.s8) {
                    Text("\(BrowseFormatHelpers.formatCount(gridItems.count))\(hasMorePages && selectedTab == .all ? "+" : "") \(noun)")
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)

                    Spacer()

                    Button {
                        showSortSheet = true
                    } label: {
                        HStack(spacing: SlateSpace.s4) {
                            Text(sort.title)
                                .font(SlateFont.rowTitle)
                                .foregroundStyle(SlateColors.inkPrimary)
                            Image(systemName: "chevron.down")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(SlateColors.inkPrimary)
                        }
                        .frame(minHeight: SlateSize.minTouchTarget)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, edge)

                ScrollView(.vertical, showsIndicators: false) {
                    LazyVGrid(columns: columns, spacing: SlateSpace.s16) {
                        ForEach(gridItems) { item in
                            let isSaved = savedKeys.contains(item.itemKey)
                            let badge = BrowseDownloadHelpers.badge(for: store.downloads, itemKey: item.itemKey)

                            TouchPosterCard(
                                title: item.title,
                                posterURL: item.posterURL,
                                progress: item.progressFraction > 0 ? item.progressFraction : nil,
                                downloadBadge: badge,
                                caption: item.title,
                                subcaption: item.year > 0 ? String(item.year) : nil,
                                onTap: {
                                    store.pushDetail(.item(itemKey: item.itemKey))
                                }
                            ) {
                                Button {
                                    Task {
                                        await BrowsePlaybackHelpers.playVodItem(store: store, itemKey: item.itemKey)
                                    }
                                } label: {
                                    Label("Play", systemImage: "play.fill")
                                }

                                Button {
                                    store.pushDetail(.item(itemKey: item.itemKey))
                                } label: {
                                    Label("Details", systemImage: "info.circle")
                                }

                                Button {
                                    Task {
                                        let saved = await store.toggleSaved(item: item)
                                        store.showToast(saved ? "Saved to Library" : "Removed from Saved")
                                    }
                                } label: {
                                    Label(isSaved ? "Remove from Saved" : "Save", systemImage: isSaved ? "bookmark.slash" : "bookmark")
                                }
                            }
                            .onAppear {
                                if item.id == gridItems.last?.id {
                                    Task { await loadMoreIfNeeded() }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, edge)
                    .padding(.top, SlateSpace.s4)
                    .padding(.bottom, SlateSpace.s32)

                    if isLoadingMore {
                        SlateSpinner(size: 28)
                            .padding(.bottom, SlateSpace.s24)
                    }
                }
            }
        }
    }

    private var loadingView: some View {
        VStack {
            SlateSpinner(size: 36)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - Data Loading

    @ViewBuilder
    private var streamingShelvesLayout: some View {
        let savedKeys = Set(store.savedItems.map(\.itemKey))
        let continueKeys = Set(store.continueWatching.map(\.itemKey))

        VStack(spacing: 0) {
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: SlateSpace.s8) {
                    ForEach(BrowseFilterCatalog.streamingProviders) { pick in
                        TouchChip(
                            title: pick.label,
                            selected: pick.id == selectedProviderId,
                            action: {
                                selectedProviderId = pick.id
                                Task { await loadStreamingTab() }
                            }
                        )
                    }
                }
                .padding(.horizontal, touchEdge(for: formFactor))
                .padding(.vertical, SlateSpace.s8)
            }

            ScrollView(.vertical, showsIndicators: false) {
                LazyVStack(alignment: .leading, spacing: SlateSpace.s8) {
                    ForEach(streamingShelves) { shelf in
                        TouchFeedShelf(
                            shelf: shelf,
                            onOpenDetail: { itemKey in
                                store.pushDetail(.item(itemKey: itemKey))
                            },
                            onPlayVod: { item in
                                Task {
                                    await BrowsePlaybackHelpers.playVodItem(store: store, itemKey: item.itemKey)
                                }
                            },
                            onPlayLive: { channel in
                                BrowsePlaybackHelpers.playLive(store: store, channel: channel)
                            },
                            onToggleSave: { item in
                                Task {
                                    let saved = await store.toggleSaved(item: item)
                                    store.showToast(saved ? "Saved to Library" : "Removed from Saved")
                                }
                            },
                            onRemoveContinueWatching: { itemKey in
                                Task {
                                    await store.removeFromContinueWatching(itemKey: itemKey)
                                }
                            },
                            savedKeys: savedKeys,
                            continueWatchingKeys: continueKeys,
                            downloads: store.downloads
                        )
                    }
                }
                .padding(.bottom, SlateSpace.s32)
            }
        }
    }

    private func loadInitialData() async {
        isLoading = true
        defer { isLoading = false }

        categories = await store.getVodCategories(mediaType: mediaType)

        // Use the shared Discover feed from slate-core (same shelves and order as Android)
        let feed = await store.getDiscoverFeed(mediaType: mediaType)
        discoverHero = feed.hero.map(BrowseHeroModel.init)
        discoverShelves = feed.shelves.map(BrowseShelfModel.init)

        // Estimate total count from playlist metadata when available
        let playlistTotal = store.playlists.reduce(0) { sum, playlist in
            sum + (mediaType == .series ? playlist.seriesCount : playlist.vodCount)
        }
        totalCount = max(playlistTotal, discoverShelves.reduce(0) { $0 + $1.vodItems.count })

        if selectedTab != .discover {
            await loadActiveTab(reset: true)
        }
    }

    private func loadActiveTab(reset: Bool) async {
        switch selectedTab {
        case .discover:
            break
        case .streaming:
            await loadStreamingTab()
        case .genres:
            await loadFilteredGrid(reset: reset)
        case .all:
            await loadAllGrid(reset: reset)
        }
    }

    private func loadStreamingTab() async {
        isLoading = true
        let shelves = await store.getStreamingServiceFeed(mediaType: mediaType, providerId: selectedProviderId)
        if !shelves.isEmpty {
            streamingShelves = shelves.map(BrowseShelfModel.init)
            isLoading = false
        } else {
            streamingShelves = []
            await loadFilteredGrid(reset: true)
        }
    }

    private func loadAllGrid(reset: Bool) async {
        if reset {
            isLoading = true
            hasMorePages = true
        }
        let offset = reset ? 0 : gridItems.count
        var fetched = await store.getVodItems(
            mediaType: mediaType,
            categoryId: selectedCategoryKey,
            sort: sort.coreSortKey,
            limit: pageSize,
            offset: offset
        )
        if sort == .recommended {
            fetched = await store.sortRecommended(mediaType: mediaType, items: fetched)
        }

        if reset {
            gridItems = fetched
            isLoading = false
        } else {
            let existing = Set(gridItems.map(\.itemKey))
            let unique = fetched.filter { !existing.contains($0.itemKey) }
            gridItems.append(contentsOf: unique)
        }
        hasMorePages = fetched.count == pageSize
    }

    private func loadFilteredGrid(reset: Bool) async {
        if reset {
            isLoading = true
            hasMorePages = false
        }
        defer { isLoading = false }

        let pick: BrowseFilterPick?
        if selectedTab == .genres {
            pick = genrePicks.first { $0.id == selectedGenreId }
        } else {
            pick = BrowseFilterCatalog.streamingProviders.first { $0.id == selectedProviderId }
        }

        guard let pick else {
            gridItems = []
            return
        }

        if pick.id.isEmpty {
            await loadAllGrid(reset: reset)
            return
        }

        let matchingCategories = categories.filter { pick.matchesCategoryName($0.name) }
        var collected: [SwiftMediaItem] = []
        var seen = Set<String>()

        if !matchingCategories.isEmpty {
            for category in matchingCategories.prefix(4) {
                let batch = await store.getVodItems(
                    mediaType: mediaType,
                    categoryId: category.key,
                    sort: sort.coreSortKey,
                    limit: pageSize,
                    offset: 0
                )
                for item in batch where seen.insert(item.itemKey).inserted {
                    collected.append(item)
                }
            }
        } else {
            // Fallback filter over fetched pool by category name or title
            for item in allPoolItems where pick.matchesCategoryName(item.categoryName) {
                if seen.insert(item.itemKey).inserted {
                    collected.append(item)
                }
            }
        }

        if sort == .recommended {
            gridItems = await store.sortRecommended(mediaType: mediaType, items: collected)
        } else {
            gridItems = sort.sort(collected)
        }
    }

    private func loadMoreIfNeeded() async {
        guard selectedTab == .all || (selectedTab == .genres && selectedGenreId.isEmpty) else { return }
        guard !isLoading, !isLoadingMore, hasMorePages else { return }
        isLoadingMore = true
        defer { isLoadingMore = false }
        await loadAllGrid(reset: false)
    }

    private func makeShelf(id: String, title: String, items: [SwiftMediaItem], cue: String) -> BrowseShelfModel {
        let accent: UInt64 = mediaType == .series
            ? UInt64(SlateColors.accentSeriesHex)
            : UInt64(SlateColors.accentMovieHex)
        return BrowseShelfModel(
            id: id,
            title: title,
            mediaType: mediaType,
            accentHex: accent,
            sortCue: cue,
            vodItems: items
        )
    }
}
