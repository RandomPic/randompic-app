@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.transport.fake

import com.randompic.protocol.NetMessage
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.PendingConnection
import com.randompic.transport.TransportEvent.ConnectionRejected
import com.randompic.transport.TransportEvent.ConnectionRequested
import com.randompic.transport.TransportEvent.Connected
import com.randompic.transport.TransportEvent.Disconnected
import com.randompic.transport.TransportEvent.EndpointFound
import com.randompic.transport.TransportEvent.EndpointLost
import com.randompic.transport.TransportEvent.Failure
import com.randompic.transport.TransportEvent.MessageReceived
import com.randompic.transport.TransportOperation
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Discovery, the confirmed handshake and connection loss on [FakeNetwork]. */
class FakeTransportConnectionTest {

    private fun TestScope.network() =
        FakeNetwork(this, Random(7), LinkConditions(latencyMs = 50, bytesPerSecond = 1_000))

    private val hello = NetMessage.Hello("p1", "Bob", isHost = false)

    // --- Discovery -----------------------------------------------------------------------------

    @Test
    fun discoveryFindsAdvertisersStartedBeforeAndAfterItButNotItself() = runTest {
        val network = network()
        val alice = network.newDevice()
        val bob = network.newDevice()
        val joiner = network.newDevice()
        val joinerEvents = EventRecorder(this, joiner)

        alice.startAdvertising("Alice")
        joiner.startAdvertising("Joiner")
        joiner.startDiscovery()
        bob.startAdvertising("Bob")
        runCurrent()

        assertEquals(
            listOf(
                EndpointFound(DiscoveredEndpoint(alice.endpointId, "Alice")),
                EndpointFound(DiscoveredEndpoint(bob.endpointId, "Bob"))
            ),
            joinerEvents.events
        )
    }

    @Test
    fun stoppingAdvertisingIsSeenAsEndpointLost() = runTest {
        val network = network()
        val host = network.newDevice()
        val joiner = network.newDevice()
        val joinerEvents = EventRecorder(this, joiner)

        joiner.startDiscovery()
        host.startAdvertising("Alice")
        host.stopAdvertising()
        runCurrent()

        assertEquals(
            listOf(EndpointFound(DiscoveredEndpoint(host.endpointId, "Alice")), EndpointLost(host.endpointId)),
            joinerEvents.events
        )
    }

    @Test
    fun stoppedDiscoveryFindsNothingNew() = runTest {
        val network = network()
        val host = network.newDevice()
        val joiner = network.newDevice()
        val joinerEvents = EventRecorder(this, joiner)

        joiner.startDiscovery()
        joiner.stopDiscovery()
        host.startAdvertising("Alice")
        host.stopAdvertising()
        advanceUntilIdle()

        assertEquals(emptyList(), joinerEvents.events)
    }

    @Test
    fun startingAdvertisingOrDiscoveryTwiceFails() = runTest {
        val device = network().newDevice()
        val events = EventRecorder(this, device)

        device.startAdvertising("Alice")
        device.startAdvertising("Alice")
        device.startDiscovery()
        device.startDiscovery()
        runCurrent()

        assertEquals(
            listOf(TransportOperation.START_ADVERTISING, TransportOperation.START_DISCOVERY),
            events.ofType<Failure>().map { it.operation }
        )
    }

    // --- Handshake -----------------------------------------------------------------------------

    @Test
    fun bothSidesGetTheSameFourDigitCodeAndEachOthersName() = runTest {
        val network = network()
        val host = network.newDevice()
        val guest = network.newDevice()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guest)

        host.startAdvertising("Alice")
        guest.requestConnection(host.endpointId, "Bob")
        runCurrent()

