#if DEBUG
import ImageIO
import Photos
import Shared
import UniformTypeIdentifiers
import XCTest

/// The photo import of the iOS app (issue #48, decision D1): how it reads the library, and the
/// prepared copy that is the only thing to leave the phone (audit S5).
@MainActor
final class PhotoImportTests: XCTestCase {

    private var directory: URL!

    override func setUp() {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
    }

    // MARK: - Access and library

    func testTheImportFollowsWhatThePlayerShares() {
        XCTAssertEqual(ImportRoute(.authorized), .library(.full))
        XCTAssertEqual(ImportRoute(.limited), .library(.limited))
        XCTAssertEqual(ImportRoute(.notDetermined), .explain, "the app says why before the system asks")
        XCTAssertEqual(ImportRoute(.denied), .picker)
        XCTAssertEqual(ImportRoute(.restricted), .picker)
        XCTAssertTrue(ImportRoute(.limited).sharesLibrary, "albums can be chosen")
        XCTAssertFalse(ImportRoute(.denied).sharesLibrary)
    }

    func testOnlyAPartlySharedLibraryOffersToChangeItsPhotos() {
        XCTAssertTrue(ImportRoute(.limited).offersToChangeSharedPhotos, "as each tap asks again on Android 14+")
        XCTAssertFalse(ImportRoute(.authorized).offersToChangeSharedPhotos, "everything is shared already")
        XCTAssertFalse(ImportRoute(.notDetermined).offersToChangeSharedPhotos, "the app explains, then the system asks")
        XCTAssertFalse(ImportRoute(.denied).offersToChangeSharedPhotos, "the picker needs no access")
    }

    func testTheImportGoesOnOnceEvenWhenTheSystemAnswersTwice() {
        let lock = NSLock()
        var calls = 0
        let goOn = CallOnce {
            lock.lock()
            calls += 1
            lock.unlock()
        }
        goOn()
        goOn()
        DispatchQueue.concurrentPerform(iterations: 50) { _ in goOn() }
        XCTAssertEqual(calls, 1)
    }

    func testALibraryPhotoIsAddressedByItsIdentifierAlone() {
        let id = "8C1B2C64-6E50-4B57-9F4B-0C2B5B1D2E7A/L0/001"
        let uri = LibraryPhotoURI.of(localIdentifier: id)
        XCTAssertTrue(uri.hasPrefix("photos-asset:"))
        XCTAssertFalse(uri.dropFirst("photos-asset:".count).contains("/"), uri)
        XCTAssertEqual(LibraryPhotoURI.localIdentifier(of: uri), id)
        XCTAssertNil(LibraryPhotoURI.localIdentifier(of: "file:///tmp/a.jpg"))
    }

    func testTheFiltersReadTheLibrarysDatesAlbumsAndMarks() {
        let taken = Date(timeIntervalSince1970: 1_700_000_000)
        let edited = Date(timeIntervalSince1970: 1_700_000_500)
        let photo = photoInfo(localIdentifier: "a/L0/001", createdAt: taken, modifiedAt: edited, album: "Holidays", isScreenshot: true, isSelfie: true)
        XCTAssertEqual(photo.id, "a/L0/001")
        XCTAssertEqual(photo.takenAtMs?.int64Value, 1_700_000_000_000)
        XCTAssertEqual(photo.modifiedAtMs, 1_700_000_500_000)
        XCTAssertEqual(photo.album, "Holidays")
        XCTAssertTrue(photo.isScreenshot)
        XCTAssertTrue(photo.isSelfie)

        let neverEdited = photoInfo(localIdentifier: "b", createdAt: taken, modifiedAt: nil, album: nil, isScreenshot: false, isSelfie: false)
        XCTAssertEqual(neverEdited.modifiedAtMs, 1_700_000_000_000, "as old as it was taken")
        XCTAssertNil(neverEdited.album)
    }

