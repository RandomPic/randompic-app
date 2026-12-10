@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.transport.fake

import com.randompic.protocol.NetMessage
import com.randompic.transport.TransportEvent.ConnectionRequested
import com.randompic.transport.TransportEvent.Disconnected
import com.randompic.transport.TransportEvent.Failure
import com.randompic.transport.TransportEvent.MediaReceived
import com.randompic.transport.TransportEvent.MessageReceived
import com.randompic.transport.TransportOperation
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Messages, photos, faults and determinism on [FakeNetwork]. */
class FakeTransportDataTest {

    /** 50 ms of latency and 1,000 bytes per second: a 500-byte photo takes 550 ms. */
    private val slowLink = LinkConditions(latencyMs = 50, bytesPerSecond = 1_000)
    private val photo = ByteArray(500) { (it % 251).toByte() }
    private val photoUri = "content://media/photo/1"
    private val hello = NetMessage.Hello("p1", "Bob", isHost = false)
    private val vote = NetMessage.VoteCast("p2", elapsedMs = 1_200)

    private fun TestScope.network(random: Random = Random(7)) = FakeNetwork(this, random, slowLink)

    /** A host advertising as "Alice" and [count] guests connected to it. */
    private fun FakeNetwork.lobby(count: Int): Pair<FakeTransport, List<FakeTransport>> {
        val host = newDevice()
        host.startAdvertising("Alice")
        val guests = List(count) { newDevice().also { connect(host, it, "Guest $it") } }
        return host to guests
    }

    // --- Messages ------------------------------------------------------------------------------

    @Test
    fun messageArrivesAfterTheLinkLatencyAndGoesThroughTheWireFormat() = runTest {
        val (host, guests) = network().lobby(1)
        val guest = guests.single()
        val hostEvents = EventRecorder(this, host)
        runCurrent()
        val sentAt = testScheduler.currentTime

        guest.send(host.endpointId, hello)
        advanceTimeBy(49)
        runCurrent()
        assertEquals(emptyList(), hostEvents.ofType<MessageReceived>())

        advanceTimeBy(1)
        runCurrent()
        val received = hostEvents.timed.last()
        assertEquals(TimedEvent(sentAt + 50, MessageReceived(guest.endpointId, hello)), received)
        assertNotSame(hello, (received.event as MessageReceived).message, "decoded from bytes")
    }

    @Test
    fun messagesKeepTheirOrderWhenTheLatencyDrops() = runTest {
        val network = network()
        val (host, guests) = network.lobby(1)
        val guest = guests.single()
        val hostEvents = EventRecorder(this, host)

        network.setConditions(host, guest, LinkConditions(latencyMs = 500, bytesPerSecond = 1_000))
        guest.send(host.endpointId, hello)
        network.setConditions(host, guest, LinkConditions(latencyMs = 10, bytesPerSecond = 1_000))
        guest.send(host.endpointId, vote)
        advanceUntilIdle()

        assertEquals(
            listOf(
                TimedEvent(500, MessageReceived(guest.endpointId, hello)),
                TimedEvent(500, MessageReceived(guest.endpointId, vote))
            ),
            hostEvents.timed.filter { it.event is MessageReceived }
        )
    }

    @Test
    fun broadcastReachesEveryPeerButTheExcludedOneWithEachLinksLatency() = runTest {
        val network = network()
        val (host, guests) = network.lobby(4)
        network.setConditions(host, guests[3], LinkConditions(latencyMs = 300, bytesPerSecond = 1_000))
        val guestEvents = guests.map { EventRecorder(this, it) }

        host.broadcast(vote, except = guests[1].endpointId)
        advanceUntilIdle()

        val expected = MessageReceived(host.endpointId, vote)
        assertEquals(listOf(TimedEvent(50, expected)), guestEvents[0].timed.filter { it.event is MessageReceived })
        assertEquals(emptyList(), guestEvents[1].ofType<MessageReceived>())
        assertEquals(listOf(expected), guestEvents[2].ofType<MessageReceived>())
        assertEquals(listOf(TimedEvent(300, expected)), guestEvents[3].timed.filter { it.event is MessageReceived })
    }

    @Test
    fun sendingToAPeerThatIsNotConnectedFails() = runTest {
        val network = network()
        val host = network.newDevice()
        val stranger = network.newDevice()
        val hostEvents = EventRecorder(this, host)
        val strangerEvents = EventRecorder(this, stranger)

        host.send(stranger.endpointId, hello)
        advanceUntilIdle()

        assertEquals(
            listOf(Failure(TransportOperation.SEND, "not connected", stranger.endpointId)),
            hostEvents.events
        )
        assertEquals(emptyList(), strangerEvents.events)
    }

