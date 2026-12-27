import Foundation
import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

enum ConnectionState: Equatable {
    case disconnected
    case connecting
    case connected
}

@MainActor
final class LanDropViewModel: ObservableObject {
    @Published var connectionState: ConnectionState = .disconnected
    @Published var activeServer: PairedServer?
    @Published var pairedServers: [PairedServer] = []
    @Published var deviceName: String = ""
    @Published var autoAccept: Bool = false
    @Published var isDarkTheme: Bool = false
    @Published var incomingOffers: [IncomingOffer] = []
    @Published var activeTransfers: [ActiveTransferItem] = []
    @Published var history: [TransferHistoryItem] = []
    @Published var messages: [ClipboardMessage] = []
    @Published var isPairing: Bool = false
    @Published var scanFeedback: String?
    @Published var toastMessage: String?

    private let store = SettingsStore()
    private let client = LanDropClient()
    private var wsTask: URLSessionWebSocketTask?
    private var wsReceiveTask: Task<Void, Never>?
    private var wsPingTask: Task<Void, Never>?
    private var pendingOutgoing: [String: CheckedContinuation<(Bool, String), Never>] = [:]
    private var toastClearTask: Task<Void, Never>?

    init() {
        self.pairedServers = store.getPairedServers()
        self.deviceName = store.getDeviceName()
        self.autoAccept = store.isAutoAccept()
        self.isDarkTheme = store.isDarkTheme()
        self.history = store.getHistory()
        self.messages = store.getMessages()

        if let recent = pairedServers.first {
            connectToServer(recent, silent: true)
        }
    }

    func showToast(_ message: String) {
        toastMessage = message
        toastClearTask?.cancel()
        toastClearTask = Task {
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            if !Task.isCancelled {
                self.toastMessage = nil
            }
        }
    }

    func toggleTheme() {
        isDarkTheme.toggle()
        store.setDarkTheme(isDarkTheme)
    }

    func updateDeviceName(_ name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        store.setDeviceName(trimmed)
        deviceName = store.getDeviceName()
        showToast("设备名称已更新")
    }

    func setAutoAccept(_ enabled: Bool) {
        autoAccept = enabled
        store.setAutoAccept(enabled)
    }

    func clearHistory() {
        store.clearHistory()
        history = []
        showToast("已清空文件记录")
    }

    func clearMessages() {
        store.clearMessages()
        messages = []
        showToast("已清空文本记录")
    }

    func pairFromQrText(_ raw: String, onSuccess: @escaping () -> Void = {}) {
        guard let payload = QrPairingPayload.parse(raw) else {
            let err = "未识别为 LanDrop 配对码，请对准电脑端二维码"
            scanFeedback = err
            showToast(err)
            return
        }
        guard !isPairing else { return }

        isPairing = true
        scanFeedback = "正在连接 \(payload.deviceName)..."
        let devId = store.getDeviceId()
        let devName = store.getDeviceName()

        Task {
            do {
                let paired = try await client.pairWithQr(payload: payload, deviceId: devId, deviceName: devName)
                self.pairedServers = self.store.upsertPairedServer(paired)
                self.isPairing = false
                self.scanFeedback = nil
                self.connectToServer(paired)
                self.showToast("已配对：\(paired.serverDeviceName)")
                onSuccess()
            } catch {
                self.isPairing = false
                let msg = error.localizedDescription
                self.scanFeedback = msg
                self.showToast("配对失败：\(msg)")
            }
        }
    }

