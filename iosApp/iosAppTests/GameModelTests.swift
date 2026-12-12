#if DEBUG
import Shared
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
        defaults.removePersistentDomain(forName: suite)
    }

    private func model() -> GameModel {
        let controller = IosGameKt.iosGameController(
            players: UserDefaultsPlayerStore(defaults: defaults),
            // No radio in these tests: the transport is only made for a real game.
            sessions: IosSessionFactory(newTransport: { fatalError("no radio in these tests") }),
            preparer: PhotoPreparer(),
            simulatedGames: IosGameKt.iosSimulatedGames(files: SimulatedGameFiles(directory: directory), sampleImages: DrawnSampleImages())
        )
        return GameModel(controller: controller)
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

        // Each simulated player asks to join, one code at a time.
        for _ in 0..<2 {
            let pending = try await until { game.state.pendingConnection }
            XCTAssertEqual(pending.authenticationDigits.count, 4)
            game.controller.acceptConnection()
            _ = try await until { game.state.pendingConnection == nil ? true : nil }
        }
        let lobby = try await until { game.state.canStart ? game.state.session : nil }
        XCTAssertEqual(lobby.players.map(\.displayName), ["Tester", "Ana (sim)", "Ben (sim)"])
        XCTAssertEqual(lobby.manifestSizes["simulated-1"]?.intValue, 3)

        game.controller.startGame()
        var rounds = 0
        while try await until({ game.state.session.map { $0.state == .lobby ? nil : $0.state } }) == .inRound {
            // The photo arrives from its owner's phone and decodes at screen size.
            let uri = try await until { game.state.currentRoundUri }
            let photo = await RoundPhotoView.load(uri)
            XCTAssertNotNil(photo, "round \(rounds + 1) photo decodes")
            let options = try XCTUnwrap(game.state.session?.voteOptions())
            XCTAssertEqual(options.count, 3)

            game.controller.submitVote(guessedOwnerId: options[0].id)
            _ = try await until { game.state.session?.state == .reveal ? true : nil }
            game.controller.nextRound()
            rounds += 1
            _ = try await until { game.state.session?.state != .reveal ? true : nil }
        }

        XCTAssertEqual(rounds, 6, "three photos for each simulated player")
        let ended = try XCTUnwrap(game.state.session)
        XCTAssertEqual(ended.state, .ended)
        XCTAssertEqual(ended.scores.count, 3)

        game.controller.leaveSession()
        _ = try await until { game.state.session == nil ? true : nil }
        let left = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        XCTAssertTrue(left.isEmpty, "the received photos go with the session: \(left)")
    }

    func testErrorsAreWordedAsOnAndroid() {
        XCTAssertEqual(
            errorText(GameErrorHost(error: HostErrorNotEnoughPhotos(playerNames: ["Ana", "Ben"]))),
            "Not enough photos to start: Ana, Ben must import more."
        )
        XCTAssertEqual(errorText(GameErrorHost(error: HostErrorNotEnoughPlayers.shared)), "Need at least 2 players to start a game.")
        XCTAssertEqual(errorText(GameErrorGuest(error: ClientErrorHostLost.shared)), "Lost connection to the host.")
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

    private func until<T>(timeout: TimeInterval = 30, _ value: () -> T?) async throws -> T {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if let found = value() { return found }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        throw NSError(domain: "GameModelTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "timed out after \(timeout) s"])
    }
}
#endif
