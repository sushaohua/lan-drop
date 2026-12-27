import CryptoKit
import Foundation

struct UploadResult {
    let sha256: String
    let verified: Bool
    let savedName: String
    let bytesTransferred: Int64
}

struct DownloadResult {
    let sha256: String
    let verified: Bool
    let localUrl: URL
    let bytesTransferred: Int64
}

enum LanDropError: LocalizedError {
    case message(String)

    var errorDescription: String? {
        switch self {
        case .message(let m): return m
        }
    }
}

final class LanDropClient {
    private let probeSession: URLSession
    private let wsSession: URLSession

    init() {
        let probeCfg = URLSessionConfiguration.ephemeral
        probeCfg.connectionProxyDictionary = [:] // Direct LAN, bypass HTTP proxy
        probeCfg.timeoutIntervalForRequest = 2.5
        probeCfg.timeoutIntervalForResource = 4.0
        probeCfg.waitsForConnectivity = false
        self.probeSession = URLSession(configuration: probeCfg)

        let wsCfg = URLSessionConfiguration.ephemeral
        wsCfg.connectionProxyDictionary = [:]
        wsCfg.timeoutIntervalForRequest = 15
        wsCfg.waitsForConnectivity = false
        self.wsSession = URLSession(configuration: wsCfg)
    }

