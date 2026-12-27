import XCTest
@testable import LanDrop

final class ProtocolParsingTests: XCTestCase {

    func testParseUniversalQrUrl() {
        let url = "http://192.168.12.182:52525/m?app=LanDrop&v=1&host=192.168.12.182&hosts=192.168.12.182%2C10.0.0.5&port=52525&pairToken=tok999&deviceId=mac-1&deviceName=My+MacBook"
        let parsed = QrPairingPayload.parse(url)
        XCTAssertNotNil(parsed)
        XCTAssertEqual(parsed?.host, "192.168.12.182")
        XCTAssertEqual(parsed?.candidateHosts(), ["192.168.12.182", "10.0.0.5"])
        XCTAssertEqual(parsed?.port, 52525)
        XCTAssertEqual(parsed?.pairToken, "tok999")
        XCTAssertEqual(parsed?.deviceName, "My MacBook")
    }

    func testParseLegacyJsonQr() {
        let json = """
        {"app":"LanDrop","v":1,"host":"192.168.1.10","hosts":["192.168.1.10"],"port":52525,"pairToken":"abc123","deviceId":"pc-1","deviceName":"Office PC"}
        """
        let parsed = QrPairingPayload.parse(json)
        XCTAssertNotNil(parsed)
        XCTAssertEqual(parsed?.host, "192.168.1.10")
        XCTAssertEqual(parsed?.pairToken, "abc123")
        XCTAssertEqual(parsed?.deviceName, "Office PC")
    }

    func testParseInvalidQrReturnsNil() {
        XCTAssertNil(QrPairingPayload.parse("https://example.com"))
        XCTAssertNil(QrPairingPayload.parse("{}"))
    }

    func testSanitizeAndFormatByteSize() {
        XCTAssertEqual(sanitizeFileName("../../secret.txt"), "secret.txt")
        XCTAssertEqual(formatByteSize(1024 * 1024), "1.0 MB")
    }
}