    @Test
    fun aMessageOverTheSizeLimitIsNotSent() = runTest {
        val network = network()
        val (host, guests) = network.lobby(1)
        val guest = guests.single()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guest)

        host.send(guest.endpointId, NetMessage.Manifest((1..2_000).map { "media-$it-0000-0000-0000" }))
        advanceUntilIdle()

        val failure = hostEvents.ofType<Failure>().single()
        assertEquals(TransportOperation.SEND, failure.operation)
        assertTrue(failure.detail.startsWith("message too large"), failure.detail)
        assertEquals(emptyList(), guestEvents.ofType<MessageReceived>())
    }

    // --- Photos --------------------------------------------------------------------------------

    @Test
    fun photoArrivesIntactAfterLatencyPlusTransferTime() = runTest {
        val (host, guests) = network().lobby(1)
        val guest = guests.single()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guest)
        runCurrent()
        val guestEventsBefore = guestEvents.events.size
        guest.addLocalMedia(photoUri, photo)

        guest.sendMedia(listOf(host.endpointId), "m1", photoUri)
        advanceTimeBy(549)
        runCurrent()
        assertEquals(emptyList(), hostEvents.ofType<MediaReceived>())

        advanceTimeBy(1)
        runCurrent()
        val received = hostEvents.ofType<MediaReceived>().single()
        assertEquals(550, hostEvents.timed.last().atMs)
        assertEquals(guest.endpointId, received.endpointId)
        assertEquals("m1", received.mediaId)
        assertContentEquals(photo, host.readReceivedMedia(received.localUri))
        assertEquals(guestEventsBefore, guestEvents.events.size, "the sender gets no event on success")
    }

    @Test
    fun photoGoesToEveryListedPeer() = runTest {
        val (host, guests) = network().lobby(3)
        val guestEvents = guests.map { EventRecorder(this, it) }
        host.addLocalMedia(photoUri, photo)

        host.sendMedia(listOf(guests[0].endpointId, guests[2].endpointId), "m1", photoUri)
        advanceUntilIdle()

        assertEquals(listOf(1, 0, 1), guestEvents.map { it.ofType<MediaReceived>().size })
        val received = guestEvents[2].ofType<MediaReceived>().single()
        assertContentEquals(photo, guests[2].readReceivedMedia(received.localUri))
    }

    @Test
    fun receivedPhotoCanBeSentOnFromWhereItLanded() = runTest {
        val (host, guests) = network().lobby(2)
        val hostEvents = EventRecorder(this, host)
        val lastGuestEvents = EventRecorder(this, guests[1])
        guests[0].addLocalMedia(photoUri, photo)
        guests[0].sendMedia(listOf(host.endpointId), "m1", photoUri)
        advanceUntilIdle()

        host.sendMedia(listOf(guests[1].endpointId), "m1", hostEvents.ofType<MediaReceived>().single().localUri)
        advanceUntilIdle()

        val relayed = lastGuestEvents.ofType<MediaReceived>().single()
        assertEquals(host.endpointId, relayed.endpointId)
        assertContentEquals(photo, guests[1].readReceivedMedia(relayed.localUri))
    }

    @Test
    fun photoThatCannotBeReadOrHasNoConnectedPeerFails() = runTest {
        val network = network()
        val (host, guests) = network.lobby(1)
        val stranger = network.newDevice()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guests.single())
        runCurrent()
        host.addLocalMedia(photoUri, photo)

        host.sendMedia(listOf(guests.single().endpointId), "m1", "content://media/deleted")
        host.sendMedia(listOf(stranger.endpointId), "m2", photoUri)
        advanceUntilIdle()

        assertEquals(
            listOf(
                Failure(TransportOperation.SEND_MEDIA, "cannot read content://media/deleted", mediaId = "m1"),
                Failure(TransportOperation.SEND_MEDIA, "not connected", stranger.endpointId, "m2")
            ),
            hostEvents.ofType<Failure>()
        )
        assertEquals(emptyList(), guestEvents.ofType<MediaReceived>())
    }

    @Test
    fun messageSentAfterAPhotoCanArriveBeforeIt() = runTest {
        val (host, guests) = network().lobby(1)
        val guest = guests.single()
        val guestEvents = EventRecorder(this, guest)
        host.addLocalMedia(photoUri, photo)

        host.sendMedia(listOf(guest.endpointId), "m1", photoUri)
        host.send(guest.endpointId, vote)
        advanceUntilIdle()

        val data = guestEvents.timed.filter { it.event is MessageReceived || it.event is MediaReceived }
        assertEquals(listOf(50L, 550L), data.map { it.atMs })
        assertEquals(MessageReceived(host.endpointId, vote), data.first().event)
    }

    @Test
    fun cutDuringNextTransferInterruptsThePhotoMidwayOnce() = runTest {
        val network = network()
        val (host, guests) = network.lobby(1)
        val guest = guests.single()
        val hostEvents = EventRecorder(this, host)
        val guestEvents = EventRecorder(this, guest)
        runCurrent()
        guest.addLocalMedia(photoUri, photo)

        network.cutDuringNextTransfer(from = guest, to = host, progress = 0.5)
        guest.send(host.endpointId, hello)
        guest.sendMedia(listOf(host.endpointId), "m1", photoUri)
        advanceUntilIdle()

        assertEquals(
            listOf(
                TimedEvent(50, MessageReceived(guest.endpointId, hello)),
                TimedEvent(275, Failure(TransportOperation.RECEIVE_MEDIA, "connection lost", guest.endpointId, "m1")),
                TimedEvent(275, Disconnected(guest.endpointId))
            ),
            hostEvents.timed.filter { it.atMs > 0 }
        )
        assertEquals(
            listOf(
                TimedEvent(275, Failure(TransportOperation.SEND_MEDIA, "connection lost", host.endpointId, "m1")),
                TimedEvent(275, Disconnected(host.endpointId))
            ),
            guestEvents.timed.filter { it.atMs > 0 }
        )
        assertNull(host.readReceivedMedia(FakeTransport.receivedUri(host.endpointId, "m1")))

        connect(host, guest)
        guest.sendMedia(listOf(host.endpointId), "m1", photoUri)
        advanceUntilIdle()
        assertEquals("m1", hostEvents.ofType<MediaReceived>().single().mediaId)
    }

    @Test
    fun clearReceivedMediaDeletesReceivedPhotos() = runTest {
        val (host, guests) = network().lobby(1)
        val guest = guests.single()
        val hostEvents = EventRecorder(this, host)
        guest.addLocalMedia(photoUri, photo)
        guest.sendMedia(listOf(host.endpointId), "m1", photoUri)
        advanceUntilIdle()
        val localUri = hostEvents.ofType<MediaReceived>().single().localUri

        host.clearReceivedMedia()

        assertNull(host.readReceivedMedia(localUri))
    }

    @Test
    fun invalidFaultsAndConditionsAreRejected() = runTest {
        val network = network()
        val a = network.newDevice()
        val b = network.newDevice()

        assertFailsWith<IllegalArgumentException> { LinkConditions(latencyMs = -1) }
        assertFailsWith<IllegalArgumentException> { LinkConditions(bytesPerSecond = 0) }
        assertFailsWith<IllegalArgumentException> { network.cutDuringNextTransfer(a, b, progress = 1.0) }
        assertFailsWith<IllegalArgumentException> { network.cutDuringNextTransfer(a, b, progress = -0.1) }
    }

    // --- Determinism and buffering -------------------------------------------------------------

    /** A short session: handshake, messages, a photo and a cut mid-transfer. Returns every event. */
    private fun TestScope.playScript(seed: Int): List<List<TimedEvent>> {
        val start = testScheduler.currentTime
        val network = FakeNetwork(this, Random(seed), slowLink)
        val host = network.newDevice()
        val guests = List(3) { network.newDevice() }
        val recorders = (listOf(host) + guests).map { EventRecorder(this, it) }
        host.startAdvertising("Alice")
        guests.forEach { it.startDiscovery() }
        guests.forEachIndexed { i, guest -> connect(host, guest, "Guest $i") }
        guests.forEach { it.send(host.endpointId, hello) }
        host.addLocalMedia(photoUri, photo)
        network.cutDuringNextTransfer(from = host, to = guests[1], progress = 0.3)
        host.sendMedia(guests.map { it.endpointId }, "m1", photoUri)
        host.broadcast(vote)
        advanceUntilIdle()
        return recorders.map { recorder -> recorder.timed.map { it.copy(atMs = it.atMs - start) } }
    }

    @Test
    fun theSameSeedReplaysTheSameSession() = runTest {
        val first = playScript(seed = 42)
        val second = playScript(seed = 42)
        val otherSeed = playScript(seed = 43)

        assertEquals(first, second)
        val digits = { run: List<List<TimedEvent>> ->
            run.first().map { it.event }.filterIsInstance<ConnectionRequested>().map { it.pending.authenticationDigits }
        }
        assertNotEquals(digits(first), digits(otherSeed))
    }

    @Test
    fun eventsEmittedBeforeCollectionStartsAreKept() = runTest {
        val (host, guests) = network().lobby(1)
        guests.single().send(host.endpointId, hello)
        advanceUntilIdle()

        val hostEvents = EventRecorder(this, host)
        runCurrent()

        assertEquals(MessageReceived(guests.single().endpointId, hello), hostEvents.events.last())
        assertEquals(3, hostEvents.events.size, "request, connected, message")
    }
}
