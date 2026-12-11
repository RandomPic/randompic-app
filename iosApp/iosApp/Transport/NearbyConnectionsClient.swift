import Foundation
import NearbyConnections
import Shared

/// The `NearbyClient` of the iOS app (issue #43): a one-to-one translation of Google's Nearby
/// Connections Swift SDK, with no game logic. The logic is the shared `NearbySessionTransport`,
/// tested in `shared/` on every platform; this class needs a device and a real radio.
///
/// Every call returns at once. The SDK calls back on `queue`, and so does this class.
final class NearbyConnectionsClient: NSObject, NearbyClient {

    /// What the SDK uses to advertise, discover and connect. Without Wi-Fi Direct, Wi-Fi Aware or
    /// classic Bluetooth on iOS, Android meets iOS over BLE and the local Wi-Fi. WebRTC is left
    /// out on purpose: it goes through Google's servers, and only the bug report may leave the
    /// phone (PRIVACY.md). Hotspot needs an entitlement the app does not have.
    static let mediums: Set<Medium> = [.ble, .wifiLAN]

    private let listener: NearbyListener
    private let queue: DispatchQueue

    private var manager: ConnectionManager?
    private var advertiser: Advertiser?
    private var discoverer: Discoverer?

    /// Names seen during discovery and in connection requests, for the dialog that shows the code to compare.
    private var names: [EndpointID: String] = [:]
    /// Handshakes waiting for both users to compare the code.
    private var verifications: [EndpointID: (Bool) -> Void] = [:]
    private var endpoints: Set<EndpointID> = []
    /// Transfers that can still be cancelled, outgoing and incoming.
    private var transfers: [PayloadID: CancellationToken] = [:]
    /// The last size the SDK gave for each transfer: only its progress updates carry one.
    private var sizes: [PayloadID: Int64] = [:]

    init(listener: NearbyListener, queue: DispatchQueue = DispatchQueue(label: "com.randompic.nearby")) {
        self.listener = listener
        self.queue = queue
    }

    // MARK: - NearbyClient

    func startAdvertising(name: String, serviceId: String, strategy: NearbyStrategy, onFailure: @escaping (String) -> Void) {
        queue.async {
            let advertiser = Advertiser(connectionManager: self.managerFor(serviceId: serviceId, strategy: strategy))
            advertiser.delegate = self
            self.advertiser = advertiser
            advertiser.startAdvertising(using: Data(name.utf8), mediums: Self.mediums) { error in
                if let error { onFailure(Self.describe(error)) }
            }
        }
    }

    func stopAdvertising() {
        queue.async {
            self.advertiser?.stopAdvertising()
            self.advertiser = nil
        }
    }

    func startDiscovery(serviceId: String, strategy: NearbyStrategy, onFailure: @escaping (String) -> Void) {
        queue.async {
            let discoverer = Discoverer(connectionManager: self.managerFor(serviceId: serviceId, strategy: strategy))
            discoverer.delegate = self
            self.discoverer = discoverer
            discoverer.startDiscovery(mediums: Self.mediums) { error in
                if let error { onFailure(Self.describe(error)) }
            }
        }
    }

    func stopDiscovery() {
        queue.async {
            self.discoverer?.stopDiscovery()
            self.discoverer = nil
        }
    }

    func requestConnection(name: String, endpointId: String, onFailure: @escaping (String) -> Void) {
        queue.async {
            guard let discoverer = self.discoverer else { return onFailure("not discovering") }
            discoverer.requestConnection(to: endpointId, using: Data(name.utf8), mediums: Self.mediums) { error in
                if let error { onFailure(Self.describe(error)) }
            }
        }
    }

    func acceptConnection(endpointId: String, onFailure: @escaping (String) -> Void) {
        queue.async {
            guard let verify = self.verifications.removeValue(forKey: endpointId) else {
                return onFailure("no pending connection with \(endpointId)")
            }
            verify(true)
        }
    }

    func rejectConnection(endpointId: String, onFailure: @escaping (String) -> Void) {
        queue.async {
            guard let verify = self.verifications.removeValue(forKey: endpointId) else {
                return onFailure("no pending connection with \(endpointId)")
            }
            verify(false)
        }
    }

