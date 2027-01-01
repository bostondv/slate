import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

// MARK: - Settings Sections (NO Recording / DVR on iOS & iPadOS)

private enum SettingsSection: String, CaseIterable, Identifiable {
    case sources
    case account
    case playback
    case subtitles
    case liveTv
    case profiles
    case backup
    case about

    var id: String { rawValue }

    var label: String {
        switch self {
        case .sources: return "Sources"
        case .account: return "Account and devices"
        case .playback: return "Playback"
        case .subtitles: return "Subtitles"
        case .liveTv: return "Live TV"
        case .profiles: return "Profiles"
        case .backup: return "Backup"
        case .about: return "About"
        }
    }
}

// MARK: - Local JSON Backup Payload (metadata & preferences only, zero credentials)

private struct SlateBackupPayload: Codable {
    var schemaVersion: Int = 1
    var exportedAt: String
    var appVersion: String
    var preferredEngine: String
    var autoPiP: Bool
    var defaultSubtitleLang: String
    var subtitleSize: String
    var defaultAspectMode: String
    var playlistCount: Int
    var profileNames: [String]
    var customGroupNames: [String]
}

private struct SlateBackupDocument: Transferable {
    let data: Data

    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .json) { document in
            document.data
        }
        .suggestedFileName("slate-backup.json")
    }
}

// MARK: - Settings Screen View

