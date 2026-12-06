@preconcurrency import MeTimeCore
import Foundation
import os
import Security

/// Shows' usernames and passwords in the Keychain (feature 005 T045, research R5): internet
/// passwords (server = the feed's host, account = the username), readable after the first unlock,
/// on this device only, in the app's own access group (the Share Extension can't see them).
/// Each is keyed by the show's id, kept in the security domain so two shows on one host stay apart.
/// Answers with statuses, never throws (see `KeychainAccess`); logs codes only (Constitution X).
final class Keychain: KeychainAccess, @unchecked Sendable {
    private static let log = Logger(subsystem: "com.shohoud.metime", category: "keychain")

    private func query(_ showId: String) -> [String: Any] {
        [kSecClass as String: kSecClassInternetPassword, kSecAttrSecurityDomain as String: showId]
    }

    /// Replaces in place: a failed write keeps the old item (US2 review).
    func put(showId: String, host: String, username: String, password: String) -> KeychainStatus {
        let fields: [String: Any] = [
            kSecAttrServer as String: host,
            kSecAttrAccount as String: username,
            kSecAttrProtocol as String: kSecAttrProtocolHTTPS,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecValueData as String: Data(password.utf8)
        ]
        for _ in 0..<2 {
            let updated = SecItemUpdate(query(showId) as CFDictionary, fields as CFDictionary)
            guard updated == errSecItemNotFound else { return status(updated, "put") }
            let added = SecItemAdd(query(showId).merging(fields) { $1 } as CFDictionary, nil)
            // Another put added it meanwhile: update that one.
            guard added == errSecDuplicateItem else { return status(added, "put") }
        }
        return .unavailable
    }

    func get(showId: String) -> KeychainEntry {
        var search = query(showId)
        search[kSecMatchLimit as String] = kSecMatchLimitOne
        search[kSecReturnAttributes as String] = true
        search[kSecReturnData as String] = true
        var found: CFTypeRef?
        let result = status(SecItemCopyMatching(search as CFDictionary, &found), "get")
        guard result == .ok else { return KeychainEntry(status: result, host: nil, username: nil, password: nil) }
        guard
            let attributes = found as? [String: Any],
            let host = attributes[kSecAttrServer as String] as? String,
            let username = attributes[kSecAttrAccount as String] as? String,
            let data = attributes[kSecValueData as String] as? Data,
            let password = String(data: data, encoding: .utf8)
        else {
            // A damaged item reads as none: the show asks for a sign-in again.
            return KeychainEntry(status: .notFound, host: nil, username: nil, password: nil)
        }
        return KeychainEntry(status: .ok, host: host, username: username, password: password)
    }

    func remove(showId: String) -> KeychainStatus {
        let result = status(SecItemDelete(query(showId) as CFDictionary), "remove")
        return result == .notFound ? .ok : result
    }

    /// Erase: every internet password the app has; it keeps no others.
    func removeAll() -> KeychainStatus {
        let all = [kSecClass as String: kSecClassInternetPassword] as CFDictionary
        let result = status(SecItemDelete(all), "removeAll")
        return result == .notFound ? .ok : result
    }

    /// Success and "no such item" are answers; anything else (locked before the first unlock, a
    /// missing entitlement) means the Keychain can't be used now.
    private func status(_ code: OSStatus, _ operation: StaticString) -> KeychainStatus {
        switch code {
        case errSecSuccess: return .ok
        case errSecItemNotFound: return .notFound
        default:
            Self.log.error("Keychain \(operation, privacy: .public) failed: \(code, privacy: .public)")
            return .unavailable
        }
    }
}
