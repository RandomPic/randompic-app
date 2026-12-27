#if DEBUG
import Shared
import SwiftUI
import UIKit

// Debug builds only (issue #19): a game against simulated players, on the fake network of
// shared/, so a whole game can be played on one simulator. Nothing leaves the phone.

/// Where a simulated game keeps the photos it receives: a folder of the app's caches, emptied when
/// the session ends. It reads the photos it sends from their `file:` URLs.
final class SimulatedGameFiles: NSObject, MediaFiles {
    private let directory: URL

    init(directory: URL) {
        self.directory = directory
    }

    func read(uri: String) -> KotlinByteArray? {
        guard let url = URL(string: uri), url.isFileURL, let data = try? Data(contentsOf: url) else { return nil }
        return data.kotlinByteArray()
    }

    func save(mediaId: String, bytes: KotlinByteArray) -> String {
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let url = directory.appendingPathComponent(MediaFilesKt.safeFileName(mediaId: mediaId))
        try? bytes.data().write(to: url)
        return url.absoluteString
    }

    func clear() {
        try? FileManager.default.removeItem(at: directory)
    }
}

/// Drawn JPEGs, as on Android: a colour per player and the player's name, so a tester sees whose
/// photo it is.
final class DrawnSampleImages: NSObject, SampleImages {
    func image(playerName: String, playerIndex: Int32, photoIndex: Int32) -> KotlinByteArray {
        let size = CGSize(width: 960, height: 720)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let hue = (Double(playerIndex) * 67 + Double(photoIndex) * 17).truncatingRemainder(dividingBy: 360) / 360
        let image = UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor(hue: hue, saturation: 0.55, brightness: 0.85, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            let centered = NSMutableParagraphStyle()
            centered.alignment = .center
            let attributes: [NSAttributedString.Key: Any] = [
                .font: UIFont.boldSystemFont(ofSize: 96),
                .foregroundColor: UIColor.white,
                .paragraphStyle: centered,
            ]
            NSString(string: playerName).draw(in: CGRect(x: 0, y: 250, width: size.width, height: 120), withAttributes: attributes)
            NSString(string: "#\(photoIndex + 1)").draw(in: CGRect(x: 0, y: 370, width: size.width, height: 120), withAttributes: attributes)
        }
        return (image.jpegData(compressionQuality: 0.85) ?? Data()).kotlinByteArray()
    }
}

/// Answers as the relay does once it has filed a report, and sends nothing: for the UI tests
/// (`--simulated-report-relay`, issue #53).
final class SimulatedReportRelay: NSObject, SwiftReportSink {
    func send(payload: String, onAnswer: @escaping (KotlinInt?) -> Void) {
        onAnswer(KotlinInt(value: Int32(201)))
    }
}

/// Real games over the local Wi-Fi transport, which decision D2 chose and #51 will ship, instead of
/// Nearby (issue #231). Every phone of the room must make the same choice.
enum LocalWifiGames {
    /// The tester's choice, kept between launches. Nearby until they change it.
    static let key = "debug_games_over_local_wifi"

    static var chosen: Bool { UserDefaults.standard.bool(forKey: key) }

    /// The app's sessions over the local Wi-Fi, as `IosSessionFactory` makes them over Nearby.
    static func sessions(
        receivedMediaDirectory: String, diagnostics: DiagnosticLog, handshakeTimeoutMs: Int64? = nil
    ) -> SessionFactory {
        IosSessionFactory(newTransport: {
            if let handshakeTimeoutMs {
                return IosLanTransportKt.iosTcpSessionTransport(
                    network: LanNetwork(), crypto: CryptoKitSessionCrypto(), receivedMediaDirectory: receivedMediaDirectory,
                    diagnostics: diagnostics, log: { _ in }, handshakeTimeoutMs: handshakeTimeoutMs
                )
            }
            return IosLanTransportKt.iosTcpSessionTransport(
                network: LanNetwork(), crypto: CryptoKitSessionCrypto(), receivedMediaDirectory: receivedMediaDirectory,
                diagnostics: diagnostics, log: { _ in }
            )
        }, diagnostics: diagnostics)
    }
}

/// The start screen's way into a simulated game with 2 to 5 players and into the network test
/// (#156), and the choice of transport of the real games (#231).
struct SimulatedGameEntry: View {
    let enabled: Bool
    let onStart: (Int32) -> Void
    @AppStorage(LocalWifiGames.key) private var overLocalWifi = false

    init(enabled: Bool, onStart: @escaping (Int32) -> Void) {
        self.enabled = enabled
        self.onStart = onStart
    }

    var body: some View {
        VStack(spacing: 8) {
            Text("Play against simulated players").font(.subheadline).foregroundStyle(Palette.textSecondary)
                .multilineTextAlignment(.center)
                .wrapping()
            HStack(spacing: 16) {
                ForEach(2...5, id: \.self) { count in
                    Button(String(count)) { onStart(Int32(count)) }
                        .disabled(!enabled)
                        .accessibilityIdentifier("simulated_game_\(count)")
                }
            }
            .foregroundStyle(Palette.secondary)
            NavigationLink("Network test") { NetworkTestView() }
                .foregroundStyle(Palette.secondary)
                .accessibilityIdentifier("network_test")
            ChoiceRow(label: String(localized: "Real games over local Wi-Fi"), control: .toggle(overLocalWifi)) {
                overLocalWifi.toggle()
            }
            .accessibilityIdentifier("local_wifi_games")
        }
        .padding(.top, 32)
    }
}
#endif
