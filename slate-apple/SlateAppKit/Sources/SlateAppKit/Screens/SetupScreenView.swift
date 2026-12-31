import SwiftUI

private enum SetupSourceTab: Int, CaseIterable, Identifiable {
    case xtream = 0
    case m3u = 1
    case stalker = 2
    case personalServer = 3

    var id: Int { rawValue }

    var title: String {
        switch self {
        case .xtream: return "Xtream"
        case .m3u: return "M3U"
        case .stalker: return "MAC Portal"
        case .personalServer: return "Server"
        }
    }
}

private enum PersonalServerProtocol: String, CaseIterable, Identifiable {
    case plex = "PLEX"
    case jellyfin = "JELLYFIN"
    case emby = "EMBY"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .plex: return "Plex"
        case .jellyfin: return "Jellyfin"
        case .emby: return "Emby"
        }
    }

    var placeholderUrl: String {
        switch self {
        case .plex: return "https://plex.example.com:32400"
        case .jellyfin: return "http://192.168.1.10:8096"
        case .emby: return "http://192.168.1.10:8096"
        }
    }

    var tokenLabel: String {
        switch self {
        case .plex: return "X-Plex-Token"
        case .jellyfin, .emby: return "API Key / Access Token"
        }
    }
}

public struct SetupScreenView: View {
    public let isAddingSource: Bool

    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var selectedTab: SetupSourceTab = .xtream
    @State private var playlistName: String = ""
    @State private var showOptionalDetails: Bool = false

    // Xtream
    @State private var xtreamServerUrl: String = ""
    @State private var xtreamUsername: String = ""
    @State private var xtreamPassword: String = ""
    @State private var xtreamEpgUrl: String = ""

    // M3U
    @State private var m3uUrl: String = ""
    @State private var m3uEpgUrl: String = ""

    // Stalker / MAC Portal
    @State private var portalUrl: String = ""
    @State private var macAddress: String = "00:1A:79:00:00:00"

    // Personal Server (Plex / Jellyfin / Emby)
    @State private var serverProtocol: PersonalServerProtocol = .jellyfin
    @State private var personalServerUrl: String = ""
    @State private var personalServerToken: String = ""
    @State private var personalServerUserId: String = ""

    // Submission & validation
    @State private var isSubmitting: Bool = false
    @State private var errorMessage: String?
    @State private var missingFields: Set<String> = []

    public init(isAddingSource: Bool = false) {
        self.isAddingSource = isAddingSource
    }

    private var canDismiss: Bool {
        isAddingSource || !store.playlists.isEmpty
    }

    private var device: String {
        deviceWord(isTablet: formFactor.isTablet)
    }

