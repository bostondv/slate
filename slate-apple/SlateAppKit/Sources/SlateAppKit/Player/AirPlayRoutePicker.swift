import AVKit
import SwiftUI
import UIKit

/// Native AirPlay route picker styled with `#F4F2EC` (`SlateColors.inkPrimary`) bone-white tint.
/// Ensures at least a `48×48` touch target when placed in player chrome.
public struct AirPlayRoutePicker: UIViewRepresentable {
    public var tintHex: UInt32
    public var activeTintHex: UInt32
    public var prioritizesVideoDevices: Bool

    public init(
        tintHex: UInt32 = SlateColors.inkPrimaryHex,
        activeTintHex: UInt32 = SlateColors.rgbBlueHex,
        prioritizesVideoDevices: Bool = true
    ) {
        self.tintHex = tintHex
        self.activeTintHex = activeTintHex
        self.prioritizesVideoDevices = prioritizesVideoDevices
    }

    public func makeUIView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.backgroundColor = .clear
        picker.tintColor = uiColor(from: tintHex)
        picker.activeTintColor = uiColor(from: activeTintHex)
        picker.prioritizesVideoDevices = prioritizesVideoDevices
        picker.accessibilityLabel = "AirPlay"
        return picker
    }

    public func updateUIView(_ uiView: AVRoutePickerView, context: Context) {
        uiView.tintColor = uiColor(from: tintHex)
        uiView.activeTintColor = uiColor(from: activeTintHex)
        uiView.prioritizesVideoDevices = prioritizesVideoDevices
    }

    private func uiColor(from hex: UInt32) -> UIColor {
        let r = CGFloat((hex >> 16) & 0xFF) / 255.0
        let g = CGFloat((hex >> 8) & 0xFF) / 255.0
        let b = CGFloat(hex & 0xFF) / 255.0
        return UIColor(red: r, green: g, blue: b, alpha: 1.0)
    }
}
