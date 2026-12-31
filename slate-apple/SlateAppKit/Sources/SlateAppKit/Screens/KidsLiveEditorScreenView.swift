import SwiftUI

/// Parent-gated picker for choosing which live channels are allowed for a Kids profile.
///
/// Supports search filtering, category filtering, whole-category approval, and 2-column layout on iPad.
/// Selections are persisted locally per profile in `UserDefaults` until Kids allowlist mutators are
/// exposed on `SlateStore`.
public struct KidsLiveEditorScreenView: View {
    public let profile: SwiftProfile

    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var searchText: String = ""
    @State private var selectedCategoryKey: String = KidsLiveFilter.allKey
    @State private var allowedChannelKeys: Set<String> = []
    @State private var allowedCategoryKeys: Set<String> = []

    public init(profile: SwiftProfile) {
        self.profile = profile
    }

    private var channelsStorageKey: String {
        "slate.ios.kidsLiveAllow.channels.\(profile.id)"
    }

    private var categoriesStorageKey: String {
        "slate.ios.kidsLiveAllow.categories.\(profile.id)"
    }

    private var safeCategories: [SwiftLiveCategory] {
        store.liveCategories.filter { !LiveFormatting.isAdult($0.name) }
    }

    private var safeChannels: [SwiftLiveChannel] {
        store.liveChannels.filter {
            !LiveFormatting.isAdult($0.name) && !LiveFormatting.isAdult($0.categoryName)
        }
    }

    private var allowedChannelCount: Int {
        let catKeyLookup = Dictionary(
            safeCategories.map { ("\($0.playlistId):\($0.categoryId)", $0.key) },
            uniquingKeysWith: { first, _ in first }
        )
        return safeChannels.reduce(0) { count, channel in
            let catKey = catKeyLookup["\(channel.playlistId):\(channel.categoryId)"]
            let isAllowed = allowedChannelKeys.contains(channel.channelKey)
                || (catKey.map { allowedCategoryKeys.contains($0) } ?? false)
            return count + (isAllowed ? 1 : 0)
        }
    }

    private var filteredChannels: [SwiftLiveChannel] {
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines)

