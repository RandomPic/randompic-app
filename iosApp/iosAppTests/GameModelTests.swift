#if DEBUG
import Shared
import SwiftUI
import XCTest

/// The iOS app's game model (issue #47): the shared controller driven as the screens drive it,
/// through a whole game against simulated players on this simulator, with the app's own files,
/// drawn photos and decoding.
@MainActor
final class GameModelTests: XCTestCase {

    private var directory: URL!
    private var defaults: UserDefaults!
    private var suite: String!

    override func setUp() {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        suite = "GameModelTests-\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suite)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
        for name in [suite!, "\(suite!)-host", "\(suite!)-guest"] { defaults.removePersistentDomain(forName: name) }
    }

    private func model() -> GameModel {
        let controller = IosGameKt.iosGameController(
            players: UserDefaultsPlayerStore(defaults: defaults),
            // No radio in these tests: the transport is only made for a real game.
            sessions: IosSessionFactory(newTransport: { fatalError("no radio in these tests") }, diagnostics: DiagnosticLogNoOp.shared),
            preparer: CopyingPreparer(directory: directory.appendingPathComponent("prepared")),
            simulatedGames: IosGameKt.iosSimulatedGames(
                files: SimulatedGameFiles(directory: directory.appendingPathComponent("received")),
                sampleImages: DrawnSampleImages(),
                resultsWaitForTheHost: false
            ),
            classifier: nil,
            analysisStore: nil,
            diagnostics: DiagnosticLogNoOp.shared
        )
        let made = GameModel(controller: controller)
        game = made
        return made
    }

    func testThePhoneStaysAwakeOnlyWhileTheAppIsOnScreen() {
        final class FakeTimer: IdleTimer { var isIdleTimerDisabled = false }
        let timer = FakeTimer()
        keepScreenOn(in: .active, timer: timer)
        XCTAssertTrue(timer.isIdleTimerDisabled, "no sleep in the middle of a game")
        for phase in [ScenePhase.inactive, .background] {
            timer.isIdleTimerDisabled = true
            keepScreenOn(in: phase, timer: timer)
            XCTAssertFalse(timer.isIdleTimerDisabled, "the system locks the phone again")
        }
    }

    func testThePlayerKeepsTheirIdAndTheirCleanedName() {
        let store = UserDefaultsPlayerStore(defaults: defaults)
        let id = store.playerId
        XCTAssertEqual(UserDefaultsPlayerStore(defaults: defaults).playerId, id, "the id never changes")

        let game = model()
        defer { game.release() }
        game.controller.setDisplayName(name: "  Antoine   P. ")
        XCTAssertEqual(game.controller.currentUiState.displayName, "Antoine P.")
        game.controller.setDisplayName(name: "   ")
        XCTAssertEqual(store.displayName, "Antoine P.", "a blank name is not kept")
    }

    func testThePhotoFiltersAreKeptBetweenGames() {
        let store = UserDefaultsPlayerStore(defaults: defaults)
        XCTAssertTrue(store.importFilters.excludeScreenshots, "screenshots are left out by default")
        XCTAssertFalse(store.importFilters.excludeSelfies)

        store.importFilters = store.importFilters
            .changing(period: .lastMonth, albumChoice: .except, excludeScreenshots: nil, excludeSelfies: KotlinBoolean(value: true))
            .togglingAlbum(name: "Me")

        let later = UserDefaultsPlayerStore(defaults: defaults).importFilters
        XCTAssertEqual(later.period, .lastMonth)
        XCTAssertEqual(later.albumChoice, .except)
        XCTAssertEqual(later.chosenAlbums, ["Me"])
        XCTAssertTrue(later.excludeSelfies)
    }

    func testNoGameBeforeTheFirstName() {
        let game = model()
        defer { game.release() }

        game.controller.hostSimulatedGame(simulatedPlayers: 2)

        XCTAssertNil(game.controller.currentUiState.session)
    }

