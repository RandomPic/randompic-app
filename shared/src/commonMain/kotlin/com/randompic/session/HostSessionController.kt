package com.randompic.session

import com.randompic.diagnostics.DiagnosticLog
import com.randompic.game.GameEngine
import com.randompic.game.GameEvent
import com.randompic.game.GameModePresets
import com.randompic.model.GameMode
import com.randompic.model.Player
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.distinctDisplayName
import com.randompic.protocol.NetMessage
import com.randompic.transport.IncomingMediaFilter
import com.randompic.transport.PendingConnection
import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.TransportOperation
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The player using this device, as the app stores it. */
data class LocalPlayer(
    val id: String,
    val displayName: String
)

/** Why the host's last action or the transport failed. The UI words it; shared code holds no text. */
sealed interface HostError {
    /** [HostSessionController.startGame] needs the host and at least one guest. */
    data object NotEnoughPlayers : HostError

    /**
     * The mode's import constraint is not met, or nobody has imported a photo. [playerNames] are
     * the players who must import more, in lobby order, so the message can name them (spec §4).
     */
    data class NotEnoughPhotos(val playerNames: List<String>) : HostError

    data class Transport(val operation: TransportOperation) : HostError
}

/** Everything the host's screens render. */
data class HostSessionState(
    val session: Session,
    /** Guests waiting for the host to compare the 4-digit code and accept, in arrival order. */
    val pendingConnections: List<PendingConnection> = emptyList(),
    /** Where this device can read the current round's photo, or null while it is still on its way. */
    val currentRoundUri: String? = null,
    val error: HostError? = null,
    /** True in the lobby after a game, until the host offers everyone new photos (spec §4). */
    val canOfferRenewal: Boolean = false,
    /** True once the host offered everyone new photos in this lobby. The next game ends the offer. */
    val renewalOffered: Boolean = false
)

/**
 * How long the apps leave a round's result on screen before the next photo: a few seconds for
 * the room to react (spec §1). To be tuned after the first real games (issues #107, #108).
 */
const val DEFAULT_REVEAL_HOLD_MS: Long = 5_000

/**
 * How long the host waits for a round's photo from its owner's phone before skipping the round
 * (spec §8). A prepared photo is a few hundred kilobytes; half the shortest beta round leaves
 * room for a slow link without keeping the room on a blank screen.
 */
const val DEFAULT_PHOTO_ARRIVAL_TIMEOUT_MS: Long = 15_000

/**
 * How long a round waits for its photo to reach every phone, once the host has it (decision D9): the
 * host passes a few hundred kilobytes on to seven phones at most. Past that, the round opens for
 * everyone, and a phone still without the photo gets it as soon as it can.
 */
const val DEFAULT_PHOTO_SPREAD_TIMEOUT_MS: Long = 8_000

/**
 * How much less than the host a voting phone may measure: the time the round's opening takes to reach
 * it and the vote to come back. Beyond that, the vote claims a speed its player did not have (audit S3).
 */
const val VOTE_TRAVEL_MS: Long = 2_000

/**
 * How long a player whose connection dropped during a game keeps their place (spec §8, issue #236):
 * enough to see the message, look for the host again and compare the code.
 */
const val DEFAULT_COME_BACK_MS: Long = 120_000

