import Photos
import Shared
import UIKit
import XCTest

/// The bug report's iOS parts (issue #53, decision D4): what leaves the phone and how, the report
/// kept until there is a network, what the report says of the phone, and the shared controller
/// driven as the screens drive it. No request of these tests leaves the simulator.
@MainActor
final class BugReportTests: XCTestCase {

    private var directory: URL!
    private var defaults: UserDefaults!
    private var suite: String!
    private var models: [BugReportModel] = []

    override func setUp() {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        suite = "BugReportTests-\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suite)
        StubRelay.reset()
    }

    override func tearDown() {
        models.forEach { $0.release() }
        try? FileManager.default.removeItem(at: directory)
        defaults.removePersistentDomain(forName: suite)
    }

    // MARK: - The request

    func testTheRequestCarriesTheReportAndNothingAboutThePhone() async throws {
        StubRelay.answer = .status(201)
        let answer = await send("{\"userDescription\": \"été\"}")

        XCTAssertEqual(answer, 201)
        let request = try XCTUnwrap(StubRelay.requests.first)
        XCTAssertEqual(StubRelay.requests.count, 1)
        XCTAssertEqual(request.url?.absoluteString, "https://relay.example.com/report")
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(StubRelay.bodies.first, Data("{\"userDescription\": \"été\"}".utf8), "the text the player read, to the byte")
        XCTAssertEqual(request.value(forHTTPHeaderField: "X-RandomPic-Key"), "k3y")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Content-Type"), "application/json; charset=utf-8")
        XCTAssertEqual(request.value(forHTTPHeaderField: "User-Agent"), "RandomPic", "not the version of iOS")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Accept-Language"), "*", "not the player's languages")
        XCTAssertNil(request.value(forHTTPHeaderField: "Cookie"))
    }

    func testTheAnswerIsTheStatusOrNoneWithoutANetwork() async {
        for status in [201, 400, 429, 503] {
            StubRelay.answer = .status(status)
            let answer = await send("{}")
            XCTAssertEqual(answer, status)
        }
        StubRelay.answer = .noNetwork
        let none = await send("{}")
        XCTAssertNil(none)
    }

    func testARedirectIsNotFollowed() throws {
        let page = try XCTUnwrap(URL(string: "https://wifi.example.com/sign-in"))
        let relay = try XCTUnwrap(URL(string: "https://relay.example.com/report"))
        let redirect = try XCTUnwrap(HTTPURLResponse(url: relay, statusCode: 307, httpVersion: nil, headerFields: ["Location": page.absoluteString]))
        var followed: [URLRequest?] = []

        sink().urlSession(
            .shared, task: URLSession.shared.dataTask(with: relay), willPerformHTTPRedirection: redirect,
            newRequest: URLRequest(url: page), completionHandler: { followed.append($0) }
        )

        XCTAssertEqual(followed, [nil])
    }

    func testAnAppBuiltWithoutTheRelayHasNowhereToSend() {
        XCTAssertNil(BugReportModel.relaySink(info: [:]))
        XCTAssertNil(BugReportModel.relaySink(info: ["ReportRelayHost": "", "ReportRelayKey": ""]))
        XCTAssertNil(BugReportModel.relaySink(info: ["ReportRelayHost": "relay.example.com", "ReportRelayKey": ""]))
        XCTAssertNil(BugReportModel.relaySink(info: ["ReportRelayHost": "http://relay.example.com", "ReportRelayKey": "k3y"]))

        let request = BugReportModel.relaySink(info: ["ReportRelayHost": "relay.example.com", "ReportRelayKey": "k3y"])?.request(for: "{}")
        XCTAssertEqual(request?.url?.absoluteString, "https://relay.example.com/report")
    }

    /// Each xcconfig value that Info.plist names has to exist, empty, for an app built without it.
    func testInfoPlistTakesTheRelayFromTheBuild() throws {
        let project = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        let data = try Data(contentsOf: project.appendingPathComponent("iosApp/Info.plist"))
        let info = try XCTUnwrap(PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any])
        XCTAssertEqual(info["ReportRelayHost"] as? String, "$(REPORT_RELAY_HOST)")
        XCTAssertEqual(info["ReportRelayKey"] as? String, "$(REPORT_RELAY_KEY)")
        XCTAssertEqual(info["GitSha"] as? String, "$(GIT_SHA)")

