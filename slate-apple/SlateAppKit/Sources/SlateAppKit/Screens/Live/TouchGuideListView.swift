import SwiftUI

/// iPhone Live TV guide: sticky 30-min time strip + vertical channel rows (`minHeight 84pt`).
struct TouchGuideListView: View {
    let channels: [SwiftLiveChannel]
    let epgByChannel: [String: [SwiftEpgProgram]]
    let span: LiveGuideSpan
    let nowMs: Int64
    let chosenMs: Int64?
    let isKids: Bool
    let onChooseTime: (Int64?) -> Void
    let onOpenJump: () -> Void
    let onRowTap: (SwiftLiveChannel, SwiftEpgProgram?) -> Void
    let onInfoTap: (SwiftLiveChannel, SwiftEpgProgram?) -> Void
    let onRowHold: (LiveTarget) -> Void
    let onChannelAppear: (SwiftLiveChannel) -> Void

    @Environment(\.touchFormFactor) private var formFactor

    var body: some View {
        let activeTime = LiveTime.chosenTime(chosenMs, span: span, nowMs: nowMs)

        VStack(spacing: 0) {
            timeStrip(activeTime: activeTime)

            ScrollView(.vertical, showsIndicators: true) {
                LazyVStack(spacing: 0) {
                    ForEach(channels) { channel in
                        let programmes = epgByChannel[channel.epgChannelId]
                        let queryMs = activeTime ?? nowMs
                        let shown = LiveEpgHelper.programmeAt(programmes, atMs: queryMs)
                        let next = LiveEpgHelper.programmeAfter(programmes, current: shown, atMs: queryMs)

                        TouchGuideListRow(
                            channel: channel,
                            programme: shown,
                            next: next,
                            nowMs: nowMs,
                            isChoosingFuture: activeTime != nil,
                            isKids: isKids,
                            onTap: { onRowTap(channel, shown) },
                            onInfo: { onInfoTap(channel, shown) },
                            onHold: { onRowHold(LiveTarget(channel: channel, programme: shown)) }
                        )
                        .onAppear {
                            onChannelAppear(channel)
                        }
                    }
                }
                .padding(.vertical, SlateSpace.s4)
            }
        }
    }

    private func timeStrip(activeTime: Int64?) -> some View {
        let times = LiveTime.timeStrip(span: span, nowMs: nowMs)
        let activeKey = activeTime ?? -1

        return VStack(spacing: 0) {
            Rectangle()
                .fill(SlateColors.hairlineCard)
                .frame(height: SlateSize.hairline)

            HStack(spacing: 0) {
                ScrollViewReader { proxy in
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(spacing: 0) {
                            ForEach(times, id: \.self) { slot in
                                let key = slot ?? -1
                                let isPicked = (slot == activeTime)

                                Button {
                                    onChooseTime(slot)
                                } label: {
                                    VStack(spacing: SlateSpace.s4) {
                                        Text(slot == nil ? "Now" : LiveTime.slotLabel(slot!))
                                            .font(SlateFont.body.weight(.semibold))
                                            .foregroundStyle(isPicked ? SlateColors.inkPrimary : SlateColors.inkSecondary)

                                        Rectangle()
                                            .fill(isPicked ? SlateColors.inkPrimary : Color.clear)
                                            .frame(width: 28, height: 2)
                                    }
                                    .padding(.horizontal, SlateSpace.s12)
                                    .frame(minHeight: SlateSize.minTouchTarget)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .id(key)
                                .accessibilityAddTraits(isPicked ? [.isSelected] : [])
                            }
                        }
                        .padding(.leading, SlateSpace.s4)
                    }
                    .onAppear {
                        proxy.scrollTo(activeKey, anchor: .center)
                    }
                    .onChange(of: activeKey) { _, newValue in
                        proxy.scrollTo(newValue, anchor: .center)
                    }
                }

                TouchIconButton(
                    systemImage: "calendar",
                    accessibilityLabel: "Go to day and time",
                    tint: SlateColors.inkPrimary,
                    action: onOpenJump
                )
            }
            .frame(height: SlateSize.minTouchTarget)

            Rectangle()
                .fill(SlateColors.hairlineCard)
                .frame(height: SlateSize.hairline)
        }
        .background(SlateColors.canvas)
    }
}

