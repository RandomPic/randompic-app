#if DEBUG
import Foundation
import Shared
import SwiftUI

/// Debug builds only (issue #54): one screen of the App Store screenshots, drawn from fixed data when
/// the app starts with `--store-screen <name>`, in the language the system gives the app. The same
/// players, photo, scores and filters as the Google Play screenshots (`StoreScreenshotsTest` on
/// Android). `StoreScreenshotTests` (UI tests) launches each one and keeps its screenshot.
enum StoreScreen: String, CaseIterable {
    case round = "1-round"
    case reveal = "2-reveal"
    case lobby = "3-lobby"
    case scores = "4-scores"
    case filters = "5-filters"

    /// The screen that the launch arguments ask for, if any.
    static var requested: StoreScreen? {
        let arguments = ProcessInfo.processInfo.arguments
        guard let index = arguments.firstIndex(of: "--store-screen"), index + 1 < arguments.count else { return nil }
        return StoreScreen(rawValue: arguments[index + 1])
    }

    /// The photo of the round (`store/photos/round.jpg`), which the UI test hands over in base64:
    /// written to this app's temporary folder, as a file URL.
    static func photo(environment: [String: String] = ProcessInfo.processInfo.environment) -> String? {
        guard let encoded = environment["RANDOMPIC_STORE_PHOTO"], let data = Data(base64Encoded: encoded) else { return nil }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("store-round.jpg")
        guard (try? data.write(to: url)) != nil else { return nil }
        return url.absoluteString
    }
}

/// The screen of `StoreScreen`, as the game would show it.
struct StoreScreenView: View {
    let screen: StoreScreen
    let photo: String?
    /// The language of the albums' names, which are the player's own.
    var french = Locale.preferredLanguages.first?.hasPrefix("fr") == true

    private static let players = [
        PlayerLine(id: "lea", name: "Léa"),
        PlayerLine(id: "hugo", name: "Hugo"),
        PlayerLine(id: "chloe", name: "Chloé"),
        PlayerLine(id: "sam", name: "Sam"),
    ]

    var body: some View {
        NavigationStack {
            content.toolbar(.hidden, for: .navigationBar)
        }
        .preferredColorScheme(.dark)
    }

    @ViewBuilder
    private var content: some View {
        switch screen {
        case .round:
            // Nine seconds left, the clock stopped.
            RoundView(
                photoURI: photo, roundKey: "store", options: Self.players, hasVoted: false,
                deadlineMs: 1_009_000, onVote: { _ in }, now: { Date(timeIntervalSince1970: 1_000) },
                progress: RoundProgress(number: 3, total: 10), isHost: true
            )
        case .reveal:
            RevealView(
                photoURI: photo, ownerName: "Chloé", isHost: true, onNext: {},
                progress: RoundProgress(number: 3, total: 10),
                result: ResultLines(answer: .right, earned: 1, ranking: [
                    RankingLine(id: "hugo", name: "Hugo", rank: 1, points: 3, earned: 1),
                    RankingLine(id: "lea", name: "Léa", rank: 2, points: 2, earned: 1, isLocal: true),
                    RankingLine(id: "chloe", name: "Chloé", rank: 2, points: 2, earned: 2),
                    RankingLine(id: "sam", name: "Sam", rank: 4, points: 1, earned: 0),
                ])
            )
        case .lobby:
            let modes = GameModePresets.shared.beta
            let mode = modes.first { $0.name == "Competitive" } ?? modes[0]
            LobbyView(
                // Everyone confirmed the 50 photos of the minimum, this player too: nothing left to choose.
                players: Self.players.map { PlayerLine(id: $0.id, name: $0.name, count: 50) },
                isHost: true,
                modeName: mode.name,
                modeNames: modes.map(\.name),
                minimum: (mode.importConstraint as? MinimumPhotosConstraint).map { Int($0.minCount) },
                canStart: true,
                onStart: {}, onModeSelected: { _ in }, onMinimumChanged: { _ in }, onLeave: {}, onChoosePhotos: {}, onFilters: {},
                canChoosePhotos: false,
                rounds: mode.totalRounds?.intValue
            )
        case .scores:
            ScoreView(
                ranked: zip(Self.players, [6, 7, 4, 3]).map { PlayerLine(id: $0.id, name: $0.name, count: $1) }
                    .sorted { $0.count > $1.count },
                isHost: true, showScores: true, onReturnToLobby: {}
            )
        case .filters:
            // Without the sorting settings, which sit below the screen: their heading was cut in
            // half by the bottom of the English screen.
            ImportFiltersView(
                filters: filters, albums: albums, canChooseAlbums: true, onChange: { _ in }, onDone: {},
                categories: ["document", "screen"]
            )
        }
    }

    /// Two albums, so that the list ends on the screen in both languages: a third one was cut in
    /// half by the bottom of the English screen.
    private var albums: [AlbumLine] {
        french
            ? [AlbumLine(name: "Vacances 2026", count: 214), AlbumLine(name: "Recettes", count: 38)]
            : [AlbumLine(name: "Holidays 2026", count: 214), AlbumLine(name: "Recipes", count: 38)]
    }

    /// The defaults (screenshots, documents and screens left out), from the last year, the recipes
    /// aside: an album in sight on the screenshot.
    private var filters: ImportFilters {
        let defaults = UserDefaults(suiteName: "store-screens-\(UUID().uuidString)")!
        return IosImportFiltersKt.storedImportFilters(defaults: defaults)
            .changing(period: .lastYear, albumChoice: .except, excludeScreenshots: nil, excludeSelfies: nil)
            .togglingAlbum(name: albums[1].name)
    }
}
#endif
