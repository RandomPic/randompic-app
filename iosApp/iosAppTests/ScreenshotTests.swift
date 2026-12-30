import Shared
import SwiftUI
import UIKit
import XCTest

/// The game screens drawn on this simulator and compared with their references in Screenshots/
/// (issue #47). A missing or different capture fails, and is printed in the log in base64 so that
/// it can be looked at and committed without a Mac.
@MainActor
final class ScreenshotTests: XCTestCase {

    private let players = [
        PlayerLine(id: "a", name: "Antoine", count: 24),
        PlayerLine(id: "b", name: "Ana", count: 31),
        PlayerLine(id: "c", name: "Ben", count: 12),
        PlayerLine(id: "d", name: "Chloé", count: 20),
    ]

    /// The lobby's players: one ready, one still choosing their photos, one short of the minimum.
    private let lobbyPlayers = [
        PlayerLine(id: "a", name: "Antoine", count: 24),
        PlayerLine(id: "b", name: "Ana", count: 0),
        PlayerLine(id: "c", name: "Ben", count: 12),
        PlayerLine(id: "d", name: "Chloé", count: 20),
    ]

    /// A photo for the round and reveal screens: a drawn landscape, the same on every run.
    private static let photo: String = {
        let size = CGSize(width: 900, height: 1200)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor(red: 0.53, green: 0.75, blue: 0.92, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            UIColor(red: 0.98, green: 0.80, blue: 0.30, alpha: 1).setFill()
            context.cgContext.fillEllipse(in: CGRect(x: 560, y: 180, width: 220, height: 220))
            UIColor(red: 0.30, green: 0.58, blue: 0.36, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 760, width: size.width, height: 440))
        }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("screenshot-photo.png")
        try? image.pngData()?.write(to: url)
        return url.absoluteString
    }()

    func testStart() throws {
        try verify("start", StartView(
            displayName: "Antoine", discovering: false, connecting: false, hosts: [],
            onNameChanged: { _ in }, onHost: {}, onJoin: {}, onCancelJoin: {}, onHostSelected: { _ in }
        ) { EmptyView() })
    }

    func testStartWithoutAName() throws {
        try verify("start_no_name", StartView(
            displayName: "", discovering: false, connecting: false, hosts: [],
            onNameChanged: { _ in }, onHost: {}, onJoin: {}, onCancelJoin: {}, onHostSelected: { _ in }
        ) { EmptyView() })
    }

    func testLookingForGames() throws {
        try verify("start_searching", StartView(
            displayName: "Antoine", discovering: true, connecting: false,
            hosts: [HostLine(id: "1", name: "Ana's iPhone"), HostLine(id: "2", name: "Pixel 9")],
            onNameChanged: { _ in }, onHost: {}, onJoin: {}, onCancelJoin: {}, onHostSelected: { _ in }
        ) { EmptyView() })
    }

    func testLobbyOfTheHost() throws {
        try verify("lobby_host", lobby(isHost: true))
    }

    func testLobbyOfAGuest() throws {
        try verify("lobby_guest", lobby(isHost: false))
    }

    func testLobbyWhileThePhotosArePrepared() throws {
        try verify("lobby_preparing", lobby(isHost: true, canChoosePhotos: false, preparation: PhotoProgress(done: 12, total: 50)))
    }

    func testLobbyWithARenewalOffer() throws {
        // This player's photos are ready: only the renewal adds more.
        try verify("lobby_renewal", lobby(isHost: false, canChoosePhotos: false, renewal: RenewalLine(shownPhotos: 17, newPhotos: 17)))
    }

    /// The host after a game: they can invite everyone to add photos, once (issue #208).
    func testLobbyOfTheHostAfterAGame() throws {
        var view = lobby(isHost: true, canChoosePhotos: false)
        view.canInviteEveryone = true
        try verify("lobby_invite", view)
        view.canInviteEveryone = false
        view.everyoneInvited = true
        try verify("lobby_invited", view)
    }

    func testConnectionCode() throws {
        try verify("connection_code", ZStack {
            lobby(isHost: true)
            ConnectionConfirmView(phoneName: "Pixel 9", code: "4821", onAccept: {}, onDecline: {})
        })
    }

    func testConnecting() throws {
        try verify("start_connecting", StartView(
            displayName: "Alex", discovering: false, connecting: true, hosts: [],
            onNameChanged: { _ in }, onHost: {}, onJoin: {}, onCancelJoin: {}, onHostSelected: { _ in }
        ) { EmptyView() })
    }

    func testRound() throws {
        try verify("round", RoundView(
            photoURI: Self.photo, roundKey: "m1", options: players, hasVoted: false,
            deadlineMs: 1_012_000, onVote: { _ in }, now: { Date(timeIntervalSince1970: 1_000) },
            progress: RoundProgress(number: 3, total: 10), isHost: true
        ))
    }

    func testRoundWhileThePhotoTravels() throws {
        // This phone has the photo, and shows no sign of it.
        try verify("round_waiting", RoundView(
            photoURI: Self.photo, roundKey: "m1", options: players, hasVoted: false, isOpen: false,
            deadlineMs: nil, onVote: { _ in }, progress: RoundProgress(number: 3, total: 10), isHost: true
        ))
    }

    func testRoundAfterTheVote() throws {
        try verify("round_voted", RoundView(
            photoURI: Self.photo, roundKey: "m1", options: players, hasVoted: true,
            deadlineMs: 1_004_000, onVote: { _ in }, now: { Date(timeIntervalSince1970: 1_000) },
            progress: RoundProgress(number: 3, total: 10)
        ))
    }

    func testReveal() throws {
        try verify("reveal", RevealView(
            photoURI: Self.photo, ownerName: "Ana", isHost: true, onNext: {},
            progress: RoundProgress(number: 3, total: 10),
            result: ResultLines(answer: .right, earned: 1, ranking: [
                RankingLine(id: "b", name: "Ana", rank: 1, points: 4, earned: 2),
                RankingLine(id: "a", name: "Antoine", rank: 2, points: 2, earned: 1, isLocal: true),
                RankingLine(id: "c", name: "Ben", rank: 2, points: 2, earned: 0),
            ])
        ))
    }

    /// Casual keeps no score: only whether the player found it.
    func testRevealWithoutPoints() throws {
        try verify("reveal_casual", RevealView(
            photoURI: Self.photo, ownerName: "Ana", isHost: false, onNext: {},
            progress: RoundProgress(number: 3, total: 10), result: ResultLines(answer: .none)
        ))
    }

    /// The fullest result: eight players, long names, and the biggest numbers of the modes to come.
    private var revealWithEightPlayers: RevealView {
        let lines: [(String, Int, Int, Int)] = [
            ("Maximilien", 1, 48, 12), ("Bob", 2, 36, 0), ("Chloé", 2, 36, 0), ("Dan", 4, 24, 6),
            ("Emma", 5, 18, 0), ("Farid", 6, 12, 0), ("Gabrielle", 7, 6, 5), ("Hugo", 8, 0, 0),
        ]
        return RevealView(
            photoURI: Self.photo, ownerName: "Gabrielle", isHost: true, onNext: {},
            progress: RoundProgress(number: 9, total: 10),
            result: ResultLines(answer: .wrong, earned: 0, ranking: lines.map {
                RankingLine(id: $0.0, name: $0.0, rank: $0.1, points: $0.2, earned: $0.3, isLocal: $0.0 == "Bob")
            })
        )
    }

    func testRevealWithEightPlayers() throws {
        try verify("reveal_eight_players", revealWithEightPlayers)
    }

    func testRevealWithEightPlayersAndLargeText() throws {
        try verify("reveal_eight_players_large_text", revealWithEightPlayers, typeSize: .accessibility3)
    }

    func testScores() throws {
        try verify("scores", ScoreView(ranked: players.sorted { $0.count > $1.count }, isHost: false, showScores: true, onReturnToLobby: {}))
    }

    // MARK: - The review of the photos (decision D1, issue #207)

    func testReview() throws {
        try verify("review", review(Self.reviewPhotos.map { ReviewLine(uri: $0) }))
    }

    func testReviewOfAReplacement() throws {
        // The second photo was taken out: a new one took its place, and the gallery had no more for
        // another one taken out, so the pool is one short.
        var photos = Self.reviewPhotos.dropLast().map { ReviewLine(uri: $0) }
        photos[1].isNew = true
        try verify("review_replacement", review(photos, canUndo: true, onPickMore: {}))
    }

    func testReviewWhileThePhotosAreDrawn() throws {
        // The spinner next to the count is not drawn in an image.
        try verify("review_drawing", review(Self.reviewPhotos.prefix(12).map { ReviewLine(uri: $0) }, drawing: true))
    }

    func testReviewOfARenewal() throws {
        try verify("review_renewal", review(Self.reviewPhotos.prefix(17).map { ReviewLine(uri: $0, isNew: false) }, wanted: 17, renewal: true))
    }

    func testAPhotoOfTheReviewShownLarge() throws {
        try verify("review_enlarged", PhotoReviewView(
            photos: Self.reviewPhotos.map { ReviewLine(uri: $0) }, wanted: 50,
            onTurnDown: { _ in }, onUndo: {}, onConfirm: {}, onBack: {}, enlarged: Self.photo
        ))
    }

    func testPhotoFilters() throws {
        try verify("filters", ImportFiltersView(
            filters: newPlayersFilters(), albums: albums, canChooseAlbums: true, onChange: { _ in }, onDone: {}
        ))
    }

    func testPhotoFiltersWithOnlySomeAlbums() throws {
        let filters = newPlayersFilters().changing(
            period: .lastYear, albumChoice: .only, excludeScreenshots: nil, excludeSelfies: KotlinBoolean(value: true)
        )
        try verify("filters_albums", ImportFiltersView(
            filters: filters, albums: albums, canChooseAlbums: true, onChange: { _ in }, onDone: {}
        ))
    }

    func testPhotoFiltersWithTheSortingOfThePhotos() throws {
        // Documents left out (the default), screens kept, the library being sorted in the lobby.
        let filters = newPlayersFilters().togglingCategory(name: "screen")
        try verify("filters_sorting", ImportFiltersView(
            filters: filters, albums: albums, canChooseAlbums: true, onChange: { _ in }, onDone: {},
            categories: ["document", "screen"],
            analysis: AnalysisProgress(analyzed: 120, toAnalyze: 450, classifierFailed: false),
            onAnalyzeAgain: {}, onClearAnalysis: {}
        ))
    }

    // MARK: - Open source licenses (issue #142)

    func testLicenses() throws {
        let notices = try LicenseFixtures.notices()
        try verify("licenses", LicensesView(notices: notices, licenseText: { _ in nil }, onBack: {}))
    }

    func testTheTextOfALicense() throws {
        // Nearby Connections, fourth in the list, under the Apache license.
        let notices = try LicenseFixtures.notices()
        try verify("license_text", LicensesView(
            notices: notices,
            licenseText: { $0 == "Apache-2.0" ? LicenseFixtures.apache : nil },
            onBack: {},
            open: 3
        ))
    }

    func testStartWithTheBugReport() throws {
        try verify("start_report", startWithTheBugReport())
    }

    func testWritingABugReport() throws {
        try verify("report_writing", BugReportView(state: Self.report(.writing), onClose: {}))
    }

    func testCheckingABugReport() throws {
        try verify("report_checking", BugReportView(state: Self.report(.checking), onClose: {}))
    }

    func testAKeptBugReport() throws {
        try verify("report_kept", BugReportView(state: Self.report(.kept), onClose: {}))
    }

    // MARK: - The largest text sizes (issue #52): the page scrolls, nothing is cut short. The images
    // show the top of each page.

    func testStartWithLargeText() throws {
        try verify("start_large_text", StartView(
            displayName: "", discovering: false, connecting: false, hosts: [],
            onNameChanged: { _ in }, onHost: {}, onJoin: {}, onCancelJoin: {}, onHostSelected: { _ in }
        ) { EmptyView() }, typeSize: .accessibility3)
    }

    func testReviewWithLargeText() throws {
        try verify("review_large_text", review(Self.reviewPhotos.map { ReviewLine(uri: $0) }), typeSize: .accessibility3)
    }

    func testTheNewMarkFollowsThePlayersTextSize() {
        // The mark is drawn, not laid out as text: its font must still grow with the text size.
        let usual = NewMark.font(at: .large)
        let caption = UIFont.preferredFont(forTextStyle: .caption1, compatibleWith: UITraitCollection(preferredContentSizeCategory: .large))
        XCTAssertEqual(usual.pointSize, caption.pointSize)
        XCTAssertTrue(usual.fontDescriptor.symbolicTraits.contains(.traitBold))
        XCTAssertLessThan(NewMark.font(at: .xSmall).pointSize, usual.pointSize)
        XCTAssertGreaterThan(NewMark.font(at: .accessibility3).pointSize, NewMark.font(at: .xxxLarge).pointSize)
    }

    func testLobbyWithLargeText() throws {
        try verify("lobby_host_large_text", lobby(isHost: true), typeSize: .accessibility3)
    }

    func testConnectionCodeWithLargeText() throws {
        try verify(
            "connection_code_large_text",
            ConnectionConfirmView(phoneName: "Pixel 9", code: "4821", onAccept: {}, onDecline: {}),
            typeSize: .accessibility3
        )
    }

    func testRoundWithLargeText() throws {
        try verify("round_large_text", RoundView(
            photoURI: Self.photo, roundKey: "m1", options: players, hasVoted: false,
            deadlineMs: 1_012_000, onVote: { _ in }, now: { Date(timeIntervalSince1970: 1_000) },
            progress: RoundProgress(number: 3, total: 10), isHost: true
        ), typeSize: .accessibility3)
    }

    func testScoresWithLargeText() throws {
        try verify(
            "scores_large_text",
            ScoreView(ranked: players.sorted { $0.count > $1.count }, isHost: true, showScores: true, onReturnToLobby: {}),
            typeSize: .accessibility3
        )
    }

    func testPhotoFiltersWithLargeText() throws {
        try verify("filters_large_text", ImportFiltersView(
            filters: newPlayersFilters(), albums: albums, canChooseAlbums: true, onChange: { _ in }, onDone: {}
        ), typeSize: .accessibility3)
    }

    func testLicensesWithLargeText() throws {
        let notices = try LicenseFixtures.notices()
        try verify(
            "licenses_large_text",
            LicensesView(notices: notices, licenseText: { _ in nil }, onBack: {}),
            typeSize: .accessibility3
        )
    }

    func testStartWithTheBugReportAndLargeText() throws {
        try verify("start_report_large_text", startWithTheBugReport(), typeSize: .accessibility3)
    }

    func testWritingABugReportWithLargeText() throws {
        try verify("report_writing_large_text", BugReportView(state: Self.report(.writing), onClose: {}), typeSize: .accessibility3)
    }

    func testCheckingABugReportWithLargeText() throws {
        try verify("report_checking_large_text", BugReportView(state: Self.report(.checking), onClose: {}), typeSize: .accessibility3)
    }

    private let albums = [
        AlbumLine(name: "Holidays 2026", count: 214),
        AlbumLine(name: "Me", count: 38),
        AlbumLine(name: "Recipes", count: 12),
    ]

    private func startWithTheBugReport() -> some View {
        StartView(
            displayName: "Antoine", discovering: false, connecting: false, hosts: [],
            onNameChanged: { _ in }, onHost: {}, onJoin: {}, onCancelJoin: {}, onHostSelected: { _ in }, onReport: {}
        ) { EmptyView() }
    }

    /// A report on a made-up iPhone, as the shared serializer writes it.
    private static func report(_ step: ReportStep) -> BugReportUiState {
        let words = "The photo of round 3 never came to my phone."
        let payload = ReportSerializer.shared.encode(report: BugReport(
            schemaVersion: 1,
            category: .voting,
            userDescription: words,
            app: AppContext(versionName: "1.0", versionCode: 12, buildType: "release", gitSha: "abc1234"),
            device: DeviceContext(
                platform: .ios, osVersion: "18.2", manufacturer: "Apple", model: "iPhone17,1", locale: "en-US",
                screenWidthDp: 402, screenHeightDp: 874, freeStorageMb: 12_000, apiLevel: nil, playServicesAvailable: nil
            ),
            session: nil,
            permissions: [PermissionState(kind: .photoLibrary, granted: true), PermissionState(kind: .bluetooth, granted: true)],
            events: [],
            crash: nil
        ))
        return BugReportUiState(
            category: .voting, description: words, step: step, payload: step == .writing ? nil : payload, keptReportRefused: false
        )
    }

    private func newPlayersFilters() -> ImportFilters {
        IosImportFiltersKt.storedImportFilters(defaults: UserDefaults(suiteName: "ScreenshotTests-\(UUID().uuidString)")!)
    }

    private func lobby(
        isHost: Bool, canChoosePhotos: Bool = true, preparation: PhotoProgress? = nil, renewal: RenewalLine? = nil
    ) -> LobbyView {
        LobbyView(
            players: lobbyPlayers, isHost: isHost, modeName: "Competitive", modeNames: ["Casual", "Competitive", "Champion"],
            minimum: 20, canStart: false, onStart: {}, onModeSelected: { _ in }, onMinimumChanged: { _ in }, onLeave: {},
            onChoosePhotos: {}, onFilters: {}, canChoosePhotos: canChoosePhotos, preparation: preparation, renewal: renewal,
            rounds: 10
        )
    }

    private func review(
        _ photos: [ReviewLine], wanted: Int = 50, drawing: Bool = false, canUndo: Bool = false, renewal: Bool = false,
        onPickMore: (() -> Void)? = nil
    ) -> PhotoReviewView {
        PhotoReviewView(
            photos: photos, wanted: wanted, drawing: drawing, canUndo: canUndo, renewal: renewal,
            onTurnDown: { _ in }, onUndo: {}, onConfirm: {}, onBack: {}, onPickMore: onPickMore, onFilters: {}
        )
    }

    /// 50 drawn photos for the review, each its own: a sky, a sun and a hill, in colours of their
    /// own, the same on every run.
    private static let reviewPhotos: [String] = (0..<50).map { index in
        let size = CGSize(width: 300, height: 400)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let hue = CGFloat(index) / 50
        let image = UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor(hue: hue, saturation: 0.35, brightness: 0.9, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            UIColor(hue: 0.13, saturation: 0.7, brightness: 0.98, alpha: 1).setFill()
            let sun = CGFloat(index % 5) * 50
            context.cgContext.fillEllipse(in: CGRect(x: 30 + sun, y: 50 + CGFloat(index % 3) * 30, width: 70, height: 70))
            UIColor(hue: (hue + 0.4).truncatingRemainder(dividingBy: 1), saturation: 0.55, brightness: 0.55, alpha: 1).setFill()
            context.cgContext.fillEllipse(in: CGRect(x: -100, y: 240 + CGFloat(index % 4) * 15, width: 500, height: 300))
        }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("review-photo-\(index).png")
        try? image.pngData()?.write(to: url)
        return url.absoluteString
    }

    // MARK: - Capture and comparison

    /// An iPhone 15's screen, in points.
    private static let size = CGSize(width: 390, height: 844)

    private func verify<V: View>(
        _ name: String, _ view: V, typeSize: DynamicTypeSize = .large, file: StaticString = #filePath, line: UInt = #line
    ) throws {
        let renderer = ImageRenderer(
            content: view.frame(width: Self.size.width, height: Self.size.height)
                .environment(\.colorScheme, .dark)
                .environment(\.dynamicTypeSize, typeSize)
                .environment(\.drawnAsImage, true)
        )
        renderer.scale = 2
        let image = try XCTUnwrap(renderer.uiImage, "\(name) could not be drawn", file: file, line: line)
        let png = try XCTUnwrap(image.pngData(), file: file, line: line)

        let reference = Bundle(for: Self.self).url(forResource: name, withExtension: "png", subdirectory: "Screenshots")
            .flatMap { UIImage(contentsOfFile: $0.path) }
        guard let reference else {
            report(name, png)
            XCTFail("\(name): no reference in iosAppTests/Screenshots; the capture is in the log", file: file, line: line)
            return
        }
        let difference = Self.differingPixels(image, reference)
        if difference > 0.002 {
            report(name, png)
            XCTFail("\(name) differs from its reference on \(Int(difference * 1000)) ‰ of its pixels; the capture is in the log", file: file, line: line)
        }
    }

    /// The share of pixels that differ noticeably, or 1 when the sizes differ.
    private static func differingPixels(_ a: UIImage, _ b: UIImage) -> Double {
        guard let left = rgba(a), let right = rgba(b), left.count == right.count else { return 1 }
        var differing = 0
        for index in stride(from: 0, to: left.count, by: 4) {
            let delta = (0..<3).map { abs(Int(left[index + $0]) - Int(right[index + $0])) }.max() ?? 0
            if delta > 16 { differing += 1 }
        }
        return Double(differing) / Double(left.count / 4)
    }

    private static func rgba(_ image: UIImage) -> [UInt8]? {
        guard let cgImage = image.cgImage else { return nil }
        let width = cgImage.width, height = cgImage.height
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return false }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        return drawn ? pixels : nil
    }

    /// Prints the capture in lines short enough for the CI log, and keeps a copy in the temporary folder.
    private func report(_ name: String, _ png: Data) {
        let encoded = png.base64EncodedString()
        print("BEGIN-IOS-SCREENSHOT \(name)")
        var start = encoded.startIndex
        while start < encoded.endIndex {
            let end = encoded.index(start, offsetBy: 4_000, limitedBy: encoded.endIndex) ?? encoded.endIndex
            print(encoded[start..<end])
            start = end
        }
        print("END-IOS-SCREENSHOT")
        try? png.write(to: FileManager.default.temporaryDirectory.appendingPathComponent("\(name).png"))
    }
}
