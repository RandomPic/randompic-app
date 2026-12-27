import CryptoKit
import Foundation
import Photos
import PhotosUI
import Shared
import SwiftUI
import UIKit

/// The game screens' state (issue #47): the shared `GameController` (ADR 0014), observed from
/// SwiftUI. The screens call the controller for every tap; it holds every rule.
@MainActor
final class GameModel: ObservableObject {
    @Published private(set) var state: GameUiState
    /// The photos picked in the system picker, while iOS hands them over one by one (issue #179).
    @Published private(set) var copying: PhotoProgress?
    let controller: GameController
    /// The bug report (issue #53); nil in an app that cannot send one.
    let reports: BugReportModel?
    /// Where the picker's photos wait to be prepared; none in tests that pick nothing.
    private let pickedDirectory: URL?
    private var watcher: Stoppable?

    init(controller: GameController, pickedDirectory: URL? = nil, reports: BugReportModel? = nil) {
        self.controller = controller
        self.reports = reports
        self.pickedDirectory = pickedDirectory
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

    // MARK: - Import (decision D1, issue #48)

    /// What the lobby's import button does, from what the player shares of the library today.
    func importRoute() -> ImportRoute {
        ImportRoute(PHPhotoLibrary.authorizationStatus(for: .readWrite))
    }

    /// Asks the system for the library, after the app has said why. A refusal goes to the picker.
    func askForLibrary() async -> ImportRoute {
        let route = ImportRoute(await PHPhotoLibrary.requestAuthorization(for: .readWrite))
        return route == .explain ? .picker : route
    }

    /// With only some photos shared: the system's picker of those photos, so the player can change
    /// them before the draw; then `next`, on the main thread, whether they changed them or not.
    func changeSharedPhotos(then next: @escaping () -> Void) {
        guard let presenter = Self.topViewController() else { return next() }
        let goOn = CallOnce { DispatchQueue.main.async(execute: next) }
        PHPhotoLibrary.shared().presentLimitedLibraryPicker(from: presenter) { _ in goOn() }
    }

    /// The screen on top, to present the system's picker from.
    private static func topViewController() -> UIViewController? {
        let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows)
        var top = (windows.first(where: \.isKeyWindow) ?? windows.first)?.rootViewController
        while let presented = top?.presentedViewController { top = presented }
        return top
    }

    /// Draws the photos the player still needs from the library, through the player's filters, for
    /// them to review: nothing is sent before they confirm (decision D1, issue #207).
    func reviewFromLibrary(access: MediaAccess) {
        controller.reviewGalleryPhotos(source: library(access))
    }

    /// Accepts the renewal offer: new photos drawn from the library, reviewed alone (spec §4).
    func renewFromLibrary(access: MediaAccess) {
        controller.acceptRenewal(source: library(access))
    }

    /// Sorts the shared library while the player waits in the lobby (decision D1, issue #49): only
    /// the photos added since the last time, and only when the player leaves out a category. The
    /// lobby never asks for the library by itself.
    func startLibraryAnalysis() {
        if case .library(let access) = importRoute() { controller.startGalleryAnalysis(source: library(access)) }
    }

    /// Forgets the sorting and sorts the shared library again from the start.
    func analyzeLibraryAgain() {
        if case .library(let access) = importRoute() { controller.analyzeGalleryAgain(source: library(access)) }
    }

    private func library(_ access: MediaAccess) -> MediaSource {
        IosMediaKt.iosMediaSource(swift: PhotoLibrarySource(access: access))
    }

    /// Lists the library's albums for the filters. They stay in the controller, on this phone.
    func loadAlbums(access: MediaAccess) {
        controller.loadGalleryAlbums(source: library(access))
    }

    /// The photos picked in the system picker join the review, which opens if it was not open.
    func reviewPicked(_ photos: [PickedPhoto]) async {
        let uris = await copyPicked(photos)
        if !uris.isEmpty { controller.reviewPickedPhotos(uris: uris) }
    }

    /// The renewal offer, answered with photos picked in the system picker: they are reviewed alone.
    func renewFromPicker(_ photos: [PickedPhoto]) async {
        let uris = await copyPicked(photos)
        controller.acceptRenewalFromPicker(uris: uris)
    }