    static func receivedDirectory() throws -> URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let dir = docs.appendingPathComponent("LanDrop", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    static func uniqueTargetUrl(fileName: String) throws -> URL {
        let dir = try receivedDirectory()
        let safe = sanitizeFileName(fileName)
        let ns = safe as NSString
        let ext = ns.pathExtension
        let stem = ns.deletingPathExtension

        var candidate = dir.appendingPathComponent(safe)
        var counter = 1
        while FileManager.default.fileExists(atPath: candidate.path) {
            let nextName = ext.isEmpty ? "\(stem) (\(counter))" : "\(stem) (\(counter)).\(ext)"
            candidate = dir.appendingPathComponent(nextName)
            counter += 1
        }
        return candidate
    }

    static func computeFileSha256(url: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hasher = SHA256()
        while true {
            let chunk = try handle.read(upToCount: 512 * 1024) ?? Data()
            if chunk.isEmpty { break }
            hasher.update(data: chunk)
        }
        let digest = hasher.finalize()
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    func pairWithQr(
        payload: QrPairingPayload,
        deviceId: String,
        deviceName: String
    ) async throws -> PairedServer {
        var reachableHost: String?
        for host in payload.candidateHosts() {
            guard let url = URL(string: "http://\(host):\(payload.port)/api/health") else { continue }
            var req = URLRequest(url: url)
            req.httpMethod = "GET"
            do {
                let (_, resp) = try await probeSession.data(for: req)
                if let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) {
                    reachableHost = host
                    break
                }
            } catch {
                continue
            }
        }

        let targetHost = reachableHost ?? payload.host
        guard let pairUrl = URL(string: "http://\(targetHost):\(payload.port)/api/pair") else {
            throw LanDropError.message("配对地址无效")
        }

        var req = URLRequest(url: pairUrl)
        req.httpMethod = "POST"
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        let body: [String: Any] = [
            "pairToken": payload.pairToken,
            "deviceId": deviceId,
            "deviceName": deviceName,
            "platform": "ios"
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)

        let (data, resp) = try await wsSession.data(for: req)
        let http = resp as? HTTPURLResponse
        let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        guard let code = http?.statusCode, (200...299).contains(code),
              let authToken = obj?["authToken"] as? String, !authToken.isEmpty else {
            let errMsg = (obj?["error"] as? String) ?? "配对失败 (HTTP \(http?.statusCode ?? 0))"
            throw LanDropError.message(errMsg)
        }

        return PairedServer(
            serverDeviceId: (obj?["serverDeviceId"] as? String) ?? payload.deviceId,
            serverDeviceName: (obj?["serverDeviceName"] as? String) ?? payload.deviceName,
            host: targetHost,
            port: payload.port,
            authToken: authToken,
            lastConnectedAt: Int64(Date().timeIntervalSince1970 * 1000)
        )
    }

    func openWebSocket(server: PairedServer) -> URLSessionWebSocketTask? {
        guard let url = URL(string: server.wsUrl) else { return nil }
        return wsSession.webSocketTask(with: url)
    }

    func uploadFileStreaming(
        server: PairedServer,
        transferId: String,
        file: OfferFileItem,
        fileUrl: URL,
        onProgress: @escaping @Sendable (Int64, Int64, Int64) -> Void
    ) async throws -> UploadResult {
        // Compute hardware-accelerated SHA-256 up front (~500 MB/s on Apple Silicon)
        // and send X-File-SHA256 header for single-roundtrip verified commit!
        let localSha256 = try Self.computeFileSha256(url: fileUrl)
        let attrs = try FileManager.default.attributesOfItem(atPath: fileUrl.path)
        let fileSize = (attrs[.size] as? NSNumber)?.int64Value ?? file.size

        guard let uploadUrl = URL(string: "\(server.baseUrl)/api/upload/\(transferId)/\(file.fileId)") else {
            throw LanDropError.message("上传地址无效")
        }

        var req = URLRequest(url: uploadUrl)
        req.httpMethod = "PUT"
        req.setValue("Bearer \(server.authToken)", forHTTPHeaderField: "Authorization")
        req.setValue(file.name.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? file.name, forHTTPHeaderField: "X-File-Name")
        req.setValue(String(fileSize), forHTTPHeaderField: "X-File-Size")
        req.setValue(localSha256, forHTTPHeaderField: "X-File-SHA256")
        req.setValue(file.mimeType.isEmpty ? "application/octet-stream" : file.mimeType, forHTTPHeaderField: "Content-Type")

        let delegate = StreamingUploadDelegate(expectedBytes: fileSize, onProgress: onProgress)
        let cfg = URLSessionConfiguration.ephemeral
        cfg.connectionProxyDictionary = [:]
        cfg.timeoutIntervalForRequest = 30
        cfg.timeoutIntervalForResource = 3600
        let session = URLSession(configuration: cfg, delegate: delegate, delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }

        let (respData, httpCode) = try await delegate.upload(session: session, request: req, fileUrl: fileUrl)
        let obj = (try? JSONSerialization.jsonObject(with: respData)) as? [String: Any]
        guard (200...299).contains(httpCode), let json = obj else {
            let err = (obj?["error"] as? String) ?? "上传失败 (HTTP \(httpCode))"
            throw LanDropError.message(err)
        }

        let verified = (json["verified"] as? Bool) == true
        let savedName = (json["savedName"] as? String) ?? file.name
        return UploadResult(
            sha256: localSha256,
            verified: verified,
            savedName: savedName,
            bytesTransferred: fileSize
        )
    }

    func downloadFileStreaming(
        server: PairedServer,
        transferId: String,
        file: OfferFileItem,
        onProgress: @escaping @Sendable (Int64, Int64, Int64) -> Void
    ) async throws -> DownloadResult {
        guard let dlUrl = URL(string: "\(server.baseUrl)/api/download/\(transferId)/\(file.fileId)") else {
            throw LanDropError.message("下载地址无效")
        }

        let tempUrl = FileManager.default.temporaryDirectory.appendingPathComponent("landrop-\(UUID().uuidString).part")
        FileManager.default.createFile(atPath: tempUrl.path, contents: nil)
        let handle = try FileHandle(forWritingTo: tempUrl)

        var req = URLRequest(url: dlUrl)
        req.httpMethod = "GET"
        req.setValue("Bearer \(server.authToken)", forHTTPHeaderField: "Authorization")

        let delegate = StreamingDownloadDelegate(
            fileHandle: handle,
            expectedBytes: file.size,
            onProgress: onProgress
        )
        let cfg = URLSessionConfiguration.ephemeral
        cfg.connectionProxyDictionary = [:]
        cfg.timeoutIntervalForRequest = 30
        cfg.timeoutIntervalForResource = 3600
        let session = URLSession(configuration: cfg, delegate: delegate, delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }

        do {
            let (localSha, totalRead, statusCode) = try await delegate.download(session: session, request: req)
            try? handle.close()
            guard (200...299).contains(statusCode) else {
                try? FileManager.default.removeItem(at: tempUrl)
                throw LanDropError.message("下载失败 (HTTP \(statusCode))")
            }

            // Verify against desktop authoritative SHA-256
            guard let hashUrl = URL(string: "\(server.baseUrl)/api/download/\(transferId)/\(file.fileId)/hash") else {
                try? FileManager.default.removeItem(at: tempUrl)
                throw LanDropError.message("校验地址无效")
            }
            var hashReq = URLRequest(url: hashUrl)
            hashReq.setValue("Bearer \(server.authToken)", forHTTPHeaderField: "Authorization")
            let (hashData, hashResp) = try await wsSession.data(for: hashReq)
            let hashObj = (try? JSONSerialization.jsonObject(with: hashData)) as? [String: Any]
            let serverSha = (hashObj?["sha256"] as? String) ?? ""
            guard let http = hashResp as? HTTPURLResponse, (200...299).contains(http.statusCode),
                  serverSha.lowercased() == localSha.lowercased() else {
                try? FileManager.default.removeItem(at: tempUrl)
                throw LanDropError.message("SHA-256 校验不匹配，损坏文件已丢弃")
            }

            let finalUrl = try Self.uniqueTargetUrl(fileName: file.name)
            try FileManager.default.moveItem(at: tempUrl, to: finalUrl)

            return DownloadResult(
                sha256: localSha,
                verified: true,
                localUrl: finalUrl,
                bytesTransferred: totalRead
            )
        } catch {
            try? handle.close()
            try? FileManager.default.removeItem(at: tempUrl)
            throw error
        }
    }
}

private final class StreamingUploadDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private let expectedBytes: Int64
    private let onProgress: @Sendable (Int64, Int64, Int64) -> Void
    private var responseData = Data()
    private var statusCode = 0
    private var continuation: CheckedContinuation<(Data, Int), Error>?
    private var lastEmitAt = Date()
    private var lastEmitBytes: Int64 = 0
    private var smoothedSpeed: Double = 0
    private let startedAt = Date()

