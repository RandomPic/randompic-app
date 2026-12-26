#if DEBUG
import ImageIO
import Shared
import UniformTypeIdentifiers
import Vision
import XCTest

/// Documents and screens left out with Vision (issue #49, decision D1). Vision's classification
/// itself is not reliable on the simulator, so these tests check what surrounds it: the labels,
/// the revision, the thumbnail, the stored analyses, and the import with Vision's answers given
/// by hand. Its answers on real photos are for the checkpoint on an iPhone.
@MainActor
final class PhotoSortingTests: XCTestCase {

    private var directory: URL!

    override func setUp() {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
    }

    // MARK: - Vision

    func testVisionKnowsEveryLabelTheCategoriesRead() throws {
        let known = Set(try VisionPhotoClassifier.request().supportedIdentifiers())
        let missing = IosClassifierKt.VISION_LABELS.subtracting(known)
        XCTAssertTrue(missing.isEmpty, "unknown to Vision: \(missing.sorted()); it knows \(known.count) labels")
    }

    func testTheAppAsksForTheRevisionTheMappingIsFor() {
        XCTAssertEqual(VisionPhotoClassifier.request().revision, Int(IosClassifierKt.VISION_REVISION))
        XCTAssertTrue(VNClassifyImageRequest.supportedRevisions.contains(VNClassifyImageRequestRevision1))
    }

    func testVisionLooksAtASmallUprightThumbnail() throws {
        // 4000×3000 pixels stored sideways, as an iPhone camera writes a portrait photo.
        let url = directory.appendingPathComponent("portrait.jpg")
        try writeJPEG(to: url, width: 4000, height: 3000, properties: [kCGImagePropertyOrientation: 6])

        let thumbnail = try XCTUnwrap(VisionPhotoClassifier.thumbnail(of: url.absoluteString))

        XCTAssertEqual(thumbnail.image.width, 270)
        XCTAssertEqual(thumbnail.image.height, 360)
        XCTAssertEqual(thumbnail.orientation, .up)
    }

    func testWhatIsNotAPhotoIsNotClassified() async throws {
        let text = directory.appendingPathComponent("notes.txt")
        try Data("not a photo".utf8).write(to: text)

        for uri in [text.absoluteString, directory.appendingPathComponent("gone.jpg").absoluteString, "https://example.com/a.jpg"] {
            let answer = await classify(uri)
            XCTAssertNil(answer, uri)
        }
    }

    // MARK: - Stored analyses

    func testTheSortingIsKeptOnThisPhoneOnly() throws {
        let store = FileAnalysisStore(url: directory.appendingPathComponent("support/photo-analysis.txt"))
        XCTAssertNil(store.read(), "nothing before the first sorting")

        store.write(text: "first")
        store.write(text: "second")

        XCTAssertEqual(store.read(), "second")
        let values = try store.url.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(values.isExcludedFromBackup, true, "never in an iCloud or computer backup")
        store.delete()
        XCTAssertNil(store.read())
    }

    // MARK: - Import

    func testTheLibraryImportLeavesOutWhatVisionCallsADocument() async throws {
        let players = UserDefaultsPlayerStore(defaults: UserDefaults(suiteName: "PhotoSortingTests-\(UUID().uuidString)")!)
        XCTAssertTrue(players.importFilters.excludesCategory(name: "document"), "documents are left out by default")
        let store = FileAnalysisStore(url: directory.appendingPathComponent("photo-analysis.txt"))
        let vision = HandWrittenVision(answers: ["library-1.jpg": ["receipt": 0.92, "document": 0.88]])
        let controller = IosGameKt.iosGameController(
            players: players,
            sessions: IosSessionFactory(newTransport: { fatalError("no radio in these tests") }, diagnostics: DiagnosticLogNoOp.shared),
            preparer: PhotoPreparer(directory: directory.appendingPathComponent("prepared")),
            simulatedGames: IosGameKt.iosSimulatedGames(
                files: SimulatedGameFiles(directory: directory.appendingPathComponent("received")),
                sampleImages: DrawnSampleImages(),
                resultsWaitForTheHost: false
            ),
            classifier: IosClassifierKt.iosVisionClassifier(swift: vision),
            analysisStore: store,
            diagnostics: DiagnosticLogNoOp.shared
        )
        let game = GameModel(controller: controller)
        defer { game.release() }
        XCTAssertEqual(game.state.availableCategoryNames, ["document", "screen"], "the filters offer them, as on Android")
        controller.setDisplayName(name: "Tester")
        controller.hostSimulatedGame(simulatedPlayers: 2)
        _ = try await until("the lobby") { controller.currentUiState.session }

        var library: [PhotoInfo] = []
        for index in 0..<3 {
            let url = directory.appendingPathComponent("library-\(index).jpg")
            try writeJPEG(to: url, width: 800, height: 600)
            library.append(PhotoInfo(
                id: "photo-\(index)", uri: url.absoluteString, takenAtMs: nil, modifiedAtMs: 1,
                album: nil, isScreenshot: false, isSelfie: false
            ))
        }
        controller.reviewGalleryPhotos(source: IosMediaKt.iosMediaSource(swift: SortingLibrary(photos: library)))
        let review = try await until("the photos to review") {
            game.state.photoReview.flatMap { $0.drawing || $0.photos.isEmpty ? nil : $0 }
        }
        XCTAssertFalse(review.photos.contains { $0.uri.hasSuffix("library-1.jpg") }, "the receipt is not even shown")
        controller.confirmPhotos()

        let imported = try await until("the photos in the lobby") {
            game.state.session?.manifestSizes[players.playerId].flatMap { $0.intValue == 2 ? $0 : nil }
        }
        XCTAssertEqual(imported.intValue, 2, "the receipt stays on the phone")
        let stored = try XCTUnwrap(store.read(), "the analyses are kept for the next import")
        XCTAssertTrue(stored.contains("photo-1"), stored)
        XCTAssertTrue(stored.contains(VisionCategories.shared.version), "stored under this classifier's version")
    }

    // MARK: - Helpers

    private func classify(_ uri: String) async -> [String: KotlinFloat]? {
        await withCheckedContinuation { done in
            VisionPhotoClassifier().classify(uri: uri, labels: IosClassifierKt.VISION_LABELS) { done.resume(returning: $0) }
        }
    }

    private func writeJPEG(to url: URL, width: Int, height: Int, properties: [CFString: Any] = [:]) throws {
        let context = try XCTUnwrap(CGContext(
            data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
        ))
        context.setFillColor(red: 0.9, green: 0.6, blue: 0.2, alpha: 1)
        context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        let image = try XCTUnwrap(context.makeImage())
        let destination = try XCTUnwrap(CGImageDestinationCreateWithURL(url as CFURL, UTType.jpeg.identifier as CFString, 1, nil))
        CGImageDestinationAddImage(destination, image, properties as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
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

/// Vision's answers written by hand, by file name: not what Vision says of real photos.
private final class HandWrittenVision: NSObject, SwiftPhotoClassifier {
    let answers: [String: [String: Float]]

    init(answers: [String: [String: Float]]) {
        self.answers = answers
    }

    func classify(uri: String, labels: Set<String>, onClassified: @escaping ([String: KotlinFloat]?) -> Void) {
        let found = URL(string: uri).flatMap { answers[$0.lastPathComponent] } ?? [:]
        DispatchQueue.global().async { onClassified(found.mapValues { KotlinFloat(value: $0) }) }
    }
}

/// A library of fixed photos, read from files.
private final class SortingLibrary: NSObject, SwiftMediaSource {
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
