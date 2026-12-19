import SwiftUI

/// The app's only window: the game screens (issue #47).
struct ContentView: View {
    @ObservedObject var model: GameModel

    var body: some View {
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
