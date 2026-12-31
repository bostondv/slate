import XCTest
@testable import SlateAppKit

final class DesignSystemTests: XCTestCase {
    func testFormFactorResolution() {
        // Phone portrait & landscape (short window stays phone even when wide)
        XCTAssertEqual(TouchFormFactor.resolve(width: 390, height: 844), .phone)
        XCTAssertEqual(TouchFormFactor.resolve(width: 844, height: 390), .phone)
        XCTAssertEqual(TouchFormFactor.resolve(width: 599, height: 900), .phone)
        XCTAssertEqual(TouchFormFactor.resolve(width: 600, height: 479), .phone)

        // Tablet threshold
        XCTAssertEqual(TouchFormFactor.resolve(width: 600, height: 480), .tablet)
        XCTAssertEqual(TouchFormFactor.resolve(width: 1024, height: 768), .tablet)
    }

    func testDeviceWordAndEdges() {
        XCTAssertEqual(deviceWord(smallestWidth: 390), "phone")
        XCTAssertEqual(deviceWord(smallestWidth: 599), "phone")
        XCTAssertEqual(deviceWord(smallestWidth: 600), "tablet")
        XCTAssertEqual(deviceWord(smallestWidth: 834), "tablet")

        XCTAssertEqual(touchEdge(for: .phone), 16)
        XCTAssertEqual(touchEdge(for: .tablet), 32)
    }

    func testTouchWordsReplacements() {
        XCTAssertEqual(
            touchWords("Use your playlists on this TV instead.", isTablet: false),
            "Use your playlists on this phone instead."
        )
        XCTAssertEqual(
            touchWords("This TV is linked. Your TV stays synced.", isTablet: true),
            "This tablet is linked. Your tablet stays synced."
        )
        XCTAssertEqual(
            touchWords("Connect the TV to Wi-Fi.", isTablet: false),
            "Connect the phone to Wi-Fi."
        )
        // Must NOT replace "TV Shows" or "TV guide"
        XCTAssertEqual(
            touchWords("Browse the TV Shows and the TV guide on this TV.", isTablet: false),
            "Browse the TV Shows and the TV guide on this phone."
        )
    }

    func testColorHexTokensMatchDesignSpec() {
        XCTAssertEqual(SlateColors.canvasHex, 0x0C0C0E)
        XCTAssertEqual(SlateColors.railHex, 0x141417)
        XCTAssertEqual(SlateColors.cardHex, 0x111114)
        XCTAssertEqual(SlateColors.cardElevatedHex, 0x1C1C21)
        XCTAssertEqual(SlateColors.hairlineSubtleHex, 0x222228)
        XCTAssertEqual(SlateColors.hairlineCardHex, 0x27272E)
        XCTAssertEqual(SlateColors.hairlineRailHex, 0x2A2A31)
        XCTAssertEqual(SlateColors.inkPrimaryHex, 0xF4F2EC)
        XCTAssertEqual(SlateColors.inkSecondaryHex, 0xA1A1AA)
        XCTAssertEqual(SlateColors.inkMutedHex, 0x868692)
        XCTAssertEqual(SlateColors.ctaPrimaryBgHex, 0xF4F2EC)
        XCTAssertEqual(SlateColors.ctaPrimaryInkHex, 0x0C0C0E)
        XCTAssertEqual(SlateColors.stateLiveHex, 0xE5483B)
        XCTAssertEqual(SlateColors.stateRatingHex, 0xF2C14E)
        XCTAssertEqual(SlateColors.rgbRedHex, 0xE5483B)
        XCTAssertEqual(SlateColors.rgbGreenHex, 0x22C55E)
        XCTAssertEqual(SlateColors.rgbBlueHex, 0x3B82F6)
        XCTAssertEqual(SlateColors.accentMovieHex, 0x3B82F6)
        XCTAssertEqual(SlateColors.accentSeriesHex, 0x8B5CF6)
    }

    func testWordmarkPathParsesNonEmpty() {
        XCTAssertFalse(SlateWordmarkGeometry.cachedPath.isEmpty)
        let bounds = SlateWordmarkGeometry.cachedPath.boundingRect
        XCTAssertGreaterThan(bounds.width, 500)
        XCTAssertGreaterThan(bounds.height, 150)
    }

    func testArchivoCondensedFontIsBundledAndRegisters() {
        XCTAssertTrue(SlateFonts.isTitleFontBundled)
        let registeredName = SlateFonts.registerFonts()
        XCTAssertNotNil(registeredName)
        XCTAssertFalse(registeredName?.isEmpty ?? true)
    }
}