        let settings = try String(contentsOf: project.appendingPathComponent("iosApp.xcodeproj/project.pbxproj"), encoding: .utf8)
        for line in ["REPORT_RELAY_HOST = \"\";", "REPORT_RELAY_KEY = \"\";", "GIT_SHA = unknown;"] {
            XCTAssertEqual(settings.components(separatedBy: line).count - 1, 2, "\(line) in Debug and in Release: no relay in the repository")
        }
    }

    // MARK: - The report that waits

    func testTheReportThatWaitsStaysOnThisPhoneOnly() throws {
        let url = directory.appendingPathComponent("support/pending-bug-report.json")
        let store = FilePendingReportStore(url: url)
        XCTAssertNil(store.read())

        store.write(payload: "first")
        store.write(payload: "second")

        XCTAssertEqual(store.read(), "second", "one report waits at most")
        XCTAssertEqual(try url.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
        store.delete()
        XCTAssertNil(store.read())
    }

    // MARK: - What the report says of the phone

    func testTheReportNamesTheModelNotThePhone() {
        let device = IosDeviceContextProvider(info: [:], locale: Locale(identifier: "fr_FR@calendar=buddhist;fw=mon")).deviceContext()

        XCTAssertEqual(device.platform, .ios)
        XCTAssertEqual(device.osVersion, UIDevice.current.systemVersion)
        XCTAssertEqual(device.manufacturer, "Apple")
        XCTAssertTrue(device.model.hasPrefix("iPhone"), device.model)
        XCTAssertNotEqual(device.model, UIDevice.current.name)
        XCTAssertEqual(device.locale, "fr-FR", "the language and the country only")
        XCTAssertGreaterThan(device.screenWidthDp, 0)
        XCTAssertGreaterThan(device.screenHeightDp, device.screenWidthDp)
        XCTAssertGreaterThan(device.freeStorageMb, 0)
        XCTAssertNil(device.apiLevel, "Android's")
        XCTAssertNil(device.playServicesAvailable, "Android's")
    }

    func testTheReportNamesTheBuild() {
        let app = IosDeviceContextProvider(
            info: ["CFBundleShortVersionString": "1.2", "CFBundleVersion": "34", "GitSha": "abc1234"]
        ).appContext()
        XCTAssertEqual(app.versionName, "1.2")
        XCTAssertEqual(app.versionCode, 34)
        XCTAssertEqual(app.buildType, "debug")
        XCTAssertEqual(app.gitSha, "abc1234")

        let bare = IosDeviceContextProvider(info: [:]).appContext()
        XCTAssertEqual(bare.versionName, "unknown")
        XCTAssertEqual(bare.gitSha, "unknown")
    }

    func testThePermissionsAreReadWithoutAskingThePlayer() {
        let before = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        let permissions = IosDeviceContextProvider(info: [:]).permissions()

        XCTAssertEqual(permissions.map(\.kind), [.photoLibrary, .photoLibraryPartial, .bluetooth])
        XCTAssertEqual(permissions.first?.granted, before == .authorized)
        XCTAssertEqual(PHPhotoLibrary.authorizationStatus(for: .readWrite), before)
    }

    // MARK: - From the screen to the relay

    func testWhatThePlayerReadsIsWhatLeaves() async throws {
        let relay = RecordingRelay(answer: 201)
        let reports = model(relay)
        let controller = reports.controller
        controller.open()
        controller.chooseCategory(category: .voting)
        controller.describe(text: "The photo of round 3 never came")
        controller.check()
        let shown = try await until("the text to read") { reports.state.step == .checking ? reports.state.payload : nil }
        XCTAssertTrue(shown.contains("The photo of round 3 never came"))
        XCTAssertTrue(shown.contains("\"platform\": \"IOS\""), shown)
        XCTAssertFalse(shown.contains("apiLevel"), "Android's: \(shown)")
        XCTAssertTrue(relay.received.isEmpty, "nothing leaves before the player says so")

        controller.send()
        _ = try await until("the report to be sent") { reports.state.step == .sent ? true : nil }
        XCTAssertEqual(relay.received, [shown])
        XCTAssertNil(store.read())
    }

    func testAReportWithoutANetworkWaitsAndLeavesAtTheNextLaunch() async throws {
        let waiting = try await keepAReport()
        XCTAssertTrue(waiting.contains("it froze"))

        let relay = RecordingRelay(answer: 201)
        let next = model(relay)
        next.controller.sendPending()
        _ = try await until("the report to leave") { store.read() == nil ? true : nil }
        XCTAssertEqual(relay.received, [waiting])
        XCTAssertFalse(next.state.keptReportRefused)
    }

    func testAKeptReportThatTheRelayRefusesIsSaidToThePlayer() async throws {
        _ = try await keepAReport()
        let reports = model(RecordingRelay(answer: 422))
        reports.controller.sendPending()
        _ = try await until("the refusal") { reports.state.keptReportRefused ? true : nil }
        XCTAssertNil(store.read())

        reports.controller.dismissKeptReportRefused()
        _ = try await until("the message to go") { reports.state.keptReportRefused ? nil : true }
    }

    // MARK: - Helpers

    /// A report sent without a network: the text that waits.
    private func keepAReport() async throws -> String {
        let reports = model(RecordingRelay(answer: nil))
        reports.controller.open()
        reports.controller.describe(text: "it froze")
        reports.controller.check()
        reports.controller.send()
        _ = try await until("the report to be kept") { reports.state.step == .kept ? true : nil }
        return try XCTUnwrap(store.read())
    }

    private var store: FilePendingReportStore {
        FilePendingReportStore(url: directory.appendingPathComponent("pending-bug-report.json"))
    }

    private func sink() -> RelayReportSink {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [StubRelay.self]
        return RelayReportSink(url: URL(string: "https://relay.example.com/report")!, key: "k3y", configuration: configuration)
    }

    private func send(_ payload: String) async -> Int? {
        let relay = sink()
        return await withCheckedContinuation { call in
            relay.send(payload: payload) { call.resume(returning: $0?.intValue) }
        }
    }

    private func model(_ relay: SwiftReportSink) -> BugReportModel {
        let game = IosGameKt.iosGameController(
            players: UserDefaultsPlayerStore(defaults: defaults),
            sessions: IosSessionFactory(newTransport: { fatalError("no radio in these tests") }, diagnostics: DiagnosticLogNoOp.shared),
            preparer: PhotoPreparer(directory: directory.appendingPathComponent("prepared")),
            simulatedGames: nil,
            classifier: nil,
            analysisStore: nil,
            diagnostics: DiagnosticLogNoOp.shared
        )
        let made = BugReportModel(controller: IosReportSinkKt.iosBugReportController(
            sink: relay,
            pending: store,
            device: IosDeviceContextProvider(info: [:]),
            log: IosReportSinkKt.iosDiagnosticLog(),
            game: game,
            localPlayerId: "me"
        ))
        models.append(made)
        return made
    }

    private struct TimedOut: Error {}

    private func until<T>(_ what: String, timeout: TimeInterval = 30, _ value: () -> T?) async throws -> T {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if let found = value() { return found }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTFail("waited \(Int(timeout)) s for \(what)")
        throw TimedOut()
    }
}

