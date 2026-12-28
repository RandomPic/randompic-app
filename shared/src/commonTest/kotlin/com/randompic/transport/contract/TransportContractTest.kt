@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.transport.contract

import com.randompic.protocol.NetMessage
import com.randompic.transport.IncomingMediaFilter
import com.randompic.transport.MAX_MEDIA_BYTES
import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.TransportEvent.Connected
import com.randompic.transport.TransportEvent.ConnectionRejected
import com.randompic.transport.TransportEvent.ConnectionRequested
import com.randompic.transport.TransportEvent.Disconnected
import com.randompic.transport.TransportEvent.EndpointFound
import com.randompic.transport.TransportEvent.Failure
import com.randompic.transport.TransportEvent.MediaReceived
import com.randompic.transport.TransportEvent.MessageReceived
import com.randompic.transport.TransportOperation
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/**
 * The contract of [SessionTransport] (ADR 0003), written once and run against every
 * implementation: the fake transport, Nearby on Android, the iOS transport, TCP. A subclass only
 * says how to build a room of phones over its simulated radio ([newRoom]); how to plug in a new
 * transport is in ADR 0003.
 *
 * The tests learn endpoint ids from events, as a session controller does, and never assume their
 * shape. They check outcomes, not timing: every step ends with `advanceUntilIdle()`.
 */
abstract class TransportContractTest {

    /** A new, empty room whose phones run on [scope]. */
    protected abstract fun newRoom(scope: TestScope): TransportContractRoom

    // --- Handshake -----------------------------------------------------------------------------

    @Test
    fun eventsEmittedBeforeCollectionStartsAreKept() = contract {
        val host = phone("host")
        val guest = phone("guest", collect = false)
        host.transport.startAdvertising("Host")
        guest.transport.startDiscovery()
        settle()

        guest.collect()
        settle()

        assertEquals(listOf("Host"), guest.ofType<EndpointFound>().map { it.endpoint.endpointName })
    }

    @Test
    fun discoveryFindsAnAdvertiserThatStartsLater() = contract {
        val host = phone("host")
        val guest = phone("guest")
        guest.transport.startDiscovery()
        host.transport.startAdvertising("Host")
        settle()

        assertEquals(listOf("Host"), guest.ofType<EndpointFound>().map { it.endpoint.endpointName })
    }

    @Test
    fun bothSidesSeeTheSameFourDigitCodeAndNothingConnectsYet() = contract {
        val (host, guest) = pendingPair()

        val onHost = host.ofType<ConnectionRequested>().single().pending
        val onGuest = guest.ofType<ConnectionRequested>().single().pending
        assertTrue(Regex("""\d{4}""").matches(onHost.authenticationDigits), onHost.authenticationDigits)
        assertEquals(onHost.authenticationDigits, onGuest.authenticationDigits)
        assertEquals("Guest", onHost.endpointName)
        assertEquals("Host", onGuest.endpointName)
        assertNoConnection(host, guest)
    }

    @Test
    fun theGuestAcceptingAloneConnectsNobody() = contract {
        val (host, guest) = pendingPair()
        guest.transport.acceptConnection(guest.peerId())
        settle()

        assertNoConnection(host, guest)
    }

    @Test
    fun theHostAcceptingAloneConnectsNobody() = contract {
        val (host, guest) = pendingPair()
        host.transport.acceptConnection(host.peerId())
        settle()

        assertNoConnection(host, guest)
    }

    @Test
    fun noMessageGoesThroughBeforeBothSidesAccept() = contract {
        val (host, guest) = pendingPair()
        guest.transport.send(guest.peerId(), hello)
        settle()

        assertEquals(emptyList(), host.ofType<MessageReceived>())
        assertEquals(guest.peerId(), guest.ofType<Failure>().single { it.operation == TransportOperation.SEND }.endpointId)
    }

    @Test
    fun bothSidesAcceptingConnectsBoth() = contract {
        val (host, guest) = connectedPair()

        assertEquals(listOf(Connected(host.peerId())), host.ofType<Connected>())
        assertEquals(listOf(Connected(guest.peerId())), guest.ofType<Connected>())
        assertEquals(listOf(host.peerId()), host.transport.connectedEndpoints.value)
        assertEquals(listOf(guest.peerId()), guest.transport.connectedEndpoints.value)
    }

