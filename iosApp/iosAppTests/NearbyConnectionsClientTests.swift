import NearbyConnections
import Shared
import XCTest

/// What the iOS Nearby adapter decides on its own, without a radio (issue #43). The transport logic
/// it feeds is the shared `NearbySessionTransport`, tested in `shared/`; a real connection needs two
/// devices (checkpoint 2).
final class NearbyConnectionsClientTests: XCTestCase {

    func testTheHostsStarIsTheSdksStar() {
        XCTAssertEqual(NearbyConnectionsClient.strategy(NearbyStrategy.p2pStar), .star)
        XCTAssertEqual(NearbyConnectionsClient.strategy(NearbyStrategy.p2pCluster), .cluster)
    }

    func testNoMediumGoesThroughTheInternet() {
        XCTAssertFalse(NearbyConnectionsClient.mediums.contains(.webRTC))
        XCTAssertEqual(NearbyConnectionsClient.mediums, [.ble, .wifiLAN])
    }

    func testEndpointNamesAreUtf8AsOnAndroid() {
        XCTAssertEqual(NearbyConnectionsClient.endpointName(Data("Zoé".utf8)), "Zoé")
    }

    func testEveryTransferUpdateMapsToItsStatus() {
        XCTAssertEqual(NearbyConnectionsClient.status(.success), TransferStatus.success)
        XCTAssertEqual(NearbyConnectionsClient.status(.failure), TransferStatus.failure)
        XCTAssertEqual(NearbyConnectionsClient.status(.canceled), TransferStatus.canceled)
        XCTAssertEqual(NearbyConnectionsClient.status(.progress(Progress(totalUnitCount: 10))), TransferStatus.inProgress)
    }

    func testSdkErrorsAreNamedAndOthersKeepTheirDomain() {
        let sdk = NSError(domain: "com.google.nearby.connections.error", code: 13)
        XCTAssertEqual(NearbyConnectionsClient.describe(sdk), "WIFI_LAN_ERROR (13)")
        let other = NSError(domain: NSPOSIXErrorDomain, code: 1)
        XCTAssertEqual(NearbyConnectionsClient.describe(other), "\(NSPOSIXErrorDomain) 1")
    }

    func testAPhotoOnDiskOpensWithAFreshPayloadId() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".jpg")
        try Data([1, 2, 3]).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let client = NearbyConnectionsClient(listener: SilentListener())

        let first = try XCTUnwrap(client.openFile(uri: url.absoluteString))
        let second = try XCTUnwrap(client.openFile(uri: url.absoluteString))

        XCTAssertNotEqual(first.payloadId, second.payloadId)
    }

    func testAPhotoThatIsGoneOrNotAFileCannotBeOpened() {
        let client = NearbyConnectionsClient(listener: SilentListener())
        XCTAssertNil(client.openFile(uri: "file:///nowhere/\(UUID().uuidString).jpg"))
        XCTAssertNil(client.openFile(uri: "https://example.com/photo.jpg"))
    }

    func testTheSharedTransportRunsOverThisClient() {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString).path
        let transport = IosNearbyTransportKt.iosNearbySessionTransport(
            newClient: { listener in NearbyConnectionsClient(listener: listener) },
            receivedMediaDirectory: directory,
            diagnostics: DiagnosticLogNoOp.shared,
            log: { _ in }
        )

        // Leaving before anything started touches no radio and reports nothing.
        transport.disconnect()
        transport.clearReceivedMedia()
    }
}

private final class SilentListener: NSObject, NearbyListener {
    func onEndpointFound(endpointId: String, endpointName: String) {}
    func onEndpointLost(endpointId: String) {}
    func onConnectionInitiated(endpointId: String, endpointName: String, authenticationDigits: String) {}
    func onConnectionResult(endpointId: String, outcome: ConnectionOutcome) {}
    func onDisconnected(endpointId: String) {}
    func onBytesReceived(endpointId: String, bytes: KotlinByteArray) {}
    func onFileReceived(endpointId: String, payloadId: Int64, file: IncomingFile) {}
    func onTransferUpdate(endpointId: String, payloadId: Int64, status: TransferStatus, totalBytes: Int64) {}
}