        return safeChannels.filter { channel in
            if !query.isEmpty {
                let matchesName = channel.name.localizedCaseInsensitiveContains(query)
                let matchesCategory = channel.categoryName.localizedCaseInsensitiveContains(query)
                guard matchesName || matchesCategory else { return false }
            }

            if selectedCategoryKey == KidsLiveFilter.allKey {
                return true
            }
            if selectedCategoryKey == KidsLiveFilter.allowedKey {
                return isChannelAllowed(channel)
            }
            if let cat = safeCategories.first(where: { $0.key == selectedCategoryKey }) {
                return LiveFormatting.channelMatches(channel: channel, category: cat)
            }
            return true
        }
    }

    private var selectedCategory: SwiftLiveCategory? {
        guard selectedCategoryKey != KidsLiveFilter.allKey,
              selectedCategoryKey != KidsLiveFilter.allowedKey else {
            return nil
        }
        return safeCategories.first { $0.key == selectedCategoryKey }
    }

    public var body: some View {
        VStack(spacing: 0) {
            header

            TouchTextField(
                placeholder: "Search channels or categories",
                text: $searchText,
                leadingSystemImage: "magnifyingglass"
            )
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.bottom, SlateSpace.s8)

            if !formFactor.isTablet {
                categoryChipRow
            }

            Rectangle()
                .fill(SlateColors.hairlineCard)
                .frame(height: SlateSize.hairline)

            GeometryReader { geo in
                if geo.size.width >= 600 && !safeCategories.isEmpty {
                    HStack(spacing: 0) {
                        categorySidebar
                            .frame(width: 260)

                        Rectangle()
                            .fill(SlateColors.hairlineCard)
                            .frame(width: SlateSize.hairline)

                        channelListPane
                            .frame(maxWidth: .infinity)
                    }
                } else {
                    channelListPane
                }
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .task {
            loadPersistedAllowlist()
            if store.liveCategories.isEmpty {
                await store.loadLiveCategories()
            }
            if store.liveChannels.isEmpty {
                await store.loadLiveChannels(categoryId: nil, favoritesOnly: false)
            }
        }
    }

    private var header: some View {
        HStack(spacing: SlateSpace.s12) {
            VStack(alignment: .leading, spacing: SlateSpace.s2) {
                Text("Live TV for \(profile.name)")
                    .font(SlateFont.pageTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(1)

                Text("\(LiveFormatting.formatCount(allowedChannelCount)) allowed")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)
            }

            Spacer(minLength: SlateSpace.s8)

            TouchPrimaryButton("Done") {
                store.dismissOverlay()
            }
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.top, SlateSpace.s12)
        .padding(.bottom, SlateSpace.s12)
    }

    private var categoryChipRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: SlateSpace.s8) {
                TouchChip(
                    title: "All",
                    selected: selectedCategoryKey == KidsLiveFilter.allKey
                ) {
                    selectedCategoryKey = KidsLiveFilter.allKey
                }

                TouchChip(
                    title: "Allowed",
                    selected: selectedCategoryKey == KidsLiveFilter.allowedKey
                ) {
                    selectedCategoryKey = KidsLiveFilter.allowedKey
                }

                ForEach(safeCategories) { category in
                    TouchChip(
                        title: LiveFormatting.cleanCategoryName(category.name),
                        selected: selectedCategoryKey == category.key
                    ) {
                        selectedCategoryKey = category.key
                    }
                }
            }
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.bottom, SlateSpace.s8)
        }
    }

    private var categorySidebar: some View {
        ScrollView(.vertical, showsIndicators: true) {
            LazyVStack(spacing: 0) {
                sidebarRow(
                    title: "All channels",
                    subtitle: nil,
                    isSelected: selectedCategoryKey == KidsLiveFilter.allKey
                ) {
                    selectedCategoryKey = KidsLiveFilter.allKey
                }

                sidebarRow(
                    title: "Allowed",
                    subtitle: LiveFormatting.formatCount(allowedChannelCount),
                    isSelected: selectedCategoryKey == KidsLiveFilter.allowedKey
                ) {
                    selectedCategoryKey = KidsLiveFilter.allowedKey
                }

                ForEach(safeCategories) { category in
                    let isWholeAllowed = allowedCategoryKeys.contains(category.key)
                    sidebarRow(
                        title: LiveFormatting.cleanCategoryName(category.name),
                        subtitle: isWholeAllowed ? "Whole group allowed" : nil,
                        isSelected: selectedCategoryKey == category.key
                    ) {
                        selectedCategoryKey = category.key
                    }
                }
            }
            .padding(.vertical, SlateSpace.s4)
        }
    }

    private func sidebarRow(
        title: String,
        subtitle: String?,
        isSelected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: SlateSpace.s8) {
                VStack(alignment: .leading, spacing: SlateSpace.s2) {
                    Text(title)
                        .font(SlateFont.rowTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)

                    if let subtitle, !subtitle.isEmpty {
                        Text(subtitle)
                            .font(SlateFont.caption)
                            .foregroundStyle(SlateColors.inkSecondary)
                            .lineLimit(1)
                    }
                }

                Spacer(minLength: SlateSpace.s4)

                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(SlateColors.inkMuted)
            }
            .padding(.horizontal, SlateSpace.s16)
            .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
            .background(isSelected ? SlateColors.cardElevated : Color.clear)
            .contentShape(Rectangle())
        }
        .buttonStyle(SlatePressButtonStyle())
    }

    private var channelListPane: some View {
        let channels = filteredChannels

        return Group {
            if safeChannels.isEmpty {
                TouchEmptyState(
                    title: "No channels to add",
                    message: "Sync a playlist with live channels first. Adult groups are never listed."
                )
            } else {
                ScrollView(.vertical, showsIndicators: true) {
                    LazyVStack(spacing: 0) {
                        if let category = selectedCategory {
                            let isWholeAllowed = allowedCategoryKeys.contains(category.key)
                            TouchCheckRowView(
                                label: "Every channel in this category",
                                checked: isWholeAllowed
                            ) {
                                toggleCategory(category)
                            }

                            if isWholeAllowed {
                                Text("New channels in this category are allowed too.")
                                    .font(SlateFont.meta)
                                    .foregroundStyle(SlateColors.inkSecondary)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.horizontal, SlateSpace.s20)
                                    .padding(.bottom, SlateSpace.s8)
                            }

                            Rectangle()
                                .fill(SlateColors.hairlineCard)
                                .frame(height: SlateSize.hairline)
                        }

                        if channels.isEmpty {
                            TouchEmptyState(
                                title: selectedCategoryKey == KidsLiveFilter.allowedKey
                                    ? "No channels allowed yet"
                                    : "No matches",
                                message: selectedCategoryKey == KidsLiveFilter.allowedKey
                                    ? "Turn on individual channels or allow a whole category."
                                    : "Try another search or category."
                            )
                            .padding(.top, SlateSpace.s24)
                        } else {
                            ForEach(channels) { channel in
                                let categoryAllowed = isCategoryAllowed(for: channel)
                                let allowed = allowedChannelKeys.contains(channel.channelKey) || categoryAllowed

                                TouchCheckRowView(
                                    label: channel.name,
                                    detail: channel.channelNum > 0 ? "\(channel.channelNum)" : "",
                                    checked: allowed,
                                    isEnabled: !categoryAllowed,
                                    logoURL: channel.logoURL,
                                    logoName: channel.name
                                ) {
                                    toggleChannel(channel)
                                }
                            }
                        }
                    }
                    .padding(.vertical, SlateSpace.s4)
                }
            }
        }
    }

    // MARK: - Helpers

    private func isCategoryAllowed(for channel: SwiftLiveChannel) -> Bool {
        safeCategories.contains { cat in
            allowedCategoryKeys.contains(cat.key) && LiveFormatting.channelMatches(channel: channel, category: cat)
        }
    }

    private func isChannelAllowed(_ channel: SwiftLiveChannel) -> Bool {
        allowedChannelKeys.contains(channel.channelKey) || isCategoryAllowed(for: channel)
    }

    private func toggleChannel(_ channel: SwiftLiveChannel) {
        if isCategoryAllowed(for: channel) { return }
        if allowedChannelKeys.contains(channel.channelKey) {
            allowedChannelKeys.remove(channel.channelKey)
        } else {
            allowedChannelKeys.insert(channel.channelKey)
        }
        persistAllowlist()
    }

    private func toggleCategory(_ category: SwiftLiveCategory) {
        if allowedCategoryKeys.contains(category.key) {
            allowedCategoryKeys.remove(category.key)
        } else {
            allowedCategoryKeys.insert(category.key)
        }
        persistAllowlist()
    }

    private func loadPersistedAllowlist() {
        let savedChannels = UserDefaults.standard.stringArray(forKey: channelsStorageKey) ?? []
        let savedCategories = UserDefaults.standard.stringArray(forKey: categoriesStorageKey) ?? []
        allowedChannelKeys = Set(savedChannels)
        allowedCategoryKeys = Set(savedCategories)
    }

    private func persistAllowlist() {
        UserDefaults.standard.set(Array(allowedChannelKeys), forKey: channelsStorageKey)
        UserDefaults.standard.set(Array(allowedCategoryKeys), forKey: categoriesStorageKey)
    }
}

private enum KidsLiveFilter {
    static let allKey = "__all__"
    static let allowedKey = "__allowed__"
}
