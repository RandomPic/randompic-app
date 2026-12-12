import Shared
import SwiftUI

/// Minimal home screen (issue #42): the game's name and the beta modes, read from `shared/`.
struct ContentView: View {
    private let modes = GameModePresets.shared.beta.map(\.name)

    var body: some View {
        NavigationStack {
            home
        }
    }

    private var home: some View {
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
            #if DEBUG
            // The network test of checkpoint 2 (issue #156), in debug builds only.
            NavigationLink("Network test") { NetworkTestView() }
                .padding(.top, 32)
                .accessibilityIdentifier("network_test")
            #endif
        }
        .padding()
    }
}

#Preview {
    ContentView()
}
