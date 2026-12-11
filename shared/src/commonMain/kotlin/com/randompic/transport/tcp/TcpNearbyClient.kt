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

/**
 * A [NearbyClient] over TCP and mDNS on the local Wi-Fi (issue #44, option c of decision D2), so
 * that the shared [com.randompic.transport.nearby.NearbySessionTransport] runs unchanged on it:
 * same messages, same photo binding, same filters. Each connection is a [SecureLink], whose code
 * the users compare as they do Nearby's.
 *
 * Inside a link, each message starts with a type byte: accept, reject, bytes, then a file's
 * start (payload id, size), chunks, end, the receiver's confirmation, or a cancellation by
 * either side. A photo succeeds on the sender only once confirmed: bytes written to a socket
 * may never be read. One writer per peer sends in call order, so a photo's header always
 * precedes the photo.
 *
 * The listener is never called with this client's lock held: the transport calls back into the
 * client from its own lock.
 */
class TcpNearbyClient(
    private val platform: LanPlatform,
    private val crypto: SessionCrypto,
    private val listener: NearbyListener,
    private val scope: CoroutineScope
) : NearbyClient {

    private enum class State { PENDING, CONNECTED, CLOSED }

    private class Incoming(val file: WritableIncomingFile, val size: Long) {
        var received = 0L
    }

    private inner class Peer(val id: String, val link: SecureLink) {
        var state = State.PENDING
        var acceptedHere = false
        var acceptedThere = false
        val outbox = Channel<Outbound>(Channel.UNLIMITED)
        val incoming = HashMap<Long, Incoming>()
        /** Photos being sent to this peer, by payload id, until it confirms or either side cancels. */
        val sending = HashMap<Long, Long>()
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

    override fun startAdvertising(name: String, serviceId: String, strategy: NearbyStrategy, onFailure: (String) -> Unit) {
        lock.withLock { ownName = name }
        serverJob = scope.launch {
            try {
                val port = platform.startServer { link -> scope.launch { answer(link) } }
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
                SecureLink.initiate(platform.connect(endpointId), crypto, name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch onFailure("cannot connect: ${e.message}")
            }
            run(Peer(endpointId, link))
        }
    }

    private suspend fun answer(raw: ByteLink) {
        val link = try {
            SecureLink.respond(raw, crypto, lock.withLock { ownName })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            raw.close() // Not our protocol, or a failed handshake: nothing to tell the user.
            return
        }
        run(Peer(lock.withLock { "tcp-${++nextIncoming}" }, link))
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
            (peer.state != State.CLOSED).also { peer.state = State.CLOSED }
        }
        if (wasOpen) listener.onDisconnected(peer.id)
    }

    private fun handle(peer: Peer, message: ByteArray) {
        if (message.isEmpty()) return
        val body = message.copyOfRange(1, message.size)
        when (message[0]) {
            ACCEPT -> {
                val connected = lock.withLock {
                    peer.acceptedThere = true
                    peer.connectIfBothAccepted()
                }
                if (connected) listener.onConnectionResult(peer.id, ConnectionOutcome.Accepted)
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
            peer to peer.connectIfBothAccepted()
        }
        peer.outbox.trySend(Outbound.Message(byteArrayOf(ACCEPT)))
        if (connected) listener.onConnectionResult(endpointId, ConnectionOutcome.Accepted)
    }

    override fun rejectConnection(endpointId: String, onFailure: (String) -> Unit) {
        val peer = lock.withLock {
            peers[endpointId]?.takeIf { it.state == State.PENDING }?.also { it.state = State.CLOSED }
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
            peers.values.toList().also { peers.clear() }.onEach { it.state = State.CLOSED }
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

        const val LEAVE_GRACE_MS = 2_000L

        /** A chunk and its 9-byte prefix fill one [SecureLink] message. */
        const val CHUNK_BYTES = SecureLink.MAX_MESSAGE_BYTES - 9

        fun idMessage(type: Byte, payloadId: Long) = byteArrayOf(type) + longBytes(payloadId)

        fun longBytes(value: Long) = ByteArray(8) { index -> (value ushr (56 - 8 * index)).toByte() }

        fun longAt(bytes: ByteArray, offset: Int): Long =
            (0 until 8).fold(0L) { acc, index -> (acc shl 8) or (bytes[offset + index].toLong() and 0xFF) }
    }
}
