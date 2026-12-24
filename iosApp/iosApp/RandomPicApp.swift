import SwiftUI

@main
struct RandomPicApp: App {
    @StateObject private var model: GameModel

    init() {
        #if DEBUG
        // The UI tests (issue #86) start each run as a first launch: no name, no filters, no sorting.
        if ProcessInfo.processInfo.arguments.contains("--fresh-start"), let id = Bundle.main.bundleIdentifier {
            UserDefaults.standard.removePersistentDomain(forName: id)
            FileAnalysisStore.forApp().delete()
            FilePendingReportStore.forApp().delete()
        }
        #endif
        _model = StateObject(wrappedValue: GameModel.forApp())
    }

    var body: some Scene {
        WindowGroup {
            ContentView(model: model)
        }
    }
}
