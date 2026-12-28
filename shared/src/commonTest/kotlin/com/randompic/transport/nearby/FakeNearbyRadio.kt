package com.randompic.transport.nearby

/**
 * Nearby Connections simulated in memory, after its documented behavior: discovery by service id
 * and strategy, a handshake both sides see with the same digits, a connection only once both
 * accepted, bytes in order, files announced then completed, and a disconnection both sides see.
 *
 * It is deliberately not kinder than the real API: `stopAllEndpoints` also calls back
 * `onDisconnected` on the device that stopped, which the transport must ignore. Calls deliver at
 * once, on the caller's thread. Tests can also play a callback by hand through [FakeNearbyClient.listener].
 */
class FakeNearbyRadio {

    private val clients = mutableListOf<FakeNearbyClient>()
    private var nextPayloadId = 1_000L
    private var nextDigits = 1_234

    /** When true, a file completes before the header bytes sent ahead of it are delivered. */
    var filesOvertakeMessages = false

    /** When set, the next file transfer to any endpoint ends with this status instead of SUCCESS. */
    var nextTransferStatus: TransferStatus? = null

    /** (sender, receiver) whose next file is announced and stays IN_PROGRESS, never completed. */
    private val heldTransfers = mutableSetOf<Pair<String, String>>()

    /** The next file from [fromId] to [toId] starts and then stays in flight, as on a slow link. */
    fun holdNextFile(fromId: String, toId: String) {
        heldTransfers += fromId to toId
    }

    /**
     * Loses the connection between [aId] and [bId], as when a player walks out of range: both get
     * `onDisconnected`. As far as the documentation says, a file in flight gets no transfer update.
     */
    fun loseLink(aId: String, bId: String) {
        val a = client(aId) ?: return
        val b = client(bId) ?: return
        if (bId !in a.connected) return
        a.connected -= bId
        b.connected -= aId
        a.listener.onDisconnected(bId)
        b.listener.onDisconnected(aId)
    }

    fun newClient(endpointId: String): (NearbyListener) -> FakeNearbyClient = { listener ->
        FakeNearbyClient(this, endpointId, listener).also { clients += it }
    }

    internal fun client(endpointId: String) = clients.firstOrNull { it.endpointId == endpointId }

    internal fun advertisingStarted(advertiser: FakeNearbyClient) =
        clients.filter { it.matches(advertiser) }.forEach { it.found(advertiser) }

    internal fun discoveryStarted(discoverer: FakeNearbyClient) =
        clients.filter { discoverer.matches(it) }.forEach { discoverer.found(it) }

    internal fun requestConnection(from: FakeNearbyClient, name: String, toId: String): String? {
        val to = client(toId)?.takeIf { it.advertisingName != null } ?: return "STATUS_ENDPOINT_UNKNOWN (8011)"
        val digits = (nextDigits++).toString()
        val handshake = Handshake(from, to)
        from.handshakes[to.endpointId] = handshake
        to.handshakes[from.endpointId] = handshake
        from.listener.onConnectionInitiated(to.endpointId, to.advertisingName!!, digits)
        to.listener.onConnectionInitiated(from.endpointId, name, digits)
        return null
    }

    internal fun answer(by: FakeNearbyClient, peerId: String, accept: Boolean): String? {
        val handshake = by.handshakes[peerId] ?: return "STATUS_ENDPOINT_UNKNOWN (8011)"
        val peer = handshake.other(by)
        if (!accept) {
            handshake.close()
            by.listener.onConnectionResult(peer.endpointId, ConnectionOutcome.Rejected)
            peer.listener.onConnectionResult(by.endpointId, ConnectionOutcome.Rejected)
            return null
        }
        handshake.accepted += by
        if (handshake.accepted.size == 2) {
            handshake.close()
            by.connected += peer.endpointId
            peer.connected += by.endpointId
            by.listener.onConnectionResult(peer.endpointId, ConnectionOutcome.Accepted)
            peer.listener.onConnectionResult(by.endpointId, ConnectionOutcome.Accepted)
        }
        return null
    }

    internal fun sendBytes(from: FakeNearbyClient, toIds: List<String>, bytes: ByteArray): String? {
        if (toIds.any { it !in from.connected }) return "STATUS_ENDPOINT_UNKNOWN (8011)"
        toIds.forEach { id ->
            val delivery = { client(id)!!.listener.onBytesReceived(from.endpointId, bytes.copyOf()) }
            if (filesOvertakeMessages) client(id)!!.heldBytes += delivery else delivery()
        }
        return null
    }

    internal fun newPayloadId() = nextPayloadId++

    /** Payloads a side cancelled: their transfer ends CANCELED on both sides. */
    private val cancelledPayloads = mutableSetOf<Long>()

    internal fun cancel(payloadId: Long) {
        cancelledPayloads += payloadId
    }

    internal fun sendFile(from: FakeNearbyClient, toIds: List<String>, file: FakeOutgoingFile): String? {
        if (toIds.any { it !in from.connected }) return "STATUS_ENDPOINT_UNKNOWN (8011)"
        toIds.forEach { id ->
            val to = client(id)!!
            val size = file.bytes.size.toLong()
            val status = nextTransferStatus?.also { nextTransferStatus = null } ?: TransferStatus.SUCCESS
            to.listener.onFileReceived(from.endpointId, file.payloadId, FakeIncomingFile(file.bytes))
            if (heldTransfers.remove(from.endpointId to id)) {
                to.listener.onTransferUpdate(from.endpointId, file.payloadId, TransferStatus.IN_PROGRESS, size)
                from.listener.onTransferUpdate(id, file.payloadId, TransferStatus.IN_PROGRESS, size)
                return@forEach
            }
            for (side in listOf(to to from.endpointId, from to id)) {
                side.first.listener.onTransferUpdate(side.second, file.payloadId, TransferStatus.IN_PROGRESS, size)
            }
            val outcome = if (cancelledPayloads.remove(file.payloadId)) TransferStatus.CANCELED else status
            for (side in listOf(to to from.endpointId, from to id)) {
                side.first.listener.onTransferUpdate(side.second, file.payloadId, outcome, size)
            }
            to.releaseHeldBytes()
        }
        return null
    }

