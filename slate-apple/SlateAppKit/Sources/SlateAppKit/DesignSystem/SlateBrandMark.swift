import SwiftUI

/// Canonical SLATE brand lockup: 30×30 Phosphor Triad mark + 10pt gap + 66×20 wordmark.
///
/// Mirrors `SlateBrandMark.kt` and `/brand/` SVG masters verbatim.
public struct SlateBrandMark: View {
    public let expanded: Bool
    public let markSize: CGFloat
    public let spacing: CGFloat

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(expanded: Bool = true, markSize: CGFloat = 30, spacing: CGFloat = SlateSpace.s10) {
        self.expanded = expanded
        self.markSize = markSize
        self.spacing = spacing
    }

    public var body: some View {
        HStack(spacing: spacing) {
            SlateRgbMark(size: markSize)

            if expanded {
                SlateWordmark(
                    width: markSize * (66.0 / 30.0),
                    height: markSize * (20.0 / 30.0),
                    color: SlateColors.inkPrimary
                )
                .transition(.opacity.combined(with: .offset(x: -6)))
            }
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.16), value: expanded)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("SLATE")
    }
}

/// SLATE Phosphor Triad mark: three identical 45°-rotated RGB squares (#E5483B, #22C55E, #3B82F6)
/// nested into a right-pointing broadcast triad with an implicit Play silhouette.
///
/// Normalized on a 256×256 square grid (`brand/slate-symbol-color.svg`).
public struct SlateRgbMark: View {
    public let size: CGFloat
    public let monochromeColor: Color?

    public init(size: CGFloat = 30, monochromeColor: Color? = nil) {
        self.size = size
        self.monochromeColor = monochromeColor
    }

