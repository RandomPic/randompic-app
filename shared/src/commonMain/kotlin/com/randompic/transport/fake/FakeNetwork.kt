package com.randompic.transport.fake

import com.randompic.protocol.MAX_MESSAGE_BYTES
import com.randompic.protocol.NetMessage
import com.randompic.protocol.ProtocolCodec
import com.randompic.transport.PendingConnection
import com.randompic.transport.TransportEvent
import com.randompic.transport.TransportOperation
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * How the link between two fake devices behaves, in both directions. A message takes
 * [latencyMs]; a file takes [latencyMs] plus its size at [bytesPerSecond].
 */
data class LinkConditions(
    val latencyMs: Long = 10,
    val bytesPerSecond: Long = 1_000_000
) {
    init {
        require(latencyMs >= 0) { "latencyMs must not be negative: $latencyMs" }
        require(bytesPerSecond > 0) { "bytesPerSecond must be positive: $bytesPerSecond" }
    }
}

/**
 * An in-memory room where fake devices discover each other, connect and exchange messages and
 * files, so that multiplayer code runs on the JVM without a radio. Create one device per player
 * with [newDevice]; each is a [FakeTransport].
 *
 * Determinism: time is the coroutine time of [scope]. Under `runTest` it is virtual, so delays
 * cost nothing and a run with the same [random] and the same calls always gives the same events
 * at the same times. In a debug build on a real dispatcher, delays are real.
 *
 * Model, chosen to be no more forgiving than a real radio:
 * - discovery and the handshake are immediate; messages take the link latency and keep their
 *   order on each link; files travel apart from messages and can be overtaken by them;
 * - [cut] and [FakeTransport.disconnect] are abrupt: whatever is in flight is lost;
 * - messages go through [ProtocolCodec] both ways, as on the wire.
 *
 * Not thread-safe: call it, and every device, from the thread of [scope]'s dispatcher (the test
 * dispatcher, or the main thread of a debug build).
 */
