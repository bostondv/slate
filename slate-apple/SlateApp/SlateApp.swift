import SlateAppKit
import SwiftUI

@main
struct SlateApp: App {
    init() {
        SlateFonts.registerFonts()
    }

    var body: some Scene {
        WindowGroup {
            SlateRootView()
        }
    }
}
