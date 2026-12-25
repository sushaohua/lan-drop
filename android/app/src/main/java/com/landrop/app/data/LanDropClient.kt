package com.landrop.app.data

import android.content.ContentResolver
import android.net.Uri
import com.landrop.app.model.OfferFileItem
import com.landrop.app.model.PairedServer
import com.landrop.app.model.QrPairingPayload
import com.landrop.app.model.toHexString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UploadResult(
    val sha256: String,
    val verified: Boolean,
    val savedName: String,
    val bytesTransferred: Long
)

data class DownloadResult(
    val sha256: String,
    val verified: Boolean,
    val displayPath: String,
    val savedUri: String,
    val bytesTransferred: Long
)

class LanDropClient {
    private val probeClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    private val transferClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun pairWithQr(
        payload: QrPairingPayload,
        deviceId: String,
        deviceName: String
    ): PairedServer = withContext(Dispatchers.IO) {
        val candidates = payload.candidateHosts()
        var reachableHost: String? = null

        for (host in candidates) {
            val req = Request.Builder()
                .url("http://$host:${payload.port}/api/health")
                .get()
                .build()
            try {
                probeClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        reachableHost = host
                    }
                }
            } catch (_: Exception) {
                // try next NIC address
            }
            if (reachableHost != null) break
        }

        val targetHost = reachableHost ?: payload.host
        val bodyJson = JSONObject().apply {
            put("pairToken", payload.pairToken)
            put("deviceId", deviceId)
            put("deviceName", deviceName)
            put("platform", "android")
        }

        val req = Request.Builder()
            .url("http://$targetHost:${payload.port}/api/pair")
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        transferClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            if (!resp.isSuccessful || obj == null) {
                val msg = obj?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "配对失败 (HTTP ${resp.code})"
                throw IOException(msg)
            }
            PairedServer(
                serverDeviceId = obj.optString("serverDeviceId", payload.deviceId),
                serverDeviceName = obj.optString("serverDeviceName", payload.deviceName),
                host = targetHost,
                port = payload.port,
                authToken = obj.getString("authToken"),
                lastConnectedAt = System.currentTimeMillis()
            )
        }
    }

    suspend fun pingServer(server: PairedServer): Boolean = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${server.baseUrl}/api/ping")
            .header("Authorization", "Bearer ${server.authToken}")
            .get()
            .build()
        try {
            probeClient.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    fun openWebSocket(server: PairedServer, listener: WebSocketListener): WebSocket {
        val req = Request.Builder()
            .url(server.wsUrl)
            .build()
        return transferClient.newWebSocket(req, listener)
    }

    fun buildOfferRequestJson(transferId: String, files: List<OfferFileItem>): String {
        val arr = JSONArray()
        files.forEach { arr.put(it.toJson()) }
        return JSONObject().apply {
            put("type", "offer_request")
            put("transferId", transferId)
            put("direction", "phone_to_pc")
            put("files", arr)
        }.toString()
    }

    fun buildOfferResponseJson(transferId: String, accepted: Boolean, reason: String = ""): String {
        return JSONObject().apply {
            put("type", "offer_response")
            put("transferId", transferId)
            put("accepted", accepted)
            put("reason", reason)
        }.toString()
    }

    fun buildProgressJson(
        transferId: String,
        fileId: String,
        fileName: String,
        direction: String,
        bytesTransferred: Long,
        totalBytes: Long,
        speedBps: Long
    ): String {
        return JSONObject().apply {
            put("type", "transfer_progress")
            put("transferId", transferId)
            put("fileId", fileId)
            put("fileName", fileName)
            put("direction", direction)
            put("bytesTransferred", bytesTransferred)
            put("totalBytes", totalBytes)
            put("speedBps", speedBps)
        }.toString()
    }

    fun buildFileCompleteJson(
        transferId: String,
        fileId: String,
        sha256: String,
        verified: Boolean,
        status: String,
        error: String = ""
    ): String {
        return JSONObject().apply {
            put("type", "file_complete")
            put("transferId", transferId)
            put("fileId", fileId)
            put("sha256", sha256)
            put("verified", verified)
            put("status", status)
            put("error", error)
        }.toString()
    }

    fun buildClipboardMessageJson(id: String, text: String, senderName: String, timestamp: Long): String {
        return JSONObject().apply {
            put("type", "clipboard_message")
            put("id", id)
            put("text", text)
            put("senderName", senderName)
            put("senderPlatform", "android")
            put("timestamp", timestamp)
        }.toString()
    }

    suspend fun uploadFileStreaming(
        server: PairedServer,
        transferId: String,
        file: OfferFileItem,
        uri: Uri,
        contentResolver: ContentResolver,
        onProgress: (bytesTransferred: Long, totalBytes: Long, speedBps: Long) -> Unit
    ): UploadResult = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        var totalSent = 0L

        val streamingBody = object : RequestBody() {
            override fun contentType() = (file.mimeType.ifBlank { "application/octet-stream" }).toMediaType()
            override fun contentLength(): Long = if (file.size > 0L) file.size else -1L

            override fun writeTo(sink: BufferedSink) {
                val input = contentResolver.openInputStream(uri)
                    ?: throw IOException("无法读取文件: ${file.name}")
                val buffer = ByteArray(64 * 1024)
                val startedAt = System.currentTimeMillis()
                var lastEmit = 0L

                input.use { stream ->
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        sink.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        totalSent += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L) {
                            lastEmit = now
                            val elapsedSec = ((now - startedAt).coerceAtLeast(50L)) / 1000.0
                            val speed = (totalSent / elapsedSec).toLong()
                            onProgress(totalSent, maxOf(file.size, totalSent), speed)
                        }
                    }
                    sink.flush()
                    val elapsedSec = ((System.currentTimeMillis() - startedAt).coerceAtLeast(50L)) / 1000.0
                    onProgress(totalSent, maxOf(file.size, totalSent), (totalSent / elapsedSec).toLong())
                }
            }
        }

        val encodedName = URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
        val uploadReq = Request.Builder()
            .url("${server.baseUrl}/api/upload/$transferId/${file.fileId}")
            .header("Authorization", "Bearer ${server.authToken}")
            .header("X-File-Name", encodedName)
            .header("X-File-Size", file.size.toString())
            .put(streamingBody)
            .build()

        val serverSha256 = transferClient.newCall(uploadReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            if (!resp.isSuccessful || obj == null) {
                val msg = obj?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "上传失败 (HTTP ${resp.code})"
                throw IOException(msg)
            }
            obj.optString("sha256", "")
        }

        val clientSha256 = digest.digest().toHexString()

        // Two-phase commit: verify client SHA-256 matches server SHA-256
        val commitBody = JSONObject().put("sha256", clientSha256).toString()
        val commitReq = Request.Builder()
            .url("${server.baseUrl}/api/upload/$transferId/${file.fileId}/commit")
            .header("Authorization", "Bearer ${server.authToken}")
            .post(commitBody.toRequestBody(jsonMediaType))
            .build()

        transferClient.newCall(commitReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            if (!resp.isSuccessful || obj == null) {
                val msg = obj?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "SHA-256 校验失败 (HTTP ${resp.code})"
                throw IOException(msg)
            }
            val verified = obj.optBoolean("verified", false) && clientSha256.equals(serverSha256, ignoreCase = true)
            UploadResult(
                sha256 = clientSha256,
                verified = verified,
                savedName = obj.optString("savedName", file.name),
                bytesTransferred = totalSent
            )
        }
    }

    suspend fun downloadFileStreaming(
        server: PairedServer,
        transferId: String,
        file: OfferFileItem,
        target: DownloadTarget,
        onProgress: (bytesTransferred: Long, totalBytes: Long, speedBps: Long) -> Unit
    ): DownloadResult = withContext(Dispatchers.IO) {
        val dlReq = Request.Builder()
            .url("${server.baseUrl}/api/download/$transferId/${file.fileId}")
            .header("Authorization", "Bearer ${server.authToken}")
            .get()
            .build()

        val digest = MessageDigest.getInstance("SHA-256")
        var totalRead = 0L

        try {
            transferClient.newCall(dlReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("下载失败 (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IOException("下载响应体为空")
                val expectedTotal = body.contentLength().takeIf { it > 0L } ?: file.size
                val buffer = ByteArray(64 * 1024)
                val startedAt = System.currentTimeMillis()
                var lastEmit = 0L

                target.openOutputStream().use { out ->
                    body.byteStream().use { input ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            totalRead += read

                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 120L) {
                                lastEmit = now
                                val elapsedSec = ((now - startedAt).coerceAtLeast(50L)) / 1000.0
                                onProgress(totalRead, maxOf(expectedTotal, totalRead), (totalRead / elapsedSec).toLong())
                            }
                        }
                        out.flush()
                    }
                }
                val elapsedSec = ((System.currentTimeMillis() - startedAt).coerceAtLeast(50L)) / 1000.0
                onProgress(totalRead, maxOf(expectedTotal, totalRead), (totalRead / elapsedSec).toLong())
            }

            val localSha256 = digest.digest().toHexString()

            // Verify against PC's authoritative SHA-256
            val hashReq = Request.Builder()
                .url("${server.baseUrl}/api/download/$transferId/${file.fileId}/hash")
                .header("Authorization", "Bearer ${server.authToken}")
                .get()
                .build()

            val serverSha256 = transferClient.newCall(hashReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val obj = runCatching { JSONObject(raw) }.getOrNull()
                if (!resp.isSuccessful || obj == null) {
                    throw IOException("获取服务端 SHA-256 校验值失败")
                }
                obj.optString("sha256", "")
            }

            if (!localSha256.equals(serverSha256, ignoreCase = true)) {
                target.abort()
                throw IOException("SHA-256 校验不匹配，损坏文件已删除")
            }

            target.commit()
            DownloadResult(
                sha256 = localSha256,
                verified = true,
                displayPath = target.displayPath,
                savedUri = target.savedUri,
                bytesTransferred = totalRead
            )
        } catch (e: Exception) {
            runCatching { target.abort() }
            throw e
        }
    }
}