    @Test
    fun aRejectionByEitherSideEndsTheHandshakeOnBoth() = contract {
        for (hostRejects in listOf(true, false)) {
            val (host, guest) = pendingPair(if (hostRejects) "host-a" else "host-b", if (hostRejects) "guest-a" else "guest-b")
            val rejecter = if (hostRejects) host else guest
            rejecter.transport.rejectConnection(rejecter.peerId())
            settle()
            host.transport.acceptConnection(host.peerId())
            guest.transport.acceptConnection(guest.peerId())
            settle()

            assertEquals(listOf(ConnectionRejected(host.peerId())), host.ofType<ConnectionRejected>(), "hostRejects=$hostRejects")
            assertEquals(listOf(ConnectionRejected(guest.peerId())), guest.ofType<ConnectionRejected>(), "hostRejects=$hostRejects")
            assertNoConnection(host, guest)
        }
    }

    // --- Messages ------------------------------------------------------------------------------

    @Test
    fun messagesArriveOnceAndInOrderOnEachLink() = contract {
        val (host, guest) = connectedPair()
        val votes = List(20) { NetMessage.VoteCast("p2", elapsedMs = it.toLong()) }
        votes.forEach { guest.transport.send(guest.peerId(), it) }
        host.transport.send(host.peerId(), hello)
        settle()

        assertEquals(votes.map { MessageReceived(host.peerId(), it) }, host.ofType<MessageReceived>())
        assertEquals(listOf(MessageReceived(guest.peerId(), hello)), guest.ofType<MessageReceived>())
    }

    @Test
    fun broadcastReachesEveryConnectedPeerButTheExcludedOne() = contract {
        val host = phone("host")
        host.transport.startAdvertising("Host")
        val guests = List(3) { index -> phone("guest-$index").also { join(host, it, "Guest $index") } }
        val excluded = guests[0]
        val bye = NetMessage.Bye("host left")

        host.transport.broadcast(bye, except = host.idOf(excluded))
        settle()

        assertEquals(emptyList(), excluded.ofType<MessageReceived>())
        guests.drop(1).forEach { assertEquals(listOf(MessageReceived(it.peerId(), bye)), it.ofType<MessageReceived>()) }
    }

    @Test
    fun sendingToAPeerThatLeftFailsWithItsEndpointId() = contract {
        val (host, guest) = connectedPair()
        guest.transport.disconnect()
        settle()

        host.transport.send(host.peerId(), hello)
        settle()

        assertEquals(host.peerId(), host.ofType<Failure>().single { it.operation == TransportOperation.SEND }.endpointId)
    }

    // --- Photos --------------------------------------------------------------------------------

    @Test
    fun eachPhotoArrivesWholeAndBoundToItsMediaId() = contract {
        val (host, guest) = connectedPair()
        val first = guest.harness.addPhoto(photo(1))
        val second = guest.harness.addPhoto(photo(2))
        guest.transport.sendMedia(listOf(guest.peerId()), "m1", first)
        guest.transport.sendMedia(listOf(guest.peerId()), "m2", second)
        settle()

        val received = host.ofType<MediaReceived>().associateBy { it.mediaId }
        assertEquals(setOf("m1", "m2"), received.keys)
        assertTrue(received.values.all { it.endpointId == host.peerId() })
        assertContentEquals(photo(1), host.harness.readReceived(received.getValue("m1").localUri))
        assertContentEquals(photo(2), host.harness.readReceived(received.getValue("m2").localUri))
        assertEquals(emptyList(), host.ofType<Failure>() + guest.ofType<Failure>())
    }

    @Test
    fun clearReceivedMediaDeletesEveryReceivedPhoto() = contract {
        val (host, guest) = connectedPair()
        guest.transport.sendMedia(listOf(guest.peerId()), "m1", guest.harness.addPhoto(photo(1)))
        settle()
        val localUri = host.ofType<MediaReceived>().single().localUri

        host.transport.clearReceivedMedia()
        settle()

        assertNull(host.harness.readReceived(localUri))
    }

    @Test
    fun aFileTheReceiverRefusesFailsOnBothSidesAndIsNeverStored() = contract {
        val (host, guest) = connectedPair()
        host.transport.setMediaFilter { endpointId, mediaId -> endpointId == host.peerId() && mediaId == "wanted" }
        guest.transport.sendMedia(listOf(guest.peerId()), "unwanted", guest.harness.addPhoto(photo(1)))
        guest.transport.sendMedia(listOf(guest.peerId()), "wanted", guest.harness.addPhoto(photo(2)))
        settle()

        assertEquals(listOf("wanted"), host.ofType<MediaReceived>().map { it.mediaId })
        assertFailed(host, TransportOperation.RECEIVE_MEDIA, host.peerId(), "unwanted")
        assertFailed(guest, TransportOperation.SEND_MEDIA, guest.peerId(), "unwanted")
    }

