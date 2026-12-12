import Shared
import SwiftUI

/// Routes the game's state to the screen it calls for, and each tap to the shared controller
/// (issue #47). The same screens as Android, from the same `GameUiState`.
struct GameRootView: View {
    @ObservedObject var model: GameModel

    var body: some View {
        let state = model.state
        NavigationStack {
            screen(state)
                .toolbar(.hidden, for: .navigationBar)
        }
        .overlay {
            if let pending = state.pendingConnection {
                ConnectionConfirmView(
                    phoneName: pending.endpointName,
                    code: pending.authenticationDigits,
                    onAccept: { model.controller.acceptConnection() },
                    onDecline: { model.controller.rejectConnection() }
                )
            }
        }
        .overlay(alignment: .bottom) {
            if let error = state.error {
                ErrorBanner(text: errorText(error)) { model.controller.dismissError() }
            }
        }
        .preferredColorScheme(.dark)
    }

    @ViewBuilder
    private func screen(_ state: GameUiState) -> some View {
        let controller = model.controller
        if let session = state.session {
            switch session.state {
            case .lobby:
                LobbyView(
                    players: session.players.map { player in
                        PlayerLine(id: player.id, name: player.displayName, count: session.manifestSizes[player.id]?.intValue ?? 0)
                    },
                    isHost: state.isHost,
                    modeName: session.mode.name,
                    modeNames: controller.availableModes.map(\.name),
                    minimum: (session.mode.importConstraint as? MinimumPhotosConstraint).map { Int($0.minCount) },
                    canStart: state.canStart,
                    onStart: { controller.startGame() },
                    onModeSelected: { name in
                        if let mode = controller.availableModes.first(where: { $0.name == name }) { controller.changeMode(mode: mode) }
                    },
                    onMinimumChanged: { controller.changeMinimumPhotos(minCount: Int32($0)) },
                    onLeave: { controller.leaveSession() }
                )
            case .inRound:
                RoundView(
                    photoURI: state.currentRoundUri,
                    roundKey: session.currentRound?.mediaItemId ?? "",
                    options: session.voteOptions().map { PlayerLine(id: $0.id, name: $0.displayName) },
                    hasVoted: state.hasVoted,
                    deadlineMs: session.currentRound?.deadlineAtMs?.int64Value,
                    onVote: { controller.submitVote(guessedOwnerId: $0) }
                )
            case .reveal:
                let ownerId = session.currentRound?.revealedOwnerId
                RevealView(
                    photoURI: state.currentRoundUri,
                    ownerName: session.players.first { $0.id == ownerId }?.displayName ?? "Unknown",
                    isHost: state.isHost,
                    onNext: { controller.nextRound() }
                )
            default:
                ScoreView(
                    ranked: session.players
                        .map { PlayerLine(id: $0.id, name: $0.displayName, count: session.scores[$0.id]?.intValue ?? 0) }
                        .sorted { $0.count > $1.count },
                    isHost: state.isHost,
                    showScores: !(session.mode.scoringStrategy is NoScoring),
                    onReturnToLobby: { controller.returnToLobby() }
                )
            }
        } else {
            StartView(
                displayName: state.displayName,
                discovering: state.discovering,
                connecting: state.connecting,
                hosts: state.discoveredEndpoints.map { HostLine(id: $0.endpointId, name: $0.endpointName) },
                onNameChanged: { controller.setDisplayName(name: $0) },
                onHost: { controller.hostGame() },
                onJoin: { controller.findGames() },
                onCancelJoin: { controller.cancelDiscovery() },
                onHostSelected: { controller.joinGame(endpointId: $0) }
            ) {
                #if DEBUG
                // Needs no radio, so no permission (issue #19).
                SimulatedGameEntry(enabled: !state.displayName.isEmpty) { controller.hostSimulatedGame(simulatedPlayers: $0) }
                #endif
            }
        }
    }
}

/// An error, at the bottom of the screen until tapped or for a few seconds.
struct ErrorBanner: View {
    let text: String
    let onDismiss: () -> Void

    var body: some View {
        Text(text)
            .font(.subheadline)
            .foregroundStyle(Palette.text)
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 12).fill(Palette.surfaceVariant))
            .padding(16)
            .onTapGesture(perform: onDismiss)
            .task(id: text) {
                try? await Task.sleep(nanoseconds: 4_000_000_000)
                if !Task.isCancelled { onDismiss() }
            }
            .accessibilityIdentifier("error_banner")
    }
}