    func testAPickedPhotoKeepsTheSameNameAndNothingOfItsIdentifier() {
        let name = GameModel.pickedName("8C1B2C64/L0/001")
        XCTAssertEqual(name, GameModel.pickedName("8C1B2C64/L0/001"))
        XCTAssertNotEqual(name, GameModel.pickedName("8C1B2C64/L0/002"))
        XCTAssertFalse(name.contains("8C1B2C64"))
        XCTAssertNotEqual(GameModel.pickedName(nil), GameModel.pickedName(nil))
    }

    // MARK: - Prepared copy (audit S5)

    func testThePreparedCopyIsUprightSmallerAndWithoutMetadata() throws {
        // A camera photo lying on its side (orientation 6), with a place, a camera and a date.
        let original = directory.appendingPathComponent("camera.jpg")
        try writeJPEG(to: original, width: 4000, height: 3000, properties: [
            kCGImagePropertyOrientation: 6,
            kCGImagePropertyGPSDictionary: [
                kCGImagePropertyGPSLatitude: 48.8584, kCGImagePropertyGPSLatitudeRef: "N",
                kCGImagePropertyGPSLongitude: 2.2945, kCGImagePropertyGPSLongitudeRef: "E",
            ] as [CFString: Any],
            kCGImagePropertyTIFFDictionary: [kCGImagePropertyTIFFMake: "TestCam", kCGImagePropertyTIFFModel: "One"],
            kCGImagePropertyExifDictionary: [kCGImagePropertyExifDateTimeOriginal: "2026:12:12 10:00:00"],
        ])
        XCTAssertNotNil(properties(of: original)[kCGImagePropertyGPSDictionary], "the test photo has a place")

        let preparer = PhotoPreparer(directory: directory.appendingPathComponent("prepared"))
        let uri = try XCTUnwrap(preparer.prepareNow(original.absoluteString))
        let copy = try XCTUnwrap(URL(string: uri))

        let found = properties(of: copy)
        XCTAssertEqual(found[kCGImagePropertyPixelWidth] as? Int, 1200, "turned upright, then scaled")
        XCTAssertEqual(found[kCGImagePropertyPixelHeight] as? Int, 1600)
        XCTAssertNil(found[kCGImagePropertyGPSDictionary], "no place")
        let tiff = found[kCGImagePropertyTIFFDictionary] as? [CFString: Any]
        XCTAssertNil(tiff?[kCGImagePropertyTIFFMake], "no camera")
        XCTAssertNil(tiff?[kCGImagePropertyTIFFModel])
        let exif = found[kCGImagePropertyExifDictionary] as? [CFString: Any]
        XCTAssertNil(exif?[kCGImagePropertyExifDateTimeOriginal], "no date")
        XCTAssertTrue([nil, 1].contains(found[kCGImagePropertyOrientation] as? Int), "no orientation left to apply")
        XCTAssertTrue(FileManager.default.fileExists(atPath: original.path), "the player's own photo stays")
    }

    func testAPickedPhotoIsDeletedOnceItsCopyIsMade() throws {
        let preparer = PhotoPreparer(directory: directory.appendingPathComponent("prepared"))
        try FileManager.default.createDirectory(at: preparer.pickedDirectory, withIntermediateDirectories: true)
        let picked = preparer.pickedDirectory.appendingPathComponent("picked.jpg")
        try writeJPEG(to: picked, width: 800, height: 600)

        let uri = try XCTUnwrap(preparer.prepareNow(picked.absoluteString))

        XCTAssertFalse(FileManager.default.fileExists(atPath: picked.path))
        let copy = try XCTUnwrap(URL(string: uri))
        XCTAssertEqual(properties(of: copy)[kCGImagePropertyPixelWidth] as? Int, 800, "never scaled up")
        preparer.clear()
        XCTAssertFalse(FileManager.default.fileExists(atPath: copy.path), "the copies go with the session")
    }

    func testWhatIsNotAPhotoIsLeftOut() throws {
        let preparer = PhotoPreparer(directory: directory.appendingPathComponent("prepared"))
        let text = directory.appendingPathComponent("notes.jpg")
        try Data("not a photo".utf8).write(to: text)
        XCTAssertNil(preparer.prepareNow(text.absoluteString))
        XCTAssertNil(preparer.prepareNow(directory.appendingPathComponent("gone.jpg").absoluteString))
        XCTAssertNil(preparer.prepareNow("https://example.com/a.jpg"), "never from the network")
    }