    @Test
    fun theFilterHearsAMessageBeforeItJudgesTheFileSentAfterIt() = contract {
        val (host, guest) = connectedPair()
        host.transport.setMediaFilter(object : IncomingMediaFilter {
            private var announced: String? = null
            override fun accepts(endpointId: String, mediaId: String) = mediaId == announced
            override fun onMessage(endpointId: String, message: NetMessage) {
                assertEquals(host.peerId(), endpointId)
                if (message is NetMessage.RequestMedia) announced = message.mediaId
            }
        })
        guest.transport.send(guest.peerId(), NetMessage.RequestMedia("m1"))
        guest.transport.sendMedia(listOf(guest.peerId()), "m1", guest.harness.addPhoto(photo(1)))
        settle()

        assertEquals(listOf("m1"), host.ofType<MediaReceived>().map { it.mediaId })
    }

    @Test
    fun aFileOverTheSizeLimitIsCancelled() = contract {
        val (host, guest) = connectedPair()
        val tooLarge = ByteArray((MAX_MEDIA_BYTES + 1).toInt())
        guest.transport.sendMedia(listOf(guest.peerId()), "huge", guest.harness.addPhoto(tooLarge))
        settle()

        assertEquals(emptyList(), host.ofType<MediaReceived>())
        assertFailed(host, TransportOperation.RECEIVE_MEDIA, host.peerId(), "huge")
        assertFailed(guest, TransportOperation.SEND_MEDIA, guest.peerId(), "huge")
    }

    @Test
    fun aFileAtTheSizeLimitArrives() = contract {
        val (host, guest) = connectedPair()
        guest.transport.sendMedia(listOf(guest.peerId()), "big", guest.harness.addPhoto(ByteArray(MAX_MEDIA_BYTES.toInt())))
        settle()

        assertEquals(listOf("big"), host.ofType<MediaReceived>().map { it.mediaId })
    }

    @Test
    fun anUnreadablePhotoFailsWithItsMediaId() = contract {
        val (host, guest) = connectedPair()
        guest.transport.sendMedia(listOf(guest.peerId()), "m9", guest.harness.missingPhotoUri())
        settle()

        val failure = guest.ofType<Failure>().single()
        assertEquals(TransportOperation.SEND_MEDIA to "m9", failure.operation to failure.mediaId)
        assertEquals(emptyList(), host.ofType<MediaReceived>())
    }

    @Test
    fun aSenderLeavingDuringATransferFailsItOnTheReceiver() = contract {
        val (host, guest) = connectedPair()
        room.holdNextTransfer(guest.harness, host.harness)
        guest.transport.sendMedia(listOf(guest.peerId()), "m1", guest.harness.addPhoto(photo(1)))
        val mark = guest.events.size

        guest.transport.disconnect()
        settle()

        assertEquals(emptyList(), host.ofType<MediaReceived>())
        assertTrue(Disconnected(host.peerId()) in host.events, "host events: ${host.events}")
        assertFailed(host, TransportOperation.RECEIVE_MEDIA, host.peerId(), "m1")
        assertEquals(emptyList(), guest.events.drop(mark))
    }

    @Test
    fun aReceiverLeavingDuringATransferFailsItOnTheSender() = contract {
        val (host, guest) = connectedPair()
        room.holdNextTransfer(guest.harness, host.harness)
        guest.transport.sendMedia(listOf(guest.peerId()), "m1", guest.harness.addPhoto(photo(1)))

        host.transport.disconnect()
        settle()

        assertTrue(Disconnected(guest.peerId()) in guest.events, "guest events: ${guest.events}")
        assertFailed(guest, TransportOperation.SEND_MEDIA, guest.peerId(), "m1")
        assertEquals(emptyList(), host.ofType<MediaReceived>())
    }

    // --- Leaving -------------------------------------------------------------------------------

    @Test
    fun disconnectGivesNoLocalEventAndTellsThePeer() = contract {
        val (host, guest) = connectedPair()
        val mark = guest.events.size

        guest.transport.disconnect()
        settle()

        assertEquals(emptyList(), guest.events.drop(mark))
        assertEquals(emptyList(), guest.transport.connectedEndpoints.value)
        assertEquals(listOf(Disconnected(host.peerId())), host.ofType<Disconnected>())
        assertEquals(emptyList(), host.transport.connectedEndpoints.value)
    }

    @Test
    fun disconnectStopsAdvertisingAndDiscovery() = contract {
        val (host, guest) = connectedPair()
        host.transport.disconnect()
        guest.transport.disconnect()
        settle()
        val foundByGuest = guest.ofType<EndpointFound>().size

        val newcomer = phone("newcomer")
        newcomer.transport.startDiscovery()
        newcomer.transport.startAdvertising("Newcomer")
        settle()

        assertEquals(emptyList(), newcomer.ofType<EndpointFound>().filter { it.endpoint.endpointName == "Host" })
        assertEquals(foundByGuest, guest.ofType<EndpointFound>().size)
    }

