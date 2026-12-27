import Foundation
import Network
import Shared

/// The local network of the TCP transport (issue #44, option c of decision D2), on
/// Network.framework: a TCP listener published over Bonjour, a Bonjour browser, and connections.
/// The transport logic and the encryption are the shared `TcpNearbyClient`.
///
/// Service ids are `bonjour:<name>` for a phone found by browsing, or `tcp:<host>:<port>` for a
/// fixed address (the cross-platform test).
final class LanNetwork: NSObject, SwiftLanNetwork {

    /// Must also be listed in `NSBonjourServices` (Info.plist).
    static let serviceType = "_randompic._tcp"
    static let connectTimeout: TimeInterval = 10

    private let queue: DispatchQueue
    private var listener: NWListener?
    private var browser: NWBrowser?
    private var ownServiceName: String?
    /// What the last browse found. Kept once it stops: a guest stops looking, then joins the host.
    private var found: [String: NWEndpoint] = [:]

    init(queue: DispatchQueue = DispatchQueue(label: "com.randompic.lan")) {
        self.queue = queue
    }

    func startServer(onConnection: @escaping (SwiftConnection) -> Void, onReady: @escaping (KotlinInt?, String?) -> Void) {
        queue.async {
            let listener: NWListener
            do {
                listener = try NWListener(using: Self.tcpParameters(), on: .any)
            } catch {
                return onReady(nil, "cannot listen: \(error)")
            }
            var reported = false
            listener.stateUpdateHandler = { state in
                guard !reported else { return }
                switch state {
                case .ready:
                    reported = true
                    onReady(KotlinInt(value: Int32(listener.port?.rawValue ?? 0)), nil)
                case .failed(let error):
                    reported = true
                    onReady(nil, "listener failed: \(error)")
                default:
                    break
                }
            }
            listener.serviceRegistrationUpdateHandler = { [weak self] change in
                if case .add(let endpoint) = change, case .service(let name, _, _, _) = endpoint {
                    self?.ownServiceName = name
                }
            }
            listener.newConnectionHandler = { [queue = self.queue] connection in
                LanConnection.open(connection, queue: queue) { link, _ in
                    if let link { onConnection(link) }
                }
            }
            self.listener = listener
            listener.start(queue: self.queue)
        }
    }

    func stopServer() {
        queue.async {
            self.listener?.cancel()
            self.listener = nil
            self.ownServiceName = nil
        }
    }

    func advertise(name: String, port: Int32, onFailure: @escaping (String) -> Void) {
        queue.async {
            guard let listener = self.listener else { return onFailure("no server to advertise") }
            listener.service = NWListener.Service(name: name, type: Self.serviceType)
        }
    }

    func stopAdvertising() {
        queue.async {
            self.listener?.service = nil
            self.ownServiceName = nil
        }
    }

    func browse(listener: LanServiceListener, onFailure: @escaping (String) -> Void) {
        queue.async {
            let browser = NWBrowser(for: .bonjour(type: Self.serviceType, domain: nil), using: .tcp)
            browser.stateUpdateHandler = { state in
                if case .failed(let error) = state { onFailure("browser failed: \(error)") }
            }
            browser.browseResultsChangedHandler = { [weak self] _, changes in
                guard let self else { return }
                for change in changes {
                    switch change {
                    case .added(let result):
                        guard case .service(let name, _, _, _) = result.endpoint, name != self.ownServiceName else { continue }
                        let id = "bonjour:\(name)"
                        self.found[id] = result.endpoint
                        listener.onServiceFound(serviceId: id, name: name)
                    case .removed(let result):
                        guard case .service(let name, _, _, _) = result.endpoint else { continue }
                        let id = "bonjour:\(name)"
                        if self.found.removeValue(forKey: id) != nil { listener.onServiceLost(serviceId: id) }
                    default:
                        break
                    }
                }
            }
            self.found.removeAll()
            self.browser = browser
            browser.start(queue: self.queue)
        }
    }

    func stopBrowsing() {
        queue.async {
            self.browser?.cancel()
            self.browser = nil
        }
    }

    /// TCP without Nagle's algorithm: small frames (accept, hello, votes) leave at once, as on
    /// Android and the JVM, instead of waiting for the peer's acknowledgement of the previous one.
    private static func tcpParameters() -> NWParameters {
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        return NWParameters(tls: nil, tcp: tcp)
    }

    func connect(serviceId: String, onReady: @escaping (SwiftConnection?, String?) -> Void) {
        queue.async {
            guard let endpoint = self.endpoint(for: serviceId) else { return onReady(nil, "unknown service \(serviceId)") }
            LanConnection.open(NWConnection(to: endpoint, using: Self.tcpParameters()), queue: self.queue, timeout: Self.connectTimeout, onReady: onReady)
        }
    }

    private func endpoint(for serviceId: String) -> NWEndpoint? {
        if serviceId.hasPrefix("tcp:") {
            let address = serviceId.dropFirst(4)
            guard let colon = address.lastIndex(of: ":"), let port = NWEndpoint.Port(String(address[address.index(after: colon)...])) else {
                return nil
            }
            return .hostPort(host: NWEndpoint.Host(String(address[..<colon])), port: port)
        }
        return found[serviceId]
    }
}

/// One TCP connection, as the shared code reads and writes it.
final class LanConnection: NSObject, SwiftConnection {
    private let connection: NWConnection

    private init(_ connection: NWConnection) {
        self.connection = connection
    }

    /// Starts [connection] and calls [onReady] once: with the link when ready, or with a reason.
    static func open(
        _ connection: NWConnection,
        queue: DispatchQueue,
        timeout: TimeInterval? = nil,
        onReady: @escaping (LanConnection?, String?) -> Void
    ) {
        var reported = false
        let report = { (link: LanConnection?, reason: String?) in
            guard !reported else { return }
            reported = true
            onReady(link, reason)
        }
        // Network.framework waits (and retries) instead of failing on a refused or unroutable
        // connection: keep the reason, for the timeout's message.
        var waitingReason: String?
        connection.stateUpdateHandler = { state in
            switch state {
            case .ready: report(LanConnection(connection), nil)
            case .failed(let error): report(nil, "connection failed: \(error)")
            case .cancelled: report(nil, "connection cancelled")
            case .waiting(let error): waitingReason = "\(error)"
            default: break
            }
        }
        connection.start(queue: queue)
        if let timeout {
            queue.asyncAfter(deadline: .now() + timeout) {
                guard !reported else { return }
                let reason = waitingReason.map { "connection timed out, waiting: \($0)" } ?? "connection timed out"
                connection.cancel()
                report(nil, reason)
            }
        }
    }

    func receive(maxLength: Int32, onData: @escaping (Data?, String?) -> Void) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: Int(maxLength)) { [weak self] data, _, isComplete, error in
            if let data, !data.isEmpty {
                onData(data, nil)
            } else if let error {
                onData(nil, "receive failed: \(error)")
            } else if isComplete {
                onData(nil, nil)
            } else {
                self?.receive(maxLength: maxLength, onData: onData)
            }
        }
    }

    func send(data: Data, onSent: @escaping (String?) -> Void) {
        connection.send(content: data, completion: .contentProcessed { error in
            onSent(error.map { "send failed: \($0)" })
        })
    }

    func cancel() {
        connection.cancel()
    }
}
