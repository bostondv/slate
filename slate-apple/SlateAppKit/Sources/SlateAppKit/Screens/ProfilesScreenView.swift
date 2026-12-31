import SwiftUI

private enum ProfileAccentPresets {
    static let all: [(argb: UInt64, label: String)] = [
        (0xFF3B82F6, "Blue"),
        (0xFF22C55E, "Green"),
        (0xFFE5483B, "Red"),
        (0xFF8B5CF6, "Violet"),
        (0xFFF59E0B, "Amber"),
        (0xFF06B6D4, "Cyan"),
        (0xFFEC4899, "Pink"),
        (0xFFF4F2EC, "Bone"),
    ]
}

private enum KidsAvatarOptions {
    static let all: [(key: String, label: String, systemImage: String)] = [
        ("sparkles", "Sparkles", "sparkles"),
        ("star", "Star", "star.fill"),
        ("moon", "Moon", "moon.stars.fill"),
        ("leaf", "Leaf", "leaf.fill"),
        ("bolt", "Bolt", "bolt.fill"),
        ("heart", "Heart", "heart.fill"),
    ]
}

private let quickProfileNames = ["Dad", "Mom", "Kids", "Guest", "Family"]
private let defaultProfileId: Int64 = 1
private let profileNameMaxLength = 24

