import Foundation
import CryptoKit
import Darwin

enum DiscoveryResult {
    case found(String)
    case wrongPassphrase(String)
    case notFound
}

/// Yerel agdaki Android sunucusunu otomatik bulur.
/// iOS ARP tablosuna / ham sokete erisim vermez; bu yuzden her arayuzun alt agindaki
/// tum IP'lere 8765 portundan eszamanli istek atilir (isletim sistemi ARP'yi kendisi yapar).
/// Yaniti AES anahtarimizla cozulebilen cihaz dogru sunucudur.
enum Discovery {
    static let port = 8765

    private static let session: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 1.5
        cfg.timeoutIntervalForResource = 2.5
        cfg.waitsForConnectivity = false
        cfg.urlCache = nil
        return URLSession(configuration: cfg)
    }()

    private enum Probe { case ours, badKey, none }

    static func find(key: SymmetricKey) async -> DiscoveryResult {
        let hosts = candidateHosts()
        if hosts.isEmpty { return .notFound }

        return await withTaskGroup(of: (String, Probe).self) { group in
            var next = 0
            let initial = min(64, hosts.count)
            while next < initial {
                let h = hosts[next]; next += 1
                group.addTask { (h, await probe(h, key)) }
            }
            var badKeyHost: String?
            while let (host, result) = await group.next() {
                switch result {
                case .ours:
                    group.cancelAll()
                    return .found(host)
                case .badKey:
                    badKeyHost = badKeyHost ?? host
                case .none:
                    break
                }
                if next < hosts.count {
                    let h = hosts[next]; next += 1
                    group.addTask { (h, await probe(h, key)) }
                }
            }
            if let b = badKeyHost { return .wrongPassphrase(b) }
            return .notFound
        }
    }

    private static func probe(_ host: String, _ key: SymmetricKey) async -> Probe {
        guard let url = URL(string: "http://\(host):\(port)/messages") else { return .none }
        let req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 1.5)
        guard let (data, resp) = try? await session.data(for: req),
              (resp as? HTTPURLResponse)?.statusCode == 200 else { return .none }
        let text = String(decoding: data, as: UTF8.self)
        return (try? Crypto.decrypt(text, key: key)) != nil ? .ours : .badKey
    }

    // MARK: - Alt ag hesabi

    /// Tum yerel (ozel IP'li, hucresel olmayan) arayuzlerin alt aglarindaki aday adresler.
    /// .1 (cogu hotspotta ag gecidi = Android) one alinir.
    private static func candidateHosts() -> [String] {
        var first: [String] = []
        var rest: [String] = []
        var seen = Set<UInt32>()

        for (ip, mask) in localInterfaces() {
            var m = mask
            // Cok genis aglarda (/22'den buyuk) sadece kendi /24'unu tara.
            if (~m) > 0x3FF { m = 0xFFFF_FF00 }
            let network = ip & m
            let broadcast = network | ~m
            guard broadcast > network + 1 else { continue }
            for a in (network + 1)..<broadcast where a != ip && !seen.contains(a) {
                seen.insert(a)
                if a == network + 1 { first.append(string(a)) } else { rest.append(string(a)) }
            }
        }
        return first + rest
    }

    private static func localInterfaces() -> [(ip: UInt32, mask: UInt32)] {
        var out: [(UInt32, UInt32)] = []
        var head: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&head) == 0, let start = head else { return [] }
        defer { freeifaddrs(head) }

        var cursor: UnsafeMutablePointer<ifaddrs>? = start
        while let cur = cursor {
            defer { cursor = cur.pointee.ifa_next }
            let ifa = cur.pointee
            guard let addr = ifa.ifa_addr, let nm = ifa.ifa_netmask,
                  addr.pointee.sa_family == UInt8(AF_INET) else { continue }
            let flags = Int32(ifa.ifa_flags)
            guard flags & IFF_UP != 0, flags & IFF_LOOPBACK == 0 else { continue }
            let name = String(cString: ifa.ifa_name)
            if name.hasPrefix("pdp_ip") || name.hasPrefix("lo") { continue } // hucresel / loopback

            let ip = addr.withMemoryRebound(to: sockaddr_in.self, capacity: 1) {
                UInt32(bigEndian: $0.pointee.sin_addr.s_addr)
            }
            let mask = nm.withMemoryRebound(to: sockaddr_in.self, capacity: 1) {
                UInt32(bigEndian: $0.pointee.sin_addr.s_addr)
            }
            guard isPrivate(ip), mask != 0 else { continue }
            out.append((ip, mask))
        }
        return out
    }

    private static func isPrivate(_ ip: UInt32) -> Bool {
        let a = ip >> 24, b = (ip >> 16) & 0xFF
        return a == 10 || (a == 172 && (16...31).contains(b)) || (a == 192 && b == 168)
    }

    private static func string(_ ip: UInt32) -> String {
        "\(ip >> 24).\((ip >> 16) & 0xFF).\((ip >> 8) & 0xFF).\(ip & 0xFF)"
    }
}
