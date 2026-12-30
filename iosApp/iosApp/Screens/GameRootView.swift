import PhotosUI
import Shared
import SwiftUI

/// Routes the game's state to the screen it calls for, and each tap to the shared controller
/// (issue #47). The same screens as Android, from the same `GameUiState`.
struct GameRootView: View {
    @ObservedObject var model: GameModel
    // The import (decision D1): why the library is asked for, then the picker as the fallback.
    // Not private: that would make the memberwise init private too.
    @State var explainingLibrary = false
    @State var picking = false
    @State var picked: [PhotosPickerItem] = []
    /// What the photos the player brings are for: their review, or a renewal (decision D1).
    @State var purpose: PhotosPurpose = .review
    @State var showingFilters = false
    @State var showingLicenses = false
    @State var reporting = false
    /// The host asked to end the game (issue #234), and is asked to confirm.
    @State var endingGame = false
    /// The player asked to leave the session (issue #235), and is asked to confirm.
    @State var leaving = false

    var body: some View {
        let state = model.state
        NavigationStack {
            screen(state)
                .toolbar(.hidden, for: .navigationBar)
        }
        // While a phone asks to join, its question is all VoiceOver reaches (issue #52).
        .accessibilityHidden(state.pendingConnection != nil)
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
        .overlay(alignment: .bottom) {
            if let reports = model.reports { KeptReportBanner(reports: reports) }
        }
        .alert("Bring your photos", isPresented: $explainingLibrary) {
            Button("Allow access") { Task { follow(await model.askForLibrary(), for: purpose) } }
            Button("Pick photos myself") { picking = true }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(libraryExplanation)
        }
        .alert("End the game now?", isPresented: $endingGame) {
            Button("End the game", role: .destructive) { model.controller.endGame() }
            Button("Leave and close it", role: .destructive) { model.controller.leaveSession() }
            Button("Keep playing", role: .cancel) {}
        } message: {
            Text("The game stops for everyone, with the scores as they are now. If you leave, it closes for everyone.")
        }
        .alert("Leave the game?", isPresented: $leaving) {
            Button("Leave", role: .destructive) { model.controller.leaveSession() }
            Button("Stay", role: .cancel) {}
        } message: {
            Text(state.isHost ? "You are the host: it closes for everyone." : "The others go on without you.")
        }
        // The game goes on behind the question: it closes by itself if the last round ends meanwhile.
        .onChange(of: isPlaying(state)) { playing in
            if !playing { endingGame = false }
        }
        // Nothing to leave any more once the session is over, whoever ended it.
        .onChange(of: state.session?.id) { _ in leaving = false }
        .photosPicker(isPresented: $picking, selection: $picked, matching: .images, photoLibrary: .shared())
        .onChange(of: picked) { items in
            guard !items.isEmpty else { return }
            Task {
                let photos = items.map { PickedPhoto($0) }
                switch purpose {
                case .review: await model.reviewPicked(photos)
                case .renewal: await model.renewFromPicker(photos)
                }
                picked = []
            }
        }
        // A whole page, left with Done: over a sheet, which leaves the lobby showing behind it,
        // the accessibility audit misreads the colours of the filters (issue #52).
        .fullScreenCover(isPresented: $showingFilters) {
            ImportFiltersView(
                filters: model.state.importFilters,
                albums: model.state.galleryAlbums.map { AlbumLine(name: $0.name, count: Int($0.photoCount)) },
                canChooseAlbums: model.importRoute().sharesLibrary,
                onChange: { model.controller.changeImportFilters(filters: $0) },
                onDone: { showingFilters = false },
                categories: model.state.availableCategoryNames,
                analysis: model.state.galleryAnalysis,
                onAnalyzeAgain: { model.analyzeLibraryAgain() },
                onClearAnalysis: { model.controller.clearGalleryAnalysis() }
            )
            .preferredColorScheme(.dark)
        }
        .fullScreenCover(isPresented: $showingLicenses) {
            LicensesView(
                notices: ShippedNotices.read() ?? OpenSourceNotices(libraries: [], embedded: []),
                licenseText: { ShippedNotices.licenseText($0) },
                onBack: { showingLicenses = false }
            )
            .preferredColorScheme(.dark)
        }
        .fullScreenCover(isPresented: $reporting) {
            if let reports = model.reports {
                BugReportPage(reports: reports) { reporting = false }.preferredColorScheme(.dark)
            }
        }
        // The library is sorted while the player waits in the lobby (decision D1, issue #49), when
        // they already share it; a category they start leaving out starts it too.
        .task(id: analysisTrigger(state)) {
            if model.state.session?.state == .lobby { model.startLibraryAnalysis() }
        }
        .preferredColorScheme(.dark)
    }

