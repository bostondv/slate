import SwiftUI

public struct SearchScreenView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var query: String = ""
    @State private var results: SwiftSearchResults = SwiftSearchResults()
    @State private var searchPicks: [SwiftHomeShelf] = []
    @State private var isSearching = false
    @State private var debounceTask: Task<Void, Never>?

    private let minQueryLength = 2
    private let debounceNanoseconds: UInt64 = 250_000_000

    public init() {}

    private var trimmedQuery: String {
        query.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    public var body: some View {
        let isTablet = formFactor.isTablet

        VStack(spacing: 0) {
            searchBar(isTablet: isTablet)

            GeometryReader { geo in
                ScrollView(.vertical, showsIndicators: false) {
                    LazyVStack(alignment: .leading, spacing: SlateSpace.s8) {
                        if trimmedQuery.isEmpty {
                            recentSearchesSection(isTablet: isTablet)
                            if !searchPicks.isEmpty {
                                searchPicksSection
                            }
                        } else if trimmedQuery.count < minQueryLength {
                            hintText("Keep typing.")
                        } else if isSearching && results.isEmpty {
                            VStack {
                                SlateSpinner(size: 36)
                            }
                            .frame(maxWidth: .infinity, minHeight: 160)
                        } else if results.isEmpty {
                            hintText("No matches for \"\(trimmedQuery)\".")
                        } else {
                            resultsSection(isTablet: isTablet, availableWidth: geo.size.width)
                            if isTablet && !store.recentSearches.isEmpty {
                                recentSearchesSection(isTablet: true)
                            }
                        }
                    }
                    .padding(.bottom, SlateSpace.s32)
                }
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onChange(of: query) { _, newValue in
            scheduleSearch(for: newValue)
        }
        .onDisappear {
            debounceTask?.cancel()
        }
        .task(id: store.activeProfileId) {
            searchPicks = await store.getSearchPicks()
        }
    }

    // MARK: - Search Bar

    private func searchBar(isTablet: Bool) -> some View {
        let edge = touchEdge(for: formFactor)

        return HStack(spacing: SlateSpace.s4) {
            if !isTablet {
                TouchIconButton(
                    systemImage: "chevron.left",
                    accessibilityLabel: "Back",
                    action: { store.returnFromTransientTab() }
                )
            }

            HStack(spacing: SlateSpace.s4) {
                TouchTextField(
                    placeholder: "Search movies, series, channels",
                    text: $query,
                    leadingSystemImage: "magnifyingglass",
                    onSubmit: {
                        runSearchNow(trimmedQuery)
                    }
                )

                if !query.isEmpty {
                    TouchIconButton(
                        systemImage: "xmark",
                        accessibilityLabel: "Clear",
                        tint: SlateColors.inkSecondary,
                        action: {
                            query = ""
                            results = SwiftSearchResults()
                            isSearching = false
                            debounceTask?.cancel()
                        }
                    )
                }
            }
            .frame(maxWidth: 720)

            Spacer(minLength: 0)
        }
        .padding(.leading, isTablet ? edge : SlateSpace.s4)
        .padding(.trailing, edge)
        .padding(.top, SlateSpace.s8)
        .padding(.bottom, SlateSpace.s8)
    }

    // MARK: - Recent Searches

    @ViewBuilder
    private func recentSearchesSection(isTablet: Bool) -> some View {
        let edge = touchEdge(for: formFactor)

        if store.recentSearches.isEmpty {
            if searchPicks.isEmpty {
                hintText("Find movies, series and live channels.")
            }
        } else {
            TouchSectionHeader(title: "Recent searches", accent: SlateColors.inkPrimary)

            if isTablet {
                TouchFlowLayout(spacing: SlateSpace.s8, lineSpacing: SlateSpace.s8) {
                    ForEach(store.recentSearches, id: \.self) { entry in
                        TouchChip(title: entry, selected: false) {
                            applyRecentSearch(entry)
                        }
                    }

                    TouchSecondaryButton("Clear history") {
                        store.clearRecentSearches()
                    }
                }
                .padding(.horizontal, edge)
            } else {
                ForEach(store.recentSearches, id: \.self) { entry in
                    Button {
                        applyRecentSearch(entry)
                    } label: {
                        HStack(spacing: SlateSpace.s12) {
                            Image(systemName: "clock.arrow.circlepath")
                                .font(.system(size: 16, weight: .medium))
                                .foregroundStyle(SlateColors.inkSecondary)

                            Text(entry)
                                .font(SlateFont.rowTitle)
                                .foregroundStyle(SlateColors.inkPrimary)
                                .lineLimit(1)

                            Spacer()
                        }
                        .padding(.horizontal, edge)
                        .frame(minHeight: SlateSize.buttonMinHeight)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(SlatePressButtonStyle())

                    Rectangle()
                        .fill(SlateColors.hairlineSubtle)
                        .frame(height: SlateSize.hairline)
                        .padding(.leading, edge)
                }

                TouchSecondaryButton("Clear history") {
                    store.clearRecentSearches()
                }
                .padding(.horizontal, SlateSpace.s4)
            }
        }
    }

    // MARK: - Picks Before Typing

    @ViewBuilder
    private var searchPicksSection: some View {
        let savedKeys = Set(store.savedItems.map(\.itemKey))
        let continueKeys = Set(store.continueWatching.map(\.itemKey))
        ForEach(searchPicks) { shelf in
            TouchFeedShelf(
                shelf: BrowseShelfModel(shelf: shelf),
                onOpenDetail: { key in
                    store.pushDetail(.item(itemKey: key))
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
                onRemoveContinueWatching: { key in
                    Task {
                        await store.removeFromContinueWatching(itemKey: key)
                    }
                },
                savedKeys: savedKeys,
                continueWatchingKeys: continueKeys,
                downloads: store.downloads
            )
        }
    }

    // MARK: - Search Results

    @ViewBuilder
    private func resultsSection(isTablet: Bool, availableWidth: CGFloat) -> some View {
        let edge = touchEdge(for: formFactor)

        if isTablet {
            let hasBoth = !results.movies.isEmpty && !results.series.isEmpty
            if hasBoth && availableWidth >= 840 {
                HStack(alignment: .top, spacing: SlateSpace.s16) {
                    tabletPosterShelf(title: "Movies", accent: SlateColors.accentMovie, items: results.movies, tag: "MOVIE")
                        .frame(maxWidth: .infinity)
                    tabletPosterShelf(title: "Series", accent: SlateColors.accentSeries, items: results.series, tag: "SERIES")
                        .frame(maxWidth: .infinity)
                }
            } else {
                if !results.movies.isEmpty {
                    tabletPosterShelf(title: "Movies", accent: SlateColors.accentMovie, items: results.movies, tag: "MOVIE")
                }
                if !results.series.isEmpty {
                    tabletPosterShelf(title: "Series", accent: SlateColors.accentSeries, items: results.series, tag: "SERIES")
                }
            }
        } else {
            if !results.movies.isEmpty {
                TouchSectionHeader(
                    title: "Movies",
                    accent: SlateColors.accentMovie,
                    tag: "MOVIE",
                    trailing: "\(results.movies.count)"
                )
                ForEach(results.movies) { item in
                    phonePosterRow(item)
                }
            }

            if !results.series.isEmpty {
                TouchSectionHeader(
                    title: "Series",
                    accent: SlateColors.accentSeries,
                    tag: "SERIES",
                    trailing: "\(results.series.count)"
                )
                ForEach(results.series) { item in
                    phonePosterRow(item)
                }
            }
        }

        if !results.liveChannels.isEmpty {
            TouchSectionHeader(
                title: "Live TV",
                accent: SlateColors.stateLive,
                tag: "LIVE TV",
                trailing: "\(results.liveChannels.count)"
            )

            if isTablet {
                let colCount = availableWidth >= 960 ? 3 : 2
                let columns = Array(repeating: GridItem(.flexible(), spacing: SlateSpace.s12), count: colCount)
                LazyVGrid(columns: columns, spacing: SlateSpace.s8) {
                    ForEach(results.liveChannels) { channel in
                        channelResultRow(channel)
                    }
                }
                .padding(.horizontal, edge)
            } else {
                ForEach(results.liveChannels) { channel in
                    channelResultRow(channel)
                        .padding(.horizontal, edge)
                }
            }
        }
    }

    private func tabletPosterShelf(title: String, accent: Color, items: [SwiftMediaItem], tag: String) -> some View {
        let edge = touchEdge(for: formFactor)

        return VStack(alignment: .leading, spacing: 0) {
            TouchSectionHeader(
                title: title,
                accent: accent,
                tag: tag,
                trailing: "\(items.count)"
            )

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: SlateSpace.s12) {
                    ForEach(items) { item in
                        VStack(alignment: .leading, spacing: SlateSpace.s4) {
                            TouchPosterCard(
                                title: item.title,
                                posterURL: item.posterURL,
                                width: 140,
                                downloadBadge: BrowseDownloadHelpers.badge(for: store.downloads, itemKey: item.itemKey),
                                caption: item.title,
                                onTap: { openItem(item) }
                            )

                            TouchRatedText(
                                facts: item.year > 0 ? String(item.year) : "",
                                rating: item.rating,
                                font: SlateFont.caption,
                                lineLimit: 1
                            )
                        }
                        .frame(width: 140, alignment: .leading)
                    }
                }
                .padding(.horizontal, edge)
                .padding(.vertical, SlateSpace.s4)
            }
        }
    }

    private func phonePosterRow(_ item: SwiftMediaItem) -> some View {
        let edge = touchEdge(for: formFactor)
        var factsParts: [String] = []
        if item.year > 0 { factsParts.append(String(item.year)) }
        if item.mediaType == .movie && item.runtimeMinutes > 0 {
            factsParts.append(BrowseFormatHelpers.formatRuntimeMinutes(item.runtimeMinutes))
        }

        return Button {
            openItem(item)
        } label: {
            HStack(spacing: SlateSpace.s14) {
                ZStack {
                    SlateColors.cardElevated
                    if let url = item.posterURL {
                        AsyncImage(url: url) { phase in
                            if case .success(let image) = phase {
                                image
                                    .resizable()
                                    .scaledToFill()
                            }
                        }
                    }
                }
                .frame(width: 54, height: 81)
                .clipped()
                .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))

                VStack(alignment: .leading, spacing: SlateSpace.s4) {
                    Text(item.title)
                        .font(SlateFont.button)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)

                    TouchRatedText(
                        facts: factsParts.joined(separator: " · "),
                        rating: item.rating,
                        font: SlateFont.meta,
                        lineLimit: 1
                    )
                }

                Spacer(minLength: 0)
            }
            .padding(.horizontal, edge)
            .padding(.vertical, SlateSpace.s6)
            .contentShape(Rectangle())
        }
        .buttonStyle(SlatePressButtonStyle())
    }

    private func channelResultRow(_ channel: SwiftLiveChannel) -> some View {
        let channelLabel = [channel.channelNum > 0 ? String(channel.channelNum) : nil, channel.name]
            .compactMap { $0 }
            .joined(separator: " ")

        return Button {
            store.recordRecentSearch(trimmedQuery)
            BrowsePlaybackHelpers.playLive(store: store, channel: channel)
        } label: {
            HStack(spacing: SlateSpace.s12) {
                TouchChannelLogo(url: channel.logoURL, name: channel.name, size: 48)

                VStack(alignment: .leading, spacing: SlateSpace.s2) {
                    Text(channel.nowTitle.isEmpty ? channel.name : channel.nowTitle)
                        .font(SlateFont.rowTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)

                    Text(channel.nowTitle.isEmpty ? channelLabel : "\(channelLabel) · LIVE")
                        .font(SlateFont.caption)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(1)
                }

                Spacer(minLength: 0)
            }
            .padding(.vertical, SlateSpace.s8)
            .contentShape(Rectangle())
        }
        .buttonStyle(SlatePressButtonStyle())
    }

    private func hintText(_ text: String) -> some View {
        Text(text)
            .font(SlateFont.body)
            .foregroundStyle(SlateColors.inkSecondary)
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.vertical, SlateSpace.s12)
    }

    // MARK: - Search Execution

    private func scheduleSearch(for text: String) {
        debounceTask?.cancel()
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)

        guard trimmed.count >= minQueryLength else {
            isSearching = false
            results = SwiftSearchResults(query: trimmed)
            return
        }

        isSearching = true
        debounceTask = Task {
            try? await Task.sleep(nanoseconds: debounceNanoseconds)
            guard !Task.isCancelled else { return }
            let found = await store.search(query: trimmed)
            guard !Task.isCancelled else { return }
            results = found
            isSearching = false
        }
    }

    private func runSearchNow(_ text: String) {
        debounceTask?.cancel()
        guard text.count >= minQueryLength else { return }
        store.recordRecentSearch(text)
        isSearching = true
        debounceTask = Task {
            let found = await store.search(query: text)
            guard !Task.isCancelled else { return }
            results = found
            isSearching = false
        }
    }

    private func applyRecentSearch(_ entry: String) {
        query = entry
        runSearchNow(entry)
    }

    private func openItem(_ item: SwiftMediaItem) {
        store.recordRecentSearch(trimmedQuery)
        store.pushDetail(.item(itemKey: item.itemKey))
    }
}
