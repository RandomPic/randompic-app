#if DEBUG
import Shared
import SwiftUI
import UIKit

/// The two transports of decision D2 that the test compares (issue #156).
enum ProbeTransport: String, CaseIterable, Identifiable {
    case nearby = "Nearby"
    case lan = "Local Wi-Fi"

    var id: String { rawValue }
}

/// Debug builds only (issue #156): the shared `NetworkProbe` over the chosen transport, for the
/// network test of checkpoint 2. Lives on the main thread.
@MainActor
final class NetworkTestModel: ObservableObject {
    @Published private(set) var transportChoice: ProbeTransport
    @Published var name = UIDevice.current.name
    @Published private(set) var state = NetworkProbe.State(role: nil, found: [], peer: nil, sent: [], receivedPhotos: 0, log: [])
    @Published private(set) var photoBytes: Int64?

    private let directory: URL
    private let makeTransport: (ProbeTransport, String) -> SessionTransport
    private var transport: SessionTransport
    private(set) var probe: NetworkProbe
    private var watcher: Stoppable?
    private let photo: URL

    init(
        transport choice: ProbeTransport = .lan,
        directory: URL = FileManager.default.temporaryDirectory.appendingPathComponent("probe"),
        makeTransport: @escaping (ProbeTransport, String) -> SessionTransport = NetworkTestModel.appTransport
    ) {
        transportChoice = choice
        self.directory = directory
        self.makeTransport = makeTransport
        photo = directory.appendingPathComponent("test-photo.png")
        transport = makeTransport(choice, directory.appendingPathComponent("received").path)
        probe = IosNetworkProbeKt.iosNetworkProbe(transport: transport)
        watch()
        let photo = self.photo
        Task.detached(priority: .userInitiated) { [weak self] in
            let bytes = TestPhoto.write(to: photo)
            await MainActor.run { self?.photoBytes = bytes }
        }
    }

    func select(_ choice: ProbeTransport) {
        guard choice != transportChoice else { return }
        release()
        transportChoice = choice
        transport = makeTransport(choice, directory.appendingPathComponent("received").path)
        probe = IosNetworkProbeKt.iosNetworkProbe(transport: transport)
        watch()
    }

    func host() { probe.host(name: name) }
    func join() { probe.join(name: name) }
    func connect(_ endpointId: String) { probe.connect(endpointId: endpointId) }
    func stop() { probe.stop() }

    func sendPhoto() {
        guard let bytes = photoBytes else { return }
        probe.sendTestPhoto(uri: photo.absoluteString, bytes: bytes)
    }

    func release() {
        probe.stop()
        watcher?.stop()
    }

    private func watch() {
        watcher?.stop()
        watcher = IosNetworkProbeKt.watchState(probe) { [weak self] state in
            // Called on the main thread already; the Task tells Swift so (iOS 16 has no assumeIsolated).
            Task { @MainActor in self?.state = state }
        }
    }

    /// The app's transports, as the game will create them.
    static func appTransport(_ choice: ProbeTransport, receivedDirectory: String) -> SessionTransport {
        switch choice {
        case .nearby:
            return IosNearbyTransportKt.iosNearbySessionTransport(
                newClient: { listener in NearbyConnectionsClient(listener: listener) },
                receivedMediaDirectory: receivedDirectory,
                diagnostics: DiagnosticLogNoOp.shared,
                log: { _ in }
            )
        case .lan:
            return IosLanTransportKt.iosTcpSessionTransport(
                network: LanNetwork(),
                crypto: CryptoKitSessionCrypto(),
                receivedMediaDirectory: receivedDirectory,
                diagnostics: DiagnosticLogNoOp.shared,
                log: { _ in }
            )
        }
    }
}

