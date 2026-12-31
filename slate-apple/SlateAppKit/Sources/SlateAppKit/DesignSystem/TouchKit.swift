import SwiftUI

// MARK: - Section Header

/// Saville single-baseline shelf header: `14×6` color block + title + optional quiet inline tag
/// + optional right-aligned trailing cue. Zero eyebrow kickers.
public struct TouchSectionHeader: View {
    public let title: String
    public let accent: Color
    public let tag: String?
    public let trailing: String?

    @Environment(\.touchFormFactor) private var formFactor

    public init(
        title: String,
        accent: Color = SlateColors.accentMovie,
        tag: String? = nil,
        trailing: String? = nil
    ) {
        self.title = title
        self.accent = accent
        self.tag = tag
        self.trailing = trailing
    }

    public var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: SlateSpace.s8) {
            Rectangle()
                .fill(accent)
                .frame(width: SlateSize.savilleBlockWidth, height: SlateSize.savilleBlockHeight)
                .alignmentGuide(.firstTextBaseline) { d in d[.bottom] - 2 }

            Text(title)
                .font(SlateFont.section)
                .foregroundStyle(SlateColors.inkPrimary)
                .lineLimit(1)
                .accessibilityAddTraits(.isHeader)

            if let tag, !tag.isEmpty {
                Text(tag)
                    .font(SlateFont.caption)
                    .foregroundStyle(SlateColors.inkMuted)
                    .lineLimit(1)
            }

            Spacer(minLength: SlateSpace.s8)

            if let trailing, !trailing.isEmpty {
                Text(trailing)
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkMuted)
                    .lineLimit(1)
            }
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s10)
    }
}

// MARK: - Buttons

/// Quiet press style with zero shadows or glow.
public struct SlatePressButtonStyle: ButtonStyle {
    public init() {}

    public func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .overlay(
                RoundedRectangle(cornerRadius: SlateRadius.md)
                    .fill(configuration.isPressed ? SlateColors.subtleHighlight : .clear)
            )
    }
}

/// Primary screen action: solid bone-white fill with obsidian ink. Min 52pt height, zero shadow/glow.
public struct TouchPrimaryButton: View {
    public let title: String
    public let systemImage: String?
    public let isEnabled: Bool
    public let fullWidth: Bool
    public let action: () -> Void

    public init(
        _ title: String,
        systemImage: String? = nil,
        isEnabled: Bool = true,
        fullWidth: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.systemImage = systemImage
        self.isEnabled = isEnabled
        self.fullWidth = fullWidth
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            HStack(spacing: SlateSpace.s10) {
                if let systemImage {
                    Image(systemName: systemImage)
                        .font(.system(size: 17, weight: .semibold))
                }
                Text(title)
                    .font(SlateFont.button)
                    .lineLimit(1)
            }
            .foregroundStyle(SlateColors.ctaPrimaryInk.opacity(isEnabled ? 1.0 : 0.4))
            .padding(.horizontal, SlateSpace.s20)
            .padding(.vertical, SlateSpace.s10)
            .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: SlateSize.buttonMinHeight)
            .background(
                RoundedRectangle(cornerRadius: SlateRadius.md)
                    .fill(SlateColors.ctaPrimaryBg.opacity(isEnabled ? 1.0 : 0.4))
            )
        }
        .buttonStyle(SlatePressButtonStyle())
        .disabled(!isEnabled)
    }
}

/// Secondary action: crisp label & optional icon on transparent background. Min 52pt height.
public struct TouchSecondaryButton: View {
    public let title: String
    public let systemImage: String?
    public let isEnabled: Bool
    public let fullWidth: Bool
    public let action: () -> Void

    public init(
        _ title: String,
        systemImage: String? = nil,
        isEnabled: Bool = true,
        fullWidth: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.systemImage = systemImage
        self.isEnabled = isEnabled
        self.fullWidth = fullWidth
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            HStack(spacing: SlateSpace.s10) {
                if let systemImage {
                    Image(systemName: systemImage)
                        .font(.system(size: 17, weight: .semibold))
                }
                Text(title)
                    .font(SlateFont.button)
                    .lineLimit(1)
            }
            .foregroundStyle(SlateColors.inkPrimary.opacity(isEnabled ? 1.0 : 0.4))
            .padding(.horizontal, SlateSpace.s20)
            .padding(.vertical, SlateSpace.s10)
            .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: SlateSize.buttonMinHeight)
            .contentShape(RoundedRectangle(cornerRadius: SlateRadius.md))
        }
        .buttonStyle(SlatePressButtonStyle())
        .disabled(!isEnabled)
    }
}

