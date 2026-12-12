import Shared
import SwiftUI

/// Minimal home screen (issue #42): the game's name and the beta modes, read from `shared/`.
struct ContentView: View {
    private let modes = GameModePresets.shared.beta.map(\.name)

    var body: some View {
        VStack(spacing: 16) {
            Text("RandomPic")
                .font(.largeTitle)
                .bold()
            Text("Guess whose photo it is.")
                .foregroundStyle(.secondary)
            VStack(alignment: .leading, spacing: 4) {
                ForEach(modes, id: \.self) { mode in
                    Text(mode)
                }
            }
            .accessibilityIdentifier("modes")
        }
        .padding()
    }
}

#Preview {
    ContentView()
}
