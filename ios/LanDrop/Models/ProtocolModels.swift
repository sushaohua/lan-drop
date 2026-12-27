import Foundation

struct QrPairingPayload: Equatable {
    let app: String
    let version: Int
    let host: String
    let hosts: [String]
    let port: Int
    let pairToken: String
    let deviceId: String
    let deviceName: String

    func candidateHosts() -> [String] {
        var result: [String] = []
        let primary = host.trimmingCharacters(in: .whitespacesAndNewlines)
        if !primary.isEmpty { result.append(primary) }
        for h in hosts {
            let trimmed = h.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty && !result.contains(trimmed) {
                result.append(trimmed)
            }
        }
        return result
    }

    static func parse(_ raw: String) -> QrPairingPayload? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.lowercased().hasPrefix("http://") || trimmed.lowercased().hasPrefix("https://") {
            return parseUrl(trimmed)
        }
        return parseJson(trimmed)
    }

    private static func parseUrl(_ rawUrl: String) -> QrPairingPayload? {
        guard let components = URLComponents(string: rawUrl),
              let items = components.queryItems else {
            return nil
        }
        var params: [String: String] = [:]
        for item in items {
            if let value = item.value {
                params[item.name] = value.replacingOccurrences(of: "+", with: " ")
            }
        }
        guard params["app"] == "LanDrop" else { return nil }
        let host = (params["host"]?.isEmpty == false ? params["host"] : components.host) ?? ""
        let port = Int(params["port"] ?? "") ?? components.port ?? 0
        let pairToken = (params["pairToken"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty, port > 0, !pairToken.isEmpty else { return nil }

        var hosts = (params["hosts"] ?? "")
            .split(separator: ",")
            .map { String($0).trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        if !hosts.contains(host) {
            hosts.insert(host, at: 0)
        }

        let name = params["deviceName"]?.isEmpty == false ? params["deviceName"]! : "电脑端"
        return QrPairingPayload(
            app: "LanDrop",
            version: Int(params["v"] ?? "1") ?? 1,
            host: host,
            hosts: hosts,
            port: port,
            pairToken: pairToken,
            deviceId: params["deviceId"] ?? "",
            deviceName: name
        )
    }

    private static func parseJson(_ raw: String) -> QrPairingPayload? {
        guard let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        guard (obj["app"] as? String) == "LanDrop" else { return nil }
        let host = (obj["host"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let port = (obj["port"] as? Int) ?? Int(obj["port"] as? String ?? "") ?? 0
        let pairToken = (obj["pairToken"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty, port > 0, !pairToken.isEmpty else { return nil }

        var hosts = (obj["hosts"] as? [String] ?? [])
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        if !hosts.contains(host) {
            hosts.insert(host, at: 0)
        }

        return QrPairingPayload(
            app: "LanDrop",
            version: (obj["v"] as? Int) ?? 1,
            host: host,
            hosts: hosts,
            port: port,
            pairToken: pairToken,
            deviceId: (obj["deviceId"] as? String) ?? "",
            deviceName: (obj["deviceName"] as? String)?.isEmpty == false ? (obj["deviceName"] as! String) : "电脑端"
        )
    }
}

struct PairedServer: Codable, Equatable, Identifiable {
    var id: String { serverDeviceId.isEmpty ? "\(host):\(port)" : serverDeviceId }
    let serverDeviceId: String
    let serverDeviceName: String
    let host: String
    let port: Int
    let authToken: String
    var lastConnectedAt: Int64

    var baseUrl: String { "http://\(host):\(port)" }
    var wsUrl: String { "ws://\(host):\(port)/ws?token=\(authToken)" }
}

struct OfferFileItem: Codable, Equatable, Identifiable {
    var id: String { fileId }
    let fileId: String
    let name: String
    let size: Int64
    let mimeType: String
}

struct IncomingOffer: Identifiable, Equatable {
    var id: String { transferId }
    let transferId: String
    let senderName: String
    let files: [OfferFileItem]

    var totalSize: Int64 {
        files.reduce(0) { $0 + $1.size }
    }
}

enum TransferDirection: String, Codable {
    case phoneToPc = "phone_to_pc"
    case pcToPhone = "pc_to_phone"
}

enum TransferStatus: String, Codable {
    case waitingConfirm = "waiting_confirm"
    case transferring = "transferring"
    case completed = "completed"
    case failed = "failed"
    case declined = "declined"
}

struct ActiveTransferItem: Identifiable, Equatable {
    var id: String { "\(transferId):\(fileId)" }
    let transferId: String
    let fileId: String
    let fileName: String
    let direction: TransferDirection
    var bytesTransferred: Int64
    var totalBytes: Int64
    var speedBps: Int64
    var status: TransferStatus
    var error: String = ""
    let timestamp: Int64

    var progress: Double {
        if status == .completed { return 1.0 }
        guard totalBytes > 0 else { return 0.0 }
        return min(1.0, max(0.0, Double(bytesTransferred) / Double(totalBytes)))
    }
}

struct TransferHistoryItem: Codable, Identifiable, Equatable {
    let id: String
    let transferId: String
    let fileId: String
    let fileName: String
    let size: Int64
    let direction: TransferDirection
    let peerName: String
    let status: TransferStatus
    let sha256: String
    let verified: Bool
    let localFileName: String
    let error: String
    let timestamp: Int64
}

struct ClipboardMessage: Codable, Identifiable, Equatable {
    let id: String
    let text: String
    let senderName: String
    let senderPlatform: String
    let isOutgoing: Bool
    let timestamp: Int64
}

func formatByteSize(_ bytes: Int64) -> String {
    let safe = max(0, bytes)
    if safe < 1024 { return "\(safe) B" }
    let units = ["KB", "MB", "GB", "TB"]
    var value = Double(safe) / 1024.0
    var idx = 0
    while value >= 1024.0 && idx < units.count - 1 {
        value /= 1024.0
        idx += 1
    }
    return value >= 100 ? String(format: "%.0f %@", value, units[idx]) : String(format: "%.1f %@", value, units[idx])
}

func sanitizeFileName(_ raw: String) -> String {
    let base = raw.replacingOccurrences(of: "\\", with: "/").split(separator: "/").last.map(String.init) ?? raw
    let cleaned = base.replacingOccurrences(of: "[\\x00-\\x1f<>:\"/\\\\|?*]", with: "_", options: .regularExpression)
        .trimmingCharacters(in: CharacterSet(charactersIn: ". "))
    if cleaned.isEmpty || cleaned == "." || cleaned == ".." {
        return "file_\(Int(Date().timeIntervalSince1970))"
    }
    return String(cleaned.prefix(200))
}
