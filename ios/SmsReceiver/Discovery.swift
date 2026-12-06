import Foundation
import Darwin

/// Yerel agdaki Android sunucusunu bulur.
/// iOS ARP tablosuna erisim vermez; bu yuzden alt agdaki tum adreslere GET /id atilir.
/// Donen parmak izi, eslestirilmis (veya QR'dan okunan) cihazin parmak izine esit olan host secilir.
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

    private struct IdResponse: Decodable { let fp: String }

    static func find(expectedFp: String) async -> String? {
        let hosts = candidateHosts()
        if hosts.isEmpty { return nil }

        return await withTaskGroup(of: String?.self) { group -> String? in
            var next = 0
            let initial = min(64, hosts.count)
            while next < initial {
                let h = hosts[next]; next += 1
                group.addTask { () async -> String? in
                    let ok = await probe(h, expectedFp: expectedFp)
                    return ok ? h : nil
                }
            }
            while let result = await group.next() {
                if let host = result {
                    group.cancelAll()
                    return host
                }
                if next < hosts.count {
                    let h = hosts[next]; next += 1
                    group.addTask { () async -> String? in
                        let ok = await probe(h, expectedFp: expectedFp)
                        return ok ? h : nil
                    }
                }
            }
            return nil
        }
    }

    private static func probe(_ host: String, expectedFp: String) async -> Bool {
        guard let url = URL(string: "http://\(host):\(port)/id") else { return false }
        let req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 1.5)
        let result: (Data, URLResponse)? = try? await session.data(for: req)
        guard let (data, resp) = result,
              (resp as? HTTPURLResponse)?.statusCode == 200 else { return false }
        return (try? JSONDecoder().decode(IdResponse.self, from: data))?.fp == expectedFp
    }

    // MARK: - Alt ag hesabi

    /// Tum yerel (ozel IP'li, hucresel olmayan) arayuzlerin alt aglarindaki aday adresler.
    /// .1 (cogu hotspotta ag gecidi) once alinir. Genis aglarda sadece kendi /24'u.
    private static func candidateHosts() -> [String] {
        var first: [String] = []
        var rest: [String] = []
        var seen = Set<UInt32>()

        for (ip, mask) in localInterfaces() {
            var m = mask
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
            if name.hasPrefix("pdp_ip") || name.hasPrefix("lo") { continue }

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
