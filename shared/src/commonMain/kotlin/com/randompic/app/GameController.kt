package com.randompic.app

import com.randompic.game.GameModePresets
import com.randompic.media.AlbumSummary
import com.randompic.media.FailOpenClassifier
import com.randompic.media.ImportFilters
import com.randompic.media.AnalysisCache
import com.randompic.media.AnalysisProgress
import com.randompic.media.AnalysisStore
import com.randompic.media.GalleryAnalyzer
import com.randompic.media.InMemoryAnalysisCache
import com.randompic.media.MediaFilter
import com.randompic.media.MediaPreparer
import com.randompic.media.MediaSource
import com.randompic.media.NoClassifier
import com.randompic.media.PhotoAnalysis
import com.randompic.media.PhotoCategory
import com.randompic.media.PhotoClassifier
import com.randompic.media.PhotoInfo
import com.randompic.media.PhotoSelection
import com.randompic.media.StoredAnalysisCache
import com.randompic.media.albumsOf
import com.randompic.model.DEFAULT_MIN_PHOTOS
import com.randompic.model.GameMode
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.sanitizeDisplayName
import com.randompic.session.ClientError
import com.randompic.session.ClientPhase
import com.randompic.session.ClientSession
import com.randompic.session.ClientSessionState
import com.randompic.session.HostError
import com.randompic.session.HostSession
import com.randompic.session.HostSessionState
import com.randompic.session.LocalPlayer
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.PendingConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which side of a session this phone is on. */
enum class Role { NONE, HOST, GUEST }

/** The last failure to tell the player about. The screens word it. */
sealed interface GameError {
    data class Host(val error: HostError) : GameError
    data class Guest(val error: ClientError) : GameError

    /** Android stopped the app in the background mid-game: the session is gone (audit B3). */
    data object SessionLost : GameError

    /**
     * The gallery had [found] photos to bring instead of [wanted] (decision D1): the player shared
     * too few, or has too few. They can share more, or pick some in the system picker.
     */
    data class GalleryShort(val found: Int, val wanted: Int) : GameError

    /** The phone could not sort the photos (issue #36): documents and screens may come up. Said once. */
    data object SortingUnavailable : GameError
}

/** Everything the game screens render. */
data class GameUiState(
    val localPlayerId: String,
    val displayName: String,
    val role: Role = Role.NONE,
    val discovering: Boolean = false,
    /** A guest asked a host to connect and waits for the code check and the host's answer. */
    val connecting: Boolean = false,
    val discoveredEndpoints: List<DiscoveredEndpoint> = emptyList(),
    /** The connection whose 4-digit code this player must compare, one at a time. */
    val pendingConnection: PendingConnection? = null,
    /** Null on the start screen; set once hosting, or once a guest gets the host's first state. */
    val session: Session? = null,
    val currentRoundUri: String? = null,
    /** True when the host's start button would start the game. */
    val canStart: Boolean = false,
    val error: GameError? = null,
    /** The player's free filters for the gallery import (issue #35). Never leave the phone. */
    val importFilters: ImportFilters = ImportFilters(),
    /** The gallery's albums, once read for the filter settings; empty before. Never leave the phone. */
    val galleryAlbums: List<AlbumSummary> = emptyList(),
    /** The categories this phone's classifier can find, to offer leaving them out (issue #36). */
    val availableCategories: Set<PhotoCategory> = emptySet(),
    /** Where the lobby's analysis of the gallery stands (issue #37); null before it starts. */
    val galleryAnalysis: AnalysisProgress? = null
) {
    val isHost: Boolean get() = role == Role.HOST

    val hasVoted: Boolean
        get() = session?.currentRound?.votes?.containsKey(localPlayerId) == true
}

/**
 * What the game screens of both apps drive (issues #18 and #47, ADR 0014). It holds no game rule:
 * it starts a host or guest session from [sessions], forwards each tap to it, and turns the
 * session's state into [GameUiState]. The engine and the protocol live in the session controllers.
 *
 * Not thread-safe: [scope] runs on the main thread, as the session controllers need. Android wraps
 * it in its view model; iOS holds one for the app's life.
 */