    /// During a round or its result.
    private func isPlaying(_ state: GameUiState) -> Bool {
        state.session?.state == .inRound || state.session?.state == .reveal
    }

    /// The way out of a round or of its result: the host ends the game for everyone, a guest leaves it.
    private func askToLeaveTheGame() {
        if model.state.isHost { endingGame = true } else { leaving = true }
    }

    private func progress(of session: Session) -> RoundProgress {
        RoundProgress(number: Int(session.roundNumber), total: session.mode.totalRounds?.intValue)
    }

    /// Changes when the lobby opens or closes, or when the left-out categories change.
    private func analysisTrigger(_ state: GameUiState) -> String {
        "\(state.session?.state == .lobby)|\(state.importFilters.excludedCategoryNames.joined(separator: ","))"
    }

    /// The lobby's "choose my photos" button, or its renewal offer accepted. Right after the
    /// system's own question, `follow` is called directly: the player has just chosen which photos
    /// to share.
    private func bringPhotos(for purpose: PhotosPurpose) {
        self.purpose = purpose
        let route = model.importRoute()
        if route.offersToChangeSharedPhotos {
            model.changeSharedPhotos { follow(route, for: purpose) }
        } else {
            follow(route, for: purpose)
        }
    }

    /// Draws from the library for `purpose`, or explains or opens the picker; `purpose` is kept for
    /// what the player picks.
    private func follow(_ route: ImportRoute, for purpose: PhotosPurpose) {
        switch route {
        case .library(let access):
            switch purpose {
            case .review: model.reviewFromLibrary(access: access)
            case .renewal: model.renewFromLibrary(access: access)
            }
        case .explain: explainingLibrary = true
        case .picker: picking = true
        }
    }

    private func openReport(_ reports: BugReportModel) {
        reports.controller.open()
        reporting = true
    }

    private func openFilters() {
        if case .library(let access) = model.importRoute() { model.loadAlbums(access: access) }
        showingFilters = true
    }

