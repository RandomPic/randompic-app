package com.randompic.transport.tcp

import com.randompic.transport.MAX_MEDIA_BYTES
import com.randompic.transport.nearby.ConnectionOutcome
import com.randompic.transport.nearby.NearbyClient
import com.randompic.transport.nearby.NearbyListener
import com.randompic.transport.nearby.NearbyStrategy
import com.randompic.transport.nearby.OutgoingFile
import com.randompic.transport.nearby.TransferStatus
import com.randompic.transport.nearby.newReentrantLock
import com.randompic.transport.nearby.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/** A handshake is three small frames: on a local network, well under a second. */
internal const val TCP_HANDSHAKE_TIMEOUT_MS = 10_000L

/**
 * Incoming connections that this phone has not answered yet: those in their handshake or waiting
 * for the user, plus those that ended unanswered in the last minutes (see [TcpNearbyClient]).
 */
internal const val TCP_ATTEMPT_BUDGET = 8

/** How often one attempt spent by an unanswered connection comes back. */
internal const val TCP_BUDGET_REFILL_MS = 60_000L

/** How often each side of a connection asks the other whether it is still there. */
internal const val TCP_PING_EVERY_MS = 5_000L

/** A peer that lets this many pings pass without sending anything at all is gone. */
internal const val TCP_UNANSWERED_PINGS = 3

/**
 * A [NearbyClient] over TCP and mDNS on the local Wi-Fi (issue #44, option c of decision D2), so
 * that the shared [com.randompic.transport.nearby.NearbySessionTransport] runs unchanged on it:
 * same messages, same photo binding, same filters. Each connection is a [SecureLink], whose code
 * the users compare as they do Nearby's.
 *
 * Inside a link, each message starts with a type byte: accept, reject, bytes, then a file's
 * start (payload id, size), chunks, end, the receiver's confirmation, or a cancellation by
 * either side; and a ping, with its answer. A photo succeeds on the sender only once confirmed: bytes written to a socket
 * may never be read. One writer per peer sends in call order, so a photo's header always
 * precedes the photo.
 *
 * The listener is never called with this client's lock held: the transport calls back into the
 * client from its own lock.
 *
 * Limits against a device on the same network (security review, issue #172):
 * - a handshake has [handshakeTimeoutMs], on both sides; its connection is closed after that;
 * - incoming connections share a budget of [TCP_ATTEMPT_BUDGET] attempts. A connection takes one
 *   when it comes in, and gives it back when it ends before this phone sent its key (not our
 *   protocol, or a stall) or when the user answers its request. One that ends unanswered once the
 *   key is out keeps it: the other side could work out the code from then on. Spent attempts come
 *   back one a minute, or all at once when the user answers a request. With no attempt left, new
 *   connections are closed at once. Without this, a man in the middle could run thousands of
 *   handshakes, dropping each one whose code differs from the guest's, until the host showed a
 *   request whose code matched: the 1-in-10 000 chance holds for one attempt only.
 * - The cost: a device that keeps spending the budget keeps guests out (they see a failed
 *   connection), as anyone able to jam the Wi-Fi could. Hosting again starts a new budget.
 *
 * A phone that goes out of range or loses the Wi-Fi closes nothing: TCP alone would leave the other
 * side reading for ever, and a game waiting for a player who is gone. Once connected, each side pings
 * the other every [pingEveryMs] and drops it after [TCP_UNANSWERED_PINGS] of them without a single
 * message back. Anything received counts, so a long photo never looks like silence.
 *
 * [handshakeTimeoutMs] is [TCP_HANDSHAKE_TIMEOUT_MS] in the apps. Only the cross-platform tests
 * give more: on the loaded CI runners, their handshake takes from 14 to 64 s. They also turn the
 * pings off, with a null [pingEveryMs], as the tests that run until nothing is left to do.
 */