/// Icon-only button with guaranteed `48×48` touch target.
public struct TouchIconButton: View {
    public let systemImage: String
    public let accessibilityLabel: String
    public let tint: Color
    public let action: () -> Void

    public init(
        systemImage: String,
        accessibilityLabel: String,
        tint: Color = SlateColors.inkPrimary,
        action: @escaping () -> Void
    ) {
        self.systemImage = systemImage
        self.accessibilityLabel = accessibilityLabel
        self.tint = tint
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 20, weight: .medium))
                .foregroundStyle(tint)
                .frame(width: SlateSize.minTouchTarget, height: SlateSize.minTouchTarget)
                .contentShape(Circle())
        }
        .buttonStyle(SlatePressButtonStyle())
        .accessibilityLabel(accessibilityLabel)
    }
}

// MARK: - Chip & Tab Strip

/// Filter or choice chip. Solid bone-white fill when selected, elevated card surface at rest.
public struct TouchChip: View {
    public let title: String
    public let selected: Bool
    public let action: () -> Void

    public init(title: String, selected: Bool, action: @escaping () -> Void) {
        self.title = title
        self.selected = selected
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            Text(title)
                .font(SlateFont.rowTitle)
                .foregroundStyle(selected ? SlateColors.ctaPrimaryInk : SlateColors.inkPrimary)
                .padding(.horizontal, SlateSpace.s14)
                .padding(.vertical, SlateSpace.s8)
                .background(
                    RoundedRectangle(cornerRadius: SlateRadius.md)
                        .fill(selected ? SlateColors.ctaPrimaryBg : SlateColors.cardElevated)
                )
                .frame(minHeight: SlateSize.minTouchTarget)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
    }
}

/// Horizontal text tab strip. Page tabs carry the 2pt RGB calibration bar; inner tabs use a plain white line.
public struct TouchTabStrip: View {
    public let tabs: [String]
    public let selectedIndex: Int
    public let useRgbBar: Bool
    public let onSelect: (Int) -> Void

    @Environment(\.touchFormFactor) private var formFactor

    public init(
        tabs: [String],
        selectedIndex: Int,
        useRgbBar: Bool = true,
        onSelect: @escaping (Int) -> Void
    ) {
        self.tabs = tabs
        self.selectedIndex = selectedIndex
        self.useRgbBar = useRgbBar
        self.onSelect = onSelect
    }

    public var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: SlateSpace.s28) {
                ForEach(Array(tabs.enumerated()), id: \.offset) { index, label in
                    let isSelected = index == selectedIndex
                    Button {
                        onSelect(index)
                    } label: {
                        Text(label)
                            .font(SlateFont.button)
                            .foregroundStyle(isSelected ? SlateColors.inkPrimary : SlateColors.inkSecondary)
                            .frame(minHeight: SlateSize.minTouchTarget)
                            .overlay(alignment: .bottom) {
                                if isSelected {
                                    Group {
                                        if useRgbBar {
                                            SlateRgbBar(height: 2)
                                        } else {
                                            Rectangle()
                                                .fill(SlateColors.inkPrimary)
                                                .frame(height: 2)
                                        }
                                    }
                                    .padding(.bottom, SlateSpace.s4)
                                }
                            }
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                }
            }
            .padding(.horizontal, touchEdge(for: formFactor))
        }
    }
}

// MARK: - Download Badge State

/// Lightweight download badge indicator state shown bottom-right on posters.
public enum TouchDownloadBadge: Equatable, Sendable {
    case queued
    case downloading(progress: Double)
    case paused
    case failed
    case downloaded

    var systemImage: String {
        switch self {
        case .queued: return "clock"
        case .downloading: return "arrow.down"
        case .paused: return "pause.fill"
        case .failed: return "exclamationmark"
        case .downloaded: return "checkmark"
        }
    }

    var tint: Color {
        switch self {
        case .failed: return SlateColors.stateLive
        default: return SlateColors.inkPrimary
        }
    }
}

// MARK: - Progress Strip

/// Thin progress strip: red for live, bone-white for watched or transfer progress.
public struct TouchProgressStrip: View {
    public let progress: Double
    public let isLive: Bool
    public let height: CGFloat

    public init(progress: Double, isLive: Bool = false, height: CGFloat = SlateSize.progressBarHeight) {
        self.progress = min(max(progress, 0), 1)
        self.isLive = isLive
        self.height = height
    }