private struct TouchGuideListRow: View {
    let channel: SwiftLiveChannel
    let programme: SwiftEpgProgram?
    let next: SwiftEpgProgram?
    let nowMs: Int64
    let isChoosingFuture: Bool
    let isKids: Bool
    let onTap: () -> Void
    let onInfo: () -> Void
    let onHold: () -> Void

    @Environment(\.touchFormFactor) private var formFactor

    var body: some View {
        let airing = programme?.airsAt(nowMs) == true
        let fallbackInfo = LiveEpgHelper.resolvedNow(
            channel: channel,
            programmes: programme.map { [$0] },
            nowMs: nowMs
        )
        let titleText: String = {
            if let programme { return programme.title }
            if !isChoosingFuture && !channel.nowTitle.isEmpty { return channel.nowTitle }
            return channel.name
        }()

        let underText: String = {
            if let programme {
                if airing {
                    let rem = LiveTime.remainingLabel(endMs: programme.endEpochMs, nowMs: nowMs)
                    return "\(channel.name) · \(rem) · until \(LiveTime.shortClock(programme.endEpochMs))"
                }
                return "\(channel.name) · \(LiveTime.whenLabel(startMs: programme.startEpochMs, endMs: programme.endEpochMs, nowMs: nowMs))"
            }
            if !isChoosingFuture && !channel.nowTitle.isEmpty {
                let parts = [channel.name, channel.remainingLabel].filter { !$0.isEmpty }
                return parts.joined(separator: " · ")
            }
            return "No guide information"
        }()

        let nextLine: String = {
            if let next {
                return "Next: \(LiveTime.shortClock(next.startEpochMs))  \(next.title)"
            }
            if !isChoosingFuture && !fallbackInfo.nextTitle.isEmpty {
                return "Next: \(fallbackInfo.nextTitle)"
            }
            return ""
        }()

        HStack(spacing: SlateSpace.s14) {
            TouchChannelLogo(url: channel.logoURL, name: channel.name, size: 52)

            VStack(alignment: .leading, spacing: SlateSpace.s3) {
                HStack(alignment: .firstTextBaseline, spacing: SlateSpace.s8) {
                    Text(titleText)
                        .font(SlateFont.rowTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)

                    Spacer(minLength: SlateSpace.s4)

                    if channel.isFavorite {
                        Image(systemName: "star.fill")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(SlateColors.inkSecondary)
                    }

                    if channel.channelNum > 0 {
                        Text("\(channel.channelNum)")
                            .font(SlateFont.meta)
                            .foregroundStyle(SlateColors.inkSecondary)
                    }
                }

                Text(underText)
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .lineLimit(1)

                if airing, let programme {
                    TouchProgressStrip(
                        progress: LiveTime.airedFraction(programme: programme, nowMs: nowMs),
                        isLive: true,
                        height: 3
                    )
                    .padding(.top, SlateSpace.s2)
                } else if !isChoosingFuture && !channel.nowTitle.isEmpty && channel.progressFraction > 0 {
                    TouchProgressStrip(
                        progress: channel.progressFraction,
                        isLive: true,
                        height: 3
                    )
                    .padding(.top, SlateSpace.s2)
                }

                if !nextLine.isEmpty {
                    Text(nextLine)
                        .font(SlateFont.caption)
                        .foregroundStyle(SlateColors.inkMuted)
                        .lineLimit(1)
                        .padding(.top, SlateSpace.s2)
                }
            }

            TouchIconButton(
                systemImage: "info.circle",
                accessibilityLabel: "Programme details for \(channel.name)",
                tint: SlateColors.inkSecondary,
                action: onInfo
            )
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s8)
        .frame(maxWidth: .infinity, minHeight: 84, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .onLongPressGesture {
            if !isKids {
                onHold()
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}
