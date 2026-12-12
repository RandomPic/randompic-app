import SwiftUI

/// The app's only window: the game screens (issue #47).
struct ContentView: View {
    @ObservedObject var model: GameModel

    var body: some View {
        GameRootView(model: model)
    }
}
