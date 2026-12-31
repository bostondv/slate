import Foundation
import SwiftUI

// MARK: - Constants

enum LiveConstants {
    static let slotMs: Int64 = 30 * 60 * 1_000
    static let hourMs: Int64 = 60 * 60 * 1_000
    static let futureHours: Int64 = 12
    static let maxGroupChannels = 250
    static let maxGroupName = 32
    static let syntheticGroupPrefix = "own:"
}

// MARK: - Tabs & Targets

enum LiveSubTab: Int, CaseIterable, Identifiable {
    case guide = 0
    case favorites = 1
    case categories = 2
    case all = 3

    var id: Int { rawValue }

    var label: String {
        switch self {
        case .guide: return "Guide"
        case .favorites: return "Favorites"
        case .categories: return "Categories"
        case .all: return "All"
        }
    }

    static var labels: [String] { allCases.map(\.label) }
}

struct LiveCategoryChip: Identifiable, Hashable, Sendable {
    let id: String
    let title: String
    let customGroupId: Int64?
    let playlistCategory: SwiftLiveCategory?

    var isCustomGroup: Bool { customGroupId != nil }
}

struct LiveTarget: Identifiable, Hashable, Sendable {
    let channel: SwiftLiveChannel
    let programme: SwiftEpgProgram?

    var id: String {
        if let programme {
            return "\(channel.channelKey)-\(programme.id)-\(programme.startEpochMs)"
        }
        return channel.channelKey
    }
}

enum LiveSheetRoute: Identifiable {
    case menu(LiveTarget)
    case details(LiveTarget)
    case addToGroup(SwiftLiveChannel)
    case newGroup(SwiftLiveChannel)
    case jump

    var id: String {
        switch self {
        case .menu(let target): return "menu-\(target.id)"
        case .details(let target): return "details-\(target.id)"
        case .addToGroup(let channel): return "addToGroup-\(channel.channelKey)"
        case .newGroup(let channel): return "newGroup-\(channel.channelKey)"
        case .jump: return "jump"
        }
    }
}

// MARK: - Guide Time Math

struct LiveGuideSpan: Equatable, Sendable {
    let startMs: Int64
    let anchorMs: Int64
    let endMs: Int64
}

