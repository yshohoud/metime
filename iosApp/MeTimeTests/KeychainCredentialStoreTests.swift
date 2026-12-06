@preconcurrency import MeTimeCore
import Foundation
import Security
import Testing
@testable import MeTime

/// Feature 005 T045 (research R5): credentials in the Keychain, per show, this device only.
@Suite(.serialized)
struct KeychainCredentialStoreTests {
    private let keychain = Keychain()
    private var store: KeychainCredentialStore { KeychainCredentialStore(keychain: keychain) }

    init() {
        _ = keychain.removeAll()
    }

    @Test
    func keepsReadsAndRemovesAShowsCredentials() throws {
        try store.put(showId: "show-1", host: "private.example.com", credentials: Credentials(username: "ana", password: "s3cret £"))
        let stored = try #require(try store.get(showId: "show-1"))
        #expect(stored.host == "private.example.com")
        #expect(stored.credentials.username == "ana")
        #expect(stored.credentials.password == "s3cret £")
        try store.remove(showId: "show-1")
        #expect(try store.get(showId: "show-1") == nil)
        // Removing what isn't there is fine.
        try store.remove(showId: "show-1")
    }

    @Test
    func twoShowsOnOneHostStayApart() throws {
        try store.put(showId: "a", host: "example.com", credentials: Credentials(username: "ana", password: "one"))
        try store.put(showId: "b", host: "example.com", credentials: Credentials(username: "ana", password: "two"))
        #expect(try store.get(showId: "a")?.credentials.password == "one")
        #expect(try store.get(showId: "b")?.credentials.password == "two")
        // Changing one replaces it.
        try store.put(showId: "a", host: "example.com", credentials: Credentials(username: "bo", password: "three"))
        #expect(try store.get(showId: "a")?.credentials.username == "bo")
        try store.removeAll()
        #expect(try store.get(showId: "a") == nil)
        #expect(try store.get(showId: "b") == nil)
    }

    @Test
    func itemsStayOnThisDevice() throws {
        try store.put(showId: "c", host: "example.com", credentials: Credentials(username: "ana", password: "x"))
        let search: [String: Any] = [
            kSecClass as String: kSecClassInternetPassword,
            kSecAttrSecurityDomain as String: "c",
            kSecReturnAttributes as String: true
        ]
        var found: CFTypeRef?
        #expect(SecItemCopyMatching(search as CFDictionary, &found) == errSecSuccess)
        let attributes = try #require(found as? [String: Any])
        #expect(attributes[kSecAttrAccessible as String] as? String == kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly as String)
        #expect((attributes[kSecAttrSynchronizable as String] as? Bool ?? false) == false)
        // The app's own group, never the App Group the Share Extension shares.
        let group = attributes[kSecAttrAccessGroup as String] as? String ?? ""
        #expect(!group.contains("group."), "access group: \(group)")
        try store.removeAll()
    }

    @Test
    func descriptionsNeverShowThePassword() throws {
        try store.put(showId: "d", host: "example.com", credentials: Credentials(username: "ana", password: "hunter2"))
        let stored = try #require(try store.get(showId: "d"))
        #expect(!String(describing: stored).contains("hunter2"))
        #expect(!String(describing: keychain.get(showId: "d")).contains("hunter2"))
        try store.removeAll()
    }
}