public struct SettingsScreenView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var selectedSection: SettingsSection?

    public init() {}

    public var body: some View {
        let twoPane = formFactor.isTablet
        let activeSection: SettingsSection? = twoPane ? (selectedSection ?? .sources) : selectedSection

        VStack(spacing: 0) {
            if twoPane {
                TouchPageHeader(title: "Settings")
            } else if let current = activeSection {
                drillDownHeader(title: current.label, onBack: { selectedSection = nil })
            } else {
                TouchPageHeader(title: "Settings")
            }

            syncStatusBanner

            if twoPane {
                HStack(spacing: 0) {
                    ScrollView(.vertical, showsIndicators: false) {
                        sectionList(current: activeSection) { section in
                            selectedSection = section
                        }
                    }
                    .frame(width: 280)

                    Rectangle()
                        .fill(SlateColors.hairlineCard)
                        .frame(width: SlateSize.hairline)

                    ScrollView(.vertical, showsIndicators: false) {
                        if let current = activeSection {
                            sectionDetail(current)
                                .id(current)
                                .frame(maxWidth: 640, alignment: .leading)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.bottom, SlateSpace.s32)
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            } else if let current = activeSection {
                ScrollView(.vertical, showsIndicators: false) {
                    sectionDetail(current)
                        .id(current)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.bottom, SlateSpace.s32)
                }
            } else {
                ScrollView(.vertical, showsIndicators: false) {
                    sectionList(current: nil) { section in
                        selectedSection = section
                    }
                    .padding(.bottom, SlateSpace.s32)
                }
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
    }

    private func drillDownHeader(title: String, onBack: @escaping () -> Void) -> some View {
        HStack(spacing: SlateSpace.s8) {
            TouchIconButton(
                systemImage: "chevron.left",
                accessibilityLabel: "Back to Settings",
                action: onBack
            )

            Text(title)
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .lineLimit(1)

            Spacer(minLength: SlateSpace.s8)
        }
        .padding(.horizontal, SlateSpace.s8)
        .padding(.top, SlateSpace.s8)
        .padding(.bottom, SlateSpace.s4)
    }

    @ViewBuilder
    private var syncStatusBanner: some View {
        if store.isSyncing {
            VStack(alignment: .leading, spacing: SlateSpace.s6) {
                HStack(spacing: SlateSpace.s10) {
                    SlateSpinner(size: 16)
                    Text(store.syncStatusText.isEmpty ? "Syncing sources…" : store.syncStatusText)
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(1)
                }
                TouchProgressStrip(progress: max(store.syncProgress, 0.05), isLive: false, height: 2)
            }
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.vertical, SlateSpace.s8)
        }
    }

    private func sectionList(current: SettingsSection?, onSelect: @escaping (SettingsSection) -> Void) -> some View {
        VStack(spacing: 0) {
            ForEach(SettingsSection.allCases) { section in
                let isSelected = current == section
                Button {
                    onSelect(section)
                } label: {
                    HStack(spacing: SlateSpace.s12) {
                        Text(section.label)
                            .font(SlateFont.rowTitle)
                            .foregroundStyle(SlateColors.inkPrimary)
                            .lineLimit(1)

                        Spacer(minLength: SlateSpace.s8)

                        if section == .account && store.isPremium {
                            Text("Premium")
                                .font(SlateFont.meta)
                                .foregroundStyle(SlateColors.rgbGreen)
                        } else if section == .sources && !store.playlists.isEmpty {
                            Text("\(store.playlists.count)")
                                .font(SlateFont.meta)
                                .foregroundStyle(SlateColors.inkMuted)
                        }

                        if !formFactor.isTablet {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(SlateColors.inkMuted)
                        }
                    }
                    .padding(.horizontal, touchEdge(for: formFactor))
                    .padding(.vertical, SlateSpace.s14)
                    .frame(maxWidth: .infinity, minHeight: SlateSize.buttonMinHeight, alignment: .leading)
                    .background(isSelected ? SlateColors.cardElevated : .clear)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(isSelected ? [.isSelected] : [])

                Rectangle()
                    .fill(SlateColors.hairlineSubtle)
                    .frame(height: SlateSize.hairline)
                    .padding(.horizontal, touchEdge(for: formFactor))
            }
        }
    }

    @ViewBuilder
    private func sectionDetail(_ section: SettingsSection) -> some View {
        switch section {
        case .sources:
            SourcesSettingsSection()
        case .account:
            AccountSettingsSection()
        case .playback:
            PlaybackSettingsSection()
        case .subtitles:
            SubtitlesSettingsSection()
        case .liveTv:
            LiveTvSettingsSection()
        case .profiles:
            ProfilesSettingsSection()
        case .backup:
            BackupSettingsSection()
        case .about:
            AboutSettingsSection()
        }
    }
}

// MARK: - Reusable Settings Rows

private struct SettingsRowView: View {
    let label: String
    var value: String = ""
    var valueTint: Color = SlateColors.inkSecondary
    var help: String = ""
    var action: (() -> Void)?

    @Environment(\.touchFormFactor) private var formFactor

    var body: some View {
        Group {
            if let action {
                Button(action: action) {
                    rowContent
                }
                .buttonStyle(SlatePressButtonStyle())
            } else {
                rowContent
            }
        }
    }

    private var rowContent: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s4) {
            HStack(alignment: .firstTextBaseline, spacing: SlateSpace.s12) {
                Text(label)
                    .font(SlateFont.rowTitle)
                    .foregroundStyle(SlateColors.inkPrimary)

                Spacer(minLength: SlateSpace.s8)

                if !value.isEmpty {
                    Text(value)
                        .font(SlateFont.meta)
                        .foregroundStyle(valueTint)
                        .lineLimit(1)
                }
            }

            if !help.isEmpty {
                Text(help)
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .multilineTextAlignment(.leading)
            }
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s14)
        .frame(maxWidth: .infinity, minHeight: SlateSize.buttonMinHeight, alignment: .leading)
        .contentShape(Rectangle())
    }
}

private struct SettingsNoteView: View {
    let text: String
    @Environment(\.touchFormFactor) private var formFactor

    var body: some View {
        Text(text)
            .font(SlateFont.meta)
            .foregroundStyle(SlateColors.inkSecondary)
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.vertical, SlateSpace.s10)
    }
}

private struct SettingsDivider: View {
    @Environment(\.touchFormFactor) private var formFactor

    var body: some View {
        Rectangle()
            .fill(SlateColors.hairlineSubtle)
            .frame(height: SlateSize.hairline)
            .padding(.horizontal, touchEdge(for: formFactor))
    }
}

private struct SettingsChoiceBlock<Value: Hashable>: View {
    let title: String
    let help: String
    let options: [(value: Value, label: String)]
    let selected: Value
    let onSelect: (Value) -> Void

    @Environment(\.touchFormFactor) private var formFactor

    var body: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s8) {
            Text(title)
                .font(SlateFont.rowTitle)
                .foregroundStyle(SlateColors.inkPrimary)

            if !help.isEmpty {
                Text(help)
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: SlateSpace.s8) {
                    ForEach(options, id: \.value) { option in
                        TouchChip(
                            title: option.label,
                            selected: option.value == selected,
                            action: { onSelect(option.value) }
                        )
                    }
                }
            }
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s12)
    }
}

