import SwiftUI

private struct GridScrollOffsetPreferenceKey: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = nextValue()
    }
}

/// iPad synchronized horizontal scrolling EPG timeline grid.
///
/// Metrics match `TouchLiveGrid.kt`:
/// - `perHour`: 336pt
/// - `rowHeight`: 64pt
/// - `rulerHeight`: 48pt
/// - `channelColumn`: 148pt when width < 700pt, else 196pt
/// - Vertical `2pt` `stateLive` `Now` line spanning the grid
struct TouchGuideGridView: View {
    let channels: [SwiftLiveChannel]
    let epgByChannel: [String: [SwiftEpgProgram]]
    let span: LiveGuideSpan
    let nowMs: Int64
    let selectedTarget: LiveTarget?
    let jumpToMs: Int64?
    let isKids: Bool
    let onJumped: () -> Void
    let onOpenJump: () -> Void
    let onChannelTap: (SwiftLiveChannel) -> Void
    let onProgrammeTap: (SwiftLiveChannel, SwiftEpgProgram?) -> Void
    let onHold: (LiveTarget) -> Void
    let onChannelAppear: (SwiftLiveChannel) -> Void

    @Environment(\.touchFormFactor) private var formFactor
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var hScrollOffset: CGFloat = 0
    @State private var viewportWidth: CGFloat = 960
    @State private var didInitialScroll = false

    private let perHour: CGFloat = 336
    private let rowHeight: CGFloat = 64
    private let rulerHeight: CGFloat = 48
    private let scrollSpaceName = "slateGuideHScroll"

    private var totalWidth: CGFloat {
        max(perHour * 2, LiveTime.gridOffset(ms: span.endMs, startMs: span.startMs, perHour: perHour))
    }

    private func offsetOf(_ ms: Int64) -> CGFloat {
        LiveTime.gridOffset(ms: ms, startMs: span.startMs, perHour: perHour)
    }

    private var rulerSlots: [Int64] {
        var slots: [Int64] = []
        var t = LiveTime.slotOf(span.startMs)
        while t < span.endMs {
            slots.append(t)
            t += LiveConstants.slotMs
        }
        return slots
    }