    /// Copies the photos picked in the system picker to the app's caches, under a name drawn from
    /// the picker's identifier, so that a photo picked twice counts once. The preparer deletes a copy
    /// once it has made the one the game sends; the copy of a photo taken out goes with the session.
    /// `copying` counts them meanwhile, and the player is told of those that could not be copied.
    private func copyPicked(_ photos: [PickedPhoto]) async -> [String] {
        guard let pickedDirectory else { return [] }
        copying = PhotoProgress(done: 0, total: photos.count)
        defer { copying = nil }
        try? FileManager.default.createDirectory(at: pickedDirectory, withIntermediateDirectories: true)
        var uris: [String] = []
        for photo in photos {
            let url = pickedDirectory.appendingPathComponent(Self.pickedName(photo.identifier))
            if let data = await photo.load(), (try? data.write(to: url)) != nil {
                uris.append(url.absoluteString)
            }
            copying?.done += 1
        }
        if uris.count < photos.count {
            controller.reportUnreadablePhotos(count: Int32(photos.count - uris.count))
        }
        return uris
    }

    /// A file name for a picked photo: the same for the same photo, and nothing of its identifier.
    static func pickedName(_ itemIdentifier: String?) -> String {
        guard let itemIdentifier else { return UUID().uuidString }
        return SHA256.hash(data: Data(itemIdentifier.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    /// The app's model: Nearby for real games (as on Android until decision D2 is shipped, #51),
    /// simulated players and the choice of the local Wi-Fi (issue #231) in debug builds.
    static func forApp() -> GameModel {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let received = caches.appendingPathComponent("received-photos", isDirectory: true)
        // Photos received by a session that the system killed go now (audit S6, PRIVACY.md).
        try? FileManager.default.removeItem(at: received)
        let diagnostics = IosReportSinkKt.iosDiagnosticLog()
        let nearby = IosSessionFactory(newTransport: {
            IosNearbyTransportKt.iosNearbySessionTransport(
                newClient: { listener in NearbyConnectionsClient(listener: listener) },
                receivedMediaDirectory: received.path,
                diagnostics: diagnostics,
                log: { _ in }
            )
        }, diagnostics: diagnostics)
        #if DEBUG
        // The tester can play real games over the local Wi-Fi instead (issue #231).
        let sessions: SessionFactory = SwitchingSessionFactory(
            nearby: nearby,
            localNetwork: LocalWifiGames.sessions(receivedMediaDirectory: received.path, diagnostics: diagnostics),
            overLocalNetwork: { KotlinBoolean(value: LocalWifiGames.chosen) }
        )
        let simulated: SimulatedGames? = IosGameKt.iosSimulatedGames(
            files: SimulatedGameFiles(directory: caches.appendingPathComponent("simulated-game", isDirectory: true)),
            sampleImages: DrawnSampleImages(),
            // The UI tests' whole game (issue #86) audits each result: it must hold still.
            resultsWaitForTheHost: ProcessInfo.processInfo.arguments.contains("--results-wait-for-the-host")
        )
        #else
        let sessions: SessionFactory = nearby
        let simulated: SimulatedGames? = nil
        #endif
        let preparer = PhotoPreparer(directory: PhotoPreparer.appDirectory)
        // Copies left by a session that the system killed go too.
        preparer.clear()
        let players = UserDefaultsPlayerStore()
        let controller = IosGameKt.iosGameController(
            players: players,
            sessions: sessions,
            preparer: preparer,
            simulatedGames: simulated,
            classifier: IosClassifierKt.iosVisionClassifier(swift: VisionPhotoClassifier()),
            analysisStore: FileAnalysisStore.forApp(),
            diagnostics: diagnostics
        )
        return GameModel(
            controller: controller,
            pickedDirectory: preparer.pickedDirectory,
            reports: BugReportModel.forApp(game: controller, localPlayerId: players.playerId, log: diagnostics)
        )
    }
}

/// A photo picked in the system picker, not read yet. The tests make their own: only the system makes
/// a `PhotosPickerItem` that has a photo to load.
struct PickedPhoto {
    let identifier: String?
    /// The photo's data, or nil when the system could not give it.
    let load: @MainActor () async -> Data?
}

extension PickedPhoto {
    init(_ item: PhotosPickerItem) {
        self.init(identifier: item.itemIdentifier) { try? await item.loadTransferable(type: Data.self) }
    }
}

/// How many of the player's photos are ready, out of those on their way (issue #179).
struct PhotoProgress: Equatable {
    var done: Int
    let total: Int
}

/// This phone's player in the app's private settings. The id is the only identifier that travels
/// on the wire, so it never changes; the name is empty until the player chooses one (audit S9).
final class UserDefaultsPlayerStore: NSObject, LocalPlayerStore {
    private let defaults: UserDefaults
    private static let idKey = "player_id"
    private static let nameKey = "display_name"

    /// Kept between games, under the same names as on Android; they never leave the phone.
    var importFilters: ImportFilters {
        get { IosImportFiltersKt.storedImportFilters(defaults: defaults) }
        set { IosImportFiltersKt.storeImportFilters(defaults: defaults, filters: newValue) }
    }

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

