import Foundation
import CryptoKit

struct Sms: Codable, Identifiable {
    let id: Int64
    let from: String
    let body: String
    let ts: Int64
}

struct Payload: Codable {
    let serverTime: Int64
    let messages: [Sms]
}

/// Android sunucusunu (gerekirse otomatik tarayarak) bulur, her 3 saniyede bir sorgular,
/// yaniti cozer ve listeyi yeniler.
@MainActor
final class Receiver: ObservableObject {
    @Published var messages: [Sms] = []
    @Published var status = "Bağlı değil"
    @Published var activeHost: String?

    private var task: Task<Void, Never>?
    private let interval: UInt64 = 30_000_000_000
    private var failures = 0
    /// Bildirim gonderilmis SMS id'leri. Ilk basarili sorguda mevcut mesajlar bildirilmez.
    private var notifiedIds = Set<Int64>()
    private var seeded = false

    /// `host` bos ise otomatik bulunur; dolu ise sabit IP kullanilir.
    func start(host: String, passphrase: String) {
        stop()
        let key = Crypto.deriveKey(passphrase)
        let manual = host.trimmingCharacters(in: .whitespaces)
        let pinned = !manual.isEmpty
        activeHost = pinned ? manual : nil
        failures = 0

        task = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                if let h = self.activeHost {
                    await self.fetch(host: h, key: key, pinned: pinned)
                } else {
                    await self.discover(key: key)
                }
                try? await Task.sleep(nanoseconds: self.interval)
            }
        }
    }

    func stop() {
        task?.cancel()
        task = nil
    }

    private func discover(key: SymmetricKey) async {
        status = "Android aranıyor (ağ taranıyor)…"
        switch await Discovery.find(key: key) {
        case .found(let h):
            activeHost = h
            failures = 0
            status = "Android bulundu: \(h)"
        case .wrongPassphrase(let h):
            status = "Sunucu bulundu (\(h)) ama parola yanlış"
        case .notFound:
            status = "Android bulunamadı. Aynı hotspot'a bağlı mısın? Tekrar deneniyor…"
        }
    }

    private func notifyNew(_ list: [Sms]) {
        if !seeded {
            // Ilk sorguda gelen eski mesajlar icin bildirim atma.
            notifiedIds = Set(list.map(\.id))
            seeded = true
            return
        }
        for sms in list where !notifiedIds.contains(sms.id) {
            notifiedIds.insert(sms.id)
            Notifier.notify(sms)
        }
    }

    private func fetch(host: String, key: SymmetricKey, pinned: Bool) async {
        guard let url = URL(string: "http://\(host):\(Discovery.port)/messages") else {
            status = "Geçersiz adres"
            return
        }
        let req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 4)
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            guard (resp as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
            let plain = try Crypto.decrypt(String(decoding: data, as: UTF8.self), key: key)
            let payload = try JSONDecoder().decode(Payload.self, from: plain)
            messages = payload.messages.sorted { $0.id > $1.id }
            notifyNew(messages)
            failures = 0
            status = "\(host) • güncellendi " + Date().formatted(date: .omitted, time: .standard)
        } catch is CryptoKitError {
            status = "Çözülemedi: parola yanlış olabilir"
        } catch {
            failures += 1
            status = "Bağlantı yok (\(host))"
            // Otomatik modda 3 ardışık hatadan sonra IP değişmiş olabilir: yeniden tara.
            if !pinned && failures >= 3 {
                activeHost = nil
                failures = 0
            }
        }
    }
}