    func sendBytes(endpointIds: [String], bytes: KotlinByteArray, onFailure: @escaping (String) -> Void) {
        let data = bytes.data()
        queue.async {
            guard let manager = self.manager else { return onFailure("not started") }
            _ = manager.send(data, to: endpointIds) { error in
                if let error { onFailure(Self.describe(error)) }
            }
        }
    }

    func openFile(uri: String) -> OutgoingFile? {
        guard let url = URL(string: uri), url.isFileURL, FileManager.default.isReadableFile(atPath: url.path) else {
            return nil
        }
        return OutgoingPhoto(payloadId: PayloadID.unique(), url: url)
    }

    func sendFile(endpointIds: [String], file: OutgoingFile, onFailure: @escaping (String) -> Void) {
        guard let photo = file as? OutgoingPhoto else { return onFailure("not a file of this client") }
        queue.async {
            guard let manager = self.manager else { return onFailure("not started") }
            let token = manager.sendResource(
                at: photo.url, withName: photo.url.lastPathComponent, to: endpointIds, id: photo.payloadId
            ) { error in
                if let error { onFailure(Self.describe(error)) }
            }
            self.transfers[photo.payloadId] = token
        }
    }

    func cancelPayload(payloadId: Int64) {
        queue.async {
            self.transfers.removeValue(forKey: payloadId)?.cancel()
        }
    }

    func stopAllEndpoints() {
        queue.async {
            self.advertiser?.stopAdvertising()
            self.advertiser = nil
            self.discoverer?.stopDiscovery()
            self.discoverer = nil
            // The Swift SDK has no stopAllEndpoints: refuse the pending handshakes, drop each link.
            for verify in self.verifications.values { verify(false) }
            self.verifications.removeAll()
            for endpoint in self.endpoints { self.manager?.disconnect(from: endpoint) }
            self.endpoints.removeAll()
            self.transfers.removeAll()
            self.sizes.removeAll()
        }
    }

    // MARK: - Helpers

    /// One manager per service and strategy; the SDK keeps a single core per app anyway.
    private func managerFor(serviceId: String, strategy: NearbyStrategy) -> ConnectionManager {
        let wanted = Self.strategy(strategy)
        if let manager, manager.serviceID == serviceId, manager.strategy == wanted { return manager }
        let manager = ConnectionManager(serviceID: serviceId, strategy: wanted, queue: queue)
        manager.delegate = self
        self.manager = manager
        return manager
    }

    static func strategy(_ strategy: NearbyStrategy) -> NearbyConnections.Strategy {
        strategy == NearbyStrategy.p2pCluster ? .cluster : .star
    }

    static func endpointName(_ context: Data) -> String {
        String(decoding: context, as: UTF8.self)
    }

    /// The SDK's error codes, in the order of `GNCErrorCode` (NearbyCoreAdapter's GNCError.h).
    static let errorNames = [
        "UNKNOWN", "OUT_OF_ORDER_API_CALL", "ALREADY_HAVE_ACTIVE_STRATEGY", "ALREADY_ADVERTISING",
        "ALREADY_DISCOVERING", "ALREADY_LISTENING", "ENDPOINT_IO_ERROR", "ENDPOINT_UNKNOWN",
        "CONNECTION_REJECTED", "ALREADY_CONNECTED_TO_ENDPOINT", "NOT_CONNECTED_TO_ENDPOINT",
        "BLUETOOTH_ERROR", "BLE_ERROR", "WIFI_LAN_ERROR", "PAYLOAD_UNKNOWN", "RESET", "TIMEOUT",
        "WIFI_AWARE_ERROR",
    ]

    /// Names the SDK's error code, as the Android client names Nearby's status codes.
    static func describe(_ error: Error) -> String {
        let nsError = error as NSError
        guard nsError.domain == "com.google.nearby.connections.error",
              errorNames.indices.contains(nsError.code) else {
            return "\(nsError.domain) \(nsError.code)"
        }
        return "\(errorNames[nsError.code]) (\(nsError.code))"
    }

    static func status(_ update: TransferUpdate) -> TransferStatus {
        switch update {
        case .success: return .success
        case .failure: return .failure
        case .canceled: return .canceled
        case .progress: return .inProgress
        }
    }
}

/// A local photo opened for sending. The SDK reads it when the transfer starts.
final class OutgoingPhoto: NSObject, OutgoingFile {
    let payloadId: Int64
    let url: URL

