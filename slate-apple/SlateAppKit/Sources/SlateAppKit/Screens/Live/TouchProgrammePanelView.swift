import SwiftUI

/// Trailing 320pt `#141417` (`SlateColors.rail`) programme details panel for wide iPads (`width >= 840pt`).
struct TouchProgrammePanelView: View {
    let target: LiveTarget
    let nowMs: Int64
    let isKids: Bool
    let onWatchLive: () -> Void
    let onToggleFavorite: () -> Void
    let onAddToGroup: () -> Void
    let onClose: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            Rectangle()
                .fill(SlateColors.hairlineCard)
                .frame(width: SlateSize.hairline)

            VStack(spacing: 0) {
                HStack {
                    Spacer()
                    TouchIconButton(
                        systemImage: "xmark",
                        accessibilityLabel: "Close details",
                        tint: SlateColors.inkSecondary,
                        action: onClose
                    )
                }
                .padding(.horizontal, SlateSpace.s12)
                .padding(.top, SlateSpace.s8)

                ScrollView(.vertical, showsIndicators: false) {
                    TouchProgrammeDetailsContent(
                        target: target,
                        nowMs: nowMs,
                        isKids: isKids,
                        onWatchLive: onWatchLive,
                        onToggleFavorite: onToggleFavorite,
                        onAddToGroup: onAddToGroup
                    )
                    .padding(.horizontal, SlateSpace.s24)
                    .padding(.bottom, SlateSpace.s24)
                }
            }
            .frame(width: 320)
            .frame(maxHeight: .infinity)
            .background(SlateColors.rail)
        }
    }
}

/// Shared programme detail content used by both the iPad side panel and the bottom sheet.
/// Zero DVR / recording controls or copy.
struct TouchProgrammeDetailsContent: View {
    let target: LiveTarget
    let nowMs: Int64
    let isKids: Bool
    let onWatchLive: () -> Void
    let onToggleFavorite: () -> Void
    let onAddToGroup: (() -> Void)?

    var body: some View {
        let channel = target.channel
        let programme = target.programme
        let isAiring = programme?.airsAt(nowMs) == true
        let showLiveIndicator = programme == nil || isAiring

        let displayTitle: String = {
            if let programme { return programme.title }
            if !channel.nowTitle.isEmpty { return channel.nowTitle }
            return channel.name
        }()

        let synopsis: String = {
            if let programme, !programme.description.isEmpty {
                return programme.description
            }
            if showLiveIndicator && !channel.nowDescription.isEmpty {
                return channel.nowDescription
            }
            return ""
        }()

        let facts: String = {
            var parts: [String] = []
            if let programme {
                parts.append(LiveTime.whenLabel(startMs: programme.startEpochMs, endMs: programme.endEpochMs, nowMs: nowMs))
            }
            parts.append(channel.name)
            if channel.channelNum > 0 {
                parts.append("Ch \(channel.channelNum)")
            }
            if isAiring {
                parts.append("On now")
            } else if programme == nil && channel.nowTitle.isEmpty {
                parts.append("No guide information")
            }
            return parts.joined(separator: " · ")
        }()

        VStack(alignment: .leading, spacing: SlateSpace.s12) {
            // Artwork: programme icon/backdrop if supplied, otherwise bone-white channel logo plate
            if let programme,
               let iconURL = URL(string: programme.iconUrl),
               !programme.iconUrl.isEmpty {
                ZStack {
                    SlateColors.cardElevated
                    AsyncImage(url: iconURL) { phase in
                        switch phase {
                        case .success(let image):
                            image
                                .resizable()
                                .scaledToFill()
                        default:
                            TouchChannelLogo(url: channel.logoURL, name: channel.name, size: 64)
                        }
                    }
                }
                .aspectRatio(16.0 / 9.0, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))
            } else {
                HStack(spacing: SlateSpace.s12) {
                    TouchChannelLogo(url: channel.logoURL, name: channel.name, size: 64)

                    if showLiveIndicator {
                        HStack(spacing: SlateSpace.s6) {
                            Circle()
                                .fill(SlateColors.stateLive)
                                .frame(width: 7, height: 7)
                            Text("LIVE")
                                .font(SlateFont.caption.weight(.semibold))
                                .foregroundStyle(SlateColors.stateLive)
                        }
                    }
                }
            }

            Text(displayTitle)
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .accessibilityAddTraits(.isHeader)

            Text(facts)
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)

            if isAiring, let programme {
                VStack(alignment: .leading, spacing: SlateSpace.s4) {
                    TouchProgressStrip(
                        progress: LiveTime.airedFraction(programme: programme, nowMs: nowMs),
                        isLive: true,
                        height: 3
                    )
                    Text(LiveTime.remainingLabel(endMs: programme.endEpochMs, nowMs: nowMs))
                        .font(SlateFont.caption)
                        .foregroundStyle(SlateColors.inkMuted)
                }
            } else if programme == nil && channel.progressFraction > 0 {
                TouchProgressStrip(progress: channel.progressFraction, isLive: true, height: 3)
            }

            if !synopsis.isEmpty {
                Text(synopsis)
                    .font(SlateFont.body)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .padding(.top, SlateSpace.s4)
            }