enum LiveTime {
    private static let shortFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "h:mm"
        return f
    }()

    private static let fullFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "h:mm a"
        return f
    }()

    private static let weekdayFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "EEE"
        return f
    }()

    private static let dayShortFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "EEE d"
        return f
    }()

    static func nowEpochMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1_000)
    }

    static func slotOf(_ ms: Int64) -> Int64 {
        let rem = ms % LiveConstants.slotMs
        let mod = rem < 0 ? rem + LiveConstants.slotMs : rem
        return ms - mod
    }

    static func guideSpan(nowMs: Int64, pastMs: Int64 = 0) -> LiveGuideSpan {
        let anchor = slotOf(nowMs)
        let end = slotOf(nowMs + LiveConstants.futureHours * LiveConstants.hourMs) + LiveConstants.slotMs
        return LiveGuideSpan(startMs: anchor - max(0, pastMs), anchorMs: anchor, endMs: end)
    }

    /// Half-hour slots for the phone time strip; `nil` represents "Now" at the current half hour.
    static func timeStrip(span: LiveGuideSpan, nowMs: Int64) -> [Int64?] {
        let current = slotOf(nowMs)
        var slots: [Int64?] = []

        var t = span.startMs
        while t < current {
            slots.append(t)
            t += LiveConstants.slotMs
        }
        slots.append(nil)

        var ahead = current + LiveConstants.slotMs
        while ahead < span.endMs {
            slots.append(ahead)
            ahead += LiveConstants.slotMs
        }
        return slots
    }

    static func chosenTime(_ chosenMs: Int64?, span: LiveGuideSpan, nowMs: Int64) -> Int64? {
        guard let chosenMs,
              chosenMs >= span.startMs,
              chosenMs < span.endMs,
              slotOf(chosenMs) != slotOf(nowMs) else {
            return nil
        }
        return slotOf(chosenMs)
    }

    static func date(fromMs ms: Int64) -> Date {
        Date(timeIntervalSince1970: TimeInterval(ms) / 1_000)
    }

    static func spanDays(span: LiveGuideSpan, calendar: Calendar = .current) -> [Date] {
        let startDay = calendar.startOfDay(for: date(fromMs: span.startMs))
        let lastDay = calendar.startOfDay(for: date(fromMs: span.endMs - 1))
        var days: [Date] = []
        var cursor = startDay
        while cursor <= lastDay {
            days.append(cursor)
            guard let next = calendar.date(byAdding: .day, value: 1, to: cursor) else { break }
            cursor = next
        }
        return days
    }

    static func timesOfDay(span: LiveGuideSpan, day: Date, calendar: Calendar = .current) -> [Int64] {
        let targetDay = calendar.startOfDay(for: day)
        var result: [Int64] = []
        var t = span.startMs
        while t < span.endMs {
            if calendar.isDate(date(fromMs: t), inSameDayAs: targetDay) {
                result.append(t)
            }
            t += LiveConstants.slotMs
        }
        return result
    }

    static func dayName(_ day: Date, today: Date, calendar: Calendar = .current) -> String {
        if calendar.isDate(day, inSameDayAs: today) {
            return "Today"
        }
        if let tomorrow = calendar.date(byAdding: .day, value: 1, to: today),
           calendar.isDate(day, inSameDayAs: tomorrow) {
            return "Tomorrow"
        }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: today),
           calendar.isDate(day, inSameDayAs: yesterday) {
            return "Yesterday"
        }
        return dayShortFormatter.string(from: day)
    }

    static func shortClock(_ ms: Int64) -> String {
        shortFormatter.string(from: date(fromMs: ms))
    }

    static func fullClock(_ ms: Int64) -> String {
        fullFormatter.string(from: date(fromMs: ms))
    }

    static func slotLabel(_ ms: Int64, calendar: Calendar = .current) -> String {
        let d = date(fromMs: ms)
        let comps = calendar.dateComponents([.hour, .minute], from: d)
        if comps.hour == 0 && comps.minute == 0 {
            return weekdayFormatter.string(from: d)
        }
        return shortFormatter.string(from: d)
    }

    static func timeRange(_ startMs: Int64, _ endMs: Int64) -> String {
        "\(shortClock(startMs)) – \(shortClock(endMs))"
    }

    static func whenLabel(startMs: Int64, endMs: Int64, nowMs: Int64, calendar: Calendar = .current) -> String {
        let isToday = calendar.isDate(date(fromMs: startMs), inSameDayAs: date(fromMs: nowMs))
        let prefix = isToday ? "" : "\(weekdayFormatter.string(from: date(fromMs: startMs))) "
        return "\(prefix)\(shortClock(startMs)) – \(fullClock(endMs))"
    }

    static func remainingLabel(endMs: Int64, nowMs: Int64) -> String {
        let remainingMinutes = max(0, Int((endMs - nowMs + 59_999) / 60_000))
        if remainingMinutes == 0 {
            return "Ending"
        }
        if remainingMinutes >= 60 {
            let h = remainingMinutes / 60
            let m = remainingMinutes % 60
            return m == 0 ? "\(h)h left" : "\(h)h \(m)m left"
        }
        return "\(remainingMinutes)m left"
    }

    static func airedFraction(programme: SwiftEpgProgram, nowMs: Int64) -> Double {
        let duration = max(Int64(1), programme.endEpochMs - programme.startEpochMs)
        let elapsed = nowMs - programme.startEpochMs
        return min(max(Double(elapsed) / Double(duration), 0), 1)
    }

    static func gridOffset(ms: Int64, startMs: Int64, perHour: CGFloat) -> CGFloat {
        CGFloat(ms - startMs) * perHour / CGFloat(LiveConstants.hourMs)
    }
}

// MARK: - EPG Helpers

extension SwiftEpgProgram {
    func airsAt(_ ms: Int64) -> Bool {
        startEpochMs <= ms && endEpochMs > ms
    }
}

enum LiveEpgHelper {
    static func programmeAt(_ programmes: [SwiftEpgProgram]?, atMs ms: Int64) -> SwiftEpgProgram? {
        programmes?.first { $0.airsAt(ms) }
    }

    static func programmeAfter(_ programmes: [SwiftEpgProgram]?, current: SwiftEpgProgram?, atMs ms: Int64) -> SwiftEpgProgram? {
        let from = current?.endEpochMs ?? ms
        return programmes?.first { $0.startEpochMs >= from }
    }

