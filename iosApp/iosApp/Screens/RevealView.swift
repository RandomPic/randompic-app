import SwiftUI

/// Whose photo it was. Only the host moves on to the next round (the next photo also comes on its
/// own after a few seconds, #108).
struct RevealView: View {
    let photoURI: String?
    let ownerName: String
    let isHost: Bool
    let onNext: () -> Void
    var progress = RoundProgress(number: 1)
    /// The way out, once confirmed (issue #235).
    var onLeave: () -> Void = {}

    var body: some View {
        ScreenBackground {
            Page {
                VStack(spacing: 0) {
                    RoundHeader(progress: progress, isHost: isHost, onLeave: onLeave)
                    Text("It was…").font(.title2).foregroundStyle(Palette.textSecondary).wrapping().padding(.vertical, 16)
                    Text("\(ownerName)’s photo!").bigTitle(size: 40).multilineTextAlignment(.center).wrapping()
                    Spacer().frame(height: 32)
                    RoundPhotoView(uri: photoURI, label: "Revealed photo").frame(minHeight: 240)
                    Spacer().frame(height: 48)
                    HostOnlyButton(isHost: isHost, label: "NEXT ROUND", action: onNext)
                }
            }
        }
    }
}

/// The host's button to move the game on; the guests see that they wait for the host.
struct HostOnlyButton: View {
    let isHost: Bool
    let label: LocalizedStringKey
    let action: () -> Void

    var body: some View {
        if isHost {
            Button(label, action: action).buttonStyle(GameButtonStyle()).padding(.horizontal, 32)
        } else {
            Text("Waiting for host…").font(.headline).foregroundStyle(Palette.textSecondary).multilineTextAlignment(.center)
                .wrapping()
        }
    }
}

/// The end of the game: players ranked by score, or just listed when the mode keeps no score.
struct ScoreView: View {
    /// Already ranked, best first.
    let ranked: [PlayerLine]
    let isHost: Bool
    /// False in Casual, which keeps no score: a "0 pts" leaderboard would mislead.
    let showScores: Bool
    let onReturnToLobby: () -> Void
    /// The way out, once confirmed (issue #235).
    var onLeave: () -> Void = {}
    @Environment(\.dynamicTypeSize) var typeSize

    var body: some View {
        ScreenBackground {
            VStack(spacing: 0) {
                Page {
                    VStack(spacing: 12) {
                        Button("Leave", action: onLeave).buttonStyle(TextButtonStyle())
                            .accessibilityIdentifier("leave")
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text("Final Scores").bigTitle(size: 40).multilineTextAlignment(.center).wrapping()
                            .padding(.bottom, 24)
                        ForEach(Array(ranked.enumerated()), id: \.element.id) { index, player in
                            CardRow(title: "\(index + 1). \(player.name)", highlighted: showScores && index == 0) {
                                if showScores {
                                    Text("\(player.count) pts")
                                        .font(.title3.bold())
                                        .foregroundStyle(showScores && index == 0 ? Palette.text : Palette.secondary)
                                }
                            }
                        }
                        if typeSize.isAccessibilitySize {
                            HostOnlyButton(isHost: isHost, label: "RETURN TO LOBBY", action: onReturnToLobby).padding(.top, 20)
                        }
                    }
                }
                // At the usual text sizes, the button stays in sight however many players there are.
                if !typeSize.isAccessibilitySize {
                    HostOnlyButton(isHost: isHost, label: "RETURN TO LOBBY", action: onReturnToLobby).padding(.top, 32)
                }
            }
        }
    }
}

/// Both phones show the same code. Comparing them is what stops an unknown phone nearby from
/// joining the session and receiving everyone's photos. It covers the whole screen: VoiceOver
/// reaches nothing behind it (issue #52), so nothing behind it stays visible either.
struct ConnectionConfirmView: View {
    let phoneName: String
    let code: String
    let onAccept: () -> Void
    let onDecline: () -> Void
    @Environment(\.dynamicTypeSize) var typeSize

    var body: some View {
        ZStack {
            Palette.background.ignoresSafeArea()
            Page {
                VStack(spacing: 0) {
                    Spacer(minLength: 0)
                    card
                    Spacer(minLength: 0)
                }
            }
            .padding(24)
        }
        .accessibilityAddTraits(.isModal)
    }

    private var card: some View {
        VStack(spacing: 16) {
            Text("Connect to \(phoneName)?").font(.title3.bold()).multilineTextAlignment(.center).wrapping()
            Text(code).kerning(8).bigTitle(size: 40).lineLimit(1).minimumScaleFactor(0.5).foregroundStyle(Palette.secondary)
                .accessibilityIdentifier("connection_code")
            Text("Check that this code matches the one shown on the other phone. Only accept if it does — the connection will share your selected photos.")
                .font(.subheadline).foregroundStyle(Palette.textSecondary).multilineTextAlignment(.center)
                .wrapping()
            // Side by side, or one under the other at the largest text sizes.
            let row = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 16)) : AnyLayout(HStackLayout())
            row {
                Button("Decline", action: onDecline).foregroundStyle(Palette.textSecondary)
                if !typeSize.isAccessibilitySize {
                    Spacer(minLength: 0)
                }
                Button("Accept", action: onAccept).foregroundStyle(Palette.secondary).accessibilityIdentifier("accept_connection")
            }
            .font(.headline)
        }
        .padding(24)
        .background(RoundedRectangle(cornerRadius: 16).fill(Palette.surfaceVariant))
        .foregroundStyle(Palette.text)
    }
}
