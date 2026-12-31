import SwiftUI

/// SLATE Premium paywall backed exclusively by StoreKit 2 In-App Purchases.
/// App Store Guideline 3.1.1 compliant: no outbound web checkout links, no Stripe links.
/// Scoped to iPhone & iPad (zero DVR/recording perks).
public struct PremiumScreenView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var storeKit = StoreKitManager()
    @State private var selectedPlan: SlatePremiumProduct = .yearly

    public init() {}

    private var device: String {
        deviceWord(isTablet: formFactor.isTablet)
    }

    public var body: some View {
        ZStack(alignment: .top) {
            SlateColors.canvas.ignoresSafeArea()

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: SlateSpace.s18) {
                    Spacer(minLength: SlateSpace.s24)

                    if store.isPremium {
                        alreadyPremiumContent
                    } else {
                        paywallContent
                    }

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
                    action: { store.dismissOverlay() }
                )
            }
            .padding(.top, SlateSpace.s12)
            .padding(.trailing, SlateSpace.s8)
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onAppear {
            storeKit.startObserving(store: store)
        }
    }

    // MARK: - Active Premium State

    private var alreadyPremiumContent: some View {
        VStack(spacing: SlateSpace.s16) {
            SlateRgbMark(size: 48)

            Text("YOU'RE ON SLATE PREMIUM")
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)

            Text("Offline downloads, unlimited playlists, up to 10 devices, and end-to-end encrypted sync are active on this \(device).")
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)

            if let expiration = storeKit.activeExpirationDate {
                Text("Renews \(expiration.formatted(date: .abbreviated, time: .omitted))")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkMuted)
            }

            TouchPrimaryButton(
                "Done",
                fullWidth: true,
                action: { store.dismissOverlay() }
            )
            .padding(.top, SlateSpace.s8)
        }
    }

    // MARK: - Paywall Content

    private var paywallContent: some View {
        VStack(spacing: SlateSpace.s16) {
            SlateRgbMark(size: 42)

            Text("SLATE PREMIUM")
                .font(SlateFont.pageTitle)
                .foregroundStyle(SlateColors.inkPrimary)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)

            Text("Keep every device in step and take your library offline.")
                .font(SlateFont.body)
                .foregroundStyle(SlateColors.inkSecondary)
                .multilineTextAlignment(.center)

            VStack(alignment: .leading, spacing: SlateSpace.s12) {
                perkRow(
                    title: "Cross-device encrypted sync",
                    detail: "Progress, profiles, favorites, and channel groups stay aligned everywhere."
                )
                perkRow(
                    title: "Unlimited playlists & up to 10 devices",
                    detail: "The free plan covers one device and one source."
                )
                perkRow(
                    title: "Offline downloads",
                    detail: "Save movies and episodes to watch on flights or without Wi-Fi."
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, SlateSpace.s4)

            if storeKit.isLoadingProducts && storeKit.products.isEmpty {
                HStack(spacing: SlateSpace.s10) {
                    SlateSpinner(size: 20)
                    Text("Loading App Store plans…")
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                }
                .padding(.vertical, SlateSpace.s4)
            }

            VStack(spacing: SlateSpace.s10) {
                ForEach(SlatePremiumProduct.allCases) { plan in
                    planCard(for: plan)
                }
            }

            if let errorMessage = storeKit.errorMessage, !errorMessage.isEmpty {
                Text(errorMessage)
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.stateLive)
                    .multilineTextAlignment(.center)
            } else if let statusMessage = storeKit.statusMessage, !statusMessage.isEmpty {
                Text(statusMessage)
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)
                    .multilineTextAlignment(.center)
            }

            TouchPrimaryButton(
                primaryButtonTitle,
                isEnabled: !storeKit.isPurchasing && !storeKit.isRestoring,
                fullWidth: true,
                action: {
                    Task {
                        let unlocked = await storeKit.purchase(selectedPlan, store: store)
                        if unlocked {
                            store.showToast("SLATE Premium unlocked")
                        }
                    }
                }
            )
            .padding(.top, SlateSpace.s4)

            TouchSecondaryButton(
                storeKit.isRestoring ? "Restoring…" : "Restore purchases",
                isEnabled: !storeKit.isPurchasing && !storeKit.isRestoring,
                fullWidth: true,
                action: {
                    Task {
                        await storeKit.restorePurchases(store: store)
                    }
                }
            )

            if !store.isLinked {
                TouchSecondaryButton(
                    "Already have Premium? Link this \(device)",
                    systemImage: "qrcode.viewfinder",
                    isEnabled: !storeKit.isPurchasing,
                    fullWidth: true,
                    action: { store.activeOverlay = .linkDevice }
                )
            }

            Text("Subscriptions renew automatically unless cancelled in your Apple Account settings. Nothing on your \(device) is ever deleted.")
                .font(SlateFont.caption)
                .foregroundStyle(SlateColors.inkMuted)
                .multilineTextAlignment(.center)
        }
    }

    private var primaryButtonTitle: String {
        if storeKit.isPurchasing {
            return "Completing purchase…"
        }
        return "\(selectedPlan.actionVerb) · \(storeKit.displayPrice(for: selectedPlan))"
    }

    private func perkRow(title: String, detail: String) -> some View {
        HStack(alignment: .top, spacing: SlateSpace.s10) {
            Rectangle()
                .fill(SlateColors.inkPrimary)
                .frame(width: 6, height: 6)
                .padding(.top, 6)

            VStack(alignment: .leading, spacing: SlateSpace.s2) {
                Text(title)
                    .font(SlateFont.rowTitle)
                    .foregroundStyle(SlateColors.inkPrimary)
                Text(detail)
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)
            }
        }
    }

    private func planCard(for plan: SlatePremiumProduct) -> some View {
        let isSelected = selectedPlan == plan
        let primaryInk = isSelected ? SlateColors.ctaPrimaryInk : SlateColors.inkPrimary
        let secondaryInk = isSelected ? SlateColors.ctaPrimaryInk.opacity(0.8) : SlateColors.inkSecondary
        let subtitleParts = [plan.badge, storeKit.subtitle(for: plan)].compactMap { $0 }.joined(separator: " · ")

        return Button {
            selectedPlan = plan
        } label: {
            VStack(alignment: .leading, spacing: SlateSpace.s4) {
                HStack(spacing: SlateSpace.s10) {
                    Text(plan.title)
                        .font(SlateFont.button)
                        .foregroundStyle(primaryInk)

                    Spacer(minLength: SlateSpace.s8)

                    Text(storeKit.displayPrice(for: plan))
                        .font(SlateFont.button)
                        .foregroundStyle(primaryInk)
                }

                Text(subtitleParts)
                    .font(SlateFont.meta)
                    .foregroundStyle(secondaryInk)
                    .multilineTextAlignment(.leading)
            }
            .padding(.horizontal, SlateSpace.s16)
            .padding(.vertical, SlateSpace.s14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: SlateRadius.md)
                    .fill(isSelected ? SlateColors.ctaPrimaryBg : SlateColors.cardElevated)
            )
            .contentShape(RoundedRectangle(cornerRadius: SlateRadius.md))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }
}
