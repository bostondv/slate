import Foundation
import Observation
import StoreKit

// MARK: - StoreKit 2 Product Identifiers

public enum SlatePremiumProduct: String, CaseIterable, Identifiable, Sendable {
    case monthly = "fyi.getslate.premium.monthly"
    case yearly = "fyi.getslate.premium.yearly"
    case lifetime = "fyi.getslate.premium.lifetime"

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .monthly: return "Monthly"
        case .yearly: return "Yearly"
        case .lifetime: return "Lifetime"
        }
    }

    public var fallbackPriceLabel: String {
        switch self {
        case .monthly: return "$4.99/mo"
        case .yearly: return "$39.99/yr"
        case .lifetime: return "$79.99 once"
        }
    }

    public var subtitle: String {
        switch self {
        case .monthly: return "Billed monthly. Cancel anytime."
        case .yearly: return "14-day free trial · Best value"
        case .lifetime: return "One-time purchase. Yours forever."
        }
    }

    public var badge: String? {
        switch self {
        case .yearly: return "Save 33%"
        case .monthly, .lifetime: return nil
        }
    }

    public var actionVerb: String {
        switch self {
        case .monthly, .yearly: return "Subscribe"
        case .lifetime: return "Purchase"
        }
    }

    public static let allIDs: [String] = allCases.map(\.rawValue)
}

// MARK: - StoreKit 2 Manager

/// Manages StoreKit 2 product loading, purchases, transaction updates, and entitlement restoration.
/// Strictly Apple App Store compliant (no outbound web checkout URLs).
@MainActor
@Observable
public final class StoreKitManager {
    public static let productIDs: [String] = SlatePremiumProduct.allIDs

    public private(set) var products: [Product] = []
    public private(set) var purchasedProductIDs: Set<String> = []
    public private(set) var activeExpirationDate: Date?
    public private(set) var isLoadingProducts: Bool = false
    public private(set) var isPurchasing: Bool = false
    public private(set) var isRestoring: Bool = false
    public private(set) var hasLoadedProducts: Bool = false
    public var statusMessage: String?
    public var errorMessage: String?

    @ObservationIgnored
    nonisolated(unsafe) private var updatesTask: Task<Void, Never>?

    public var hasActiveEntitlement: Bool {
        !purchasedProductIDs.isEmpty
    }

    public init() {}

    deinit {
        updatesTask?.cancel()
    }

    /// Starts observing `Transaction.updates` and refreshes current entitlements.
    public func startObserving(store: SlateStore) {
        if updatesTask == nil {
            updatesTask = Task { [weak self, weak store] in
                for await result in Transaction.updates {
                    guard let self, !Task.isCancelled else { break }
                    await self.handle(verificationResult: result, store: store)
                }
            }
        }
        Task { [weak self, weak store] in
            guard let self else { return }
            await self.refreshEntitlements(store: store)
            if !self.hasLoadedProducts {
                await self.loadProducts()
            }
        }
    }

    public func stopObserving() {
        updatesTask?.cancel()
        updatesTask = nil
    }

    public func product(for plan: SlatePremiumProduct) -> Product? {
        products.first { $0.id == plan.rawValue }
    }

    public func displayPrice(for plan: SlatePremiumProduct) -> String {
        guard let product = product(for: plan) else {
            return plan.fallbackPriceLabel
        }
        switch plan {
        case .monthly:
            return "\(product.displayPrice)/mo"
        case .yearly:
            return "\(product.displayPrice)/yr"
        case .lifetime:
            return "\(product.displayPrice) once"
        }
    }

    public func subtitle(for plan: SlatePremiumProduct) -> String {
        guard plan == .yearly,
              let product = product(for: plan),
              let intro = product.subscription?.introductoryOffer,
              intro.paymentMode == .freeTrial else {
            return plan.subtitle
        }
        let trialText = formatTrialPeriod(intro.period)
        return "\(trialText) free trial · Best value"
    }

    public func loadProducts() async {
        guard !isLoadingProducts else { return }
        isLoadingProducts = true
        errorMessage = nil
        defer {
            isLoadingProducts = false
            hasLoadedProducts = true
        }

        do {
            let loaded = try await Product.products(for: Self.productIDs)
            let order = Dictionary(uniqueKeysWithValues: Self.productIDs.enumerated().map { ($0.element, $0.offset) })
            products = loaded.sorted { (order[$0.id] ?? 99) < (order[$1.id] ?? 99) }
        } catch {
            errorMessage = "Could not load App Store plans right now. Showing standard pricing."
        }
    }

