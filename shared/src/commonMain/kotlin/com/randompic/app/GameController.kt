package com.randompic.app

import com.randompic.diagnostics.DiagnosticEvent
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.game.GameModePresets
import com.randompic.game.MAX_PHOTOS_PER_PLAYER
import com.randompic.media.AlbumSummary
import com.randompic.media.FailOpenClassifier
import com.randompic.media.ImportFilters
import com.randompic.media.AnalysisCache
import com.randompic.media.AnalysisProgress
import com.randompic.media.AnalysisStore
import com.randompic.media.GalleryAnalyzer
import com.randompic.media.InMemoryAnalysisCache
import com.randompic.media.MediaPreparer
import com.randompic.media.MediaSource
import com.randompic.media.NoClassifier
import com.randompic.media.PhotoCategory
import com.randompic.media.PhotoClassifier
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
import com.randompic.session.DEFAULT_COME_BACK_MS
import com.randompic.session.HostError
import com.randompic.session.HostSession
import com.randompic.session.HostSessionState
import com.randompic.session.LocalPlayer
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.PendingConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

    /**
     * [count] of the photos the player confirmed could not be read, and were left out (issue #179):
     * one kept only in iCloud, for instance. They can be drawn or picked again.
     */
    data class PhotosUnreadable(val count: Int) : GameError

    /** The phone could not sort the photos (issue #36): documents and screens may come up. Said once. */
    data object SortingUnavailable : GameError
}

/**
 * The photos the player confirmed, being prepared for the game (audit S5): the lobby shows [done] of
 * [total], those that could not be read included, until all are done (issue #179).
 */