/**
 * The host's side of a session: the only device that runs the [GameEngine]. It advertises, lets
 * the host accept guests, binds each connection to a player through [NetMessage.Hello], applies
 * guests' manifests and votes to the engine, broadcasts every new state, relays each round's photo
 * to everyone and fires the round timer.
 *
 * Each guest's identity is the player its connection was bound to by its first Hello (audit S1):
 * nothing else a guest sends names its sender, and a connection that has not said Hello is ignored.
 *
 * Each guest receives only its own view of the session ([viewFor], audit S2): nobody learns whose
 * photo is on screen, or how the others voted, before the reveal.
 *
 * A round opens once its photo is on every phone, or after [photoSpreadTimeoutMs] (decision D9): the
 * photo then shows everywhere at once, and the time runs. Each phone measures its own player's time,
 * and the host keeps it within what it measured itself (audit S3).
 *
 * Ported from the prototype's `MainViewModel`.
 *
 * [clock] gives wall-clock milliseconds: it stamps each round's start and deadline, which clients
 * compare with their own clock, and arms the round timer. Under test it must be the virtual time
 * of [scope], the same time as the fake transport.
 *
 * [revealHoldMs] is how long a round's result stays on screen before the next photo comes up on
 * its own (spec §1, issue #108); [nextRound] still moves on sooner. Null turns the automatic
 * move off: the game then waits for [nextRound].
 *
 * [photoArrivalTimeoutMs] is how long the host waits for a guest's photo once its round has
 * started. A photo still missing then, or whose transfer from its owner failed, has its round
 * skipped and logged (spec §8), instead of a round played on a blank screen.
 *
 * A player whose connection drops during a game has [comeBackMs] to come back under the same id
 * (spec §8, issue #236): the game goes on without waiting for them, and they find their place, their
 * score and the round on screen again. Only the players of a running game are let in.
 *
 * Not thread-safe: call it from the thread of [scope]'s dispatcher (the main thread in the apps).
 */