    internal fun stopAllEndpoints(by: FakeNearbyClient) {
        by.handshakes.values.toList().forEach { it.close() }
        by.connected.toList().forEach { peerId ->
            by.connected -= peerId
            client(peerId)?.let { peer ->
                peer.connected -= by.endpointId
                peer.listener.onDisconnected(by.endpointId)
            }
            by.listener.onDisconnected(peerId) // the real API is not documented to skip this
        }
    }

}

internal class Handshake(val a: FakeNearbyClient, val b: FakeNearbyClient) {
    val accepted = mutableSetOf<FakeNearbyClient>()
    fun other(side: FakeNearbyClient) = if (side === a) b else a
    fun close() {
        a.handshakes.remove(b.endpointId)
        b.handshakes.remove(a.endpointId)
    }
}

class FakeNearbyClient internal constructor(
    private val radio: FakeNearbyRadio,
    val endpointId: String,
    val listener: NearbyListener
) : NearbyClient {

    var advertisingName: String? = null
        private set
    var serviceId: String? = null
        private set
    var strategy: NearbyStrategy? = null
        private set
    var discovering = false
        private set
    var stoppedAllEndpoints = 0
        private set
    val accepted = mutableListOf<String>()

    internal val handshakes = mutableMapOf<String, Handshake>()
    internal val connected = mutableSetOf<String>()
    internal val heldBytes = mutableListOf<() -> Unit>()

    /** Readable photos of this phone: uri -> bytes. */
    val photos = mutableMapOf<String, ByteArray>()

    /** When true, the outcome of a connection request waits for [answerNow], as Play services' tasks do. */
    var answersLate = false
    private val lateAnswers = mutableListOf<() -> Unit>()

    fun answerNow() {
        lateAnswers.toList().also { lateAnswers.clear() }.forEach { it() }
    }

    /** Reads a photo this phone received, so that it can send it on (the host relays photos). */
    var readReceived: (String) -> ByteArray? = { null }

    override fun startAdvertising(name: String, serviceId: String, strategy: NearbyStrategy, onFailure: (String) -> Unit) {
        if (advertisingName != null) return onFailure("STATUS_ALREADY_ADVERTISING (8001)")
        advertisingName = name
        this.serviceId = serviceId
        this.strategy = strategy
        radio.advertisingStarted(this)
    }

    override fun stopAdvertising() {
        advertisingName = null
    }

    override fun startDiscovery(serviceId: String, strategy: NearbyStrategy, onFailure: (String) -> Unit) {
        if (discovering) return onFailure("STATUS_ALREADY_DISCOVERING (8002)")
        discovering = true
        this.serviceId = serviceId
        this.strategy = strategy
        radio.discoveryStarted(this)
    }

    override fun stopDiscovery() {
        discovering = false
    }

    override fun requestConnection(name: String, endpointId: String, onFailure: (String) -> Unit) {
        val answer = { radio.requestConnection(this, name, endpointId)?.let(onFailure) ?: Unit }
        if (answersLate) lateAnswers += answer else answer()
    }

    override fun acceptConnection(endpointId: String, onFailure: (String) -> Unit) {
        accepted += endpointId
        radio.answer(this, endpointId, accept = true)?.let(onFailure)
    }

    override fun rejectConnection(endpointId: String, onFailure: (String) -> Unit) {
        radio.answer(this, endpointId, accept = false)?.let(onFailure)
    }

    override fun sendBytes(endpointIds: List<String>, bytes: ByteArray, onFailure: (String) -> Unit) {
        radio.sendBytes(this, endpointIds, bytes)?.let(onFailure)
    }

    override fun openFile(uri: String): OutgoingFile? {
        val bytes = photos[uri] ?: readReceived(uri) ?: return null
        return FakeOutgoingFile(radio.newPayloadId(), bytes)
    }

    override fun sendFile(endpointIds: List<String>, file: OutgoingFile, onFailure: (String) -> Unit) {
        radio.sendFile(this, endpointIds, file as FakeOutgoingFile)?.let(onFailure)
    }

    override fun cancelPayload(payloadId: Long) = radio.cancel(payloadId)

    override fun stopAllEndpoints() {
        stoppedAllEndpoints++
        advertisingName = null
        discovering = false
        radio.stopAllEndpoints(this)
    }

    internal fun matches(advertiser: FakeNearbyClient) = discovering && advertiser !== this &&
        advertiser.advertisingName != null && advertiser.serviceId == serviceId && advertiser.strategy == strategy

    internal fun found(advertiser: FakeNearbyClient) =
        listener.onEndpointFound(advertiser.endpointId, advertiser.advertisingName!!)

    internal fun releaseHeldBytes() {
        val held = heldBytes.toList()
        heldBytes.clear()
        held.forEach { it() }
    }
}

class FakeOutgoingFile(override val payloadId: Long, val bytes: ByteArray) : OutgoingFile {
    var closed = false
        private set

    override fun close() {
        closed = true
    }
}

/**
 * A received file as [InMemoryMediaFiles] copies it. Null [bytes] is a file no accessor can read;
 * [cutAfter] is a link that drops after that many bytes, mid-copy.
 */
class FakeIncomingFile(val bytes: ByteArray?, val cutAfter: Int? = null) : IncomingFile {
    var closed = false
        private set

    override fun close() {
        closed = true
    }
}
