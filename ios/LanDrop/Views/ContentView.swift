import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

private enum StreamFilter: String, CaseIterable, Identifiable {
    case all = "全部"
    case file = "文件"
    case text = "文本"
    var id: String { rawValue }
}

private enum StreamEntry: Identifiable {
    case liveFile(ActiveTransferItem)
    case historyFile(TransferHistoryItem)
    case textMsg(ClipboardMessage)

    var id: String {
        switch self {
        case .liveFile(let i): return "live:\(i.id)"
        case .historyFile(let i): return "hist:\(i.id)"
        case .textMsg(let i): return "msg:\(i.id)"
        }
    }

    var timestamp: Int64 {
        switch self {
        case .liveFile(let i): return i.timestamp
        case .historyFile(let i): return i.timestamp
        case .textMsg(let i): return i.timestamp
        }
    }
}

struct ContentView: View {
    @ObservedObject var viewModel: LanDropViewModel

    @State private var showScanner = false
    @State private var showSettings = false
    @State private var showFileImporter = false
    @State private var browseOffline = false
    @State private var filter: StreamFilter = .all
    @State private var selectedPhotos: [PhotosPickerItem] = []
    @State private var textInput = ""
    @State private var manualPairCode = ""
    @State private var showManualPair = false
    @State private var shareFileUrl: ShareFileWrapper?

    private var isDark: Bool { viewModel.isDarkTheme }
    private var canvasBg: Color { isDark ? Color(red: 0.06, green: 0.07, blue: 0.08) : Color(red: 0.95, green: 0.96, blue: 0.97) }
    private var surfaceBg: Color { isDark ? Color(red: 0.09, green: 0.11, blue: 0.14) : .white }
    private var mutedBg: Color { isDark ? Color(red: 0.13, green: 0.15, blue: 0.20) : Color(red: 0.93, green: 0.95, blue: 0.96) }
    private var accentColor: Color { isDark ? Color(red: 0.23, green: 0.51, blue: 0.96) : Color(red: 0.0, green: 0.40, blue: 1.0) }
    private var bubbleOutBg: Color { isDark ? Color(red: 0.11, green: 0.16, blue: 0.28) : Color(red: 0.91, green: 0.95, blue: 1.0) }
    private var isConnected: Bool { viewModel.connectionState == .connected }