class FakeNetwork(
    private val scope: CoroutineScope,
    private val random: Random = Random(0),
    private val defaultConditions: LinkConditions = LinkConditions()
) {
    private val devices = mutableListOf<FakeTransport>()
    private val conditions = mutableMapOf<Set<FakeTransport>, LinkConditions>()
    private val handshakes = mutableListOf<Handshake>()
    private val connections = mutableListOf<Connection>()
    private val pipes = mutableMapOf<Pair<FakeTransport, FakeTransport>, Pipe>()
    private val armedCuts = mutableMapOf<Pair<FakeTransport, FakeTransport>, Double>()

    /**
     * Sees the exact bytes of every message as it is sent, with the sender's and the receiver's
     * endpoint ids, so a test can check what really goes on the wire. Null by default.
     */
    var wireTap: ((fromEndpointId: String, toEndpointId: String, bytes: ByteArray) -> Unit)? = null

    /**
     * Sees every file transfer as it starts, with its media id and size, as [wireTap] sees
     * messages. Null by default.
     */
    var mediaTap: ((fromEndpointId: String, toEndpointId: String, mediaId: String, size: Int) -> Unit)? = null

    /** Adds a device to the room. Endpoint ids are `fake-1`, `fake-2`… in creation order. */
    fun newDevice(): FakeTransport = FakeTransport(this, "fake-${devices.size + 1}").also { devices += it }

    /** Changes the link between [a] and [b] from now on. Messages already sent keep their order. */
    fun setConditions(a: FakeTransport, b: FakeTransport, conditions: LinkConditions) {
        this.conditions[setOf(a, b)] = conditions
    }

    /**
     * Loses the connection between [a] and [b], as when a player walks out of range: a pending
     * handshake fails, transfers in flight fail, then both sides get
     * [TransportEvent.Disconnected]. They can connect again afterwards.
     */
    fun cut(a: FakeTransport, b: FakeTransport) {
        handshakes.filter { it.joins(a, b) }.forEach { handshake ->
            handshakes -= handshake
            a.fail(TransportOperation.CONNECT, "connection lost", b.endpointId)
            b.fail(TransportOperation.CONNECT, "connection lost", a.endpointId)
        }
        connections.filter { it.joins(a, b) }.forEach { drop(it, leaver = null) }
    }

    /**
     * Arms a fault: the next file sent from [from] to [to] cuts their connection once it is
     * [progress] of the way through (0 at the start, just under 1 at the end). Fires once.
     */
    fun cutDuringNextTransfer(from: FakeTransport, to: FakeTransport, progress: Double = 0.5) {
        require(progress >= 0.0 && progress < 1.0) { "progress must be in [0, 1): $progress" }
        armedCuts[from to to] = progress
    }

    // --- Called by FakeTransport -----------------------------------------------------------------

    internal fun advertisingStarted(advertiser: FakeTransport) {
        devices.filter { it !== advertiser && it.discovering }.forEach { it.found(advertiser) }
    }

    internal fun advertisingStopped(advertiser: FakeTransport) {
        devices.forEach { it.lost(advertiser) }
    }

    internal fun discoveryStarted(discoverer: FakeTransport) {
        devices.filter { it !== discoverer && it.advertisingName != null }.forEach { discoverer.found(it) }
    }

    internal fun requestConnection(requester: FakeTransport, endpointId: String, displayName: String) {
        val target = devices.firstOrNull { it.endpointId == endpointId && it !== requester }
        val targetName = target?.advertisingName
        val operation = TransportOperation.REQUEST_CONNECTION
        if (target == null || targetName == null) return requester.fail(operation, "endpoint not advertising", endpointId)
        if (connections.any { it.joins(requester, target) }) return requester.fail(operation, "already connected", endpointId)
        if (handshakes.any { it.joins(requester, target) }) return requester.fail(operation, "connection pending", endpointId)

        val digits = random.nextInt(10_000).toString().padStart(4, '0')
        handshakes += Handshake(requester, target)
        target.emit(TransportEvent.ConnectionRequested(PendingConnection(requester.endpointId, displayName, digits)))
        requester.emit(TransportEvent.ConnectionRequested(PendingConnection(target.endpointId, targetName, digits)))
    }

    internal fun acceptConnection(device: FakeTransport, endpointId: String) {
        val handshake = pendingHandshake(device, endpointId, TransportOperation.ACCEPT_CONNECTION) ?: return
        handshake.accepted += device
        if (handshake.accepted.size < 2) return
        handshakes -= handshake
        connections += Connection(handshake.requester, handshake.target)
        handshake.requester.connected(handshake.target)
        handshake.target.connected(handshake.requester)
    }

    internal fun rejectConnection(device: FakeTransport, endpointId: String) {
        val handshake = pendingHandshake(device, endpointId, TransportOperation.REJECT_CONNECTION) ?: return
        handshakes -= handshake
        handshake.requester.emit(TransportEvent.ConnectionRejected(handshake.target.endpointId))
        handshake.target.emit(TransportEvent.ConnectionRejected(handshake.requester.endpointId))
    }

    internal fun send(from: FakeTransport, endpointId: String, message: NetMessage, operation: TransportOperation) {
        val connection = openConnection(from, endpointId)
            ?: return from.fail(operation, "not connected", endpointId)
        val to = connection.other(from)
        val bytes = ProtocolCodec.encode(message)
        // As Nearby does: a message over the limit is not sent at all.
        if (bytes.size > MAX_MESSAGE_BYTES) return from.fail(operation, "message too large: ${bytes.size} bytes", endpointId)
        wireTap?.invoke(from.endpointId, to.endpointId, bytes)
        deliverInOrder(from, to) {
            if (connection.open) {
                ProtocolCodec.decode(bytes)?.let { to.emit(TransportEvent.MessageReceived(from.endpointId, it)) }
            }
        }
    }

    internal fun sendMedia(from: FakeTransport, endpointIds: List<String>, mediaId: String, bytes: ByteArray) {
        for (endpointId in endpointIds) {
            val connection = openConnection(from, endpointId)
            if (connection == null) {
                from.fail(TransportOperation.SEND_MEDIA, "not connected", endpointId, mediaId)
                continue
            }
            val to = connection.other(from)
            mediaTap?.invoke(from.endpointId, to.endpointId, mediaId, bytes.size)
            startTransfer(connection, Transfer(from, to, mediaId), bytes)
        }
    }

    /** [FakeTransport.disconnect]: like [cut] with every peer, except that [leaver] gets no event. */
    internal fun leave(leaver: FakeTransport) {
        handshakes.filter { it.requester === leaver || it.target === leaver }.forEach { handshake ->
            handshakes -= handshake
            handshake.other(leaver).fail(TransportOperation.CONNECT, "peer left", leaver.endpointId)
        }
        connections.filter { it.a === leaver || it.b === leaver }.forEach { drop(it, leaver) }
    }

    // --- Internals -----------------------------------------------------------------------------

    private fun pendingHandshake(device: FakeTransport, endpointId: String, operation: TransportOperation): Handshake? {
        val handshake = handshakes.firstOrNull { it.joins(device, endpointId) }
        if (handshake == null) device.fail(operation, "no pending connection", endpointId)
        return handshake
    }

    private fun openConnection(device: FakeTransport, endpointId: String): Connection? =
        connections.firstOrNull { it.open && it.joins(device, endpointId) }

    private fun conditionsBetween(a: FakeTransport, b: FakeTransport): LinkConditions =
        conditions[setOf(a, b)] ?: defaultConditions

    /**
     * Runs [action] after the link latency, but never before the actions sent earlier from [from]
     * to [to]: a message waits for the ones before it, as on an ordered stream.
     */
    private fun deliverInOrder(from: FakeTransport, to: FakeTransport, action: () -> Unit) {
        val pipe = pipes.getOrPut(from to to) { Pipe() }
        val sequence = pipe.sent++
        val latencyMs = conditionsBetween(from, to).latencyMs
        scope.launch {
            delay(latencyMs)
            pipe.arrived[sequence] = action
            while (true) {
                val next = pipe.arrived.remove(pipe.delivered) ?: break
                pipe.delivered++
                next()
            }
        }
    }

    private fun startTransfer(connection: Connection, transfer: Transfer, bytes: ByteArray) {
        val link = conditionsBetween(transfer.from, transfer.to)
        val durationMs = link.latencyMs + (bytes.size * 1_000L + link.bytesPerSecond - 1) / link.bytesPerSecond
        connection.transfers += transfer
        // The receiver learns of the file, its media id and its size like a message, in order after
        // the messages sent before it, and may refuse it then (issue #22).
        deliverInOrder(transfer.from, transfer.to) {
            if (transfer in connection.transfers &&
                !transfer.to.wantsMedia(transfer.from.endpointId, transfer.mediaId, bytes.size.toLong())
            ) {
                connection.transfers.remove(transfer)
                transfer.from.fail(TransportOperation.SEND_MEDIA, "cancelled by the receiver", transfer.to.endpointId, transfer.mediaId)
            }
        }
        armedCuts.remove(transfer.from to transfer.to)?.let { progress ->
            scope.launch {
                delay((durationMs * progress).toLong())
                if (transfer in connection.transfers) drop(connection, leaver = null)
            }
        }
        scope.launch {
            delay(durationMs)
            if (connection.transfers.remove(transfer)) {
                transfer.to.receiveMedia(transfer.from.endpointId, transfer.mediaId, bytes)
            }
        }
    }

    /** Closes [connection]. Each side except [leaver] learns of its failed transfers, then of the loss. */
    private fun drop(connection: Connection, leaver: FakeTransport?) {
        connection.open = false
        connections -= connection
        val interrupted = connection.transfers.toList()
        connection.transfers.clear()
        for (side in listOf(connection.a, connection.b)) {
            val peer = connection.other(side)
            if (side === leaver) {
                side.disconnectedFrom(peer, notify = false)
                continue
            }
            for (transfer in interrupted) {
                when (side) {
                    transfer.from -> side.fail(TransportOperation.SEND_MEDIA, "connection lost", peer.endpointId, transfer.mediaId)
                    transfer.to -> side.fail(TransportOperation.RECEIVE_MEDIA, "connection lost", peer.endpointId, transfer.mediaId)
                }
            }
            side.disconnectedFrom(peer, notify = true)
        }
    }

    private class Handshake(val requester: FakeTransport, val target: FakeTransport) {
        val accepted = mutableSetOf<FakeTransport>()
        fun other(device: FakeTransport) = if (device === requester) target else requester
        fun joins(a: FakeTransport, b: FakeTransport) = (requester === a && target === b) || (requester === b && target === a)
        fun joins(device: FakeTransport, endpointId: String) =
            (requester === device || target === device) && other(device).endpointId == endpointId
    }

    private class Connection(val a: FakeTransport, val b: FakeTransport) {
        var open = true
        val transfers = mutableListOf<Transfer>()
        fun other(device: FakeTransport) = if (device === a) b else a
        fun joins(x: FakeTransport, y: FakeTransport) = (a === x && b === y) || (a === y && b === x)
        fun joins(device: FakeTransport, endpointId: String) =
            (a === device || b === device) && other(device).endpointId == endpointId
    }

    private class Transfer(val from: FakeTransport, val to: FakeTransport, val mediaId: String)

    /** Delivery bookkeeping for one direction between two devices. */
    private class Pipe {
        var sent = 0L
        var delivered = 0L
        val arrived = mutableMapOf<Long, () -> Unit>()
    }
}
