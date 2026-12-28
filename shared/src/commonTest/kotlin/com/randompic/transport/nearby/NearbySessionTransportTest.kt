package com.randompic.transport.nearby

import com.randompic.diagnostics.DiagnosticEvent
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.protocol.NetMessage
import com.randompic.protocol.ProtocolCodec
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.TransportEvent
import com.randompic.transport.TransportEvent.Failure
import com.randompic.transport.TransportOperation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Nearby transport of both apps over [FakeNearbyRadio]: the contract of ADR 0003 and the
 * prototype's fixes, without a phone, on the JVM and on the iOS simulator. What needs real Play
 * services is in Android's instrumented tests.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NearbySessionTransportTest {

    private val radio = FakeNearbyRadio()
    private val scope = TestScope(UnconfinedTestDispatcher())

    private inner class Phone(name: String, val diagnostics: DiagnosticLog = DiagnosticLog.NoOp) {
        lateinit var client: FakeNearbyClient
        val files = InMemoryMediaFiles("received-$name")
        val transport = NearbySessionTransport(
            newClient = { listener -> radio.newClient(name)(listener).also { client = it } },
            assembler = MediaPayloadAssembler(files),
            scope = scope,
            diagnostics = diagnostics
        )
        val events = mutableListOf<TransportEvent>()

        init {
            client.readReceived = files::bytesAt
        }

        fun collect() {
            scope.backgroundScope.launch { transport.events.collect { events += it } }
        }

        inline fun <reified T : TransportEvent> last(): T = events.filterIsInstance<T>().last()
    }

    private fun connectedPair(): Pair<Phone, Phone> {
        val host = Phone("host").apply { collect() }
        val guest = Phone("guest").apply { collect() }
        host.transport.startAdvertising("Host")
        guest.transport.startDiscovery()
        guest.transport.requestConnection("host", "Guest")
        host.transport.acceptConnection("guest")
        guest.transport.acceptConnection("host")
        return host to guest
    }

    @Test
    fun eventsBeforeTheCollectorStartsAreKept() = runTest {
        val host = Phone("host")
        val guest = Phone("guest")
        host.transport.startAdvertising("Host")
        guest.transport.startDiscovery()

        guest.collect()

        assertEquals(listOf<TransportEvent>(TransportEvent.EndpointFound(DiscoveredEndpoint("host", "Host"))), guest.events)
    }

    @Test
    fun advertisingAndDiscoveryUseTheSameServiceIdAndTheSpecStrategy() {
        val host = Phone("host")
        val guest = Phone("guest")
        host.transport.startAdvertising("Host")
        guest.transport.startDiscovery()

        assertEquals(NEARBY_SERVICE_ID, host.client.serviceId)
        assertEquals(host.client.serviceId, guest.client.serviceId)
        assertEquals(NearbyStrategy.P2P_STAR, host.client.strategy)
        assertEquals(host.client.strategy, guest.client.strategy)
    }

    @Test
    fun aRequestShowsTheSameDigitsOnBothSidesAndIsNeverAcceptedAutomatically() {
        val host = Phone("host").apply { collect() }
        val guest = Phone("guest").apply { collect() }
        host.transport.startAdvertising("Host")
        guest.transport.requestConnection("host", "Guest")

        val onHost = host.last<TransportEvent.ConnectionRequested>().pending
        val onGuest = guest.last<TransportEvent.ConnectionRequested>().pending
        assertEquals("Guest", onHost.endpointName)
        assertEquals(onHost.authenticationDigits, onGuest.authenticationDigits)
        assertEquals(emptyList(), host.client.accepted + guest.client.accepted)
        assertEquals(emptyList(), host.transport.connectedEndpoints.value)
    }

    @Test
    fun bothSidesAcceptingConnects() {
        val (host, guest) = connectedPair()

        assertEquals(listOf("guest"), host.transport.connectedEndpoints.value)
        assertEquals(listOf("host"), guest.transport.connectedEndpoints.value)
        assertEquals(TransportEvent.Connected("host"), guest.events.last())
    }

    @Test
    fun aRejectionReachesBothSides() {
        val host = Phone("host").apply { collect() }
        val guest = Phone("guest").apply { collect() }
        host.transport.startAdvertising("Host")
        guest.transport.requestConnection("host", "Guest")
        host.transport.rejectConnection("guest")

        assertEquals(TransportEvent.ConnectionRejected("guest"), host.events.last())
        assertEquals(TransportEvent.ConnectionRejected("host"), guest.events.last())
    }

    @Test
    fun aFailedConnectionIsATypedFailureNamingThePeer() {
        val phone = Phone("guest").apply { collect() }
        phone.client.listener.onConnectionInitiated("host", "Host", "1111")
        phone.client.listener.onConnectionResult("host", ConnectionOutcome.Failed("STATUS_ERROR (13)"))

        assertEquals(Failure(TransportOperation.CONNECT, "STATUS_ERROR (13)", endpointId = "host"), phone.events.last())
    }

    @Test
    fun aPeerVanishingDuringTheHandshakeIsAConnectFailure() {
        val phone = Phone("guest").apply { collect() }
        phone.client.listener.onConnectionInitiated("host", "Host", "1111")
        phone.client.listener.onDisconnected("host")

        val failure = phone.last<Failure>()
        assertEquals(TransportOperation.CONNECT to "host", failure.operation to failure.endpointId)
    }

    @Test
    fun aRequestToAnUnknownEndpointIsAFailure() {
        val guest = Phone("guest").apply { collect() }
        guest.transport.requestConnection("nobody", "Guest")

        assertEquals(Failure(TransportOperation.REQUEST_CONNECTION, "STATUS_ENDPOINT_UNKNOWN (8011)", "nobody"), guest.events.last())
    }

    @Test
    fun messagesTravelThroughTheProtocolCodec() {
        val (host, guest) = connectedPair()
        val hello = NetMessage.Hello("p2", "Guest", isHost = false)
        guest.transport.send("host", hello)

        assertEquals(TransportEvent.MessageReceived("guest", hello), host.events.last())
    }

    @Test
    fun broadcastSkipsTheExcludedPeer() {
        val host = Phone("host").apply { collect() }
        val guests = listOf("g1", "g2").map { id -> Phone(id).apply { collect() } }
        host.transport.startAdvertising("Host")
        guests.forEach { guest ->
            guest.transport.requestConnection("host", "Guest")
            host.transport.acceptConnection(guest.client.endpointId)
            guest.transport.acceptConnection("host")
        }
        host.transport.broadcast(NetMessage.RequestMedia("m1"), except = "g1")

        assertTrue(guests[0].events.none { it is TransportEvent.MessageReceived })
        assertEquals(TransportEvent.MessageReceived("host", NetMessage.RequestMedia("m1")), guests[1].events.last())
    }

    @Test
    fun aSendNearbyRefusesIsAFailureNamingThePeer() {
        val guest = Phone("guest").apply { collect() }
        guest.transport.send("host", NetMessage.RequestMedia("m1"))

        assertEquals(Failure(TransportOperation.SEND, "STATUS_ENDPOINT_UNKNOWN (8011)", "host"), guest.events.last())
    }

    @Test
    fun undecodableBytesAreDroppedAndHeadersAreNotSurfaced() {
        val phone = Phone("host").apply { collect() }
        phone.client.listener.onBytesReceived("guest", "not a message".encodeToByteArray())
        phone.client.listener.onBytesReceived("guest", ProtocolCodec.encode(NetMessage.MediaHeader("m1", 5)))

        assertEquals(emptyList(), phone.events)
    }

    @Test
    fun aPhotoArrivesBoundToItsMediaIdWithItsBytes() {
        val (host, guest) = connectedPair()
        val photo = ByteArray(10_000) { (it % 251).toByte() }
        host.client.photos["content://photos/1"] = photo
        host.transport.sendMedia(listOf("guest"), "m1", "content://photos/1")

        val received = guest.last<TransportEvent.MediaReceived>()
        assertEquals("host" to "m1", received.endpointId to received.mediaId)
        assertContentEquals(photo, guest.files.bytesAt(received.localUri))
    }

    @Test
    fun aPhotoThatOvertakesItsHeaderIsStillBound() {
        val (host, guest) = connectedPair()
        radio.filesOvertakeMessages = true
        host.client.photos["content://photos/1"] = byteArrayOf(1, 2, 3)
        host.transport.sendMedia(listOf("guest"), "m1", "content://photos/1")

        val received = guest.last<TransportEvent.MediaReceived>()
        assertEquals("m1", received.mediaId)
        assertContentEquals(byteArrayOf(1, 2, 3), guest.files.bytesAt(received.localUri))
    }

    @Test
    fun aReceivedPhotoCanBeRelayedFromWhereItLanded() {
        val (host, guest) = connectedPair()
        guest.client.photos["content://photos/g"] = byteArrayOf(9, 9)
        guest.transport.sendMedia(listOf("host"), "g1", "content://photos/g")
        val landed = host.last<TransportEvent.MediaReceived>().localUri

        host.transport.sendMedia(listOf("guest"), "g1", landed)

        assertEquals("g1", guest.last<TransportEvent.MediaReceived>().mediaId)
    }

    @Test
    fun anUnreadablePhotoIsASendFailureNamingIt() {
        val (host, _) = connectedPair()
        host.transport.sendMedia(listOf("guest"), "m1", "content://photos/deleted")

        assertEquals(Failure(TransportOperation.SEND_MEDIA, "cannot read the photo", mediaId = "m1"), host.events.last())
    }

    @Test
    fun sendingAPhotoToNobodyDoesNothing() {
        val host = Phone("host").apply { collect() }
        host.transport.sendMedia(emptyList(), "m1", "content://photos/deleted")

        assertEquals(emptyList(), host.events)
    }

    @Test
    fun aFailedTransferIsReportedOnBothSidesWithThePhotoAndNothingArrives() {
        val (host, guest) = connectedPair()
        host.client.photos["content://photos/1"] = byteArrayOf(1)
        radio.nextTransferStatus = TransferStatus.FAILURE
        host.transport.sendMedia(listOf("guest"), "m1", "content://photos/1")

        assertEquals(Failure(TransportOperation.SEND_MEDIA, "transfer FAILURE", "guest", "m1"), host.events.last())
        assertEquals(Failure(TransportOperation.RECEIVE_MEDIA, "transfer FAILURE", "host", "m1"), guest.events.last())
        assertTrue(guest.events.none { it is TransportEvent.MediaReceived })
        assertEquals(emptyList(), guest.files.names())
    }

    @Test
    fun anUnreadableIncomingFileIsAReceiveFailure() {
        val phone = Phone("guest").apply { collect() }
        val listener = phone.client.listener
        listener.onBytesReceived("host", ProtocolCodec.encode(NetMessage.MediaHeader("m1", 7)))
        listener.onFileReceived("host", 7, FakeIncomingFile(null))
        listener.onTransferUpdate("host", 7, TransferStatus.SUCCESS, 10)

        assertEquals(Failure(TransportOperation.RECEIVE_MEDIA, "payload had no readable source", "host", "m1"), phone.events.last())
    }

    @Test
    fun clearReceivedMediaDeletesThePhotosOfOthers() {
        val (host, guest) = connectedPair()
        host.client.photos["content://photos/1"] = byteArrayOf(1)
        host.transport.sendMedia(listOf("guest"), "m1", "content://photos/1")

        guest.transport.clearReceivedMedia()

        assertEquals(emptyList(), guest.files.names())
    }

    @Test
    fun thePeerLeavingIsADisconnection() {
        val (host, guest) = connectedPair()
        guest.transport.disconnect()

        assertEquals(TransportEvent.Disconnected("guest"), host.events.last())
        assertEquals(emptyList(), host.transport.connectedEndpoints.value)
    }

    @Test
    fun disconnectStopsEverythingAndProducesNoLocalEvent() {
        val (host, guest) = connectedPair()
        guest.transport.startDiscovery()
        val before = guest.events.size
        guest.transport.disconnect()

        assertEquals(before, guest.events.size) // the radio called back onDisconnected locally
        assertEquals(emptyList(), guest.transport.connectedEndpoints.value)
        assertEquals(false, guest.client.discovering)
        assertEquals(1, guest.client.stoppedAllEndpoints)
        assertEquals(listOf("guest"), host.events.filterIsInstance<TransportEvent.Disconnected>().map { it.endpointId })
    }

    @Test
    fun aHandshakeResultAfterDisconnectIsIgnored() {
        val phone = Phone("guest").apply { collect() }
        phone.client.listener.onConnectionInitiated("host", "Host", "1111")
        val before = phone.events.size
        phone.transport.disconnect()
        phone.client.listener.onConnectionResult("host", ConnectionOutcome.Accepted)

        assertEquals(before, phone.events.size)
        assertEquals(emptyList(), phone.transport.connectedEndpoints.value)
    }

    @Test
    fun aPeerLeavingWithSeveralPhotosOnTheirWayFailsThemAll() {
        val (host, _) = connectedPair()
        repeat(3) { n ->
            host.client.photos["content://photos/$n"] = ByteArray(42)
            radio.holdNextFile("host", "guest")
            host.transport.sendMedia(listOf("guest"), "m$n", "content://photos/$n")
        }

        radio.loseLink("host", "guest")

        val failed = host.events.filterIsInstance<Failure>().filter { it.operation == TransportOperation.SEND_MEDIA }
        assertEquals(setOf<String?>("m0", "m1", "m2"), failed.map { it.mediaId }.toSet())
        assertEquals(TransportEvent.Disconnected("guest"), host.events.last())
    }

    @Test
    fun whatALeftSessionStillReportsNeverReachesTheNextOne() {
        val phone = Phone("guest")
        phone.client.answersLate = true
        phone.transport.requestConnection("nobody", "Guest")
        phone.client.listener.onEndpointFound("old", "Old host")

        phone.transport.disconnect()
        phone.client.answerNow() // the refusal comes once the player has given up
        phone.collect() // the next session

        assertEquals(emptyList(), phone.events)
    }

    @Test
    fun aPhotoStillBeingCopiedWhenThisPlayerLeavesIsDeleted() {
        val (host, guest) = connectedPair()
        host.client.photos["content://photos/1"] = ByteArray(42)
        // The player leaves while the photo is written: the last moment before it is delivered.
        guest.files.imageCheck = {
            guest.transport.disconnect()
            true
        }
        val before = guest.events.size

        host.transport.sendMedia(listOf("guest"), "m1", "content://photos/1")

        assertEquals(emptyList(), guest.files.names())
        assertEquals(before, guest.events.size)
    }

    @Test
    fun transferDiagnosticsUseTheLogClock() {
        val log = SteppingLog()
        val host = Phone("host").apply { collect() }
        val guest = Phone("guest", diagnostics = log).apply { collect() }
        host.transport.startAdvertising("Host")
        guest.transport.requestConnection("host", "Guest")
        host.transport.acceptConnection("guest")
        guest.transport.acceptConnection("host")
        host.client.photos["content://photos/1"] = ByteArray(42)
        host.transport.sendMedia(listOf("guest"), "m1", "content://photos/1")

        val started = log.events.filterIsInstance<DiagnosticEvent.MediaTransferStarted>().single()
        val completed = log.events.filterIsInstance<DiagnosticEvent.MediaTransferCompleted>().single()
        assertEquals(42, completed.sizeBytes)
        assertEquals(completed.atMs - started.atMs, completed.durationMs)
    }

    @Test
    fun aPeerLeavingMidTransferFailsThePhotoOnceEvenIfNearbyReportsItLater() {
        val (host, guest) = connectedPair()
        host.client.photos["content://photos/1"] = ByteArray(42)
        radio.holdNextFile("host", "guest")
        host.transport.sendMedia(listOf("guest"), "m1", "content://photos/1")

        radio.loseLink("host", "guest")
        assertEquals(1, host.events.filterIsInstance<Failure>().size, "failed as soon as the peer left")
        assertEquals(1, guest.events.filterIsInstance<Failure>().size, "failed as soon as the peer left")
        // A late update for the same file, should Nearby send one after the disconnection.
        host.client.listener.onTransferUpdate("guest", 1_000L, TransferStatus.FAILURE, 42)
        guest.client.listener.onTransferUpdate("host", 1_000L, TransferStatus.FAILURE, 42)

        val sent = host.events.filterIsInstance<Failure>().single()
        assertEquals(listOf(TransportOperation.SEND_MEDIA, "guest", "m1"), listOf(sent.operation, sent.endpointId, sent.mediaId))
        val received = guest.events.filterIsInstance<Failure>().single()
        assertEquals(listOf(TransportOperation.RECEIVE_MEDIA, "host", "m1"), listOf(received.operation, received.endpointId, received.mediaId))
    }

    /** A log whose clock moves 10 ms per event. The prototype mixed it with System.nanoTime. */
    private class SteppingLog : DiagnosticLog {
        val events = mutableListOf<DiagnosticEvent>()
        override fun record(event: (atMs: Long) -> DiagnosticEvent) {
            events += event(events.size * 10L + 1_000_000L)
        }
        override fun snapshot() = events.toList()
    }
}