class TcpNearbyClient(
    private val platform: LanPlatform,
    private val crypto: SessionCrypto,
    private val listener: NearbyListener,
    private val scope: CoroutineScope,
    private val handshakeTimeoutMs: Long = TCP_HANDSHAKE_TIMEOUT_MS,
    private val pingEveryMs: Long? = TCP_PING_EVERY_MS
) : NearbyClient {

    private enum class State { PENDING, CONNECTED, CLOSED }

    private class Incoming(val file: WritableIncomingFile, val size: Long) {
        var received = 0L
    }

    private inner class Peer(val id: String, val link: SecureLink, incomingRequest: Boolean) {
        /** An incoming request that holds an attempt of the budget until the user answers it. */
        var holdsAnAttempt = incomingRequest
        var state = State.PENDING
        var acceptedHere = false
        var acceptedThere = false
        val outbox = Channel<Outbound>(Channel.UNLIMITED)
        val incoming = HashMap<Long, Incoming>()
        /** Photos being sent to this peer, by payload id, until it confirms or either side cancels. */
        val sending = HashMap<Long, Long>()
        /** Pings sent since the peer last sent anything. */
        var unanswered = 0
    }

    private sealed interface Outbound {
        class Message(val bytes: ByteArray) : Outbound
        class File(val photo: Photo) : Outbound
    }

    private class Photo(override val payloadId: Long, val bytes: ByteArray) : OutgoingFile {
        override fun close() = Unit
    }

    private val lock = newReentrantLock()
    private val peers = HashMap<String, Peer>()
    private var ownName = ""
    private var nextIncoming = 0
    private var serverJob: Job? = null

    /** Attempts held by incoming connections in their handshake or waiting for the user. */
    private var attemptsHeld = 0

    /** Attempts spent by connections that ended unanswered, until they come back. */
    private var attemptsSpent = 0
    private var refill: Job? = null

    override fun startAdvertising(name: String, serviceId: String, strategy: NearbyStrategy, onFailure: (String) -> Unit) {
        lock.withLock {
            ownName = name
            attemptsSpent = 0 // A new game starts with the whole budget.
        }
        serverJob = scope.launch {
            try {
                val port = platform.startServer { link -> admit(link) }
                platform.advertise(name, port, onFailure)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure("cannot start the server: ${e.message}")
            }
        }
    }

    override fun stopAdvertising() {
        platform.stopAdvertising()
        platform.stopServer()
    }

    override fun startDiscovery(serviceId: String, strategy: NearbyStrategy, onFailure: (String) -> Unit) =
        platform.browse(object : LanServiceListener {
            override fun onServiceFound(serviceId: String, name: String) = listener.onEndpointFound(serviceId, name)
            override fun onServiceLost(serviceId: String) = listener.onEndpointLost(serviceId)
        }, onFailure)

    override fun stopDiscovery() = platform.stopBrowsing()

    override fun requestConnection(name: String, endpointId: String, onFailure: (String) -> Unit) {
        scope.launch {
            val link = try {
                handshake(platform.connect(endpointId)) { SecureLink.initiate(it, crypto, name) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch onFailure("cannot connect: ${e.message}")
            }
            run(Peer(endpointId, link, incomingRequest = false))
        }
    }

    /** Answers a new incoming connection with an attempt of the budget, or closes it at once. */
    private fun admit(raw: ByteLink) {
        val admitted = lock.withLock {
            (attemptsHeld + attemptsSpent < TCP_ATTEMPT_BUDGET).also { if (it) attemptsHeld++ }
        }
        if (!admitted) return raw.close()
        scope.launch { answer(raw) }
    }

    private suspend fun answer(raw: ByteLink) {
        var keySending = false
        val link = try {
            handshake(raw) { SecureLink.respond(it, crypto, lock.withLock { ownName }) { keySending = true } }
        } catch (e: CancellationException) {
            lock.withLock { attemptsHeld-- }
            throw e
        } catch (e: Exception) {
            // Not our protocol, a failed or a stalled handshake: nothing to tell the user. Once our
            // key was on its way, the other side may have drawn a code and given up on it.
            lock.withLock {
                attemptsHeld--
                if (keySending) spendAnAttempt()
            }
            return
        }
        // The request keeps its attempt until the user answers it, or it ends.
        val peer = lock.withLock { Peer("tcp-${++nextIncoming}", link, incomingRequest = true).also { peers[it.id] = it } }
        run(peer)
    }

    /** The user answered [peer]'s request: its attempt comes back, and so do the spent ones. */
    private fun answered(peer: Peer) {
        if (!peer.holdsAnAttempt) return
        peer.holdsAnAttempt = false
        attemptsHeld--
        attemptsSpent = 0
    }

    /**
     * Runs a handshake on [raw] within [handshakeTimeoutMs]. [raw] is closed when the handshake
     * fails or runs late: closing is what ends a pending read on every platform (a blocking socket
     * read ignores coroutine cancellation).
     */
    private suspend fun handshake(raw: ByteLink, steps: suspend (ByteLink) -> SecureLink): SecureLink {
        var finished = false
        var late = false
        val deadline = scope.launch {
            delay(handshakeTimeoutMs)
            if (lock.withLock { (!finished).also { late = it } }) raw.close()
        }
        try {
            val link = steps(raw)
            if (lock.withLock { finished = true; late }) throw SecureLinkException("closed by the deadline")
            return link
        } catch (e: CancellationException) {
            raw.close()
            throw e
        } catch (e: Exception) {
            raw.close()
            throw if (lock.withLock { late }) SecureLinkException("no answer within $handshakeTimeoutMs ms") else e
        } finally {
            lock.withLock { finished = true }
            deadline.cancel()
        }
    }

    private suspend fun run(peer: Peer) {
        lock.withLock { peers[peer.id] = peer }
        listener.onConnectionInitiated(peer.id, peer.link.peerName, peer.link.verificationCode)
        val writer = scope.launch { write(peer) }
        try {
            while (true) handle(peer, peer.link.receive() ?: break)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A broken or tampered link ends like a lost one.
        } finally {
            writer.cancel()
            peer.link.close()
            ended(peer)
        }
    }

    private fun ended(peer: Peer) {
        val wasOpen = lock.withLock {
            if (peers[peer.id] !== peer) return
            peers.remove(peer.id)
            if (peer.holdsAnAttempt) {
                // Withdrawn, rejected by its sender or lost before the user answered.
                peer.holdsAnAttempt = false
                attemptsHeld--
                spendAnAttempt()
            }
            (peer.state != State.CLOSED).also { peer.state = State.CLOSED }
        }
        if (wasOpen) listener.onDisconnected(peer.id)
    }

    /** An incoming connection ended unanswered once the key was out: one attempt a minute comes back. */
    private fun spendAnAttempt() {
        attemptsSpent++
        if (refill?.isActive == true) return
        refill = scope.launch {
            var more = true
            while (more) {
                delay(TCP_BUDGET_REFILL_MS)
                more = lock.withLock {
                    attemptsSpent = maxOf(attemptsSpent - 1, 0)
                    attemptsSpent > 0
                }
            }
        }
    }

    /** Both sides accepted: the game can talk to [peer], which is watched from now on. */
    private fun connected(peer: Peer) {
        scope.launch { watch(peer) }
        listener.onConnectionResult(peer.id, ConnectionOutcome.Accepted)
    }

    private suspend fun watch(peer: Peer) {
        val every = pingEveryMs ?: return
        while (true) {
            delay(every)
            val gone = lock.withLock {
                if (peer.state != State.CONNECTED) return
                peer.unanswered++ >= TCP_UNANSWERED_PINGS
            }
            // Closing ends the read in progress, which reports the peer gone.
            if (gone) return peer.link.close()
            peer.outbox.trySend(Outbound.Message(byteArrayOf(PING)))
        }
    }

    private fun handle(peer: Peer, message: ByteArray) {
        lock.withLock { peer.unanswered = 0 }
        if (message.isEmpty()) return
        val body = message.copyOfRange(1, message.size)
        when (message[0]) {
            ACCEPT -> {
                val connected = lock.withLock {
                    peer.acceptedThere = true
                    peer.connectIfBothAccepted()
                }
                if (connected) connected(peer)
            }
            REJECT -> {
                val rejected = lock.withLock { (peer.state == State.PENDING).also { if (it) peer.state = State.CLOSED } }
                if (rejected) listener.onConnectionResult(peer.id, ConnectionOutcome.Rejected)
                peer.link.close()
            }
            else -> if (lock.withLock { peer.state == State.CONNECTED }) handleData(peer, message[0], body)
        }
    }

    private fun Peer.connectIfBothAccepted(): Boolean {
        if (state != State.PENDING || !acceptedHere || !acceptedThere) return false
        state = State.CONNECTED
        return true
    }

    private fun handleData(peer: Peer, type: Byte, body: ByteArray) {
        if (type == BYTES) return listener.onBytesReceived(peer.id, body)
        if (type == PING) return peer.outbox.trySend(Outbound.Message(byteArrayOf(PONG))).let {}
        if (body.size < 8) return
        val payloadId = longAt(body, 0)
        when (type) {
            FILE_START -> {
                if (body.size < 16) return
                val size = longAt(body, 8)
                val file = platform.newIncomingFile()
                lock.withLock { peer.incoming[payloadId] = Incoming(file, size) }
                listener.onFileReceived(peer.id, payloadId, file)
                listener.onTransferUpdate(peer.id, payloadId, TransferStatus.IN_PROGRESS, size)
            }
            FILE_CHUNK -> {
                val incoming = lock.withLock { peer.incoming[payloadId] } ?: return
                val chunk = body.copyOfRange(8, body.size)
                incoming.received += chunk.size
                if (incoming.received > incoming.size || incoming.received > MAX_MEDIA_BYTES) {
                    // More than announced: refuse the rest rather than fill the memory.
                    lock.withLock { peer.incoming.remove(payloadId) }
                    peer.outbox.trySend(Outbound.Message(idMessage(CANCEL, payloadId)))
                    return listener.onTransferUpdate(peer.id, payloadId, TransferStatus.FAILURE, incoming.size)
                }
                incoming.file.append(chunk)
            }
            FILE_END -> {
                val incoming = lock.withLock { peer.incoming.remove(payloadId) } ?: return
                val whole = incoming.received == incoming.size
                peer.outbox.trySend(Outbound.Message(idMessage(if (whole) FILE_DONE else CANCEL, payloadId)))
                val status = if (whole) TransferStatus.SUCCESS else TransferStatus.FAILURE
                listener.onTransferUpdate(peer.id, payloadId, status, incoming.size)
            }
            FILE_DONE -> {
                val size = lock.withLock { peer.sending.remove(payloadId) } ?: return
                listener.onTransferUpdate(peer.id, payloadId, TransferStatus.SUCCESS, size)
            }
            CANCEL -> {
                val size = lock.withLock { peer.incoming.remove(payloadId)?.size ?: peer.sending.remove(payloadId) } ?: return
                listener.onTransferUpdate(peer.id, payloadId, TransferStatus.CANCELED, size)
            }
        }
    }

    private suspend fun write(peer: Peer) {
        try {
            for (item in peer.outbox) {
                when (item) {
                    is Outbound.Message -> peer.link.send(item.bytes)
                    is Outbound.File -> sendPhoto(peer, item.photo)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The read loop then ends and reports the peer gone.
        }
        peer.link.close()
    }

    private suspend fun sendPhoto(peer: Peer, photo: Photo) {
        val size = photo.bytes.size.toLong()
        val cancelled = { lock.withLock { photo.payloadId !in peer.sending } }
        val leaving = { lock.withLock { peer.state == State.CLOSED } }
        if (cancelled()) return
        peer.link.send(byteArrayOf(FILE_START) + longBytes(photo.payloadId) + longBytes(size))
        if (!leaving()) listener.onTransferUpdate(peer.id, photo.payloadId, TransferStatus.IN_PROGRESS, size)
        var offset = 0
        while (offset < photo.bytes.size) {
            if (cancelled()) return
            // Leaving: tell the receiver at once rather than finish the photo.
            if (leaving()) return peer.link.send(idMessage(CANCEL, photo.payloadId))
            val end = minOf(offset + CHUNK_BYTES, photo.bytes.size)
            peer.link.send(byteArrayOf(FILE_CHUNK) + longBytes(photo.payloadId) + photo.bytes.copyOfRange(offset, end))
            offset = end
        }
        if (cancelled()) return
        peer.link.send(idMessage(FILE_END, photo.payloadId)) // Succeeds when the peer confirms.
    }

    override fun acceptConnection(endpointId: String, onFailure: (String) -> Unit) {
        val (peer, connected) = lock.withLock {
            val peer = peers[endpointId]?.takeIf { it.state == State.PENDING }
                ?: return onFailure("no pending connection with $endpointId")
            peer.acceptedHere = true
            answered(peer)
            peer to peer.connectIfBothAccepted()
        }
        peer.outbox.trySend(Outbound.Message(byteArrayOf(ACCEPT)))
        if (connected) connected(peer)
    }

    override fun rejectConnection(endpointId: String, onFailure: (String) -> Unit) {
        val peer = lock.withLock {
            peers[endpointId]?.takeIf { it.state == State.PENDING }?.also {
                it.state = State.CLOSED
                answered(it)
            }
        } ?: return onFailure("no pending connection with $endpointId")
        peer.outbox.trySend(Outbound.Message(byteArrayOf(REJECT)))
        peer.outbox.close() // The writer sends the rejection, then the peer closes the link.
        listener.onConnectionResult(endpointId, ConnectionOutcome.Rejected)
    }

    override fun sendBytes(endpointIds: List<String>, bytes: ByteArray, onFailure: (String) -> Unit) {
        val targets = connectedPeers(endpointIds, onFailure) ?: return
        targets.forEach { it.outbox.trySend(Outbound.Message(byteArrayOf(BYTES) + bytes)) }
    }

    override fun openFile(uri: String): OutgoingFile? =
        platform.readPhoto(uri)?.let { Photo(Random.nextLong() and Long.MAX_VALUE, it) }

    override fun sendFile(endpointIds: List<String>, file: OutgoingFile, onFailure: (String) -> Unit) {
        val photo = file as Photo
        val targets = connectedPeers(endpointIds, onFailure) ?: return
        targets.forEach { peer ->
            lock.withLock { peer.sending[photo.payloadId] = photo.bytes.size.toLong() }
            peer.outbox.trySend(Outbound.File(photo))
        }
    }

    private fun connectedPeers(endpointIds: List<String>, onFailure: (String) -> Unit): List<Peer>? {
        val targets = lock.withLock { endpointIds.mapNotNull { id -> peers[id]?.takeIf { it.state == State.CONNECTED } } }
        if (targets.size < endpointIds.size) {
            onFailure("STATUS_ENDPOINT_UNKNOWN: not connected to ${endpointIds - targets.map { it.id }.toSet()}")
            return null
        }
        return targets
    }

    override fun cancelPayload(payloadId: Long) {
        val affected = lock.withLock {
            peers.values.mapNotNull { peer ->
                val size = peer.incoming.remove(payloadId)?.size ?: peer.sending.remove(payloadId)
                size?.let { peer to it }
            }
        }
        affected.forEach { (peer, size) ->
            peer.outbox.trySend(Outbound.Message(idMessage(CANCEL, payloadId)))
            listener.onTransferUpdate(peer.id, payloadId, TransferStatus.CANCELED, size)
        }
    }

    override fun stopAllEndpoints() {
        stopAdvertising()
        stopDiscovery()
        serverJob?.cancel()
        val dropped = lock.withLock {
            peers.values.toList().also { peers.clear() }.onEach {
                it.state = State.CLOSED
                if (it.holdsAnAttempt) { // This phone left: nothing was withdrawn.
                    it.holdsAnAttempt = false
                    attemptsHeld--
                }
            }
        }
        dropped.forEach { peer ->
            // The writer sends what is queued, cancelling photos, then closes the link; a peer
            // that stopped reading gets [LEAVE_GRACE_MS] at most.
            peer.outbox.close()
            scope.launch {
                delay(LEAVE_GRACE_MS)
                peer.link.close()
            }
        }
    }

    private companion object {
        const val ACCEPT: Byte = 1
        const val REJECT: Byte = 2
        const val BYTES: Byte = 3
        const val FILE_START: Byte = 4
        const val FILE_CHUNK: Byte = 5
        const val FILE_END: Byte = 6
        const val CANCEL: Byte = 7
        const val FILE_DONE: Byte = 8
        const val PING: Byte = 9
        const val PONG: Byte = 10

        const val LEAVE_GRACE_MS = 2_000L

        /** A chunk and its 9-byte prefix fill one [SecureLink] message. */
        const val CHUNK_BYTES = SecureLink.MAX_MESSAGE_BYTES - 9

        fun idMessage(type: Byte, payloadId: Long) = byteArrayOf(type) + longBytes(payloadId)

        fun longBytes(value: Long) = ByteArray(8) { index -> (value ushr (56 - 8 * index)).toByte() }

        fun longAt(bytes: ByteArray, offset: Int): Long =
            (0 until 8).fold(0L) { acc, index -> (acc shl 8) or (bytes[offset + index].toLong() and 0xFF) }
    }
}
