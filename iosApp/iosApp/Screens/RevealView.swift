import Shared
import SwiftUI

/// How this player did in the round, and in a mode with points, what it gave and the ranking
/// (issue #238). A copy of the shared `RoundResult` in plain values.
struct ResultLines {
    enum Answer { case right, wrong, none }

    let answer: Answer
    /// Nil in Casual, which keeps no score.
    var earned: Int?
    /// Best first; empty in Casual.
    var ranking: [RankingLine] = []
}

struct RankingLine: Identifiable {
    let id: String
    let name: String
    let rank: Int
    let points: Int
    let earned: Int
    var isLocal = false
}

extension ResultLines {
    init(_ result: RoundResult, localPlayerId: String) {
        switch result.answer {
        case .right: answer = .right
        case .wrong: answer = .wrong
        default: answer = .none
        }
        earned = result.earned?.intValue
        ranking = result.ranking.map {
            RankingLine(
                id: $0.playerId, name: $0.name, rank: Int($0.rank), points: Int($0.points), earned: Int($0.earned),
                isLocal: $0.playerId == localPlayerId
            )
        }
    }
}

/// Whose photo it was, and how this player did. Only the host moves on to the next round (the next
/// photo also comes on its own after a few seconds, #108).
struct RevealView: View {
    let photoURI: String?
    let ownerName: String
    let isHost: Bool
    let onNext: () -> Void
    var progress = RoundProgress(number: 1)
    /// The way out, once confirmed (issue #235).
    var onLeave: () -> Void = {}
    var result: ResultLines?
    @Environment(\.dynamicTypeSize) var typeSize

    var body: some View {
        ScreenBackground {
            VStack(spacing: 0) {
                Page {
                    VStack(spacing: 0) {
                        RoundHeader(progress: progress, isHost: isHost, onLeave: onLeave)
                        Text("It was…").font(.headline).foregroundStyle(Palette.textSecondary).wrapping()
                        Text("\(ownerName)’s photo!").bigTitle(size: 32).multilineTextAlignment(.center).wrapping()
                        if let result {
                            answer(result).padding(.top, 8)
                        }
                        // Fills what the texts leave, and keeps a size of its own once the page scrolls.
                        RoundPhotoView(uri: photoURI, label: "Revealed photo").frame(minHeight: 120).padding(.vertical, 16)
                        if let result, !result.ranking.isEmpty {
                            ranking(result.ranking)
                        }
                        if typeSize.isAccessibilitySize {
                            nextButton
                        }
                    }
                }
                // At the usual text sizes, the button stays in sight however many players there are.
                if !typeSize.isAccessibilitySize {
                    nextButton
                }
            }
        }
    }

    private var nextButton: some View {
        HostOnlyButton(isHost: isHost, label: "NEXT ROUND", action: onNext).padding(.top, 24)
    }

    /// Whether this player found the owner, and the points it gave them.
    private func answer(_ result: ResultLines) -> some View {
        // Side by side, or one under the other at the largest text sizes.
        let row = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
        return row {
            Group {
                switch result.answer {
                case .right: Text("You got it!").foregroundStyle(Palette.secondary)
                case .wrong: Text("Wrong guess").foregroundStyle(Palette.error)
                case .none: Text("No vote").foregroundStyle(Palette.textSecondary)
                }
            }
            .multilineTextAlignment(.center)
            .wrapping()
            if let earned = result.earned {
                Text("+\(earned) pts").wrapping()
            }
        }
        .font(.title3.bold())
        // One line to read: VoiceOver says it in one go.
        .accessibilityElement(children: .combine)
    }

    /// Everyone's points so far, best first, with what the round added. Tighter lines for more than
    /// four players: eight fit under the photo of a small phone.
    private func ranking(_ lines: [RankingLine]) -> some View {
        let tight = lines.count > 4
        return VStack(spacing: 0) {
            ForEach(lines) { line in
                // Side by side, or the points under the name at the largest text sizes.
                let row = typeSize.isAccessibilitySize
                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 8))
                row {
                    Text(verbatim: "\(line.rank). \(line.name)").fontWeight(line.isLocal ? .bold : .regular).wrapping()
                    if !typeSize.isAccessibilitySize {
                        Spacer(minLength: 0)
                    }
                    HStack(spacing: 8) {
                        if line.earned > 0 {
                            Text(verbatim: "+\(line.earned)").foregroundStyle(line.isLocal ? Palette.text : Palette.secondary)
                        }
                        Text("\(line.points) pts").bold()
                    }
                    .wrapping()
                }
                .font(tight ? .subheadline : .body)
                .padding(.horizontal, 8)
                .padding(.vertical, tight ? 2 : 4)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 8).fill(line.isLocal ? Palette.primary : Color.clear))
                .accessibilityElement(children: .combine)
            }
        }
        .padding(8)
        .background(RoundedRectangle(cornerRadius: 16).fill(Palette.surfaceVariant))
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
                            // Without points, the numbers only count the players.
                            let rank = showScores ? player.rank ?? index + 1 : index + 1
                            CardRow(title: "\(rank). \(player.name)", highlighted: showScores && rank == 1) {
                                if showScores {
                                    Text("\(player.count) pts")
                                        .font(.title3.bold())
                                        .foregroundStyle(rank == 1 ? Palette.text : Palette.secondary)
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