    var body: some View {
        ZStack(alignment: .top) {
            VStack(spacing: 0) {
                topBar

                ForEach(viewModel.incomingOffers) { offer in
                    incomingOfferCard(offer)
                }

                if isConnected || browseOffline {
                    unifiedStreamSection
                } else {
                    pairingWelcomeSection
                }
            }
            .background(canvasBg.ignoresSafeArea())

            if let toast = viewModel.toastMessage {
                Text(toast)
                    .font(.footnote.weight(.medium))
                    .foregroundColor(isDark ? .black : .white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 9)
                    .background(isDark ? Color.white : Color(red: 0.06, green: 0.09, blue: 0.16))
                    .clipShape(Capsule())
                    .shadow(radius: 8)
                    .padding(.top, 64)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .preferredColorScheme(isDark ? .dark : .light)
        .fullScreenCover(isPresented: $showScanner) {
            QrScannerSheet(
                isPairing: viewModel.isPairing,
                feedback: viewModel.scanFeedback,
                onClose: { showScanner = false },
                onScanned: { raw in
                    viewModel.pairFromQrText(raw) {
                        showScanner = false
                    }
                }
            )
        }
        .sheet(isPresented: $showSettings) {
            SettingsSheetView(viewModel: viewModel)
                .preferredColorScheme(isDark ? .dark : .light)
        }
        .sheet(item: $shareFileUrl) { wrapper in
            ActivityShareSheet(items: [wrapper.url])
        }
        .fileImporter(
            isPresented: $showFileImporter,
            allowedContentTypes: [.item],
            allowsMultipleSelection: true
        ) { result in
            if case .success(let urls) = result {
                viewModel.sendImportedFiles(urls)
            }
        }
        .onChange(of: selectedPhotos) { newItems in
            guard !newItems.isEmpty else { return }
            viewModel.sendPhotoItems(newItems)
            selectedPhotos = []
        }
    }

    private var topBar: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                RoundedRectangle(cornerRadius: 8)
                    .fill(accentColor)
                    .frame(width: 28, height: 28)
                    .overlay(
                        Image(systemName: "arrow.left.arrow.right")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.white)
                    )

                VStack(alignment: .leading, spacing: 1) {
                    Text(isConnected ? (viewModel.activeServer?.serverDeviceName ?? "LanDrop") : "LanDrop 快传")
                        .font(.system(size: 16, weight: .bold))
                        .lineLimit(1)
                    HStack(spacing: 5) {
                        Circle()
                            .fill(statusDotColor)
                            .frame(width: 7, height: 7)
                        Text(statusSubtitle)
                            .font(.caption2)
                            .foregroundColor(.secondary)
                    }
                }

                Spacer()

                Button {
                    viewModel.scanFeedback = nil
                    showScanner = true
                } label: {
                    Image(systemName: "qrcode.viewfinder")
                        .font(.system(size: 19))
                        .foregroundColor(accentColor)
                        .padding(6)
                }

                Button {
                    viewModel.toggleTheme()
                } label: {
                    Image(systemName: isDark ? "sun.max" : "moon")
                        .font(.system(size: 18))
                        .foregroundColor(.secondary)
                        .padding(6)
                }

                Button {
                    showSettings = true
                } label: {
                    Image(systemName: "gearshape")
                        .font(.system(size: 18))
                        .foregroundColor(.secondary)
                        .padding(6)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(surfaceBg)

            Divider()
        }
    }

    private var statusDotColor: Color {
        switch viewModel.connectionState {
        case .connected: return .green
        case .connecting: return .orange
        case .disconnected: return .gray
        }
    }

    private var statusSubtitle: String {
        switch viewModel.connectionState {
        case .connected: return viewModel.activeServer?.host ?? "局域网已连接"
        case .connecting: return "正在连接电脑..."
        case .disconnected: return "等待扫码连接"
        }
    }

