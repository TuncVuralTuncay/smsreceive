import Foundation
import Combine
import CryptoKit

struct Sms: Codable, Identifiable {
    let id: Int64
    let from: String
    let body: String
    let ts: Int64
}

/// Eslestirme + 15 saniyede bir senkron. Durum ve mesajlar burada tutulur.
@MainActor
final class Receiver: ObservableObject {
    /// Yoklama araligi (pil icin 15 sn).
    static let pollSeconds: UInt64 = 15

    @Published private(set) var messages: [Sms] = []
    @Published var status = ""
    @Published private(set) var paired: PairedInfo? = PairingStore.load()

    private var identity: Identity?
    private var host: String?
    private var lastId: Int64 = 0
    private var notifiedIds = Set<Int64>()
    private var seeded = false
    private var loop: Task<Void, Never>?

    func start() {
        guard loop == nil else { return }
        loop = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                await self.tick()
                try? await Task.sleep(nanoseconds: Receiver.pollSeconds * 1_000_000_000)
            }
        }
    }

    /// QR'dan okunan belirtecle tek seferlik eslestirme.
    func pair(_ payload: PairingPayload) async {
        status = "Eşleştiriliyor…"
        do {
            let id = try Identity.loadOrCreate()
            identity = id
            guard let h = await Discovery.find(expectedFp: payload.fingerprint) else {
                status = "Android bulunamadı. QR ekranı açık mı, aynı ağda mısın?"
                return
            }
            let info = try await Client.pair(host: h, payload: payload, identity: id)
            PairingStore.save(info)
            paired = info
            host = h
            resetMessages()
            status = "Eşleşme tamam"
        } catch let e as ProtoError {
            status = e.message
        } catch {
            status = "Eşleştirme başarısız: \(error.localizedDescription)"
        }
    }

    /// Eslesmeyi ve kimlik anahtarlarini siler.
    func unpair() {
        PairingStore.clear()
        paired = nil
        identity = nil
        host = nil
        resetMessages()
        status = "Eşleşme kaldırıldı"
    }

    private func tick() async {
        guard let paired else {
            status = "Eşleşme yok. QR ile eşleştir."
            return
        }
        do {
            if identity == nil { identity = try Identity.loadOrCreate() }
            guard let id = identity else { return }

            if host == nil {
                status = "Android aranıyor…"
                host = await Discovery.find(expectedFp: paired.fp)
            }
            guard let h = host else {
                status = "Android bulunamadı. Aynı ağda mısın?"
                return
            }
            let incoming = try await Client.sync(host: h, paired: paired, identity: id, since: lastId)
            apply(incoming)
            status = "Güncellendi \(Date().formatted(date: .omitted, time: .standard))"
        } catch let e as ProtoError {
            status = e.message
        } catch is CryptoKitError {
            status = "Şifre çözme hatası. Eşleşmeyi yeniden kur."
        } catch {
            // Ag hatasi: IP degismis olabilir, bir sonraki turda yeniden tara
            host = nil
            status = "Bağlantı yok, yeniden aranıyor…"
        }
    }

    private func apply(_ incoming: [Sms]) {
        if !seeded {
            // Ilk senkronda gelen eski mesajlar icin bildirim atma
            notifiedIds.formUnion(incoming.map(\.id))
            seeded = true
        } else {
            for s in incoming where !notifiedIds.contains(s.id) {
                notifiedIds.insert(s.id)
                Notifier.notify(s)
            }
        }
        var byId = Dictionary(uniqueKeysWithValues: messages.map { ($0.id, $0) })
        for s in incoming { byId[s.id] = s }
        messages = byId.values.sorted { $0.id > $1.id }
        lastId = max(lastId, incoming.map(\.id).max() ?? lastId)
    }

    private func resetMessages() {
        messages = []
        lastId = 0
        seeded = false
        notifiedIds = []
    }
}
