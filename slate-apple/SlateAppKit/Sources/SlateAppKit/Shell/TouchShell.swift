import SwiftUI

/// Adaptive page header used at the top of root screens.
/// On iPhone, carries the Search icon and Profile avatar (since there is no left rail).
/// On iPad, the left rail owns Search & Profile, so the header stays calm and title-focused.
public struct TouchPageHeader<TrailingContent: View>: View {
    public let title: String
    public let useRgbMark: Bool
    private let trailingContent: () -> TrailingContent

    @Environment(\.touchFormFactor) private var formFactor
    @Environment(SlateStore.self) private var store

    public init(
        title: String,
        useRgbMark: Bool = false,
        @ViewBuilder trailing: @escaping () -> TrailingContent
    ) {
        self.title = title
        self.useRgbMark = useRgbMark
        self.trailingContent = trailing
    }

    public var body: some View {
        HStack(spacing: SlateSpace.s12) {
            if useRgbMark {
                SlateBrandMark(expanded: true, markSize: 26)
            } else {
                Text(title)
                    .font(SlateFont.pageTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(1)
            }

            Spacer(minLength: SlateSpace.s8)

            trailingContent()

            if !formFactor.isTablet {
                TouchIconButton(
                    systemImage: "magnifyingglass",
                    accessibilityLabel: "Search",
                    action: { store.openSearch() }
                )

                Button {
                    store.activeOverlay = .profiles
                } label: {
                    ProfileAvatarView(
                        name: store.activeProfile?.name ?? "S",
                        accentARGB: store.activeProfile?.accentHex ?? 0xFF3B82F6,
                        isKids: store.activeProfile?.isKids ?? false,
                        size: 30
                    )
                    .frame(width: SlateSize.minTouchTarget, height: SlateSize.minTouchTarget)
                    .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Switch profile")
            }
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.top, SlateSpace.s8)
        .padding(.bottom, SlateSpace.s4)
    }
}

public extension TouchPageHeader where TrailingContent == EmptyView {
    init(title: String, useRgbMark: Bool = false) {
        self.init(title: title, useRgbMark: useRgbMark, trailing: { EmptyView() })
    }
}

/// Adaptive frame matching `TouchShell.kt`:
/// - Phone (`< 600pt` wide or `< 480pt` tall): Bottom tab bar (`Home`, `Live TV`, `Movies`, `Series`, `Library`),
///   `1pt hairlineCard` top divider, `68pt` min height, `#F4F2EC` active / `#868692` inactive.
/// - Tablet (`>= 600 × 480pt`): Left `TouchRail` (`88pt` wide, vertically scrollable) with
///   `SlateRgbMark (36pt)`, Search + 5 tabs (`80×62pt`), spacer, Profile Avatar (`32pt`), Settings icon (`48pt`).
public struct TouchShell<Content: View>: View {
    public let selected: SlateDestination
    public let onSelect: (SlateDestination) -> Void
    public let profile: SwiftProfile?
    public let onProfile: () -> Void
    public let onSettings: () -> Void
    private let content: () -> Content

    @Environment(\.touchFormFactor) private var formFactor

    public init(
        selected: SlateDestination,
        onSelect: @escaping (SlateDestination) -> Void,
        profile: SwiftProfile?,
        onProfile: @escaping () -> Void,
        onSettings: @escaping () -> Void,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.selected = selected
        self.onSelect = onSelect
        self.profile = profile
        self.onProfile = onProfile
        self.onSettings = onSettings
        self.content = content
    }

    public var body: some View {
        if formFactor.isTablet {
            HStack(spacing: 0) {
                TouchRail(
                    selected: selected,
                    onSelect: onSelect,
                    profile: profile,
                    onProfile: onProfile,
                    onSettings: onSettings
                )
                .background(SlateColors.canvas)

                Rectangle()
                    .fill(SlateColors.hairlineCard)
                    .frame(width: SlateSize.hairline)

                content()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        } else {
            VStack(spacing: 0) {
                content()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                Rectangle()
                    .fill(SlateColors.hairlineCard)
                    .frame(height: SlateSize.hairline)

                TouchBottomTabBar(
                    selected: selected,
                    onSelect: onSelect
                )
                .background(SlateColors.canvas)
            }
        }
    }
}

private struct TouchBottomTabBar: View {
    let selected: SlateDestination
    let onSelect: (SlateDestination) -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(SlateDestination.primaryTabs) { destination in
                TouchNavItem(
                    destination: destination,
                    isSelected: destination == selected,
                    onSelect: onSelect
                )
                .frame(maxWidth: .infinity)
                .frame(minHeight: 68)
            }
        }
        .padding(.horizontal, SlateSpace.s6)
    }
}

private struct TouchRail: View {
    let selected: SlateDestination
    let onSelect: (SlateDestination) -> Void
    let profile: SwiftProfile?
    let onProfile: () -> Void
    let onSettings: () -> Void

    var body: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(spacing: SlateSpace.s6) {
                SlateRgbMark(size: 36)
                    .padding(.bottom, SlateSpace.s18)
                    .accessibilityLabel("SLATE")

                ForEach([SlateDestination.search] + SlateDestination.primaryTabs) { destination in
                    TouchNavItem(
                        destination: destination,
                        isSelected: destination == selected,
                        onSelect: onSelect
                    )
                    .frame(width: 80)
                    .frame(minHeight: 62)
                }

                Spacer(minLength: SlateSpace.s24)

                Button(action: onProfile) {
                    ProfileAvatarView(
                        name: profile?.name ?? "S",
                        accentARGB: profile?.accentHex ?? 0xFF3B82F6,
                        isKids: profile?.isKids ?? false,
                        size: 32
                    )
                    .frame(width: SlateSize.minTouchTarget, height: SlateSize.minTouchTarget)
                    .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Switch profile")

                Button(action: onSettings) {
                    Image(systemName: selected == .settings ? "gearshape.fill" : "gearshape")
                        .font(.system(size: 22, weight: .medium))
                        .foregroundStyle(selected == .settings ? SlateColors.inkPrimary : SlateColors.inkMuted)
                        .frame(width: SlateSize.minTouchTarget, height: SlateSize.minTouchTarget)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Settings")
                .accessibilityAddTraits(selected == .settings ? [.isSelected] : [])
            }
            .padding(.vertical, SlateSpace.s20)
        }
        .frame(width: 88)
        .frame(maxHeight: .infinity)
    }
}

private struct TouchNavItem: View {
    let destination: SlateDestination
    let isSelected: Bool
    let onSelect: (SlateDestination) -> Void

    var body: some View {
        let ink = isSelected ? SlateColors.inkPrimary : SlateColors.inkMuted

        Button {
            onSelect(destination)
        } label: {
            VStack(spacing: SlateSpace.s4) {
                Image(systemName: isSelected ? destination.activeSystemImage : destination.systemImage)
                    .font(.system(size: 20, weight: isSelected ? .semibold : .regular))
                    .foregroundStyle(ink)
                    .frame(height: 24)

                Text(destination.label)
                    .font(SlateFont.caption.weight(isSelected ? .semibold : .medium))
                    .foregroundStyle(ink)
                    .lineLimit(1)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityLabel(destination.label)
    }
}

/// Opaque full-screen container layer so taps and VoiceOver never leak to views underneath.
public struct TouchFullScreenLayer<Content: View>: View {
    private let content: () -> Content

    public init(@ViewBuilder content: @escaping () -> Content) {
        self.content = content
    }

    public var body: some View {
        ZStack {
            SlateColors.canvas.ignoresSafeArea()
            content()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        .accessibilityAddTraits(.isModal)
    }
}