    static func resolvedNow(channel: SwiftLiveChannel, programmes: [SwiftEpgProgram]?, nowMs: Int64) -> (
        title: String,
        remaining: String,
        nextTitle: String,
        progress: Double,
        hasGuide: Bool,
        currentProgramme: SwiftEpgProgram?
    ) {
        if let current = programmeAt(programmes, atMs: nowMs) {
            let next = programmeAfter(programmes, current: current, atMs: nowMs)
            let nextText = next.map { "\(LiveTime.shortClock($0.startEpochMs))  \($0.title)" } ?? channel.nextTitle
            return (
                title: current.title,
                remaining: LiveTime.remainingLabel(endMs: current.endEpochMs, nowMs: nowMs),
                nextTitle: nextText,
                progress: LiveTime.airedFraction(programme: current, nowMs: nowMs),
                hasGuide: true,
                currentProgramme: current
            )
        }
        if !channel.nowTitle.isEmpty {
            return (
                title: channel.nowTitle,
                remaining: channel.remainingLabel,
                nextTitle: channel.nextTitle,
                progress: channel.progressFraction,
                hasGuide: true,
                currentProgramme: nil
            )
        }
        let next = programmeAfter(programmes, current: nil, atMs: nowMs)
        return (
            title: channel.name,
            remaining: "",
            nextTitle: next.map { "\(LiveTime.shortClock($0.startEpochMs))  \($0.title)" } ?? "",
            progress: 0,
            hasGuide: false,
            currentProgramme: nil
        )
    }
}

// MARK: - Category Cleaning & Formatting

enum LiveFormatting {
    private static let leadingDecorationRegex = try? NSRegularExpression(pattern: #"^[^\p{L}\p{Nd}\p{Nl}\p{No}]+"#)
    private static let whitespaceRegex = try? NSRegularExpression(pattern: #"\s+"#)
    private static let adultRegex = try? NSRegularExpression(
        pattern: #"(^|[^\p{L}])(adults?(?!\s*swim)|xxx|porn|18\+)($|[^\p{L}])"#,
        options: [.caseInsensitive]
    )

    private static let countFormatter: NumberFormatter = {
        let f = NumberFormatter()
        f.numberStyle = .decimal
        return f
    }()

    /// Mirrors `LiveCuration.cleanCategoryName`: strips leading punctuation/arrows/symbols.
    static func cleanCategoryName(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return trimmed }

        var cleaned = trimmed
        if let leadingDecorationRegex {
            let range = NSRange(cleaned.startIndex..<cleaned.endIndex, in: cleaned)
            cleaned = leadingDecorationRegex.stringByReplacingMatches(in: cleaned, range: range, withTemplate: "")
        }
        if let whitespaceRegex {
            let range = NSRange(cleaned.startIndex..<cleaned.endIndex, in: cleaned)
            cleaned = whitespaceRegex.stringByReplacingMatches(in: cleaned, range: range, withTemplate: " ")
        }
        cleaned = cleaned.trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty ? trimmed : cleaned
    }

    static func isAdult(_ label: String) -> Bool {
        guard let adultRegex else { return false }
        let range = NSRange(label.startIndex..<label.endIndex, in: label)
        return adultRegex.firstMatch(in: label, range: range) != nil
    }

    static func formatCount(_ count: Int) -> String {
        countFormatter.string(from: NSNumber(value: count)) ?? "\(count)"
    }

    static func playbackRequest(for channel: SwiftLiveChannel, programmeTitle: String? = nil) -> SwiftPlaybackRequest {
        let subtitle = (programmeTitle?.isEmpty == false) ? programmeTitle! : channel.nowTitle
        return SwiftPlaybackRequest(
            itemKey: channel.channelKey,
            title: channel.name,
            subtitle: subtitle,
            mediaType: .liveTv,
            streamUrl: channel.streamUrl,
            posterUrl: channel.logoUrl,
            backdropUrl: channel.logoUrl,
            channelKey: channel.channelKey,
            playlistId: channel.playlistId
        )
    }

    static func channelMatches(channel: SwiftLiveChannel, category: SwiftLiveCategory) -> Bool {
        channel.playlistId == category.playlistId && channel.categoryId == category.categoryId
    }
}

// MARK: - Shared Channel Row (Favorites / Categories / All)

struct TouchChannelRowView: View {
    let channel: SwiftLiveChannel
    let programmes: [SwiftEpgProgram]?
    let nowMs: Int64
    let isSelected: Bool
    let isKids: Bool
    let onTap: () -> Void
    let onInfo: (() -> Void)?
    let onLongPress: (() -> Void)?

    @Environment(\.touchFormFactor) private var formFactor

    init(
        channel: SwiftLiveChannel,
        programmes: [SwiftEpgProgram]?,
        nowMs: Int64,
        isSelected: Bool = false,
        isKids: Bool = false,
        onTap: @escaping () -> Void,
        onInfo: (() -> Void)? = nil,
        onLongPress: (() -> Void)? = nil
    ) {
        self.channel = channel
        self.programmes = programmes
        self.nowMs = nowMs
        self.isSelected = isSelected
        self.isKids = isKids
        self.onTap = onTap
        self.onInfo = onInfo
        self.onLongPress = onLongPress
    }