    @discardableResult
    public func purchase(_ plan: SlatePremiumProduct, store: SlateStore) async -> Bool {
        guard !isPurchasing else { return false }
        isPurchasing = true
        errorMessage = nil
        statusMessage = nil
        defer { isPurchasing = false }

        var targetProduct = product(for: plan)
        if targetProduct == nil {
            await loadProducts()
            targetProduct = product(for: plan)
        }

        guard let targetProduct else {
            errorMessage = "This plan isn't available from the App Store right now. Try again shortly."
            return false
        }

        do {
            let result = try await targetProduct.purchase()
            switch result {
            case .success(let verification):
                let verified = await handle(verificationResult: verification, store: store)
                if verified {
                    statusMessage = "SLATE Premium is active on this device."
                }
                return verified

            case .pending:
                statusMessage = "Purchase is pending approval."
                return false

            case .userCancelled:
                return false

            @unknown default:
                return false
            }
        } catch {
            errorMessage = "Purchase could not be completed. Please try again."
            return false
        }
    }

    public func restorePurchases(store: SlateStore) async {
        guard !isRestoring else { return }
        isRestoring = true
        errorMessage = nil
        statusMessage = nil
        defer { isRestoring = false }

        do {
            try await AppStore.sync()
            await refreshEntitlements(store: store)
            if hasActiveEntitlement {
                statusMessage = "Purchases restored."
            } else {
                statusMessage = "No active App Store purchases found for this Apple Account."
            }
        } catch {
            errorMessage = "Could not restore purchases. Check your connection and try again."
        }
    }

    public func refreshEntitlements(store: SlateStore?) async {
        var activeIDs: Set<String> = []
        var latestExpiration: Date?
        let productSet = Set(Self.productIDs)

        for await result in Transaction.currentEntitlements {
            guard case .verified(let transaction) = result else { continue }
            guard productSet.contains(transaction.productID) else { continue }
            guard transaction.revocationDate == nil else { continue }

            if let expiration = transaction.expirationDate, expiration < Date() {
                continue
            }

            activeIDs.insert(transaction.productID)
            if let expiration = transaction.expirationDate {
                if latestExpiration == nil || expiration > latestExpiration! {
                    latestExpiration = expiration
                }
            }
        }

        purchasedProductIDs = activeIDs
        activeExpirationDate = latestExpiration

        if let store {
            let primaryID = activeIDs.sorted().first
            store.applyLocalStoreKitPremium(
                active: !activeIDs.isEmpty,
                productId: primaryID,
                expirationDate: latestExpiration
            )
        }
    }

    @discardableResult
    private func handle(
        verificationResult: VerificationResult<Transaction>,
        store: SlateStore?
    ) async -> Bool {
        switch verificationResult {
        case .verified(let transaction):
            await transaction.finish()
            await refreshEntitlements(store: store)
            return Self.productIDs.contains(transaction.productID) && transaction.revocationDate == nil

        case .unverified:
            errorMessage = "App Store could not verify this purchase."
            return false
        }
    }

    private func formatTrialPeriod(_ period: Product.SubscriptionPeriod) -> String {
        switch period.unit {
        case .day:
            return period.value == 1 ? "1-day" : "\(period.value)-day"
        case .week:
            return period.value == 1 ? "7-day" : "\(period.value)-week"
        case .month:
            return period.value == 1 ? "1-month" : "\(period.value)-month"
        case .year:
            return period.value == 1 ? "1-year" : "\(period.value)-year"
        @unknown default:
            return "Free"
        }
    }
}

// MARK: - SlateStore Local Entitlement Bridge

public extension SlateStore {
    /// Applies a locally verified StoreKit 2 entitlement without clobbering an active cloud entitlement.
    func applyLocalStoreKitPremium(
        active: Bool,
        productId: String? = nil,
        expirationDate: Date? = nil
    ) {
        if active {
            self.isPremium = true
        } else if self.entitlement?.premium != true {
            self.isPremium = false
        }
    }
}