    func connectToServer(_ server: PairedServer, silent: Bool = false) {
        disconnect(clearActive: false)
        activeServer = server
        connectionState = .connecting

        guard let task = client.openWebSocket(server: server) else {
            connectionState = .disconnected
            if !silent { showToast("无法建立 WebSocket 连接") }
            return
        }
        wsTask = task
        task.resume()

        wsReceiveTask = Task { [weak self] in
            await self?.receiveLoop(task: task, server: server, silent: silent)
        }

        wsPingTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 20_000_000_000)
                guard let self, let current = self.wsTask, current === task else { break }
                current.sendPing { _ in }
            }
        }
    }

    func disconnect(clearActive: Bool = true) {
        wsReceiveTask?.cancel()
        wsReceiveTask = nil
        wsPingTask?.cancel()
        wsPingTask = nil
        wsTask?.cancel(with: .normalClosure, reason: nil)
        wsTask = nil

        for (_, cont) in pendingOutgoing {
            cont.resume(returning: (false, "连接已断开"))
        }
        pendingOutgoing.removeAll()

        connectionState = .disconnected
        if clearActive {
            activeServer = nil
        }
    }

    func removePairedServer(_ serverDeviceId: String) {
        if activeServer?.serverDeviceId == serverDeviceId {
            disconnect(clearActive: true)
        }
        pairedServers = store.removePairedServer(serverDeviceId)
    }

    private func receiveLoop(task: URLSessionWebSocketTask, server: PairedServer, silent: Bool) async {
        while !Task.isCancelled {
            do {
                let message = try await task.receive()
                guard self.wsTask === task else { return }
                switch message {
                case .string(let text):
                    handleWsText(text, server: server, silent: silent)
                case .data(let data):
                    if let text = String(data: data, encoding: .utf8) {
                        handleWsText(text, server: server, silent: silent)
                    }
                @unknown default:
                    break
                }
            } catch {
                if self.wsTask === task {
                    self.disconnect(clearActive: false)
                    if !silent {
                        self.showToast("连接中断：\(error.localizedDescription)")
                    }
                }
                return
            }
        }
    }

    private func sendWsJson(_ dict: [String: Any]) {
        guard let wsTask,
              let data = try? JSONSerialization.data(withJSONObject: dict),
              let str = String(data: data, encoding: .utf8) else {
            return
        }
        wsTask.send(.string(str)) { _ in }
    }

    private func handleWsText(_ raw: String, server: PairedServer, silent: Bool) {
        guard let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = obj["type"] as? String else {
            return
        }

        switch type {
        case "connected":
            var updated = server
            updated.lastConnectedAt = Int64(Date().timeIntervalSince1970 * 1000)
            activeServer = updated
            pairedServers = store.upsertPairedServer(updated)
            connectionState = .connected
            if !silent {
                showToast("已连接到 \(updated.serverDeviceName)")
            }
            if let arr = obj["messages"] as? [[String: Any]] {
                for mObj in arr.reversed() {
                    let isOut = (mObj["senderPlatform"] as? String) != "desktop"
                    let msg = ClipboardMessage(
                        id: (mObj["id"] as? String) ?? UUID().uuidString,
                        text: (mObj["text"] as? String) ?? "",
                        senderName: (mObj["senderName"] as? String) ?? "",
                        senderPlatform: (mObj["senderPlatform"] as? String) ?? "desktop",
                        isOutgoing: isOut,
                        timestamp: (mObj["timestamp"] as? NSNumber)?.int64Value ?? nowMs()
                    )
                    messages = store.addMessage(msg)
                }
            }

        case "offer_response":
            let transferId = (obj["transferId"] as? String) ?? ""
            let accepted = (obj["accepted"] as? Bool) ?? false
            let reason = (obj["reason"] as? String) ?? ""
            if let cont = pendingOutgoing.removeValue(forKey: transferId) {
                cont.resume(returning: (accepted, reason))
            }

        case "offer_request":
            guard (obj["direction"] as? String) == "pc_to_phone" else { return }
            let transferId = (obj["transferId"] as? String) ?? UUID().uuidString
            let senderName = (obj["senderName"] as? String) ?? (activeServer?.serverDeviceName ?? "电脑端")
            let rawFiles = (obj["files"] as? [[String: Any]]) ?? []
            let files: [OfferFileItem] = rawFiles.compactMap { f in
                guard let fid = f["fileId"] as? String, let name = f["name"] as? String else { return nil }
                let size = (f["size"] as? NSNumber)?.int64Value ?? 0
                let mime = (f["mimeType"] as? String) ?? "application/octet-stream"
                return OfferFileItem(fileId: fid, name: name, size: size, mimeType: mime)
            }
            guard !files.isEmpty else { return }
            let offer = IncomingOffer(transferId: transferId, senderName: senderName, files: files)
            if autoAccept {
                sendWsJson(["type": "offer_response", "transferId": transferId, "accepted": true, "reason": ""])
                startDownloading(offer: offer)
            } else {
                incomingOffers.insert(offer, at: 0)
                showToast("收到来自 \(senderName) 的 \(files.count) 个文件，请确认")
            }

        case "clipboard_message":
            let text = (obj["text"] as? String) ?? ""
            guard !text.isEmpty else { return }
            let msg = ClipboardMessage(
                id: (obj["id"] as? String) ?? UUID().uuidString,
                text: text,
                senderName: (obj["senderName"] as? String) ?? (activeServer?.serverDeviceName ?? "电脑端"),
                senderPlatform: (obj["senderPlatform"] as? String) ?? "desktop",
                isOutgoing: false,
                timestamp: (obj["timestamp"] as? NSNumber)?.int64Value ?? nowMs()
            )
            messages = store.addMessage(msg)

        case "device_revoked":
            if let id = activeServer?.serverDeviceId {
                removePairedServer(id)
            } else {
                disconnect(clearActive: true)
            }
            showToast("电脑端已移除本机配对，请重新扫码")

        default:
            break
        }
    }

    func sendPhotoItems(_ items: [PhotosPickerItem]) {
        guard !items.isEmpty else { return }
        guard connectionState == .connected else {
            showToast("请先连接电脑端")
            return
        }

        Task {
            var tempUrls: [URL] = []
            for item in items {
                do {
                    if let transferred = try await item.loadTransferable(type: PickedMediaFile.self) {
                        tempUrls.append(transferred.url)
                    } else if let data = try await item.loadTransferable(type: Data.self) {
                        let ext = item.supportedContentTypes.first?.preferredFilenameExtension ?? "jpg"
                        let url = FileManager.default.temporaryDirectory
                            .appendingPathComponent("media_\(UUID().uuidString.prefix(8)).\(ext)")
                        try data.write(to: url)
                        tempUrls.append(url)
                    }
                } catch {
                    showToast("读取相册媒体失败：\(error.localizedDescription)")
                }
            }
            if !tempUrls.isEmpty {
                await sendLocalFiles(urls: tempUrls, deleteTempAfter: true)
            }
        }
    }

    func sendImportedFiles(_ urls: [URL]) {
        guard !urls.isEmpty else { return }
        guard connectionState == .connected else {
            showToast("请先连接电脑端")
            return
        }

        Task {
            var copied: [URL] = []
            for url in urls {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                let dst = FileManager.default.temporaryDirectory
                    .appendingPathComponent("\(UUID().uuidString.prefix(8))_\(url.lastPathComponent)")
                do {
                    if FileManager.default.fileExists(atPath: dst.path) {
                        try FileManager.default.removeItem(at: dst)
                    }
                    try FileManager.default.copyItem(at: url, to: dst)
                    copied.append(dst)
                } catch {
                    showToast("读取文件失败：\(url.lastPathComponent)")
                }
            }
            if !copied.isEmpty {
                await sendLocalFiles(urls: copied, deleteTempAfter: true)
            }
        }
    }

    private func sendLocalFiles(urls: [URL], deleteTempAfter: Bool) async {
        guard let server = activeServer, connectionState == .connected else {
            showToast("请先连接电脑端")
            return
        }
        defer {
            if deleteTempAfter {
                urls.forEach { try? FileManager.default.removeItem(at: $0) }
            }
        }

        let transferId = UUID().uuidString
        let batchTs = nowMs()
        var pairs: [(OfferFileItem, URL)] = []

        for url in urls {
            let attrs = try? FileManager.default.attributesOfItem(atPath: url.path)
            let size = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
            let rawName = url.lastPathComponent
            // Strip our 9-char temp prefix if present
            let displayName = rawName.count > 9 && rawName[rawName.index(rawName.startIndex, offsetBy: 8)] == "_"
                ? String(rawName.dropFirst(9))
                : rawName
            let mime = UTType(filenameExtension: url.pathExtension)?.preferredMIMEType ?? "application/octet-stream"
            let item = OfferFileItem(fileId: UUID().uuidString, name: sanitizeFileName(displayName), size: size, mimeType: mime)
            pairs.append((item, url))

            upsertActive(
                ActiveTransferItem(
                    transferId: transferId,
                    fileId: item.fileId,
                    fileName: item.name,
                    direction: .phoneToPc,
                    bytesTransferred: 0,
                    totalBytes: item.size,
                    speedBps: 0,
                    status: .waitingConfirm,
                    timestamp: batchTs
                )
            )
        }

        let filesWire: [[String: Any]] = pairs.map { item, _ in
            ["fileId": item.fileId, "name": item.name, "size": item.size, "mimeType": item.mimeType]
        }

        let decision: (Bool, String) = await withCheckedContinuation { cont in
            self.pendingOutgoing[transferId] = cont
            self.sendWsJson([
                "type": "offer_request",
                "transferId": transferId,
                "direction": "phone_to_pc",
                "files": filesWire
            ])
        }

        if !decision.0 {
            let reason = decision.1.isEmpty ? "电脑端拒绝接收" : decision.1
            for (item, _) in pairs {
                removeActive(transferId: transferId, fileId: item.fileId)
                history = store.addHistory(
                    TransferHistoryItem(
                        id: UUID().uuidString,
                        transferId: transferId,
                        fileId: item.fileId,
                        fileName: item.name,
                        size: item.size,
                        direction: .phoneToPc,
                        peerName: server.serverDeviceName,
                        status: .declined,
                        sha256: "",
                        verified: false,
                        localFileName: "",
                        error: reason,
                        timestamp: nowMs()
                    )
                )
            }
            showToast(reason)
            return
        }

        for (item, url) in pairs {
            do {
                let result = try await client.uploadFileStreaming(
                    server: server,
                    transferId: transferId,
                    file: item,
                    fileUrl: url
                ) { [weak self] sent, total, speed in
                    Task { @MainActor in
                        self?.upsertActive(
                            ActiveTransferItem(
                                transferId: transferId,
                                fileId: item.fileId,
                                fileName: item.name,
                                direction: .phoneToPc,
                                bytesTransferred: sent,
                                totalBytes: total,
                                speedBps: speed,
                                status: .transferring,
                                timestamp: batchTs
                            )
                        )
                    }
                }
                removeActive(transferId: transferId, fileId: item.fileId)
                history = store.addHistory(
                    TransferHistoryItem(
                        id: UUID().uuidString,
                        transferId: transferId,
                        fileId: item.fileId,
                        fileName: result.savedName,
                        size: result.bytesTransferred,
                        direction: .phoneToPc,
                        peerName: server.serverDeviceName,
                        status: .completed,
                        sha256: result.sha256,
                        verified: result.verified,
                        localFileName: "",
                        error: "",
                        timestamp: nowMs()
                    )
                )
            } catch {
                removeActive(transferId: transferId, fileId: item.fileId)
                history = store.addHistory(
                    TransferHistoryItem(
                        id: UUID().uuidString,
                        transferId: transferId,
                        fileId: item.fileId,
                        fileName: item.name,
                        size: item.size,
                        direction: .phoneToPc,
                        peerName: server.serverDeviceName,
                        status: .failed,
                        sha256: "",
                        verified: false,
                        localFileName: "",
                        error: error.localizedDescription,
                        timestamp: nowMs()
                    )
                )
                showToast("发送失败：\(item.name)")
            }
        }
    }

    func respondIncomingOffer(_ offer: IncomingOffer, accepted: Bool) {
        incomingOffers.removeAll { $0.transferId == offer.transferId }
        sendWsJson([
            "type": "offer_response",
            "transferId": offer.transferId,
            "accepted": accepted,
            "reason": accepted ? "" : "iPhone 端已拒绝"
        ])
        if !accepted {
            for f in offer.files {
                history = store.addHistory(
                    TransferHistoryItem(
                        id: UUID().uuidString,
                        transferId: offer.transferId,
                        fileId: f.fileId,
                        fileName: f.name,
                        size: f.size,
                        direction: .pcToPhone,
                        peerName: offer.senderName,
                        status: .declined,
                        sha256: "",
                        verified: false,
                        localFileName: "",
                        error: "已拒绝接收",
                        timestamp: nowMs()
                    )
                )
            }
            return
        }
        startDownloading(offer: offer)
    }

    private func startDownloading(offer: IncomingOffer) {
        guard let server = activeServer else { return }
        let batchTs = nowMs()

        Task {
            for f in offer.files {
                upsertActive(
                    ActiveTransferItem(
                        transferId: offer.transferId,
                        fileId: f.fileId,
                        fileName: f.name,
                        direction: .pcToPhone,
                        bytesTransferred: 0,
                        totalBytes: f.size,
                        speedBps: 0,
                        status: .transferring,
                        timestamp: batchTs
                    )
                )

                do {
                    let result = try await client.downloadFileStreaming(
                        server: server,
                        transferId: offer.transferId,
                        file: f
                    ) { [weak self] received, total, speed in
                        Task { @MainActor in
                            self?.upsertActive(
                                ActiveTransferItem(
                                    transferId: offer.transferId,
                                    fileId: f.fileId,
                                    fileName: f.name,
                                    direction: .pcToPhone,
                                    bytesTransferred: received,
                                    totalBytes: total,
                                    speedBps: speed,
                                    status: .transferring,
                                    timestamp: batchTs
                                )
                            )
                        }
                    }

                    removeActive(transferId: offer.transferId, fileId: f.fileId)
                    sendWsJson([
                        "type": "file_complete",
                        "transferId": offer.transferId,
                        "fileId": f.fileId,
                        "sha256": result.sha256,
                        "verified": result.verified,
                        "status": "completed",
                        "error": ""
                    ])
                    history = store.addHistory(
                        TransferHistoryItem(
                            id: UUID().uuidString,
                            transferId: offer.transferId,
                            fileId: f.fileId,
                            fileName: result.localUrl.lastPathComponent,
                            size: result.bytesTransferred,
                            direction: .pcToPhone,
                            peerName: offer.senderName,
                            status: .completed,
                            sha256: result.sha256,
                            verified: result.verified,
                            localFileName: result.localUrl.lastPathComponent,
                            error: "",
                            timestamp: nowMs()
                        )
                    )
                    showToast("接收完成：\(f.name)")
                } catch {
                    removeActive(transferId: offer.transferId, fileId: f.fileId)
                    sendWsJson([
                        "type": "file_complete",
                        "transferId": offer.transferId,
                        "fileId": f.fileId,
                        "sha256": "",
                        "verified": false,
                        "status": "failed",
                        "error": error.localizedDescription
                    ])
                    history = store.addHistory(
                        TransferHistoryItem(
                            id: UUID().uuidString,
                            transferId: offer.transferId,
                            fileId: f.fileId,
                            fileName: f.name,
                            size: f.size,
                            direction: .pcToPhone,
                            peerName: offer.senderName,
                            status: .failed,
                            sha256: "",
                            verified: false,
                            localFileName: "",
                            error: error.localizedDescription,
                            timestamp: nowMs()
                        )
                    )
                    showToast("接收失败：\(f.name)")
                }
            }
        }
    }

    func sendClipboardText(_ text: String) {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        guard connectionState == .connected else {
            showToast("请先连接电脑端")
            return
        }
        let msg = ClipboardMessage(
            id: UUID().uuidString,
            text: text,
            senderName: deviceName,
            senderPlatform: "ios",
            isOutgoing: true,
            timestamp: nowMs()
        )
        sendWsJson([
            "type": "clipboard_message",
            "id": msg.id,
            "text": msg.text,
            "senderName": msg.senderName,
            "senderPlatform": "ios",
            "timestamp": msg.timestamp
        ])
        messages = store.addMessage(msg)
    }

    func sendPhoneClipboardNow() {
        guard let text = UIPasteboard.general.string, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            showToast("剪贴板当前为空")
            return
        }
        sendClipboardText(text)
        showToast("已发送剪贴板文本到电脑")
    }

    func copyToClipboard(_ text: String) {
        UIPasteboard.general.string = text
        showToast("已复制到剪贴板")
    }

    func localFileUrl(for item: TransferHistoryItem) -> URL? {
        guard !item.localFileName.isEmpty,
              let dir = try? LanDropClient.receivedDirectory() else { return nil }
        let url = dir.appendingPathComponent(item.localFileName)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    private func upsertActive(_ item: ActiveTransferItem) {
        if let idx = activeTransfers.firstIndex(where: { $0.id == item.id }) {
            activeTransfers[idx] = item
        } else {
            activeTransfers.insert(item, at: 0)
        }
    }

    private func removeActive(transferId: String, fileId: String) {
        let key = "\(transferId):\(fileId)"
        activeTransfers.removeAll { $0.id == key }
    }

    private func nowMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }
}

struct PickedMediaFile: Transferable {
    let url: URL

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(contentType: .item) { file in
            SentTransferredFile(file.url)
        } importing: { received in
            let dst = FileManager.default.temporaryDirectory
                .appendingPathComponent("\(UUID().uuidString.prefix(8))_\(received.file.lastPathComponent)")
            if FileManager.default.fileExists(atPath: dst.path) {
                try FileManager.default.removeItem(at: dst)
            }
            try FileManager.default.copyItem(at: received.file, to: dst)
            return PickedMediaFile(url: dst)
        }
    }
}
