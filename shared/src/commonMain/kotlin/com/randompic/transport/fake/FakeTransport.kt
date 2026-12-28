package com.randompic.transport.fake

import com.randompic.protocol.NetMessage
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.MAX_MEDIA_BYTES
import com.randompic.transport.IncomingMediaFilter
import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.TransportOperation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * One device of a [FakeNetwork]. Its photos live in memory: stage them with [addLocalMedia]
 * before sending, and read what arrived with [readReceivedMedia]. A received photo can be sent
 * on from its local URI, as from a file on a real device.
 */
class FakeTransport internal constructor(
    private val network: FakeNetwork,
    val endpointId: String
) : SessionTransport {

    private val channel = Channel<TransportEvent>(Channel.UNLIMITED)
    override val events: Flow<TransportEvent> = channel.receiveAsFlow()

    private val connected = MutableStateFlow<List<String>>(emptyList())
    override val connectedEndpoints: StateFlow<List<String>> = connected.asStateFlow()

    internal var advertisingName: String? = null
        private set
    internal var discovering = false
        private set
    private val foundEndpointIds = mutableSetOf<String>()

    private val localMedia = mutableMapOf<String, ByteArray>()
    private val receivedMedia = mutableMapOf<String, ByteArray>()
    private var mediaFilter: IncomingMediaFilter = IncomingMediaFilter.AcceptAll

    /** Makes [bytes] readable at [uri], as a photo imported on this device. */
    fun addLocalMedia(uri: String, bytes: ByteArray) {
        localMedia[uri] = bytes.copyOf()
    }

    /** The bytes of a photo received at [localUri], or null once [clearReceivedMedia] ran. */
    fun readReceivedMedia(localUri: String): ByteArray? = receivedMedia[localUri]?.copyOf()

    override fun startAdvertising(displayName: String) {
        if (advertisingName != null) return fail(TransportOperation.START_ADVERTISING, "already advertising")
        advertisingName = displayName
        network.advertisingStarted(this)
    }

    override fun stopAdvertising() {
        if (advertisingName == null) return
        advertisingName = null
        network.advertisingStopped(this)
    }

    override fun startDiscovery() {
        if (discovering) return fail(TransportOperation.START_DISCOVERY, "already discovering")
        discovering = true
        network.discoveryStarted(this)
    }

    override fun stopDiscovery() {
        discovering = false
        foundEndpointIds.clear()
    }

    override fun requestConnection(endpointId: String, displayName: String) =
        network.requestConnection(this, endpointId, displayName)

    override fun acceptConnection(endpointId: String) = network.acceptConnection(this, endpointId)

    override fun rejectConnection(endpointId: String) = network.rejectConnection(this, endpointId)

    override fun send(endpointId: String, message: NetMessage) =
        network.send(this, endpointId, message, TransportOperation.SEND)

    override fun broadcast(message: NetMessage, except: String?) {
        connected.value.filter { it != except }
            .forEach { network.send(this, it, message, TransportOperation.BROADCAST) }
    }

    override fun sendMedia(endpointIds: List<String>, mediaId: String, uri: String) {
        if (endpointIds.isEmpty()) return
        // A received photo is a local file too: the host relays guests' photos from where they landed.
        val bytes = localMedia[uri] ?: receivedMedia[uri] ?: return fail(TransportOperation.SEND_MEDIA, "cannot read $uri", mediaId = mediaId)
        network.sendMedia(this, endpointIds, mediaId, bytes)
    }

    override fun disconnect() {
        stopAdvertising()
        stopDiscovery()
        network.leave(this)
    }

    override fun setMediaFilter(filter: IncomingMediaFilter) {
        mediaFilter = filter
    }

    override fun clearReceivedMedia() {
        receivedMedia.clear()
    }

    // --- Called by FakeNetwork -----------------------------------------------------------------

    internal fun emit(event: TransportEvent) {
        channel.trySend(event)
    }

    internal fun fail(operation: TransportOperation, detail: String, endpointId: String? = null, mediaId: String? = null) =
        emit(TransportEvent.Failure(operation, detail, endpointId, mediaId))

    internal fun found(advertiser: FakeTransport) {
        val name = advertiser.advertisingName ?: return
        if (foundEndpointIds.add(advertiser.endpointId)) {
            emit(TransportEvent.EndpointFound(DiscoveredEndpoint(advertiser.endpointId, name)))
        }
    }

    internal fun lost(advertiser: FakeTransport) {
        if (foundEndpointIds.remove(advertiser.endpointId)) emit(TransportEvent.EndpointLost(advertiser.endpointId))
    }

    internal fun connected(peer: FakeTransport) {
        connected.value += peer.endpointId
        emit(TransportEvent.Connected(peer.endpointId))
    }

    internal fun disconnectedFrom(peer: FakeTransport, notify: Boolean) {
        connected.value -= peer.endpointId
        if (notify) emit(TransportEvent.Disconnected(peer.endpointId))
    }

    internal fun received(fromEndpointId: String, message: NetMessage) {
        mediaFilter.onMessage(fromEndpointId, message)
        emit(TransportEvent.MessageReceived(fromEndpointId, message))
    }

    /**
     * Whether this device takes a file announced by [fromEndpointId], asked when its transfer
     * starts. A refusal fails it here; the sender learns of the cancellation from [FakeNetwork].
     */
    internal fun wantsMedia(fromEndpointId: String, mediaId: String, sizeBytes: Long): Boolean {
        val refusal = when {
            sizeBytes > MAX_MEDIA_BYTES -> "file too large: $sizeBytes bytes"
            !mediaFilter.accepts(fromEndpointId, mediaId) -> "file not expected"
            else -> return true
        }
        fail(TransportOperation.RECEIVE_MEDIA, refusal, fromEndpointId, mediaId)
        return false
    }

    internal fun receiveMedia(fromEndpointId: String, mediaId: String, bytes: ByteArray) {
        if (!mediaFilter.accepts(fromEndpointId, mediaId)) {
            return fail(TransportOperation.RECEIVE_MEDIA, "file no longer expected", fromEndpointId, mediaId)
        }
        val localUri = receivedUri(endpointId, mediaId)
        receivedMedia[localUri] = bytes.copyOf()
        emit(TransportEvent.MediaReceived(fromEndpointId, mediaId, localUri))
    }

    companion object {
        /** Where a device stores a received photo. A second copy of the same photo replaces the first. */
        internal fun receivedUri(endpointId: String, mediaId: String) = "fake://$endpointId/received/$mediaId"
    }
}