    public var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Rectangle()
                    .fill(SlateColors.hairlineRail)
                Rectangle()
                    .fill(isLive ? SlateColors.stateLive : SlateColors.inkPrimary)
                    .frame(width: geo.size.width * progress)
            }
        }
        .frame(height: height)
        .accessibilityValue("\(Int((progress * 100).rounded())) percent")
    }
}

// MARK: - Poster Card (2:3)

/// 2:3 vertical poster card with optional progress strip, download badge, captions, and context menu.
public struct TouchPosterCard<MenuContent: View>: View {
    public let title: String
    public let posterURL: URL?
    public let width: CGFloat?
    public let progress: Double?
    public let downloadBadge: TouchDownloadBadge?
    public let caption: String?
    public let subcaption: String?
    public let onTap: () -> Void
    private let menuContent: () -> MenuContent

    public init(
        title: String,
        posterURL: URL? = nil,
        width: CGFloat? = nil,
        progress: Double? = nil,
        downloadBadge: TouchDownloadBadge? = nil,
        caption: String? = nil,
        subcaption: String? = nil,
        onTap: @escaping () -> Void,
        @ViewBuilder menuContent: @escaping () -> MenuContent
    ) {
        self.title = title
        self.posterURL = posterURL
        self.width = width
        self.progress = progress
        self.downloadBadge = downloadBadge
        self.caption = caption
        self.subcaption = subcaption
        self.onTap = onTap
        self.menuContent = menuContent
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .bottomTrailing) {
                ZStack {
                    SlateColors.cardElevated

                    Text(title)
                        .font(SlateFont.caption)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .multilineTextAlignment(.center)
                        .lineLimit(4)
                        .padding(SlateSpace.s6)

                    if let posterURL {
                        AsyncImage(url: posterURL) { phase in
                            if case .success(let image) = phase {
                                image
                                    .resizable()
                                    .scaledToFill()
                            }
                        }
                    }
                }
                .aspectRatio(2.0 / 3.0, contentMode: .fit)
                .clipped()

                if let downloadBadge {
                    Image(systemName: downloadBadge.systemImage)
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(downloadBadge.tint)
                        .frame(width: 22, height: 22)
                        .background(Circle().fill(SlateColors.canvas.opacity(0.88)))
                        .padding(SlateSpace.s6)
                }

                if let activeProgress = effectiveProgress, activeProgress > 0 {
                    VStack {
                        Spacer()
                        TouchProgressStrip(progress: activeProgress, isLive: false, height: 4)
                    }
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))

            if let caption, !caption.isEmpty {
                Text(caption)
                    .font(SlateFont.meta.weight(.semibold))
                    .foregroundStyle(SlateColors.inkPrimary)
                    .lineLimit(1)
                    .padding(.top, SlateSpace.s6)
            }

            if let subcaption, !subcaption.isEmpty {
                Text(subcaption)
                    .font(SlateFont.caption)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .lineLimit(1)
            }
        }
        .frame(width: width)
        .frame(maxWidth: width == nil ? .infinity : nil)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .contextMenu { menuContent() }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityLabel(title)
    }

    private var effectiveProgress: Double? {
        if case .downloading(let p) = downloadBadge, p > 0 {
            return p
        }
        return progress
    }
}

public extension TouchPosterCard where MenuContent == EmptyView {
    init(
        title: String,
        posterURL: URL? = nil,
        width: CGFloat? = nil,
        progress: Double? = nil,
        downloadBadge: TouchDownloadBadge? = nil,
        caption: String? = nil,
        subcaption: String? = nil,
        onTap: @escaping () -> Void
    ) {
        self.init(
            title: title,
            posterURL: posterURL,
            width: width,
            progress: progress,
            downloadBadge: downloadBadge,
            caption: caption,
            subcaption: subcaption,
            onTap: onTap,
            menuContent: { EmptyView() }
        )
    }
}

// MARK: - Live TV Card (16:9)

/// 16:9 Live TV card with bone-white channel logo plate, `● LIVE` badge, and red progress bar.
/// Never fabricates live-video thumbnails.
public struct TouchLiveCard: View {
    public let channelName: String
    public let programTitle: String
    public let logoURL: URL?
    public let channelNumber: Int?
    public let progress: Double
    public let width: CGFloat?
    public let onTap: () -> Void

