import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

private enum LinkPhase {
    case starting
    case waiting(SwiftDeviceLinkSession)
    case linked
    case expired
    case failed(String)
}

public struct LinkDeviceScreenView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var phase: LinkPhase = .starting
    @State private var linkTask: Task<Void, Never>?
    @State private var openBrowserFailed: Bool = false

    public init() {}

    private var device: String {
        deviceWord(isTablet: formFactor.isTablet)
    }

    public var body: some View {
        ZStack(alignment: .top) {
            SlateColors.canvas.ignoresSafeArea()

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: SlateSpace.s16) {
                    Spacer(minLength: SlateSpace.s24)

                    phaseContent

                    Spacer(minLength: SlateSpace.s24)
                }
                .frame(maxWidth: 480)
                .padding(.horizontal, SlateSpace.s20)
                .padding(.vertical, SlateSpace.s32)
                .frame(maxWidth: .infinity)
            }

            SlateRgbBar(height: 5)
                .ignoresSafeArea(edges: .horizontal)

            HStack {
                Spacer()
                TouchIconButton(
                    systemImage: "xmark",
                    accessibilityLabel: "Close",
                    action: cancelAndDismiss
                )
            }
            .padding(.top, SlateSpace.s12)
            .padding(.trailing, SlateSpace.s8)
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onAppear {
            startLinkingFlow()
        }
        .onDisappear {
            linkTask?.cancel()
            linkTask = nil
        }
    }

    @ViewBuilder
    private var phaseContent: some View {
        switch phase {
        case .starting:
            SlateSpinner(size: 36)
            Text("CONNECTING")
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
            Text("Starting a secure link for this \(device)…")
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)
            TouchSecondaryButton("Cancel", action: cancelAndDismiss)

        case .waiting(let session):
            Text("LINK THIS \(device.uppercased())")
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)

            Text("Approve this \(device) in your browser to sync playlists, profiles, history, and favorites.")
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)

            VStack(spacing: SlateSpace.s6) {
                Text("The page should show this number")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkMuted)

                Text(formattedCheckNumber(session.checkNumber))
                    .font(SlateFont.hero)
                    .foregroundStyle(SlateColors.inkPrimary)
                    .accessibilityLabel("Check number \(session.checkNumber)")

                Text("Code: \(formattedCode(session.displayCode.isEmpty ? session.code : session.displayCode))")
                    .font(SlateFont.rowTitle)
                    .foregroundStyle(SlateColors.inkSecondary)
            }
            .padding(.vertical, SlateSpace.s12)
            .padding(.horizontal, SlateSpace.s20)
            .frame(maxWidth: .infinity)
            .background(
                RoundedRectangle(cornerRadius: SlateRadius.md)
                    .fill(SlateColors.cardElevated)
            )

            TouchPrimaryButton(
                "Open approval page",
                systemImage: "arrow.up.right.square",
                fullWidth: true,
                action: { openApprovalURL(session.qrContent) }
            )

            if openBrowserFailed {
                Text("Could not open Safari. Use the address below on another device.")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.stateLive)
                    .multilineTextAlignment(.center)
            }

            Text("Asked for a key? Point your camera at the code a linked device shows under Add another device, then open this page again.")
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)

            let cleanTypedUrl = stripFragment(from: session.typedUrl)
            if !cleanTypedUrl.isEmpty {
                Text("Or go to \(cleanTypedUrl) on any device and enter \(formattedCode(session.code)).")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkMuted)
                    .multilineTextAlignment(.center)
            }

            HStack(spacing: SlateSpace.s10) {
                SlateSpinner(size: 18)
                Text("Waiting for approval…")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkMuted)
            }
            .padding(.top, SlateSpace.s4)

            TouchSecondaryButton("Cancel", action: cancelAndDismiss)

        case .linked:
            SlateRgbMark(size: 48)
            Text("THIS \(device.uppercased()) IS LINKED")
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)

            if !store.emailHint.isEmpty {
                Text("Signed in as \(store.emailHint).")
                    .font(SlateFont.body)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .multilineTextAlignment(.center)
            } else {
                Text("Your SLATE account is connected on this \(device).")
                    .font(SlateFont.body)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .multilineTextAlignment(.center)
            }

            TouchPrimaryButton(
                "Done",
                fullWidth: true,
                action: { store.dismissOverlay() }
            )

        case .expired:
            Text("CODE EXPIRED")
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)

            Text("This link code timed out before it was approved. Start a new one to try again.")
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)

            TouchPrimaryButton("Try again", fullWidth: true, action: startLinkingFlow)
            TouchSecondaryButton("Cancel", action: cancelAndDismiss)

        case .failed(let message):
            Text("COULD NOT LINK")
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)

            Text(message)
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)

            TouchPrimaryButton("Try again", fullWidth: true, action: startLinkingFlow)
            TouchSecondaryButton("Cancel", action: cancelAndDismiss)
        }
    }

    // MARK: - Linking Lifecycle

    private func startLinkingFlow() {
        linkTask?.cancel()
        openBrowserFailed = false
        phase = .starting

        let (name, model) = Self.currentDeviceIdentity()

        linkTask = Task { @MainActor in
            guard let session = await store.startDeviceLink(deviceName: name, deviceModel: model) else {
                if !Task.isCancelled {
                    phase = .failed("Could not reach the SLATE sync service. Check your connection and try again.")
                }
                return
            }
            guard !Task.isCancelled else { return }
            phase = .waiting(session)

            let intervalMs = max(session.intervalMs, 2_000)
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(intervalMs))
                guard !Task.isCancelled else { return }

                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                if session.expiresAtMs > 0 && nowMs >= session.expiresAtMs {
                    phase = .expired
                    return
                }

                let poll = await store.pollDeviceLink(session: session)
                switch poll.status.lowercased() {
                case "approved":
                    phase = .linked
                    return
                case "expired":
                    phase = .expired
                    return
                case "denied", "error":
                    let msg = poll.error.isEmpty ? "The link request was declined." : poll.error
                    phase = .failed(msg)
                    return
                default:
                    continue
                }
            }
        }
    }

    private func cancelAndDismiss() {
        linkTask?.cancel()
        linkTask = nil
        store.dismissOverlay()
    }

    private func openApprovalURL(_ raw: String) {
        guard let url = URL(string: raw), !raw.isEmpty else {
            openBrowserFailed = true
            return
        }
        #if canImport(UIKit)
        UIApplication.shared.open(url, options: [:]) { success in
            Task { @MainActor in
                openBrowserFailed = !success
            }
        }
        #else
        openBrowserFailed = true
        #endif
    }

    // MARK: - Formatting Helpers

    private func formattedCheckNumber(_ raw: String) -> String {
        let digits = raw.filter(\.isNumber)
        if digits.count == 6 {
            let split = digits.index(digits.startIndex, offsetBy: 3)
            return "\(digits[..<split]) \(digits[split...])"
        }
        return raw.isEmpty ? "—" : raw
    }

    private func formattedCode(_ raw: String) -> String {
        let cleaned = raw.uppercased().filter { $0.isLetter || $0.isNumber }
        if cleaned.count == 8 {
            let split = cleaned.index(cleaned.startIndex, offsetBy: 4)
            return "\(cleaned[..<split])-\(cleaned[split...])"
        }
        return raw.isEmpty ? "—" : raw.uppercased()
    }

    private func stripFragment(from urlString: String) -> String {
        guard let hashIndex = urlString.firstIndex(of: "#") else {
            return urlString
        }
        return String(urlString[..<hashIndex])
    }

    private static func currentDeviceIdentity() -> (name: String, model: String) {
        #if canImport(UIKit)
        let device = UIDevice.current
        return (device.name, device.model)
        #else
        return ("Apple Device", "iOS")
        #endif
    }
}

