import SwiftUI

/// Exact SLATE color tokens from DESIGN.md (Factory Records / Saville Archival Discipline).
///
/// `#E5483B` (`stateLive`) is reserved for LIVE indicators, live progress bars, Live TV index blocks,
/// error states, the brand triad, and a red profile accent.
/// `#F2C14E` (`stateRating`) is reserved for star ratings.
public enum SlateColors {
    // MARK: - Raw Hex Values (for tests & interop)
    public static let canvasHex: UInt32 = 0x0C0C0E
    public static let railHex: UInt32 = 0x141417
    public static let cardHex: UInt32 = 0x111114
    public static let cardElevatedHex: UInt32 = 0x1C1C21
    public static let hairlineSubtleHex: UInt32 = 0x222228
    public static let hairlineCardHex: UInt32 = 0x27272E
    public static let hairlineRailHex: UInt32 = 0x2A2A31
    public static let inkPrimaryHex: UInt32 = 0xF4F2EC
    public static let inkSecondaryHex: UInt32 = 0xA1A1AA
    public static let inkMutedHex: UInt32 = 0x868692
    public static let ctaPrimaryBgHex: UInt32 = 0xF4F2EC
    public static let ctaPrimaryInkHex: UInt32 = 0x0C0C0E
    public static let stateLiveHex: UInt32 = 0xE5483B
    public static let stateRatingHex: UInt32 = 0xF2C14E
    public static let rgbRedHex: UInt32 = 0xE5483B
    public static let rgbGreenHex: UInt32 = 0x22C55E
    public static let rgbBlueHex: UInt32 = 0x3B82F6
    public static let accentMovieHex: UInt32 = 0x3B82F6
    public static let accentSeriesHex: UInt32 = 0x8B5CF6

    // MARK: - Surfaces
    public static let canvas = Color(hex: canvasHex)
    public static let rail = Color(hex: railHex)
    public static let card = Color(hex: cardHex)
    public static let cardElevated = Color(hex: cardElevatedHex)
    public static let surfaceOverlay = Color(argb: 0xD60C0C0E)

    // MARK: - Hairlines & Highlights
    public static let hairlineSubtle = Color(hex: hairlineSubtleHex)
    public static let hairlineCard = Color(hex: hairlineCardHex)
    public static let hairlineRail = Color(hex: hairlineRailHex)
    public static let hairlineFocus = Color(argb: 0x4DF4F2EC)
    public static let subtleHighlight = Color(argb: 0x14F4F2EC)

    // MARK: - Inks
    public static let inkPrimary = Color(hex: inkPrimaryHex)
    public static let inkSecondary = Color(hex: inkSecondaryHex)
    public static let inkMuted = Color(hex: inkMutedHex)

    // MARK: - Primary Actions & Focus
    public static let focusBorder = Color(hex: inkPrimaryHex)
    public static let ctaPrimaryBg = Color(hex: ctaPrimaryBgHex)
    public static let ctaPrimaryInk = Color(hex: ctaPrimaryInkHex)

    // MARK: - Semantic States
    public static let stateLive = Color(hex: stateLiveHex)
    public static let stateRating = Color(hex: stateRatingHex)

    // MARK: - Brand Phosphor Triad
    public static let rgbRed = Color(hex: rgbRedHex)
    public static let rgbGreen = Color(hex: rgbGreenHex)
    public static let rgbBlue = Color(hex: rgbBlueHex)

    // MARK: - Content Type Accents
    public static let accentMovie = Color(hex: accentMovieHex)
    public static let accentSeries = Color(hex: accentSeriesHex)

    // MARK: - Provider Color Blocks (only where a row or tab names a provider)
    public static let providerNetflix = Color(hex: 0xE50914)
    public static let providerAppleTV = inkPrimary
    public static let providerHboMax = Color(hex: 0x2563EB)
    public static let providerDisneyPlus = Color(hex: 0x0EA5E9)
    public static let providerPrimeVideo = Color(hex: 0x06B6D4)
    public static let providerHulu = Color(hex: 0x22C55E)
    public static let providerParamountPeacock = Color(hex: 0xA855F7)

    // MARK: - Scrim
    public static let heroScrimClear = canvas.opacity(0)
    public static let heroScrimMid = canvas.opacity(0.6)
}

public extension Color {
    /// Creates a SwiftUI color from a 24-bit RGB hex value (e.g. `0x0C0C0E`).
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }

    /// Creates a SwiftUI color from a 32-bit ARGB hex value (e.g. `0xD60C0C0E`).
    init(argb: UInt64) {
        let a = Double((argb >> 24) & 0xFF) / 255.0
        let r = Double((argb >> 16) & 0xFF) / 255.0
        let g = Double((argb >> 8) & 0xFF) / 255.0
        let b = Double(argb & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: a)
    }

    /// Relative luminance for deciding light vs dark foreground ink on colored avatars.
    static func relativeLuminance(ofARGB argb: UInt64) -> Double {
        func linearize(_ channel: UInt64) -> Double {
            let s = Double(channel & 0xFF) / 255.0
            return s <= 0.03928 ? s / 12.92 : pow((s + 0.055) / 1.055, 2.4)
        }
        let r = linearize(argb >> 16)
        let g = linearize(argb >> 8)
        let b = linearize(argb)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}