/// A relay that answers `answer`, or not at all when it is nil, and keeps what it received.
private final class RecordingRelay: NSObject, SwiftReportSink {
    private let answer: Int32?
    private(set) var received: [String] = []

    init(answer: Int32?) {
        self.answer = answer
    }

    func send(payload: String, onAnswer: @escaping (KotlinInt?) -> Void) {
        received.append(payload)
        onAnswer(answer.map { KotlinInt(value: $0) })
    }
}

/// Stands for the network in a URLSession: keeps each request, and answers as told.
private final class StubRelay: URLProtocol {
    enum Answer {
        case status(Int)
        case noNetwork
    }

    static var answer = Answer.noNetwork
    static var requests: [URLRequest] = []
    static var bodies: [Data] = []

    static func reset() {
        answer = .noNetwork
        requests = []
        bodies = []
    }

    override class func canInit(with request: URLRequest) -> Bool { true }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request)
        Self.bodies.append(Self.body(of: request))
        guard case .status(let status) = Self.answer, let url = request.url,
              let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: nil)
        else {
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    /// URLSession hands the body to a URLProtocol as a stream.
    private static func body(of request: URLRequest) -> Data {
        if let body = request.httpBody { return body }
        guard let stream = request.httpBodyStream else { return Data() }
        stream.open()
        defer { stream.close() }
        var body = Data()
        var buffer = [UInt8](repeating: 0, count: 4_096)
        while true {
            let count = stream.read(&buffer, maxLength: buffer.count)
            if count <= 0 { return body }
            body.append(contentsOf: buffer[0..<count])
        }
    }
}