// MARK: - Add Another Device QR Sheet

/// Shows a 264pt QR code on a bone-white `#F4F2EC` plate carrying the household link key.
/// Security rule: the secret URL is ONLY rendered as a QR bitmap — never shown as text, copied, shared, or logged.
public struct AddAnotherDeviceSheet: View {
    public let onClose: () -> Void

    @Environment(\.touchFormFactor) private var formFactor
    @State private var qrImage: Image?

    public init(onClose: @escaping () -> Void) {
        self.onClose = onClose
    }

    private var device: String {
        deviceWord(isTablet: formFactor.isTablet)
    }

    public var body: some View {
        ZStack(alignment: .top) {
            SlateColors.canvas.ignoresSafeArea()

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: SlateSpace.s16) {
                    Spacer(minLength: SlateSpace.s24)

                    Text("ADD ANOTHER DEVICE")
                        .font(SlateFont.pageTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .multilineTextAlignment(.center)
                        .accessibilityAddTraits(.isHeader)

                    if let qrImage {
                        ZStack {
                            SlateColors.inkPrimary
                            qrImage
                                .interpolation(.none)
                                .resizable()
                                .scaledToFit()
                                .padding(SlateSpace.s14)
                        }
                        .frame(width: 264, height: 264)
                        .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))
                        .accessibilityLabel("QR code that adds another device to your account")

                        Text("New phone or tablet: choose Link on it, then point its camera at this code. New TV: scan the code the TV shows with this \(device)'s camera.")
                            .font(SlateFont.body)
                            .foregroundStyle(SlateColors.inkSecondary)
                            .multilineTextAlignment(.center)

                        Text("Anyone who scans this code can reach your account. Only show it to your household.")
                            .font(SlateFont.meta)
                            .foregroundStyle(SlateColors.inkMuted)
                            .multilineTextAlignment(.center)
                    } else {
                        Text("Link this \(device) first to generate an invite code.")
                            .font(SlateFont.body)
                            .foregroundStyle(SlateColors.inkSecondary)
                            .multilineTextAlignment(.center)
                    }

                    TouchPrimaryButton("Done", fullWidth: true, action: onClose)
                        .padding(.top, SlateSpace.s8)

                    Spacer(minLength: SlateSpace.s24)
                }
                .frame(maxWidth: 480)
                .padding(.horizontal, SlateSpace.s20)
                .padding(.vertical, SlateSpace.s32)
                .frame(maxWidth: .infinity)
            }

            SlateRgbBar(height: 5)
                .ignoresSafeArea(edges: .horizontal)
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onAppear(perform: loadQrCode)
    }

    private func loadQrCode() {
        guard let secret = KeychainStore.shared.string(forKey: KeychainStore.Key.householdSecret),
              !secret.isEmpty else {
            qrImage = nil
            return
        }
        let payload = "https://account.getslate.fyi/link#h=\(secret)"
        qrImage = Self.generateQrImage(from: payload)
    }

    private static func generateQrImage(from string: String) -> Image? {
        let context = CIContext()
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = "M"

        guard let outputImage = filter.outputImage else { return nil }
        let scaled = outputImage.transformed(by: CGAffineTransform(scaleX: 12, y: 12))
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }

        #if canImport(UIKit)
        return Image(uiImage: UIImage(cgImage: cgImage))
        #else
        return nil
        #endif
    }
}
