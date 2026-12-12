package com.randompic.transport.probe

import com.randompic.protocol.NetMessage
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.IncomingMediaFilter
import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.TransportOperation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The network test of the debug builds (issue #156), for checkpoint 2: two phones connect over
 * one [SessionTransport] (Nearby or the local TCP transport, decision D2), show their verification
 * code, and time the transfer of a test photo in each direction.
 *
 * Connections are accepted without asking: the screen shows the code of each side, and the
 * tester compares them. Only the ids and messages of the game protocol travel: the receiver of a
 * test photo answers with a [NetMessage.Manifest] that names it, and the sender's timer stops
 * there (one photo plus one short message).
 *
 * Not thread-safe: call it from the thread of [scope]'s dispatcher (the main thread of the app).
 */
class NetworkProbe(
    private val transport: SessionTransport,
    private val scope: CoroutineScope,
    private val clock: () -> Long
) {
    enum class Role { HOST, GUEST }

    data class Peer(
        val endpointId: String,
        val name: String,
        val code: String,
        /** From the request (guest) or the incoming request (host) to the connection; null until connected. */
        val connectedAfterMs: Long? = null
    )

    /** A test photo this phone sent; [elapsedMs] is null until the peer confirms it. */
    data class Transfer(val mediaId: String, val bytes: Long, val startedAt: Long, val elapsedMs: Long? = null) {
        /** Bytes per second, once confirmed. */
        val bytesPerSecond: Long? get() = elapsedMs?.let { bytes * 1000 / maxOf(it, 1) }
    }

    data class State(
        val role: Role? = null,
        val found: List<DiscoveredEndpoint> = emptyList(),
        val peer: Peer? = null,
        val sent: List<Transfer> = emptyList(),
        val receivedPhotos: Int = 0,
        val log: List<String> = emptyList()
    )

    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()

    private var collecting: Job? = null
    private var displayName = ""
    private var requestedAt: Long? = null
    private var nextPhoto = 1

    /** Publishes this phone as [name] and accepts the first guest. */
    fun host(name: String) {
        start(Role.HOST, name)
        transport.startAdvertising(name)
        log("hosting as $name")
    }

    /** Looks for hosts; [connect] joins one of [State.found]. */
    fun join(name: String) {
        start(Role.GUEST, name)
        transport.startDiscovery()
        log("looking for hosts")
    }

    fun connect(endpointId: String) {
        requestedAt = clock()
        transport.requestConnection(endpointId, displayName)
        log("connecting to $endpointId")
    }

    /** Sends the photo at [uri], of [bytes] bytes, to the connected peer, and starts its timer. */
    fun sendTestPhoto(uri: String, bytes: Long) {
        val peer = state.value.peer?.takeIf { it.connectedAfterMs != null } ?: return log("no peer to send to")
        val transfer = Transfer("$PHOTO_PREFIX${nextPhoto++}", bytes, clock())
        mutableState.update { it.copy(sent = it.sent + transfer) }
        transport.sendMedia(listOf(peer.endpointId), transfer.mediaId, uri)
        log("sending ${transfer.mediaId} (${bytes / 1000} kB)")
    }

    /** Leaves, and deletes the photos received. The probe can start again. */
    fun stop() {
        collecting?.cancel()
        collecting = null
        transport.disconnect()
        transport.clearReceivedMedia()
        mutableState.value = State()
    }

    private fun start(role: Role, name: String) {
        if (collecting != null) stop()
        displayName = name
        requestedAt = null
        mutableState.value = State(role = role)
        transport.setMediaFilter(IncomingMediaFilter.AcceptAll)
        collecting = scope.launch { transport.events.collect(::handle) }
    }

    private fun handle(event: TransportEvent) {
        when (event) {
            is TransportEvent.EndpointFound -> mutableState.update { state ->
                state.copy(found = state.found.filterNot { it.endpointId == event.endpoint.endpointId } + event.endpoint)
            }
            is TransportEvent.EndpointLost -> mutableState.update { state ->
                state.copy(found = state.found.filterNot { it.endpointId == event.endpointId })
            }
            is TransportEvent.ConnectionRequested -> {
                val pending = event.pending
                if (state.value.peer != null) return transport.rejectConnection(pending.endpointId)
                if (requestedAt == null) requestedAt = clock()
                mutableState.update { it.copy(peer = Peer(pending.endpointId, pending.endpointName, pending.authenticationDigits)) }
                log("code ${pending.authenticationDigits} with ${pending.endpointName}")
                transport.acceptConnection(pending.endpointId)
            }
            is TransportEvent.Connected -> {
                val after = requestedAt?.let { clock() - it }
                mutableState.update { state ->
                    state.copy(peer = state.peer?.takeIf { it.endpointId == event.endpointId }?.copy(connectedAfterMs = after))
                }
                log("connected after $after ms")
            }
            is TransportEvent.ConnectionRejected -> {
                mutableState.update { state -> state.copy(peer = state.peer?.takeIf { it.endpointId != event.endpointId }) }
                requestedAt = null
                log("rejected by ${event.endpointId}")
            }
            is TransportEvent.MediaReceived -> {
                if (!event.mediaId.startsWith(PHOTO_PREFIX)) return
                mutableState.update { it.copy(receivedPhotos = it.receivedPhotos + 1) }
                transport.send(event.endpointId, NetMessage.Manifest(listOf(event.mediaId)))
                log("received ${event.mediaId}")
            }
            is TransportEvent.MessageReceived -> {
                val confirmed = (event.message as? NetMessage.Manifest)?.mediaIds ?: return
                val now = clock()
                mutableState.update { state ->
                    state.copy(sent = state.sent.map { transfer ->
                        if (transfer.mediaId in confirmed && transfer.elapsedMs == null) {
                            transfer.copy(elapsedMs = now - transfer.startedAt)
                        } else {
                            transfer
                        }
                    })
                }
            }
            is TransportEvent.Disconnected -> {
                mutableState.update { state -> state.copy(peer = state.peer?.takeIf { it.endpointId != event.endpointId }) }
                requestedAt = null
                log("disconnected from ${event.endpointId}")
            }
            is TransportEvent.Failure -> {
                if (event.operation == TransportOperation.CONNECT) {
                    mutableState.update { state -> state.copy(peer = state.peer?.takeIf { it.connectedAfterMs != null }) }
                    requestedAt = null
                }
                log("failure: ${event.operation} ${event.detail}")
            }
        }
    }

    private fun log(line: String) {
        mutableState.update { it.copy(log = (it.log + line).takeLast(LOG_LINES)) }
    }

    companion object {
        /** The media ids of test photos. */
        const val PHOTO_PREFIX = "probe-"

        /** The size of the test photo the apps generate: about a phone photo once prepared. */
        const val TEST_PHOTO_BYTES = 3_000_000L

        const val LOG_LINES = 50
    }
}