public struct ProfilesScreenView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var isManaging: Bool = false
    @State private var showingCreateSheet: Bool = false
    @State private var editingProfile: SwiftProfile?

    private var inKidsMode: Bool {
        store.activeProfile?.isKids == true
    }

    private var canManage: Bool {
        !inKidsMode && !store.profiles.isEmpty
    }

    private var gridColumns: [GridItem] {
        [GridItem(.adaptive(minimum: 112, maximum: 132), spacing: SlateSpace.s24)]
    }

    public init() {}

    public var body: some View {
        ZStack {
            SlateColors.canvas.ignoresSafeArea()

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: SlateSpace.s28) {
                    Spacer(minLength: SlateSpace.s24)

                    Text(isManaging ? "MANAGE PROFILES" : "WHO'S WATCHING?")
                        .font(SlateFont.pageTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .multilineTextAlignment(.center)
                        .accessibilityAddTraits(.isHeader)

                    LazyVGrid(columns: gridColumns, spacing: SlateSpace.s20) {
                        ForEach(store.profiles) { profile in
                            profileTile(profile)
                        }

                        if canManage && !isManaging {
                            addProfileTile
                        }
                    }
                    .frame(maxWidth: 560)
                    .padding(.horizontal, SlateSpace.s16)

                    VStack(spacing: SlateSpace.s8) {
                        if canManage {
                            TouchSecondaryButton(
                                isManaging ? "Done" : "Manage profiles",
                                systemImage: isManaging ? nil : "pencil",
                                fullWidth: true,
                                action: { isManaging.toggle() }
                            )
                        }

                        if !isManaging {
                            if !formFactor.isTablet {
                                TouchSecondaryButton(
                                    "Settings",
                                    systemImage: "gearshape",
                                    fullWidth: true,
                                    action: {
                                        store.dismissOverlay()
                                        store.openSettings()
                                    }
                                )
                            }

                            if store.activeProfile != nil {
                                TouchSecondaryButton(
                                    "Close",
                                    fullWidth: true,
                                    action: { store.dismissOverlay() }
                                )
                            }
                        }
                    }
                    .frame(maxWidth: 340)

                    Spacer(minLength: SlateSpace.s24)
                }
                .padding(SlateSpace.s24)
                .frame(maxWidth: .infinity)
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onChange(of: inKidsMode) { _, newValue in
            if newValue {
                isManaging = false
            }
        }
        .sheet(isPresented: $showingCreateSheet) {
            ProfileEditorSheet(
                mode: .create(defaultName: "Profile \(store.profiles.count + 1)"),
                canDelete: false,
                onSave: { name, isKids, avatarKey, accentHex, pin, _ in
                    do {
                        _ = try await store.upsertProfile(
                            id: 0,
                            name: name,
                            isKids: isKids,
                            avatarKey: avatarKey,
                            accentHex: accentHex,
                            pin: pin
                        )
                        showingCreateSheet = false
                        store.showToast("Profile created")
                    } catch {
                        store.showToast("Could not create profile", isError: true)
                    }
                },
                onDelete: {},
                onKidsLiveChannels: {},
                onDismiss: { showingCreateSheet = false }
            )
            .preferredColorScheme(.dark)
        }
        .sheet(item: $editingProfile) { profile in
            ProfileEditorSheet(
                mode: .edit(profile),
                canDelete: profile.id != defaultProfileId && store.profiles.count > 1,
                onSave: { name, isKids, avatarKey, accentHex, pin, existingPinHash in
                    do {
                        _ = try await store.upsertProfile(
                            id: profile.id,
                            name: name,
                            isKids: isKids,
                            avatarKey: avatarKey,
                            accentHex: accentHex,
                            pin: pin,
                            existingPinHash: existingPinHash
                        )
                        editingProfile = nil
                        store.showToast("Profile saved")
                    } catch {
                        store.showToast("Could not save profile", isError: true)
                    }
                },
                onDelete: {
                    let targetId = profile.id
                    editingProfile = nil
                    Task {
                        await store.deleteProfile(id: targetId)
                    }
                },
                onKidsLiveChannels: {
                    editingProfile = nil
                    store.activeOverlay = .kidsLiveEditor(profile: profile)
                },
                onDismiss: { editingProfile = nil }
            )
            .preferredColorScheme(.dark)
        }
    }

    // MARK: - Profile Tiles

    private func profileTile(_ profile: SwiftProfile) -> some View {
        let isActive = profile.id == store.activeProfile?.id

        return Button {
            if isManaging && canManage {
                editingProfile = profile
            } else if profile.hasPin {
                store.activeOverlay = .pinPad(profile: profile)
            } else {
                Task {
                    await store.selectProfile(profile)
                    store.dismissOverlay()
                }
            }
        } label: {
            VStack(spacing: SlateSpace.s8) {
                ZStack {
                    ProfileAvatarView(
                        name: profile.name,
                        accentARGB: profile.accentHex,
                        isKids: profile.isKids,
                        size: 96
                    )

                    if isActive && !isManaging {
                        Circle()
                            .stroke(SlateColors.focusBorder, lineWidth: 2)
                            .frame(width: 102, height: 102)
                    }
                }
                .frame(width: 104, height: 104)

                Text(profile.name)
                    .font(SlateFont.rowTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(1)

                Group {
                    if isManaging {
                        Image(systemName: "pencil")
                    } else if profile.hasPin {
                        Image(systemName: "lock")
                    } else if profile.isKids {
                        Text("KIDS")
                            .font(SlateFont.caption)
                    } else {
                        Color.clear
                    }
                }
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(SlateColors.inkMuted)
                .frame(height: 16)
            }
            .frame(maxWidth: .infinity)
            .padding(SlateSpace.s6)
            .contentShape(RoundedRectangle(cornerRadius: SlateRadius.md))
        }
        .buttonStyle(SlatePressButtonStyle())
        .accessibilityElement(children: .combine)
        .accessibilityLabel(accessibilityLabel(for: profile, isActive: isActive))
    }

    private var addProfileTile: some View {
        Button {
            showingCreateSheet = true
        } label: {
            VStack(spacing: SlateSpace.s8) {
                ZStack {
                    Circle()
                        .fill(SlateColors.cardElevated)
                        .frame(width: 96, height: 96)
                    Image(systemName: "plus")
                        .font(.system(size: 32, weight: .medium))
                        .foregroundStyle(SlateColors.inkSecondary)
                }
                .frame(width: 104, height: 104)

                Text("Add profile")
                    .font(SlateFont.rowTitle)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .lineLimit(1)

                Color.clear
                    .frame(height: 16)
            }
            .frame(maxWidth: .infinity)
            .padding(SlateSpace.s6)
            .contentShape(RoundedRectangle(cornerRadius: SlateRadius.md))
        }
        .buttonStyle(SlatePressButtonStyle())
        .accessibilityLabel("Add profile")
    }

    private func accessibilityLabel(for profile: SwiftProfile, isActive: Bool) -> String {
        var parts = [profile.name]
        if isActive { parts.append("current") }
        if profile.isKids { parts.append("kids") }
        if profile.hasPin { parts.append("PIN protected") }
        return parts.joined(separator: ", ")
    }
}

// MARK: - Create / Edit Profile Sheet

private struct ProfileEditorSheet: View {
    enum Mode {
        case create(defaultName: String)
        case edit(SwiftProfile)
    }

    let mode: Mode
    let canDelete: Bool
    let onSave: (
        _ name: String,
        _ isKids: Bool,
        _ avatarKey: String,
        _ accentHex: UInt64,
        _ pin: String?,
        _ existingPinHash: String
    ) async -> Void
    let onDelete: () -> Void
    let onKidsLiveChannels: () -> Void
    let onDismiss: () -> Void

    @Environment(\.touchFormFactor) private var formFactor

    @State private var name: String = ""
    @State private var isKids: Bool = false
    @State private var accentHex: UInt64 = 0xFF3B82F6
    @State private var avatarKey: String = "sparkles"
    @State private var existingPinHash: String = ""
    @State private var pendingPin: String?
    @State private var hasPin: Bool = false
    @State private var showingPinPad: Bool = false
    @State private var confirmingDelete: Bool = false
    @State private var isSaving: Bool = false

    private var isEditing: Bool {
        if case .edit = mode { return true }
        return false
    }

    private var headerTitle: String {
        switch mode {
        case .create: return "ADD A PROFILE"
        case .edit(let profile): return profile.name.uppercased()
        }
    }

    private var placeholderName: String {
        switch mode {
        case .create(let defaultName): return isKids ? "Kids" : defaultName
        case .edit: return "Profile name"
        }
    }

    private var resolvedName: String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? placeholderName : String(trimmed.prefix(profileNameMaxLength))
    }

    private var device: String {
        deviceWord(isTablet: formFactor.isTablet)
    }

    var body: some View {
        ZStack(alignment: .top) {
            SlateColors.canvas.ignoresSafeArea()

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: SlateSpace.s18) {
                    Text(headerTitle)
                        .font(SlateFont.pageTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .multilineTextAlignment(.center)
                        .accessibilityAddTraits(.isHeader)

                    ProfileAvatarView(
                        name: resolvedName,
                        accentARGB: accentHex,
                        isKids: isKids,
                        size: 108
                    )

                    Text(isKids ? "Kids: only titles rated for children" : "Everything in your playlists")
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .multilineTextAlignment(.center)

                    VStack(alignment: .leading, spacing: SlateSpace.s14) {
                        TouchTextField(
                            label: "Name",
                            placeholder: placeholderName,
                            text: $name
                        )
                        .onChange(of: name) { _, newValue in
                            if newValue.count > profileNameMaxLength {
                                name = String(newValue.prefix(profileNameMaxLength))
                            }
                        }

                        if !isEditing {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: SlateSpace.s8) {
                                    ForEach(quickProfileNames, id: \.self) { preset in
                                        TouchChip(
                                            title: preset,
                                            selected: name == preset,
                                            action: {
                                                name = preset
                                                if preset == "Kids" {
                                                    chooseKids()
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        HStack(spacing: SlateSpace.s8) {
                            TouchChip(
                                title: "Adult",
                                selected: !isKids,
                                action: { isKids = false }
                            )
                            TouchChip(
                                title: "Kids",
                                selected: isKids,
                                action: chooseKids
                            )
                        }

                        accentPicker

                        if isKids {
                            avatarPicker
                        }

                        if case .edit = mode, isKids {
                            TouchSecondaryButton(
                                "Kids Live TV channels",
                                systemImage: "tv",
                                fullWidth: true,
                                action: onKidsLiveChannels
                            )
                        }

                        if !isKids {
                            TouchSecondaryButton(
                                hasPin ? "Change PIN" : "Set a PIN",
                                systemImage: "lock",
                                fullWidth: true,
                                action: { showingPinPad = true }
                            )

                            if hasPin {
                                TouchSecondaryButton(
                                    "Remove PIN",
                                    systemImage: "lock.open",
                                    fullWidth: true,
                                    action: {
                                        pendingPin = ""
                                        hasPin = false
                                    }
                                )
                            }
                        }

                        if canDelete {
                            TouchSecondaryButton(
                                "Delete profile",
                                systemImage: "trash",
                                fullWidth: true,
                                action: { confirmingDelete = true }
                            )
                        }

                        TouchPrimaryButton(
                            isSaving ? "Saving…" : (isEditing ? "Done" : "Create profile"),
                            isEnabled: !isSaving,
                            fullWidth: true,
                            action: saveProfile
                        )

                        TouchSecondaryButton(
                            "Cancel",
                            fullWidth: true,
                            action: onDismiss
                        )
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(maxWidth: 480)
                .padding(.horizontal, SlateSpace.s20)
                .padding(.vertical, SlateSpace.s32)
                .frame(maxWidth: .infinity)
            }

            SlateRgbBar(height: 5)
                .ignoresSafeArea(edges: .horizontal)
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onAppear(perform: hydrateInitialState)
        .fullScreenCover(isPresented: $showingPinPad) {
            PinPadScreenView(
                title: isEditing ? "Choose a PIN for \(resolvedName)" : "Choose a PIN",
                subtitle: "Four digits",
                onSubmitPin: { entered in
                    pendingPin = entered
                    hasPin = true
                    showingPinPad = false
                },
                onDismiss: { showingPinPad = false }
            )
            .preferredColorScheme(.dark)
        }
        .confirmationDialog(
            "Delete \(resolvedName)?",
            isPresented: $confirmingDelete,
            titleVisibility: .visible
        ) {
            Button("Delete profile", role: .destructive, action: onDelete)
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Its watch history, saved titles, and favorites are removed from this \(device).")
        }
    }

    private var accentPicker: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s8) {
            Text("Color")
                .font(SlateFont.meta)
                .foregroundStyle(SlateColors.inkSecondary)

            let available = ProfileAccentPresets.all.filter { !(isKids && $0.argb == 0xFFF4F2EC) }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 48, maximum: 56), spacing: SlateSpace.s8)], spacing: SlateSpace.s8) {
                ForEach(available, id: \.argb) { preset in
                    let isSelected = accentHex == preset.argb
                    Button {
                        accentHex = preset.argb
                    } label: {
                        ZStack {
                            Circle()
                                .stroke(isSelected ? SlateColors.inkPrimary : .clear, lineWidth: 2)
                                .frame(width: 48, height: 48)

                            Circle()
                                .fill(Color(argb: preset.argb))
                                .frame(width: 36, height: 36)

                            if isSelected {
                                let ink = Color.relativeLuminance(ofARGB: preset.argb) > 0.2
                                    ? SlateColors.ctaPrimaryInk
                                    : SlateColors.inkPrimary
                                Image(systemName: "checkmark")
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundStyle(ink)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(preset.label)
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                }
            }
        }
    }

    private var avatarPicker: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s8) {
            Text("Badge")
                .font(SlateFont.meta)
                .foregroundStyle(SlateColors.inkSecondary)

            LazyVGrid(columns: [GridItem(.adaptive(minimum: 52, maximum: 60), spacing: SlateSpace.s8)], spacing: SlateSpace.s8) {
                ForEach(KidsAvatarOptions.all, id: \.key) { option in
                    let isSelected = avatarKey == option.key
                    let ink = Color.relativeLuminance(ofARGB: accentHex) > 0.2
                        ? SlateColors.ctaPrimaryInk
                        : SlateColors.inkPrimary
                    Button {
                        avatarKey = option.key
                    } label: {
                        ZStack {
                            Circle()
                                .stroke(isSelected ? SlateColors.inkPrimary : .clear, lineWidth: 2)
                                .frame(width: 52, height: 52)
                            Circle()
                                .fill(Color(argb: accentHex))
                                .frame(width: 40, height: 40)
                            Image(systemName: option.systemImage)
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundStyle(ink)
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(option.label)
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                }
            }
        }
    }

    private func chooseKids() {
        isKids = true
        if accentHex == 0xFFF4F2EC {
            accentHex = 0xFF3B82F6
        }
    }

    private func hydrateInitialState() {
        switch mode {
        case .create:
            name = ""
            isKids = false
            accentHex = 0xFF3B82F6
            avatarKey = "sparkles"
            existingPinHash = ""
            pendingPin = nil
            hasPin = false
        case .edit(let profile):
            name = profile.name
            isKids = profile.isKids
            accentHex = profile.accentHex
            avatarKey = profile.avatarKey.isEmpty ? "sparkles" : profile.avatarKey
            existingPinHash = profile.pinHash
            pendingPin = nil
            hasPin = profile.hasPin
        }
    }

    private func saveProfile() {
        guard !isSaving else { return }
        isSaving = true
        let effectivePin: String? = isKids ? "" : pendingPin
        Task {
            await onSave(resolvedName, isKids, avatarKey, accentHex, effectivePin, existingPinHash)
            isSaving = false
        }
    }
}
