package com.randompic.android.game

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.randompic.app.GameController
import com.randompic.app.GameUiState
import com.randompic.app.LocalPlayerStore
import com.randompic.app.SessionFactory
import com.randompic.app.SimulatedGames
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.media.AnalysisStore
import com.randompic.media.ImportFilters
import com.randompic.media.MediaPreparer
import com.randompic.media.MediaSource
import com.randompic.media.NoClassifier
import com.randompic.media.PhotoClassifier
import com.randompic.model.GameMode
import kotlinx.coroutines.flow.StateFlow

/**
 * The game screens' view model (issue #18): the shared [GameController] (ADR 0014), kept for the
 * process by [ProcessViewModels] and run on [viewModelScope]. Each call goes to the controller.
 */
class GameViewModel(
    players: LocalPlayerStore,
    sessions: SessionFactory,
    preparer: MediaPreparer,
    simulatedGames: SimulatedGames? = null,
    clock: () -> Long = System::currentTimeMillis,
    classifier: PhotoClassifier = NoClassifier,
    analysisStore: AnalysisStore? = null,
    diagnostics: DiagnosticLog = DiagnosticLog.NoOp
) : ViewModel() {

    private val controller = GameController(
        players = players,
        sessions = sessions,
        preparer = preparer,
        scope = viewModelScope,
        simulatedGames = simulatedGames,
        clock = clock,
        classifier = classifier,
        analysisStore = analysisStore,
        diagnostics = diagnostics
    )

    val uiState: StateFlow<GameUiState> get() = controller.uiState

    val availableModes: List<GameMode> get() = controller.availableModes

    fun setDisplayName(name: String) = controller.setDisplayName(name)

    fun hostGame() = controller.hostGame()

    fun hostSimulatedGame(simulatedPlayers: Int) = controller.hostSimulatedGame(simulatedPlayers)

    fun findGames() = controller.findGames()

    fun cancelDiscovery() = controller.cancelDiscovery()

    fun joinGame(endpointId: String) = controller.joinGame(endpointId)

    fun leaveSession() = controller.leaveSession()

    fun reportSessionLost() = controller.reportSessionLost()

    fun acceptConnection() = controller.acceptConnection()

    fun rejectConnection() = controller.rejectConnection()

    fun importFromGallery(source: MediaSource) = controller.importFromGallery(source)

    fun startGalleryAnalysis(source: MediaSource) = controller.startGalleryAnalysis(source)

    fun clearGalleryAnalysis() = controller.clearGalleryAnalysis()

    fun analyzeGalleryAgain(source: MediaSource) = controller.analyzeGalleryAgain(source)

    fun changeImportFilters(filters: ImportFilters) = controller.changeImportFilters(filters)

    fun loadGalleryAlbums(source: MediaSource) = controller.loadGalleryAlbums(source)

    fun importPhotos(uris: List<String>) = controller.importPhotos(uris)

    fun reviewGalleryPhotos(source: MediaSource) = controller.reviewGalleryPhotos(source)

    fun reviewPickedPhotos(uris: List<String>) = controller.reviewPickedPhotos(uris)

    fun turnDownPhoto(uri: String) = controller.turnDownPhoto(uri)

    fun undoTurnDown() = controller.undoTurnDown()

    fun confirmPhotos() = controller.confirmPhotos()

    fun cancelPhotoReview() = controller.cancelPhotoReview()

    fun acceptRenewal(source: MediaSource) = controller.acceptRenewal(source)

    fun acceptRenewalFromPicker(uris: List<String>) = controller.acceptRenewalFromPicker(uris)

    fun declineRenewal() = controller.declineRenewal()

    fun offerRenewalToEveryone() = controller.offerRenewalToEveryone()

    fun changeMode(mode: GameMode) = controller.changeMode(mode)

    fun changeMinimumPhotos(minCount: Int) = controller.changeMinimumPhotos(minCount)

    fun startGame() = controller.startGame()

    fun submitVote(guessedOwnerId: String) = controller.submitVote(guessedOwnerId)

    fun nextRound() = controller.nextRound()

    fun returnToLobby() = controller.returnToLobby()

    fun dismissError() = controller.dismissError()

    override fun onCleared() = controller.close()
}