    // MARK: - The review (issue #207)

    func testAPhotoOfTheReviewIsDecodedSmallAndUpright() async throws {
        // A camera photo lying on its side (orientation 6).
        let original = directory.appendingPathComponent("camera.jpg")
        try writeJPEG(to: original, width: 4000, height: 3000, properties: [kCGImagePropertyOrientation: 6])

        let thumbnail = try XCTUnwrap(PhotoThumbnails.decodeFile(original.absoluteString, side: PhotoThumbnails.gridSide))
        let width = try XCTUnwrap(thumbnail.cgImage?.width), height = try XCTUnwrap(thumbnail.cgImage?.height)
        XCTAssertGreaterThan(height, width, "upright")
        // 533 pixels at most on its longest side: rounded, the shortest comes to 399 or 400.
        XCTAssertLessThanOrEqual(height, 533, "small")
        XCTAssertGreaterThanOrEqual(width, 399, "enough to fill a square of 400 pixels")

        let large = try XCTUnwrap(PhotoThumbnails.decodeFile(original.absoluteString, side: PhotoThumbnails.largeSide, fill: false))
        XCTAssertEqual(large.cgImage?.width, 1536, "never at full size")
        XCTAssertEqual(large.cgImage?.height, 2048)

        let first = await PhotoThumbnails.image(original.absoluteString, side: PhotoThumbnails.gridSide)
        let again = await PhotoThumbnails.image(original.absoluteString, side: PhotoThumbnails.gridSide)
        XCTAssertNotNil(first)
        XCTAssertTrue(first === again, "the grid's photos are decoded once")
        XCTAssertNil(PhotoThumbnails.decodeFile("https://example.com/a.jpg", side: 400), "never from the network")
    }

    func testTheReviewSendsNothingUntilThePlayerConfirms() async throws {
        let (game, controller, players) = simulatedLobby()
        defer { game.release() }
        _ = try await until("the lobby") { controller.currentUiState.session }
        let prepared = directory.appendingPathComponent("prepared")

        // Four photos in the library, one of them a screenshot, which the default filters leave out.
        controller.reviewGalleryPhotos(source: IosMediaKt.iosMediaSource(swift: FixedLibrary(photos: try library(of: 4))))
        let review = try await until("the photos to review") {
            game.state.photoReview.flatMap { $0.drawing || $0.photos.isEmpty ? nil : $0 }
        }
        XCTAssertEqual(review.photos.count, 3)
        XCTAssertEqual(game.state.session?.manifestSizes[players.playerId]?.intValue ?? 0, 0, "nothing offered before confirming")
        XCTAssertFalse(FileManager.default.fileExists(atPath: prepared.path), "nothing prepared before confirming")

        // The gallery has no other photo to put in its place: the pool keeps two.
        controller.turnDownPhoto(uri: review.photos[0].uri)
        let turnedDown = try await until("the photo taken out") {
            game.state.photoReview.flatMap { $0.drawing || $0.photos.count != 2 ? nil : $0 }
        }
        XCTAssertTrue(turnedDown.canUndo)
        XCTAssertFalse(turnedDown.photos.contains { $0.uri == review.photos[0].uri })

        controller.confirmPhotos()
        let confirmed = try await until("the confirmed photos in the lobby") {
            game.state.session?.manifestSizes[players.playerId].flatMap { $0.intValue == 2 ? $0 : nil }
        }
        XCTAssertEqual(confirmed.intValue, 2)
        XCTAssertNil(game.state.photoReview, "the review is closed")
        let copies = try FileManager.default.contentsOfDirectory(atPath: prepared.path)
        XCTAssertEqual(copies.filter { $0.hasSuffix(".jpg") }.count, 2, "only the confirmed photos are prepared")
    }

    // MARK: - What the player sees while their photos come (issue #179)

