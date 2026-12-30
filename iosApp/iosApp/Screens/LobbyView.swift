import Shared
import SwiftUI

/// The minimum the host can set (decision D1), from shared/.
let minimumRange: ClosedRange<Int> = Int(IosGameKt.MIN_PHOTOS_LOWEST)...Int(IosGameKt.MIN_PHOTOS_HIGHEST)

/// The rounds the host can set (issue #234), from shared/.
let roundsRange: ClosedRange<Int> = Int(IosGameKt.ROUNDS_LOWEST)...Int(IosGameKt.ROUNDS_HIGHEST)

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
    /// Photos confirmed in the lobby (none while the player still chooses them), points on the
    /// score screen.
    var count: Int = 0
    /// On the score screen: players with as many points share their rank.
    var rank: Int?
}

/// The renewal the lobby offers once a third of the player's photos came up (spec §4).
struct RenewalLine: Equatable {
    /// The player's photos shown since the pool was last renewed.
    let shownPhotos: Int
    /// The new photos accepting draws.
    let newPhotos: Int
}

/// How many of the player's photos are ready (issue #179): the text says it, the bar shows it. The bar
/// is drawn here, as `ImageRenderer` draws no view that UIKit backs.
struct PhotoProgressView: View {
    let progress: PhotoProgress

    var body: some View {
        VStack(spacing: 8) {
            Text("Getting your photos ready… \(progress.done) of \(progress.total)")
                .multilineTextAlignment(.center)
                .wrapping()
                .accessibilityAddTraits(.updatesFrequently)
                .accessibilityIdentifier("photo_preparation")
            GeometryReader { proxy in
                ZStack(alignment: .leading) {
                    Capsule().fill(Palette.surfaceDisabled)
                    Capsule().fill(Palette.secondary)
                        .frame(width: proxy.size.width * CGFloat(progress.done) / CGFloat(max(progress.total, 1)))
                }
            }
            .frame(height: 4)
            .accessibilityHidden(true)
        }
    }
}

