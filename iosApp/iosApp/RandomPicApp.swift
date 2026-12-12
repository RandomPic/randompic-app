import SwiftUI

@main
struct RandomPicApp: App {
    @StateObject private var model = GameModel.forApp()

    var body: some Scene {
        WindowGroup {
            ContentView(model: model)
        }
    }
}
