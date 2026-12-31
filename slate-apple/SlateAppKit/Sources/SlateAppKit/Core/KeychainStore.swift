import Foundation
import Security

/// Thread-safe Keychain wrapper for storing SLATE credentials and cloud sync secrets
/// under service `"fyi.getslate.ios"`.
public final class KeychainStore: Sendable {
    public static let defaultService = "fyi.getslate.ios"
    public static let shared = KeychainStore(service: defaultService)

    public enum Key {
        public static let deviceToken = "deviceToken"
        public static let deviceId = "deviceId"
        public static let householdSecret = "householdSecret"
        public static let entitlementJws = "entitlementJws"
        public static let emailHint = "emailHint"
        public static let lastSyncRev = "lastSyncRev"
    }

    public let service: String

    public init(service: String = KeychainStore.defaultService) {
        self.service = service
    }

    // MARK: - Data API

    @discardableResult
    public func setData(_ data: Data, forKey key: String) -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]

        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]

        let status = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if status == errSecSuccess {
            return true
        }
        if status == errSecItemNotFound {
            var addQuery = query
            addQuery[kSecValueData as String] = data
            addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            return SecItemAdd(addQuery as CFDictionary, nil) == errSecSuccess
        }
        return false
    }

    public func data(forKey key: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else {
            return nil
        }
        return data
    }

    @discardableResult
    public func delete(forKey key: String) -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]
        let status = SecItemDelete(query as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

    // MARK: - String API

    @discardableResult
    public func setString(_ value: String?, forKey key: String) -> Bool {
        guard let value else {
            return delete(forKey: key)
        }
        guard let data = value.data(using: .utf8) else {
            return false
        }
        return setData(data, forKey: key)
    }

    public func string(forKey key: String) -> String? {
        guard let data = data(forKey: key) else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    // MARK: - Clear

    public func clearAccountKeys() {
        delete(forKey: Key.deviceToken)
        delete(forKey: Key.deviceId)
        delete(forKey: Key.householdSecret)
        delete(forKey: Key.entitlementJws)
        delete(forKey: Key.emailHint)
        delete(forKey: Key.lastSyncRev)
    }
}
