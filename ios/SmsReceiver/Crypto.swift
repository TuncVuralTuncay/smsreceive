import Foundation
import CryptoKit
import CommonCrypto

/// Android ile ayni format: base64( nonce[12] || sifreli_veri || etiket[16] ), AES-256-GCM.
/// Anahtar: PBKDF2-HMAC-SHA256(parola, "smsreceive-v1", 100000, 32 bayt).
enum Crypto {
    static func deriveKey(_ passphrase: String) -> SymmetricKey {
        let salt = Array("smsreceive-v1".utf8)
        let pw = Array(passphrase.utf8)
        var out = [UInt8](repeating: 0, count: 32)
        _ = pw.withUnsafeBufferPointer { pwp in
            CCKeyDerivationPBKDF(
                CCPBKDFAlgorithm(kCCPBKDF2),
                UnsafeRawPointer(pwp.baseAddress!).assumingMemoryBound(to: Int8.self), pw.count,
                salt, salt.count,
                CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                100_000,
                &out, out.count)
        }
        return SymmetricKey(data: out)
    }

    static func decrypt(_ base64: String, key: SymmetricKey) throws -> Data {
        guard let data = Data(base64Encoded: base64.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            throw CocoaError(.coderInvalidValue)
        }
        let box = try AES.GCM.SealedBox(combined: data)
        return try AES.GCM.open(box, using: key)
    }
}

enum Keychain {
    static func set(_ value: String, for account: String) {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                kSecAttrAccount as String: account]
        SecItemDelete(q as CFDictionary)
        var add = q
        add[kSecValueData as String] = Data(value.utf8)
        SecItemAdd(add as CFDictionary, nil)
    }

    static func get(_ account: String) -> String? {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                kSecAttrAccount as String: account,
                                kSecReturnData as String: true,
                                kSecMatchLimit as String: kSecMatchLimitOne]
        var result: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &result) == errSecSuccess,
              let d = result as? Data else { return nil }
        return String(data: d, encoding: .utf8)
    }
}
