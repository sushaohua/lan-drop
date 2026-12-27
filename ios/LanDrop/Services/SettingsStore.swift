import Foundation
import UIKit

final class SettingsStore {
    private let defaults = UserDefaults.standard

    private enum Keys {
        static let deviceId = "landrop_device_id"
        static let deviceName = "landrop_device_name"
        static let autoAccept = "landrop_auto_accept"
        static let darkTheme = "landrop_dark_theme"
        static let pairedServers = "landrop_paired_servers"
        static let history = "landrop_history"
        static let messages = "landrop_messages"
    }

    func getDeviceId() -> String {
        if let existing = defaults.string(forKey: Keys.deviceId), !existing.isEmpty {
            return existing
        }
        let generated = UUID().uuidString
        defaults.set(generated, forKey: Keys.deviceId)
        return generated
    }

    func getDeviceName() -> String {
        if let saved = defaults.string(forKey: Keys.deviceName), !saved.isEmpty {
            return saved
        }
        return UIDevice.current.name
    }

    func setDeviceName(_ name: String) {
        defaults.set(name.trimmingCharacters(in: .whitespacesAndNewlines), forKey: Keys.deviceName)
    }

    func isAutoAccept() -> Bool {
        defaults.bool(forKey: Keys.autoAccept)
    }

    func setAutoAccept(_ enabled: Bool) {
        defaults.set(enabled, forKey: Keys.autoAccept)
    }

    func isDarkTheme() -> Bool {
        defaults.bool(forKey: Keys.darkTheme)
    }

    func setDarkTheme(_ dark: Bool) {
        defaults.set(dark, forKey: Keys.darkTheme)
    }

    func getPairedServers() -> [PairedServer] {
        guard let data = defaults.data(forKey: Keys.pairedServers),
              let list = try? JSONDecoder().decode([PairedServer].self, from: data) else {
            return []
        }
        return list.sorted { $0.lastConnectedAt > $1.lastConnectedAt }
    }

    func upsertPairedServer(_ server: PairedServer) -> [PairedServer] {
        var list = getPairedServers().filter {
            $0.serverDeviceId.isEmpty || $0.serverDeviceId != server.serverDeviceId
        }
        list.insert(server, at: 0)
        save(Array(list.prefix(20)), key: Keys.pairedServers)
        return list
    }

    func removePairedServer(_ serverDeviceId: String) -> [PairedServer] {
        let list = getPairedServers().filter { $0.serverDeviceId != serverDeviceId }
        save(list, key: Keys.pairedServers)
        return list
    }

    func getHistory() -> [TransferHistoryItem] {
        guard let data = defaults.data(forKey: Keys.history),
              let list = try? JSONDecoder().decode([TransferHistoryItem].self, from: data) else {
            return []
        }
        return list
    }

    func addHistory(_ item: TransferHistoryItem) -> [TransferHistoryItem] {
        var list = getHistory()
        list.insert(item, at: 0)
        let trimmed = Array(list.prefix(300))
        save(trimmed, key: Keys.history)
        return trimmed
    }

    func clearHistory() {
        defaults.removeObject(forKey: Keys.history)
    }

    func getMessages() -> [ClipboardMessage] {
        guard let data = defaults.data(forKey: Keys.messages),
              let list = try? JSONDecoder().decode([ClipboardMessage].self, from: data) else {
            return []
        }
        return list
    }

    func addMessage(_ msg: ClipboardMessage) -> [ClipboardMessage] {
        var list = getMessages().filter { msg.id.isEmpty || $0.id != msg.id }
        list.insert(msg, at: 0)
        let trimmed = Array(list.prefix(200))
        save(trimmed, key: Keys.messages)
        return trimmed
    }

    func clearMessages() {
        defaults.removeObject(forKey: Keys.messages)
    }

    private func save<T: Encodable>(_ value: T, key: String) {
        if let data = try? JSONEncoder().encode(value) {
            defaults.set(data, forKey: key)
        }
    }
}
