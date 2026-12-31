import SwiftUI

/// Tracks failed PIN attempts and lockout timestamps per profile ID across overlay dismissals.
@MainActor
private enum PinLockoutStore {
    static let maxAttempts = 5
    static let lockoutDuration: TimeInterval = 30

    private static var failedAttempts: [Int64: Int] = [:]
    private static var lockedUntil: [Int64: Date] = [:]

    static func remainingLockSeconds(for profileId: Int64) -> Int {
        guard let expiry = lockedUntil[profileId] else { return 0 }
        let remaining = expiry.timeIntervalSinceNow
        if remaining <= 0 {
            lockedUntil[profileId] = nil
            failedAttempts[profileId] = 0
            return 0
        }
        return Int(ceil(remaining))
    }

    @discardableResult
    static func recordFailure(for profileId: Int64) -> (isLocked: Bool, remainingAttempts: Int) {
        let next = (failedAttempts[profileId] ?? 0) + 1
        failedAttempts[profileId] = next
        if next >= maxAttempts {
            lockedUntil[profileId] = Date().addingTimeInterval(lockoutDuration)
            return (true, 0)
        }
        return (false, max(0, maxAttempts - next))
    }

    static func reset(for profileId: Int64) {
        failedAttempts[profileId] = 0
        lockedUntil[profileId] = nil
    }
}

public struct PinPadScreenView: View {
    private enum Mode {
        case unlock(SwiftProfile)
        case capture(title: String, subtitle: String, onSubmit: (String) -> Void, onDismiss: () -> Void)
    }

    private static let pinLength = 4

    private let mode: Mode

    @Environment(SlateStore.self) private var store
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var digits: String = ""
    @State private var errorMessage: String?
    @State private var shakeOffset: CGFloat = 0
    @State private var lockoutSeconds: Int = 0
    @State private var countdownTask: Task<Void, Never>?

    /// Unlock an existing PIN-protected profile.
    public init(profile: SwiftProfile) {
        self.mode = .unlock(profile)
    }

    /// Capture a new 4-digit PIN (used by Create/Edit Profile sheets).
    public init(
        title: String,
        subtitle: String = "Four digits",
        onSubmitPin: @escaping (String) -> Void,
        onDismiss: @escaping () -> Void
    ) {
        self.mode = .capture(title: title, subtitle: subtitle, onSubmit: onSubmitPin, onDismiss: onDismiss)
    }

    private var headingTitle: String {
        switch mode {
        case .unlock(let profile): return "ENTER PIN FOR \(profile.name.uppercased())"
        case .capture(let title, _, _, _): return title.uppercased()
        }
    }

    private var subtitleText: String {
        switch mode {
        case .unlock: return "Four digits"
        case .capture(_, let subtitle, _, _): return subtitle
        }
    }

    private var targetProfile: SwiftProfile? {
        if case .unlock(let profile) = mode { return profile }
        return nil
    }

