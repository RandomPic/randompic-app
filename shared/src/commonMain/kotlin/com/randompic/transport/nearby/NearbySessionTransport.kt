package com.randompic.transport.nearby

import com.randompic.diagnostics.DiagnosticEvent
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.diagnostics.DisconnectReason
import com.randompic.diagnostics.TransferFailure
import com.randompic.protocol.NetMessage
import com.randompic.protocol.ProtocolCodec
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.MAX_MEDIA_BYTES
import com.randompic.transport.IncomingMediaFilter
import com.randompic.transport.PendingConnection
import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.TransportOperation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/**
 * One service id for the whole app. Advertiser and discoverer must pass byte-identical values or
 * discovery silently finds nothing: the prototype once advertised on "com.randompic.session.<uuid>"
 * while discovering on "com.randompic.session".
 */
const val NEARBY_SERVICE_ID = "com.randompic.session"

/**
 * Spec §3: a star, the host as hub. The game is already one (every guest talks to the host only),
 * and Google documents `P2P_STAR` as the higher-bandwidth strategy, able to move photos to Wi-Fi.
 * Advertiser and discoverer must use the same strategy.
 */
val DEFAULT_NEARBY_STRATEGY = NearbyStrategy.P2P_STAR

/**
 * [SessionTransport] over Nearby Connections (issue #17), ported from the prototype's
 * `NearbySessionTransport` to the contract of ADR 0003:
 * - events go through an unbounded channel: nothing is lost before the controller collects;
 * - no connection is accepted automatically: both users compare the 4-digit code first;
 * - [disconnect] produces no local event, and drops pending handshakes;
 * - failures are typed and name the peer and the photo when there is one.
 *
 * Photos: [sendMedia] sends a [NetMessage.MediaHeader] then the file; the receiver binds them with
 * [MediaPayloadAssembler], whatever their order of arrival. The receiver cancels a file its
 * [IncomingMediaFilter] refuses as soon as the header arrives, and one larger than [MAX_MEDIA_BYTES] as soon
 * as Nearby gives its size; it asks the filter again once the file is bound (issue #22).
 *
 * Shared by both apps (issue #43): Android gives it a Play services client, iOS one over the
 * Nearby Connections Swift SDK. All Nearby access goes through [NearbyClient], so this class runs
 * in tests against a simulated radio. [scope] runs the copy of received files and their deletion,
 * off Nearby's thread. Thread-safe: Nearby calls back on its own thread, the controller calls
 * from another; one reentrant lock guards the bookkeeping.
 */
