import CoreText
import Foundation
import SwiftUI

/// Loads and caches the bundled Archivo Condensed display font from `Bundle.module`.
public enum SlateFonts {
    private static let lock = NSLock()
    private static var didRegister = false
    private static var resolvedTitleFontName: String?

    /// The bundled font resource filename (without extension).
    public static let titleFontFileName = "archivo_condensed"
    /// Expected PostScript fallback name if descriptor lookup is unavailable.
    public static let fallbackPostScriptName = "ArchivoCondensed-ExtraBold"

    /// Registers `archivo_condensed.ttf` with CoreText. Safe to call multiple times.
    @discardableResult
    public static func registerFonts() -> String? {
        lock.lock()
        defer { lock.unlock() }

        if didRegister {
            return resolvedTitleFontName
        }
        didRegister = true

        guard let url = findFontURL() else {
            return nil
        }

        // Extract PostScript name from font descriptors before/after registration.
        if let descriptors = CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor],
           let first = descriptors.first,
           let name = CTFontDescriptorCopyAttribute(first, kCTFontNameAttribute) as? String {
            resolvedTitleFontName = name
        }

        var error: Unmanaged<CFError>?
        let registered = CTFontManagerRegisterFontsForURL(url as CFURL, .process, &error)
        if !registered, let err = error?.takeRetainedValue() {
            // Code 105 = already registered; treat as success.
            let code = CFErrorGetCode(err)
            if code != CTFontManagerError.alreadyRegistered.rawValue {
                return nil
            }
        }

        if resolvedTitleFontName == nil {
            resolvedTitleFontName = fallbackPostScriptName
        }
        return resolvedTitleFontName
    }

    /// Returns the registered PostScript name for the title font, registering it lazily if needed.
    public static var titleFontName: String {
        if let name = registerFonts() {
            return name
        }
        return fallbackPostScriptName
    }

    /// Whether the bundled font file exists inside `Bundle.module`.
    public static var isTitleFontBundled: Bool {
        findFontURL() != nil
    }

    private static func findFontURL() -> URL? {
        // `.process("Resources")` may flatten subdirectories or keep `Fonts/` depending on Xcode/SPM version.
        if let url = Bundle.module.url(forResource: titleFontFileName, withExtension: "ttf") {
            return url
        }
        if let url = Bundle.module.url(forResource: titleFontFileName, withExtension: "ttf", subdirectory: "Fonts") {
            return url
        }
        return nil
    }
}

/// SLATE touch typography ramp matching `TouchType` in `TouchKit.kt` and `DESIGN.md`.
///
/// Display titles use Archivo Condensed; all UI body and metadata use the system sans-serif.
/// Every style enables tabular numerals (`.monospacedDigit()`).
public enum SlateFont {
    private static func title(size: CGFloat) -> Font {
        _ = SlateFonts.registerFonts()
        return Font.custom(SlateFonts.titleFontName, size: size).monospacedDigit()
    }

    private static func sans(size: CGFloat, weight: Font.Weight) -> Font {
        Font.system(size: size, weight: weight).monospacedDigit()
    }

    public static var heroLarge: Font { title(size: 60) }
    public static var hero: Font { title(size: 44) }
    public static var pageTitle: Font { title(size: 30) }
    public static let section: Font = sans(size: 17, weight: .semibold)
    public static let button: Font = sans(size: 16, weight: .semibold)
    public static let rowTitle: Font = sans(size: 15, weight: .semibold)
    public static let body: Font = sans(size: 14, weight: .regular)
    public static let meta: Font = sans(size: 13, weight: .regular)
    public static let caption: Font = sans(size: 12, weight: .medium)
}