    public var body: some View {
        Canvas { context, canvasSize in
            let sx = canvasSize.width / 256.0
            let sy = canvasSize.height / 256.0

            let red = monochromeColor ?? SlateColors.rgbRed
            let green = monochromeColor ?? SlateColors.rgbGreen
            let blue = monochromeColor ?? SlateColors.rgbBlue

            func drawDiamond(cx: CGFloat, cy: CGFloat, r: CGFloat, color: Color) {
                var path = Path()
                path.move(to: CGPoint(x: cx * sx, y: (cy - r) * sy))
                path.addLine(to: CGPoint(x: (cx + r) * sx, y: cy * sy))
                path.addLine(to: CGPoint(x: cx * sx, y: (cy + r) * sy))
                path.addLine(to: CGPoint(x: (cx - r) * sx, y: cy * sy))
                path.closeSubpath()
                context.fill(path, with: .color(color))
            }

            // Red top-left, Green nested right-center, Blue bottom-left (half-diagonal r = 52u)
            drawDiamond(cx: 95, cy: 68, r: 52, color: red)
            drawDiamond(cx: 155, cy: 128, r: 52, color: green)
            drawDiamond(cx: 95, cy: 188, r: 52, color: blue)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// Canonical `WORDMARK_PATH` copied verbatim from `SlateBrandMark.kt` / `brand/slate-lockup-dark.svg`
/// on its `540×164` grid.
public enum SlateWordmarkGeometry {
    public static let width: CGFloat = 540
    public static let height: CGFloat = 164

    public static let pathString: String =
        "M50.9 164.8Q40 164.8 30.9 162.6Q21.9 160.4 15 155Q8.1 149.7 4.1 140Q0 130.4 0 115.3Q0 114.6 0 112.9" +
        "Q0 111.3 0.2 110.4L34.7 110.4Q34.9 111.5 34.8 112.8Q34.7 114.1 34.7 115Q34.7 122.7 36.4 126.9" +
        "Q38.1 131.1 41.4 132.8Q44.7 134.6 49.5 134.6Q52.3 134.6 54.7 134Q57 133.4 58.7 132" +
        "Q60.5 130.6 61.6 128.6Q62.8 126.7 63.3 124Q63.7 121.3 63.7 117.8Q63.7 112.5 61.2 108.7" +
        "Q58.6 105 54.3 102.6Q50 100.1 44.4 97.7Q38.8 95.3 32.9 92.7Q27 90.1 21.6 86.7Q16.3 83.2 11.9 77.9" +
        "Q7.4 72.7 4.9 65.3Q2.3 57.8 2.3 47.6Q2.3 34.6 6.2 25.3Q10 16 16.9 10.1Q23.7 4.3 32.4 1.8" +
        "Q41.2 -0.8 50.7 -0.8Q60.9 -0.8 69.3 1.5Q77.7 3.9 84.1 9.2Q90.5 14.6 94 22.9Q97.4 31.3 97.4 43.9" +
        "L97.4 49.4L63.3 49.4L63.3 46.4Q63.3 41.1 62.3 37.3Q61.4 33.6 58.7 31.7Q56 29.7 51.2 29.7" +
        "Q47.2 29.7 44.4 31.2Q41.6 32.7 40.1 35.6Q38.6 38.5 38.6 43.2Q38.6 49 41.3 52.8Q44 56.7 48.5 59.4" +
        "Q53 62.2 58.4 64.6Q63.7 66.9 69.7 69.3Q75.6 71.8 80.9 75.3Q86.3 78.7 90.8 83.9Q95.3 89 98 96.3" +
        "Q100.7 103.6 100.7 113.6Q100.7 131.3 94.5 142.5Q88.4 153.6 77.1 159.2Q65.8 164.8 50.9 164.8Z" +
        "M113.7 162L113.7 2L149.5 2L149.5 131.1L200.4 131.1L200.4 162ZM207.4 162L243.7 2L292.6 2L328.8 162" +
        "L291.2 162L285.1 132.5L250 132.5L244 162ZM254.7 102.9L280.2 102.9L272.8 61.1Q272.3 59.2 271.9 56" +
        "Q271.4 52.7 270.7 49Q270 45.3 269.5 41.4Q269.1 37.6 268.6 34.6L266.7 34.6Q266.3 38.3 265.5 43.2" +
        "Q264.7 48 264 52.8Q263.3 57.6 262.6 61.1ZM361.5 162L361.5 33.2L326.8 33.2L326.8 2L431.5 2L431.5 33.2" +
        "L397.3 33.2L397.3 162ZM445.5 162L445.5 2L538 2L538 32.7L481.3 32.7L481.3 65.3L529.7 65.3L529.7 96.2" +
        "L481.3 96.2L481.3 131.3L539.2 131.3L539.2 162Z"

    public static let cachedPath: Path = parseSVGPath(pathString)

    /// Parses SVG path commands (`M`, `L`, `Q`, `Z`) used by `WORDMARK_PATH`.
    static func parseSVGPath(_ data: String) -> Path {
        var path = Path()
        let chars = Array(data)
        var i = 0

        func skipWhitespace() {
            while i < chars.count && (chars[i].isWhitespace || chars[i] == ",") {
                i += 1
            }
        }

        func readNumber() -> CGFloat {
            skipWhitespace()
            let start = i
            if i < chars.count && (chars[i] == "-" || chars[i] == "+") {
                i += 1
            }
            while i < chars.count && (chars[i].isNumber || chars[i] == ".") {
                i += 1
            }
            let token = String(chars[start..<i])
            return CGFloat(Double(token) ?? 0)
        }

        var currentCommand: Character = "M"
        while i < chars.count {
            skipWhitespace()
            if i >= chars.count { break }

            let c = chars[i]
            if c.isLetter {
                currentCommand = c
                i += 1
            }

            switch currentCommand {
            case "M":
                let x = readNumber()
                let y = readNumber()
                path.move(to: CGPoint(x: x, y: y))
                currentCommand = "L"
            case "L":
                let x = readNumber()
                let y = readNumber()
                path.addLine(to: CGPoint(x: x, y: y))
            case "Q":
                let cx = readNumber()
                let cy = readNumber()
                let x = readNumber()
                let y = readNumber()
                path.addQuadCurve(to: CGPoint(x: x, y: y), control: CGPoint(x: cx, y: cy))
            case "Z", "z":
                path.closeSubpath()
            default:
                i += 1
            }
        }
        return path
    }
}

/// The SLATE condensed bold uppercase wordmark (`540:164` aspect ratio).
public struct SlateWordmark: View {
    public let width: CGFloat
    public let height: CGFloat
    public let color: Color

    public init(width: CGFloat = 66, height: CGFloat = 20, color: Color = SlateColors.inkPrimary) {
        self.width = width
        self.height = height
        self.color = color
    }

    public var body: some View {
        Canvas { context, canvasSize in
            let sx = canvasSize.width / SlateWordmarkGeometry.width
            let sy = canvasSize.height / SlateWordmarkGeometry.height
            let transform = CGAffineTransform(scaleX: sx, y: sy)
            context.fill(SlateWordmarkGeometry.cachedPath.applying(transform), with: .color(color))
        }
        .frame(width: width, height: height)
        .accessibilityHidden(true)
    }
}

/// The three phosphor colours as one equal-thirds calibration bar.
public struct SlateRgbBar: View {
    public let height: CGFloat

    public init(height: CGFloat = 2) {
        self.height = height
    }

    public var body: some View {
        Canvas { context, canvasSize in
            let third = canvasSize.width / 3.0
            let palette = [SlateColors.rgbRed, SlateColors.rgbGreen, SlateColors.rgbBlue]
            for (index, color) in palette.enumerated() {
                let rect = CGRect(x: third * CGFloat(index), y: 0, width: third + 0.5, height: canvasSize.height)
                context.fill(Path(rect), with: .color(color))
            }
        }
        .frame(maxWidth: .infinity)
        .frame(height: height)
        .accessibilityHidden(true)
    }
}

/// Animated Phosphor Triad spinner: three diamonds lighting in turn over a 900ms cycle.
/// Respects `accessibilityReduceMotion` by rendering at static full opacity.
public struct SlateSpinner: View {
    public let size: CGFloat

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(size: CGFloat = 40) {
        self.size = size
    }

    public var body: some View {
        TimelineView(.animation(paused: reduceMotion)) { timeline in
            let elapsed = timeline.date.timeIntervalSinceReferenceDate
            let turn = reduceMotion ? 0.0 : (elapsed.truncatingRemainder(dividingBy: 0.9) / 0.9) * 3.0

            Canvas { context, canvasSize in
                let u = min(canvasSize.width, canvasSize.height) / 256.0
                let r = 52.0 * u
                let diamonds: [(CGFloat, CGFloat, Color)] = [
                    (95, 68, SlateColors.rgbRed),
                    (155, 128, SlateColors.rgbGreen),
                    (95, 188, SlateColors.rgbBlue),
                ]

                for (index, entry) in diamonds.enumerated() {
                    let behind = reduceMotion ? 0.0 : positiveMod(turn - Double(index), modulus: 3.0)
                    let alpha = max(0.2, 1.0 - behind * 0.38)
                    let (cx, cy, color) = entry

                    var path = Path()
                    path.move(to: CGPoint(x: cx * u, y: cy * u - r))
                    path.addLine(to: CGPoint(x: cx * u + r, y: cy * u))
                    path.addLine(to: CGPoint(x: cx * u, y: cy * u + r))
                    path.addLine(to: CGPoint(x: cx * u - r, y: cy * u))
                    path.closeSubpath()

                    context.fill(path, with: .color(color.opacity(alpha)))
                }
            }
            .frame(width: size, height: size)
        }
        .accessibilityLabel("Loading")
    }

    private func positiveMod(_ value: Double, modulus: Double) -> Double {
        let remainder = value.truncatingRemainder(dividingBy: modulus)
        return remainder < 0 ? remainder + modulus : remainder
    }
}