    init(payloadId: Int64, url: URL) {
        self.payloadId = payloadId
        self.url = url
    }

    func close() {}
}

/// A photo the SDK is writing at `path`; the shared code copies it out once complete.
final class DownloadingPhoto: NSObject, LocalIncomingFile {
    let path: String

    init(path: String) {
        self.path = path
    }

    func close() {}
}

// MARK: - SDK callbacks

extension NearbyConnectionsClient: AdvertiserDelegate {
    func advertiser(
        _ advertiser: Advertiser, didReceiveConnectionRequestFrom endpointID: EndpointID,
        with context: Data, connectionRequestHandler: @escaping (Bool) -> Void
    ) {
        names[endpointID] = Self.endpointName(context)
        // Not an acceptance yet: the SDK then asks both sides to verify the code.
        connectionRequestHandler(true)
    }
}

extension NearbyConnectionsClient: DiscovererDelegate {
    func discoverer(_ discoverer: Discoverer, didFind endpointID: EndpointID, with context: Data) {
        let name = Self.endpointName(context)
        names[endpointID] = name
        listener.onEndpointFound(endpointId: endpointID, endpointName: name)
    }

    func discoverer(_ discoverer: Discoverer, didLose endpointID: EndpointID) {
        listener.onEndpointLost(endpointId: endpointID)
    }
}

extension NearbyConnectionsClient: ConnectionManagerDelegate {
    func connectionManager(
        _ connectionManager: ConnectionManager, didReceive verificationCode: String,
        from endpointID: EndpointID, verificationHandler: @escaping (Bool) -> Void
    ) {
        // Deliberately not accepted here: the users compare the code on both screens first.
        verifications[endpointID] = verificationHandler
        listener.onConnectionInitiated(
            endpointId: endpointID, endpointName: names[endpointID] ?? "", authenticationDigits: verificationCode)
    }

    func connectionManager(
        _ connectionManager: ConnectionManager, didReceive data: Data, withID payloadID: PayloadID,
        from endpointID: EndpointID
    ) {
        listener.onBytesReceived(endpointId: endpointID, bytes: data.kotlinByteArray())
    }

    func connectionManager(
        _ connectionManager: ConnectionManager, didReceive stream: InputStream, withID payloadID: PayloadID,
        from endpointID: EndpointID, cancellationToken token: CancellationToken
    ) {
        // The game never sends streams: refuse one rather than leave it open.
        token.cancel()
    }

    func connectionManager(
        _ connectionManager: ConnectionManager, didStartReceivingResourceWithID payloadID: PayloadID,
        from endpointID: EndpointID, at localURL: URL, withName name: String,
        cancellationToken token: CancellationToken
    ) {
        transfers[payloadID] = token
        listener.onFileReceived(endpointId: endpointID, payloadId: payloadID, file: DownloadingPhoto(path: localURL.path))
    }

    func connectionManager(
        _ connectionManager: ConnectionManager, didReceiveTransferUpdate update: TransferUpdate,
        from endpointID: EndpointID, forPayload payloadID: PayloadID
    ) {
        if case .progress(let progress) = update { sizes[payloadID] = progress.totalUnitCount }
        let totalBytes = sizes[payloadID] ?? -1
        let status = Self.status(update)
        if status != .inProgress {
            transfers.removeValue(forKey: payloadID)
            sizes.removeValue(forKey: payloadID)
        }
        listener.onTransferUpdate(endpointId: endpointID, payloadId: payloadID, status: status, totalBytes: totalBytes)
    }

    func connectionManager(
        _ connectionManager: ConnectionManager, didChangeTo state: ConnectionState, for endpointID: EndpointID
    ) {
        switch state {
        case .connecting:
            break
        case .connected:
            endpoints.insert(endpointID)
            listener.onConnectionResult(endpointId: endpointID, outcome: ConnectionOutcomeAccepted.shared)
        case .rejected:
            verifications.removeValue(forKey: endpointID)
            listener.onConnectionResult(endpointId: endpointID, outcome: ConnectionOutcomeRejected.shared)
        case .disconnected:
            verifications.removeValue(forKey: endpointID)
            endpoints.remove(endpointID)
            listener.onDisconnected(endpointId: endpointID)
        }
    }
}
