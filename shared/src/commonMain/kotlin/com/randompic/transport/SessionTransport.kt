package com.randompic.transport

import com.randompic.protocol.NetMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** A peer visible during discovery. */
data class DiscoveredEndpoint(
    val endpointId: String,
    val endpointName: String
)

/**
 * A connection waiting for both users to confirm it. [authenticationDigits] is the same 4-digit
 * code on both devices: matching codes are what prove the two users are next to each other.
 * Auto-accepting without this check let any nearby stranger into the session and receive
 * everyone's photos, so no transport may connect before both sides call
 * [SessionTransport.acceptConnection].
 */
data class PendingConnection(
    val endpointId: String,
    val endpointName: String,
    val authenticationDigits: String
)

/**
 * The largest photo file a device accepts: 15 MB, well above a phone photo re-encoded for the game
 * (issue #22). A larger incoming file is cancelled as soon as its size is known.
 */
const val MAX_MEDIA_BYTES: Long = 15L * 1024 * 1024

/**
 * Says which incoming files this device wants, from the sender's endpoint id and the media id the
 * file is announced under. The session controllers install one (audit S4): only the current
 * round's photo, from the one device allowed to send it.
 *
 * Transports may call it on any thread: it must only read thread-safe state.
 */
fun interface IncomingMediaFilter {
    fun accepts(endpointId: String, mediaId: String): Boolean

    /**
     * Sees each [message] as it comes, before any file sent after it is judged by [accepts]. The
     * event of the same message reaches the controller later, on its own thread: a filter that
     * waited for it would refuse a photo that comes right behind the round it belongs to.
     */
    fun onMessage(endpointId: String, message: NetMessage) = Unit

    companion object {
        /** The default until a controller installs its own. */
        val AcceptAll = IncomingMediaFilter { _, _ -> true }
    }
}

/** The transport call, or the background work, that a [TransportEvent.Failure] reports on. */
enum class TransportOperation {
    START_ADVERTISING,
    START_DISCOVERY,
    REQUEST_CONNECTION,
    ACCEPT_CONNECTION,
    REJECT_CONNECTION,

    /** The connection could not be set up after the request, or the peer vanished meanwhile. */
    CONNECT,
    SEND,
    BROADCAST,
    SEND_MEDIA,
    RECEIVE_MEDIA
}

sealed interface TransportEvent {
    data class EndpointFound(val endpoint: DiscoveredEndpoint) : TransportEvent
    data class EndpointLost(val endpointId: String) : TransportEvent

    /** Both sides get this, with the same digits. Show them, then accept or reject. */
    data class ConnectionRequested(val pending: PendingConnection) : TransportEvent
    data class Connected(val endpointId: String) : TransportEvent
    data class ConnectionRejected(val endpointId: String) : TransportEvent

    /** The peer left or became unreachable. Never emitted for this device's own [SessionTransport.disconnect]. */
    data class Disconnected(val endpointId: String) : TransportEvent
    data class MessageReceived(val endpointId: String, val message: NetMessage) : TransportEvent

    /** A file finished transferring and is stored locally at [localUri], bound to [mediaId]. */
    data class MediaReceived(val endpointId: String, val mediaId: String, val localUri: String) : TransportEvent

    /**
     * Surfaced so the UI can explain a failure instead of spinning forever. [endpointId] and
     * [mediaId] are set when the failure concerns one peer or one photo. [detail] is for logs
     * and developers, never shown as is.
     */
    data class Failure(
        val operation: TransportOperation,
        val detail: String,
        val endpointId: String? = null,
        val mediaId: String? = null
    ) : TransportEvent
}

/**
 * Discovery, connection and data exchange between the phones of one session. Shared code talks
 * only to this interface: each app implements it over its radio (Nearby Connections on Android,
 * the iOS transport chosen by decision D2), and tests use the in-memory
 * [com.randompic.transport.fake.FakeNetwork].
 *
 * Endpoint ids are opaque strings chosen by the transport. Every call returns at once; outcomes
 * arrive as [events].
 */
interface SessionTransport {

    /**
     * Every event of this device, in order, for a single collector: the session controller.
     * Events emitted before collection starts are buffered, never dropped.
     */
    val events: Flow<TransportEvent>

    /** Peers with an established connection, in connection order. */
    val connectedEndpoints: StateFlow<List<String>>

    fun startAdvertising(displayName: String)
    fun stopAdvertising()

    fun startDiscovery()
    fun stopDiscovery()

    /** Starts the handshake with an advertising peer. Both sides then get [TransportEvent.ConnectionRequested]. */
    fun requestConnection(endpointId: String, displayName: String)

    /** Confirms a [PendingConnection] after the user has compared the authentication digits. */
    fun acceptConnection(endpointId: String)
    fun rejectConnection(endpointId: String)

    fun send(endpointId: String, message: NetMessage)

    /** Sends to every connected endpoint except [except], used by the host when relaying. */
    fun broadcast(message: NetMessage, except: String? = null)

    /**
     * Sends the local file at [uri] to each of [endpointIds]. The receiver gets it as
     * [TransportEvent.MediaReceived] bound to [mediaId]; how the file is tied to the id is the
     * transport's business. Files travel apart from messages: a message sent after a photo can
     * arrive before it.
     */
    fun sendMedia(endpointIds: List<String>, mediaId: String, uri: String)

    /**
     * Sets which incoming files this device keeps. A file that [filter] refuses, or that is larger
     * than [MAX_MEDIA_BYTES], never becomes a [TransportEvent.MediaReceived]: its transfer is
     * cancelled where the radio allows it, any copy already stored is deleted, and a
     * [TransportEvent.Failure] with [TransportOperation.RECEIVE_MEDIA], the sender's endpoint id
     * and the media id reports it. The filter is asked when the file is announced and again when
     * it has arrived, since the round may have moved on in between.
     */
    fun setMediaFilter(filter: IncomingMediaFilter)

    /**
     * Leaves the session: stops advertising and discovery and drops every connection and pending
     * handshake at once. Messages and files still in flight are lost. Peers get
     * [TransportEvent.Disconnected]; this device gets no event for it.
     */
    fun disconnect()

    /** Deletes every photo received from peers. Personal media must not outlive the session. */
    fun clearReceivedMedia()
}