private struct SettingsToggleRow: View {
    let title: String
    let help: String
    @Binding var isOn: Bool

    @Environment(\.touchFormFactor) private var formFactor

    var body: some View {
        Toggle(isOn: $isOn) {
            VStack(alignment: .leading, spacing: SlateSpace.s4) {
                Text(title)
                    .font(SlateFont.rowTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
                if !help.isEmpty {
                    Text(help)
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                }
            }
        }
        .tint(SlateColors.inkPrimary)
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s12)
    }
}

// MARK: - 1. Sources

private struct SourcesSettingsSection: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var playlistToDelete: SwiftPlaylist?

    var body: some View {
        let edge = touchEdge(for: formFactor)

        VStack(alignment: .leading, spacing: 0) {
            if store.playlists.isEmpty {
                SettingsNoteView(text: "No sources yet. Add a playlist, portal, or personal server to start watching.")
            } else {
                ForEach(store.playlists) { playlist in
                    VStack(alignment: .leading, spacing: SlateSpace.s8) {
                        HStack(alignment: .top, spacing: SlateSpace.s12) {
                            VStack(alignment: .leading, spacing: SlateSpace.s2) {
                                Text(playlist.name)
                                    .font(SlateFont.rowTitle)
                                    .foregroundStyle(SlateColors.inkPrimary)

                                Text("\(playlist.protocolName) · \(playlist.vodCount) movies · \(playlist.seriesCount) series · \(playlist.liveCount) channels")
                                    .font(SlateFont.meta)
                                    .foregroundStyle(SlateColors.inkSecondary)

                                Text("Updated \(formatSyncTimestamp(playlist.lastSyncEpochMs))")
                                    .font(SlateFont.caption)
                                    .foregroundStyle(SlateColors.inkMuted)
                            }

                            Spacer(minLength: SlateSpace.s8)

                            Text(playlist.isActive ? "On" : "Off")
                                .font(SlateFont.meta)
                                .foregroundStyle(playlist.isActive ? SlateColors.inkPrimary : SlateColors.inkMuted)
                        }

                        HStack(spacing: SlateSpace.s8) {
                            TouchChip(
                                title: "Sync now",
                                selected: false,
                                action: {
                                    Task {
                                        do {
                                            _ = try await store.syncPlaylist(id: playlist.id)
                                            store.showToast("\(playlist.name) updated")
                                        } catch {
                                            store.showToast("Sync failed for \(playlist.name)", isError: true)
                                        }
                                    }
                                }
                            )
                            TouchChip(
                                title: "Delete",
                                selected: false,
                                action: { playlistToDelete = playlist }
                            )
                        }
                    }
                    .padding(.horizontal, edge)
                    .padding(.vertical, SlateSpace.s14)

                    SettingsDivider()
                }
            }

            SettingsRowView(
                label: "Add source",
                help: "Xtream, M3U, MAC Portal, Plex, Jellyfin, or Emby.",
                action: { store.activeOverlay = .setup(isAddingSource: true) }
            )

            if !store.playlists.isEmpty {
                SettingsDivider()
                SettingsRowView(
                    label: "Sync all sources now",
                    help: "Refreshes movies, series, live channels, and guide data.",
                    action: {
                        Task {
                            await store.syncAllPlaylists()
                        }
                    }
                )
            }
        }
        .confirmationDialog(
            "Delete \(playlistToDelete?.name ?? "playlist")?",
            isPresented: Binding(
                get: { playlistToDelete != nil },
                set: { if !$0 { playlistToDelete = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let target = playlistToDelete {
                Button("Delete playlist", role: .destructive) {
                    playlistToDelete = nil
                    Task {
                        await store.deletePlaylist(id: target.id)
                    }
                }
            }
            Button("Cancel", role: .cancel) { playlistToDelete = nil }
        } message: {
            Text("Its movies, series, and channels are removed from this \(deviceWord(isTablet: formFactor.isTablet)).")
        }
    }
}

// MARK: - 2. Account and Devices

private struct AccountSettingsSection: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var showingAddDeviceSheet: Bool = false
    @State private var showingRenameAlert: Bool = false
    @State private var renameDraft: String = ""
    @State private var confirmingUnlink: Bool = false

    private var device: String {
        deviceWord(isTablet: formFactor.isTablet)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if !store.isLinked {
                if !store.isPremium {
                    SettingsRowView(
                        label: "Get SLATE Premium",
                        value: "Upgrade",
                        valueTint: SlateColors.rgbBlue,
                        help: "Cross-device encrypted sync, unlimited playlists, up to 10 devices, and offline downloads.",
                        action: { store.activeOverlay = .premium }
                    )
                    SettingsDivider()
                } else {
                    SettingsRowView(
                        label: "Plan",
                        value: "Premium",
                        valueTint: SlateColors.rgbGreen,
                        help: "Unlocked on this \(device) via App Store."
                    )
                    SettingsDivider()
                }

                SettingsRowView(
                    label: "Link this \(device)",
                    help: "Already have a SLATE account? Connect this \(device) to sync playlists, profiles, history, and favorites.",
                    action: { store.activeOverlay = .linkDevice }
                )
            } else {
                SettingsRowView(
                    label: "Signed in",
                    value: store.emailHint.isEmpty ? "Linked" : store.emailHint
                )
                SettingsDivider()

                SettingsRowView(
                    label: "Plan",
                    value: store.isPremium ? "Premium" : "Free · Upgrade",
                    valueTint: store.isPremium ? SlateColors.rgbGreen : SlateColors.rgbBlue,
                    help: store.isPremium
                        ? "Encrypted sync, unlimited playlists, up to 10 devices, and offline downloads."
                        : "Upgrade to sync across up to 10 devices with unlimited playlists.",
                    action: store.isPremium ? nil : { store.activeOverlay = .premium }
                )
                SettingsDivider()

                SettingsRowView(
                    label: "Sync now",
                    value: store.accountSyncStatus == "syncing"
                        ? "Syncing…"
                        : store.accountSyncStatus == "paused"
                            ? "Paused"
                            : store.lastAccountSyncMs > 0
                                ? "Synced \(formatSyncTimestamp(store.lastAccountSyncMs))"
                                : "Refresh",
                    help: store.accountSyncStatus == "paused"
                        ? "Account sync requires SLATE Premium."
                        : "Syncs playlists, profiles, history, favorites, and picks across your linked devices.",
                    action: {
                        Task {
                            await store.refreshLinkedDevices()
                            await store.syncAccountNow()
                            switch store.accountSyncStatus {
                            case "paused":
                                store.showToast("Sync requires Premium", isError: true)
                            case "error":
                                store.showToast("Sync did not finish. It will try again.", isError: true)
                            default:
                                store.showToast("Account synced")
                            }
                        }
                    }
                )
                SettingsDivider()

                TouchSectionHeader(title: "Devices", accent: SlateColors.rgbBlue)

                if store.linkedDevices.isEmpty {
                    SettingsNoteView(text: "Tap Sync now to load linked devices.")
                } else {
                    ForEach(store.linkedDevices) { item in
                        SettingsRowView(
                            label: item.name.isEmpty ? item.model : item.name,
                            value: item.isThisDevice ? "This \(device)" : formatShortDate(item.lastSeen),
                            help: item.model
                        )
                        SettingsDivider()
                    }
                }

                SettingsRowView(
                    label: "Add another device",
                    help: "Shows a household QR code for a new phone, tablet, or TV.",
                    action: { showingAddDeviceSheet = true }
                )
                SettingsDivider()

                SettingsRowView(
                    label: "Rename this \(device)",
                    value: store.linkedDevices.first(where: { $0.isThisDevice })?.name ?? "",
                    action: {
                        renameDraft = store.linkedDevices.first(where: { $0.isThisDevice })?.name ?? ""
                        showingRenameAlert = true
                    }
                )
                SettingsDivider()

                SettingsRowView(
                    label: "Unlink this \(device)",
                    help: "Stops sync. Playlists, profiles, and history stay on this \(device).",
                    action: { confirmingUnlink = true }
                )
            }

            if store.drive.isAvailable {
                SettingsDivider()
                DriveSettingsRows()
            }
        }
        .task {
            if store.isLinked {
                await store.refreshLinkedDevices()
            }
        }
        .sheet(isPresented: $showingAddDeviceSheet) {
            AddAnotherDeviceSheet(onClose: { showingAddDeviceSheet = false })
                .preferredColorScheme(.dark)
        }
        .alert("Rename this \(device)", isPresented: $showingRenameAlert) {
            TextField("Device name", text: $renameDraft)
            Button("Save") {
                let cleaned = renameDraft.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !cleaned.isEmpty else { return }
                Task {
                    let ok = await store.renameDevice(name: cleaned)
                    store.showToast(ok ? "Device renamed" : "Could not rename device", isError: !ok)
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog(
            "Unlink this \(device)?",
            isPresented: $confirmingUnlink,
            titleVisibility: .visible
        ) {
            Button("Unlink", role: .destructive) {
                Task {
                    await store.unlinkDevice()
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Sync stops. Playlists, profiles, and history stay on this \(device).")
        }
    }
}

// MARK: - Google Drive

private struct DriveSettingsRows: View {
    @Environment(SlateStore.self) private var store
    @State private var confirmingDisconnect = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SettingsRowView(label: "Google Drive", value: value, help: help, action: {
                if case .connected = store.drive.connection {
                    confirmingDisconnect = true
                } else {
                    store.connectDrive()
                }
            })
            if case .connected = store.drive.connection {
                SettingsDivider()
                SettingsRowView(
                    label: "Disconnect Google Drive",
                    help: "Revokes access and removes Drive from all devices on your SLATE account.",
                    action: { confirmingDisconnect = true }
                )
            }
        }
        .confirmationDialog(
            "Disconnect Google Drive?",
            isPresented: $confirmingDisconnect,
            titleVisibility: .visible
        ) {
            Button("Disconnect", role: .destructive) {
                Task { await store.drive.disconnect() }
            }
            Button("Keep", role: .cancel) {}
        } message: {
            Text("Google Drive access will be revoked and removed from all devices on your SLATE account. Existing files in Drive stay there.")
        }
    }

    private var value: String {
        switch store.drive.connection {
        case let .connected(email): return email.isEmpty ? "Connected" : email
        case .needsReconnect: return "Reconnect Google Drive"
        default: return "Not connected"
        }
    }

    private var help: String {
        switch store.drive.connection {
        case .connected: return "Shared with your TV and devices on this SLATE account."
        case .needsReconnect: return "Access expired. Reconnect to keep using Drive."
        default: return "Connect once to share TV recordings across every device on your SLATE account."
        }
    }
}

// MARK: - 3. Playback

private struct PlaybackSettingsSection: View {
    @Environment(SlateStore.self) private var store

    var body: some View {
        @Bindable var bindableStore = store

        VStack(alignment: .leading, spacing: 0) {
            SettingsChoiceBlock(
                title: "Preferred engine",
                help: "Auto picks AVPlayer first and falls back to VLCKit for unsupported formats.",
                options: [
                    ("auto", "Auto"),
                    ("avplayer", "AVPlayer"),
                    ("vlc", "VLCKit"),
                ],
                selected: store.preferredEngine,
                onSelect: { store.preferredEngine = $0 }
            )
            SettingsDivider()

            SettingsToggleRow(
                title: "Automatic Picture in Picture",
                help: "Keep playing in a floating window when leaving SLATE during playback.",
                isOn: $bindableStore.autoPiP
            )
            SettingsDivider()

            SettingsChoiceBlock(
                title: "Default aspect mode",
                help: "Applied when a movie, episode, or live channel starts.",
                options: [
                    ("fit", "Fit"),
                    ("fill", "Fill"),
                    ("16:9", "16:9"),
                    ("4:3", "4:3"),
                ],
                selected: store.defaultAspectMode,
                onSelect: { store.defaultAspectMode = $0 }
            )
        }
    }
}

// MARK: - 4. Subtitles

private struct SubtitlesSettingsSection: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    private var previewFontSize: CGFloat {
        switch store.subtitleSize {
        case "small": return 13
        case "large": return 20
        case "xl": return 24
        default: return 16
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SettingsChoiceBlock(
                title: "Default language",
                help: "Turned on automatically when playback starts if the stream includes it.",
                options: [
                    ("off", "Off"),
                    ("en", "English"),
                    ("es", "Spanish"),
                    ("fr", "French"),
                    ("de", "German"),
                    ("pt", "Portuguese"),
                    ("it", "Italian"),
                    ("ar", "Arabic"),
                ],
                selected: store.defaultSubtitleLang,
                onSelect: { store.defaultSubtitleLang = $0 }
            )
            SettingsDivider()

            SettingsChoiceBlock(
                title: "Subtitle size",
                help: "Applies to text subtitles. Picture subtitles keep their own size.",
                options: [
                    ("small", "Small"),
                    ("medium", "Medium"),
                    ("large", "Large"),
                    ("xl", "Extra Large"),
                ],
                selected: store.subtitleSize,
                onSelect: { store.subtitleSize = $0 }
            )
            SettingsDivider()

            VStack(alignment: .leading, spacing: SlateSpace.s8) {
                Text("Preview")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)

                ZStack {
                    RoundedRectangle(cornerRadius: SlateRadius.md)
                        .fill(SlateColors.cardElevated)
                        .frame(height: 96)

                    Text("The signal is clear tonight.")
                        .font(.system(size: previewFontSize, weight: .semibold).monospacedDigit())
                        .foregroundStyle(SlateColors.inkPrimary)
                        .padding(.horizontal, SlateSpace.s12)
                        .padding(.vertical, SlateSpace.s4)
                        .background(SlateColors.canvas.opacity(0.82))
                        .clipShape(RoundedRectangle(cornerRadius: SlateRadius.sm))
                }
            }
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.vertical, SlateSpace.s14)
        }
    }
}

