import Foundation

/// Minimal Keychain sarmalayici (Data tabanli). Sadece bu cihazda, ilk kilit acilisindan sonra erisilebilir.
enum Keychain {
    private static let service = "com.example.smsreceive"

    private static func base(_ account: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }

    static func set(_ data: Data, _ account: String) {
        delete(account)
        var q = base(account)
        q[kSecValueData as String] = data
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(q as CFDictionary, nil)
    }

    static func data(_ account: String) -> Data? {
        var q = base(account)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess else { return nil }
        return out as? Data
    }

    static func delete(_ account: String) {
        SecItemDelete(base(account) as CFDictionary)
    }
}

/// Eslesme kaydi. Kaldirildiginda kimlik anahtarlari da silinir (yeni kimlik olussun).
enum PairingStore {
    static func load() -> PairedInfo? {
        guard let d = Keychain.data("paired") else { return nil }
        return try? JSONDecoder().decode(PairedInfo.self, from: d)
    }

    static func save(_ info: PairedInfo) {
        guard let d = try? JSONEncoder().encode(info) else { return }
        Keychain.set(d, "paired")
    }

    static func clear() {
        Keychain.delete("paired")
        Keychain.delete("id.dh")
        Keychain.delete("id.sig")
    }
}
