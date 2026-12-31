import SwiftUI

public struct HomeScreenView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var scrollOffset: CGFloat = 0
    @State private var isRefreshingFeed = false

    public init() {}

    public var body: some View {
        let isPhone = !formFactor.isTablet
        let isScrolled = scrollOffset < -60
        let savedKeys = Set(store.savedItems.map(\.itemKey))
        let continueKeys = Set(store.continueWatching.map(\.itemKey))

        GeometryReader { geo in
            ZStack(alignment: .top) {
                SlateColors.canvas.ignoresSafeArea()

                if store.homeFeed.shelves.isEmpty && store.homeFeed.hero == nil {
                    emptyView
                } else {
                    ScrollView(.vertical, showsIndicators: false) {
                        LazyVStack(alignment: .leading, spacing: SlateSpace.s8) {
                            scrollProbe

                            if let hero = store.homeFeed.hero {
                                let heroModel = BrowseHeroModel(hero: hero)
                                TouchHeroView(
                                    hero: heroModel,
                                    containerHeight: geo.size.height,
                                    compact: false,
                                    onPlay: {
                                        BrowsePlaybackHelpers.playHero(store: store, hero: heroModel)
                                    },
                                    onDetails: heroModel.isLive ? nil : {
                                        store.pushDetail(.item(itemKey: heroModel.itemKey))
                                    }
                                )
                            } else {
                                Color.clear
                                    .frame(height: isPhone ? 64 : SlateSpace.s24)
                            }

                            ForEach(store.homeFeed.shelves) { shelf in
                                TouchFeedShelf(
                                    shelf: BrowseShelfModel(shelf: shelf),
                                    onOpenDetail: { itemKey in
                                        store.pushDetail(.item(itemKey: itemKey))
                                    },
                                    onPlayVod: { item in
                                        Task {
                                            await BrowsePlaybackHelpers.playVodItem(
                                                store: store,
                                                itemKey: item.itemKey,
                                                startFromBeginning: false
                                            )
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
                                            store.showToast("Removed from Continue Watching")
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
                    .coordinateSpace(name: "homeScroll")
                    .onPreferenceChange(BrowseScrollOffsetKey.self) { value in
                        scrollOffset = value
                    }
                    .refreshable {
                        await store.syncAllPlaylists()
                    }
                }

                // Overlay header: iPhone keeps Search & Profile reachable here, turning solid on scroll.
                if isPhone || store.isSyncing {
                    VStack(spacing: 0) {
                        if isPhone && !(store.homeFeed.shelves.isEmpty && store.homeFeed.hero == nil) {
                            TouchPageHeader(title: "Home", useRgbMark: true)
                        }

                        if store.isSyncing {
                            syncStatusLine
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .background(
                        (isScrolled && isPhone ? SlateColors.canvas : SlateColors.canvas.opacity(0))
                            .animation(reduceMotion ? nil : .easeInOut(duration: 0.18), value: isScrolled)
                    )
                }
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .task {
            if store.homeFeed.shelves.isEmpty && !store.playlists.isEmpty {
                isRefreshingFeed = true
                await store.loadHomeFeed()
                isRefreshingFeed = false
            }
        }
    }

    private var scrollProbe: some View {
        GeometryReader { proxy in
            Color.clear.preference(
                key: BrowseScrollOffsetKey.self,
                value: proxy.frame(in: .named("homeScroll")).minY
            )
        }
        .frame(height: 0)
    }

    private var syncStatusLine: some View {
        HStack(spacing: SlateSpace.s8) {
            Spacer()
            Text(store.syncStatusText.isEmpty ? "Syncing library…" : store.syncStatusText)
                .font(SlateFont.caption)
                .foregroundStyle(SlateColors.inkSecondary)
                .lineLimit(1)
            if store.syncProgress > 0 {
                Text("\(Int((min(max(store.syncProgress, 0), 1) * 100).rounded()))%")
                    .font(SlateFont.caption)
                    .foregroundStyle(SlateColors.inkMuted)
            }
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s4)
    }

    private var emptyView: some View {
        VStack(spacing: 0) {
            TouchPageHeader(title: "Home", useRgbMark: true)

            if store.isSyncing || isRefreshingFeed {
                VStack(spacing: SlateSpace.s16) {
                    SlateSpinner(size: 40)
                    Text("Getting your library ready")
                        .font(SlateFont.pageTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                    Text(store.syncStatusText.isEmpty
                        ? "Reading movies, series and channels from your playlist."
                        : store.syncStatusText)
                        .font(SlateFont.body)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .multilineTextAlignment(.center)
                }
                .padding(SlateSpace.s32)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if store.playlists.isEmpty {
                TouchEmptyState(
                    title: "Nothing to watch yet",
                    message: "Add a playlist to populate your home shelves.",
                    actionTitle: "Add playlist",
                    onAction: {
                        store.activeOverlay = .setup(isAddingSource: false)
                    }
                )
            } else {
                TouchEmptyState(
                    title: "Home is empty",
                    message: "Sync your playlist to build your shelves.",
                    actionTitle: "Sync now",
                    onAction: {
                        Task { await store.syncAllPlaylists() }
                    },
                    secondaryTitle: "Manage sources",
                    onSecondary: {
                        store.openSettings()
                    }
                )
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