class HostSessionController(
    private val transport: SessionTransport,
    private val scope: CoroutineScope,
    private val localPlayer: LocalPlayer,
    private val clock: () -> Long,
    random: Random = Random.Default,
    diagnostics: DiagnosticLog = DiagnosticLog.NoOp,
    mode: GameMode = GameModePresets.Competitive,
    private val revealHoldMs: Long? = null,
    private val photoArrivalTimeoutMs: Long = DEFAULT_PHOTO_ARRIVAL_TIMEOUT_MS,
    private val photoSpreadTimeoutMs: Long = DEFAULT_PHOTO_SPREAD_TIMEOUT_MS,
    private val comeBackMs: Long = DEFAULT_COME_BACK_MS
) : HostSession {
    init {
        require(revealHoldMs == null || revealHoldMs >= 0) { "revealHoldMs must not be negative: $revealHoldMs" }
        require(photoArrivalTimeoutMs > 0) { "photoArrivalTimeoutMs must be positive: $photoArrivalTimeoutMs" }
        require(photoSpreadTimeoutMs > 0) { "photoSpreadTimeoutMs must be positive: $photoSpreadTimeoutMs" }
        require(comeBackMs > 0) { "comeBackMs must be positive: $comeBackMs" }
    }

    private val engine = GameEngine(random, clock, diagnostics)

    private val _state = MutableStateFlow(
        HostSessionState(
            session = Session(
                id = newSessionId(random),
                hostId = localPlayer.id,
                mode = mode,
                players = listOf(
                    Player(
                        id = localPlayer.id,
                        displayName = localPlayer.displayName,
                        deviceEndpointId = LOCAL_ENDPOINT,
                        isHost = true
                    )
                ),
                state = SessionState.LOBBY
            )
        )
    )
    override val state: StateFlow<HostSessionState> = _state.asStateFlow()

    /** mediaId -> readable URI, for the host's own photos and the ones received from guests. */
    private val mediaUris = mutableMapOf<String, String>()
    private val endpointToPlayer = mutableMapOf<String, String>()
    private val playerToEndpoint = mutableMapOf<String, String>()

    /** playerId -> the name the player asked for and the one the room sees, kept if they come back. */
    private val namesGiven = mutableMapOf<String, Pair<String, String>>()

    /**
     * playerId -> when this guest's phone said it has the current round's photo. Kept out of the
     * session: the first phone to have it is its owner's (audit S2).
     */
    private val photoReadyAtMs = mutableMapOf<String, Long>()

    private var eventsJob: Job? = null
    private var roundTimerJob: Job? = null
    private var revealTimerJob: Job? = null
    private var photoTimerJob: Job? = null
    private var openingTimerJob: Job? = null

    /** playerId -> the wait for a player who dropped, until they lose their place. */
    private val comeBackJobs = mutableMapOf<String, Job>()
    private var closed = false

    /** Starts advertising under the host's name and handling the transport's events. Call once. */
    override fun start() {
        check(eventsJob == null && !closed) { "start() is called once, before close()" }
        eventsJob = scope.launch { transport.events.collect(::handleTransportEvent) }
        transport.setMediaFilter(IncomingMediaFilter(::acceptsMedia))
        transport.startAdvertising(localPlayer.displayName)
    }

    /** Ends the session for everyone: guests are dropped and every received photo is deleted. */
    override fun close() {
        if (closed) return
        closed = true
        roundTimerJob?.cancel()
        revealTimerJob?.cancel()
        photoTimerJob?.cancel()
        openingTimerJob?.cancel()
        comeBackJobs.values.forEach { it.cancel() }
        comeBackJobs.clear()
        eventsJob?.cancel()
        transport.stopAdvertising()
        transport.disconnect()
        transport.clearReceivedMedia()
        mediaUris.clear()
        endpointToPlayer.clear()
        playerToEndpoint.clear()
        _state.update { it.copy(pendingConnections = emptyList(), currentRoundUri = null) }
    }

    // --- Lobby ---------------------------------------------------------------------------------

    /** Lets in the guest whose code the host has checked. The guest must accept on their side too. */
    override fun acceptConnection(endpointId: String) {
        if (!removePending(endpointId)) return
        transport.acceptConnection(endpointId)
    }

    override fun rejectConnection(endpointId: String) {
        if (!removePending(endpointId)) return
        transport.rejectConnection(endpointId)
    }

    /**
     * Adds the host's own imported photos to the pick pool. [media] maps each media id to a URI
     * that [transport] can read, so the photo can be sent when its round comes.
     */
    override fun addLocalMedia(media: Map<String, String>) {
        if (media.isEmpty()) return
        mediaUris += media
        applyEvent(GameEvent.ManifestReceived(localPlayer.id, media.keys.toList()))
    }

    override fun changeMode(mode: GameMode) = applyEvent(GameEvent.ModeChanged(mode))

    override fun changeMinimumPhotos(minCount: Int) = applyEvent(GameEvent.MinimumPhotosChanged(minCount))

    override fun changeRounds(totalRounds: Int) = applyEvent(GameEvent.RoundsChanged(totalRounds))

    /** True when [startGame] would start the game, for enabling its button. */
    override fun canStart(): Boolean {
        val session = _state.value.session
        return session.players.size >= MIN_PLAYERS && engine.canStart(session)
    }

    override fun startGame() {
        val session = _state.value.session
        val error = when {
            session.players.size < MIN_PLAYERS -> HostError.NotEnoughPlayers
            !engine.canStart(session) ->
                HostError.NotEnoughPhotos(engine.playersShortOfPhotos(session).map { it.displayName })
            else -> null
        }
        if (error != null) return _state.update { it.copy(error = error) }
        applyEvent(GameEvent.StartSession)
    }

    // --- Game ----------------------------------------------------------------------------------

    /** The host's own vote. Everyone votes, the owner of the round's photo included. */
    override fun submitVote(guessedOwnerId: String) {
        val session = _state.value.session
        val round = session.currentRound ?: return
        if (session.state != SessionState.IN_ROUND) return
        val elapsedMs = (clock() - round.startedAt).coerceAtLeast(0)
        applyEvent(GameEvent.VoteSubmitted(localPlayer.id, guessedOwnerId, elapsedMs))
    }

    override fun nextRound() = applyEvent(GameEvent.NextRound)

    override fun returnToLobby() = applyEvent(GameEvent.ReturnToLobby)

    override fun endGame() = applyEvent(GameEvent.EndGame)

    override fun offerRenewal() {
        if (closed || !_state.value.canOfferRenewal) return
        _state.update { it.copy(canOfferRenewal = false, renewalOffered = true) }
        sendToGuests { NetMessage.RenewalOffered }
    }

    override fun dismissError() = _state.update { it.copy(error = null) }

    // --- Reduction -----------------------------------------------------------------------------

    /** The only place the session changes: reduce, broadcast, send the round's photo, arm the timer. */
    private fun applyEvent(event: GameEvent) {
        if (closed) return
        val current = _state.value.session
        val next = engine.reduce(current, event)
        if (next == current) return

        val newMediaId = next.currentRound?.mediaItemId?.takeIf { it != current.currentRound?.mediaItemId }
        if (newMediaId != null) {
            photoReadyAtMs.clear()
            openingTimerJob?.cancel()
        }
        _state.update { it.movedTo(next) }
        sendToGuests { playerId -> NetMessage.StateSnapshot(next.viewFor(playerId)) }

        if (newMediaId != null) {
            distributeRoundMedia(next, newMediaId)
            schedulePhotoTimer(newMediaId)
        }
        // A phone right here may have answered already, and opened the round: follow the session as it is.
        val now = _state.value.session
        scheduleRoundTimer(now)
        scheduleRevealTimer(now)
        refreshCurrentRoundUri()
        openRoundOncePhotoIsEverywhere()
    }

    /**
     * Opens the round when this phone and every player still there have its photo, or
     * [photoSpreadTimeoutMs] after this phone got it (decision D9). Until this phone has it,
     * [schedulePhotoTimer] bounds the wait.
     */
    private fun openRoundOncePhotoIsEverywhere() {
        val session = _state.value.session
        val round = session.currentRound ?: return
        if (session.state != SessionState.IN_ROUND || round.isOpen || mediaUris[round.mediaItemId] == null) return
        val stillWaiting = session.players.any {
            it.id != localPlayer.id && it.id !in session.awayPlayerIds && it.id !in photoReadyAtMs
        }
        if (!stillWaiting) {
            openingTimerJob?.cancel()
            return applyEvent(GameEvent.OpenRound)
        }
        if (openingTimerJob?.isActive == true) return
        openingTimerJob = scope.launch {
            delay(photoSpreadTimeoutMs)
            if (_state.value.session.currentRound?.mediaItemId == round.mediaItemId) applyEvent(GameEvent.OpenRound)
        }
    }

    /**
     * The time a guest's vote took, as [claimedMs] by their phone but kept within what this phone
     * measured (audit S3): no longer than since the round opened, and shorter than since their photo
     * showed only by what the messages take to travel. A photo that came after the opening shows on arrival.
     */
    private fun plausibleVoteTime(playerId: String, claimedMs: Long): Long {
        val openedAt = _state.value.session.currentRound?.startedAt ?: return claimedMs
        val shownAt = maxOf(openedAt, photoReadyAtMs[playerId] ?: openedAt)
        val longest = (clock() - openedAt).coerceAtLeast(0)
        val shortest = (clock() - shownAt - VOTE_TRAVEL_MS).coerceIn(0, longest)
        return claimedMs.coerceIn(shortest, longest)
    }

    /** Coming back to the lobby lets the host offer a renewal; leaving it ends the offer (spec §4). */
    private fun HostSessionState.movedTo(next: Session): HostSessionState = when {
        next.state != SessionState.LOBBY -> copy(session = next, canOfferRenewal = false, renewalOffered = false)
        session.state != SessionState.LOBBY -> copy(session = next, canOfferRenewal = true)
        else -> copy(session = next)
    }

    /**
     * Sends each guest the [message] made for their player id, such as their own view of the session
     * (audit S2). A connection that has not said Hello is nobody and gets nothing.
     */
    private fun sendToGuests(message: (playerId: String) -> NetMessage) {
        for (endpointId in transport.connectedEndpoints.value) {
            val playerId = endpointToPlayer[endpointId] ?: continue
            transport.send(endpointId, message(playerId))
        }
    }

    /** The connections of players: photos go to nobody else. */
    private fun playerEndpoints() = transport.connectedEndpoints.value.filter { it in endpointToPlayer }

    /** Makes sure every device gets the round's photo: sent if the host has it, else pulled from its owner. */
    private fun distributeRoundMedia(session: Session, mediaId: String) {
        val ownerId = session.mediaOwners[mediaId] ?: return
        val endpoints = playerEndpoints()
        val uri = mediaUris[mediaId]
        when {
            ownerId == localPlayer.id -> if (uri != null) transport.sendMedia(endpoints, mediaId, uri)
            uri != null -> transport.sendMedia(endpoints.filter { it != playerToEndpoint[ownerId] }, mediaId, uri)
            // Relayed to the others once it lands, by onMediaReceived.
            else -> playerToEndpoint[ownerId]?.let { transport.send(it, NetMessage.RequestMedia(mediaId)) }
        }
    }

    /** Forces the reveal at the round's deadline, so a silent or vanished player cannot stall it. */
    private fun scheduleRoundTimer(session: Session) {
        roundTimerJob?.cancel()
        if (session.state != SessionState.IN_ROUND) return
        val round = session.currentRound ?: return
        val deadline = round.deadlineAtMs ?: return
        roundTimerJob = scope.launch {
            val remaining = deadline - clock()
            if (remaining > 0) delay(remaining)
            if (_state.value.session.currentRound?.mediaItemId == round.mediaItemId) {
                applyEvent(GameEvent.TimeExpired)
            }
        }
    }

    /** Skips the round on [mediaId] if the host still lacks its photo after [photoArrivalTimeoutMs]. */
    private fun schedulePhotoTimer(mediaId: String) {
        photoTimerJob?.cancel()
        if (mediaUris[mediaId] != null) return
        photoTimerJob = scope.launch {
            delay(photoArrivalTimeoutMs)
            if (mediaUris[mediaId] == null) applyEvent(GameEvent.MediaUnavailable(mediaId))
        }
    }

    /** Moves on to the next photo once the result has been on screen for [revealHoldMs]. */
    private fun scheduleRevealTimer(session: Session) {
        if (session.state == SessionState.REVEAL && revealTimerJob?.isActive == true) return
        revealTimerJob?.cancel()
        val holdMs = revealHoldMs ?: return
        if (session.state != SessionState.REVEAL) return
        val roundNumber = session.roundNumber
        revealTimerJob = scope.launch {
            delay(holdMs)
            val now = _state.value.session
            if (now.state == SessionState.REVEAL && now.roundNumber == roundNumber) {
                applyEvent(GameEvent.NextRound)
            }
        }
    }

    private fun refreshCurrentRoundUri() = _state.update { state ->
        state.copy(currentRoundUri = state.session.currentRound?.mediaItemId?.let { mediaUris[it] })
    }

    // --- Transport -----------------------------------------------------------------------------

    private fun handleTransportEvent(event: TransportEvent) {
        when (event) {
            is TransportEvent.ConnectionRequested -> _state.update { state ->
                state.copy(
                    pendingConnections = state.pendingConnections
                        .filterNot { it.endpointId == event.pending.endpointId } + event.pending.withDisplayableName()
                )
            }

            is TransportEvent.Connected ->
                transport.send(event.endpointId, NetMessage.Hello(localPlayer.id, localPlayer.displayName, isHost = true))

            is TransportEvent.ConnectionRejected -> removePending(event.endpointId)

            is TransportEvent.Disconnected -> onDisconnected(event.endpointId)

            is TransportEvent.MessageReceived -> onMessage(event.endpointId, event.message)

            is TransportEvent.MediaReceived -> onMediaReceived(event.endpointId, event.mediaId, event.localUri)

            is TransportEvent.Failure -> {
                // A guest who gave up or walked away mid-handshake no longer waits for an answer.
                if (event.operation == TransportOperation.CONNECT) event.endpointId?.let(::removePending)
                _state.update { it.copy(error = HostError.Transport(event.operation)) }
                if (event.operation == TransportOperation.RECEIVE_MEDIA) onPhotoLost(event.endpointId, event.mediaId)
            }

            // Discovery is the client's business.
            is TransportEvent.EndpointFound, is TransportEvent.EndpointLost -> Unit
        }
    }

    private fun onDisconnected(endpointId: String) {
        removePending(endpointId)
        val playerId = endpointToPlayer.remove(endpointId) ?: return
        playerToEndpoint.remove(playerId)
        photoReadyAtMs.remove(playerId)
        val session = _state.value.session
        val roundPhoto = session.currentRound?.mediaItemId
        applyEvent(GameEvent.PlayerAway(playerId, roundPhotoLost = roundPhoto != null && mediaUris[roundPhoto] == null))
        if (session.state != SessionState.LOBBY) waitForComeBack(playerId)
    }

    /** A player who dropped loses their place after [comeBackMs], except on the final scores. */
    private fun waitForComeBack(playerId: String) {
        comeBackJobs.remove(playerId)?.cancel()
        comeBackJobs[playerId] = scope.launch {
            delay(comeBackMs)
            comeBackJobs.remove(playerId)
            if (_state.value.session.state != SessionState.ENDED) applyEvent(GameEvent.PlayerLeft(playerId))
        }
    }

    /** The guest says goodbye: unlike one whose connection dropped, they are not waited for. */
    private fun onLeft(endpointId: String, playerId: String) {
        endpointToPlayer.remove(endpointId)
        playerToEndpoint.remove(playerId)
        applyEvent(GameEvent.PlayerLeft(playerId))
    }

    private fun onMessage(endpointId: String, message: NetMessage) {
        if (message is NetMessage.Hello) return onHello(endpointId, message)
        // Audit S1: the sender is the player bound to this connection, never a name in the message.
        // Until its Hello is accepted, a connection is nobody and what it sends is dropped.
        val playerId = endpointToPlayer[endpointId] ?: return
        when (message) {
            is NetMessage.Manifest -> applyEvent(GameEvent.ManifestReceived(playerId, message.mediaIds))

            is NetMessage.VoteCast ->
                applyEvent(
                    GameEvent.VoteSubmitted(playerId, message.guessedOwnerId, plausibleVoteTime(playerId, message.elapsedMs))
                )

            is NetMessage.PhotoReady -> {
                val session = _state.value.session
                if (session.state == SessionState.IN_ROUND && session.currentRound?.mediaItemId == message.mediaId) {
                    if (playerId !in photoReadyAtMs) photoReadyAtMs[playerId] = clock()
                    openRoundOncePhotoIsEverywhere()
                }
            }

            is NetMessage.RequestMedia -> {
                val session = _state.value.session
                val fromPlayer = session.players.any { it.id == playerId }
                if (fromPlayer && session.currentRound?.mediaItemId == message.mediaId) {
                    mediaUris[message.mediaId]?.let { transport.sendMedia(listOf(endpointId), message.mediaId, it) }
                }
            }

            is NetMessage.Bye -> onLeft(endpointId, playerId)

            // Only the host sends these; a guest's copy is ignored. Headers stay inside the transport.
            is NetMessage.Hello, is NetMessage.StateSnapshot, is NetMessage.ModeChanged,
            is NetMessage.MediaHeader, is NetMessage.RenewalOffered -> Unit
        }
    }

    private fun onHello(endpointId: String, hello: NetMessage.Hello) {
        // A connection is bound once: a second Hello cannot turn it into another player.
        if (endpointId in endpointToPlayer) return
        val boundEndpoint = playerToEndpoint[hello.playerId]
        if (hello.playerId == localPlayer.id || (boundEndpoint != null && boundEndpoint != endpointId)) {
            transport.send(endpointId, NetMessage.Bye(INVALID_PLAYER_ID))
            return
        }
        val session = _state.value.session
        if (session.state != SessionState.LOBBY && session.players.none { it.id == hello.playerId }) {
            transport.send(endpointId, NetMessage.Bye(GAME_IN_PROGRESS))
            return
        }
        comeBackJobs.remove(hello.playerId)?.cancel()
        endpointToPlayer[endpointId] = hello.playerId
        playerToEndpoint[hello.playerId] = endpointId
        applyEvent(
            GameEvent.PlayerJoined(
                Player(
                    id = hello.playerId,
                    displayName = nameFor(hello.playerId, displayableName(hello.displayName)),
                    deviceEndpointId = endpointId,
                    isHost = false
                )
            )
        )
        // Someone back in the middle of a round needs its photo, unless it is theirs.
        val round = session.currentRound ?: return
        val uri = mediaUris[round.mediaItemId] ?: return
        if (session.mediaOwners[round.mediaItemId] != hello.playerId) {
            transport.sendMedia(listOf(endpointId), round.mediaItemId, uri)
        }
    }

    /**
     * The name the room sees for [playerId]: the one they [asked] for, told apart from the other
     * players' (issue #239). The host decides, so every phone shows the same. Someone who comes back
     * keeps theirs, unless another player took it meanwhile.
     */
    private fun nameFor(playerId: String, asked: String): String {
        val others = _state.value.session.players.filter { it.id != playerId }.map { it.displayName }
        val before = namesGiven[playerId]?.takeIf { it.first == asked }?.second
        return distinctDisplayName(before ?: asked, others).also { namesGiven[playerId] = asked to it }
    }

    private fun onMediaReceived(fromEndpointId: String, mediaId: String, localUri: String) {
        mediaUris[mediaId] = localUri
        // The host is the only device connected to everyone, so it passes a guest's photo on.
        val others = playerEndpoints().filter { it != fromEndpointId }
        if (others.isNotEmpty()) transport.sendMedia(others, mediaId, localUri)
        refreshCurrentRoundUri()
        openRoundOncePhotoIsEverywhere()
    }

    /**
     * The round's photo failed on its way from its owner's phone, refused or broken off: it will
     * not come, so the round is skipped now rather than at [photoArrivalTimeoutMs]. A failure on a
     * file sent by anyone else changes nothing, or a guest could skip others' photos at will.
     *
     * Decided [PHOTO_LOST_GRACE_MS] later: a transfer broken by a lost connection comes with that
     * disconnection, which skips the round as its owner leaves. Skipping first would send the new
     * round to a connection already gone.
     */
    private fun onPhotoLost(endpointId: String?, mediaId: String?) {
        if (endpointId == null || mediaId == null) return
        scope.launch {
            delay(PHOTO_LOST_GRACE_MS)
            if (mediaUris[mediaId] != null) return@launch
            val session = _state.value.session
            if (session.currentRound?.mediaItemId != mediaId) return@launch
            val ownerId = session.mediaOwners[mediaId] ?: return@launch
            if (playerToEndpoint[ownerId] != endpointId) return@launch
            if (endpointId !in transport.connectedEndpoints.value) return@launch
            applyEvent(GameEvent.MediaUnavailable(mediaId))
        }
    }

    /**
     * Audit S4: the host takes a file only if it is the current round's photo and comes from the
     * device of the player who owns it. Reads only [state], so any thread may call it.
     */
    private fun acceptsMedia(endpointId: String, mediaId: String): Boolean {
        val session = _state.value.session
        if (session.currentRound?.mediaItemId != mediaId) return false
        val ownerId = session.mediaOwners[mediaId] ?: return false
        return session.players.any { it.id == ownerId && it.deviceEndpointId == endpointId }
    }

    /** True if [endpointId] was waiting for the host's answer. */
    private fun removePending(endpointId: String): Boolean {
        var removed = false
        _state.update { state ->
            val remaining = state.pendingConnections.filterNot { it.endpointId == endpointId }
            removed = remaining.size != state.pendingConnections.size
            state.copy(pendingConnections = remaining)
        }
        return removed
    }

    internal companion object {
        /** The host's own [Player.deviceEndpointId]: it is not reached through the transport. */
        const val LOCAL_ENDPOINT = "local"
        const val MIN_PLAYERS = 2

        /** How long a failed photo transfer waits for the disconnection that may come with it. */
        const val PHOTO_LOST_GRACE_MS = 1_000L

        /** Sent to a guest whose Hello claims the host's id or a player already connected elsewhere. */
        const val INVALID_PLAYER_ID = "Invalid player ID"

        /** Sent to someone who is not a player of the game being played: they can join in the lobby. */
        const val GAME_IN_PROGRESS = "Game in progress"

        @OptIn(ExperimentalStdlibApi::class)
        private fun newSessionId(random: Random): String = random.nextBytes(16).toHexString()
    }
}
