package com.landrop.app.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.landrop.app.data.FileStorageHelper
import com.landrop.app.data.LanDropClient
import com.landrop.app.data.SettingsStore
import com.landrop.app.model.ActiveTransferItem
import com.landrop.app.model.ClipboardMessage
import com.landrop.app.model.IncomingOffer
import com.landrop.app.model.OfferFileItem
import com.landrop.app.model.PairedServer
import com.landrop.app.model.QrPairingPayload
import com.landrop.app.model.TransferDirection
import com.landrop.app.model.TransferHistoryItem
import com.landrop.app.model.TransferStatus
import com.landrop.app.model.toOfferFiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}

data class LanDropUiState(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val activeServer: PairedServer? = null,
    val pairedServers: List<PairedServer> = emptyList(),
    val deviceName: String = "",
    val autoAccept: Boolean = false,
    val saveTreeUri: String? = null,
    val incomingOffers: List<IncomingOffer> = emptyList(),
    val activeTransfers: List<ActiveTransferItem> = emptyList(),
    val history: List<TransferHistoryItem> = emptyList(),
    val messages: List<ClipboardMessage> = emptyList(),
    val pendingSharedUris: List<Uri> = emptyList(),
    val isPairing: Boolean = false,
    val statusBanner: String? = null
)

class LanDropViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SettingsStore(application)
    private val storageHelper = FileStorageHelper(application)
    private val client = LanDropClient()

    private val _uiState = MutableStateFlow(
        LanDropUiState(
            pairedServers = store.getPairedServers(),
            deviceName = store.getDeviceName(),
            autoAccept = store.isAutoAccept(),
            saveTreeUri = store.getSaveTreeUri(),
            history = store.getHistory(),
            messages = store.getMessages()
        )
    )
    val uiState: StateFlow<LanDropUiState> = _uiState.asStateFlow()

    private var webSocket: WebSocket? = null
    private val pendingOutgoingResponses = ConcurrentHashMap<String, CompletableDeferred<Pair<Boolean, String>>>()

    init {
        // Automatically reconnect to the most recently used PC if available
        val recent = store.getPairedServers().firstOrNull()
        if (recent != null) {
            connectToServer(recent, silent = true)
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    private fun postBanner(msg: String) {
        _uiState.update { it.copy(statusBanner = msg) }
    }

    fun pairFromQrText(rawText: String, onSuccess: () -> Unit = {}) {
        val payload = QrPairingPayload.parse(rawText)
        if (payload == null) {
            postBanner("无效的 LanDrop 二维码或配对码")
            return
        }
        if (_uiState.value.isPairing) return

        viewModelScope.launch {
            _uiState.update { it.copy(isPairing = true) }
            try {
                val paired = client.pairWithQr(
                    payload = payload,
                    deviceId = store.getDeviceId(),
                    deviceName = store.getDeviceName()
                )
                val updatedServers = store.upsertPairedServer(paired)
                _uiState.update {
                    it.copy(
                        isPairing = false,
                        pairedServers = updatedServers
                    )
                }
                connectToServer(paired)
                postBanner("配对成功：${paired.serverDeviceName}")
                onSuccess()
            } catch (e: Exception) {
                _uiState.update { it.copy(isPairing = false) }
                postBanner("配对失败：${e.message ?: "请检查是否在同一局域网"}")
            }
        }
    }

    fun connectToServer(server: PairedServer, silent: Boolean = false) {
        disconnect(clearActive = false)
        _uiState.update {
            it.copy(
                activeServer = server,
                connectionState = ConnectionState.CONNECTING
            )
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val updated = server.copy(lastConnectedAt = System.currentTimeMillis())
                val list = store.upsertPairedServer(updated)
                _uiState.update {
                    it.copy(
                        activeServer = updated,
                        pairedServers = list,
                        connectionState = ConnectionState.CONNECTED
                    )
                }
                if (!silent) {
                    postBanner("已连接到 ${updated.serverDeviceName}")
                }
                // Flush any files shared into LanDrop before connection completed
                val queued = _uiState.value.pendingSharedUris
                if (queued.isNotEmpty()) {
                    _uiState.update { it.copy(pendingSharedUris = emptyList()) }
                    sendFiles(queued)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleWsMessage(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (this@LanDropViewModel.webSocket === webSocket) {
                    this@LanDropViewModel.webSocket = null
                    _uiState.update { it.copy(connectionState = ConnectionState.DISCONNECTED) }
                    if (!silent) {
                        val hint = if (response?.code == 401) "配对已失效，请重新扫码" else (t.message ?: "连接断开")
                        postBanner("连接中断：$hint")
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (this@LanDropViewModel.webSocket === webSocket) {
                    this@LanDropViewModel.webSocket = null
                    _uiState.update { it.copy(connectionState = ConnectionState.DISCONNECTED) }
                }
            }
        }

        webSocket = client.openWebSocket(server, listener)
    }

    fun disconnect(clearActive: Boolean = true) {
        webSocket?.close(1000, "User disconnect")
        webSocket = null
        pendingOutgoingResponses.values.forEach { it.complete(false to "连接已断开") }
        pendingOutgoingResponses.clear()
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.DISCONNECTED,
                activeServer = if (clearActive) null else it.activeServer
            )
        }
    }

    fun removePairedServer(serverDeviceId: String) {
        if (_uiState.value.activeServer?.serverDeviceId == serverDeviceId) {
            disconnect(clearActive = true)
        }
        val list = store.removePairedServer(serverDeviceId)
        _uiState.update { it.copy(pairedServers = list) }
    }

    fun enqueueSharedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (_uiState.value.connectionState == ConnectionState.CONNECTED) {
            sendFiles(uris)
        } else {
            _uiState.update { it.copy(pendingSharedUris = it.pendingSharedUris + uris) }
            postBanner("已加入 ${uris.size} 个待发文件，连接电脑后将自动发送")
        }
    }

    fun sendFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val server = _uiState.value.activeServer
        val ws = webSocket
        if (server == null || ws == null || _uiState.value.connectionState != ConnectionState.CONNECTED) {
            postBanner("请先扫码或连接电脑端")
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val transferId = UUID.randomUUID().toString()
            val items = uris.map { uri ->
                val meta = storageHelper.queryUriMeta(uri)
                OfferFileItem(
                    fileId = UUID.randomUUID().toString(),
                    name = meta.name,
                    size = meta.size,
                    mimeType = meta.mimeType
                ) to uri
            }

            // Show waiting items in active queue
            items.forEach { (fileItem, _) ->
                upsertActiveTransfer(
                    ActiveTransferItem(
                        transferId = transferId,
                        fileId = fileItem.fileId,
                        fileName = fileItem.name,
                        direction = TransferDirection.PHONE_TO_PC,
                        bytesTransferred = 0L,
                        totalBytes = fileItem.size,
                        speedBps = 0L,
                        status = TransferStatus.WAITING_CONFIRM
                    )
                )
            }

            val deferred = CompletableDeferred<Pair<Boolean, String>>()
            pendingOutgoingResponses[transferId] = deferred
            ws.send(client.buildOfferRequestJson(transferId, items.map { it.first }))

            val decision = withTimeoutOrNull(120_000L) { deferred.await() }
            pendingOutgoingResponses.remove(transferId)

            if (decision == null || !decision.first) {
                val reason = decision?.second?.ifBlank { "电脑端拒绝或超时未确认" } ?: "电脑端超时未确认"
                items.forEach { (fileItem, _) ->
                    upsertActiveTransfer(
                        ActiveTransferItem(
                            transferId = transferId,
                            fileId = fileItem.fileId,
                            fileName = fileItem.name,
                            direction = TransferDirection.PHONE_TO_PC,
                            bytesTransferred = 0L,
                            totalBytes = fileItem.size,
                            speedBps = 0L,
                            status = TransferStatus.DECLINED,
                            error = reason
                        )
                    )
                    recordHistory(
                        TransferHistoryItem(
                            id = UUID.randomUUID().toString(),
                            transferId = transferId,
                            fileId = fileItem.fileId,
                            fileName = fileItem.name,
                            size = fileItem.size,
                            direction = TransferDirection.PHONE_TO_PC,
                            peerName = server.serverDeviceName,
                            status = TransferStatus.DECLINED,
                            error = reason
                        )
                    )
                }
                postBanner(reason)
                return@launch
            }

            val cr = getApplication<Application>().contentResolver
            for ((fileItem, uri) in items) {
                upsertActiveTransfer(
                    ActiveTransferItem(
                        transferId = transferId,
                        fileId = fileItem.fileId,
                        fileName = fileItem.name,
                        direction = TransferDirection.PHONE_TO_PC,
                        bytesTransferred = 0L,
                        totalBytes = fileItem.size,
                        speedBps = 0L,
                        status = TransferStatus.TRANSFERRING
                    )
                )
                try {
                    val result = client.uploadFileStreaming(
                        server = server,
                        transferId = transferId,
                        file = fileItem,
                        uri = uri,
                        contentResolver = cr
                    ) { sent, total, speed ->
                        upsertActiveTransfer(
                            ActiveTransferItem(
                                transferId = transferId,
                                fileId = fileItem.fileId,
                                fileName = fileItem.name,
                                direction = TransferDirection.PHONE_TO_PC,
                                bytesTransferred = sent,
                                totalBytes = total,
                                speedBps = speed,
                                status = TransferStatus.TRANSFERRING
                            )
                        )
                    }

                    upsertActiveTransfer(
                        ActiveTransferItem(
                            transferId = transferId,
                            fileId = fileItem.fileId,
                            fileName = result.savedName,
                            direction = TransferDirection.PHONE_TO_PC,
                            bytesTransferred = result.bytesTransferred,
                            totalBytes = result.bytesTransferred,
                            speedBps = 0L,
                            status = TransferStatus.COMPLETED,
                            sha256 = result.sha256,
                            verified = result.verified
                        )
                    )
                    recordHistory(
                        TransferHistoryItem(
                            id = UUID.randomUUID().toString(),
                            transferId = transferId,
                            fileId = fileItem.fileId,
                            fileName = result.savedName,
                            size = result.bytesTransferred,
                            direction = TransferDirection.PHONE_TO_PC,
                            peerName = server.serverDeviceName,
                            status = TransferStatus.COMPLETED,
                            sha256 = result.sha256,
                            verified = result.verified
                        )
                    )
                } catch (e: Exception) {
                    val errMsg = e.message ?: "上传失败"
                    upsertActiveTransfer(
                        ActiveTransferItem(
                            transferId = transferId,
                            fileId = fileItem.fileId,
                            fileName = fileItem.name,
                            direction = TransferDirection.PHONE_TO_PC,
                            bytesTransferred = 0L,
                            totalBytes = fileItem.size,
                            speedBps = 0L,
                            status = TransferStatus.FAILED,
                            error = errMsg
                        )
                    )
                    recordHistory(
                        TransferHistoryItem(
                            id = UUID.randomUUID().toString(),
                            transferId = transferId,
                            fileId = fileItem.fileId,
                            fileName = fileItem.name,
                            size = fileItem.size,
                            direction = TransferDirection.PHONE_TO_PC,
                            peerName = server.serverDeviceName,
                            status = TransferStatus.FAILED,
                            error = errMsg
                        )
                    )
                    postBanner("发送失败：${fileItem.name} ($errMsg)")
                }
            }
        }
    }

    fun respondIncomingOffer(offer: IncomingOffer, accepted: Boolean) {
        _uiState.update { state ->
            state.copy(incomingOffers = state.incomingOffers.filterNot { it.transferId == offer.transferId })
        }
        val ws = webSocket ?: return
        ws.send(
            client.buildOfferResponseJson(
                transferId = offer.transferId,
                accepted = accepted,
                reason = if (accepted) "" else "手机端已拒绝接收"
            )
        )
        if (!accepted) {
            offer.files.forEach { f ->
                recordHistory(
                    TransferHistoryItem(
                        id = UUID.randomUUID().toString(),
                        transferId = offer.transferId,
                        fileId = f.fileId,
                        fileName = f.name,
                        size = f.size,
                        direction = TransferDirection.PC_TO_PHONE,
                        peerName = offer.senderName,
                        status = TransferStatus.DECLINED,
                        error = "已拒绝接收"
                    )
                )
            }
            return
        }
        startDownloadingOffer(offer)
    }

    private fun startDownloadingOffer(offer: IncomingOffer) {
        val server = _uiState.value.activeServer ?: return
        val treeUri = store.getSaveTreeUri()

        viewModelScope.launch(Dispatchers.IO) {
            for (file in offer.files) {
                upsertActiveTransfer(
                    ActiveTransferItem(
                        transferId = offer.transferId,
                        fileId = file.fileId,
                        fileName = file.name,
                        direction = TransferDirection.PC_TO_PHONE,
                        bytesTransferred = 0L,
                        totalBytes = file.size,
                        speedBps = 0L,
                        status = TransferStatus.TRANSFERRING
                    )
                )
                try {
                    val target = storageHelper.createDownloadTarget(file.name, file.mimeType, treeUri)
                    val result = client.downloadFileStreaming(
                        server = server,
                        transferId = offer.transferId,
                        file = file,
                        target = target
                    ) { received, total, speed ->
                        upsertActiveTransfer(
                            ActiveTransferItem(
                                transferId = offer.transferId,
                                fileId = file.fileId,
                                fileName = file.name,
                                direction = TransferDirection.PC_TO_PHONE,
                                bytesTransferred = received,
                                totalBytes = total,
                                speedBps = speed,
                                status = TransferStatus.TRANSFERRING
                            )
                        )
                        webSocket?.send(
                            client.buildProgressJson(
                                transferId = offer.transferId,
                                fileId = file.fileId,
                                fileName = file.name,
                                direction = TransferDirection.PC_TO_PHONE.wire,
                                bytesTransferred = received,
                                totalBytes = total,
                                speedBps = speed
                            )
                        )
                    }

                    upsertActiveTransfer(
                        ActiveTransferItem(
                            transferId = offer.transferId,
                            fileId = file.fileId,
                            fileName = file.name,
                            direction = TransferDirection.PC_TO_PHONE,
                            bytesTransferred = result.bytesTransferred,
                            totalBytes = result.bytesTransferred,
                            speedBps = 0L,
                            status = TransferStatus.COMPLETED,
                            sha256 = result.sha256,
                            verified = result.verified
                        )
                    )
                    webSocket?.send(
                        client.buildFileCompleteJson(
                            transferId = offer.transferId,
                            fileId = file.fileId,
                            sha256 = result.sha256,
                            verified = result.verified,
                            status = "completed"
                        )
                    )
                    recordHistory(
                        TransferHistoryItem(
                            id = UUID.randomUUID().toString(),
                            transferId = offer.transferId,
                            fileId = file.fileId,
                            fileName = file.name,
                            size = result.bytesTransferred,
                            direction = TransferDirection.PC_TO_PHONE,
                            peerName = offer.senderName,
                            status = TransferStatus.COMPLETED,
                            sha256 = result.sha256,
                            verified = result.verified,
                            savedDisplayPath = result.displayPath
                        )
                    )
                    postBanner("接收完成：${file.name}（SHA-256 校验通过）")
                } catch (e: Exception) {
                    val errMsg = e.message ?: "下载失败"
                    upsertActiveTransfer(
                        ActiveTransferItem(
                            transferId = offer.transferId,
                            fileId = file.fileId,
                            fileName = file.name,
                            direction = TransferDirection.PC_TO_PHONE,
                            bytesTransferred = 0L,
                            totalBytes = file.size,
                            speedBps = 0L,
                            status = TransferStatus.FAILED,
                            error = errMsg
                        )
                    )
                    webSocket?.send(
                        client.buildFileCompleteJson(
                            transferId = offer.transferId,
                            fileId = file.fileId,
                            sha256 = "",
                            verified = false,
                            status = "failed",
                            error = errMsg
                        )
                    )
                    recordHistory(
                        TransferHistoryItem(
                            id = UUID.randomUUID().toString(),
                            transferId = offer.transferId,
                            fileId = file.fileId,
                            fileName = file.name,
                            size = file.size,
                            direction = TransferDirection.PC_TO_PHONE,
                            peerName = offer.senderName,
                            status = TransferStatus.FAILED,
                            error = errMsg
                        )
                    )
                    postBanner("接收失败：${file.name} ($errMsg)")
                }
            }
        }
    }

    fun sendClipboardText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val ws = webSocket
        if (ws == null || _uiState.value.connectionState != ConnectionState.CONNECTED) {
            postBanner("请先连接电脑端后再发送文本")
            return
        }
        val msg = ClipboardMessage(
            id = UUID.randomUUID().toString(),
            text = text,
            senderName = store.getDeviceName(),
            senderPlatform = "android",
            isOutgoing = true,
            timestamp = System.currentTimeMillis()
        )
        ws.send(client.buildClipboardMessageJson(msg.id, msg.text, msg.senderName, msg.timestamp))
        val updated = store.addMessage(msg)
        _uiState.update { it.copy(messages = updated) }
        postBanner("已发送到电脑")
    }

    fun sendPhoneClipboardNow() {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(getApplication())?.toString().orEmpty()
        } else {
            ""
        }
        if (text.isBlank()) {
            postBanner("手机剪贴板当前为空")
            return
        }
        sendClipboardText(text)
    }

    fun copyToPhoneClipboard(text: String) {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("LanDrop", text))
        postBanner("已复制到手机剪贴板")
    }

    fun updateDeviceName(name: String) {
        if (name.isBlank()) return
        store.setDeviceName(name)
        _uiState.update { it.copy(deviceName = store.getDeviceName()) }
        postBanner("设备名称已更新")
    }

    fun setAutoAccept(enabled: Boolean) {
        store.setAutoAccept(enabled)
        _uiState.update { it.copy(autoAccept = enabled) }
    }

    fun setSaveDirectoryTreeUri(uri: Uri?) {
        if (uri != null) {
            try {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
                // ignore if provider does not grant persistable permission
            }
            store.setSaveTreeUri(uri.toString())
            _uiState.update { it.copy(saveTreeUri = uri.toString()) }
            postBanner("已设置自定义保存目录")
        } else {
            store.setSaveTreeUri(null)
            _uiState.update { it.copy(saveTreeUri = null) }
            postBanner("已恢复默认目录：Downloads/LanDrop")
        }
    }

    fun clearHistory() {
        store.clearHistory()
        _uiState.update { it.copy(history = emptyList()) }
    }

    fun clearMessages() {
        store.clearMessages()
        _uiState.update { it.copy(messages = emptyList()) }
    }

    private fun handleWsMessage(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (obj.optString("type")) {
            "connected" -> {
                val arr = obj.optJSONArray("messages")
                if (arr != null) {
                    for (i in arr.length() - 1 downTo 0) {
                        val mObj = arr.optJSONObject(i) ?: continue
                        val isOut = mObj.optString("senderPlatform") == "android"
                        val msg = ClipboardMessage.fromJson(mObj, forceOutgoing = isOut)
                        store.addMessage(msg)
                    }
                    _uiState.update { it.copy(messages = store.getMessages()) }
                }
            }

            "offer_response" -> {
                val transferId = obj.optString("transferId", "")
                val accepted = obj.optBoolean("accepted", false)
                val reason = obj.optString("reason", "")
                pendingOutgoingResponses[transferId]?.complete(accepted to reason)
            }

            "offer_request" -> {
                val direction = obj.optString("direction", "")
                if (direction != "pc_to_phone") return
                val transferId = obj.optString("transferId", UUID.randomUUID().toString())
                val senderName = obj.optString("senderName", _uiState.value.activeServer?.serverDeviceName ?: "电脑端")
                val files = obj.optJSONArray("files")?.toOfferFiles().orEmpty()
                if (files.isEmpty()) return

                val offer = IncomingOffer(transferId = transferId, senderName = senderName, files = files)
                if (store.isAutoAccept()) {
                    webSocket?.send(client.buildOfferResponseJson(transferId, accepted = true))
                    startDownloadingOffer(offer)
                } else {
                    _uiState.update { it.copy(incomingOffers = listOf(offer) + it.incomingOffers) }
                    postBanner("收到来自 $senderName 的 ${files.size} 个文件，请确认接收")
                }
            }

            "clipboard_message" -> {
                val msg = ClipboardMessage.fromJson(obj, forceOutgoing = false)
                val updated = store.addMessage(msg)
                _uiState.update { it.copy(messages = updated) }
                postBanner("收到来自 ${msg.senderName.ifBlank { "电脑" }} 的文本消息")
            }

            "device_revoked" -> {
                val id = _uiState.value.activeServer?.serverDeviceId
                if (id != null) {
                    removePairedServer(id)
                } else {
                    disconnect(clearActive = true)
                }
                postBanner("电脑端已移除本机配对，请重新扫码")
            }
        }
    }

    private fun upsertActiveTransfer(item: ActiveTransferItem) {
        _uiState.update { state ->
            val list = state.activeTransfers.toMutableList()
            val idx = list.indexOfFirst { it.key == item.key }
            if (idx >= 0) {
                list[idx] = item
            } else {
                list.add(0, item)
            }
            state.copy(activeTransfers = list.take(30))
        }
    }

    private fun recordHistory(item: TransferHistoryItem) {
        val updated = store.addHistory(item)
        _uiState.update { it.copy(history = updated) }
    }

    override fun onCleared() {
        super.onCleared()
        disconnect(clearActive = false)
    }
}
