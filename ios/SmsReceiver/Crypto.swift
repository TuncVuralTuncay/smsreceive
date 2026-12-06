import Foundation
import CryptoKit

/// Protokol hatalari. Android Protocol.kt ile birebir eslesir.
enum ProtoError: Error {
    case badSignature
    case badResponse
    case nonceMismatch
    case server(Int)

    var message: String {
        switch self {
        case .badSignature:
            return "Doğrulama hatası (imza). Eşleşme bozulmuş olabilir."
        case .badResponse:
            return "Geçersiz yanıt."
        case .nonceMismatch:
            return "Yanıt eşleşmiyor (tekrar saldırısı şüphesi)."
        case .server(let code):
            return code == 403
                ? "Android'de eşleşme sıfırlanmış. Yeniden eşleştir."
                : "Sunucu hatası (\(code))."
        }
    }
}

/// Eslesmis Android'in acik anahtarlari. Keychain'de saklanir.
struct PairedInfo: Codable {
    let aDh: Data      // Android DH (P-256, x963)
    let aSig: Data     // Android imza anahtari (P-256, x963)
    let fp: String     // parmak izi (QR'dan)
}

/// QR icerigi: "SMSRX1|A_dh|A_sig|token" (base64 alanlar)
struct PairingPayload {
    let aDh: Data
    let aSig: Data
    let token: Data

    init?(_ text: String) {
        let parts = text.split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        guard parts.count == 4, parts[0] == "SMSRX1",
              let dh = Data(base64Encoded: parts[1]), dh.count == 65,
              let sig = Data(base64Encoded: parts[2]), sig.count == 65,
              let tok = Data(base64Encoded: parts[3]), tok.count == 32,
              (try? P256.KeyAgreement.PublicKey(x963Representation: dh)) != nil,
              (try? P256.Signing.PublicKey(x963Representation: sig)) != nil
        else { return nil }
        aDh = dh
        aSig = sig
        token = tok
    }

    var fingerprint: String { Proto.fingerprint(dh: aDh, sig: aSig) }
}

/// iPhone'un kalici kimlik anahtarlari.
struct Identity {
    let dh: P256.KeyAgreement.PrivateKey
    let sig: P256.Signing.PrivateKey

    var dhPub: Data { dh.publicKey.x963Representation }
    var sigPub: Data { sig.publicKey.x963Representation }

    static func loadOrCreate() throws -> Identity {
        if let d = Keychain.data("id.dh"), let s = Keychain.data("id.sig") {
            return try Identity(
                dh: P256.KeyAgreement.PrivateKey(rawRepresentation: d),
                sig: P256.Signing.PrivateKey(rawRepresentation: s)
            )
        }
        let created = Identity(dh: P256.KeyAgreement.PrivateKey(), sig: P256.Signing.PrivateKey())
        Keychain.set(created.dh.rawRepresentation, "id.dh")
        Keychain.set(created.sig.rawRepresentation, "id.sig")
        return created
    }
}

/// Protokol sabitleri ve yardimcilar.
enum Proto {
    static let reqInfo = "smsrx/req/v1"
    static let respInfo = "smsrx/resp/v1"
    static let reqAAD = Data("smsrx-req".utf8)
    static let respAAD = Data("smsrx-resp".utf8)
    static let ackPrefix = Data("smsrx-ack".utf8)

    /// HKDF-SHA256, bos tuz, 32 bayt. Android Crypto.hkdf ile ayni.
    static func hkdf(_ secret: SharedSecret, info: String) -> SymmetricKey {
        secret.hkdfDerivedSymmetricKey(
            using: SHA256.self,
            salt: Data(),
            sharedInfo: Data(info.utf8),
            outputByteCount: 32
        )
    }

    /// SHA-256(dh || sig) ilk 8 bayt, hex. Android Crypto.fingerprint ile ayni.
    static func fingerprint(dh: Data, sig: Data) -> String {
        SHA256.hash(data: dh + sig).prefix(8).map { String(format: "%02x", $0) }.joined()
    }
}

/// Ag istemcisi: eslestirme ve periyodik senkron.
enum Client {
    private struct PairRequest: Codable {
        let idDh: String
        let idSig: String
        let proof: String
    }
    private struct AckResponse: Codable { let ack: String }
    private struct SyncRequest: Codable { let blob: String; let sig: String }
    private struct SyncResponse: Codable { let blob: String; let sig: String }
    private struct RequestPlain: Codable { let ts: Int64; let since: Int64; let n: String }
    private struct ResponsePlain: Codable { let n: String; let serverTime: Int64; let messages: [Sms] }