    private var pairingWelcomeSection: some View {
        ScrollView {
            VStack(spacing: 16) {
                VStack(spacing: 12) {
                    RoundedRectangle(cornerRadius: 16)
                        .fill(accentColor.opacity(0.12))
                        .frame(width: 58, height: 58)
                        .overlay(
                            Image(systemName: "qrcode.viewfinder")
                                .font(.system(size: 28, weight: .semibold))
                                .foregroundColor(accentColor)
                        )

                    Text("扫一扫连接电脑")
                        .font(.title3.bold())

                    Text("确保 iPhone 和电脑连接在同一 Wi-Fi，扫描电脑端二维码即可高速互传照片、文件和剪贴板。")
                        .font(.footnote)
                        .foregroundColor(.secondary)
                        .multilineTextAlignment(.center)

                    Button {
                        viewModel.scanFeedback = nil
                        showScanner = true
                    } label: {
                        Label("扫描电脑端二维码", systemImage: "qrcode.viewfinder")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(accentColor)
                            .foregroundColor(.white)
                            .cornerRadius(13)
                    }
                    .padding(.top, 4)

                    HStack(spacing: 10) {
                        Button {
                            showManualPair.toggle()
                        } label: {
                            Text("粘贴配对码")
                                .font(.footnote.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(mutedBg)
                                .foregroundColor(.primary)
                                .cornerRadius(11)
                        }

                        if !viewModel.history.isEmpty || !viewModel.messages.isEmpty {
                            Button {
                                browseOffline = true
                            } label: {
                                Text("历史记录")
                                    .font(.footnote.weight(.semibold))
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(mutedBg)
                                    .foregroundColor(.primary)
                                    .cornerRadius(11)
                            }
                        }
                    }

                    if showManualPair {
                        TextField("粘贴电脑端复制的配对码或链接", text: $manualPairCode)
                            .textFieldStyle(.roundedBorder)
                            .font(.footnote)
                        Button {
                            viewModel.pairFromQrText(manualPairCode)
                            manualPairCode = ""
                            showManualPair = false
                        } label: {
                            Text(viewModel.isPairing ? "正在连接..." : "确认配对")
                                .font(.footnote.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(accentColor)
                                .foregroundColor(.white)
                                .cornerRadius(10)
                        }
                        .disabled(manualPairCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || viewModel.isPairing)
                    }
                }
                .padding(20)
                .background(surfaceBg)
                .cornerRadius(20)

                if !viewModel.pairedServers.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("最近连接过的电脑")
                            .font(.caption.weight(.semibold))
                            .foregroundColor(.secondary)
                            .padding(.horizontal, 4)

                        ForEach(viewModel.pairedServers) { server in
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(server.serverDeviceName)
                                        .font(.subheadline.weight(.semibold))
                                    Text("\(server.host):\(server.port)")
                                        .font(.caption.monospaced())
                                        .foregroundColor(.secondary)
                                }
                                Spacer()
                                Button("重连") {
                                    viewModel.connectToServer(server)
                                }
                                .font(.footnote.weight(.semibold))
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(accentColor.opacity(0.14))
                                .foregroundColor(accentColor)
                                .cornerRadius(9)
                            }
                            .padding(14)
                            .background(surfaceBg)
                            .cornerRadius(14)
                        }
                    }
                }
            }
            .padding(18)
        }
    }

    private func incomingOfferCard(_ offer: IncomingOffer) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("「\(offer.senderName)」发来 \(offer.files.count) 个文件（\(formatByteSize(offer.totalSize))）")
                .font(.subheadline.bold())
            Text(offer.files.prefix(3).map(\.name).joined(separator: "、"))
                .font(.caption)
                .foregroundColor(.secondary)
                .lineLimit(2)
            HStack(spacing: 10) {
                Button {
                    viewModel.respondIncomingOffer(offer, accepted: true)
                } label: {
                    Text("接收")
                        .font(.footnote.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(Color.green)
                        .foregroundColor(.white)
                        .cornerRadius(10)
                }
                Button {
                    viewModel.respondIncomingOffer(offer, accepted: false)
                } label: {
                    Text("拒绝")
                        .font(.footnote.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(Color.red.opacity(0.14))
                        .foregroundColor(.red)
                        .cornerRadius(10)
                }
            }
        }
        .padding(14)
        .background(surfaceBg)
        .overlay(
            RoundedRectangle(cornerRadius: 15)
                .stroke(Color.orange, lineWidth: 1.5)
        )
        .cornerRadius(15)
        .padding(.horizontal, 12)
        .padding(.top, 8)
    }

    private var unifiedEntries: [StreamEntry] {
        var list: [StreamEntry] = []
        let activeKeys = Set(viewModel.activeTransfers.map(\.id))
        if filter == .all || filter == .file {
            list.append(contentsOf: viewModel.activeTransfers.map { .liveFile($0) })
            list.append(contentsOf: viewModel.history
                .filter { !activeKeys.contains("\($0.transferId):\($0.fileId)") }
                .map { .historyFile($0) }
            )
        }
        if filter == .all || filter == .text {
            list.append(contentsOf: viewModel.messages.map { .textMsg($0) })
        }
        return list.sorted { $0.timestamp < $1.timestamp }
    }

    private var unifiedStreamSection: some View {
        VStack(spacing: 0) {
            HStack {
                HStack(spacing: 2) {
                    ForEach(StreamFilter.allCases) { tab in
                        Button {
                            filter = tab
                        } label: {
                            Text(tab.rawValue)
                                .font(.caption.weight(.semibold))
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(filter == tab ? surfaceBg : Color.clear)
                                .foregroundColor(filter == tab ? .primary : .secondary)
                                .cornerRadius(7)
                        }
                    }
                }
                .padding(3)
                .background(mutedBg)
                .cornerRadius(10)

                Spacer()

                Button(isConnected ? "断开连接" : "返回扫码") {
                    if isConnected {
                        viewModel.disconnect(clearActive: false)
                    }
                    browseOffline = false
                }
                .font(.caption.weight(.medium))
                .foregroundColor(.secondary)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(surfaceBg)

            Divider()

            ScrollViewReader { proxy in
                ScrollView {
                    let items = unifiedEntries
                    if items.isEmpty {
                        VStack(spacing: 8) {
                            RoundedRectangle(cornerRadius: 14)
                                .fill(accentColor.opacity(0.12))
                                .frame(width: 50, height: 50)
                                .overlay(
                                    Image(systemName: "arrow.left.arrow.right")
                                        .font(.title3)
                                        .foregroundColor(accentColor)
                                )
                            Text("已就绪，随时收发")
                                .font(.subheadline.weight(.semibold))
                            Text("点下方「照片/视频」「文件」或「发剪贴板」即可高速互传")
                                .font(.caption)
                                .foregroundColor(.secondary)
                                .multilineTextAlignment(.center)
                        }
                        .padding(.top, 80)
                        .padding(.horizontal, 32)
                    } else {
                        LazyVStack(spacing: 12) {
                            ForEach(items) { entry in
                                streamRow(entry)
                                    .id(entry.id)
                            }
                        }
                        .padding(14)
                    }
                }
                .onChange(of: unifiedEntries.count) { _ in
                    if let lastId = unifiedEntries.last?.id {
                        withAnimation {
                            proxy.scrollTo(lastId, anchor: .bottom)
                        }
                    }
                }
            }

            bottomDock
        }
    }

    @ViewBuilder
    private func streamRow(_ entry: StreamEntry) -> some View {
        switch entry {
        case .textMsg(let msg):
            HStack {
                if msg.isOutgoing { Spacer(minLength: 44) }
                VStack(alignment: msg.isOutgoing ? .trailing : .leading, spacing: 4) {
                    Text("\(msg.isOutgoing ? "本机" : msg.senderName) · \(formatTime(msg.timestamp))")
                        .font(.caption2)
                        .foregroundColor(.secondary)
                    VStack(alignment: .trailing, spacing: 6) {
                        Text(msg.text)
                            .font(.subheadline)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .textSelection(.enabled)
                        Button {
                            viewModel.copyToClipboard(msg.text)
                        } label: {
                            Label("复制", systemImage: "doc.on.doc")
                                .font(.caption2.weight(.semibold))
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(msg.isOutgoing ? accentColor.opacity(0.15) : mutedBg)
                                .foregroundColor(msg.isOutgoing ? accentColor : .secondary)
                                .cornerRadius(7)
                        }
                    }
                    .padding(12)
                    .background(msg.isOutgoing ? bubbleOutBg : surfaceBg)
                    .cornerRadius(15)
                }
                if !msg.isOutgoing { Spacer(minLength: 44) }
            }

        case .liveFile(let item):
            let isOut = item.direction == .phoneToPc
            HStack {
                if isOut { Spacer(minLength: 44) }
                VStack(alignment: isOut ? .trailing : .leading, spacing: 4) {
                    Text("\(isOut ? "发送到电脑" : "来自电脑") · \(formatTime(item.timestamp))")
                        .font(.caption2)
                        .foregroundColor(.secondary)
                    VStack(alignment: .leading, spacing: 8) {
                        fileTitleRow(name: item.fileName, sub: "\(formatByteSize(item.bytesTransferred)) / \(formatByteSize(item.totalBytes))")
                        ProgressView(value: item.progress)
                            .tint(accentColor)
                        Text(item.status == .waitingConfirm ? "等待电脑确认..." : "\(Int(item.progress * 100))% · \(formatByteSize(item.speedBps))/s")
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(accentColor)
                    }
                    .padding(13)
                    .frame(width: 264)
                    .background(surfaceBg)
                    .cornerRadius(15)
                }
                if !isOut { Spacer(minLength: 44) }
            }

        case .historyFile(let item):
            let isOut = item.direction == .phoneToPc
            let isOk = item.status == .completed
            HStack {
                if isOut { Spacer(minLength: 44) }
                VStack(alignment: isOut ? .trailing : .leading, spacing: 4) {
                    Text("\(isOut ? "已发至 \(item.peerName)" : "来自 \(item.peerName)") · \(formatTime(item.timestamp))")
                        .font(.caption2)
                        .foregroundColor(.secondary)
                    VStack(alignment: .leading, spacing: 8) {
                        fileTitleRow(name: item.fileName, sub: formatByteSize(item.size))
                        HStack {
                            if isOk {
                                Button {
                                    if !item.sha256.isEmpty {
                                        viewModel.copyToClipboard(item.sha256)
                                    }
                                } label: {
                                    Label(item.verified ? "SHA-256 已校验" : "已完成", systemImage: "checkmark.circle.fill")
                                        .font(.caption2.weight(.semibold))
                                        .padding(.horizontal, 8)
                                        .padding(.vertical, 4)
                                        .background(Color.green.opacity(0.14))
                                        .foregroundColor(.green)
                                        .clipShape(Capsule())
                                }
                            } else {
                                Text(item.error.isEmpty ? "失败" : item.error)
                                    .font(.caption2.weight(.semibold))
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 4)
                                    .background(Color.red.opacity(0.14))
                                    .foregroundColor(.red)
                                    .clipShape(Capsule())
                            }

                            Spacer()

                            if isOk, let url = viewModel.localFileUrl(for: item) {
                                Button("打开 / 分享") {
                                    shareFileUrl = ShareFileWrapper(url: url)
                                }
                                .font(.caption2.weight(.semibold))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(mutedBg)
                                .foregroundColor(.primary)
                                .cornerRadius(8)
                            }
                        }
                    }
                    .padding(13)
                    .frame(width: 264)
                    .background(surfaceBg)
                    .cornerRadius(15)
                }
                if !isOut { Spacer(minLength: 44) }
            }
        }
    }

    private func fileTitleRow(name: String, sub: String) -> some View {
        let ext = (name as NSString).pathExtension.uppercased().prefix(3)
        let badge = ext.isEmpty ? "FILE" : String(ext)
        return HStack(spacing: 10) {
            RoundedRectangle(cornerRadius: 9)
                .fill(accentColor.opacity(0.14))
                .frame(width: 38, height: 38)
                .overlay(
                    Text(badge)
                        .font(.system(size: 10.5, weight: .heavy))
                        .foregroundColor(accentColor)
                )
            VStack(alignment: .leading, spacing: 2) {
                Text(name)
                    .font(.footnote.weight(.semibold))
                    .lineLimit(1)
                Text(sub)
                    .font(.caption2)
                    .foregroundColor(.secondary)
            }
        }
    }

    private var bottomDock: some View {
        VStack(spacing: 8) {
            Divider()
            HStack(spacing: 8) {
                PhotosPicker(
                    selection: $selectedPhotos,
                    maxSelectionCount: 30,
                    matching: .any(of: [.images, .videos])
                ) {
                    Label("照片/视频", systemImage: "photo.on.rectangle")
                        .font(.caption.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(mutedBg)
                        .foregroundColor(isConnected ? .primary : .secondary)
                        .cornerRadius(10)
                }
                .disabled(!isConnected)

                Button {
                    showFileImporter = true
                } label: {
                    Label("文件", systemImage: "paperclip")
                        .font(.caption.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(mutedBg)
                        .foregroundColor(isConnected ? .primary : .secondary)
                        .cornerRadius(10)
                }
                .disabled(!isConnected)

                Button {
                    viewModel.sendPhoneClipboardNow()
                } label: {
                    Label("发剪贴板", systemImage: "doc.on.clipboard")
                        .font(.caption.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(mutedBg)
                        .foregroundColor(isConnected ? .primary : .secondary)
                        .cornerRadius(10)
                }
                .disabled(!isConnected)
            }
            .padding(.horizontal, 12)

            HStack(spacing: 8) {
                TextField(isConnected ? "输入文本或链接发往电脑..." : "请先连接电脑端", text: $textInput, axis: .vertical)
                    .lineLimit(1...4)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .background(mutedBg)
                    .cornerRadius(13)
                    .disabled(!isConnected)

                Button {
                    viewModel.sendClipboardText(textInput)
                    textInput = ""
                } label: {
                    Image(systemName: "paperplane.fill")
                        .font(.system(size: 16))
                        .foregroundColor(.white)
                        .frame(width: 40, height: 40)
                        .background(isConnected && !textInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? accentColor : Color.gray.opacity(0.4))
                        .cornerRadius(12)
                }
                .disabled(!isConnected || textInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.horizontal, 12)
            .padding(.bottom, 10)
        }
        .background(surfaceBg)
    }

    private func formatTime(_ ts: Int64) -> String {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm"
        return formatter.string(from: Date(timeIntervalSince1970: TimeInterval(ts) / 1000.0))
    }
}

private struct SettingsSheetView: View {
    @ObservedObject var viewModel: LanDropViewModel
    @Environment(\.dismiss) private var dismiss
    @State private var nameInput = ""

    var body: some View {
        NavigationStack {
            Form {
                Section("本机与外观") {
                    HStack {
                        TextField("本机名称", text: $nameInput)
                        Button("保存") {
                            viewModel.updateDeviceName(nameInput)
                        }
                        .disabled(nameInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }

                    Toggle("深色外观", isOn: Binding(
                        get: { viewModel.isDarkTheme },
                        set: { _ in viewModel.toggleTheme() }
                    ))

                    Toggle("自动接收电脑发来的文件", isOn: Binding(
                        get: { viewModel.autoAccept },
                        set: { viewModel.setAutoAccept($0) }
                    ))
                }

                Section("接收文件位置") {
                    Text("已自动保存至「文件 App → 我的 iPhone → LanDrop」")
                        .font(.footnote)
                        .foregroundColor(.secondary)
                }

                Section("已配对电脑 (\(viewModel.pairedServers.count))") {
                    if viewModel.pairedServers.isEmpty {
                        Text("暂无已配对电脑")
                            .foregroundColor(.secondary)
                    } else {
                        ForEach(viewModel.pairedServers) { server in
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(server.serverDeviceName)
                                    Text("\(server.host):\(server.port)")
                                        .font(.caption.monospaced())
                                        .foregroundColor(.secondary)
                                }
                                Spacer()
                                Button("连接") {
                                    viewModel.connectToServer(server)
                                    dismiss()
                                }
                            }
                            .swipeActions {
                                Button(role: .destructive) {
                                    viewModel.removePairedServer(server.serverDeviceId)
                                } label: {
                                    Label("移除", systemImage: "trash")
                                }
                            }
                        }
                    }
                }

                Section("本地记录") {
                    Button("清空文件传输记录", role: .destructive) {
                        viewModel.clearHistory()
                    }
                    Button("清空文本消息记录", role: .destructive) {
                        viewModel.clearMessages()
                    }
                }
            }
            .navigationTitle("设备与设置")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .onAppear {
                nameInput = viewModel.deviceName
            }
        }
    }
}

private struct ShareFileWrapper: Identifiable {
    let id = UUID()
    let url: URL
}

private struct ActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
