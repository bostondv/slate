import ActivityKit
import SwiftUI
import WidgetKit

private enum WidgetPalette {
    static let canvas = Color(red: 0x0C / 255.0, green: 0x0C / 255.0, blue: 0x0E / 255.0)
    static let hairlineRail = Color(red: 0x2A / 255.0, green: 0x2A / 255.0, blue: 0x31 / 255.0)
    static let inkPrimary = Color(red: 0xF4 / 255.0, green: 0xF2 / 255.0, blue: 0xEC / 255.0)
    static let inkSecondary = Color(red: 0xA1 / 255.0, green: 0xA1 / 255.0, blue: 0xAA / 255.0)
    static let stateLive = Color(red: 0xE5 / 255.0, green: 0x48 / 255.0, blue: 0x3B / 255.0)
    static let rgbGreen = Color(red: 0x22 / 255.0, green: 0xC5 / 255.0, blue: 0x5E / 255.0)
    static let rgbBlue = Color(red: 0x3B / 255.0, green: 0x82 / 255.0, blue: 0xF6 / 255.0)
}

/// Minimal inline Phosphor Triad mark for Lock Screen & Dynamic Island.
private struct WidgetPhosphorTriad: View {
    let size: CGFloat

    var body: some View {
        Canvas { context, canvasSize in
            let sx = canvasSize.width / 256.0
            let sy = canvasSize.height / 256.0

            func drawDiamond(cx: CGFloat, cy: CGFloat, r: CGFloat, color: Color) {
                var path = Path()
                path.move(to: CGPoint(x: cx * sx, y: (cy - r) * sy))
                path.addLine(to: CGPoint(x: (cx + r) * sx, y: cy * sy))
                path.addLine(to: CGPoint(x: cx * sx, y: (cy + r) * sy))
                path.addLine(to: CGPoint(x: (cx - r) * sx, y: cy * sy))
                path.closeSubpath()
                context.fill(path, with: .color(color))
            }

            drawDiamond(cx: 95, cy: 68, r: 52, color: WidgetPalette.stateLive)
            drawDiamond(cx: 155, cy: 128, r: 52, color: WidgetPalette.rgbGreen)
            drawDiamond(cx: 95, cy: 188, r: 52, color: WidgetPalette.rgbBlue)
        }
        .frame(width: size, height: size)
    }
}

private struct WidgetProgressBar: View {
    let progress: Double
    let tint: Color

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Rectangle()
                    .fill(WidgetPalette.hairlineRail)
                Rectangle()
                    .fill(tint)
                    .frame(width: geo.size.width * min(max(progress, 0), 1))
            }
        }
        .frame(height: 3)
    }
}

struct SlateLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: SlateLiveActivityAttributes.self) { context in
            let isLive = context.attributes.kind == .liveTV
            let accent = (isLive || context.state.isError) ? WidgetPalette.stateLive : WidgetPalette.inkPrimary

            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    WidgetPhosphorTriad(size: 20)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(context.state.title)
                            .font(.system(size: 15, weight: .semibold).monospacedDigit())
                            .foregroundStyle(WidgetPalette.inkPrimary)
                            .lineLimit(1)

                        Text(context.state.subtitle)
                            .font(.system(size: 12, weight: .medium).monospacedDigit())
                            .foregroundStyle(WidgetPalette.inkSecondary)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 8)

                    HStack(spacing: 5) {
                        if isLive || context.state.isError {
                            Circle()
                                .fill(WidgetPalette.stateLive)
                                .frame(width: 6, height: 6)
                        }
                        Text(context.state.statusLabel.uppercased())
                            .font(.system(size: 11, weight: .semibold).monospacedDigit())
                            .foregroundStyle(accent)
                    }
                }

                WidgetProgressBar(progress: context.state.progress, tint: accent)
            }
            .padding(16)
            .activityBackgroundTint(WidgetPalette.canvas)
            .activitySystemActionForegroundColor(WidgetPalette.inkPrimary)
        } dynamicIsland: { context in
            let isLive = context.attributes.kind == .liveTV
            let accent = (isLive || context.state.isError) ? WidgetPalette.stateLive : WidgetPalette.inkPrimary

            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    WidgetPhosphorTriad(size: 20)
                        .padding(.leading, 4)
                }

                DynamicIslandExpandedRegion(.trailing) {
                    HStack(spacing: 4) {
                        if isLive || context.state.isError {
                            Circle()
                                .fill(WidgetPalette.stateLive)
                                .frame(width: 6, height: 6)
                        }
                        Text(
                            isLive
                                ? context.state.statusLabel.uppercased()
                                : "\(Int((context.state.progress * 100).rounded()))%"
                        )
                        .font(.system(size: 12, weight: .semibold).monospacedDigit())
                        .foregroundStyle(accent)
                    }
                    .padding(.trailing, 4)
                }

                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(context.state.title)
                            .font(.system(size: 14, weight: .semibold).monospacedDigit())
                            .foregroundStyle(WidgetPalette.inkPrimary)
                            .lineLimit(1)

                        Text(context.state.subtitle)
                            .font(.system(size: 12, weight: .regular).monospacedDigit())
                            .foregroundStyle(WidgetPalette.inkSecondary)
                            .lineLimit(1)

                        WidgetProgressBar(progress: context.state.progress, tint: accent)
                    }
                    .padding(.horizontal, 4)
                    .padding(.top, 4)
                }
            } compactLeading: {
                WidgetPhosphorTriad(size: 16)
            } compactTrailing: {
                if isLive {
                    HStack(spacing: 4) {
                        Circle()
                            .fill(WidgetPalette.stateLive)
                            .frame(width: 6, height: 6)
                        Text("LIVE")
                            .font(.system(size: 11, weight: .semibold).monospacedDigit())
                            .foregroundStyle(WidgetPalette.stateLive)
                    }
                } else {
                    Text("\(Int((context.state.progress * 100).rounded()))%")
                        .font(.system(size: 11, weight: .semibold).monospacedDigit())
                        .foregroundStyle(context.state.isError ? WidgetPalette.stateLive : WidgetPalette.inkPrimary)
                }
            } minimal: {
                WidgetPhosphorTriad(size: 14)
            }
            .keylineTint(accent)
        }
    }
}