    init(expectedBytes: Int64, onProgress: @escaping @Sendable (Int64, Int64, Int64) -> Void) {
        self.expectedBytes = expectedBytes
        self.onProgress = onProgress
    }

    func upload(session: URLSession, request: URLRequest, fileUrl: URL) async throws -> (Data, Int) {
        try await withCheckedThrowingContinuation { cont in
            self.continuation = cont
            let task = session.uploadTask(with: request, fromFile: fileUrl)
            task.resume()
        }
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didSendBodyData bytesSent: Int64,
        totalBytesSent: Int64,
        totalBytesExpectedToSend: Int64
    ) {
        let now = Date()
        let delta = now.timeIntervalSince(lastEmitAt)
        let total = totalBytesExpectedToSend > 0 ? totalBytesExpectedToSend : max(expectedBytes, totalBytesSent)
        if delta >= 0.25 || totalBytesSent >= total {
            let inst = delta > 0 ? Double(totalBytesSent - lastEmitBytes) / delta : 0
            smoothedSpeed = smoothedSpeed == 0 ? inst : smoothedSpeed * 0.4 + inst * 0.6
            lastEmitAt = now
            lastEmitBytes = totalBytesSent
            onProgress(totalBytesSent, total, Int64(smoothedSpeed))
        }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse, completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        if let http = response as? HTTPURLResponse {
            statusCode = http.statusCode
        }
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        responseData.append(data)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let cont = continuation else { return }
        continuation = nil
        if let error = error {
            cont.resume(throwing: error)
        } else {
            let elapsed = max(0.05, Date().timeIntervalSince(startedAt))
            onProgress(expectedBytes, expectedBytes, Int64(Double(expectedBytes) / elapsed))
            cont.resume(returning: (responseData, statusCode))
        }
    }
}

private final class StreamingDownloadDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private let fileHandle: FileHandle
    private var expectedBytes: Int64
    private let onProgress: @Sendable (Int64, Int64, Int64) -> Void
    private var hasher = SHA256()
    private var totalRead: Int64 = 0
    private var statusCode = 0
    private var writeError: Error?
    private var continuation: CheckedContinuation<(String, Int64, Int), Error>?
    private var lastEmitAt = Date()
    private var lastEmitBytes: Int64 = 0
    private var smoothedSpeed: Double = 0
    private let startedAt = Date()

    init(fileHandle: FileHandle, expectedBytes: Int64, onProgress: @escaping @Sendable (Int64, Int64, Int64) -> Void) {
        self.fileHandle = fileHandle
        self.expectedBytes = expectedBytes
        self.onProgress = onProgress
    }

    func download(session: URLSession, request: URLRequest) async throws -> (String, Int64, Int) {
        try await withCheckedThrowingContinuation { cont in
            self.continuation = cont
            let task = session.dataTask(with: request)
            task.resume()
        }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse, completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        if let http = response as? HTTPURLResponse {
            statusCode = http.statusCode
            if http.expectedContentLength > 0 {
                expectedBytes = http.expectedContentLength
            }
        }
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard writeError == nil else { return }
        do {
            try fileHandle.write(contentsOf: data)
            hasher.update(data: data)
            totalRead += Int64(data.count)

            let now = Date()
            let delta = now.timeIntervalSince(lastEmitAt)
            if delta >= 0.25 {
                let inst = delta > 0 ? Double(totalRead - lastEmitBytes) / delta : 0
                smoothedSpeed = smoothedSpeed == 0 ? inst : smoothedSpeed * 0.4 + inst * 0.6
                lastEmitAt = now
                lastEmitBytes = totalRead
                onProgress(totalRead, max(expectedBytes, totalRead), Int64(smoothedSpeed))
            }
        } catch {
            writeError = error
            dataTask.cancel()
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let cont = continuation else { return }
        continuation = nil
        if let wErr = writeError {
            cont.resume(throwing: wErr)
        } else if let error = error {
            cont.resume(throwing: error)
        } else {
            let digest = hasher.finalize()
            let hex = digest.map { String(format: "%02x", $0) }.joined()
            let elapsed = max(0.05, Date().timeIntervalSince(startedAt))
            onProgress(totalRead, max(expectedBytes, totalRead), Int64(Double(totalRead) / elapsed))
            cont.resume(returning: (hex, totalRead, statusCode))
        }
    }
}
