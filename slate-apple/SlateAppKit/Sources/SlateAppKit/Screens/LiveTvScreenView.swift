import SwiftUI

/// Live TV screen with Saville discipline and full Android Touch parity (strictly zero DVR/recording UI).
///
/// - Phone: 30-min `TimeStrip` + vertical channel guide (`minHeight 84pt`).
/// - Tablet: Synchronized horizontal EPG grid (`336pt/hr`, `64pt` rows, `48pt` ruler) + trailing `320pt`
///   programme details panel on wide windows (`>= 840pt`).
public struct LiveTvScreenView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var selectedTab: LiveSubTab = .guide
    @State private var selectedCategoryId: String?
    @State private var chosenMs: Int64?
    @State private var jumpToMs: Int64?
    @State private var managingGroups = false
    @State private var activeSheet: LiveSheetRoute?
    @State private var panelTarget: LiveTarget?
    @State private var nowMs: Int64 = LiveTime.nowEpochMs()
    @State private var requestedEpgIds: Set<String> = []
    @State private var pendingEpgIds: Set<String> = []
    @State private var epgFlushTask: Task<Void, Never>?

    public init() {}

    private var isKids: Bool {
        store.activeProfile?.isKids == true
    }

    private var guideSpan: LiveGuideSpan {
        LiveTime.guideSpan(nowMs: nowMs, pastMs: 0)
    }

    private var categoryChips: [LiveCategoryChip] {
        let customChips = store.customGroups.map { group in
            LiveCategoryChip(
                id: "\(LiveConstants.syntheticGroupPrefix)\(group.id)",
                title: group.name,
                customGroupId: group.id,
                playlistCategory: nil
            )
        }
        let playlistChips = store.liveCategories.map { cat in
            LiveCategoryChip(
                id: cat.key,
                title: LiveFormatting.cleanCategoryName(cat.name),
                customGroupId: nil,
                playlistCategory: cat
            )
        }
        return customChips + playlistChips
    }

    private var activeCategoryChip: LiveCategoryChip? {
        let chips = categoryChips
        if let selectedCategoryId,
           let matched = chips.first(where: { $0.id == selectedCategoryId }) {
            return matched
        }
        return chips.first
    }

    private var filteredChannels: [SwiftLiveChannel] {
        switch selectedTab {
        case .guide, .all:
            return store.liveChannels
        case .favorites:
            return store.liveChannels.filter(\.isFavorite)
        case .categories:
            guard let chip = activeCategoryChip else {
                return []
            }
            if let groupId = chip.customGroupId,
               let group = store.customGroups.first(where: { $0.id == groupId }) {
                let keys = Set(group.channelKeys)
                let byKey = Dictionary(store.liveChannels.map { ($0.channelKey, $0) }, uniquingKeysWith: { first, _ in first })
                return group.channelKeys.compactMap { keys.contains($0) ? byKey[$0] : nil }
            }
            if let cat = chip.playlistCategory {
                return store.liveChannels.filter { LiveFormatting.channelMatches(channel: $0, category: cat) }
            }
            return []
        }
    }

    private var currentLiveCountText: String? {
        guard selectedTab != .guide else { return nil }
        let count = filteredChannels.count
        guard count > 0 else { return nil }
        return "\(LiveFormatting.formatCount(count)) \(count == 1 ? "channel" : "channels")"
    }

    public var body: some View {
        Group {
            if managingGroups && !isKids {
                TouchLiveGroupsView {
                    managingGroups = false
                }
            } else {
                mainContent
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .task {
            if store.liveChannels.isEmpty {
                await store.loadLiveChannels(categoryId: nil, favoritesOnly: false)
            }
            if store.liveCategories.isEmpty {
                await store.loadLiveCategories()
            }
            if store.customGroups.isEmpty {
                await store.loadCustomGroups()
            }
            enqueueInitialEpgBatch()

            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(30))
                guard !Task.isCancelled else { break }
                nowMs = LiveTime.nowEpochMs()
            }
        }
        .onChange(of: store.activeProfileId) { _, _ in
            requestedEpgIds.removeAll()
            pendingEpgIds.removeAll()
            panelTarget = nil
            managingGroups = false
            selectedCategoryId = nil
            enqueueInitialEpgBatch()
        }
        .onChange(of: store.liveChannels.count) { _, _ in
            enqueueInitialEpgBatch()
        }
        .onDisappear {
            epgFlushTask?.cancel()
        }
        .sheet(item: $activeSheet) { route in
            sheetView(for: route)
        }
    }

    private var mainContent: some View {
        GeometryReader { geo in
            let showSidePanel = formFactor.isTablet && geo.size.width >= 840
            let openPanelTarget = showSidePanel ? refreshedTarget(panelTarget) : nil

            HStack(spacing: 0) {
                VStack(spacing: 0) {
                    headerAndTabs(showSidePanel: showSidePanel)

                    if selectedTab == .guide {
                        guideBody(showSidePanel: showSidePanel)
                    } else {
                        channelListBody(showSidePanel: showSidePanel)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                if let target = openPanelTarget {
                    TouchProgrammePanelView(
                        target: target,
                        nowMs: nowMs,
                        isKids: isKids,
                        onWatchLive: { playLive(target.channel, programmeTitle: target.programme?.title) },
                        onToggleFavorite: { toggleFavorite(target.channel) },
                        onAddToGroup: { activeSheet = .addToGroup(target.channel) },
                        onClose: { panelTarget = nil }
                    )
                }
            }
        }
    }

    private func headerAndTabs(showSidePanel: Bool) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            TouchPageHeader(title: "LIVE TV") {
                if let countText = currentLiveCountText {
                    Text(countText)
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(1)
                }

                if !isKids {
                    TouchIconButton(
                        systemImage: "slider.horizontal.3",
                        accessibilityLabel: "Manage groups",
                        tint: SlateColors.inkPrimary,
                        action: { managingGroups = true }
                    )
                }
            }

            TouchTabStrip(
                tabs: LiveSubTab.labels,
                selectedIndex: selectedTab.rawValue,
                useRgbBar: true
            ) { index in
                if let tab = LiveSubTab(rawValue: index) {
                    selectedTab = tab
                    if tab != .guide && !showSidePanel {
                        panelTarget = nil
                    }
                }
            }

            if selectedTab == .categories && !categoryChips.isEmpty {
                categoryChipRow
            }
        }
    }

    private var categoryChipRow: some View {
        let activeId = activeCategoryChip?.id

        return ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: SlateSpace.s8) {
                ForEach(categoryChips) { chip in
                    TouchChip(
                        title: chip.title,
                        selected: chip.id == activeId
                    ) {
                        selectedCategoryId = chip.id
                    }
                }
            }
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.vertical, SlateSpace.s6)
        }
        .frame(minHeight: SlateSize.minTouchTarget + SlateSpace.s12)
    }

    @ViewBuilder
    private func guideBody(showSidePanel: Bool) -> some View {
        let channels = store.liveChannels
        if channels.isEmpty {
            TouchEmptyState(
                title: isKids ? "No channels yet" : "No guide data",
                message: isKids
                    ? "A parent can add channels for this profile from Profiles."
                    : "Your playlist didn't include live channels or guide listings yet."
            )
        } else if formFactor.isTablet {
            TouchGuideGridView(
                channels: channels,
                epgByChannel: store.epgByChannel,
                span: guideSpan,
                nowMs: nowMs,
                selectedTarget: showSidePanel ? refreshedTarget(panelTarget) : nil,
                jumpToMs: jumpToMs,
                isKids: isKids,
                onJumped: { jumpToMs = nil },
                onOpenJump: { activeSheet = .jump },
                onChannelTap: { channel in
                    playLive(channel, programmeTitle: nil)
                },
                onProgrammeTap: { channel, programme in
                    if programme == nil || programme?.airsAt(nowMs) == true {
                        playLive(channel, programmeTitle: programme?.title)
                    } else {
                        showDetails(LiveTarget(channel: channel, programme: programme), showSidePanel: showSidePanel)
                    }
                },
                onHold: { target in
                    activeSheet = .menu(target)
                },
                onChannelAppear: { channel in
                    enqueueEpg(for: channel)
                }
            )
        } else {
            TouchGuideListView(
                channels: channels,
                epgByChannel: store.epgByChannel,
                span: guideSpan,
                nowMs: nowMs,
                chosenMs: chosenMs,
                isKids: isKids,
                onChooseTime: { slot in
                    chosenMs = slot
                },
                onOpenJump: { activeSheet = .jump },
                onRowTap: { channel, programme in
                    if programme == nil || programme?.airsAt(nowMs) == true {
                        playLive(channel, programmeTitle: programme?.title)
                    } else {
                        showDetails(LiveTarget(channel: channel, programme: programme), showSidePanel: showSidePanel)
                    }
                },
                onInfoTap: { channel, programme in
                    showDetails(LiveTarget(channel: channel, programme: programme), showSidePanel: showSidePanel)
                },
                onRowHold: { target in
                    activeSheet = .menu(target)
                },
                onChannelAppear: { channel in
                    enqueueEpg(for: channel)
                }
            )
        }
    }

    @ViewBuilder
    private func channelListBody(showSidePanel: Bool) -> some View {
        let channels = filteredChannels

        if channels.isEmpty {
            if selectedTab == .categories, activeCategoryChip?.isCustomGroup == true {
                TouchEmptyState(
                    title: "No channels in this group",
                    message: "Add the ones you want. A group can mix channels from any part of your playlist.",
                    actionTitle: isKids ? nil : "Manage groups",
                    onAction: isKids ? nil : { managingGroups = true }
                )
            } else if selectedTab == .favorites {
                TouchEmptyState(
                    title: "No favorite channels",
                    message: isKids
                        ? "Favorite channels show here."
                        : "Press and hold a channel to add it to favorites.",
                    actionTitle: "Browse channels",
                    onAction: { selectedTab = .all }
                )
            } else {
                TouchEmptyState(
                    title: isKids ? "No channels yet" : "No live channels",
                    message: isKids
                        ? "A parent can add channels for this profile from Profiles."
                        : "Add a playlist with live channels, or sync the ones you have."
                )
            }
        } else {
            let columns: [GridItem] = formFactor.isTablet
                ? [GridItem(.adaptive(minimum: 360), spacing: 0, alignment: .top)]
                : [GridItem(.flexible(), spacing: 0)]
            let selectedKey = showSidePanel ? panelTarget?.channel.channelKey : nil

            ScrollView(.vertical, showsIndicators: true) {
                LazyVGrid(columns: columns, spacing: 0) {
                    ForEach(channels) { channel in
                        let currentProg = LiveEpgHelper.programmeAt(
                            store.epgByChannel[channel.epgChannelId],
                            atMs: nowMs
                        )
                        TouchChannelRowView(
                            channel: channel,
                            programmes: store.epgByChannel[channel.epgChannelId],
                            nowMs: nowMs,
                            isSelected: selectedKey == channel.channelKey,
                            isKids: isKids,
                            onTap: {
                                playLive(channel, programmeTitle: currentProg?.title)
                            },
                            onInfo: {
                                showDetails(
                                    LiveTarget(channel: channel, programme: currentProg),
                                    showSidePanel: showSidePanel
                                )
                            },
                            onLongPress: {
                                activeSheet = .menu(LiveTarget(channel: channel, programme: currentProg))
                            }
                        )
                        .onAppear {
                            enqueueEpg(for: channel)
                        }
                    }
                }
                .padding(.vertical, SlateSpace.s4)
            }
        }
    }

    // MARK: - Sheets

    @ViewBuilder
    private func sheetView(for route: LiveSheetRoute) -> some View {
        switch route {
        case .menu(let rawTarget):
            let target = refreshedTarget(rawTarget) ?? rawTarget
            let channel = target.channel
            let activeCustomGroupId = selectedTab == .categories ? activeCategoryChip?.customGroupId : nil

            VStack(alignment: .leading, spacing: 0) {
                Text(target.programme?.title ?? channel.name)
                    .font(SlateFont.pageTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(2)
                    .padding(.horizontal, SlateSpace.s20)
                    .padding(.top, SlateSpace.s20)
                    .padding(.bottom, SlateSpace.s8)

                LiveSheetActionRow(
                    systemImage: "play.fill",
                    title: target.programme == nil ? "Watch" : "Watch \(channel.name)"
                ) {
                    activeSheet = nil
                    playLive(channel, programmeTitle: target.programme?.title)
                }

                LiveSheetActionRow(
                    systemImage: "info.circle",
                    title: "Programme details"
                ) {
                    activeSheet = .details(target)
                }

                LiveSheetActionRow(
                    systemImage: channel.isFavorite ? "star.fill" : "star",
                    title: channel.isFavorite ? "Remove from favorites" : "Add to favorites"
                ) {
                    activeSheet = nil
                    toggleFavorite(channel)
                }

                if !isKids {
                    LiveSheetActionRow(
                        systemImage: "text.badge.plus",
                        title: "Add to group…"
                    ) {
                        activeSheet = .addToGroup(channel)
                    }

                    if let groupId = activeCustomGroupId {
                        LiveSheetActionRow(
                            systemImage: "minus.circle",
                            title: "Remove from group"
                        ) {
                            activeSheet = nil
                            Task {
                                await store.setChannelInGroup(
                                    groupId: groupId,
                                    channelKey: channel.channelKey,
                                    included: false
                                )
                            }
                        }
                    }
                }

                Spacer(minLength: 0)
            }
            .background(SlateColors.rail.ignoresSafeArea())
            .presentationDetents([.medium])

        case .details(let rawTarget):
            let target = refreshedTarget(rawTarget) ?? rawTarget

            ScrollView(.vertical, showsIndicators: false) {
                TouchProgrammeDetailsContent(
                    target: target,
                    nowMs: nowMs,
                    isKids: isKids,
                    onWatchLive: {
                        activeSheet = nil
                        playLive(target.channel, programmeTitle: target.programme?.title)
                    },
                    onToggleFavorite: {
                        toggleFavorite(target.channel)
                    },
                    onAddToGroup: isKids ? nil : {
                        activeSheet = .addToGroup(target.channel)
                    }
                )
                .padding(SlateSpace.s20)
            }
            .background(SlateColors.rail.ignoresSafeArea())
            .presentationDetents([.medium, .large])

        case .addToGroup(let channel):
            LiveAddToGroupSheetView(
                channel: channel,
                groups: store.customGroups,
                onToggle: { group, include in
                    Task {
                        await store.setChannelInGroup(
                            groupId: group.id,
                            channelKey: channel.channelKey,
                            included: include
                        )
                    }
                },
                onCreateNew: {
                    activeSheet = .newGroup(channel)
                },
                onDone: {
                    activeSheet = nil
                }
            )
            .presentationDetents([.medium, .large])

        case .newGroup(let channel):
            LiveGroupNameSheetView(
                title: "New group",
                initialName: "",
                onSave: { name in
                    Task {
                        if let createdId = await store.createCustomGroup(name: name) {
                            await store.setChannelInGroup(
                                groupId: createdId,
                                channelKey: channel.channelKey,
                                included: true
                            )
                        }
                        activeSheet = .addToGroup(channel)
                    }
                },
                onCancel: {
                    activeSheet = .addToGroup(channel)
                }
            )
            .presentationDetents([.height(260)])

        case .jump:
            LiveJumpSheetView(
                span: guideSpan,
                nowMs: nowMs,
                onPick: { pickedMs in
                    if formFactor.isTablet {
                        jumpToMs = pickedMs
                    } else {
                        chosenMs = LiveTime.chosenTime(pickedMs, span: guideSpan, nowMs: nowMs)
                    }
                },
                onDismiss: { activeSheet = nil }
            )
            .presentationDetents([.medium, .large])
        }
    }

    // MARK: - Actions & EPG Loading

    private func refreshedTarget(_ target: LiveTarget?) -> LiveTarget? {
        guard let target else { return nil }
        if let latest = store.liveChannels.first(where: { $0.channelKey == target.channel.channelKey }) {
            return LiveTarget(channel: latest, programme: target.programme)
        }
        return target
    }

    private func showDetails(_ target: LiveTarget, showSidePanel: Bool) {
        if showSidePanel {
            panelTarget = target
            activeSheet = nil
        } else {
            activeSheet = .details(target)
        }
    }

    private func playLive(_ channel: SwiftLiveChannel, programmeTitle: String?) {
        store.startPlayback(LiveFormatting.playbackRequest(for: channel, programmeTitle: programmeTitle))
    }

    private func toggleFavorite(_ channel: SwiftLiveChannel) {
        Task {
            let next = await store.toggleFavoriteChannel(channelKey: channel.channelKey)
            store.showToast(next ? "Added \(channel.name) to favorites" : "Removed \(channel.name) from favorites")
        }
    }

    private func enqueueInitialEpgBatch() {
        let initialIds = store.liveChannels
            .prefix(40)
            .map(\.epgChannelId)
            .filter { !$0.isEmpty && !requestedEpgIds.contains($0) }
        guard !initialIds.isEmpty else { return }
        for id in initialIds {
            requestedEpgIds.insert(id)
            pendingEpgIds.insert(id)
        }
        scheduleEpgFlush()
    }

    private func enqueueEpg(for channel: SwiftLiveChannel) {
        let id = channel.epgChannelId
        guard !id.isEmpty, !requestedEpgIds.contains(id) else { return }
        requestedEpgIds.insert(id)
        pendingEpgIds.insert(id)
        scheduleEpgFlush()
    }

    private func scheduleEpgFlush() {
        guard epgFlushTask == nil else { return }
        epgFlushTask = Task {
            try? await Task.sleep(for: .milliseconds(120))
            guard !Task.isCancelled else { return }
            let batch = Array(pendingEpgIds)
            pendingEpgIds.removeAll()
            epgFlushTask = nil
            guard !batch.isEmpty else { return }
            let span = guideSpan
            await store.loadEpg(for: batch, startMs: span.startMs, endMs: span.endMs)
        }
    }
}