/// The lobby: who has joined and where each one stands with their photos: still choosing them, or
/// ready with how many they confirmed, never which ones (spec §4). The host picks the mode, sets the
/// photos each player must bring and the rounds to play, and starts the game once `canStart`. A player whose confirmed
/// photos are short of the minimum shows their count in red, so the room sees who must bring more
/// (decision D1).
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
    /// Opens the review of this player's photos: drawn from the library, or picked (decision D1).
    let onChoosePhotos: () -> Void
    /// Opens this player's photo filters.
    let onFilters: () -> Void
    /// False once this player's confirmed photos reach the minimum: only a renewal adds more.
    var canChoosePhotos = true
    /// This player's photos on their way: picked and being copied, or confirmed and being prepared.
    var preparation: PhotoProgress?
    /// The renewal this player is offered, once a third of their photos came up (spec §4).
    var renewal: RenewalLine?
    var onRenewalAccepted: () -> Void = {}
    var onRenewalDeclined: () -> Void = {}
    /// True for the host after a game, until they invite everyone to add photos (spec §4).
    var canInviteEveryone = false
    /// True once the host invited everyone in this lobby.
    var everyoneInvited = false
    var onInviteEveryone: () -> Void = {}
    /// Null when the mode plays every photo.
    var rounds: Int?
    var onRoundsChanged: (Int) -> Void = { _ in }
    @Environment(\.drawnAsImage) var drawnAsImage
    @Environment(\.dynamicTypeSize) var typeSize

    /// How far each tap on − or + moves the minimum, within `minimumRange`.
    static let minimumStep = 10
    /// The same for the rounds, within `roundsRange`.
    static let roundsStep = 5

    var body: some View {
        ScreenBackground {
            VStack(spacing: 0) {
                Page {
                    VStack(spacing: 0) {
                        header
                        ForEach(players) { player in
                            CardRow(title: player.name) { status(of: player) }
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
                Button("Leave", action: onLeave).accessibilityIdentifier("leave")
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
                .padding(.bottom, isHost ? 0 : 8)
            // The host's rows are as tall as their buttons: they need no more space between them.
            VStack(spacing: isHost ? 0 : 8) {
                if let minimum {
                    stepRow(
                        Text("At least \(minimum) photos each"), value: minimum, range: minimumRange, step: Self.minimumStep,
                        fewer: "Fewer photos", more: "More photos", onChanged: onMinimumChanged
                    )
                }
                if let rounds {
                    stepRow(
                        Text("\(rounds) rounds"), value: rounds, range: roundsRange, step: Self.roundsStep,
                        fewer: "Fewer rounds", more: "More rounds", onChanged: onRoundsChanged
                    )
                }
            }
            .padding(.bottom, minimum == nil && rounds == nil ? 24 : isHost ? 8 : 16)
        }
    }

    /// Choosing their photos until they confirm them, then ready with how many: in red while short.
    @ViewBuilder
    private func status(of player: PlayerLine) -> some View {
        if player.count == 0 {
            Text("choosing their photos…").foregroundStyle(Palette.textSecondary)
        } else if let minimum, player.count < minimum {
            Text("\(player.count) photos").foregroundStyle(Palette.error)
        } else {
            Text("ready (\(player.count))").foregroundStyle(Palette.secondary)
        }
    }

    private var actions: some View {
        VStack(spacing: 0) {
            if let renewal {
                renewalCard(renewal).padding(.bottom, 16)
            }
            if let preparation {
                PhotoProgressView(progress: preparation).padding(.bottom, 16)
            }
            Button(action: onChoosePhotos) {
                // Not ready while they are on their way: the button only waits.
                canChoosePhotos || preparation != nil ? Text("CHOOSE MY PHOTOS") : Text("MY PHOTOS ARE READY")
            }
                .buttonStyle(GameButtonStyle(filled: false))
                .disabled(!canChoosePhotos)
                .accessibilityIdentifier("choose_photos")
            Button("Photo filters", action: onFilters)
                .foregroundStyle(Palette.secondary)
                .padding(.vertical, 12)
                .accessibilityIdentifier("photo_filters")
            // One question at a time: with the host's own renewal, a small screen would hide the players.
            if renewal == nil && (canInviteEveryone || everyoneInvited) {
                inviteEveryoneButton
            }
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

    /// The host invites every player to add photos (issue #208): each one then answers on their own
    /// phone. Once sent, it stays in sight, disabled, until the next game.
    private var inviteEveryoneButton: some View {
        Button(action: onInviteEveryone) {
            everyoneInvited ? Text("Everyone is invited to add photos") : Text("Invite everyone to add photos")
        }
            .buttonStyle(TextButtonStyle())
            .disabled(everyoneInvited)
            .padding(.bottom, 8)
            .accessibilityIdentifier("invite_everyone")
    }

    /// How many of the player's photos came up, and the offer to add as many new ones (spec §4).
    private func renewalCard(_ offer: RenewalLine) -> some View {
        VStack(spacing: 8) {
            Text("\(offer.shownPhotos) of your photos have already come up. Add new ones to keep the surprise?")
                .frame(maxWidth: .infinity, alignment: .leading)
                .wrapping()
            // One above the other: side by side, the French labels would not fit on one line.
            Button("ADD \(offer.newPhotos) PHOTOS", action: onRenewalAccepted).buttonStyle(GameButtonStyle())
                .accessibilityIdentifier("accept_renewal")
            Button("Not now", action: onRenewalDeclined).buttonStyle(TextButtonStyle())
                .accessibilityIdentifier("decline_renewal")
        }
        .padding(16)
        .background(RoundedRectangle(cornerRadius: 16).fill(Palette.surfaceVariant))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("renewal_offer")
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

    /// A setting of the game: the host moves it with − and + within `range`, the guests read it.
    /// `fewer` and `more` are what VoiceOver says for the two signs.
    @ViewBuilder
    private func stepRow(
        _ text: Text, value: Int, range: ClosedRange<Int>, step: Int,
        fewer: LocalizedStringKey, more: LocalizedStringKey, onChanged: @escaping (Int) -> Void
    ) -> some View {
        let label = text.font(.headline).multilineTextAlignment(.center).wrapping()
        if isHost {
            HStack {
                Button { onChanged(max(value - step, range.lowerBound)) } label: { stepSign("−") }
                    .disabled(value <= range.lowerBound)
                    .accessibilityLabel(Text(fewer))
                label
                Button { onChanged(min(value + step, range.upperBound)) } label: { stepSign("+") }
                    .disabled(value >= range.upperBound)
                    .accessibilityLabel(Text(more))
            }
            .font(.title2)
        } else {
            label
        }
    }

    /// The sign alone is too small to tap: its button takes the 44 points of the platform's guide.
    private func stepSign(_ sign: LocalizedStringKey) -> some View {
        Text(sign).frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
    }
}
