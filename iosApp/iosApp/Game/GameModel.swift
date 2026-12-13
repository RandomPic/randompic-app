import Foundation
import Shared

/// The game screens' state (issue #47): the shared `GameController` (ADR 0014), observed from
/// SwiftUI. The screens call the controller for every tap; it holds every rule.
@MainActor
final class GameModel: ObservableObject {
    @Published private(set) var state: GameUiState
    let controller: GameController
    private var watcher: Stoppable?

    init(controller: GameController) {
        self.controller = controller
        state = controller.currentUiState
        watcher = controller.watchUiState { [weak self] state in
            // Called on the main thread already; the Task tells Swift so (iOS 16 has no assumeIsolated).
            Task { @MainActor in self?.state = state }
        }
    }

    /// Stops watching and ends the session. The app never calls it: its model lives as long as it.
    func release() {
        watcher?.stop()
        watcher = nil
        controller.close()
    }

    /// The app's model: Nearby for real games (as on Android until decision D2 is shipped, #51),
    /// simulated players in debug builds.
    static func forApp() -> GameModel {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let received = caches.appendingPathComponent("received-photos", isDirectory: true)
        // Photos received by a session that the system killed go now (audit S6, PRIVACY.md).
        try? FileManager.default.removeItem(at: received)
        let sessions = IosSessionFactory(newTransport: {
            IosNearbyTransportKt.iosNearbySessionTransport(
                newClient: { listener in NearbyConnectionsClient(listener: listener) },
                receivedMediaDirectory: received.path,
                diagnostics: DiagnosticLogNoOp.shared,
                log: { _ in }
            )
        })
        #if DEBUG
        let simulated: SimulatedGames? = IosGameKt.iosSimulatedGames(
            files: SimulatedGameFiles(directory: caches.appendingPathComponent("simulated-game", isDirectory: true)),
            sampleImages: DrawnSampleImages()
        )
        #else
        let simulated: SimulatedGames? = nil
        #endif
        let controller = IosGameKt.iosGameController(
            players: UserDefaultsPlayerStore(),
            sessions: sessions,
            preparer: PhotoPreparer(),
            simulatedGames: simulated
        )
        return GameModel(controller: controller)
    }
}

/// This phone's player in the app's private settings. The id is the only identifier that travels
/// on the wire, so it never changes; the name is empty until the player chooses one (audit S9).
final class UserDefaultsPlayerStore: NSObject, LocalPlayerStore {
    private let defaults: UserDefaults
    private static let idKey = "player_id"
    private static let nameKey = "display_name"

    /// Kept for this launch only until the gallery import arrives (#48).
    var importFilters: ImportFilters = IosGameKt.defaultImportFilters()

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    var playerId: String {
        if let id = defaults.string(forKey: Self.idKey) { return id }
        let id = UUID().uuidString.lowercased()
        defaults.set(id, forKey: Self.idKey)
        return id
    }

    var displayName: String {
        get { defaults.string(forKey: Self.nameKey) ?? "" }
        set { defaults.set(newValue, forKey: Self.nameKey) }
    }
}

/// Prepares the photos the player brings (audit S5). The import comes with #48 and the metadata
/// stripping with #50: until then the lobby has no import button, so nothing calls `prepare`,
/// and it would refuse the photo rather than send it unprepared.
final class PhotoPreparer: NSObject, SwiftPhotoPreparer {
    func prepare(sourceUri: String, onPrepared: @escaping (String?) -> Void) {
        onPrepared(nil)
    }

    func clear() {}
}