    func testAWholeSimulatedGameFromTheLobbyToTheScores() async throws {
        let game = model()
        defer { game.release() }
        game.controller.setDisplayName(name: "Tester")
        game.controller.hostSimulatedGame(simulatedPlayers: 2)

        // Each simulated player asks to join, one code at a time: the next one may ask as soon as
        // the previous one is accepted.
        var accepted: [String] = []
        for player in 1...2 {
            let pending = try await until("player \(player)'s code") {
                game.state.pendingConnection.flatMap { accepted.contains($0.endpointId) ? nil : $0 }
            }
            XCTAssertEqual(pending.authenticationDigits.count, 4)
            accepted.append(pending.endpointId)
            game.controller.acceptConnection()
        }
        // The host brings a photo of their own, as the import does (#48).
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let gallery = directory.appendingPathComponent("gallery.jpg")
        try DrawnSampleImages().image(playerName: "Tester", playerIndex: 0, photoIndex: 0).data().write(to: gallery)
        game.controller.reviewPickedPhotos(uris: [gallery.absoluteString])
        game.controller.confirmPhotos()
        let lobby = try await until("everyone's photos in the lobby") {
            game.state.session.flatMap { session in
                session.players.count == 3 && session.pickPool.count == 7 && game.state.pendingConnection == nil ? session : nil
            }
        }
        XCTAssertTrue(game.state.canStart)
        XCTAssertEqual(lobby.players.map(\.displayName), ["Tester", "Ana (sim)", "Ben (sim)"])
        XCTAssertEqual(lobby.manifestSizes["simulated-1"]?.intValue, 3)

        game.controller.startGame()
        var rounds = 0
        while try await until("the next round", { game.state.session.flatMap { $0.state == .lobby ? nil : $0.state } }) == .inRound {
            // The photo arrives from its owner's phone and decodes at screen size.
            let uri = try await until("round \(rounds + 1)'s photo") {
                game.state.roundIsOpen ? game.state.currentRoundUri : nil
            }
            let photo = await RoundPhotoView.load(uri)
            XCTAssertNotNil(photo, "round \(rounds + 1) photo decodes")
            let options = try XCTUnwrap(game.state.session?.voteOptions())
            XCTAssertEqual(options.count, 3)

            game.controller.submitVote(guessedOwnerId: options[0].id)
            _ = try await until("round \(rounds + 1)'s reveal") { game.state.session?.state == .reveal ? true : nil }
            game.controller.nextRound()
            rounds += 1
            _ = try await until("the end of round \(rounds)'s reveal") { game.state.session?.state != .reveal ? true : nil }
        }

        XCTAssertEqual(rounds, 7, "the host's photo and three for each simulated player")
        let ended = try XCTUnwrap(game.state.session)
        XCTAssertEqual(ended.state, .ended)
        XCTAssertEqual(ended.scores.count, 3)

        game.controller.leaveSession()
        _ = try await until("leaving the game") { game.state.session == nil ? true : nil }
        for folder in ["received", "prepared"] {
            let left = (try? FileManager.default.contentsOfDirectory(atPath: directory.appendingPathComponent(folder).path)) ?? []
            XCTAssertTrue(left.isEmpty, "the \(folder) photos go with the session: \(left)")
        }
    }

    /// Two phones on this simulator, as the debug builds' choice of the local Wi-Fi makes them play
    /// (issue #231): they find each other over Bonjour, show the same code, and share a lobby.
    func testTwoPhonesMeetInTheLobbyOfARealGameOverTheLocalWifi() async throws {
        let host = localWifiGame("host")
        let guest = localWifiGame("guest")
        defer { guest.release(); host.release() }
        game = guest // A step that times out tells the guest's state, with its error.
        let hostName = "Host \(UUID().uuidString.prefix(6))"
        host.controller.setDisplayName(name: hostName)
        guest.controller.setDisplayName(name: "Guest")

        host.controller.hostGame()
        guest.controller.findGames()
        // A loaded macOS runner took 100 s over Bonjour once (LanTransportTests).
        let found = try await until("the host over Bonjour", timeout: 120) {
            guest.state.discoveredEndpoints.first { $0.endpointName == hostName }
        }
        guest.controller.joinGame(endpointId: found.endpointId)
        let atHost = try await until("the code on the host's phone", timeout: 120) { host.state.pendingConnection }
        let atGuest = try await until("the code on the guest's phone", timeout: 120) { guest.state.pendingConnection }
        XCTAssertEqual(atHost.authenticationDigits, atGuest.authenticationDigits)
        XCTAssertEqual(atHost.endpointName, "Guest")
        host.controller.acceptConnection()
        guest.controller.acceptConnection()

        let lobby = try await until("both players in the guest's lobby", timeout: 120) {
            guest.state.session.flatMap { $0.players.count == 2 ? $0 : nil }
        }
        XCTAssertEqual(lobby.players.map(\.displayName), [hostName, "Guest"])
    }