    public init(
        channelName: String,
        programTitle: String,
        logoURL: URL? = nil,
        channelNumber: Int? = nil,
        progress: Double = 0,
        width: CGFloat? = 208,
        onTap: @escaping () -> Void
    ) {
        self.channelName = channelName
        self.programTitle = programTitle
        self.logoURL = logoURL
        self.channelNumber = channelNumber
        self.progress = progress
        self.width = width
        self.onTap = onTap
    }

    public var body: some View {
        Button(action: onTap) {
            ZStack(alignment: .bottom) {
                SlateColors.cardElevated

                VStack(alignment: .leading, spacing: 0) {
                    HStack(alignment: .top) {
                        TouchChannelLogo(url: logoURL, name: channelName, size: 40)

                        Spacer(minLength: SlateSpace.s8)

                        HStack(spacing: SlateSpace.s4) {
                            Circle()
                                .fill(SlateColors.stateLive)
                                .frame(width: 6, height: 6)
                            Text("LIVE")
                                .font(SlateFont.caption.weight(.semibold))
                                .foregroundStyle(SlateColors.stateLive)
                        }
                    }

                    Spacer(minLength: SlateSpace.s6)

                    Text(programTitle.isEmpty ? channelName : programTitle)
                        .font(SlateFont.rowTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)

                    HStack(spacing: SlateSpace.s6) {
                        Text(channelName)
                            .font(SlateFont.caption)
                            .foregroundStyle(SlateColors.inkSecondary)
                            .lineLimit(1)
                        if let channelNumber, channelNumber > 0 {
                            Text("· \(channelNumber)")
                                .font(SlateFont.caption)
                                .foregroundStyle(SlateColors.inkMuted)
                        }
                    }
                }
                .padding(SlateSpace.s12)

                TouchProgressStrip(progress: progress, isLive: true, height: 3)
            }
            .aspectRatio(16.0 / 9.0, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))
            .frame(width: width)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(channelName), live, \(programTitle)")
    }
}

// MARK: - Channel Logo Plate

/// Square bone-white (`#F4F2EC`) logo plate so dark broadcast marks remain legible.
public struct TouchChannelLogo: View {
    public let url: URL?
    public let name: String
    public let size: CGFloat

    public init(url: URL? = nil, name: String, size: CGFloat = 52) {
        self.url = url
        self.name = name
        self.size = size
    }

    public var body: some View {
        ZStack {
            SlateColors.inkPrimary

            if let url {
                AsyncImage(url: url) { phase in
                    switch phase {
                    case .success(let image):
                        image
                            .resizable()
                            .scaledToFit()
                            .padding(SlateSpace.s4)
                    case .failure:
                        fallbackMonogram
                    case .empty:
                        fallbackMonogram
                    @unknown default:
                        fallbackMonogram
                    }
                }
            } else {
                fallbackMonogram
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))
        .accessibilityHidden(true)
    }

    private var fallbackMonogram: some View {
        Text(String(name.prefix(3)).uppercased())
            .font(SlateFont.caption)
            .foregroundStyle(SlateColors.ctaPrimaryInk)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .padding(SlateSpace.s2)
    }
}

// MARK: - Text Field

/// Saville matte text field on `cardElevated`, 52pt minimum height.
public struct TouchTextField: View {
    public let label: String?
    public let placeholder: String
    @Binding public var text: String
    public let isSecure: Bool
    public let leadingSystemImage: String?
    public let onSubmit: (() -> Void)?

    public init(
        label: String? = nil,
        placeholder: String = "",
        text: Binding<String>,
        isSecure: Bool = false,
        leadingSystemImage: String? = nil,
        onSubmit: (() -> Void)? = nil
    ) {
        self.label = label
        self.placeholder = placeholder
        self._text = text
        self.isSecure = isSecure
        self.leadingSystemImage = leadingSystemImage
        self.onSubmit = onSubmit
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s6) {
            if let label, !label.isEmpty {
                Text(label)
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)
            }

            HStack(spacing: SlateSpace.s10) {
                if let leadingSystemImage {
                    Image(systemName: leadingSystemImage)
                        .font(.system(size: 16, weight: .medium))
                        .foregroundStyle(SlateColors.inkMuted)
                }

                Group {
                    if isSecure {
                        SecureField(
                            "",
                            text: $text,
                            prompt: Text(placeholder).foregroundStyle(SlateColors.inkMuted)
                        )
                    } else {
                        TextField(
                            "",
                            text: $text,
                            prompt: Text(placeholder).foregroundStyle(SlateColors.inkMuted)
                        )
                    }
                }
                .font(SlateFont.button.weight(.medium))
                .foregroundStyle(SlateColors.inkPrimary)
                .tint(SlateColors.inkPrimary)
                .onSubmit { onSubmit?() }
            }
            .padding(.horizontal, SlateSpace.s14)
            .frame(minHeight: SlateSize.buttonMinHeight)
            .background(
                RoundedRectangle(cornerRadius: SlateRadius.md)
                    .fill(SlateColors.cardElevated)
            )
        }
    }
}

