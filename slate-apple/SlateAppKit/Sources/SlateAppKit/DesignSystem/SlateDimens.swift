import Foundation
import SwiftUI

/// Spacing scale matching `SlateSpace` in `SlateDimens.kt`.
public enum SlateSpace {
    public static let s0: CGFloat = 0
    public static let s1: CGFloat = 1
    public static let s2: CGFloat = 2
    public static let s3: CGFloat = 3
    public static let s4: CGFloat = 4
    public static let s5: CGFloat = 5
    public static let s6: CGFloat = 6
    public static let s8: CGFloat = 8
    public static let s10: CGFloat = 10
    public static let s12: CGFloat = 12
    public static let s14: CGFloat = 14
    public static let s16: CGFloat = 16
    public static let s18: CGFloat = 18
    public static let s20: CGFloat = 20
    public static let s24: CGFloat = 24
    public static let s28: CGFloat = 28
    public static let s32: CGFloat = 32
    public static let s36: CGFloat = 36
    public static let s44: CGFloat = 44
    public static let s48: CGFloat = 48
}

/// Corner radii matching `SlateRadius` in `SlateDimens.kt`.
public enum SlateRadius {
    public static let hairline: CGFloat = 1.5
    public static let xs: CGFloat = 2
    public static let xsPlus: CGFloat = 3
    public static let sm: CGFloat = 4
    public static let md: CGFloat = 6
    public static let lg: CGFloat = 8
    public static let xl: CGFloat = 10
}

/// Shared layout sizes matching `SlateSize` in `SlateDimens.kt`.
public enum SlateSize {
    public static let savilleBlockWidth: CGFloat = 14
    public static let savilleBlockHeight: CGFloat = 6
    public static let minTouchTarget: CGFloat = 48
    public static let buttonMinHeight: CGFloat = 52
    public static let hairline: CGFloat = 1
    public static let progressBarHeight: CGFloat = 3
    public static let posterCornerRadius: CGFloat = SlateRadius.md
}

/// Touch form factor matching `formFactorFor` in `FormFactor.kt`.
///
/// A short window (landscape phone) stays `.phone` however wide it is.
public enum TouchFormFactor: Equatable, Sendable {
    case phone
    case tablet

    public static let tabletMinWidth: CGFloat = 600
    public static let tabletMinHeight: CGFloat = 480

    public static func resolve(width: CGFloat, height: CGFloat) -> TouchFormFactor {
        if width >= tabletMinWidth && height >= tabletMinHeight {
            return .tablet
        }
        return .phone
    }

    public var isTablet: Bool { self == .tablet }
}

private struct TouchFormFactorKey: EnvironmentKey {
    static let defaultValue: TouchFormFactor = .phone
}

public extension EnvironmentValues {
    var touchFormFactor: TouchFormFactor {
        get { self[TouchFormFactorKey.self] }
        set { self[TouchFormFactorKey.self] = newValue }
    }
}

/// Horizontal page edge padding: 16pt on phone, 32pt on tablet.
public func touchEdge(for formFactor: TouchFormFactor) -> CGFloat {
    formFactor.isTablet ? SlateSpace.s32 : SlateSpace.s16
}

/// Convenience overload for boolean tablet check.
public func touchEdge(isTablet: Bool) -> CGFloat {
    isTablet ? SlateSpace.s32 : SlateSpace.s16
}

/// Standard poster card width: 116pt on phone, 128pt on tablet.
public func touchPosterWidth(for formFactor: TouchFormFactor) -> CGFloat {
    formFactor.isTablet ? 128 : 116
}

/// What to call the device in hand based on its smallest screen dimension.
public func deviceWord(smallestWidth: CGFloat) -> String {
    smallestWidth >= TouchFormFactor.tabletMinWidth ? "tablet" : "phone"
}

/// Convenience overload for boolean tablet check.
public func deviceWord(isTablet: Bool) -> String {
    isTablet ? "tablet" : "phone"
}

private let touchWordsRegex: NSRegularExpression = {
    // Matches `this/your/the TV` (preserving case of the determiner) except `TV Shows` and `TV guide`.
    try! NSRegularExpression(pattern: #"\b([Tt]his|[Yy]our|[Tt]he) TV\b(?! (Shows|guide))"#)
}()

/// Replaces TV-centric phrasing shared with the TV app ("this TV" → "this phone" or "this tablet").
public func touchWords(_ text: String, isTablet: Bool) -> String {
    let device = deviceWord(isTablet: isTablet)
    let range = NSRange(text.startIndex..<text.endIndex, in: text)
    return touchWordsRegex.stringByReplacingMatches(
        in: text,
        options: [],
        range: range,
        withTemplate: "$1 \(device)"
    )
}
