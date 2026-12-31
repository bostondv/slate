import SwiftUI

/// Custom channel groups manager with create/delete and 2-column category→channel picker on iPad (`>= 600pt`).
struct TouchLiveGroupsView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    let onBack: () -> Void

    @State private var editingGroupId: Int64?
    @State private var showNewGroupSheet = false
    @State private var pendingDeleteGroup: SwiftCustomGroup?

    var body: some View {
        if let groupId = editingGroupId,
           let group = store.customGroups.first(where: { $0.id == groupId }) {
            TouchGroupMembersView(
                group: group,
                onDone: { editingGroupId = nil }
            )
        } else {
            groupsListView
        }
    }

    private var groupsListView: some View {
        VStack(spacing: 0) {
            HStack(spacing: SlateSpace.s8) {
                TouchIconButton(
                    systemImage: "chevron.left",
                    accessibilityLabel: "Back",
                    action: onBack
                )

                Text("Channel groups")
                    .font(SlateFont.pageTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(1)

                Spacer()

                TouchIconButton(
                    systemImage: "plus",
                    accessibilityLabel: "New group",
                    action: { showNewGroupSheet = true }
                )
            }
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.top, SlateSpace.s8)
            .padding(.bottom, SlateSpace.s8)

            Rectangle()
                .fill(SlateColors.hairlineCard)
                .frame(height: SlateSize.hairline)

            ScrollView(.vertical, showsIndicators: true) {
                LazyVStack(spacing: 0) {
                    LiveSheetActionRow(
                        systemImage: "plus",
                        title: "New group"
                    ) {
                        showNewGroupSheet = true
                    }

                    if store.customGroups.isEmpty {
                        TouchEmptyState(
                            title: "No custom groups",
                            message: "Create a group to combine channels from any part of your playlist.",
                            actionTitle: "New group",
                            onAction: { showNewGroupSheet = true }
                        )
                        .padding(.top, SlateSpace.s32)
                    } else {
                        ForEach(store.customGroups) { group in
                            groupRow(group)
                        }
                    }
                }
                .padding(.vertical, SlateSpace.s8)
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .sheet(isPresented: $showNewGroupSheet) {
            LiveGroupNameSheetView(
                title: "New group",
                initialName: "",
                onSave: { name in
                    showNewGroupSheet = false
                    Task {
                        if let createdId = await store.createCustomGroup(name: name) {
                            editingGroupId = createdId
                        }
                    }
                },
                onCancel: { showNewGroupSheet = false }
            )
            .presentationDetents([.height(260)])
        }
        .confirmationDialog(
            pendingDeleteGroup.map { "Delete \($0.name)?" } ?? "Delete group?",
            isPresented: Binding(
                get: { pendingDeleteGroup != nil },
                set: { if !$0 { pendingDeleteGroup = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let group = pendingDeleteGroup {
                Button("Delete", role: .destructive) {
                    Task {
                        await store.deleteCustomGroup(groupId: group.id)
                    }
                    pendingDeleteGroup = nil
                }
            }
            Button("Keep", role: .cancel) {
                pendingDeleteGroup = nil
            }
        } message: {
            Text("Only the group goes. Its channels stay in your playlist.")
        }
    }

    private func groupRow(_ group: SwiftCustomGroup) -> some View {
        let count = group.channelKeys.count
        let subtitle = "\(LiveFormatting.formatCount(count)) \(count == 1 ? "channel" : "channels")"

        return HStack(spacing: SlateSpace.s12) {
            Button {
                editingGroupId = group.id
            } label: {
                VStack(alignment: .leading, spacing: SlateSpace.s2) {
                    Text(group.name)
                        .font(SlateFont.rowTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)

                    Text(subtitle)
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                }
                .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(SlatePressButtonStyle())

            TouchIconButton(
                systemImage: "trash",
                accessibilityLabel: "Delete \(group.name)",
                tint: SlateColors.inkSecondary,
                action: { pendingDeleteGroup = group }
            )
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s4)
    }
}

/// Adaptive category→channel picker for toggling channels in a custom group.
/// Uses a 2-column split on widths `>= 600pt`, drill-down single column on narrower screens.
struct TouchGroupMembersView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    let group: SwiftCustomGroup
    let onDone: () -> Void

    @State private var selectedCategoryKey: String?
    @State private var searchText: String = ""
    @State private var initialMemberKeys: [String] = []

    private let membersCategoryKey = "__members__"

    private var memberSet: Set<String> {
        Set(group.channelKeys)
    }

    private var channelsByKey: [String: SwiftLiveChannel] {
        Dictionary(store.liveChannels.map { ($0.channelKey, $0) }, uniquingKeysWith: { first, _ in first })
    }

    private var pickerCategories: [(key: String, name: String)] {
        [(membersCategoryKey, "In this group")] + store.liveCategories.map {
            ($0.key, LiveFormatting.cleanCategoryName($0.name))
        }
    }

    private func channels(for categoryKey: String) -> [SwiftLiveChannel] {
        let base: [SwiftLiveChannel]
        if categoryKey == membersCategoryKey {
            let currentExtras = group.channelKeys.filter { !initialMemberKeys.contains($0) }
            let ordered = initialMemberKeys + currentExtras
            base = ordered.compactMap { channelsByKey[$0] }
        } else if let cat = store.liveCategories.first(where: { $0.key == categoryKey }) {
            base = store.liveChannels.filter { LiveFormatting.channelMatches(channel: $0, category: cat) }
        } else {
            base = []
        }

        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return base }
        return base.filter { $0.name.localizedCaseInsensitiveContains(query) }
    }

    var body: some View {
        let count = group.channelKeys.count
        let countLabel = count >= LiveConstants.maxGroupChannels
            ? "\(LiveFormatting.formatCount(count)), max reached"
            : "\(LiveFormatting.formatCount(count)) \(count == 1 ? "channel" : "channels")"

        VStack(spacing: 0) {
            HStack(spacing: SlateSpace.s8) {
                TouchIconButton(
                    systemImage: "chevron.left",
                    accessibilityLabel: "Done",
                    action: onDone
                )

                VStack(alignment: .leading, spacing: SlateSpace.s1) {
                    Text(group.name)
                        .font(SlateFont.pageTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)

                    Text(countLabel)
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                }

                Spacer()

                TouchSecondaryButton("Done", action: onDone)
            }
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.top, SlateSpace.s8)
            .padding(.bottom, SlateSpace.s8)

            TouchTextField(
                placeholder: "Filter channels",
                text: $searchText,
                leadingSystemImage: "magnifyingglass"
            )
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.bottom, SlateSpace.s8)

            Rectangle()
                .fill(SlateColors.hairlineCard)
                .frame(height: SlateSize.hairline)

            GeometryReader { geo in
                let isWide = geo.size.width >= 600
                let activeKey = selectedCategoryKey ?? (isWide ? pickerCategories.first?.key : nil)

                if isWide {
                    HStack(spacing: 0) {
                        categoryColumn(activeKey: activeKey)
                            .frame(width: 280)

                        Rectangle()
                            .fill(SlateColors.hairlineCard)
                            .frame(width: SlateSize.hairline)

                        if let activeKey {
                            channelColumn(categoryKey: activeKey)
                                .frame(maxWidth: .infinity)
                        }
                    }
                } else if let activeKey {
                    VStack(spacing: 0) {
                        Button {
                            selectedCategoryKey = nil
                        } label: {
                            HStack(spacing: SlateSpace.s8) {
                                Image(systemName: "chevron.left")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(SlateColors.inkSecondary)
                                Text("All groups")
                                    .font(SlateFont.rowTitle)
                                    .foregroundStyle(SlateColors.inkPrimary)
                                Spacer()
                                if let name = pickerCategories.first(where: { $0.key == activeKey })?.name {
                                    Text(name)
                                        .font(SlateFont.meta)
                                        .foregroundStyle(SlateColors.inkSecondary)
                                        .lineLimit(1)
                                }
                            }
                            .padding(.horizontal, SlateSpace.s20)
                            .frame(minHeight: SlateSize.minTouchTarget)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(SlatePressButtonStyle())

                        Rectangle()
                            .fill(SlateColors.hairlineCard)
                            .frame(height: SlateSize.hairline)

                        channelColumn(categoryKey: activeKey)
                    }
                } else {
                    categoryColumn(activeKey: nil)
                }
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onAppear {
            if initialMemberKeys.isEmpty {
                initialMemberKeys = group.channelKeys
            }
        }
    }

    private func categoryColumn(activeKey: String?) -> some View {
        ScrollView(.vertical, showsIndicators: true) {
            LazyVStack(spacing: 0) {
                ForEach(pickerCategories, id: \.key) { item in
                    let isSelected = item.key == activeKey
                    Button {
                        selectedCategoryKey = item.key
                    } label: {
                        HStack {
                            Text(item.name)
                                .font(SlateFont.rowTitle)
                                .foregroundStyle(SlateColors.inkPrimary)
                                .lineLimit(1)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.system(size: 14, weight: .medium))
                                .foregroundStyle(SlateColors.inkMuted)
                        }
                        .padding(.horizontal, SlateSpace.s20)
                        .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                        .background(isSelected ? SlateColors.cardElevated : Color.clear)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(SlatePressButtonStyle())
                }
            }
        }
    }

    private func channelColumn(categoryKey: String) -> some View {
        let items = channels(for: categoryKey)
        let members = memberSet

        return Group {
            if items.isEmpty {
                TouchEmptyState(
                    title: categoryKey == membersCategoryKey ? "No channels yet" : "No matches",
                    message: categoryKey == membersCategoryKey
                        ? "Pick a category to add channels to this group."
                        : "Try another category or clear your filter."
                )
            } else {
                ScrollView(.vertical, showsIndicators: true) {
                    LazyVStack(spacing: 0) {
                        ForEach(items) { channel in
                            let isMember = members.contains(channel.channelKey)
                            let isFull = !isMember && members.count >= LiveConstants.maxGroupChannels

                            TouchCheckRowView(
                                label: channel.name,
                                detail: channel.channelNum > 0 ? "\(channel.channelNum)" : "",
                                checked: isMember,
                                isEnabled: !isFull,
                                logoURL: channel.logoURL,
                                logoName: channel.name
                            ) {
                                Task {
                                    await store.setChannelInGroup(
                                        groupId: group.id,
                                        channelKey: channel.channelKey,
                                        included: !isMember
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