            VStack(spacing: SlateSpace.s8) {
                TouchPrimaryButton(
                    "Watch live",
                    systemImage: "play.fill",
                    fullWidth: true,
                    action: onWatchLive
                )

                TouchSecondaryButton(
                    channel.isFavorite ? "Favorited" : "Favorite",
                    systemImage: channel.isFavorite ? "star.fill" : "star",
                    fullWidth: true,
                    action: onToggleFavorite
                )

                if !isKids, let onAddToGroup {
                    TouchSecondaryButton(
                        "Add to group…",
                        systemImage: "text.badge.plus",
                        fullWidth: true,
                        action: onAddToGroup
                    )
                }
            }
            .padding(.top, SlateSpace.s8)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - Live TV Sheets

struct LiveJumpSheetView: View {
    let span: LiveGuideSpan
    let nowMs: Int64
    let onPick: (Int64) -> Void
    let onDismiss: () -> Void

    @State private var selectedDay: Date = Calendar.current.startOfDay(for: Date())

    private let calendar = Calendar.current

    var body: some View {
        let today = calendar.startOfDay(for: LiveTime.date(fromMs: nowMs))
        let days = LiveTime.spanDays(span: span, calendar: calendar)
        let activeDay = days.first { calendar.isDate($0, inSameDayAs: selectedDay) } ?? today
        let times = LiveTime.timesOfDay(span: span, day: activeDay, calendar: calendar)

        VStack(alignment: .leading, spacing: SlateSpace.s16) {
            Text("Go to")
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .padding(.horizontal, SlateSpace.s20)
                .padding(.top, SlateSpace.s20)

            VStack(alignment: .leading, spacing: SlateSpace.s8) {
                Text("Day")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .padding(.horizontal, SlateSpace.s20)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: SlateSpace.s8) {
                        ForEach(days, id: \.self) { day in
                            TouchChip(
                                title: LiveTime.dayName(day, today: today, calendar: calendar),
                                selected: calendar.isDate(day, inSameDayAs: activeDay),
                                action: { selectedDay = day }
                            )
                        }
                    }
                    .padding(.horizontal, SlateSpace.s20)
                }
            }

            ScrollView(.vertical, showsIndicators: false) {
                LazyVGrid(
                    columns: [GridItem(.adaptive(minimum: 100), spacing: SlateSpace.s8)],
                    spacing: SlateSpace.s8
                ) {
                    if calendar.isDate(activeDay, inSameDayAs: today) {
                        TouchChip(title: "Now", selected: true) {
                            onPick(nowMs)
                            onDismiss()
                        }
                    }

                    ForEach(times, id: \.self) { slot in
                        TouchChip(title: LiveTime.fullClock(slot), selected: false) {
                            onPick(slot)
                            onDismiss()
                        }
                    }
                }
                .padding(.horizontal, SlateSpace.s20)
                .padding(.bottom, SlateSpace.s20)
            }
        }
        .background(SlateColors.rail.ignoresSafeArea())
        .onAppear {
            selectedDay = today
        }
    }
}

struct LiveGroupNameSheetView: View {
    let title: String
    let initialName: String
    let onSave: (String) -> Void
    let onCancel: () -> Void

    @State private var name: String = ""

    var body: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s16) {
            Text(title)
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)

            TouchTextField(
                label: "Group name",
                placeholder: "e.g. Sports, News, Weekend",
                text: $name,
                onSubmit: save
            )
            .onChange(of: name) { _, newValue in
                if newValue.count > LiveConstants.maxGroupName {
                    name = String(newValue.prefix(LiveConstants.maxGroupName))
                }
            }

            HStack(spacing: SlateSpace.s10) {
                TouchSecondaryButton("Cancel", fullWidth: true, action: onCancel)
                TouchPrimaryButton(
                    "Save",
                    isEnabled: !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                    fullWidth: true,
                    action: save
                )
            }

            Spacer(minLength: 0)
        }
        .padding(SlateSpace.s20)
        .background(SlateColors.rail.ignoresSafeArea())
        .onAppear {
            name = initialName
        }
    }

    private func save() {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            onCancel()
            return
        }
        onSave(trimmed)
    }
}

struct LiveAddToGroupSheetView: View {
    let channel: SwiftLiveChannel
    let groups: [SwiftCustomGroup]
    let onToggle: (SwiftCustomGroup, Bool) -> Void
    let onCreateNew: () -> Void
    let onDone: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("Add to group")
                    .font(SlateFont.pageTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
                Spacer()
                TouchSecondaryButton("Done", action: onDone)
            }
            .padding(.horizontal, SlateSpace.s20)
            .padding(.top, SlateSpace.s20)
            .padding(.bottom, SlateSpace.s6)

            Text(channel.name)
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .padding(.horizontal, SlateSpace.s20)
                .padding(.bottom, SlateSpace.s12)

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: 0) {
                    ForEach(groups) { group in
                        let isMember = group.channelKeys.contains(channel.channelKey)
                        let isFull = !isMember && group.channelKeys.count >= LiveConstants.maxGroupChannels

                        TouchCheckRowView(
                            label: group.name,
                            detail: isFull ? "Full" : LiveFormatting.formatCount(group.channelKeys.count),
                            checked: isMember,
                            isEnabled: !isFull
                        ) {
                            onToggle(group, !isMember)
                        }
                    }

                    LiveSheetActionRow(
                        systemImage: "plus",
                        title: "New group"
                    ) {
                        onCreateNew()
                    }
                }
                .padding(.bottom, SlateSpace.s20)
            }
        }
        .background(SlateColors.rail.ignoresSafeArea())
    }
}
