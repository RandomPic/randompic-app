#if DEBUG
import Shared
import UIKit
import XCTest

/// The network test screen's model (issue #156): its test photo, and two models timing it over
/// the local Wi-Fi transport of this simulator (Bonjour).
@MainActor
final class NetworkTestTests: XCTestCase {

    private var directory: URL!

    override func setUp() {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
    }

    func testTheTestPhotoIsAPngOfAboutThreeMegabytes() throws {
        let url = directory.appendingPathComponent("photo.png")
        let bytes = try XCTUnwrap(TestPhoto.write(to: url))

        XCTAssertEqual(Double(bytes), Double(NetworkProbe.companion.TEST_PHOTO_BYTES), accuracy: 300_000)
        XCTAssertNotNil(UIImage(data: try Data(contentsOf: url)))
    }

    func testTwoPhonesOnTheLocalWiFiTimeTheTestPhoto() async throws {
        let host = NetworkTestModel(transport: .lan, directory: directory.appendingPathComponent("host"))
        let guest = NetworkTestModel(transport: .lan, directory: directory.appendingPathComponent("guest"))
        defer {
            host.release()
            guest.release()
        }
        let hostName = "Probe host \(UUID().uuidString.prefix(6))"
        host.name = hostName
        guest.name = "Probe guest"

        host.host()
        guest.join()
        let found = try await until { guest.state.found.first { $0.endpointName == hostName } }
        guest.connect(found.endpointId)

        let atGuest = try await until { guest.state.peer.flatMap { $0.connectedAfterMs != nil ? $0 : nil } }
        let atHost = try await until { host.state.peer.flatMap { $0.connectedAfterMs != nil ? $0 : nil } }
        XCTAssertEqual(atGuest.code, atHost.code)

        _ = try await until { guest.photoBytes }
        guest.sendPhoto()
        let elapsed = try await until { guest.state.sent.first?.elapsedMs }
        XCTAssertGreaterThan(elapsed.int64Value, 0)
        XCTAssertEqual(host.state.receivedPhotos, 1)
    }

    /// Polls [value] on the main actor, letting the main queue run, until it is not nil.
    private func until<T>(timeout: TimeInterval = 30, _ value: () -> T?) async throws -> T {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if let found = value() { return found }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        throw NSError(domain: "NetworkTestTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "timed out after \(timeout) s"])
    }
}
#endif