data class PhotoPreparation(val done: Int, val total: Int)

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
    /** When the round ends by this phone's own clock, to count down to; null without a timer. */
    val roundEndsAtMs: Long? = null,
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
    val galleryAnalysis: AnalysisProgress? = null,
    /** The photos the player reviews before sending them (decision D1, issue #205); null otherwise. */
    val photoReview: PhotoReview? = null,
    /** The confirmed photos on their way to the lobby (issue #179); null once they are ready. */
    val photoPreparation: PhotoPreparation? = null,
    /** Shown in the lobby once a third of the player's pool came up in the session (spec §4). */
    val renewalOffer: RenewalOffer? = null,
    /** True when the host can offer everyone new photos: in the lobby, once after each game (spec §4). */
    val canOfferRenewal: Boolean = false,
    /** True on the host's phone once they offered everyone new photos in this lobby. */
    val renewalOfferedToEveryone: Boolean = false
) {
    val isHost: Boolean get() = role == Role.HOST

    /**
     * The photos [playerId] confirmed, or null while they still choose them (spec §4): all the
     * lobby shows of another player's pool, never the photos nor how many were turned down.
     */
    fun confirmedPhotos(playerId: String): Int? = session?.manifestSizes?.get(playerId)?.takeIf { it > 0 }

    /**
     * True in the lobby while the player's confirmed photos are short of what the session asks for
     * and neither under review nor being prepared: the lobby offers to choose them. Past that, only
     * a renewal adds photos.
     */
    val canChoosePhotos: Boolean
        get() = photoReview == null && photoPreparation == null &&
            session?.let { it.state == SessionState.LOBBY && photosStillWanted(it, localPlayerId) > 0 } == true

    val hasVoted: Boolean
        get() = session?.currentRound?.votes?.containsKey(localPlayerId) == true

    /**
     * False while the round's photo is on its way to the phones: every phone shows the same waiting
     * screen, even one that already has [currentRoundUri], or its owner would stand out (decision D9).
     */
    val roundIsOpen: Boolean
        get() = session?.currentRound?.isOpen == true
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
    analysisStore: AnalysisStore? = null,
    /** What a bug report tells of the games (issue #53): numbers and enums, never a name or a photo. */
    diagnostics: DiagnosticLog = DiagnosticLog.NoOp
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

    /** The pool the player reviews, before any of it is prepared or sent. Declared before [_uiState] too. */
    private var review: PoolUnderReview? = null

    /** The confirmed photos not ready yet. Declared before [_uiState] too. */
    private var preparation: PhotoPreparation? = null

    /** The review's changes wait for each other: a replacement must see the one drawn before it. */
    private val reviewChanges = Mutex()

    /** What this phone remembers of the player's photos in the session. */
    private var photos = PlayerPhotos()

    /** The photos of a game whose host was lost, for the player who comes back to it (issue #236). */
    private var kept: KeptPhotos? = null

    /** The host offered everyone new photos in this lobby, and this player has not answered yet. */
    private var hostOfferOpen = false

    /** The session's word on the host's offer, to open it once and not again after the answer. */
    private var hostOffered = false

    private val _uiState = MutableStateFlow(idleState())
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    /** The modes the host can pick: the beta's (decision D7), without Speed. */
    val availableModes: List<GameMode> = GameModePresets.beta

    private var host: HostSession? = null
    private var guest: ClientSession? = null
    private var watchJob: Job? = null
    private val gameLog = GameDiagnostics(diagnostics, players.playerId)

    /** A failure of this phone's own, not of the session: shown before the session's until dismissed. */
    private var localError: GameError? = null

    /** A failing classifier keeps every photo and says so once (decision D1). */
    private val sorting = FailOpenClassifier(classifier) {
        diagnostics.record { at -> DiagnosticEvent.ClassifierUnavailable(at) }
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
        forgetKeptPhotos()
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
        forgetKeptPhotos()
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
        forgetKeptPhotos()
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

    /**
     * Keeps the player's filters for this import and the next games. During a review, only the
     * photos the new filters leave out are replaced (decision D1).
     */
    fun changeImportFilters(filters: ImportFilters) {
        players.importFilters = filters
        _uiState.update { it.copy(importFilters = filters) }
        val pool = review ?: return
        changeReview(pool) {
            if (!pool.applyFilters(filters.chain(clock()))) reportShort(pool)
        }
    }

    /** Lists the gallery's albums for the filter settings. They stay in this view model. */
    fun loadGalleryAlbums(source: MediaSource) {
        scope.launch {
            galleryAlbums = albumsOf(source.listPhotos())
            _uiState.update { it.copy(galleryAlbums = galleryAlbums) }
        }
    }

    /**
     * Offers the photos of a confirmed review, given as readable URIs: [confirmPhotos] is the only
     * way here. Each is first prepared (audit S5), while the lobby shows how far it is: only the
     * prepared copy is offered. A photo that cannot be prepared is left out, the player is told, and
     * it can be drawn or picked again. Nothing more is prepared once the player left the session.
     */
    private fun offerConfirmed(uris: List<String>) {
        val picked = photos.picked.add(uris)
        if (picked.isEmpty()) return
        val hostSession = host
        val guestSession = guest
        if (hostSession == null && guestSession == null) return
        showPreparation(total = picked.size)
        scope.launch {
            val prepared = mutableMapOf<String, String>()
            for ((mediaId, uri) in picked) {
                val copy = preparer.prepare(uri)
                if (host !== hostSession || guest !== guestSession) return@launch
                if (copy != null) prepared[mediaId] = copy
                showPreparation(done = 1)
            }
            photos.offered += prepared
            if (prepared.isNotEmpty()) hostSession?.addLocalMedia(prepared) ?: guestSession?.addLocalMedia(prepared)
            showPreparation(done = -picked.size, total = -picked.size)
            if (prepared.size < picked.size) leaveOut(picked.filterKeys { it !in prepared }.values)
        }
    }

    /** Adds to the photos being prepared, or takes away the ones done: none left hides it. */
    private fun showPreparation(done: Int = 0, total: Int = 0) {
        val before = preparation ?: PhotoPreparation(done = 0, total = 0)
        preparation = PhotoPreparation(before.done + done, before.total + total).takeIf { it.total > 0 }
        _uiState.update { it.copy(photoPreparation = preparation) }
    }

    /** The photos at [uris] could not be read: they go back to the draw, and the player is told. */
    private fun leaveOut(uris: Collection<String>) {
        photos.leaveOut(uris)
        reportUnreadablePhotos(uris.size)
    }

    /**
     * Tells the player that [count] of their photos could not be read. For iOS too, which copies the
     * photos picked in the system picker before they reach [reviewPickedPhotos]. Nothing to say once
     * the player left the session.
     */
    fun reportUnreadablePhotos(count: Int) {
        if (_uiState.value.session == null) return
        localError = GameError.PhotosUnreadable(count)
        _uiState.update { it.copy(error = localError) }
    }

    // --- Reviewing the photos before they are sent (decision D1, amended 13 Dec. 2026) ----------

    /**
     * Draws from the gallery, at random, the photos the player still needs to reach the session's
     * minimum, or [DEFAULT_MIN_PHOTOS] when the mode has none, for them to review: nothing is prepared
     * or sent before [confirmPhotos]. Coming short is reported, not hidden: the player then shares
     * more or picks the rest. Does nothing outside the lobby, while a review is open, or while the
     * photos already confirmed are being prepared.
     */
    fun reviewGalleryPhotos(source: MediaSource) {
        val session = _uiState.value.session ?: return
        if (session.state != SessionState.LOBBY || review != null || preparation != null) return
        val wanted = photosStillWanted(session, players.playerId)
        if (wanted <= 0) return
        openGalleryReview(source, wanted, renewal = false)
    }

    /**
     * The player accepts the renewal offer: new photos are drawn at random with the same filters, and
     * the player reviews them alone before they join the pool through the usual manifest (spec §4).
     * The photos already shown stay in the pool.
     */
    fun acceptRenewal(source: MediaSource) {
        val offer = _uiState.value.renewalOffer ?: return
        if (review != null) return
        openGalleryReview(source, offer.newPhotos, renewal = true)
        showRenewalOffer()
    }

    /**
     * The renewal offer accepted through the system picker, by a player who shares no gallery: the
     * photos they picked are reviewed alone, as a renewal, before they join the pool. Picking none
     * leaves the offer as it was.
     */
    fun acceptRenewalFromPicker(uris: List<String>) {
        val offer = _uiState.value.renewalOffer ?: return
        if (review != null || uris.isEmpty()) return
        val pool = newPool(gallery = null, wanted = offer.newPhotos, renewal = true)
        review = pool
        changeReview(pool) { pool.addPicked(uris) }
        showRenewalOffer()
    }

    /**
     * The player turns the renewal down: it is offered again once more of their photos came up, or
     * when the host offers one to everyone after another game.
     */
    fun declineRenewal() {
        hostOfferOpen = false
        photos.renewalDeclinedAt = photos.shown.size - photos.renewedFor
        showRenewalOffer()
    }

    /**
     * The system picker's fallback (decision D1): the photos the player picked join the review, as a
     * summary to confirm. Opens a review if none is open.
     */
    fun reviewPickedPhotos(uris: List<String>) {
        val session = _uiState.value.session ?: return
        val pool = review ?: newPool(gallery = null, wanted = photosStillWanted(session, players.playerId).coerceAtLeast(0))
            .also { review = it }
        changeReview(pool) { pool.addPicked(uris) }
    }

    /**
     * Takes the photo at [uri] out of the pool and puts another one, drawn at random, in its place.
     * Any photo can be turned down, as many times as the gallery has photos left.
     */
    fun turnDownPhoto(uri: String) {
        val pool = review ?: return
        changeReview(pool) {
            if (!pool.turnDown(uri, players.importFilters.chain(clock()))) reportShort(pool)
        }
    }

    /** Puts back the last photo turned down. */
    fun undoTurnDown() {
        val pool = review ?: return
        changeReview(pool) { pool.undo() }
    }

    /**
     * The player confirms the pool: only now is each photo prepared and its id sent in the manifest
     * (spec §3). A photo leaves the phone only if a round draws it. Only in the lobby: the pool does
     * not change during a game.
     */
    fun confirmPhotos() {
        val pool = review ?: return
        changeReview(pool) {
            if (_uiState.value.session?.state != SessionState.LOBBY) return@changeReview
            review = null
            // A renewal answers the photos shown so far, however many of the new ones the player kept.
            if (pool.renewal) {
                photos.renewedFor += pool.wanted
                photos.renewalDeclinedAt = null
                hostOfferOpen = false
            }
            photos.confirmedFromGallery += pool.galleryPhotos
            offerConfirmed(pool.uris)
            showRenewalOffer()
        }
    }

    /** Closes the review without sending anything. */
    fun cancelPhotoReview() {
        review?.stop()
        review = null
        _uiState.update { it.copy(photoReview = null) }
        showRenewalOffer()
    }

    /**
     * The host offers every player to add new photos (spec §4), each on their own phone and free to
     * decline. Only the host can, once after each game.
     */
    fun offerRenewalToEveryone() {
        host?.offerRenewal()
    }

    fun changeMode(mode: GameMode) {
        host?.changeMode(mode)
    }

    /** The photos each player must bring (decision D1); only the host can change it. */
    fun changeMinimumPhotos(minCount: Int) {
        host?.changeMinimumPhotos(minCount)
    }

    /** The rounds of the next game (issue #234); only the host can change it. */
    fun changeRounds(totalRounds: Int) {
        host?.changeRounds(totalRounds)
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

    /** The host ends the game before its last round: everyone goes to the scores (issue #234). */
    fun endGame() {
        host?.endGame()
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


    /** A pool to review that never draws a photo already sent or turned down in the session. */
    private fun newPool(gallery: MediaSource?, wanted: Int, renewal: Boolean = false) = PoolUnderReview(
        gallery = gallery,
        classifier = sorting,
        cache = analysisCache,
        wanted = wanted,
        alreadySent = photos.picked::contains,
        sentFromGallery = photos.confirmedFromGallery,
        turnedDown = photos.turnedDown,
        renewal = renewal
    )

    private fun openGalleryReview(source: MediaSource, wanted: Int, renewal: Boolean) {
        val pool = newPool(source, wanted, renewal)
        review = pool
        changeReview(pool) {
            if (pool.draw(wanted, players.importFilters.chain(clock()), onDrawn = ::showReview) < wanted) reportShort(pool)
            // The rest of the gallery is analyzed while the player reviews, for the replacements.
            startGalleryAnalysis(source)
        }
    }

    /** Counts the player's own photo when a round shows it: the guests know only their own owners. */
    private fun noteShownPhoto(session: Session?) {
        val mediaId = session?.currentRound?.mediaItemId ?: return
        if (session.mediaOwners[mediaId] == players.playerId) photos.shown += mediaId
    }

    /** Opens the host's offer to everyone when it comes; it ends with the lobby it was made in. */
    private fun noteHostOffer(offered: Boolean) {
        if (offered != hostOffered) hostOfferOpen = offered
        hostOffered = offered
    }

    /**
     * The renewal (spec §4): in the lobby, once the photos shown since the last renewal make a third
     * of the player's pool, or sooner when the host offers it to everyone. Only while the cap per
     * player leaves room for new photos, and never to a player none of whose photos came up.
     */
    private fun renewalOffer(session: Session?): RenewalOffer? {
        if (session?.state != SessionState.LOBBY || review != null) return null
        val pool = session.manifestSizes[players.playerId] ?: 0
        val shown = photos.shown.size - photos.renewedFor
        val room = MAX_PHOTOS_PER_PLAYER - pool
        if (pool <= 0 || shown <= 0 || room <= 0) return null
        val thresholdReached = shown * RENEWAL_DENOMINATOR >= pool &&
            photos.renewalDeclinedAt.let { it == null || shown > it }
        if (!thresholdReached && !hostOfferOpen) return null
        return RenewalOffer(shownPhotos = shown, newPhotos = minOf(shown, room))
    }

    private fun showRenewalOffer() {
        _uiState.update { it.copy(renewalOffer = renewalOffer(it.session)) }
    }

    /**
     * Runs one change of [pool] after the changes before it, then shows the review. Nothing more is
     * shown once the review is closed or the session ended.
     */
    private fun changeReview(pool: PoolUnderReview, change: suspend () -> Unit) {
        pool.pending++
        showReview()
        pool.changes += scope.launch {
            try {
                reviewChanges.withLock { if (review === pool) change() }
            } finally {
                pool.pending--
                showReview()
            }
        }
    }

    private fun showReview() {
        _uiState.update { it.copy(photoReview = review?.state()) }
    }

    /** The pool is short of the minimum and the gallery has nothing more to draw (decision D1). */
    private fun reportShort(pool: PoolUnderReview) {
        if (review !== pool) return
        localError = GameError.GalleryShort(pool.size, pool.wanted)
        _uiState.update { it.copy(error = localError) }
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
        noteShownPhoto(state.session)
        noteHostOffer(state.renewalOffered)
        gameLog.note(state.session)
        _uiState.value = idleState().copy(
            role = Role.HOST,
            pendingConnection = state.pendingConnections.firstOrNull(),
            session = state.session,
            currentRoundUri = state.currentRoundUri,
            // The host's clock is this phone's.
            roundEndsAtMs = state.session.takeIf { it.state == SessionState.IN_ROUND }?.currentRound?.deadlineAtMs,
            canStart = session.canStart(),
            error = localError ?: state.error?.let(GameError::Host),
            renewalOffer = renewalOffer(state.session),
            canOfferRenewal = state.canOfferRenewal,
            renewalOfferedToEveryone = state.renewalOffered
        )
    }

    private fun renderGuest(state: ClientSessionState) {
        bringPhotosBack(state.session)
        stopGalleryAnalysisOutsideTheLobby(state.session)
        noteShownPhoto(state.session)
        noteHostOffer(state.renewalOffered)
        gameLog.note(state.session)
        if (state.phase == ClientPhase.ENDED) {
            when (state.error) {
                ClientError.HostLost -> keepPhotosForAReturn()
                // The host no longer keeps the player's place, or the session is over.
                ClientError.GameInProgress, ClientError.HostEndedSession -> forgetKeptPhotos()
                else -> Unit
            }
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
            roundEndsAtMs = state.roundEndsAtMs,
            error = localError ?: state.error?.let(GameError::Guest),
            renewalOffer = renewalOffer(state.session)
        )
    }

    private fun endSession() {
        stopGalleryAnalysis()
        gameLog.ended()
        watchJob?.cancel()
        watchJob = null
        host?.close()
        guest?.leave()
        host = null
        guest = null
        review?.stop()
        review = null
        preparation = null
        photos = PlayerPhotos()
        hostOfferOpen = false
        hostOffered = false
        localError = null
        // The copies sent during the session go with it (PRIVACY.md), once nobody can come back to it.
        if (kept == null) preparer.clear()
    }

    /**
     * The connection to the host was lost: the player's photos stay on this phone for as long as the
     * host keeps their place, in case they come back.
     */
    private fun keepPhotosForAReturn() {
        val sessionId = _uiState.value.session?.id ?: return
        photos.leaveOutNotOffered()
        kept?.expiry?.cancel()
        kept = KeptPhotos(
            sessionId = sessionId,
            photos = photos,
            expiry = scope.launch {
                delay(DEFAULT_COME_BACK_MS)
                forgetKeptPhotos()
            }
        )
    }

    /** Nobody comes back to the lost game any more: its photos' copies go too (PRIVACY.md). */
    private fun forgetKeptPhotos() {
        val forgotten = kept ?: return
        kept = null
        preparer.clear()
        forgotten.expiry.cancel()
    }

    /** The host's first state tells whether this is the lost game: its photos are then offered again. */
    private fun bringPhotosBack(session: Session?) {
        val back = kept ?: return
        if (session == null) return
        if (session.id != back.sessionId) return forgetKeptPhotos()
        kept = null
        back.expiry.cancel()
        photos = back.photos
        guest?.addLocalMedia(photos.offered.toMap())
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
        galleryAnalysis = analysisProgress,
        photoReview = review?.state(),
        photoPreparation = preparation
    )

    /** The [photos] of the lost session [sessionId], until [expiry] forgets them. */
    private class KeptPhotos(val sessionId: String, val photos: PlayerPhotos, val expiry: Job)

    private companion object {
        /** A renewal is offered once the photos shown make 1 / this of the pool: a third (spec §4). */
        const val RENEWAL_DENOMINATOR = 3
    }
}

/** As many photos as [playerId] still needs to reach the session's minimum, or the default one. */
internal fun photosStillWanted(session: Session, playerId: String): Int {
    val imported = session.manifestSizes[playerId] ?: 0
    val target = (session.mode.importConstraint as? MinimumPhotosConstraint)?.minCount ?: DEFAULT_MIN_PHOTOS
    return target - imported
}