    var body: some View {
        GeometryReader { geo in
            let edge = touchEdge(for: formFactor)
            let channelColumn: CGFloat = geo.size.width < 700 ? 148 : 196
            let gridViewport = max(1, geo.size.width - edge - channelColumn)

            ScrollViewReader { scrollProxy in
                VStack(spacing: 0) {
                    // Top pinned ruler row
                    HStack(spacing: 0) {
                        HStack(spacing: SlateSpace.s4) {
                            TouchIconButton(
                                systemImage: "calendar",
                                accessibilityLabel: "Go to day and time",
                                tint: SlateColors.inkPrimary,
                                action: onOpenJump
                            )

                            Button {
                                scrollToTime(nowMs, with: scrollProxy, animated: !reduceMotion)
                            } label: {
                                Text("Now")
                                    .font(SlateFont.rowTitle)
                                    .foregroundStyle(SlateColors.inkPrimary)
                                    .padding(.horizontal, SlateSpace.s12)
                                    .frame(minHeight: rulerHeight)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                        .frame(width: channelColumn, height: rulerHeight, alignment: .leading)

                        // Ruler synced to horizontal scroll offset
                        rulerStrip
                            .frame(width: gridViewport, height: rulerHeight, alignment: .leading)
                            .clipped()
                    }
                    .frame(height: rulerHeight)

                    Rectangle()
                        .fill(SlateColors.hairlineCard)
                        .frame(height: SlateSize.hairline)

                    // Vertically scrolling grid body: pinned left channel column + shared horizontal scroll
                    ScrollView(.vertical, showsIndicators: true) {
                        HStack(alignment: .top, spacing: 0) {
                            // Pinned channel column
                            LazyVStack(spacing: 0) {
                                ForEach(channels) { channel in
                                    channelCell(channel: channel, width: channelColumn)
                                        .onAppear {
                                            onChannelAppear(channel)
                                        }
                                }
                            }
                            .frame(width: channelColumn)

                            // Horizontally scrolling timeline cells + Now line
                            ScrollView(.horizontal, showsIndicators: false) {
                                ZStack(alignment: .topLeading) {
                                    // Scroll offset reader + half-hour anchor markers for deterministic ScrollViewReader jumps
                                    GeometryReader { innerGeo in
                                        Color.clear
                                            .preference(
                                                key: GridScrollOffsetPreferenceKey.self,
                                                value: innerGeo.frame(in: .named(scrollSpaceName)).minX
                                            )
                                    }
                                    .frame(width: totalWidth, height: 1)

                                    ForEach(rulerSlots, id: \.self) { slot in
                                        Color.clear
                                            .frame(width: 1, height: 1)
                                            .offset(x: offsetOf(slot))
                                            .id(slot)
                                    }

                                    LazyVStack(spacing: 0) {
                                        ForEach(channels) { channel in
                                            guideRow(
                                                channel: channel,
                                                programmes: epgByChannel[channel.epgChannelId]
                                            )
                                        }
                                    }
                                    .frame(width: totalWidth)

                                    // Vertical 2pt stateLive Now indicator line spanning the full grid
                                    Rectangle()
                                        .fill(SlateColors.stateLive)
                                        .frame(width: 2)
                                        .frame(height: max(geo.size.height - rulerHeight, CGFloat(channels.count) * rowHeight))
                                        .offset(x: offsetOf(nowMs))
                                        .allowsHitTesting(false)
                                        .accessibilityHidden(true)
                                }
                                .frame(width: totalWidth, alignment: .topLeading)
                                .padding(.bottom, SlateSpace.s16)
                            }
                            .coordinateSpace(name: scrollSpaceName)
                            .onPreferenceChange(GridScrollOffsetPreferenceKey.self) { minX in
                                hScrollOffset = minX
                            }
                            .frame(width: gridViewport)
                        }
                    }
                }
                .padding(.leading, edge)
                .onAppear {
                    viewportWidth = gridViewport
                    if !didInitialScroll {
                        didInitialScroll = true
                        let initialTarget = jumpToMs ?? span.anchorMs
                        DispatchQueue.main.async {
                            scrollToTime(initialTarget, with: scrollProxy, animated: false)
                        }
                    }
                }
                .onChange(of: gridViewport) { _, newValue in
                    viewportWidth = newValue
                }
                .onChange(of: jumpToMs) { _, targetMs in
                    guard let targetMs else { return }
                    scrollToTime(targetMs, with: scrollProxy, animated: !reduceMotion)
                    onJumped()
                }
            }
        }
    }

    private var rulerStrip: some View {
        let nowOffset = offsetOf(nowMs)
        let slots = rulerSlots

        return ZStack(alignment: .leading) {
            ForEach(slots, id: \.self) { slot in
                let delta = abs(nowMs - slot)
                if delta > LiveConstants.slotMs / 4 {
                    Text(LiveTime.slotLabel(slot))
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .offset(x: offsetOf(slot))
                }
            }

            Text(LiveTime.shortClock(nowMs))
                .font(SlateFont.meta.weight(.semibold))
                .foregroundStyle(SlateColors.stateLive)
                .offset(x: nowOffset)
        }
        .frame(width: totalWidth, height: rulerHeight, alignment: .leading)
        .offset(x: hScrollOffset)
    }

    private func channelCell(channel: SwiftLiveChannel, width: CGFloat) -> some View {
        HStack(spacing: SlateSpace.s10) {
            TouchChannelLogo(url: channel.logoURL, name: channel.name, size: 42)

            VStack(alignment: .leading, spacing: SlateSpace.s2) {
                HStack(spacing: SlateSpace.s4) {
                    if channel.isFavorite {
                        Image(systemName: "star.fill")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(SlateColors.inkSecondary)
                    }
                    Text(channel.name)
                        .font(SlateFont.body.weight(.semibold))
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)
                }

                if channel.channelNum > 0 {
                    Text("\(channel.channelNum)")
                        .font(SlateFont.caption)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.trailing, SlateSpace.s10)
        .frame(width: width, height: rowHeight, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture {
            onChannelTap(channel)
        }
        .onLongPressGesture {
            if !isKids {
                let current = LiveEpgHelper.programmeAt(epgByChannel[channel.epgChannelId], atMs: nowMs)
                onHold(LiveTarget(channel: channel, programme: current))
            }
        }
    }

    private func guideRow(channel: SwiftLiveChannel, programmes: [SwiftEpgProgram]?) -> some View {
        let visibleStartOffset = max(0, -hScrollOffset - perHour)
        let visibleEndOffset = visibleStartOffset + viewportWidth + perHour * 2
        let visibleProgrammes = (programmes ?? []).filter { prog in
            let clippedStart = max(prog.startEpochMs, span.startMs)
            let clippedEnd = min(prog.endEpochMs, span.endMs)
            guard clippedEnd > clippedStart else { return false }
            let startX = offsetOf(clippedStart)
            let endX = offsetOf(clippedEnd)
            return endX >= visibleStartOffset && startX <= visibleEndOffset
        }

        return ZStack(alignment: .leading) {
            if visibleProgrammes.isEmpty {
                let fallbackTitle = channel.nowTitle.isEmpty ? "No guide information · Watch" : channel.nowTitle
                let fallbackDetail = channel.remainingLabel.isEmpty ? channel.name : "\(channel.name) · \(channel.remainingLabel)"
                let startX = max(offsetOf(LiveTime.slotOf(nowMs)), visibleStartOffset)

                guideCell(
                    title: fallbackTitle,
                    detail: fallbackDetail,
                    width: perHour,
                    offsetX: startX,
                    airedFraction: channel.nowTitle.isEmpty ? nil : channel.progressFraction,
                    isPast: false,
                    isSelected: selectedTarget?.channel.channelKey == channel.channelKey && selectedTarget?.programme == nil,
                    onTap: { onProgrammeTap(channel, nil) },
                    onHold: {
                        if !isKids {
                            onHold(LiveTarget(channel: channel, programme: nil))
                        }
                    }
                )
            } else {
                ForEach(visibleProgrammes) { prog in
                    let clippedStart = max(prog.startEpochMs, span.startMs)
                    let clippedEnd = min(prog.endEpochMs, span.endMs)
                    let startX = offsetOf(clippedStart)
                    let cellWidth = max(24, offsetOf(clippedEnd) - startX)
                    let isAiring = prog.airsAt(nowMs)
                    let isPast = prog.endEpochMs <= nowMs
                    let isSelected = selectedTarget?.channel.channelKey == channel.channelKey
                        && selectedTarget?.programme?.startEpochMs == prog.startEpochMs
                    let rawFraction = isAiring ? LiveTime.airedFraction(programme: prog, nowMs: nowMs) : nil
                    let clippedFraction: Double? = rawFraction.map { fraction in
                        let progDur = Double(max(Int64(1), prog.endEpochMs - prog.startEpochMs))
                        let airedMs = Double(prog.startEpochMs) + progDur * fraction
                        let slotDur = Double(max(Int64(1), clippedEnd - clippedStart))
                        return min(max((airedMs - Double(clippedStart)) / slotDur, 0), 1)
                    }

                    guideCell(
                        title: prog.title,
                        detail: LiveTime.timeRange(prog.startEpochMs, prog.endEpochMs),
                        width: cellWidth,
                        offsetX: startX,
                        airedFraction: clippedFraction,
                        isPast: isPast,
                        isSelected: isSelected,
                        onTap: { onProgrammeTap(channel, prog) },
                        onHold: {
                            if !isKids {
                                onHold(LiveTarget(channel: channel, programme: prog))
                            }
                        }
                    )
                }
            }
        }
        .frame(width: totalWidth, height: rowHeight, alignment: .leading)
    }

    private func guideCell(
        title: String,
        detail: String,
        width: CGFloat,
        offsetX: CGFloat,
        airedFraction: Double?,
        isPast: Bool,
        isSelected: Bool,
        onTap: @escaping () -> Void,
        onHold: @escaping () -> Void
    ) -> some View {
        let cellFill: Color = {
            if isSelected { return SlateColors.ctaPrimaryBg }
            if airedFraction != nil { return SlateColors.cardElevated }
            return SlateColors.card
        }()
        let titleColor = isSelected ? SlateColors.ctaPrimaryInk : SlateColors.inkPrimary
        let detailColor = isSelected ? SlateColors.ctaPrimaryInk : SlateColors.inkSecondary
        let innerWidth = max(4, width - SlateSpace.s4)

        return ZStack(alignment: .bottomLeading) {
            RoundedRectangle(cornerRadius: SlateRadius.md)
                .fill(cellFill)
                .overlay(
                    RoundedRectangle(cornerRadius: SlateRadius.md)
                        .stroke(SlateColors.hairlineCard, lineWidth: SlateSize.hairline)
                )

            VStack(alignment: .leading, spacing: SlateSpace.s2) {
                Text(title)
                    .font(SlateFont.body.weight(.semibold))
                    .foregroundStyle(titleColor)
                    .lineLimit(1)

                Text(detail)
                    .font(SlateFont.caption)
                    .foregroundStyle(detailColor)
                    .lineLimit(1)
            }
            .padding(.horizontal, SlateSpace.s12)
            .padding(.vertical, SlateSpace.s10)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)

            if let airedFraction, airedFraction > 0 {
                Rectangle()
                    .fill(SlateColors.stateLive)
                    .frame(width: innerWidth * CGFloat(airedFraction), height: 2)
            }
        }
        .frame(width: innerWidth, height: rowHeight - SlateSpace.s4)
        .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))
        .opacity(isPast && !isSelected ? 0.45 : 1.0)
        .offset(x: offsetX)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .onLongPressGesture(perform: onHold)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : [.isButton])
    }

    private func scrollToTime(_ ms: Int64, with proxy: ScrollViewProxy, animated: Bool) {
        let clampedSlot = min(max(LiveTime.slotOf(ms), LiveTime.slotOf(span.startMs)), LiveTime.slotOf(span.endMs - LiveConstants.slotMs))
        if animated {
            withAnimation(.easeInOut(duration: 0.25)) {
                proxy.scrollTo(clampedSlot, anchor: .leading)
            }
        } else {
            proxy.scrollTo(clampedSlot, anchor: .leading)
        }
    }
}