    func testAPhotoThatCannotBeReadIsSaidAndLeftOut() async throws {
        let (game, controller, players) = simulatedLobby()
        defer { game.release() }
        _ = try await until("the lobby") { game.state.session }
        // Three photos to draw, the first of which is no photo.
        let photos = try library(of: 4)
        try Data("not a photo".utf8).write(to: directory.appendingPathComponent("library-0.jpg"))

        controller.reviewGalleryPhotos(source: IosMediaKt.iosMediaSource(swift: FixedLibrary(photos: photos)))
        _ = try await until("the photos to review") {
            game.state.photoReview.flatMap { $0.drawing || $0.photos.count != 3 ? nil : $0 }
        }
        controller.confirmPhotos()

        let error = try await until("the photo left out") { game.state.error as? GameErrorPhotosUnreadable }
        XCTAssertEqual(error.count, 1)
        XCTAssertTrue(errorText(error).hasSuffix(": 1."), errorText(error))
        XCTAssertNil(game.state.photoPreparation, "nothing left to wait for")
        _ = try await until("the other two in the lobby") {
            game.state.session?.manifestSizes[players.playerId].flatMap { $0.intValue == 2 ? $0 : nil }
        }
        XCTAssertTrue(game.state.canChoosePhotos, "the player can choose others")
    }

    func testThePhotosPickedAreCountedWhileTheyAreCopied() async throws {
        let (game, _, _) = simulatedLobby()
        defer { game.release() }
        _ = try await until("the lobby") { game.state.session }
        let file = directory.appendingPathComponent("picked.jpg")
        try writeJPEG(to: file, width: 800, height: 600)
        let data = try Data(contentsOf: file)
        let seen = SeenProgress()

        await game.reviewPicked([
            PickedPhoto(identifier: "a") { seen.note(game.copying); return data },
            PickedPhoto(identifier: "b") { seen.note(game.copying); return nil },
            PickedPhoto(identifier: "c") { seen.note(game.copying); return data },
        ])

        XCTAssertEqual(seen.all, (0..<3).map { PhotoProgress(done: $0, total: 3) })
        XCTAssertNil(game.copying)
        let review = try await until("the photos to review") {
            game.state.photoReview.flatMap { $0.drawing || $0.photos.isEmpty ? nil : $0 }
        }
        XCTAssertEqual(review.photos.count, 2)
        XCTAssertEqual((game.state.error as? GameErrorPhotosUnreadable)?.count, 1, "the one the system could not give is said")
    }

    // MARK: - The whole import

    func testTheLibraryImportDrawsThroughTheFiltersAndSendsOnlyPreparedCopies() async throws {
        let players = UserDefaultsPlayerStore(defaults: UserDefaults(suiteName: "PhotoImportTests-\(UUID().uuidString)")!)
        let preparer = PhotoPreparer(directory: directory.appendingPathComponent("prepared"))
        let controller = IosGameKt.iosGameController(
            players: players,
            sessions: IosSessionFactory(newTransport: { fatalError("no radio in these tests") }, diagnostics: DiagnosticLogNoOp.shared),
            preparer: preparer,
            simulatedGames: IosGameKt.iosSimulatedGames(
                files: SimulatedGameFiles(directory: directory.appendingPathComponent("received")),
                sampleImages: DrawnSampleImages(),
                resultsWaitForTheHost: false
            ),
            classifier: nil,
            analysisStore: nil,
            diagnostics: DiagnosticLogNoOp.shared
        )
        let game = GameModel(controller: controller)
        defer { game.release() }
        controller.setDisplayName(name: "Tester")
        controller.hostSimulatedGame(simulatedPlayers: 2)
        _ = try await until("the lobby") { controller.currentUiState.session }

        // Three photos in the library, one of them a screenshot, which the default filters leave out.
        var library: [PhotoInfo] = []
        for index in 0..<3 {
            let url = directory.appendingPathComponent("library-\(index).jpg")
            try writeJPEG(to: url, width: 1000, height: 750)
            library.append(PhotoInfo(
                id: "photo-\(index)", uri: url.absoluteString, takenAtMs: nil, modifiedAtMs: 0,
                album: nil, isScreenshot: index == 2, isSelfie: false
            ))
        }
        controller.importFromGallery(source: IosMediaKt.iosMediaSource(swift: FixedLibrary(photos: library)))

        let imported = try await until("the photos in the lobby") {
            game.state.session?.manifestSizes[players.playerId].flatMap { $0.intValue == 2 ? $0 : nil }
        }
        XCTAssertEqual(imported.intValue, 2)
        XCTAssertTrue(game.state.error is GameErrorGalleryShort, "fewer photos than the minimum is said")
        let copies = try FileManager.default.contentsOfDirectory(atPath: directory.appendingPathComponent("prepared").path)
        XCTAssertEqual(copies.filter { $0.hasSuffix(".jpg") }.count, 2, "only prepared copies are offered")
    }