// MARK: - Empty State

/// Calm centered empty/error state: page title, concise body, optional primary & secondary actions.
public struct TouchEmptyState: View {
    public let title: String
    public let message: String
    public let actionTitle: String?
    public let onAction: (() -> Void)?
    public let secondaryTitle: String?
    public let onSecondary: (() -> Void)?

    public init(
        title: String,
        message: String,
        actionTitle: String? = nil,
        onAction: (() -> Void)? = nil,
        secondaryTitle: String? = nil,
        onSecondary: (() -> Void)? = nil
    ) {
        self.title = title
        self.message = message
        self.actionTitle = actionTitle
        self.onAction = onAction
        self.secondaryTitle = secondaryTitle
        self.onSecondary = onSecondary
    }

    public var body: some View {
        VStack(spacing: SlateSpace.s8) {
            Text(title)
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)

            Text(message)
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)

            if let actionTitle, let onAction {
                TouchPrimaryButton(actionTitle, action: onAction)
                    .padding(.top, SlateSpace.s12)
            }

            if let secondaryTitle, let onSecondary {
                TouchSecondaryButton(secondaryTitle, action: onSecondary)
            }
        }
        .frame(maxWidth: 420)
        .padding(SlateSpace.s32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

// MARK: - Toast Banner

/// Transient flat banner for confirmations, sync notices, or error alerts.
public struct TouchToastBanner: View {
    public let message: String
    public let isError: Bool
    public let onDismiss: (() -> Void)?

    public init(message: String, isError: Bool = false, onDismiss: (() -> Void)? = nil) {
        self.message = message
        self.isError = isError
        self.onDismiss = onDismiss
    }

    public var body: some View {
        HStack(spacing: SlateSpace.s12) {
            Rectangle()
                .fill(isError ? SlateColors.stateLive : SlateColors.inkPrimary)
                .frame(width: 3, height: 22)

            Text(message)
                .font(SlateFont.rowTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .lineLimit(2)

            Spacer(minLength: SlateSpace.s8)

            if let onDismiss {
                TouchIconButton(
                    systemImage: "xmark",
                    accessibilityLabel: "Dismiss",
                    tint: SlateColors.inkSecondary,
                    action: onDismiss
                )
            }
        }
        .padding(.leading, SlateSpace.s14)
        .padding(.trailing, onDismiss == nil ? SlateSpace.s14 : SlateSpace.s4)
        .padding(.vertical, SlateSpace.s8)
        .background(
            RoundedRectangle(cornerRadius: SlateRadius.md)
                .fill(SlateColors.cardElevated)
                .overlay(
                    RoundedRectangle(cornerRadius: SlateRadius.md)
                        .stroke(SlateColors.hairlineCard, lineWidth: SlateSize.hairline)
                )
        )
    }
}

// MARK: - Profile Avatar

/// Circular profile avatar with solid accent fill and initial (or kids badge).
public struct ProfileAvatarView: View {
    public let name: String
    public let accentARGB: UInt64
    public let isKids: Bool
    public let size: CGFloat

    public init(
        name: String,
        accentARGB: UInt64 = 0xFF3B82F6,
        isKids: Bool = false,
        size: CGFloat = 32
    ) {
        self.name = name
        self.accentARGB = accentARGB
        self.isKids = isKids
        self.size = size
    }

    public var body: some View {
        let initial = name.trimmingCharacters(in: .whitespacesAndNewlines).first.map { String($0).uppercased() } ?? "S"
        let isLight = Color.relativeLuminance(ofARGB: accentARGB) > 0.2
        let foreground = isLight ? SlateColors.ctaPrimaryInk : SlateColors.inkPrimary

        ZStack {
            Circle()
                .fill(Color(argb: accentARGB))

            if isKids {
                Image(systemName: "sparkles")
                    .font(.system(size: size * 0.44, weight: .bold))
                    .foregroundStyle(foreground)
            } else {
                Text(initial)
                    .font(.system(size: size * 0.46, weight: .semibold).monospacedDigit())
                    .foregroundStyle(foreground)
            }
        }
        .frame(width: size, height: size)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(name.isEmpty ? "Profile" : name)
    }
}