class GameController(
    private val players: LocalPlayerStore,
    private val sessions: SessionFactory,
    /** Makes the copy of each picked photo that the game sends, without metadata (audit S5). */
    private val preparer: MediaPreparer,
    /** The main thread's scope; the sessions and their work end with it. */
    private val scope: CoroutineScope,
    /** Debug builds only; null in release (issue #19). */
    private val simulatedGames: SimulatedGames? = null,
    /** Wall-clock time in milliseconds; the period filter counts back from it. */
    private val clock: () -> Long,
    /** Finds documents and screens on the phone (issue #36); none until the app embeds its model. */
    private val classifier: PhotoClassifier = NoClassifier,
    /** Keeps the analyses of earlier imports and lobbies between launches (issue #37); none in tests. */
    analysisStore: AnalysisStore? = null
) {

    /** Valid for this classifier's version only: a new model analyzes the gallery again. */
    private val analysisCache: AnalysisCache =
        analysisStore?.let { StoredAnalysisCache(it, classifier.version) } ?: InMemoryAnalysisCache()

    /**
     * Read from the gallery when the player opens the filter settings; kept for this process.
     * Declared before [_uiState], whose first value reads it.
     */
    private var galleryAlbums: List<AlbumSummary> = emptyList()

    /** The lobby's analysis of the gallery (issue #37). Declared before [_uiState] too. */
    private var analysisJob: Job? = null
    private var analysisProgress: AnalysisProgress? = null

    private val _uiState = MutableStateFlow(idleState())
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    /** The modes the host can pick: the beta's (decision D7), without Speed. */
    val availableModes: List<GameMode> = GameModePresets.beta

    private var host: HostSession? = null
    private var guest: ClientSession? = null
    private var watchJob: Job? = null
    private var pickedPhotos = PickedPhotos()

    /** A failure of this phone's own, not of the session: shown before the session's until dismissed. */
    private var localError: GameError? = null

    /** A failing classifier keeps every photo and says so once (decision D1). */
    private val sorting = FailOpenClassifier(classifier) {
        localError = GameError.SortingUnavailable
        _uiState.update { state -> state.copy(error = localError) }
    }

    init {
        // Copies left by a session whose process was killed go now (audit S6, PRIVACY.md).
        preparer.clear()
    }

    /** A name with nothing to show is ignored: the previous one stays. */
    fun setDisplayName(name: String) {
        sanitizeDisplayName(name)?.let { players.displayName = it }
        _uiState.update { it.copy(displayName = players.displayName) }
    }

    // --- Starting and leaving a session --------------------------------------------------------

    fun hostGame() {
        if (!hasName()) return
        endSession()
        val session = sessions.host(localPlayer(), scope)
        host = session
        watch(session.state) { renderHost(session, it) }
        session.start()
    }

    /** Debug builds only: hosts a game that [simulatedPlayers] simulated players join (issue #19). */
    fun hostSimulatedGame(simulatedPlayers: Int) {
        val games = simulatedGames ?: return
        if (!hasName()) return
        endSession()
        val session = games.host(localPlayer(), scope, simulatedPlayers)
        host = session
        watch(session.state) { renderHost(session, it) }
        session.start()
    }

    /** Looks for nearby hosts. A guest whose join failed looks again with the same session. */
    fun findGames() {
        if (!hasName()) return
        val session = guest ?: newGuest()
        session.startDiscovery()
    }

    fun cancelDiscovery() {
        guest?.cancelDiscovery()
    }

    fun joinGame(endpointId: String) {
        guest?.join(endpointId)
    }

    /** Leaves the current session, as host or guest, and goes back to the start screen. */
    fun leaveSession() {
        endSession()
        _uiState.value = idleState()
    }

    /**
     * The app comes back after Android stopped it while a session was on: back on the start
     * screen, saying why. Does nothing if this view model still holds a session.
     */
    fun reportSessionLost() {
        if (host != null || guest != null) return
        _uiState.update { it.copy(error = GameError.SessionLost) }
    }

    // --- Lobby ---------------------------------------------------------------------------------

    fun acceptConnection() {
        host?.let { session ->
            _uiState.value.pendingConnection?.let { session.acceptConnection(it.endpointId) }
        } ?: guest?.acceptConnection()
    }

    fun rejectConnection() {
        host?.let { session ->
            _uiState.value.pendingConnection?.let { session.rejectConnection(it.endpointId) }
        } ?: guest?.rejectConnection()
    }

    /**
     * Offers the photos picked in the system picker, given as readable URIs. Each is first
     * prepared (audit S5): only the prepared copy is offered, and a photo that cannot be prepared
     * is left out. Photos prepared after the player left the session are not offered.
     */
    /**
     * Brings photos from the gallery at random (decision D1), as many as the player still needs to
     * reach the session's minimum, or [DEFAULT_MIN_PHOTOS] when the mode has none. Photos already
     * brought are not drawn again. Coming short is reported, not hidden: the player then shares more
     * or picks the rest.
     */
    fun importFromGallery(source: MediaSource) {
        val session = _uiState.value.session ?: return
        val imported = session.manifestSizes[players.playerId] ?: 0
        val target = (session.mode.importConstraint as? MinimumPhotosConstraint)?.minCount ?: DEFAULT_MIN_PHOTOS
        val wanted = target - imported
        if (wanted <= 0) return
        val picked = pickedPhotos
        scope.launch {
            val notYetPicked = object : MediaFilter {
                override fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?) = photo.uri !in picked
            }
            val chain = listOf(notYetPicked) + players.importFilters.chain(clock())
            val selection = PhotoSelection(source, chain, sorting, analysisCache)
            val found = selection.select(wanted).photos
            if (picked !== pickedPhotos) return@launch
            if (found.size < wanted) {
                localError = GameError.GalleryShort(found.size, wanted)
                _uiState.update { it.copy(error = localError) }
            }
            importPhotos(found.map { it.uri })
            // The rest of the gallery is analyzed while the player waits, for the next import.
            startGalleryAnalysis(source)
        }
    }

    /**
     * Analyzes the gallery in the background while the player waits in the lobby (decision D1,
     * issue #37): only the photos without a current analysis, those the player's filters keep
     * first. Stops when the game starts or the player leaves. Nothing to do without a classifier,
     * when the player leaves out no category, or once the classifier has failed.
     */
    fun startGalleryAnalysis(source: MediaSource) {
        if (classifier.categories.isEmpty() || players.importFilters.excludedCategories.isEmpty()) return
        // A model that failed once in this process is not tried again in the background.
        if (sorting.failed) return
        if (analysisJob?.isActive == true) return
        if (_uiState.value.session?.state != SessionState.LOBBY) return
        val priority = players.importFilters.chain(clock())
        analysisJob = scope.launch {
            GalleryAnalyzer(source, sorting, analysisCache).analyze(priority) { progress ->
                analysisProgress = progress
                _uiState.update { it.copy(galleryAnalysis = progress) }
            }
        }
    }

    /** Forgets every stored analysis, as the player can ask in the filter settings (issue #37). */
    fun clearGalleryAnalysis() {
        stopGalleryAnalysis()
        analysisCache.clear()
        analysisProgress = null
        _uiState.update { it.copy(galleryAnalysis = null) }
    }

    /** Forgets every stored analysis and analyzes the gallery again from the start. */
    fun analyzeGalleryAgain(source: MediaSource) {
        clearGalleryAnalysis()
        startGalleryAnalysis(source)
    }

    /** Keeps the player's filters for this import and the next games. */
    fun changeImportFilters(filters: ImportFilters) {
        players.importFilters = filters
        _uiState.update { it.copy(importFilters = filters) }
    }

    /** Lists the gallery's albums for the filter settings. They stay in this view model. */
    fun loadGalleryAlbums(source: MediaSource) {
        scope.launch {
            galleryAlbums = albumsOf(source.listPhotos())
            _uiState.update { it.copy(galleryAlbums = galleryAlbums) }
        }
    }

    fun importPhotos(uris: List<String>) {
        val picked = pickedPhotos.add(uris)
        if (picked.isEmpty()) return
        val hostSession = host
        val guestSession = guest
        if (hostSession == null && guestSession == null) return
        scope.launch {
            val prepared = picked.mapNotNull { (mediaId, uri) -> preparer.prepare(uri)?.let { mediaId to it } }.toMap()
            if (prepared.isEmpty() || host !== hostSession || guest !== guestSession) return@launch
            hostSession?.addLocalMedia(prepared) ?: guestSession?.addLocalMedia(prepared)
        }
    }

    fun changeMode(mode: GameMode) {
        host?.changeMode(mode)
    }

    /** The photos each player must bring (decision D1); only the host can change it. */
    fun changeMinimumPhotos(minCount: Int) {
        host?.changeMinimumPhotos(minCount)
    }

    fun startGame() {
        host?.startGame()
    }

    // --- Game ----------------------------------------------------------------------------------

    fun submitVote(guessedOwnerId: String) {
        host?.submitVote(guessedOwnerId) ?: guest?.submitVote(guessedOwnerId)
    }

    fun nextRound() {
        host?.nextRound()
    }

    fun returnToLobby() {
        host?.returnToLobby()
    }

    fun dismissError() {
        if (localError != null) {
            localError = null
            _uiState.update { it.copy(error = null) }
            return
        }
        when {
            host != null -> host?.dismissError()
            guest != null -> guest?.dismissError()
            else -> _uiState.update { it.copy(error = null) }
        }
    }

    /** Ends the session and releases what the sessions shared: the screens are gone for good. */
    fun close() {
        leaveSession()
        sessions.release()
    }

    // --- Plumbing ------------------------------------------------------------------------------

    private fun newGuest(): ClientSession {
        endSession()
        val session = sessions.guest(localPlayer(), scope)
        guest = session
        watch(session.state) { renderGuest(it) }
        session.start()
        return session
    }

    private fun <S> watch(states: StateFlow<S>, render: (S) -> Unit) {
        watchJob?.cancel()
        watchJob = scope.launch { states.collect(render) }
    }

    private fun stopGalleryAnalysis() {
        analysisJob?.cancel()
        analysisJob = null
    }

    /** The analysis is for the wait in the lobby: once the game starts, the phone has other work. */
    private fun stopGalleryAnalysisOutsideTheLobby(session: Session?) {
        if (session?.state != SessionState.LOBBY) stopGalleryAnalysis()
    }

    private fun renderHost(session: HostSession, state: HostSessionState) {
        stopGalleryAnalysisOutsideTheLobby(state.session)
        _uiState.value = idleState().copy(
            role = Role.HOST,
            pendingConnection = state.pendingConnections.firstOrNull(),
            session = state.session,
            currentRoundUri = state.currentRoundUri,
            canStart = session.canStart(),
            error = localError ?: state.error?.let(GameError::Host)
        )
    }

    private fun renderGuest(state: ClientSessionState) {
        stopGalleryAnalysisOutsideTheLobby(state.session)
        if (state.phase == ClientPhase.ENDED) {
            // A controller serves one session: drop it, and keep why it ended for the player.
            endSession()
            _uiState.value = idleState().copy(error = state.error?.let(GameError::Guest))
            return
        }
        _uiState.value = idleState().copy(
            role = Role.GUEST,
            discovering = state.phase == ClientPhase.DISCOVERING,
            // Still connecting until the host's first state arrives: there is no lobby to show yet.
            connecting = state.phase == ClientPhase.CONNECTING ||
                (state.phase == ClientPhase.JOINED && state.session == null),
            discoveredEndpoints = state.discoveredEndpoints,
            pendingConnection = state.pendingConnection,
            session = state.session,
            currentRoundUri = state.currentRoundUri,
            error = localError ?: state.error?.let(GameError::Guest)
        )
    }

    private fun endSession() {
        stopGalleryAnalysis()
        watchJob?.cancel()
        watchJob = null
        host?.close()
        guest?.leave()
        host = null
        guest = null
        pickedPhotos = PickedPhotos()
        localError = null
        // The copies sent during the session go with it (PRIVACY.md).
        preparer.clear()
    }

    /** No game, hosted or joined, before the player has chosen a name. */
    private fun hasName() = players.displayName.isNotEmpty()

    private fun localPlayer() = LocalPlayer(players.playerId, players.displayName)

    private fun idleState() = GameUiState(
        localPlayerId = players.playerId,
        displayName = players.displayName,
        importFilters = players.importFilters,
        galleryAlbums = galleryAlbums,
        availableCategories = classifier.categories,
        galleryAnalysis = analysisProgress
    )
}
