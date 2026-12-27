import SwiftUI

/// The app's only window: the game screens (issue #47).
struct ContentView: View {
    @ObservedObject var model: GameModel
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        screen
            .onAppear { keepScreenOn(in: scenePhase, timer: UIApplication.shared) }
            .onChange(of: scenePhase) { keepScreenOn(in: $0, timer: UIApplication.shared) }
    }

    @ViewBuilder
    private var screen: some View {
        #if DEBUG
        // A screen of the App Store screenshots, when the UI tests ask for one (issue #54).
        if let screen = StoreScreen.requested {
            StoreScreenView(screen: screen, photo: StoreScreen.photo())
        } else {
            GameRootView(model: model)
        }
        #else
        GameRootView(model: model)
        #endif
    }
}
