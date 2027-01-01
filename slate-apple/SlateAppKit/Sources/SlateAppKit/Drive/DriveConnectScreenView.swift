import SwiftUI
import UIKit

/// Connects Google Drive with Google's limited-input device flow: copy the code, then open Google's page.
struct DriveConnectScreenView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.openURL) private var openURL

    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s16) {
            Text("Connect Google Drive")
                .font(SlateFont.section)
                .foregroundStyle(SlateColors.inkPrimary)

            switch store.drive.connectStep {
            case .none:
                EmptyView()
            case .starting:
                text("Getting a code from Google…")
                SlateSpinner(size: 32)
            case let .waiting(code, url):
                let shortURL = url.replacingOccurrences(of: "https://", with: "")
                text("Copy this code, then paste it at \(shortURL).")
                Text(code)
                    .font(SlateFont.section.monospacedDigit())
                    .foregroundStyle(SlateColors.inkPrimary)
                    .textSelection(.enabled)
                    .accessibilityIdentifier("driveUserCode")
                TouchPrimaryButton("Copy code and open browser", systemImage: "safari", fullWidth: true) {
                    UIPasteboard.general.string = code
                    copied = true
                    if let target = URL(string: url) { openURL(target) }
                }
                if copied { quiet("Code copied. Paste it in your browser.") }
                quiet("SLATE only sees recordings it creates (drive.file permission).")
            case .expired:
                text("That code expired before it was entered.")
                retry
            case .denied:
                text("Google Drive access was declined.")
                retry
            case let .failed(message):
                text(message)
                retry
            case let .connected(email):
                text(email.isEmpty
                    ? "Google Drive is connected. Your other devices on this SLATE account will connect automatically."
                    : "Connected to \(email). Your other devices on this SLATE account will connect automatically.")
                TouchPrimaryButton("Done", fullWidth: true) { store.drive.closeConnect() }
            }

            if case .connected = store.drive.connectStep {} else {
                TouchSecondaryButton("Cancel", fullWidth: true) { store.drive.closeConnect() }
            }

            Spacer()
        }
        .frame(maxWidth: 520)
        .padding(SlateSpace.s24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var retry: some View {
        TouchPrimaryButton("Try again", fullWidth: true) {
            copied = false
            store.drive.startConnect()
        }
    }

    private func text(_ value: String) -> some View {
        Text(value)
            .font(SlateFont.meta)
            .foregroundStyle(SlateColors.inkPrimary)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func quiet(_ value: String) -> some View {
        Text(value)
            .font(SlateFont.caption)
            .foregroundStyle(SlateColors.inkMuted)
            .fixedSize(horizontal: false, vertical: true)
    }
}