    public var body: some View {
        GeometryReader { proxy in
            let sideBySide = proxy.size.height < 560 && proxy.size.width > proxy.size.height

            ZStack(alignment: .topLeading) {
                SlateColors.canvas.ignoresSafeArea()

                if sideBySide {
                    HStack(spacing: SlateSpace.s36) {
                        headerSection
                            .frame(maxWidth: 320)
                        keypadSection
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .padding(.horizontal, SlateSpace.s36)
                } else {
                    ScrollView(.vertical, showsIndicators: false) {
                        VStack(spacing: SlateSpace.s24) {
                            Spacer(minLength: SlateSpace.s32)
                            headerSection
                            keypadSection
                            Spacer(minLength: SlateSpace.s24)
                        }
                        .frame(maxWidth: .infinity, minHeight: proxy.size.height)
                        .padding(.horizontal, SlateSpace.s24)
                    }
                }

                TouchIconButton(
                    systemImage: "xmark",
                    accessibilityLabel: "Cancel",
                    action: dismiss
                )
                .padding(SlateSpace.s8)
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onAppear {
            syncLockoutTimer()
        }
        .onDisappear {
            countdownTask?.cancel()
            countdownTask = nil
        }
    }

    // MARK: - Subviews

    private var headerSection: some View {
        VStack(spacing: SlateSpace.s12) {
            Text(headingTitle)
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)

            Text(subtitleText)
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)

            HStack(spacing: SlateSpace.s24) {
                ForEach(0..<Self.pinLength, id: \.self) { index in
                    if index < digits.count {
                        Circle()
                            .fill(SlateColors.inkPrimary)
                            .frame(width: 16, height: 16)
                    } else {
                        Circle()
                            .stroke(SlateColors.inkMuted, lineWidth: 2)
                            .frame(width: 16, height: 16)
                    }
                }
            }
            .padding(.top, SlateSpace.s12)
            .offset(x: shakeOffset)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(digits.count) of \(Self.pinLength) digits entered")

            ZStack {
                if lockoutSeconds > 0 {
                    Text("Too many tries. Wait \(formatCountdown(lockoutSeconds)).")
                        .font(SlateFont.body)
                        .foregroundStyle(SlateColors.stateLive)
                        .multilineTextAlignment(.center)
                } else if let errorMessage, !errorMessage.isEmpty {
                    Text(errorMessage)
                        .font(SlateFont.body)
                        .foregroundStyle(SlateColors.stateLive)
                        .multilineTextAlignment(.center)
                }
            }
            .frame(minHeight: 44)
        }
    }

    private var keypadSection: some View {
        let rows: [[Character]] = [
            ["1", "2", "3"],
            ["4", "5", "6"],
            ["7", "8", "9"],
            [" ", "0", "<"],
        ]

        return VStack(spacing: SlateSpace.s8) {
            ForEach(rows.indices, id: \.self) { rowIndex in
                HStack(spacing: SlateSpace.s16) {
                    ForEach(rows[rowIndex].indices, id: \.self) { colIndex in
                        let key = rows[rowIndex][colIndex]
                        switch key {
                        case " ":
                            Color.clear
                                .frame(width: 72, height: 64)
                        case "<":
                            Button(action: backspace) {
                                Image(systemName: "delete.left")
                                    .font(.system(size: 22, weight: .medium))
                                    .foregroundStyle(SlateColors.inkPrimary)
                                    .frame(width: 72, height: 64)
                                    .contentShape(Circle())
                            }
                            .buttonStyle(SlatePressButtonStyle())
                            .accessibilityLabel("Delete")
                        default:
                            Button {
                                pressDigit(key)
                            } label: {
                                Text(String(key))
                                    .font(SlateFont.pageTitle)
                                    .foregroundStyle(lockoutSeconds > 0 ? SlateColors.inkMuted : SlateColors.inkPrimary)
                                    .frame(width: 72, height: 64)
                                    .contentShape(Circle())
                            }
                            .buttonStyle(SlatePressButtonStyle())
                            .disabled(lockoutSeconds > 0)
                            .accessibilityLabel(String(key))
                        }
                    }
                }
            }
        }
    }

    // MARK: - Actions

    private func pressDigit(_ digit: Character) {
        guard lockoutSeconds == 0, digits.count < Self.pinLength else { return }
        errorMessage = nil
        digits.append(digit)
        if digits.count == Self.pinLength {
            submit(digits)
        }
    }

    private func backspace() {
        guard !digits.isEmpty else { return }
        digits.removeLast()
    }

    private func submit(_ entered: String) {
        switch mode {
        case .capture(_, _, let onSubmit, _):
            digits = ""
            onSubmit(entered)

        case .unlock(let profile):
            if store.verifyPin(entered, for: profile) {
                PinLockoutStore.reset(for: profile.id)
                digits = ""
                Task {
                    await store.selectProfile(profile)
                    store.dismissOverlay()
                }
            } else {
                let result = PinLockoutStore.recordFailure(for: profile.id)
                digits = ""
                if result.isLocked {
                    errorMessage = nil
                    syncLockoutTimer()
                } else {
                    errorMessage = "Wrong PIN. \(result.remainingAttempts) \(result.remainingAttempts == 1 ? "try" : "tries") left."
                }
                triggerShake()
            }
        }
    }

    private func dismiss() {
        switch mode {
        case .unlock:
            store.dismissOverlay()
        case .capture(_, _, _, let onDismiss):
            onDismiss()
        }
    }

    private func triggerShake() {
        guard !reduceMotion else { return }
        Task { @MainActor in
            let offsets: [CGFloat] = [-12, 12, -8, 8, 0]
            for target in offsets {
                withAnimation(.easeInOut(duration: 0.04)) {
                    shakeOffset = target
                }
                try? await Task.sleep(for: .milliseconds(40))
            }
        }
    }

    private func syncLockoutTimer() {
        guard let profile = targetProfile else { return }
        countdownTask?.cancel()
        let initial = PinLockoutStore.remainingLockSeconds(for: profile.id)
        lockoutSeconds = initial
        guard initial > 0 else { return }

        countdownTask = Task { @MainActor in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(250))
                let remaining = PinLockoutStore.remainingLockSeconds(for: profile.id)
                lockoutSeconds = remaining
                if remaining <= 0 {
                    break
                }
            }
        }
    }

    private func formatCountdown(_ seconds: Int) -> String {
        let m = seconds / 60
        let s = seconds % 60
        return m > 0 ? String(format: "%d:%02d", m, s) : "\(s)s"
    }
}