    var body: some View {
        let info = LiveEpgHelper.resolvedNow(channel: channel, programmes: programmes, nowMs: nowMs)
        let underParts = info.hasGuide
            ? [channel.name, info.remaining].filter { !$0.isEmpty }
            : [LiveFormatting.cleanCategoryName(channel.categoryName)].filter { !$0.isEmpty }

        HStack(spacing: SlateSpace.s14) {
            TouchChannelLogo(url: channel.logoURL, name: channel.name, size: 52)

            VStack(alignment: .leading, spacing: SlateSpace.s3) {
                HStack(alignment: .firstTextBaseline, spacing: SlateSpace.s8) {
                    Text(info.title)
                        .font(SlateFont.rowTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)

                    Spacer(minLength: SlateSpace.s4)

                    if channel.isFavorite {
                        Image(systemName: "star.fill")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(SlateColors.inkSecondary)
                            .accessibilityLabel("Favorite")
                    }

                    if channel.channelNum > 0 {
                        Text("\(channel.channelNum)")
                            .font(SlateFont.meta)
                            .foregroundStyle(SlateColors.inkSecondary)
                    }
                }

                if !underParts.isEmpty {
                    Text(underParts.joined(separator: " · "))
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(1)
                }

                if info.hasGuide {
                    TouchProgressStrip(progress: info.progress, isLive: true, height: 3)
                        .padding(.top, SlateSpace.s2)
                }

                if !info.nextTitle.isEmpty {
                    Text("Next: \(info.nextTitle)")
                        .font(SlateFont.caption)
                        .foregroundStyle(SlateColors.inkMuted)
                        .lineLimit(1)
                        .padding(.top, SlateSpace.s2)
                }
            }

            if let onInfo {
                TouchIconButton(
                    systemImage: "info.circle",
                    accessibilityLabel: "Programme details for \(channel.name)",
                    tint: SlateColors.inkSecondary,
                    action: onInfo
                )
            }
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s8)
        .frame(maxWidth: .infinity, minHeight: 84, alignment: .leading)
        .background(isSelected ? SlateColors.cardElevated : Color.clear)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .onLongPressGesture {
            if !isKids {
                onLongPress?()
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}

// MARK: - Shared Check Row (Groups & Kids Editor)

struct TouchCheckRowView: View {
    let label: String
    let detail: String
    let checked: Bool
    let isEnabled: Bool
    let logoURL: URL?
    let logoName: String?
    let action: () -> Void

    init(
        label: String,
        detail: String = "",
        checked: Bool,
        isEnabled: Bool = true,
        logoURL: URL? = nil,
        logoName: String? = nil,
        action: @escaping () -> Void
    ) {
        self.label = label
        self.detail = detail
        self.checked = checked
        self.isEnabled = isEnabled
        self.logoURL = logoURL
        self.logoName = logoName
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: SlateSpace.s12) {
                if let logoName {
                    TouchChannelLogo(url: logoURL, name: logoName, size: 40)
                }

                Text(label)
                    .font(SlateFont.rowTitle)
                    .foregroundStyle(isEnabled ? SlateColors.inkPrimary : SlateColors.inkMuted)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)

                Spacer(minLength: SlateSpace.s8)

                if !detail.isEmpty {
                    Text(detail)
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                }

                Image(systemName: "checkmark")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(SlateColors.inkPrimary)
                    .opacity(checked ? 1 : 0)
                    .frame(width: 24, height: 24)
            }
            .padding(.horizontal, SlateSpace.s20)
            .padding(.vertical, SlateSpace.s6)
            .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(SlatePressButtonStyle())
        .disabled(!isEnabled)
        .accessibilityAddTraits(checked ? [.isSelected] : [])
    }
}

// MARK: - Sheet Action Row

struct LiveSheetActionRow: View {
    let systemImage: String
    let title: String
    let tint: Color
    let action: () -> Void

    init(
        systemImage: String,
        title: String,
        tint: Color = SlateColors.inkPrimary,
        action: @escaping () -> Void
    ) {
        self.systemImage = systemImage
        self.title = title
        self.tint = tint
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: SlateSpace.s14) {
                Image(systemName: systemImage)
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(tint)
                    .frame(width: 24, height: 24)

                Text(title)
                    .font(SlateFont.button)
                    .foregroundStyle(tint)
                    .lineLimit(1)

                Spacer(minLength: SlateSpace.s8)
            }
            .padding(.horizontal, SlateSpace.s20)
            .padding(.vertical, SlateSpace.s12)
            .frame(maxWidth: .infinity, minHeight: SlateSize.buttonMinHeight, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(SlatePressButtonStyle())
    }
}