    // MARK: - Helpers

    /// The lobby of a game against two simulated players, with no radio.
    private func simulatedLobby() -> (GameModel, GameController, UserDefaultsPlayerStore) {
        let players = UserDefaultsPlayerStore(defaults: UserDefaults(suiteName: "PhotoImportTests-\(UUID().uuidString)")!)
        let preparer = PhotoPreparer(directory: directory.appendingPathComponent("prepared"))
        let controller = IosGameKt.iosGameController(
            players: players,
            sessions: IosSessionFactory(newTransport: { fatalError("no radio in these tests") }, diagnostics: DiagnosticLogNoOp.shared),
            preparer: preparer,
            simulatedGames: IosGameKt.iosSimulatedGames(
                files: SimulatedGameFiles(directory: directory.appendingPathComponent("received")),
                sampleImages: DrawnSampleImages(),
                resultsWaitForTheHost: false
            ),
            classifier: nil,
            analysisStore: nil,
            diagnostics: DiagnosticLogNoOp.shared
        )
        let game = GameModel(controller: controller, pickedDirectory: preparer.pickedDirectory)
        controller.setDisplayName(name: "Tester")
        controller.hostSimulatedGame(simulatedPlayers: 2)
        return (game, controller, players)
    }

    /// `count` photos of the library, as files; the last one is a screenshot.
    private func library(of count: Int) throws -> [PhotoInfo] {
        try (0..<count).map { index in
            let url = directory.appendingPathComponent("library-\(index).jpg")
            try writeJPEG(to: url, width: 1000, height: 750)
            return PhotoInfo(
                id: "photo-\(index)", uri: url.absoluteString, takenAtMs: nil, modifiedAtMs: 0,
                album: nil, isScreenshot: index == count - 1, isSelfie: false
            )
        }
    }

    private func writeJPEG(to url: URL, width: Int, height: Int, properties: [CFString: Any] = [:]) throws {
        let context = try XCTUnwrap(CGContext(
            data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
        ))
        context.setFillColor(red: 0.2, green: 0.5, blue: 0.8, alpha: 1)
        context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        let image = try XCTUnwrap(context.makeImage())
        let destination = try XCTUnwrap(CGImageDestinationCreateWithURL(url as CFURL, UTType.jpeg.identifier as CFString, 1, nil))
        CGImageDestinationAddImage(destination, image, properties as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
    }

    private func properties(of url: URL) -> [CFString: Any] {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return [:] }
        return CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any] ?? [:]
    }

    private func until<T>(_ what: String, timeout: TimeInterval = 30, _ value: () -> T?) async throws -> T {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if let found = value() { return found }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTFail("waited \(Int(timeout)) s for \(what)")
        throw CancellationError()
    }
}

/// What the lobby could show each time a picked photo was asked for.
@MainActor
private final class SeenProgress {
    private(set) var all: [PhotoProgress?] = []

    func note(_ progress: PhotoProgress?) {
        all.append(progress)
    }
}

/// A library of fixed photos, read from files.
private final class FixedLibrary: NSObject, SwiftMediaSource {
    let photos: [PhotoInfo]
    let access = MediaAccess.full

    init(photos: [PhotoInfo]) {
        self.photos = photos
    }

    func listPhotos(onListed: @escaping ([PhotoInfo]) -> Void) {
        DispatchQueue.global().async { onListed(self.photos) }
    }
}
#endif
