package com.landrop.app.model

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

data class QrPairingPayload(
    val app: String,
    val version: Int,
    val host: String,
    val hosts: List<String>,
    val port: Int,
    val pairToken: String,
    val deviceId: String,
    val deviceName: String
) {
    fun candidateHosts(): List<String> {
        val list = mutableListOf<String>()
        if (host.isNotBlank()) list.add(host.trim())
        for (h in hosts) {
            val trimmed = h.trim()
            if (trimmed.isNotBlank() && trimmed !in list) {
                list.add(trimmed)
            }
        }
        return list
    }

    companion object {
        fun parse(raw: String): QrPairingPayload? {
            val trimmed = raw.trim()
            if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
                return parseUrl(trimmed)
            }
            return parseJson(trimmed)
        }

        private fun parseUrl(rawUrl: String): QrPairingPayload? {
            return try {
                val uri = URI(rawUrl)
                val query = uri.rawQuery ?: return null
                val params = mutableMapOf<String, String>()
                for (pair in query.split("&")) {
                    val idx = pair.indexOf('=')
                    if (idx <= 0) continue
                    val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                    val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                    params[k] = v
                }
                val app = params["app"].orEmpty()
                if (app != "LanDrop") return null
                val host = params["host"]?.takeIf { it.isNotBlank() } ?: uri.host.orEmpty()
                val port = params["port"]?.toIntOrNull() ?: uri.port
                val pairToken = params["pairToken"].orEmpty().trim()
                if (host.isBlank() || port <= 0 || pairToken.isBlank()) return null

                val hosts = params["hosts"]
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?.toMutableList()
                    ?: mutableListOf()
                if (host !in hosts) hosts.add(0, host)

                QrPairingPayload(
                    app = app,
                    version = params["v"]?.toIntOrNull() ?: 1,
                    host = host,
                    hosts = hosts,
                    port = port,
                    pairToken = pairToken,
                    deviceId = params["deviceId"].orEmpty(),
                    deviceName = params["deviceName"]?.takeIf { it.isNotBlank() } ?: "电脑端"
                )
            } catch (_: Exception) {
                null
            }
        }

        private fun parseJson(raw: String): QrPairingPayload? {
            return try {
                val obj = JSONObject(raw)
                val app = obj.optString("app", "")
                if (app != "LanDrop") return null
                val host = obj.optString("host", "").trim()
                val port = obj.optInt("port", 0)
                val pairToken = obj.optString("pairToken", "").trim()
                if (host.isEmpty() || port <= 0 || pairToken.isEmpty()) return null

                val hostsArr = obj.optJSONArray("hosts")
                val hosts = mutableListOf<String>()
                if (hostsArr != null) {
                    for (i in 0 until hostsArr.length()) {
                        val h = hostsArr.optString(i, "").trim()
                        if (h.isNotEmpty()) hosts.add(h)
                    }
                }
                if (host !in hosts) hosts.add(0, host)

                QrPairingPayload(
                    app = app,
                    version = obj.optInt("v", 1),
                    host = host,
                    hosts = hosts,
                    port = port,
                    pairToken = pairToken,
                    deviceId = obj.optString("deviceId", ""),
                    deviceName = obj.optString("deviceName", "电脑端")
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

data class PairedServer(
    val serverDeviceId: String,
    val serverDeviceName: String,
    val host: String,
    val port: Int,
    val authToken: String,
    val lastConnectedAt: Long = System.currentTimeMillis()
) {
    val baseUrl: String get() = "http://$host:$port"
    val wsUrl: String get() = "ws://$host:$port/ws?token=$authToken"

    fun toJson(): JSONObject = JSONObject().apply {
        put("serverDeviceId", serverDeviceId)
        put("serverDeviceName", serverDeviceName)
        put("host", host)
        put("port", port)
        put("authToken", authToken)
        put("lastConnectedAt", lastConnectedAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): PairedServer = PairedServer(
            serverDeviceId = obj.optString("serverDeviceId", ""),
            serverDeviceName = obj.optString("serverDeviceName", "电脑端"),
            host = obj.optString("host", ""),
            port = obj.optInt("port", 52525),
            authToken = obj.optString("authToken", ""),
            lastConnectedAt = obj.optLong("lastConnectedAt", System.currentTimeMillis())
        )
    }
}

data class OfferFileItem(
    val fileId: String,
    val name: String,
    val size: Long,
    val mimeType: String = "application/octet-stream"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("fileId", fileId)
        put("name", name)
        put("size", size)
        put("mimeType", mimeType)
    }

    companion object {
        fun fromJson(obj: JSONObject): OfferFileItem = OfferFileItem(
            fileId = obj.optString("fileId", ""),
            name = obj.optString("name", "file"),
            size = obj.optLong("size", 0L),
            mimeType = obj.optString("mimeType", "application/octet-stream")
        )
    }
}

data class IncomingOffer(
    val transferId: String,
    val senderName: String,
    val files: List<OfferFileItem>
) {
    val totalSize: Long get() = files.sumOf { it.size }
}

enum class TransferDirection(val wire: String) {
    PHONE_TO_PC("phone_to_pc"),
    PC_TO_PHONE("pc_to_phone");

    companion object {
        fun fromWire(value: String): TransferDirection =
            if (value == "pc_to_phone") PC_TO_PHONE else PHONE_TO_PC
    }
}

enum class TransferStatus(val wire: String) {
    WAITING_CONFIRM("waiting_confirm"),
    TRANSFERRING("transferring"),
    COMPLETED("completed"),
    FAILED("failed"),
    DECLINED("declined");

    companion object {
        fun fromWire(value: String): TransferStatus =
            entries.firstOrNull { it.wire == value } ?: FAILED
    }
}

data class ActiveTransferItem(
    val transferId: String,
    val fileId: String,
    val fileName: String,
    val direction: TransferDirection,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBps: Long,
    val status: TransferStatus,
    val sha256: String = "",
    val verified: Boolean = false,
    val error: String = "",
    val timestamp: Long = System.currentTimeMillis()
) {
    val key: String get() = "$transferId:$fileId"
    val progress: Float
        get() = when {
            status == TransferStatus.COMPLETED -> 1f
            totalBytes <= 0L -> 0f
            else -> (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }
}

data class TransferHistoryItem(
    val id: String,
    val transferId: String,
    val fileId: String,
    val fileName: String,
    val size: Long,
    val direction: TransferDirection,
    val peerName: String,
    val status: TransferStatus,
    val sha256: String = "",
    val verified: Boolean = false,
    val savedDisplayPath: String = "",
    val savedUri: String = "",
    val mimeType: String = "",
    val error: String = "",
    val timestamp: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("transferId", transferId)
        put("fileId", fileId)
        put("fileName", fileName)
        put("size", size)
        put("direction", direction.wire)
        put("peerName", peerName)
        put("status", status.wire)
        put("sha256", sha256)
        put("verified", verified)
        put("savedDisplayPath", savedDisplayPath)
        put("savedUri", savedUri)
        put("mimeType", mimeType)
        put("error", error)
        put("timestamp", timestamp)
    }

    companion object {
        fun fromJson(obj: JSONObject): TransferHistoryItem = TransferHistoryItem(
            id = obj.optString("id", ""),
            transferId = obj.optString("transferId", ""),
            fileId = obj.optString("fileId", ""),
            fileName = obj.optString("fileName", "file"),
            size = obj.optLong("size", 0L),
            direction = TransferDirection.fromWire(obj.optString("direction", "phone_to_pc")),
            peerName = obj.optString("peerName", "电脑端"),
            status = TransferStatus.fromWire(obj.optString("status", "completed")),
            sha256 = obj.optString("sha256", ""),
            verified = obj.optBoolean("verified", false),
            savedDisplayPath = obj.optString("savedDisplayPath", ""),
            savedUri = obj.optString("savedUri", ""),
            mimeType = obj.optString("mimeType", ""),
            error = obj.optString("error", ""),
            timestamp = obj.optLong("timestamp", System.currentTimeMillis())
        )
    }
}

data class ClipboardMessage(
    val id: String,
    val text: String,
    val senderName: String,
    val senderPlatform: String,
    val isOutgoing: Boolean,
    val timestamp: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("text", text)
        put("senderName", senderName)
        put("senderPlatform", senderPlatform)
        put("isOutgoing", isOutgoing)
        put("timestamp", timestamp)
    }

    companion object {
        fun fromJson(obj: JSONObject, forceOutgoing: Boolean? = null): ClipboardMessage = ClipboardMessage(
            id = obj.optString("id", ""),
            text = obj.optString("text", ""),
            senderName = obj.optString("senderName", ""),
            senderPlatform = obj.optString("senderPlatform", "desktop"),
            isOutgoing = forceOutgoing ?: obj.optBoolean("isOutgoing", false),
            timestamp = obj.optLong("timestamp", System.currentTimeMillis())
        )
    }
}

fun JSONArray.toOfferFiles(): List<OfferFileItem> {
    val result = mutableListOf<OfferFileItem>()
    for (i in 0 until length()) {
        val obj = optJSONObject(i) ?: continue
        result.add(OfferFileItem.fromJson(obj))
    }
    return result
}

fun formatByteSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe < 1024L) return "$safe B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = safe / 1024.0
    var idx = 0
    while (value >= 1024.0 && idx < units.lastIndex) {
        value /= 1024.0
        idx += 1
    }
    return if (value >= 100.0) {
        String.format("%.0f %s", value, units[idx])
    } else {
        String.format("%.1f %s", value, units[idx])
    }
}

fun ByteArray.toHexString(): String {
    val sb = StringBuilder(size * 2)
    for (b in this) {
        sb.append(String.format("%02x", b))
    }
    return sb.toString()
}
