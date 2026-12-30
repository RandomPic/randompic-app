package com.randompic.session

import com.randompic.model.Round
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.protocol.NetMessage
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.IncomingMediaFilter
import com.randompic.transport.PendingConnection
import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.TransportOperation
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the guest's session or last action failed. The UI words it; shared code holds no text. */
sealed interface ClientError {
    /** The host refused the connection. */
    data object ConnectionDeclined : ClientError

    /** The connection to the host was lost. The session is over. */
    data object HostLost : ClientError

    /** The host said goodbye. Its reason is text from another phone and is not shown. */
    data object HostEndedSession : ClientError

    /** The host refused this player's id: it is the host's own or already connected from another phone. */
    data object PlayerIdRejected : ClientError

    /**
     * Connected, but the host never sent its state: most likely another version of the app, whose
     * messages this one cannot read (issue #235).
     */
    data object HostSilent : ClientError

    /** A game is being played without this player: they can join once it is back in the lobby. */
    data object GameInProgress : ClientError

    data class Transport(val operation: TransportOperation) : ClientError
}

/** Where the guest is in the session, in the order the screens follow it. */
enum class ClientPhase {
    /** Not looking for a host, or back here after a refused or failed connection. */
    IDLE,
    DISCOVERING,

    /** A connection is requested: compare [ClientSessionState.pendingConnection]'s code, then wait for the host. */
    CONNECTING,

    /** Connected to the host. [ClientSessionState.session] arrives with the host's first snapshot. */
    JOINED,

    /** Left, or lost the host. A controller serves one session: make a new one to join again. */
    ENDED
}

/** Everything the guest's screens render. */
data class ClientSessionState(
    val localPlayerId: String,
    val phase: ClientPhase = ClientPhase.IDLE,
    val discoveredEndpoints: List<DiscoveredEndpoint> = emptyList(),
    /** The handshake waiting for this player to compare the 4-digit code and accept. */
    val pendingConnection: PendingConnection? = null,
    /** The session as the host last sent it, or null before the first snapshot and once ended. */
    val session: Session? = null,
    /**
     * When the current round ends by this phone's own clock, or null without a round or its timer.
     * [Round.deadlineAtMs] is by the host's clock, which may be minutes away (issue #237).
     */
    val roundEndsAtMs: Long? = null,
    /** Where this device can read the current round's photo, or null while it is still on its way. */
    val currentRoundUri: String? = null,
    val error: ClientError? = null,
    /** True once the host offered everyone new photos in this lobby. The next game ends the offer. */
    val renewalOffered: Boolean = false
) {
    /** True once the host has counted this player's vote for the current round. */
    val hasVoted: Boolean
        get() = session?.currentRound?.votes?.containsKey(localPlayerId) == true
}

/** How long a guest waits for the first state of the host it is connected to: it normally comes at once. */
const val DEFAULT_HOST_ANSWER_TIMEOUT_MS: Long = 10_000

/**
 * A guest's side of a session. The guest never computes the session: it renders the
 * [NetMessage.StateSnapshot]s the host sends, and sends the host its intentions (its photos'
 * manifest and its votes). It finds and joins a host, answers the host's requests for its photos,
 * and keeps the photos it receives until the session ends.
 *
 * The host knows the guest by its connection (audit S1) and sends it only its own view of the
 * session (S2): the owners of the others' photos and the others' votes stay hidden until the reveal.
 *
 * Ported from the client half of the prototype's `MainViewModel`. Deliberate differences are listed
 * in ADR 0004.
 *
 * [clock] gives this phone's wall-clock milliseconds, never compared with the host's (audit S3,
 * issue #237): a round starts when its opening reaches this phone, and the player's time when the
 * photo shows (decision D9). Under test it must follow the virtual time
 * of [scope], the same time as the fake transport.
 *
 * Not thread-safe: call it from the thread of [scope]'s dispatcher (the main thread in the apps).
 */