    private static func post<Req: Encodable, Res: Decodable>(
        _ host: String, _ path: String, _ body: Req, _ type: Res.Type
    ) async throws -> Res {
        guard let url = URL(string: "http://\(host):\(Discovery.port)\(path)") else {
            throw ProtoError.badResponse
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 5
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONEncoder().encode(body)

        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard code == 200 else { throw ProtoError.server(code) }
        return try JSONDecoder().decode(Res.self, from: data)
    }

    /// Tek seferlik eslestirme. Android'in imzali onayi (ack) dogrulanmadan kaydedilmez.
    static func pair(host: String, payload: PairingPayload, identity: Identity) async throws -> PairedInfo {
        let idDh = identity.dhPub
        let idSig = identity.sigPub
        let proof = HMAC<SHA256>.authenticationCode(
            for: idDh + idSig,
            using: SymmetricKey(data: payload.token)
        )
        let body = PairRequest(
            idDh: idDh.base64EncodedString(),
            idSig: idSig.base64EncodedString(),
            proof: Data(proof).base64EncodedString()
        )
        let res = try await post(host, "/pair", body, AckResponse.self)
        guard let ack = Data(base64Encoded: res.ack) else { throw ProtoError.badResponse }

        let aSigPub = try P256.Signing.PublicKey(x963Representation: payload.aSig)
        let sig = try P256.Signing.ECDSASignature(derRepresentation: ack)
        guard aSigPub.isValidSignature(sig, for: Proto.ackPrefix + idDh + idSig) else {
            throw ProtoError.badSignature
        }
        return PairedInfo(aDh: payload.aDh, aSig: payload.aSig, fp: payload.fingerprint)
    }

    /// Tek bir senkron sorgusu. Her sorguda yeni gecici anahtar kullanilir.
    static func sync(host: String, paired: PairedInfo, identity: Identity, since: Int64) async throws -> [Sms] {
        // 1) Istek: e_i ile ECDH(e_i, A_dh) -> k1
        let eph = P256.KeyAgreement.PrivateKey()
        let aDhPub = try P256.KeyAgreement.PublicKey(x963Representation: paired.aDh)
        let k1 = Proto.hkdf(try eph.sharedSecretFromKeyAgreement(with: aDhPub), info: Proto.reqInfo)

        var rnd = [UInt8](repeating: 0, count: 16)
        guard SecRandomCopyBytes(kSecRandomDefault, rnd.count, &rnd) == errSecSuccess else {
            throw ProtoError.badResponse
        }
        let nonce = Data(rnd).base64EncodedString()

        let plain = try JSONEncoder().encode(
            RequestPlain(ts: Int64(Date().timeIntervalSince1970), since: since, n: nonce)
        )
        let box = try AES.GCM.seal(plain, using: k1, authenticating: Proto.reqAAD)
        guard let combined = box.combined else { throw ProtoError.badResponse }
        let blob = eph.publicKey.x963Representation + combined
        let sig = try identity.sig.signature(for: blob).derRepresentation

        // 2) Yanit
        let res = try await post(
            host, "/sync",
            SyncRequest(blob: blob.base64EncodedString(), sig: sig.base64EncodedString()),
            SyncResponse.self
        )
        guard let rBlob = Data(base64Encoded: res.blob),
              let rSig = Data(base64Encoded: res.sig),
              rBlob.count > 65 + 28 else {
            throw ProtoError.badResponse
        }

        // 3) Android imzasini dogrula
        let aSigPub = try P256.Signing.PublicKey(x963Representation: paired.aSig)
        let signature = try P256.Signing.ECDSASignature(derRepresentation: rSig)
        guard aSigPub.isValidSignature(signature, for: rBlob) else {
            throw ProtoError.badSignature
        }

        // 4) Yanit anahtari: ECDH(I_dh, e_a) -> k2, sifreyi coz
        let aEph = try P256.KeyAgreement.PublicKey(x963Representation: Data(rBlob.prefix(65)))
        let k2 = Proto.hkdf(try identity.dh.sharedSecretFromKeyAgreement(with: aEph), info: Proto.respInfo)
        let respBox = try AES.GCM.SealedBox(combined: Data(rBlob.dropFirst(65)))
        let respPlain = try AES.GCM.open(respBox, using: k2, authenticating: Proto.respAAD)
        let payload = try JSONDecoder().decode(ResponsePlain.self, from: respPlain)

        // 5) Ayni nonce mu (eski bir yanit tekrar oynatilmis olabilir)
        guard payload.n == nonce else { throw ProtoError.nonceMismatch }
        return payload.messages
    }
}