/// A PNG of noise, which does not compress, about `NetworkProbe.TEST_PHOTO_BYTES` long. Generated
/// on the phone: no photo of the tester ever leaves it.
enum TestPhoto {
    static func write(to url: URL) -> Int64? {
        // 3 bytes of noise per pixel, once PNG drops the opaque alpha channel.
        let side = Int((Double(NetworkProbe.companion.TEST_PHOTO_BYTES) / 3).squareRoot())
        var generator = SystemRandomNumberGenerator()
        var pixels = [UInt8](repeating: 255, count: side * side * 4)
        for index in stride(from: 0, to: pixels.count, by: 4) {
            let value = generator.next() as UInt32
            pixels[index] = UInt8(truncatingIfNeeded: value)
            pixels[index + 1] = UInt8(truncatingIfNeeded: value >> 8)
            pixels[index + 2] = UInt8(truncatingIfNeeded: value >> 16)
        }
        guard
            let provider = CGDataProvider(data: Data(pixels) as CFData),
            let image = CGImage(
                width: side, height: side, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: side * 4,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
                provider: provider, decode: nil, shouldInterpolate: false, intent: .defaultIntent
            ),
            let png = UIImage(cgImage: image).pngData()
        else { return nil }
        do {
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try png.write(to: url)
        } catch {
            return nil
        }
        return Int64(png.count)
    }
}

/// Debug builds only (issue #156): pick a transport, host or join, compare the codes, then time
/// the test photo in each direction. English only, like the Android debug screen.
struct NetworkTestView: View {
    @StateObject private var model = NetworkTestModel()

    var body: some View {
        let state = model.state
        let idle = state.role == nil
        Form {
            Section {
                Picker("Transport", selection: Binding(get: { model.transportChoice }, set: { model.select($0) })) {
                    ForEach(ProbeTransport.allCases) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                .disabled(!idle)
                TextField("Name", text: $model.name).disabled(!idle)
                if idle {
                    HStack {
                        Button("Host") { model.host() }.buttonStyle(.borderedProminent)
                        Button("Join") { model.join() }.buttonStyle(.bordered)
                    }
                    .disabled(model.name.isEmpty)
                } else {
                    Text(statusLine(state))
                    Button("Stop", role: .destructive) { model.stop() }
                }
            }
            if state.role == NetworkProbe.Role.guest && state.peer == nil {
                Section("Phones found (tap to connect)") {
                    if state.found.isEmpty { Text("None yet") }
                    ForEach(state.found, id: \.endpointId) { endpoint in
                        Button(endpoint.endpointName) { model.connect(endpoint.endpointId) }
                    }
                }
            }
            if let peer = state.peer {
                Section("Peer: \(peer.name)") {
                    Text("Code: \(peer.code)").font(.title).accessibilityIdentifier("probe_code")
                    Text(peer.connectedAfterMs.map { "Connected in \($0.int64Value) ms" } ?? "Connecting…")
                    if peer.connectedAfterMs != nil {
                        Button(model.photoBytes.map { "Send the test photo (\($0 / 1000) kB)" } ?? "Preparing the test photo…") {
                            model.sendPhoto()
                        }
                        .disabled(model.photoBytes == nil)
                    }
                }
            }
            if !state.sent.isEmpty || state.receivedPhotos > 0 {
                Section("Results") {
                    ForEach(state.sent, id: \.mediaId) { transfer in
                        if let elapsed = transfer.elapsedMs, let speed = transfer.bytesPerSecond {
                            Text("\(transfer.mediaId): \(elapsed.int64Value) ms, \(speed.int64Value / 1000) kB/s")
                        } else {
                            Text("\(transfer.mediaId): sending…")
                        }
                    }
                    Text("Photos received: \(state.receivedPhotos)")
                }
            }
            if !state.log.isEmpty {
                Section("Log") {
                    ForEach(Array(state.log.suffix(12).enumerated()), id: \.offset) { _, line in
                        Text(line).font(.caption.monospaced())
                    }
                }
            }
        }
        .navigationTitle("Network test")
        .onDisappear { model.release() }
    }
}

/// What the phone is doing: hosting or joining, and whether a peer is connected yet.
func statusLine(_ state: NetworkProbe.State) -> String {
    let role = state.role == NetworkProbe.Role.host ? "Hosting" : "Joining"
    if state.peer != nil { return "\(role): connected" }
    return state.role == NetworkProbe.Role.host ? "\(role): waiting for a guest" : "\(role): looking for hosts"
}
#endif