    @ViewBuilder
    private func screen(_ state: GameUiState) -> some View {
        let controller = model.controller
        if let session = state.session {
            switch session.state {
            case .lobby:
                if let review = state.photoReview {
                    PhotoReviewView(
                        photos: review.photos.map { ReviewLine(uri: $0.uri, isNew: $0.isNew) },
                        wanted: Int(review.wanted),
                        // Picked photos on their way to the review count as being drawn.
                        drawing: review.drawing || model.copying != nil,
                        canUndo: review.canUndo,
                        renewal: review.renewal,
                        onTurnDown: { controller.turnDownPhoto(uri: $0) },
                        onUndo: { controller.undoTurnDown() },
                        onConfirm: { controller.confirmPhotos() },
                        onBack: { controller.cancelPhotoReview() },
                        onPickMore: {
                            purpose = .review
                            picking = true
                        },
                        onFilters: openFilters
                    )
                } else {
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
                        onLeave: { leaving = true },
                        onChoosePhotos: { bringPhotos(for: .review) },
                        onFilters: openFilters,
                        canChoosePhotos: state.canChoosePhotos && model.copying == nil,
                        preparation: state.photoPreparation.map { PhotoProgress(done: Int($0.done), total: Int($0.total)) }
                            ?? model.copying,
                        renewal: state.renewalOffer.map { RenewalLine(shownPhotos: Int($0.shownPhotos), newPhotos: Int($0.newPhotos)) },
                        onRenewalAccepted: { bringPhotos(for: .renewal) },
                        onRenewalDeclined: { controller.declineRenewal() },
                        canInviteEveryone: state.canOfferRenewal,
                        everyoneInvited: state.renewalOfferedToEveryone,
                        onInviteEveryone: { controller.offerRenewalToEveryone() },
                        rounds: session.mode.totalRounds?.intValue,
                        onRoundsChanged: { controller.changeRounds(totalRounds: Int32($0)) }
                    )
                }
            case .inRound:
                RoundView(
                    photoURI: state.currentRoundUri,
                    roundKey: session.currentRound?.mediaItemId ?? "",
                    options: session.voteOptions().map { PlayerLine(id: $0.id, name: $0.displayName) },
                    hasVoted: state.hasVoted,
                    isOpen: state.roundIsOpen,
                    deadlineMs: state.roundEndsAtMs?.int64Value,
                    onVote: { controller.submitVote(guessedOwnerId: $0) },
                    progress: progress(of: session),
                    isHost: state.isHost,
                    onLeave: askToLeaveTheGame
                )
            case .reveal:
                let ownerId = session.currentRound?.revealedOwnerId
                RevealView(
                    photoURI: state.currentRoundUri,
                    ownerName: session.players.first { $0.id == ownerId }?.displayName ?? String(localized: "Unknown"),
                    isHost: state.isHost,
                    onNext: { controller.nextRound() },
                    progress: progress(of: session),
                    onLeave: askToLeaveTheGame,
                    result: session.roundResultFor(playerId: state.localPlayerId)
                        .map { ResultLines($0, localPlayerId: state.localPlayerId) }
                )
            default:
                ScoreView(
                    ranked: RoundResultKt.ranking(players: session.players, scores: session.scores, earned: [:])
                        .map { PlayerLine(id: $0.playerId, name: $0.name, count: Int($0.points), rank: Int($0.rank)) },
                    isHost: state.isHost,
                    showScores: !(session.mode.scoringStrategy is NoScoring),
                    onReturnToLobby: { controller.returnToLobby() },
                    onLeave: { leaving = true }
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
                onCancelJoin: { state.connecting ? controller.leaveSession() : controller.cancelDiscovery() },
                onHostSelected: { controller.joinGame(endpointId: $0) },
                onLicenses: { showingLicenses = true },
                onReport: model.reports.map { reports in { openReport(reports) } }
            ) {
                #if DEBUG
                // Needs no radio, so no permission (issue #19).
                SimulatedGameEntry(enabled: !state.displayName.isEmpty) { controller.hostSimulatedGame(simulatedPlayers: $0) }
                #endif
            }
        }
    }
}

/// The system's timer that locks an idle phone.
@MainActor
protocol IdleTimer: AnyObject {
    var isIdleTimerDisabled: Bool { get set }
}

extension UIApplication: IdleTimer {}

/// Keeps the phone awake while the app is on screen (issue #233): a player looks at the others more
/// than at the phone, and a locked iPhone suspends the app and may lose the game. The system gets
/// its timer back as soon as the app leaves the screen.
@MainActor
func keepScreenOn(in phase: ScenePhase, timer: IdleTimer) {
    timer.isIdleTimerDisabled = phase == .active
}

/// What the photos the player brings are for (decision D1): the review of their pool, or the new
/// photos of a renewal (spec §4).
enum PhotosPurpose {
    case review
    case renewal
}

/// The bug report, over the start screen (issue #53).
struct BugReportPage: View {
    @ObservedObject var reports: BugReportModel
    let onClose: () -> Void

    var body: some View {
        let controller = reports.controller
        BugReportView(
            state: reports.state,
            onCategory: { controller.chooseCategory(category: $0) },
            onDescribe: {
                controller.describe(text: $0)
                return controller.currentUiState.writtenText
            },
            onCheck: { controller.check() },
            onBackToWriting: { controller.backToWriting() },
            onSend: { controller.send() },
            onClose: onClose
        )
    }
}

/// Said once when the relay refused a report kept by an earlier launch.
private struct KeptReportBanner: View {
    @ObservedObject var reports: BugReportModel

    var body: some View {
        if reports.state.keptReportRefused {
            ErrorBanner(text: String(localized: "The report you wrote earlier could not be sent.")) {
                reports.controller.dismissKeptReportRefused()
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
            .wrapping()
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

/// Said before the system asks for the library, as on Android: why, and where the photos go.
let libraryExplanation = String(localized: "RandomPic draws photos from your library at random, so nobody, not even you, knows which ones will come up. They are only sent to the phones in this game. You can share all your photos, or only some.")
