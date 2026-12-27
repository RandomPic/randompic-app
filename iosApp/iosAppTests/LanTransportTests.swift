import Shared
import UIKit
import XCTest

/// The TCP transport of issue #44 on iOS: CryptoKit against the shared handshake, two transports
/// of this simulator over Bonjour, and this simulator against the JVM peer that
/// `scripts/test-ios.sh` starts (the cross-platform test).
final class LanTransportTests: XCTestCase {

    private var directory: URL!

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: directory)
    }

    // MARK: - CryptoKit

    func testHkdfMatchesTheFirstTestCaseOfRfc5869() {
        let okm = CryptoKitSessionCrypto().hkdf(
            secret: Data(hex: "0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
            salt: Data(hex: "000102030405060708090a0b0c"),
            info: Data(hex: "f0f1f2f3f4f5f6f7f8f9"),
            length_: 42
        )
        XCTAssertEqual(okm, Data(hex: "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"))
    }

    func testBothSidesOfAnExchangeGetTheSameSecretFromX963Keys() throws {
        let alice = P384KeyPair()
        let bob = P384KeyPair()

        XCTAssertEqual(alice.publicKey.count, 97)
        let secret = try XCTUnwrap(alice.agree(peerPublicKey: bob.publicKey))
        XCTAssertEqual(secret, bob.agree(peerPublicKey: alice.publicKey))
        XCTAssertNil(alice.agree(peerPublicKey: Data(count: 97)))
    }

    func testASealedMessageOpensOnlyUnchanged() {
        let crypto = CryptoKitSessionCrypto()
        let key = Data((0..<32).map { UInt8($0) })
        let nonce = Data(repeating: 7, count: 12)
        let sealed = crypto.seal(key: key, nonce: nonce, plaintext_: Data("photo".utf8))

        XCTAssertEqual(crypto.unseal(key: key, nonce: nonce, sealed: sealed), Data("photo".utf8))
        XCTAssertEqual(sealed.startIndex, 0)
        var changed = sealed
        changed[0] ^= 1
        XCTAssertNil(crypto.unseal(key: key, nonce: nonce, sealed: changed))
        XCTAssertNil(crypto.unseal(key: key, nonce: Data(count: 12), sealed: sealed))
    }

    // MARK: - Two phones on this simulator, over Bonjour

    func testTwoPhonesFindEachOtherOverBonjourAndExchangeAPhoto() throws {
        let host = Phone(name: "host", directory: directory)
        let guest = Phone(name: "guest", directory: directory)
        defer { host.leave(); guest.leave() }
        let hostName = "Host \(UUID().uuidString.prefix(6))"

        host.transport.startAdvertising(displayName: hostName)
        guest.transport.startDiscovery()
        let found = try guest.next(TransportEventEndpointFound.self) { $0.endpoint.endpointName == hostName }
        // As in a real game: the guest stops looking before it asks to join (issue #231).
        guest.transport.stopDiscovery()
        guest.transport.requestConnection(endpointId: found.endpoint.endpointId, displayName: "Guest")
        try shakeHands(host: host, guest: guest)
        // And the host closes the lobby when the game starts: the players in it stay connected.
        host.transport.stopAdvertising()

        let photo = try pngPhoto(named: "from-guest.png")
        guest.transport.sendMedia(endpointIds: [guest.peer!], mediaId: "m1", uri: photo.absoluteString)
        let received = try host.next(TransportEventMediaReceived.self)
        XCTAssertEqual(received.mediaId, "m1")
        XCTAssertEqual(try Data(contentsOf: XCTUnwrap(URL(string: received.localUri))), try Data(contentsOf: photo))
    }

    // MARK: - This simulator against the JVM peer

    /// Each step of the cross test may wait this long. The macOS runners are sometimes so loaded
    /// that the JVM peer, the simulator and the test share a few slow cores: one run saw the
    /// peer take 30 s to read a Hello the iPhone had sent, and the Bonjour test take 100 s.
    private static let crossTimeout: TimeInterval = 120

    func testThisIPhoneAndTheJvmPeerAgreeOnTheCodeMessagesAndPhotos() throws {
        let environment = ProcessInfo.processInfo.environment
        guard let address = environment["RANDOMPIC_LAN_PEER"], let shared = environment["RANDOMPIC_LAN_PEER_DIR"] else {
            return XCTFail("Run through scripts/test-ios.sh, which starts the JVM peer and sets RANDOMPIC_LAN_PEER")
        }
        let peerDirectory = URL(fileURLWithPath: shared)
        let guest = Phone(name: "cross", directory: directory)
        defer { guest.leave() }

        guest.transport.requestConnection(endpointId: "tcp:\(address)", displayName: "iPhone")
        let pending = try guest.next(TransportEventConnectionRequested.self, timeout: Self.crossTimeout).pending
        let jvmCode = try waitForFile(peerDirectory.appendingPathComponent("jvm-code.txt"), timeout: Self.crossTimeout)
        XCTAssertEqual(pending.authenticationDigits, String(decoding: jvmCode, as: UTF8.self), "both screens show the same code")
        guest.transport.acceptConnection(endpointId: pending.endpointId)
        _ = try guest.next(TransportEventConnected.self, timeout: Self.crossTimeout)

        guest.transport.send(endpointId: pending.endpointId, message: NetMessageHello(playerId: "ios", displayName: "iPhone", isHost: false))
        let answer = try guest.next(TransportEventMessageReceived.self, timeout: Self.crossTimeout)
        XCTAssertEqual((answer.message as? NetMessageHello)?.isHost, true)

        let photo = peerDirectory.appendingPathComponent("from-ios.png")
        try makePng().write(to: photo)
        guest.transport.sendMedia(endpointIds: [pending.endpointId], mediaId: "from-ios", uri: photo.absoluteString)
        let received = try guest.next(TransportEventMediaReceived.self, timeout: Self.crossTimeout)
        XCTAssertEqual(received.mediaId, "from-jvm")
        XCTAssertEqual(
            try Data(contentsOf: XCTUnwrap(URL(string: received.localUri))),
            try Data(contentsOf: peerDirectory.appendingPathComponent("from-jvm.png"))
        )
    }

    // MARK: - Helpers

    private func shakeHands(host: Phone, guest: Phone) throws {
        let atHost = try host.next(TransportEventConnectionRequested.self).pending
        let atGuest = try guest.next(TransportEventConnectionRequested.self).pending
        XCTAssertEqual(atHost.authenticationDigits, atGuest.authenticationDigits)
        XCTAssertEqual(atHost.endpointName, "Guest")
        host.transport.acceptConnection(endpointId: atHost.endpointId)
        guest.transport.acceptConnection(endpointId: atGuest.endpointId)
        _ = try host.next(TransportEventConnected.self)
        _ = try guest.next(TransportEventConnected.self)
        host.peer = atHost.endpointId
        guest.peer = atGuest.endpointId
    }

    private func pngPhoto(named name: String) throws -> URL {
        let url = directory.appendingPathComponent(name)
        try makePng().write(to: url)
        return url
    }

    private func makePng() -> Data {
        UIGraphicsImageRenderer(size: CGSize(width: 200, height: 200)).pngData { context in
            for row in 0..<20 {
                UIColor(hue: CGFloat(row) / 20, saturation: 1, brightness: 1, alpha: 1).setFill()
                context.fill(CGRect(x: 0, y: row * 10, width: 200, height: 10))
            }
        }
    }

    private func waitForFile(_ url: URL, timeout: TimeInterval = 20) throws -> Data {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if let data = try? Data(contentsOf: url), !data.isEmpty { return data }
            Thread.sleep(forTimeInterval: 0.1)
        }
        throw NSError(domain: "LanTransportTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "\(url.lastPathComponent) never written"])
    }
}

