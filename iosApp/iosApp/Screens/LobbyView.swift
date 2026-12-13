import Shared
import SwiftUI

/// The minimum the host can set (decision D1), from shared/.
let minimumRange: ClosedRange<Int> = Int(IosGameKt.MIN_PHOTOS_LOWEST)...Int(IosGameKt.MIN_PHOTOS_HIGHEST)

/// What the player reads for a game mode. Its `name` stays the identifier the phones exchange, so
/// phones in different languages play the same game.
func modeLabel(_ name: String) -> String {
    switch name {
    case "Casual": return String(localized: "Casual")
    case "Competitive": return String(localized: "Competitive")
    case "Speed": return String(localized: "Speed")
    case "Champion": return String(localized: "Champion")
    default: return name
    }
}

/// A player as the lobby, the vote and the scores list them.
struct PlayerLine: Identifiable, Equatable {
    let id: String
    let name: String
    /// Photos brought in the lobby, points on the score screen.
    var count: Int = 0
}

/// The lobby: who has joined and how many photos each one brings. The host picks the mode, sets
/// the photos each player must bring, and starts the game once `canStart`. A player still short of
/// the minimum shows their count in red, so the room sees who must import more (decision D1).
/// The photo import arrives with #48.
struct LobbyView: View {
    let players: [PlayerLine]
    let isHost: Bool
    let modeName: String
    let modeNames: [String]
    /// Null when the mode asks for no minimum.
    let minimum: Int?
    let canStart: Bool
    let onStart: () -> Void
    let onModeSelected: (String) -> Void
    let onMinimumChanged: (Int) -> Void
    let onLeave: () -> Void
    /// Brings this player's photos: from the library, or the picker (decision D1).
    let onImport: () -> Void
    /// Opens this player's photo filters.
    let onFilters: () -> Void
    @Environment(\.drawnAsImage) var drawnAsImage
    @Environment(\.dynamicTypeSize) var typeSize

    /// How far each tap on − or + moves the minimum, within `minimumRange`.
    static let minimumStep = 10

    var body: some View {
        ScreenBackground {
            VStack(spacing: 0) {
                Page {
                    VStack(spacing: 0) {
                        header
                        ForEach(players) { player in
                            CardRow(title: player.name) {
                                Text("\(player.count) photos")
                                    .foregroundStyle(minimum.map { player.count < $0 } == true ? Palette.error : Palette.textSecondary)
                            }
                            .padding(.bottom, 12)
                        }
                        if typeSize.isAccessibilitySize {
                            actions.padding(.top, 12)
                        }
                    }
                }
                // At the usual text sizes, the buttons stay in sight however many players join.
                if !typeSize.isAccessibilitySize {
                    actions.padding(.top, 12)
                }
            }
        }
    }

    private var header: some View {
        VStack(spacing: 0) {
            // Side by side, or one under the other at the largest text sizes.
            let row = typeSize.isAccessibilitySize
                ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout())
            row {
                Button("Leave", action: onLeave)
                Spacer(minLength: 0)
                if isHost {
                    modeMenu
                        .wrapping()
                        .foregroundStyle(Palette.secondary)
                        .accessibilityIdentifier("mode_menu")
                } else {
                    Text(modeLabel(modeName)).foregroundStyle(Palette.textSecondary).wrapping()
                }
            }
            Text("Session Lobby").font(.largeTitle.bold()).multilineTextAlignment(.center).wrapping()
                .padding(.top, 24).padding(.bottom, 8)
            Text("Waiting for players to join…").foregroundStyle(Palette.textSecondary).multilineTextAlignment(.center)
                .wrapping()
                .padding(.bottom, minimum == nil ? 32 : 8)
            if let minimum {
                minimumRow(minimum).padding(.bottom, 16)
            }
        }
    }

    private var actions: some View {
        VStack(spacing: 0) {
            Button("IMPORT PHOTOS", action: onImport).buttonStyle(GameButtonStyle(filled: false))
                .accessibilityIdentifier("import_photos")
            Button("Photo filters", action: onFilters)
                .foregroundStyle(Palette.secondary)
                .padding(.vertical, 12)
                .accessibilityIdentifier("photo_filters")
            if isHost {
                Button("START GAME", action: onStart).buttonStyle(GameButtonStyle()).disabled(!canStart)
                    .accessibilityIdentifier("start_game")
            } else {
                Text("Host is configuring the game…").font(.subheadline).foregroundStyle(Palette.textSecondary)
                    .multilineTextAlignment(.center)
                    .wrapping()
            }
        }
    }

    @ViewBuilder
    private var modeMenu: some View {
        if drawnAsImage {
            Text("Mode: \(modeLabel(modeName))")
        } else {
            Menu("Mode: \(modeLabel(modeName))") {
                ForEach(modeNames, id: \.self) { name in
                    Button(modeLabel(name)) { onModeSelected(name) }
                }
            }
        }
    }

    @ViewBuilder
    private func minimumRow(_ minimum: Int) -> some View {
        let label = Text("At least \(minimum) photos each").font(.headline).multilineTextAlignment(.center).wrapping()
        if isHost {
            HStack {
                Button("−") { onMinimumChanged(max(minimum - Self.minimumStep, minimumRange.lowerBound)) }
                    .disabled(minimum <= minimumRange.lowerBound)
                label
                Button("+") { onMinimumChanged(min(minimum + Self.minimumStep, minimumRange.upperBound)) }
                    .disabled(minimum >= minimumRange.upperBound)
            }
            .font(.title2)
        } else {
            label
        }
    }
}