class NearbySessionTransport(
    newClient: (NearbyListener) -> NearbyClient,
    private val assembler: MediaPayloadAssembler,
    private val scope: CoroutineScope,
    private val strategy: NearbyStrategy = DEFAULT_NEARBY_STRATEGY,
    private val diagnostics: DiagnosticLog = DiagnosticLog.NoOp,
    private val log: (String) -> Unit = {}
) : SessionTransport {

    private val client = newClient(Listener())

    private val channel = Channel<TransportEvent>(Channel.UNLIMITED)
    override val events: Flow<TransportEvent> = channel.receiveAsFlow()

    private val connected = MutableStateFlow<List<String>>(emptyList())
    override val connectedEndpoints: StateFlow<List<String>> = connected.asStateFlow()

    /** Guards every collection below, so that each callback sees and leaves them consistent. */
    private val lock = newReentrantLock()

    /** Endpoints between onConnectionInitiated and their result. */
    private val handshakes = HashSet<String>()

    /** payloadId -> incoming file, until its transfer ends. */
    private val incomingFiles = HashMap<Long, Incoming>()

    /** payloadId -> photo being sent, until every recipient's transfer ends. */
    private val outgoingFiles = HashMap<Long, OutgoingSend>()

    /** (endpointId, payloadId) -> diagnostics of a file transfer in progress. */
    private val transfers = HashMap<Pair<String, Long>, Transfer>()

    private val peerIndices = HashMap<String, Int>()

    /**
     * Counts the calls to [disconnect]. The next session reuses this transport: what a call made
     * for an earlier one still has to say is dropped (contract of ADR 0003).
     */
    @Volatile
    private var session = 0

    @Volatile
    private var mediaFilter: IncomingMediaFilter = IncomingMediaFilter.AcceptAll

    /** Files refused from their header before Nearby announced them: cancelled when they start. */
    private val refusedPayloads = HashSet<Long>()

    private class Incoming(val endpointId: String, val file: IncomingFile)

    private class OutgoingSend(val mediaId: String, val file: OutgoingFile, val remaining: MutableSet<String>)

    /** [startedAtMs] is the diagnostic log's clock, set when the log records the start. */
    private class Transfer(val peerIndex: Int, val sizeBytes: Long, var startedAtMs: Long? = null)

    // --- SessionTransport ----------------------------------------------------------------------

    override fun startAdvertising(displayName: String) =
        client.startAdvertising(displayName, NEARBY_SERVICE_ID, strategy, onFailure(TransportOperation.START_ADVERTISING))

    override fun stopAdvertising() = client.stopAdvertising()

    override fun startDiscovery() =
        client.startDiscovery(NEARBY_SERVICE_ID, strategy, onFailure(TransportOperation.START_DISCOVERY))

    override fun stopDiscovery() = client.stopDiscovery()

    override fun requestConnection(endpointId: String, displayName: String) =
        client.requestConnection(displayName, endpointId, onFailure(TransportOperation.REQUEST_CONNECTION, endpointId))

    override fun acceptConnection(endpointId: String) =
        client.acceptConnection(endpointId, onFailure(TransportOperation.ACCEPT_CONNECTION, endpointId))

    override fun rejectConnection(endpointId: String) =
        client.rejectConnection(endpointId, onFailure(TransportOperation.REJECT_CONNECTION, endpointId))

    override fun send(endpointId: String, message: NetMessage) =
        client.sendBytes(listOf(endpointId), ProtocolCodec.encode(message), onFailure(TransportOperation.SEND, endpointId))

    override fun broadcast(message: NetMessage, except: String?) {
        val targets = connected.value.filter { it != except }
        if (targets.isEmpty()) return
        client.sendBytes(targets, ProtocolCodec.encode(message), onFailure(TransportOperation.BROADCAST))
    }

    override fun sendMedia(endpointIds: List<String>, mediaId: String, uri: String): Unit = lock.withLock {
        if (endpointIds.isEmpty()) return@withLock
        // The photo may have left the gallery since it was imported: report it, do not throw.
        val file = runCatching { client.openFile(uri) }.getOrNull()
            ?: return@withLock fail(TransportOperation.SEND_MEDIA, "cannot read the photo", mediaId = mediaId)
        outgoingFiles[file.payloadId] = OutgoingSend(mediaId, file, endpointIds.toMutableSet())
        val current = session
        // The header goes first so the receiver can bind the file to the photo.
        val header = ProtocolCodec.encode(NetMessage.MediaHeader(mediaId, file.payloadId))
        client.sendBytes(endpointIds, header) { detail ->
            if (current == session) fail(TransportOperation.SEND_MEDIA, detail, mediaId = mediaId)
        }
        client.sendFile(endpointIds, file) { detail ->
            lock.withLock { outgoingFiles.remove(file.payloadId) }?.file?.close()
            if (current == session) fail(TransportOperation.SEND_MEDIA, detail, mediaId = mediaId)
        }
    }

    override fun disconnect(): Unit = lock.withLock {
        // Cleared first: the callbacks Nearby may still deliver for these endpoints are then ignored.
        handshakes.clear()
        connected.value = emptyList()
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        incomingFiles.forEach { (payloadId, incoming) ->
            incoming.file.close()
            assembler.forget(payloadId)
        }
        incomingFiles.clear()
        outgoingFiles.values.forEach { it.file.close() }
        outgoingFiles.clear()
        refusedPayloads.clear()
        transfers.clear()
        peerIndices.clear()
        // Nobody reads this session's events any more; left there, the next one would.
        session++
        while (channel.tryReceive().isSuccess) Unit
    }

    override fun setMediaFilter(filter: IncomingMediaFilter) {
        mediaFilter = filter
    }

    override fun clearReceivedMedia() {
        scope.launch { assembler.clear() }
    }

    // --- Nearby callbacks ----------------------------------------------------------------------

    private inner class Listener : NearbyListener {

        override fun onEndpointFound(endpointId: String, endpointName: String) =
            emit(TransportEvent.EndpointFound(DiscoveredEndpoint(endpointId, endpointName)))

        override fun onEndpointLost(endpointId: String) = emit(TransportEvent.EndpointLost(endpointId))

        override fun onConnectionInitiated(endpointId: String, endpointName: String, authenticationDigits: String): Unit = lock.withLock {
            handshakes += endpointId
            // Deliberately not accepted here: the users compare the digits on both screens first.
            emit(TransportEvent.ConnectionRequested(PendingConnection(endpointId, endpointName, authenticationDigits)))
        }

        override fun onConnectionResult(endpointId: String, outcome: ConnectionOutcome): Unit = lock.withLock {
            // A result for a handshake dropped by disconnect() is stale.
            if (!handshakes.remove(endpointId)) return@withLock
            when (outcome) {
                ConnectionOutcome.Accepted -> {
                    connected.update { if (endpointId in it) it else it + endpointId }
                    diagnostics.record { at -> DiagnosticEvent.PeerConnected(at, peerIndexOf(endpointId)) }
                    emit(TransportEvent.Connected(endpointId))
                }
                ConnectionOutcome.Rejected -> {
                    recordDisconnect(endpointId, DisconnectReason.REJECTED)
                    emit(TransportEvent.ConnectionRejected(endpointId))
                }
                is ConnectionOutcome.Failed -> {
                    recordDisconnect(endpointId, DisconnectReason.TRANSPORT_ERROR)
                    fail(TransportOperation.CONNECT, outcome.detail, endpointId)
                }
            }
        }

        override fun onDisconnected(endpointId: String): Unit = lock.withLock {
            when {
                removeConnected(endpointId) -> {
                    failTransfersWith(endpointId)
                    recordDisconnect(endpointId, DisconnectReason.PEER_LEFT)
                    emit(TransportEvent.Disconnected(endpointId))
                }
                handshakes.remove(endpointId) -> fail(TransportOperation.CONNECT, "peer vanished during the handshake", endpointId)
                // After this device's own disconnect(): no event (ADR 0003).
                else -> Unit
            }
        }

        override fun onBytesReceived(endpointId: String, bytes: ByteArray): Unit = lock.withLock {
            val message = ProtocolCodec.decode(bytes)
            if (message == null) {
                log("Dropped an undecodable or other-version message from $endpointId")
                return@withLock
            }
            mediaFilter.onMessage(endpointId, message)
            when (message) {
                is NetMessage.MediaHeader -> onMediaHeader(endpointId, message)
                is NetMessage.Manifest -> {
                    diagnostics.record { at ->
                        DiagnosticEvent.ManifestReceived(at, peerIndexOf(endpointId), message.mediaIds.size)
                    }
                    emit(TransportEvent.MessageReceived(endpointId, message))
                }
                else -> emit(TransportEvent.MessageReceived(endpointId, message))
            }
        }

        override fun onFileReceived(endpointId: String, payloadId: Long, file: IncomingFile): Unit = lock.withLock {
            if (refusedPayloads.remove(payloadId)) {
                file.close()
                client.cancelPayload(payloadId)
                return@withLock
            }
            incomingFiles[payloadId] = Incoming(endpointId, file)
        }

        override fun onTransferUpdate(endpointId: String, payloadId: Long, status: TransferStatus, totalBytes: Long): Unit = lock.withLock {
            val incoming = incomingFiles.containsKey(payloadId)
            val outgoing = outgoingFiles[payloadId]
            if (!incoming && outgoing == null) return@withLock // a message's bytes, or a transfer dropped by disconnect()
            if (incoming && totalBytes > MAX_MEDIA_BYTES) {
                return@withLock refuse(endpointId, payloadId, assembler.pendingMediaId(payloadId), "file too large: $totalBytes bytes")
            }

            val key = endpointId to payloadId
            val transfer = transfers.getOrPut(key) {
                Transfer(peerIndexOf(endpointId), totalBytes).also { started ->
                    diagnostics.record { at ->
                        started.startedAtMs = at
                        DiagnosticEvent.MediaTransferStarted(at, started.peerIndex, totalBytes)
                    }
                }
            }
            if (status == TransferStatus.IN_PROGRESS) return@withLock
            transfers.remove(key)
            val succeeded = status == TransferStatus.SUCCESS
            recordTransferEnd(transfer, status)

            if (outgoing != null) {
                // Already failed when the peer left, if it did.
                if (!outgoing.remaining.remove(endpointId)) return@withLock
                if (outgoing.remaining.isEmpty()) outgoingFiles.remove(payloadId)?.file?.close()
                if (!succeeded) fail(TransportOperation.SEND_MEDIA, "transfer $status", endpointId, outgoing.mediaId)
                return@withLock
            }
            val file = incomingFiles.remove(payloadId)?.file ?: return@withLock
            if (succeeded) {
                val current = session
                scope.launch { completeIncomingFile(endpointId, payloadId, file, current) }
            } else {
                val mediaId = assembler.pendingMediaId(payloadId)
                file.close()
                assembler.forget(payloadId)
                fail(TransportOperation.RECEIVE_MEDIA, "transfer $status", endpointId, mediaId)
            }
        }
    }

    private fun completeIncomingFile(endpointId: String, payloadId: Long, file: IncomingFile, current: Int) {
        try {
            val result = assembler.onFileComplete(payloadId, file)
            // Copied while this device left: someone else's photo must not outlive the session.
            val left = lock.withLock { (current != session).also { if (it) dropCompleted(payloadId, result) } }
            if (left) return
            when (result) {
                is Assembled.Bound -> deliver(endpointId, result.mediaId, result.localUri)
                is Assembled.Orphan -> Unit // claimed when its header arrives
                is Assembled.Failed -> {
                    val mediaId = assembler.pendingMediaId(payloadId)
                    assembler.forget(payloadId)
                    fail(TransportOperation.RECEIVE_MEDIA, result.reason, endpointId, mediaId)
                }
            }
        } finally {
            file.close()
        }
    }

    private fun dropCompleted(payloadId: Long, result: Assembled) {
        assembler.forget(payloadId)
        if (result is Assembled.Bound) assembler.discard(result.localUri)
    }

    // --- Incoming photos (issue #22) ------------------------------------------------------------

    private fun onMediaHeader(endpointId: String, header: NetMessage.MediaHeader): Unit = lock.withLock {
        if (!mediaFilter.accepts(endpointId, header.mediaId)) {
            return@withLock refuse(endpointId, header.payloadId, header.mediaId, "file not expected")
        }
        // The file may already be here: the header claims it.
        assembler.onHeader(header.mediaId, header.payloadId)?.let { uri -> deliver(endpointId, header.mediaId, uri) }
    }

    /** Cancels an unwanted file wherever it is: not started yet, in flight, or parked unclaimed. */
    private fun refuse(endpointId: String, payloadId: Long, mediaId: String?, reason: String): Unit = lock.withLock {
        val incoming = incomingFiles.remove(payloadId)
        if (incoming == null) {
            refusedPayloads += payloadId
        } else {
            incoming.file.close()
            client.cancelPayload(payloadId)
        }
        transfers.remove(endpointId to payloadId)
        assembler.forget(payloadId)
        fail(TransportOperation.RECEIVE_MEDIA, reason, endpointId, mediaId)
    }

    /** Hands a bound photo over, unless the round moved on while it travelled. */
    private fun deliver(endpointId: String, mediaId: String, localUri: String) {
        if (mediaFilter.accepts(endpointId, mediaId)) {
            emit(TransportEvent.MediaReceived(endpointId, mediaId, localUri))
        } else {
            assembler.discard(localUri)
            fail(TransportOperation.RECEIVE_MEDIA, "file no longer expected", endpointId, mediaId)
        }
    }

    // --- Helpers -------------------------------------------------------------------------------

    /**
     * Fails every transfer with a peer that just left. Nearby does not document a transfer update
     * for a file in flight when its endpoint disconnects, so the controller would otherwise wait
     * for a photo that will never come (contract of ADR 0003, issue #74).
     */
    private fun failTransfersWith(endpointId: String): Unit = lock.withLock {
        transfers.keys.removeAll { it.first == endpointId }
        incomingFiles.filterValues { it.endpointId == endpointId }.keys.forEach { payloadId ->
            val incoming = incomingFiles.remove(payloadId) ?: return@forEach
            val mediaId = assembler.pendingMediaId(payloadId)
            incoming.file.close()
            assembler.forget(payloadId)
            fail(TransportOperation.RECEIVE_MEDIA, "peer left during the transfer", endpointId, mediaId)
        }
        // A copy: the photos that failed for everyone leave the map meanwhile.
        outgoingFiles.toList().forEach { (payloadId, outgoing) ->
            if (!outgoing.remaining.remove(endpointId)) return@forEach
            if (outgoing.remaining.isEmpty()) outgoingFiles.remove(payloadId)?.file?.close()
            fail(TransportOperation.SEND_MEDIA, "peer left during the transfer", endpointId, outgoing.mediaId)
        }
    }

    private fun recordTransferEnd(transfer: Transfer, status: TransferStatus) {
        if (status == TransferStatus.SUCCESS) {
            diagnostics.record { at ->
                val duration = transfer.startedAtMs?.let { (at - it).coerceAtLeast(0) } ?: 0
                DiagnosticEvent.MediaTransferCompleted(at, transfer.peerIndex, transfer.sizeBytes, duration)
            }
        } else {
            val reason = if (status == TransferStatus.CANCELED) TransferFailure.CANCELLED else TransferFailure.IO_ERROR
            diagnostics.record { at -> DiagnosticEvent.MediaTransferFailed(at, transfer.peerIndex, transfer.sizeBytes, reason) }
        }
    }

    private fun recordDisconnect(endpointId: String, reason: DisconnectReason) =
        diagnostics.record { at -> DiagnosticEvent.PeerDisconnected(at, peerIndexOf(endpointId), reason) }

    /** A stable small number per peer for diagnostics, which never hold endpoint ids. */
    private fun peerIndexOf(endpointId: String): Int = lock.withLock { peerIndices.getOrPut(endpointId) { peerIndices.size } }

    private fun removeConnected(endpointId: String): Boolean {
        while (true) {
            val current = connected.value
            if (endpointId !in current) return false
            if (connected.compareAndSet(current, current - endpointId)) return true
        }
    }

    private fun onFailure(operation: TransportOperation, endpointId: String? = null): (String) -> Unit =
        session.let { current -> { detail -> if (current == session) fail(operation, detail, endpointId) } }

    private fun fail(operation: TransportOperation, detail: String, endpointId: String? = null, mediaId: String? = null) {
        log("$operation failed: $detail")
        emit(TransportEvent.Failure(operation, detail, endpointId, mediaId))
    }

    private fun emit(event: TransportEvent) {
        channel.trySend(event)
    }
}