// MARK: - 5. Live TV

private struct LiveTvSettingsSection: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var showingNewGroupAlert: Bool = false
    @State private var newGroupName: String = ""
    @State private var isRefreshingEpg: Bool = false
    @State private var editingGroup: SwiftCustomGroup?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SettingsRowView(
                label: "Refresh EPG guide",
                value: isRefreshingEpg ? "Refreshing…" : "\(store.liveChannels.count) ch",
                help: "Loads the next 12 hours of program listings for your live channels.",
                action: refreshEpg
            )
            SettingsDivider()

            TouchSectionHeader(title: "Channel groups", accent: SlateColors.stateLive)

            if store.customGroups.isEmpty {
                SettingsNoteView(text: "No custom groups yet. Group favorite news, sports, or local channels together.")
            } else {
                ForEach(store.customGroups) { group in
                    HStack(spacing: SlateSpace.s8) {
                        Button {
                            editingGroup = group
                        } label: {
                            VStack(alignment: .leading, spacing: SlateSpace.s2) {
                                Text(group.name)
                                    .font(SlateFont.rowTitle)
                                    .foregroundStyle(SlateColors.inkPrimary)
                                Text("\(group.channelKeys.count) channels")
                                    .font(SlateFont.meta)
                                    .foregroundStyle(SlateColors.inkSecondary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.vertical, SlateSpace.s12)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)

                        TouchIconButton(
                            systemImage: "trash",
                            accessibilityLabel: "Delete \(group.name)",
                            tint: SlateColors.inkMuted,
                            action: {
                                Task {
                                    await store.deleteCustomGroup(groupId: group.id)
                                    store.showToast("Group removed")
                                }
                            }
                        )
                    }
                    .padding(.horizontal, touchEdge(for: formFactor))

                    SettingsDivider()
                }
            }

            SettingsRowView(
                label: "Create channel group",
                help: "Organize live channels into a custom list for this profile.",
                action: {
                    newGroupName = ""
                    showingNewGroupAlert = true
                }
            )
        }
        .alert("New channel group", isPresented: $showingNewGroupAlert) {
            TextField("Group name", text: $newGroupName)
            Button("Create") {
                let trimmed = newGroupName.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !trimmed.isEmpty else { return }
                Task {
                    _ = await store.createCustomGroup(name: trimmed)
                    store.showToast("Group created")
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .sheet(item: $editingGroup) { group in
            GroupChannelEditorSheet(group: group, onClose: { editingGroup = nil })
                .preferredColorScheme(.dark)
        }
    }

    private func refreshEpg() {
        guard !isRefreshingEpg else { return }
        isRefreshingEpg = true
        let channelIds = Array(Set(store.liveChannels.compactMap { $0.epgChannelId.isEmpty ? nil : $0.epgChannelId }))
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let endMs = nowMs + 12 * 3600 * 1000

        Task {
            await store.loadEpg(for: channelIds, startMs: nowMs, endMs: endMs)
            isRefreshingEpg = false
            store.showToast("EPG refreshed")
        }
    }
}

private struct GroupChannelEditorSheet: View {
    let group: SwiftCustomGroup
    let onClose: () -> Void

    @Environment(SlateStore.self) private var store

    private var currentGroup: SwiftCustomGroup {
        store.customGroups.first(where: { $0.id == group.id }) ?? group
    }

    var body: some View {
        NavigationStack {
            List {
                ForEach(store.liveChannels) { channel in
                    let included = currentGroup.channelKeys.contains(channel.channelKey)
                    Button {
                        Task {
                            await store.setChannelInGroup(
                                groupId: group.id,
                                channelKey: channel.channelKey,
                                included: !included
                            )
                        }
                    } label: {
                        HStack(spacing: SlateSpace.s12) {
                            TouchChannelLogo(url: channel.logoURL, name: channel.name, size: 32)
                            Text(channel.name)
                                .font(SlateFont.rowTitle)
                                .foregroundStyle(SlateColors.inkPrimary)
                                .lineLimit(1)
                            Spacer()
                            Image(systemName: included ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(included ? SlateColors.inkPrimary : SlateColors.inkMuted)
                        }
                    }
                    .listRowBackground(SlateColors.canvas)
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .background(SlateColors.canvas)
            .navigationTitle(group.name)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done", action: onClose)
                        .foregroundStyle(SlateColors.inkPrimary)
                }
            }
        }
    }
}

// MARK: - 6. Profiles

private struct ProfilesSettingsSection: View {
    @Environment(SlateStore.self) private var store
    @State private var confirmingReset = false

    private var profileName: String {
        store.activeProfile?.name ?? "this profile"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SettingsRowView(
                label: "Manage profiles",
                value: store.activeProfile?.name ?? "",
                help: "Add profiles, set a 4-digit PIN, and choose which Live TV channels Kids can watch.",
                action: { store.activeOverlay = .profiles }
            )
            SettingsDivider()
            SettingsRowView(
                label: "Reset recommendations",
                help: "Suggestions for \(profileName) start again. History, saved titles and ratings stay.",
                action: { confirmingReset = true }
            )
            SettingsDivider()
            SettingsRowView(
                label: "Configured profiles",
                value: "\(store.profiles.count)"
            )
        }
        .confirmationDialog(
            "Reset recommendations?",
            isPresented: $confirmingReset,
            titleVisibility: .visible
        ) {
            Button("Reset", role: .destructive) {
                Task { await store.resetRecommendations() }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("What \(profileName) has watched, saved and rated so far stops shaping suggestions. Nothing is deleted.")
        }
    }
}

// MARK: - 7. Backup

private struct BackupSettingsSection: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var showingImporter: Bool = false
    @State private var statusMessage: String?

    private var backupDocument: SlateBackupDocument? {
        let formatter = ISO8601DateFormatter()
        let payload = SlateBackupPayload(
            exportedAt: formatter.string(from: Date()),
            appVersion: "1.1.0",
            preferredEngine: store.preferredEngine,
            autoPiP: store.autoPiP,
            defaultSubtitleLang: store.defaultSubtitleLang,
            subtitleSize: store.subtitleSize,
            defaultAspectMode: store.defaultAspectMode,
            playlistCount: store.playlists.count,
            profileNames: store.profiles.map(\.name),
            customGroupNames: store.customGroups.map(\.name)
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        guard let data = try? encoder.encode(payload) else { return nil }
        return SlateBackupDocument(data: data)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SettingsNoteView(
                text: "Exports preferences, profile names, and custom channel group names as local JSON. Playlist passwords and cloud sync keys are never included."
            )
            SettingsDivider()

            if let doc = backupDocument {
                ShareLink(item: doc, preview: SharePreview("slate-backup.json")) {
                    HStack {
                        VStack(alignment: .leading, spacing: SlateSpace.s4) {
                            Text("Export local JSON backup")
                                .font(SlateFont.rowTitle)
                                .foregroundStyle(SlateColors.inkPrimary)
                            Text("\(store.profiles.count) profiles · \(store.customGroups.count) groups · playback & subtitle settings")
                                .font(SlateFont.meta)
                                .foregroundStyle(SlateColors.inkSecondary)
                        }
                        Spacer()
                        Image(systemName: "square.and.arrow.up")
                            .foregroundStyle(SlateColors.inkPrimary)
                    }
                    .padding(.horizontal, touchEdge(for: formFactor))
                    .padding(.vertical, SlateSpace.s14)
                    .frame(maxWidth: .infinity, minHeight: SlateSize.buttonMinHeight, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(SlatePressButtonStyle())
            }

            SettingsDivider()

            SettingsRowView(
                label: "Import local JSON backup",
                help: "Restores playback and subtitle preferences from a SLATE backup file.",
                action: { showingImporter = true }
            )

            if let statusMessage, !statusMessage.isEmpty {
                SettingsDivider()
                SettingsNoteView(text: statusMessage)
            }
        }
        .fileImporter(
            isPresented: $showingImporter,
            allowedContentTypes: [.json],
            allowsMultipleSelection: false
        ) { result in
            handleImport(result)
        }
    }

    private func handleImport(_ result: Result<[URL], Error>) {
        switch result {
        case .success(let urls):
            guard let url = urls.first else { return }
            let scoped = url.startAccessingSecurityScopedResource()
            defer {
                if scoped { url.stopAccessingSecurityScopedResource() }
            }
            do {
                let data = try Data(contentsOf: url)
                let decoded = try JSONDecoder().decode(SlateBackupPayload.self, from: data)
                store.preferredEngine = decoded.preferredEngine
                store.autoPiP = decoded.autoPiP
                store.defaultSubtitleLang = decoded.defaultSubtitleLang
                store.subtitleSize = decoded.subtitleSize
                store.defaultAspectMode = decoded.defaultAspectMode
                statusMessage = "Restored preferences from backup exported \(decoded.exportedAt)."
                store.showToast("Backup imported")
            } catch {
                statusMessage = "Could not read this backup file. Make sure it is a valid SLATE JSON backup."
                store.showToast("Invalid backup file", isError: true)
            }
        case .failure:
            statusMessage = "Import cancelled."
        }
    }
}

// MARK: - 8. About

private struct AboutSettingsSection: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    var body: some View {
        let device = deviceWord(isTablet: formFactor.isTablet)

        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: SlateSpace.s12) {
                SlateBrandMark(expanded: true, markSize: 32)
                Text("SLATE is a player for your own playlists and personal media servers. It comes with no content.")
                    .font(SlateFont.body)
                    .foregroundStyle(SlateColors.inkSecondary)
            }
            .padding(.horizontal, touchEdge(for: formFactor))
            .padding(.vertical, SlateSpace.s16)

            SettingsDivider()

            SettingsRowView(label: "Version", value: "1.1.0")
            SettingsDivider()

            SettingsRowView(
                label: "Privacy",
                value: "On this \(device)",
                help: "Your playlist credentials, watch history, and profile data stay on your device unless you enable encrypted sync."
            )
            SettingsDivider()

            SettingsRowView(
                label: "Open-source notices",
                help: "SLATE uses VLCKit (LGPLv2.1+), FFmpeg (LGPLv2.1+ / GPLv3), and Archivo Condensed (SIL Open Font License 1.1). Source offers and license texts are published at getslate.fyi/licenses."
            )
            SettingsDivider()

            SettingsRowView(
                label: "Website",
                value: "getslate.fyi",
                action: { openURL("https://getslate.fyi") }
            )
            SettingsDivider()

            SettingsRowView(
                label: "Privacy policy",
                value: "getslate.fyi/privacy",
                action: { openURL("https://getslate.fyi/privacy") }
            )
            SettingsDivider()

            SettingsRowView(
                label: "Licenses",
                value: "getslate.fyi/licenses",
                action: { openURL("https://getslate.fyi/licenses") }
            )
        }
    }

    private func openURL(_ raw: String) {
        #if canImport(UIKit)
        if let url = URL(string: raw) {
            UIApplication.shared.open(url)
        }
        #endif
    }
}

// MARK: - Date Formatting Helpers

private func formatSyncTimestamp(_ epochMs: Int64) -> String {
    guard epochMs > 0 else { return "never" }
    let date = Date(timeIntervalSince1970: Double(epochMs) / 1000.0)
    return date.formatted(.relative(presentation: .named))
}

private func formatShortDate(_ epochSecondsOrMs: Int64) -> String {
    guard epochSecondsOrMs > 0 else { return "recently" }
    let seconds = epochSecondsOrMs > 10_000_000_000 ? Double(epochSecondsOrMs) / 1000.0 : Double(epochSecondsOrMs)
    let date = Date(timeIntervalSince1970: seconds)
    return "Seen \(date.formatted(date: .abbreviated, time: .omitted))"
}