    public var body: some View {
        GeometryReader { proxy in
            let twoPane = proxy.size.width >= 840 && proxy.size.height >= 480

            ZStack(alignment: .top) {
                SlateColors.canvas.ignoresSafeArea()

                if twoPane {
                    HStack(alignment: .center, spacing: 96) {
                        ScrollView(.vertical, showsIndicators: false) {
                            VStack(alignment: .leading, spacing: SlateSpace.s36) {
                                introBlock(twoPane: true)
                                linkBlock
                            }
                            .padding(.vertical, SlateSpace.s48)
                        }
                        .frame(maxWidth: .infinity)

                        ScrollView(.vertical, showsIndicators: false) {
                            formFields
                                .padding(.vertical, SlateSpace.s48)
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .padding(.horizontal, 96)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView(.vertical, showsIndicators: false) {
                        VStack(alignment: .leading, spacing: SlateSpace.s20) {
                            introBlock(twoPane: false)
                            formFields

                            if !store.isLinked {
                                Rectangle()
                                    .fill(SlateColors.hairlineCard)
                                    .frame(height: SlateSize.hairline)
                                linkBlock
                            }
                        }
                        .frame(maxWidth: 520, alignment: .leading)
                        .padding(.horizontal, SlateSpace.s16)
                        .padding(.vertical, SlateSpace.s32)
                        .frame(maxWidth: .infinity)
                    }
                }

                SlateRgbBar(height: 5)
                    .ignoresSafeArea(edges: .horizontal)

                if canDismiss {
                    HStack {
                        Spacer()
                        TouchIconButton(
                            systemImage: "xmark",
                            accessibilityLabel: "Close",
                            action: { store.dismissOverlay() }
                        )
                    }
                    .padding(.top, SlateSpace.s12)
                    .padding(.trailing, SlateSpace.s8)
                }
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onAppear {
            if macAddress == "00:1A:79:00:00:00" {
                macAddress = Self.generateVirtualMac()
            }
        }
    }

    // MARK: - Intro & Link Blocks

    private func introBlock(twoPane: Bool) -> some View {
        VStack(alignment: .leading, spacing: SlateSpace.s14) {
            SlateRgbMark(size: 48)

            Text(isAddingSource ? "ADD A SOURCE" : "ADD A PLAYLIST")
                .font(twoPane ? SlateFont.heroLarge : SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .accessibilityAddTraits(.isHeader)

            Text("SLATE is a player. It comes with no channels, playlists, or content.")
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
        }
    }

    @ViewBuilder
    private var linkBlock: some View {
        if !store.isLinked {
            VStack(alignment: .leading, spacing: SlateSpace.s8) {
                Text("Already have Premium?")
                    .font(SlateFont.section)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .accessibilityAddTraits(.isHeader)

                Text("Link this \(device) to bring over your playlists, profiles, history, and favorites.")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)

                TouchSecondaryButton(
                    "Link this \(device)",
                    systemImage: "qrcode.viewfinder",
                    isEnabled: !isSubmitting,
                    action: { store.activeOverlay = .linkDevice }
                )
            }
        }
    }

    // MARK: - Form Fields

    private var formFields: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s16) {
            TouchTabStrip(
                tabs: SetupSourceTab.allCases.map(\.title),
                selectedIndex: selectedTab.rawValue,
                useRgbBar: false,
                onSelect: { index in
                    if let tab = SetupSourceTab(rawValue: index) {
                        selectedTab = tab
                        errorMessage = nil
                        missingFields = []
                    }
                }
            )
            .padding(.horizontal, -touchEdge(for: formFactor))

            sourceSpecificFields

            optionalDetailsSection

            if let errorMessage, !errorMessage.isEmpty {
                Text(errorMessage)
                    .font(SlateFont.body)
                    .foregroundStyle(SlateColors.stateLive)
                    .accessibilityLabel("Error: \(errorMessage)")
            }

            if isSubmitting || store.isSyncing {
                syncProgressView
            }

            TouchPrimaryButton(
                isSubmitting || store.isSyncing ? "Adding…" : "Add playlist",
                isEnabled: !isSubmitting && !store.isSyncing,
                fullWidth: true,
                action: submitForm
            )
        }
    }

    @ViewBuilder
    private var sourceSpecificFields: some View {
        switch selectedTab {
        case .xtream:
            validatedField(
                key: "xtreamServerUrl",
                label: "Server address",
                placeholder: "http://example.com:8080",
                text: $xtreamServerUrl,
                isURL: true
            )
            validatedField(
                key: "xtreamUsername",
                label: "Username",
                placeholder: "From your provider",
                text: $xtreamUsername
            )
            validatedField(
                key: "xtreamPassword",
                label: "Password",
                placeholder: "From your provider",
                text: $xtreamPassword,
                isSecure: true
            )
            validatedField(
                key: "xtreamEpgUrl",
                label: "Guide address (optional)",
                placeholder: "XMLTV, http://",
                text: $xtreamEpgUrl,
                isURL: true
            )

        case .m3u:
            validatedField(
                key: "m3uUrl",
                label: "Playlist address",
                placeholder: "https://example.com/playlist.m3u",
                text: $m3uUrl,
                isURL: true
            )
            validatedField(
                key: "m3uEpgUrl",
                label: "Guide address (optional)",
                placeholder: "XMLTV, http://",
                text: $m3uEpgUrl,
                isURL: true
            )

        case .stalker:
            validatedField(
                key: "portalUrl",
                label: "Portal address",
                placeholder: "http://portal.example.com/c/",
                text: $portalUrl,
                isURL: true
            )
            VStack(alignment: .leading, spacing: SlateSpace.s4) {
                validatedField(
                    key: "macAddress",
                    label: "MAC address",
                    placeholder: "00:1A:79:12:34:56",
                    text: $macAddress
                )
                Text("Filled with this \(device)'s own virtual MAC. Replace it if your provider registered another.")
                    .font(SlateFont.caption)
                    .foregroundStyle(SlateColors.inkMuted)
            }

        case .personalServer:
            VStack(alignment: .leading, spacing: SlateSpace.s8) {
                Text("Server type")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)

                HStack(spacing: SlateSpace.s8) {
                    ForEach(PersonalServerProtocol.allCases) { proto in
                        TouchChip(
                            title: proto.label,
                            selected: serverProtocol == proto,
                            action: {
                                serverProtocol = proto
                                errorMessage = nil
                                missingFields = []
                            }
                        )
                    }
                }
            }

            validatedField(
                key: "personalServerUrl",
                label: "Server address",
                placeholder: serverProtocol.placeholderUrl,
                text: $personalServerUrl,
                isURL: true
            )
            validatedField(
                key: "personalServerToken",
                label: serverProtocol.tokenLabel,
                placeholder: "Paste your token",
                text: $personalServerToken,
                isSecure: true
            )
            if serverProtocol != .plex {
                validatedField(
                    key: "personalServerUserId",
                    label: "User ID (optional)",
                    placeholder: "Leave blank to auto-detect",
                    text: $personalServerUserId
                )
            }
        }
    }

    @ViewBuilder
    private var optionalDetailsSection: some View {
        if showOptionalDetails {
            TouchTextField(
                label: "Playlist name (optional)",
                placeholder: defaultPlaylistName,
                text: $playlistName,
                onSubmit: submitForm
            )
        } else {
            TouchSecondaryButton(
                "Add a custom name",
                systemImage: "tag",
                isEnabled: !isSubmitting,
                action: { showOptionalDetails = true }
            )
        }
    }

    private var syncProgressView: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s8) {
            HStack(spacing: SlateSpace.s12) {
                SlateSpinner(size: 22)
                Text(store.syncStatusText.isEmpty ? "Connecting…" : store.syncStatusText)
                    .font(SlateFont.body)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .lineLimit(2)
            }
            TouchProgressStrip(progress: max(store.syncProgress, 0.08), isLive: false, height: 4)
        }
        .padding(SlateSpace.s14)
        .background(
            RoundedRectangle(cornerRadius: SlateRadius.md)
                .fill(SlateColors.cardElevated)
        )
    }

    @ViewBuilder
    private func validatedField(
        key: String,
        label: String,
        placeholder: String,
        text: Binding<String>,
        isSecure: Bool = false,
        isURL: Bool = false
    ) -> some View {
        VStack(alignment: .leading, spacing: SlateSpace.s4) {
            TouchTextField(
                label: label,
                placeholder: placeholder,
                text: text,
                isSecure: isSecure,
                onSubmit: submitForm
            )
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            #if os(iOS)
            .keyboardType(isURL ? .URL : .default)
            #endif

            if missingFields.contains(key) {
                Text("Required")
                    .font(SlateFont.caption)
                    .foregroundStyle(SlateColors.stateLive)
            }
        }
    }

    // MARK: - Actions

    private var defaultPlaylistName: String {
        switch selectedTab {
        case .xtream: return "Xtream Playlist"
        case .m3u: return "M3U Playlist"
        case .stalker: return "MAC Portal"
        case .personalServer: return serverProtocol.label
        }
    }

    private func submitForm() {
        guard !isSubmitting && !store.isSyncing else { return }

        errorMessage = nil
        missingFields = validateMissingFields()
        guard missingFields.isEmpty else {
            errorMessage = "Fill in the required fields to continue."
            return
        }

        let resolvedName = trimmed(playlistName).isEmpty ? defaultPlaylistName : trimmed(playlistName)
        isSubmitting = true

        Task {
            defer { isSubmitting = false }
            do {
                let playlistId: Int64
                switch selectedTab {
                case .xtream:
                    playlistId = try await store.addXtreamPlaylist(
                        name: resolvedName,
                        serverUrl: normalizedURL(xtreamServerUrl),
                        username: trimmed(xtreamUsername),
                        password: xtreamPassword.trimmingCharacters(in: .whitespacesAndNewlines),
                        epgUrl: trimmed(xtreamEpgUrl)
                    )
                case .m3u:
                    playlistId = try await store.addM3uPlaylist(
                        name: resolvedName,
                        m3uUrl: normalizedURL(m3uUrl),
                        epgUrl: trimmed(m3uEpgUrl)
                    )
                case .stalker:
                    playlistId = try await store.addStalkerPlaylist(
                        name: resolvedName,
                        portalUrl: normalizedURL(portalUrl),
                        macAddress: trimmed(macAddress).uppercased()
                    )
                case .personalServer:
                    playlistId = try await store.addPersonalServerPlaylist(
                        name: resolvedName,
                        protocol: serverProtocol.rawValue,
                        serverUrl: normalizedURL(personalServerUrl),
                        token: trimmed(personalServerToken),
                        userId: trimmed(personalServerUserId)
                    )
                }

                let result = try await store.syncPlaylist(id: playlistId)
                let summary = "\(result.totalVodCount) titles · \(result.totalLiveCount) channels loaded"
                store.showToast(summary)
                store.dismissOverlay()
            } catch {
                errorMessage = "Could not connect to this source. Check the address and credentials, then try again."
            }
        }
    }

    private func validateMissingFields() -> Set<String> {
        var missing: Set<String> = []
        switch selectedTab {
        case .xtream:
            if trimmed(xtreamServerUrl).isEmpty { missing.insert("xtreamServerUrl") }
            if trimmed(xtreamUsername).isEmpty { missing.insert("xtreamUsername") }
            if xtreamPassword.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { missing.insert("xtreamPassword") }
        case .m3u:
            if trimmed(m3uUrl).isEmpty { missing.insert("m3uUrl") }
        case .stalker:
            if trimmed(portalUrl).isEmpty { missing.insert("portalUrl") }
            if trimmed(macAddress).isEmpty { missing.insert("macAddress") }
        case .personalServer:
            if trimmed(personalServerUrl).isEmpty { missing.insert("personalServerUrl") }
            if trimmed(personalServerToken).isEmpty { missing.insert("personalServerToken") }
        }
        return missing
    }

    private func trimmed(_ value: String) -> String {
        value.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func normalizedURL(_ raw: String) -> String {
        let value = trimmed(raw)
        if value.contains("://") {
            return value
        }
        return "http://\(value)"
    }

    private static func generateVirtualMac() -> String {
        let key = "slate.ios.virtualMac"
        if let saved = UserDefaults.standard.string(forKey: key), !saved.isEmpty {
            return saved
        }
        let b1 = Int.random(in: 0...255)
        let b2 = Int.random(in: 0...255)
        let b3 = Int.random(in: 0...255)
        let generated = String(format: "00:1A:79:%02X:%02X:%02X", b1, b2, b3)
        UserDefaults.standard.set(generated, forKey: key)
        return generated
    }
}
