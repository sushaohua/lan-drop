package com.landrop.app

import com.landrop.app.data.FileStorageHelper
import com.landrop.app.model.PairedServer
import com.landrop.app.model.QrPairingPayload
import com.landrop.app.model.TransferDirection
import com.landrop.app.model.TransferHistoryItem
import com.landrop.app.model.TransferStatus
import com.landrop.app.model.formatByteSize
import com.landrop.app.model.toHexString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.MessageDigest

class ProtocolParsingTest {

    @Test
    fun parseValidQrPayload_extractsHostFallbackListAndToken() {
        val raw = """
            {
              "app": "LanDrop",
              "v": 1,
              "host": "192.168.1.100",
              "hosts": ["192.168.1.100", "10.0.0.8"],
              "port": 52525,
              "pairToken": "abcdef123456",
              "deviceId": "pc-001",
              "deviceName": "Workstation"
            }
        """.trimIndent()

        val parsed = QrPairingPayload.parse(raw)
        assertNotNull(parsed)
        assertEquals("192.168.1.100", parsed!!.host)
        assertEquals(listOf("192.168.1.100", "10.0.0.8"), parsed.candidateHosts())
        assertEquals(52525, parsed.port)
        assertEquals("abcdef123456", parsed.pairToken)
        assertEquals("Workstation", parsed.deviceName)
    }

    @Test
    fun parseUniversalQrUrl_extractsHostFallbackListAndToken() {
        val url = "http://192.168.12.182:52525/m?app=LanDrop&v=1&host=192.168.12.182&hosts=192.168.12.182%2C10.0.0.5&port=52525&pairToken=tok999&deviceId=mac-1&deviceName=My+MacBook"
        val parsed = QrPairingPayload.parse(url)
        assertNotNull(parsed)
        assertEquals("192.168.12.182", parsed!!.host)
        assertEquals(listOf("192.168.12.182", "10.0.0.5"), parsed.candidateHosts())
        assertEquals(52525, parsed.port)
        assertEquals("tok999", parsed.pairToken)
        assertEquals("My MacBook", parsed.deviceName)
    }

    @Test
    fun parseInvalidQrPayload_returnsNull() {
        assertNull(QrPairingPayload.parse("https://example.com"))
        assertNull(QrPairingPayload.parse("""{"app":"Other","host":"192.168.1.1","port":80,"pairToken":"x"}"""))
        assertNull(QrPairingPayload.parse("""{"app":"LanDrop","host":"","port":52525,"pairToken":"x"}"""))
    }

    @Test
    fun pairedServer_roundTripsJsonCleanly() {
        val server = PairedServer(
            serverDeviceId = "pc-uuid",
            serverDeviceName = "MacBook Pro",
            host = "192.168.50.12",
            port = 52525,
            authToken = "secret-token",
            lastConnectedAt = 1700000000000L
        )
        val restored = PairedServer.fromJson(server.toJson())
        assertEquals(server, restored)
        assertEquals("http://192.168.50.12:52525", restored.baseUrl)
        assertEquals("ws://192.168.50.12:52525/ws?token=secret-token", restored.wsUrl)
    }

    @Test
    fun historyItem_roundTripsJsonCleanly() {
        val item = TransferHistoryItem(
            id = "h1",
            transferId = "t1",
            fileId = "f1",
            fileName = "视频.mp4",
            size = 10485760L,
            direction = TransferDirection.PC_TO_PHONE,
            peerName = "My-PC",
            status = TransferStatus.COMPLETED,
            sha256 = "deadbeef",
            verified = true,
            savedDisplayPath = "Downloads/LanDrop/视频.mp4",
            timestamp = 1700000000000L
        )
        assertEquals(item, TransferHistoryItem.fromJson(item.toJson()))
    }

    @Test
    fun sanitizeFileName_and_sha256Hex_behaveCorrectly() {
        assertEquals("secret.txt", FileStorageHelper.sanitizeFileName("../../secret.txt"))
        assertEquals("a_b_c.png", FileStorageHelper.sanitizeFileName("a:b?c.png"))
        assertEquals("1.0 MB", formatByteSize(1024L * 1024L))

        val sha = MessageDigest.getInstance("SHA-256").digest("hello".toByteArray()).toHexString()
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", sha)
    }
}