/// One phone: the iOS TCP transport, and every event it emits, in order.
private final class Phone {
    let transport: SessionTransport
    var peer: String?
    private var watcher: Stoppable?
    private var events: [TransportEvent] = []
    private var read = 0
    private let condition = NSCondition()

    init(name: String, directory: URL) {
        transport = IosLanTransportKt.iosTcpSessionTransport(
            network: LanNetwork(),
            crypto: CryptoKitSessionCrypto(),
            receivedMediaDirectory: directory.appendingPathComponent("received-\(name)").path,
            diagnostics: DiagnosticLogNoOp.shared,
            log: { _ in },
            // As long as a step of the cross test: on the loaded macOS runners, the handshake with
            // the JVM peer takes from 14 to 64 s, over the apps' 10 s (TcpNearbyClient).
            handshakeTimeoutMs: 120_000
        )
        watcher = IosLanTransportKt.watch(transport) { [condition] event in
            condition.lock()
            self.events.append(event)
            condition.broadcast()
            condition.unlock()
        }
    }

    /// The next event of type [T] that matches, skipping others; fails on a transport failure.
    func next<T: TransportEvent>(_ type: T.Type, timeout: TimeInterval = 20, matching: (T) -> Bool = { _ in true }) throws -> T {
        let deadline = Date().addingTimeInterval(timeout)
        condition.lock()
        defer { condition.unlock() }
        while true {
            while read < events.count {
                let event = events[read]
                read += 1
                if let failure = event as? TransportEventFailure {
                    throw NSError(domain: "LanTransportTests", code: 2, userInfo: [NSLocalizedDescriptionKey: "\(failure)"])
                }
                if let match = event as? T, matching(match) { return match }
            }
            guard condition.wait(until: deadline) else {
                throw NSError(domain: "LanTransportTests", code: 3, userInfo: [NSLocalizedDescriptionKey: "no \(T.self) within \(timeout) s; events: \(events)"])
            }
        }
    }

    func leave() {
        transport.disconnect()
        watcher?.stop()
    }
}

private extension Data {
    init(hex: String) {
        var bytes = [UInt8]()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            bytes.append(UInt8(hex[index..<next], radix: 16)!)
            index = next
        }
        self.init(bytes)
    }
}