        val digits = hostEvents.ofType<ConnectionRequested>().single().pending.authenticationDigits
        assertTrue(Regex("[0-9]{4}").matches(digits), "not a 4-digit code: $digits")
        assertEquals(
            listOf(ConnectionRequested(PendingConnection(guest.endpointId, "Bob", digits))),
            hostEvents.events
        )
        assertEquals(
            listOf(ConnectionRequested(PendingConnection(host.endpointId, "Alice", digits))),
            guestEvents.events
        )
    }

    @Test
    fun nothingConnectsUntilBothSidesAccept() = runTest {
        val network = network()
        val host = network.newDevice()
        val guest = network.newDevice()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guest)
        host.startAdvertising("Alice")
        guest.requestConnection(host.endpointId, "Bob")

        guest.acceptConnection(host.endpointId)
        guest.send(host.endpointId, hello)
        advanceUntilIdle()

        assertEquals(emptyList(), hostEvents.ofType<Connected>() + guestEvents.ofType<Connected>())
        assertEquals(emptyList(), guest.connectedEndpoints.value)
        assertEquals(emptyList(), hostEvents.ofType<MessageReceived>())
        assertEquals(TransportOperation.SEND, guestEvents.ofType<Failure>().single().operation)

        host.acceptConnection(guest.endpointId)
        runCurrent()

        assertEquals(listOf(Connected(guest.endpointId)), hostEvents.ofType<Connected>())
        assertEquals(listOf(Connected(host.endpointId)), guestEvents.ofType<Connected>())
        assertEquals(listOf(guest.endpointId), host.connectedEndpoints.value)
        assertEquals(listOf(host.endpointId), guest.connectedEndpoints.value)
    }

    @Test
    fun oneRejectionRejectsBothSides() = runTest {
        val network = network()
        val host = network.newDevice()
        val guest = network.newDevice()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guest)
        host.startAdvertising("Alice")
        guest.requestConnection(host.endpointId, "Bob")

        guest.acceptConnection(host.endpointId)
        host.rejectConnection(guest.endpointId)
        host.acceptConnection(guest.endpointId)
        advanceUntilIdle()

        assertEquals(ConnectionRejected(guest.endpointId), hostEvents.events[1])
        assertEquals(ConnectionRejected(host.endpointId), guestEvents.events[1])
        assertEquals(
            Failure(TransportOperation.ACCEPT_CONNECTION, "no pending connection", guest.endpointId),
            hostEvents.events[2]
        )
        assertEquals(3, hostEvents.events.size)
        assertEquals(2, guestEvents.events.size)
        assertEquals(emptyList(), host.connectedEndpoints.value)
    }

    @Test
    fun requestingAPeerThatIsNotAdvertisingOrAlreadyConnectedFails() = runTest {
        val network = network()
        val host = network.newDevice()
        val guest = network.newDevice()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guest)

        guest.requestConnection(host.endpointId, "Bob")
        guest.requestConnection("nobody", "Bob")
        host.startAdvertising("Alice")
        connect(host, guest)
        guest.requestConnection(host.endpointId, "Bob")
        runCurrent()

        assertEquals(
            listOf(host.endpointId, "nobody", host.endpointId),
            guestEvents.ofType<Failure>().map {
                assertEquals(TransportOperation.REQUEST_CONNECTION, it.operation)
                it.endpointId
            }
        )
        assertEquals(1, hostEvents.ofType<ConnectionRequested>().size)
    }

    @Test
    fun acceptingOrRejectingWithoutARequestFails() = runTest {
        val network = network()
        val host = network.newDevice()
        val guest = network.newDevice()
        val hostEvents = EventRecorder(this, host)

        host.acceptConnection(guest.endpointId)
        host.rejectConnection(guest.endpointId)
        runCurrent()

        assertEquals(
            listOf(
                Failure(TransportOperation.ACCEPT_CONNECTION, "no pending connection", guest.endpointId),
                Failure(TransportOperation.REJECT_CONNECTION, "no pending connection", guest.endpointId)
            ),
            hostEvents.events
        )
    }

    // --- Leaving and losing the connection -----------------------------------------------------

    @Test
    fun disconnectDropsEveryPeerAndStopsAdvertisingAndDiscovery() = runTest {
        val network = network()
        val host = network.newDevice()
        val guest1 = network.newDevice()
        val guest2 = network.newDevice()
        val pendingGuest = network.newDevice()
        val watcher = network.newDevice()
        val hostEvents = EventRecorder(this, host)
        val guest1Events = EventRecorder(this, guest1)
        val pendingEvents = EventRecorder(this, pendingGuest)
        val watcherEvents = EventRecorder(this, watcher)
        watcher.startDiscovery()
        host.startAdvertising("Alice")
        host.startDiscovery()
        connect(host, guest1)
        connect(host, guest2)
        pendingGuest.requestConnection(host.endpointId, "Late")
        runCurrent()
        val hostEventsBefore = hostEvents.events.size

        host.disconnect()
        watcher.startAdvertising("Watcher")
        runCurrent()

        assertEquals(emptyList(), host.connectedEndpoints.value)
        assertEquals(emptyList(), guest1.connectedEndpoints.value)
        assertEquals(emptyList(), guest2.connectedEndpoints.value)
        assertEquals(Disconnected(host.endpointId), guest1Events.events.last())
        assertEquals(
            Failure(TransportOperation.CONNECT, "peer left", host.endpointId),
            pendingEvents.events.last()
        )
        assertEquals(EndpointLost(host.endpointId), watcherEvents.events.last())
        assertEquals(hostEventsBefore, hostEvents.events.size, "no event for its own disconnect")

        host.startAdvertising("Alice again")
        runCurrent()
        assertEquals(emptyList(), hostEvents.ofType<Failure>())
    }

    @Test
    fun cutDisconnectsBothSidesLosesMessagesInFlightAndAllowsReconnection() = runTest {
        val network = network()
        val host = network.newDevice()
        val guest = network.newDevice()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guest)
        host.startAdvertising("Alice")
        connect(host, guest)

        guest.send(host.endpointId, hello)
        advanceTimeBy(25)
        network.cut(host, guest)
        advanceUntilIdle()

        assertEquals(Disconnected(guest.endpointId), hostEvents.events.last())
        assertEquals(Disconnected(host.endpointId), guestEvents.events.last())
        assertEquals(emptyList(), hostEvents.ofType<MessageReceived>())
        assertEquals(emptyList(), host.connectedEndpoints.value)
        assertEquals(emptyList(), guest.connectedEndpoints.value)

        connect(host, guest)
        guest.send(host.endpointId, hello)
        advanceUntilIdle()

        assertEquals(listOf(MessageReceived(guest.endpointId, hello)), hostEvents.ofType<MessageReceived>())
    }

    @Test
    fun cutDuringTheHandshakeFailsItOnBothSides() = runTest {
        val network = network()
        val host = network.newDevice()
        val guest = network.newDevice()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guest)
        host.startAdvertising("Alice")
        guest.requestConnection(host.endpointId, "Bob")
        guest.acceptConnection(host.endpointId)

        network.cut(host, guest)
        host.acceptConnection(guest.endpointId)
        runCurrent()

        assertEquals(
            listOf(
                Failure(TransportOperation.CONNECT, "connection lost", guest.endpointId),
                Failure(TransportOperation.ACCEPT_CONNECTION, "no pending connection", guest.endpointId)
            ),
            hostEvents.events.drop(1)
        )
        assertEquals(
            listOf(Failure(TransportOperation.CONNECT, "connection lost", host.endpointId)),
            guestEvents.events.drop(1)
        )
        assertEquals(emptyList(), host.connectedEndpoints.value)
    }
}
