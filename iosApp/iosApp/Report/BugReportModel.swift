import Foundation
import Shared
import SwiftUI

/// The bug report's state (issue #53): the shared `BugReportController` (ADR 0016), observed from
/// SwiftUI.
@MainActor
final class BugReportModel: ObservableObject {
    @Published private(set) var state: BugReportUiState
    let controller: BugReportController
    private var watcher: Stoppable?

    init(controller: BugReportController) {
        self.controller = controller
        state = controller.currentUiState
        watcher = controller.watchUiState { [weak self] state in
            Task { @MainActor in self?.state = state }
        }
    }

    /// Stops watching. The app never calls it: its model lives as long as it.
    func release() {
        watcher?.stop()
        watcher = nil
    }

    /// Nil in an app built without the relay, which offers no way to report a bug (decision D4).
    /// Otherwise the report that waits from an earlier launch leaves now.
    static func forApp(game: GameController, localPlayerId: String, log: DiagnosticLog) -> BugReportModel? {
        guard let sink = sinkForApp() else { return nil }
        let controller = IosReportSinkKt.iosBugReportController(
            sink: sink,
            pending: FilePendingReportStore.forApp(),
            device: IosDeviceContextProvider(),
            log: log,
            game: game,
            localPlayerId: localPlayerId
        )
        controller.sendPending()
        return BugReportModel(controller: controller)
    }

    private static func sinkForApp() -> SwiftReportSink? {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--simulated-report-relay") { return SimulatedReportRelay() }
        #endif
        return relaySink(info: Bundle.main.infoDictionary ?? [:])
    }

    /// The relay given when the app was built (REPORT_RELAY_HOST and REPORT_RELAY_KEY, in Info.plist).
    static func relaySink(info: [String: Any]) -> RelayReportSink? {
        guard let relay = ReportRelay.companion.of(host: info["ReportRelayHost"] as? String, key: info["ReportRelayKey"] as? String),
              let url = URL(string: relay.url)
        else { return nil }
        return RelayReportSink(url: url, key: relay.key)
    }
}