    private func localWifiGame(_ name: String) -> GameModel {
        let folder = directory.appendingPathComponent(name)
        let controller = IosGameKt.iosGameController(
            // Each phone has its own player.
            players: UserDefaultsPlayerStore(defaults: UserDefaults(suiteName: "\(suite!)-\(name)")!),
            sessions: SwitchingSessionFactory(
                nearby: IosSessionFactory(newTransport: { fatalError("no radio in these tests") }, diagnostics: DiagnosticLogNoOp.shared),
                localNetwork: LocalWifiGames.sessions(
                    receivedMediaDirectory: folder.appendingPathComponent("received").path,
                    diagnostics: DiagnosticLogNoOp.shared,
                    handshakeTimeoutMs: 120_000
                ),
                overLocalNetwork: { KotlinBoolean(value: true) }
            ),
            preparer: CopyingPreparer(directory: folder.appendingPathComponent("prepared")),
            simulatedGames: nil,
            classifier: nil,
            analysisStore: nil,
            diagnostics: DiagnosticLogNoOp.shared
        )
        return GameModel(controller: controller)
    }

    func testErrorsAreWordedAsOnAndroid() {
        XCTAssertEqual(
            errorText(GameErrorHost(error: HostErrorNotEnoughPhotos(playerNames: ["Ana", "Ben"]))),
            "Not enough photos to start: Ana, Ben must import more."
        )
        XCTAssertEqual(errorText(GameErrorHost(error: HostErrorNotEnoughPlayers.shared)), "Need at least 2 players to start a game.")
        XCTAssertEqual(
            errorText(GameErrorGuest(error: ClientErrorHostLost.shared)),
            "Lost connection to the host. If the game is still on, join it again to take your place back."
        )
        XCTAssertEqual(
            errorText(GameErrorGuest(error: ClientErrorGameInProgress.shared)),
            "This game has already started. Join once it is back in the lobby."
        )
        XCTAssertEqual(
            errorText(GameErrorGuest(error: ClientErrorHostSilent.shared)),
            "The host does not answer. Check that both phones have the same version of RandomPic, then try again."
        )
        XCTAssertEqual(
            errorText(GameErrorGuest(error: ClientErrorTransport(operation: .sendMedia))),
            "A photo could not be transferred."
        )
        XCTAssertEqual(
            errorText(GameErrorSessionLost.shared),
            "The game stopped while the app was in the background. Host or join a game again."
        )
    }

    func testTheCountdownNeverGoesBelowZero() {
        let now = Date(timeIntervalSince1970: 1_000)
        XCTAssertEqual(secondsUntil(deadlineMs: 1_012_500, now: now), 12)
        XCTAssertEqual(secondsUntil(deadlineMs: 900_000, now: now), 0)
    }

    private struct TimedOut: Error, CustomStringConvertible {
        let description: String
    }

    private func until<T>(_ what: String, timeout: TimeInterval = 30, _ value: () -> T?) async throws -> T {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if let found = value() { return found }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        let message = "waited \(Int(timeout)) s for \(what); last state: \(game?.state.description ?? "none")"
        XCTFail(message)
        throw TimedOut(description: message)
    }

    private var game: GameModel?
}

/// The import's copy step for these tests: a plain copy of a `file:` photo into a folder that the
/// session empties, as the real preparer (#48, #50) will do after stripping the metadata.
private final class CopyingPreparer: NSObject, SwiftPhotoPreparer {
    private let directory: URL

    init(directory: URL) {
        self.directory = directory
    }

    func prepare(sourceUri: String, onPrepared: @escaping (String?) -> Void) {
        guard let source = URL(string: sourceUri), source.isFileURL else { return onPrepared(nil) }
        let copy = directory.appendingPathComponent(UUID().uuidString + ".jpg")
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try FileManager.default.copyItem(at: source, to: copy)
            onPrepared(copy.absoluteString)
        } catch {
            onPrepared(nil)
        }
    }

    func clear() {
        try? FileManager.default.removeItem(at: directory)
    }
}
#endif