    @Test
    fun disconnectDuringAHandshakeConnectsNobody() = contract {
        val (host, guest) = pendingPair()
        val mark = guest.events.size

        guest.transport.disconnect()
        host.transport.acceptConnection(host.peerId())
        settle()

        assertEquals(emptyList(), guest.events.drop(mark))
        assertNoConnection(host, guest)
    }

    @Test
    fun aLostLinkDisconnectsBothSides() = contract {
        val (host, guest) = connectedPair()
        room.loseLink(host.harness, guest.harness)
        settle()

        assertEquals(listOf(Disconnected(host.peerId())), host.ofType<Disconnected>())
        assertEquals(listOf(Disconnected(guest.peerId())), guest.ofType<Disconnected>())
        assertEquals(emptyList(), host.transport.connectedEndpoints.value + guest.transport.connectedEndpoints.value)
    }

    // --- Fixture -------------------------------------------------------------------------------

    private fun contract(body: suspend Fixture.() -> Unit): TestResult = runTest {
        val room = newRoom(this)
        try {
            Fixture(this, room).body()
        } finally {
            room.close()
        }
    }

    private val hello = NetMessage.Hello("p1", "Bob", isHost = false)

    private fun photo(seed: Int) = ByteArray(2_000) { ((it * 31 + seed) % 251).toByte() }

    /** A phone and every event it collected. [peerId] is the one peer it met, as it names it. */
    protected class Phone(val harness: ContractPhone, private val scope: TestScope) {
        val transport: SessionTransport get() = harness.transport
        val events = mutableListOf<TransportEvent>()
        private val peerIds = mutableMapOf<Phone, String>()

        fun collect() {
            scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) {
                transport.events.collect { events += it }
            }
        }

        inline fun <reified T : TransportEvent> ofType(): List<T> = events.filterIsInstance<T>()

        fun idOf(peer: Phone): String = peerIds.getValue(peer)
        fun peerId(): String = peerIds.values.single()
        fun met(peer: Phone, endpointId: String) {
            peerIds[peer] = endpointId
        }
    }

    protected class Fixture(private val scope: TestScope, val room: TransportContractRoom) {

        fun phone(name: String, collect: Boolean = true) =
            Phone(room.newPhone(name), scope).also { if (collect) it.collect() }

        fun settle() = scope.advanceUntilIdle()

        /** Runs the handshake from [guest] to [host], which already advertises, up to the two codes. */
        fun request(host: Phone, guest: Phone, guestName: String) {
            val hostName = "Host"
            guest.transport.startDiscovery()
            settle()
            val hostId = guest.ofType<EndpointFound>().last { it.endpoint.endpointName == hostName }.endpoint.endpointId
            guest.met(host, hostId)
            guest.transport.requestConnection(hostId, guestName)
            settle()
            host.met(guest, host.ofType<ConnectionRequested>().last { it.pending.endpointName == guestName }.pending.endpointId)
            guest.transport.stopDiscovery()
        }

        fun join(host: Phone, guest: Phone, guestName: String) {
            request(host, guest, guestName)
            guest.transport.acceptConnection(guest.idOf(host))
            host.transport.acceptConnection(host.idOf(guest))
            settle()
            assertTrue(host.idOf(guest) in host.transport.connectedEndpoints.value, "host events: ${host.events}")
        }

        fun pendingPair(hostName: String = "host", guestName: String = "guest"): Pair<Phone, Phone> {
            val host = phone(hostName)
            val guest = phone(guestName)
            host.transport.startAdvertising("Host")
            request(host, guest, "Guest")
            return host to guest
        }

        fun connectedPair(): Pair<Phone, Phone> {
            val host = phone("host")
            val guest = phone("guest")
            host.transport.startAdvertising("Host")
            join(host, guest, "Guest")
            return host to guest
        }

        fun assertNoConnection(vararg phones: Phone) = phones.forEach {
            assertEquals(emptyList(), it.ofType<Connected>(), "events: ${it.events}")
            assertEquals(emptyList(), it.transport.connectedEndpoints.value)
        }

        fun assertFailed(phone: Phone, operation: TransportOperation, endpointId: String, mediaId: String) {
            val failures = phone.ofType<Failure>().filter { it.operation == operation }
            assertTrue(failures.any { it.endpointId == endpointId && it.mediaId == mediaId }, "failures: $failures")
        }
    }
}