class ClientSessionController(
    private val transport: SessionTransport,
    private val scope: CoroutineScope,
    private val localPlayer: LocalPlayer,
    private val hostAnswerTimeoutMs: Long = DEFAULT_HOST_ANSWER_TIMEOUT_MS,
    private val clock: () -> Long
) : ClientSession {
    private val _state = MutableStateFlow(ClientSessionState(localPlayerId = localPlayer.id))
    override val state: StateFlow<ClientSessionState> = _state.asStateFlow()

    /** mediaId -> readable URI, for this player's photos and the ones received from the host. */
    private val mediaUris = mutableMapOf<String, String>()

    /** Photos imported before the connection, sent in one manifest right after the Hello. */
    private val unsentMediaIds = mutableListOf<String>()

    /** The endpoint asked to connect, then the host once connected. */
    private var targetEndpointId: String? = null
    @Volatile
    private var hostEndpointId: String? = null

    /** The round on this phone, and by [clock] when it came or opened, and when its photo came. */
    private var roundOnScreen: Round? = null
    private var roundCameAtMs = 0L
    private var photoCameAtMs: Long? = null

    private var eventsJob: Job? = null
    private var hostAnswerJob: Job? = null
    private var ended = false

    /** Starts handling the transport's events. Call once, before anything else. */
    override fun start() {
        check(eventsJob == null && !ended) { "start() is called once, before leave()" }
        eventsJob = scope.launch { transport.events.collect(::handleTransportEvent) }
        transport.setMediaFilter(HostsRoundPhoto())
    }

    /**
     * Audit S4: a guest takes only the current round's photo, and only from its host, who relays
     * every photo. The round is read from the host's messages as they come, on the transport's
     * thread: the photo often follows its round before [state] shows it.
     */
    private inner class HostsRoundPhoto : IncomingMediaFilter {
        @Volatile
        private var expectedMediaId: String? = null

        override fun accepts(endpointId: String, mediaId: String): Boolean =
            endpointId == hostEndpointId && mediaId == expectedMediaId

        override fun onMessage(endpointId: String, message: NetMessage) {
            if (endpointId == hostEndpointId && message is NetMessage.StateSnapshot) {
                expectedMediaId = message.session.currentRound?.mediaItemId
            }
        }
    }

    /**
     * Leaves the session: the host is told, so that it does not wait for this player to come back,
     * and every received photo is deleted. If the goodbye is lost with the connection, the host ends
     * its wait on its own.
     */
    override fun leave() {
        hostEndpointId?.let { transport.send(it, NetMessage.Bye(LEAVING)) }
        end(error = null)
    }

    // --- Finding a host ------------------------------------------------------------------------

    override fun startDiscovery() {
        if (_state.value.phase != ClientPhase.IDLE) return
        _state.update { it.copy(phase = ClientPhase.DISCOVERING, discoveredEndpoints = emptyList(), error = null) }
        transport.startDiscovery()
    }

    /** Stops the radio scan, which otherwise keeps running. */
    override fun cancelDiscovery() {
        if (_state.value.phase != ClientPhase.DISCOVERING) return
        transport.stopDiscovery()
        _state.update { it.copy(phase = ClientPhase.IDLE, discoveredEndpoints = emptyList()) }
    }

    /** Asks the host at [endpointId] to let this player in. Both then compare the 4-digit code. */
    override fun join(endpointId: String) {
        val phase = _state.value.phase
        if (phase != ClientPhase.DISCOVERING && phase != ClientPhase.IDLE) return
        transport.stopDiscovery()
        targetEndpointId = endpointId
        _state.update { it.copy(phase = ClientPhase.CONNECTING, error = null) }
        transport.requestConnection(endpointId, localPlayer.displayName)
    }

    /** Confirms the code shown on both phones. The host must accept on its side too. */
    override fun acceptConnection() {
        val pending = _state.value.pendingConnection ?: return
        _state.update { it.copy(pendingConnection = null) }
        transport.acceptConnection(pending.endpointId)
    }

    override fun rejectConnection() {
        val pending = _state.value.pendingConnection ?: return
        targetEndpointId = null
        _state.update { it.copy(pendingConnection = null, phase = ClientPhase.IDLE) }
        transport.rejectConnection(pending.endpointId)
    }

    // --- Playing -------------------------------------------------------------------------------

    /**
     * Offers this player's imported photos to the pick pool. [media] maps each media id to a URI
     * that [transport] can read, so the photo can be sent when the host asks for it. Photos
     * imported before the connection are announced once connected.
     */
    override fun addLocalMedia(media: Map<String, String>) {
        if (media.isEmpty() || ended) return
        mediaUris += media
        val host = hostEndpointId
        if (host == null) {
            unsentMediaIds += media.keys.filterNot { it in unsentMediaIds }
        } else {
            transport.send(host, NetMessage.Manifest(media.keys.toList()))
        }
        refreshCurrentRoundUri()
    }

    /** Sends this player's guess. Everyone votes, the owner of the round's photo included. */
    override fun submitVote(guessedOwnerId: String) {
        val state = _state.value
        val session = state.session ?: return
        val host = hostEndpointId ?: return
        if (session.state != SessionState.IN_ROUND || session.currentRound?.isOpen != true) return
        val shownAtMs = maxOf(roundCameAtMs, photoCameAtMs ?: roundCameAtMs)
        // Never negative, even if the phone's clock was set back meanwhile.
        transport.send(host, NetMessage.VoteCast(guessedOwnerId, (clock() - shownAtMs).coerceAtLeast(0)))
    }

    override fun dismissError() = _state.update { it.copy(error = null) }

    // --- Transport -----------------------------------------------------------------------------

    private fun handleTransportEvent(event: TransportEvent) {
        if (ended) return
        when (event) {
            is TransportEvent.EndpointFound -> _state.update { state ->
                if (state.discoveredEndpoints.any { it.endpointId == event.endpoint.endpointId }) state
                else state.copy(discoveredEndpoints = state.discoveredEndpoints + event.endpoint.withDisplayableName())
            }

            is TransportEvent.EndpointLost -> _state.update { state ->
                state.copy(discoveredEndpoints = state.discoveredEndpoints.filterNot { it.endpointId == event.endpointId })
            }

            is TransportEvent.ConnectionRequested -> if (event.pending.endpointId == targetEndpointId) {
                _state.update { it.copy(pendingConnection = event.pending.withDisplayableName()) }
            }

            is TransportEvent.Connected -> onConnected(event.endpointId)

            is TransportEvent.ConnectionRejected -> if (event.endpointId == targetEndpointId) {
                targetEndpointId = null
                _state.update {
                    it.copy(phase = ClientPhase.IDLE, pendingConnection = null, error = ClientError.ConnectionDeclined)
                }
            }

            is TransportEvent.Disconnected -> if (event.endpointId == hostEndpointId) end(ClientError.HostLost)

            is TransportEvent.MessageReceived -> if (event.endpointId == hostEndpointId) onHostMessage(event.message)

            is TransportEvent.MediaReceived -> {
                mediaUris[event.mediaId] = event.localUri
                refreshCurrentRoundUri()
                notePhoto()
            }

            is TransportEvent.Failure -> onFailure(event)
        }
    }

    private fun onConnected(endpointId: String) {
        if (endpointId != targetEndpointId) return
        hostEndpointId = endpointId
        _state.update { it.copy(phase = ClientPhase.JOINED, pendingConnection = null) }
        transport.send(endpointId, NetMessage.Hello(localPlayer.id, localPlayer.displayName, isHost = false))
        if (unsentMediaIds.isNotEmpty()) {
            transport.send(endpointId, NetMessage.Manifest(unsentMediaIds.toList()))
            unsentMediaIds.clear()
        }
        hostAnswerJob = scope.launch {
            delay(hostAnswerTimeoutMs)
            end(ClientError.HostSilent)
        }
    }

    private fun onHostMessage(message: NetMessage) {
        when (message) {
            // As in the prototype: a host claiming this player's own id is refused.
            is NetMessage.Hello -> if (message.playerId == localPlayer.id) {
                hostEndpointId?.let { transport.send(it, NetMessage.Bye(HostSessionController.INVALID_PLAYER_ID)) }
            }

            is NetMessage.StateSnapshot -> {
                hostAnswerJob?.cancel()
                noteRound(message.session.currentRound)
                _state.update {
                    it.copy(
                        session = message.session,
                        roundEndsAtMs = roundEndsAtMs(message.session),
                        renewalOffered = it.renewalOffered && message.session.state == SessionState.LOBBY
                    )
                }
                refreshCurrentRoundUri()
                notePhoto()
            }

            is NetMessage.ModeChanged -> _state.update { state ->
                state.copy(session = state.session?.copy(mode = message.mode))
            }

            is NetMessage.RequestMedia -> {
                val session = _state.value.session ?: return
                if (session.currentRound?.mediaItemId != message.mediaId) return
                val uri = mediaUris[message.mediaId] ?: return
                hostEndpointId?.let { transport.sendMedia(listOf(it), message.mediaId, uri) }
            }

            is NetMessage.RenewalOffered -> _state.update {
                it.copy(renewalOffered = it.renewalOffered || it.session?.state == SessionState.LOBBY)
            }

            is NetMessage.Bye -> end(
                when (message.reason) {
                    HostSessionController.INVALID_PLAYER_ID -> ClientError.PlayerIdRejected
                    HostSessionController.GAME_IN_PROGRESS -> ClientError.GameInProgress
                    else -> ClientError.HostEndedSession
                }
            )

            // Only guests send these; headers stay inside the transport.
            is NetMessage.Manifest, is NetMessage.VoteCast, is NetMessage.PhotoReady, is NetMessage.MediaHeader -> Unit
        }
    }

    /**
     * Starts this phone's own count when a round comes, and again when it opens; the votes that
     * follow do not restart it.
     */
    private fun noteRound(round: Round?) {
        val known = roundOnScreen
        if (round == null || known?.mediaItemId != round.mediaItemId) photoCameAtMs = null
        if (round == null || known?.mediaItemId != round.mediaItemId || known.startedAt != round.startedAt) roundCameAtMs = clock()
        roundOnScreen = round
    }

    /** Tells the host, once a round, that its photo is here: this player's own, or the one received. */
    private fun notePhoto() {
        val state = _state.value
        if (state.session?.state != SessionState.IN_ROUND || state.currentRoundUri == null || photoCameAtMs != null) return
        val mediaId = state.session.currentRound?.mediaItemId ?: return
        photoCameAtMs = clock()
        hostEndpointId?.let { transport.send(it, NetMessage.PhotoReady(mediaId)) }
    }

    /** The host's deadline less its start is how long the round lasts, whatever its clock says. */
    private fun roundEndsAtMs(session: Session): Long? {
        val round = session.currentRound ?: return null
        val deadline = round.deadlineAtMs ?: return null
        return if (session.state == SessionState.IN_ROUND) roundCameAtMs + (deadline - round.startedAt) else null
    }

    private fun onFailure(event: TransportEvent.Failure) {
        val handshakeFailed = _state.value.phase == ClientPhase.CONNECTING &&
            event.endpointId == targetEndpointId &&
            event.operation in HANDSHAKE_OPERATIONS
        if (handshakeFailed) targetEndpointId = null
        _state.update { state ->
            state.copy(
                phase = if (handshakeFailed) ClientPhase.IDLE else state.phase,
                pendingConnection = if (handshakeFailed) null else state.pendingConnection,
                error = ClientError.Transport(event.operation)
            )
        }
    }

    /** Leaves for good: the radio is released and every received photo is deleted. */
    private fun end(error: ClientError?) {
        if (ended) return
        ended = true
        eventsJob?.cancel()
        hostAnswerJob?.cancel()
        transport.stopDiscovery()
        transport.disconnect()
        transport.clearReceivedMedia()
        mediaUris.clear()
        unsentMediaIds.clear()
        targetEndpointId = null
        hostEndpointId = null
        _state.value = ClientSessionState(localPlayerId = localPlayer.id, phase = ClientPhase.ENDED, error = error)
    }

    /**
     * Derives the displayed photo from the current round every time, so the previous round's
     * photo never stays on screen while the new one is on its way.
     */
    private fun refreshCurrentRoundUri() = _state.update { state ->
        state.copy(currentRoundUri = state.session?.currentRound?.mediaItemId?.let { mediaUris[it] })
    }

    private companion object {
        /** Tells the host that this player leaves for good. */
        const val LEAVING = "Leaving"

        val HANDSHAKE_OPERATIONS = setOf(
            TransportOperation.REQUEST_CONNECTION,
            TransportOperation.ACCEPT_CONNECTION,
            TransportOperation.CONNECT
        )
    }
}
