package com.randompic.transport.tcp

import com.randompic.transport.nearby.ConnectionOutcome
import com.randompic.transport.nearby.IncomingFile
import com.randompic.transport.nearby.NearbyListener
import com.randompic.transport.nearby.NearbyStrategy
import com.randompic.transport.nearby.TransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The limits of [TcpNearbyClient] against a device on the same network (security review, issue
 * #172): a deadline for each handshake, a cap on connections waiting at once, and a budget of
 * requests that may end before the host answers them; and on a player who goes silent. Real handshakes (JDK), links in memory.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TcpNearbyClientLimitsTest {

    private val crypto = JdkSessionCrypto()

    /** One end of a connection whose [close], like a socket's, also ends a read in progress. */
    private class TestLink(private val incoming: Channel<ByteArray>, private val outgoing: Channel<ByteArray>) : ByteLink {
        var closed = false
            private set
        private var pending = ByteArray(0)

        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (pending.isEmpty()) {
                pending = try {
                    incoming.receive()
                } catch (e: ClosedReceiveChannelException) {
                    return -1
                }
            }
            val count = minOf(length, pending.size)
            pending.copyInto(buffer, offset, 0, count)
            pending = pending.copyOfRange(count, pending.size)
            return count
        }

        override suspend fun write(bytes: ByteArray) = outgoing.send(bytes)

        override fun close() {
            closed = true
            incoming.close()
            outgoing.close()
        }

        companion object {
            fun pair(): Pair<TestLink, TestLink> {
                val aToB = Channel<ByteArray>(Channel.UNLIMITED)
                val bToA = Channel<ByteArray>(Channel.UNLIMITED)
                return TestLink(bToA, aToB) to TestLink(aToB, bToA)
            }
        }
    }

    /** A phone's network: the test hands in incoming connections and queues outgoing ones. */
    private class ScriptedPlatform : LanPlatform {
        var onLink: ((ByteLink) -> Unit)? = null
        val outgoing = ArrayDeque<ByteLink>()

        override suspend fun startServer(onLink: (ByteLink) -> Unit): Int = 1.also { this.onLink = onLink }
        override fun stopServer() = Unit
        override fun advertise(name: String, port: Int, onFailure: (String) -> Unit) = Unit
        override fun stopAdvertising() = Unit
        override fun browse(listener: LanServiceListener, onFailure: (String) -> Unit) = Unit
        override fun stopBrowsing() = Unit
        override suspend fun connect(serviceId: String): ByteLink = outgoing.removeFirst()
        override fun readPhoto(uri: String): ByteArray? = null
        override fun newIncomingFile(): WritableIncomingFile = BufferFile()
    }

    /** What the client tells the transport. */
    private class Events : NearbyListener {
        val requests = mutableListOf<String>()
        val disconnected = mutableListOf<String>()
        var connected = 0
        override fun onEndpointFound(endpointId: String, endpointName: String) = Unit
        override fun onEndpointLost(endpointId: String) = Unit
        override fun onConnectionInitiated(endpointId: String, endpointName: String, authenticationDigits: String) {
            requests += endpointId
        }
        override fun onConnectionResult(endpointId: String, outcome: ConnectionOutcome) {
            if (outcome == ConnectionOutcome.Accepted) connected++
        }
        override fun onDisconnected(endpointId: String) {
            disconnected += endpointId
        }
        override fun onBytesReceived(endpointId: String, bytes: ByteArray) = Unit
        override fun onFileReceived(endpointId: String, payloadId: Long, file: IncomingFile) = Unit
        override fun onTransferUpdate(endpointId: String, payloadId: Long, status: TransferStatus, totalBytes: Long) = Unit
    }

    private fun TestScope.clientScope(): CoroutineScope =
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))

    /** A host that advertises, with what it reported. */
    private fun TestScope.host(): Triple<TcpNearbyClient, ScriptedPlatform, Events> {
        val platform = ScriptedPlatform()
        val events = Events()
        val client = TcpNearbyClient(platform, crypto, events, clientScope())
        client.startAdvertising("Host", "game", NearbyStrategy.P2P_STAR) {}
        runCurrent()
        return Triple(client, platform, events)
    }

    /** Opens a connection to [platform]'s server; the returned end is the caller's. */
    private fun connectTo(platform: ScriptedPlatform): Pair<TestLink, TestLink> {
        val (caller, server) = TestLink.pair()
        platform.onLink!!(server)
        return caller to server
    }

    /** Opens a connection to [platform] and completes the handshake from the caller's end. */
    private fun TestScope.requestFrom(platform: ScriptedPlatform, name: String): TestLink {
        val (caller, _) = connectTo(platform)
        backgroundScope.launch { runCatching { SecureLink.initiate(caller, crypto, name) } }
        runCurrent()
        return caller
    }

    @Test
    fun aConnectionThatSaysNothingIsClosedAfterTheHandshakeDeadline() = runTest {
        val (_, platform, events) = host()
        val (_, server) = connectTo(platform)
        runCurrent()

        advanceTimeBy(TCP_HANDSHAKE_TIMEOUT_MS - 1)
        runCurrent()
        assertFalse(server.closed, "still within the deadline")

        advanceTimeBy(2)
        runCurrent()
        assertTrue(server.closed, "closed at the deadline")
        assertTrue(events.requests.isEmpty())
    }

    @Test
    fun aClientGivenALongerDeadlineKeepsItOnBothSides() = runTest {
        val longer = 120_000L
        val platform = ScriptedPlatform()
        val client = TcpNearbyClient(platform, crypto, Events(), clientScope(), handshakeTimeoutMs = longer)
        client.startAdvertising("Host", "game", NearbyStrategy.P2P_STAR) {}
        runCurrent()
        val (_, incoming) = connectTo(platform)
        val (outgoing, _) = TestLink.pair()
        platform.outgoing += outgoing
        val failures = mutableListOf<String>()
        client.requestConnection("Zoé", "host") { failures += it }
        runCurrent()

        advanceTimeBy(longer - 1)
        runCurrent()
        assertFalse(incoming.closed, "an incoming handshake is still within the longer deadline")
        assertFalse(outgoing.closed, "an outgoing one too")

        advanceTimeBy(2)
        runCurrent()
        assertTrue(incoming.closed)
        assertTrue(outgoing.closed)
        assertEquals(listOf("cannot connect: no answer within $longer ms"), failures)
    }

    @Test
    fun aHostThatNeverAnswersFailsTheGuestsRequestAtTheDeadline() = runTest {
        val platform = ScriptedPlatform()
        val (guestEnd, _) = TestLink.pair()
        platform.outgoing += guestEnd
        val failures = mutableListOf<String>()
        TcpNearbyClient(platform, crypto, Events(), clientScope()).requestConnection("Zoé", "host") { failures += it }
        runCurrent()

        advanceTimeBy(TCP_HANDSHAKE_TIMEOUT_MS + 1)
        runCurrent()

        assertTrue(guestEnd.closed)
        assertEquals(1, failures.size)
        assertTrue("no answer" in failures.single(), failures.single())
    }

    @Test
    fun aFailedHandshakeClosesTheGuestsConnection() = runTest {
        val platform = ScriptedPlatform()
        val (guestEnd, hostEnd) = TestLink.pair()
        platform.outgoing += guestEnd
        val failures = mutableListOf<String>()
        TcpNearbyClient(platform, crypto, Events(), clientScope()).requestConnection("Zoé", "host") { failures += it }
        runCurrent()

        hostEnd.write(byteArrayOf(0, 0, 0, 2, 9, 9)) // Another protocol version.
        runCurrent()

        assertTrue(guestEnd.closed)
        assertEquals(1, failures.size)
    }

    /** A guest in a game with the host of [platform], as the host's client sees it. */
    private suspend fun TestScope.playerOf(client: TcpNearbyClient, platform: ScriptedPlatform, events: Events): SecureLink {
        val (caller, _) = connectTo(platform)
        val guest = backgroundScope.async { SecureLink.initiate(caller, crypto, "Zoé") }
        runCurrent()
        client.acceptConnection(events.requests.last()) {}
        guest.await().send(byteArrayOf(1)) // The guest's "accept".
        runCurrent()
        assertEquals(1, events.connected)
        return guest.await()
    }

    @Test
    fun aPlayerWhoGoesSilentIsGoneAfterThreePings() = runTest {
        val (client, platform, events) = host()
        playerOf(client, platform, events) // Out of range from here on: nothing closes the link.

        advanceTimeBy(TCP_PING_EVERY_MS * (TCP_UNANSWERED_PINGS + 1) - 1)
        runCurrent()
        assertEquals(emptyList(), events.disconnected)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(events.requests, events.disconnected)
    }

    @Test
    fun aPlayerWhoSaysAnythingStays() = runTest {
        val (client, platform, events) = host()
        val guest = playerOf(client, platform, events)

        repeat(10) {
            advanceTimeBy(TCP_PING_EVERY_MS * TCP_UNANSWERED_PINGS)
            runCurrent()
            guest.send(byteArrayOf(3, 42))
            runCurrent()
        }

        assertEquals(emptyList(), events.disconnected)
    }

    @Test
    fun aPingIsAnswered() = runTest {
        val (client, platform, events) = host()
        val guest = playerOf(client, platform, events)
        assertEquals(listOf<Byte>(1), guest.receive()?.toList(), "the host's accept")

        guest.send(byteArrayOf(9))

        assertEquals(listOf<Byte>(10), guest.receive()?.toList())
    }

    @Test
    fun atMostEightConnectionsWaitAtOnce() = runTest {
        val (_, platform, events) = host()
        repeat(5) { requestFrom(platform, "Guest $it") }
        val stalled = List(3) { connectTo(platform).second }
        runCurrent()
        assertEquals(5, events.requests.size, "five requests wait for an answer")
        assertTrue(stalled.none { it.closed }, "three handshakes still running")

        val (_, ninth) = connectTo(platform)
        runCurrent()
        assertTrue(ninth.closed, "a ninth connection is closed at once")

        // A stalled handshake ends at its deadline, and makes room again.
        advanceTimeBy(TCP_HANDSHAKE_TIMEOUT_MS + 1)
        runCurrent()
        val (_, next) = connectTo(platform)
        runCurrent()
        assertFalse(next.closed)
    }

    @Test
    fun requestsThatVanishUnansweredSpendTheBudgetWhichComesBackOneAMinute() = runTest {
        val (client, platform, events) = host()

        // Requests withdrawn before the host answers, as a man in the middle drawing codes would.
        repeat(TCP_ATTEMPT_BUDGET) {
            requestFrom(platform, "Zoé").close()
            runCurrent()
        }
        assertEquals(TCP_ATTEMPT_BUDGET, events.requests.size)
        assertEquals(TCP_ATTEMPT_BUDGET, events.disconnected.size)

        val (_, refused) = connectTo(platform)
        runCurrent()
        assertTrue(refused.closed, "the budget is spent: closed before any handshake")

        // One attempt a minute comes back, not the whole burst.
        advanceTimeBy(TCP_BUDGET_REFILL_MS + 1)
        runCurrent()
        val back = requestFrom(platform, "Zoé")
        val (_, second) = connectTo(platform)
        runCurrent()
        assertEquals(TCP_ATTEMPT_BUDGET + 1, events.requests.size)
        assertTrue(second.closed, "a single attempt came back")

        // The host answers that request: every attempt is back.
        client.rejectConnection(events.requests.last()) {}
        runCurrent()
        back.close()
        repeat(TCP_ATTEMPT_BUDGET) {
            requestFrom(platform, "Zoé").close()
            runCurrent()
        }
        assertEquals(2 * TCP_ATTEMPT_BUDGET + 1, events.requests.size)
    }

    @Test
    fun hostingAgainStartsWithTheWholeBudget() = runTest {
        val (client, platform, events) = host()
        repeat(TCP_ATTEMPT_BUDGET) {
            requestFrom(platform, "Zoé").close()
            runCurrent()
        }

        client.stopAllEndpoints()
        client.startAdvertising("Host", "game", NearbyStrategy.P2P_STAR) {}
        runCurrent()
        requestFrom(platform, "Zoé")

        assertEquals(TCP_ATTEMPT_BUDGET + 1, events.requests.size)
    }

    @Test
    fun aRequestItsSenderRejectsStillSpendsAnAttempt() = runTest {
        val (_, platform, events) = host()
        repeat(TCP_ATTEMPT_BUDGET) {
            val (caller, _) = connectTo(platform)
            val sender = backgroundScope.async { SecureLink.initiate(caller, crypto, "Zoé") }
            runCurrent()
            sender.await().send(byteArrayOf(2)) // The guest's "reject", instead of leaving.
            runCurrent()
        }
        assertEquals(TCP_ATTEMPT_BUDGET, events.requests.size)

        val (_, refused) = connectTo(platform)
        runCurrent()
        assertTrue(refused.closed)
    }

    @Test
    fun connectionsInFlightHoldTheirAttemptBeforeTheyEnd() = runTest {
        val (_, platform, _) = host()
        // Handshakes that got the host's key and have not ended yet.
        val drawing = List(TCP_ATTEMPT_BUDGET) {
            connectTo(platform).first.also { caller ->
                caller.write(frame(byteArrayOf(SecureLink.VERSION, 1) + crypto.sha256(crypto.newKeyPair().publicKey)))
            }
        }
        runCurrent()

        val (_, refused) = connectTo(platform)
        runCurrent()
        assertTrue(refused.closed, "no more than the budget at once, spent or not")
        drawing.forEach { it.close() }
    }

    @Test
    fun handshakesGivenUpOnceTheHostsKeyIsOutSpendTheBudgetToo() = runTest {
        val (_, platform, events) = host()

        // The initiator can work out the code as soon as it has the host's key; it then gives up
        // without revealing its own, and the host never shows a request.
        repeat(TCP_ATTEMPT_BUDGET) {
            val (caller, _) = connectTo(platform)
            caller.write(frame(byteArrayOf(SecureLink.VERSION, 1) + crypto.sha256(crypto.newKeyPair().publicKey)))
            runCurrent()
            assertTrue(caller.readExactly(4 + 2 + 97 + 4) != null, "the host's key")
            caller.close()
            runCurrent()
        }
        assertTrue(events.requests.isEmpty())

        val (_, refused) = connectTo(platform)
        runCurrent()
        assertTrue(refused.closed, "the budget is spent")
    }

    @Test
    fun connectionsThatAreNotOurProtocolSpendNothing() = runTest {
        val (_, platform, _) = host()
        repeat(TCP_ATTEMPT_BUDGET + 2) {
            val (caller, _) = connectTo(platform)
            caller.write(byteArrayOf(0, 0, 0, 3) + "GET".encodeToByteArray())
            runCurrent()
            caller.close()
            runCurrent()
        }
        val (_, next) = connectTo(platform)
        runCurrent()
        assertFalse(next.closed, "a port scan or a stray client spends nothing")
    }

    @Test
    fun aRequestTheHostAcceptsSpendsNothingWhenItEnds() = runTest {
        val (client, platform, events) = host()
        repeat(TCP_ATTEMPT_BUDGET + 2) {
            val guest = requestFrom(platform, "Guest $it")
            client.acceptConnection(events.requests.last()) {}
            runCurrent()
            guest.close()
            runCurrent()
        }
        assertEquals(TCP_ATTEMPT_BUDGET + 2, events.requests.size, "every request reached the host")
    }

    private fun frame(payload: ByteArray): ByteArray =
        ByteArray(4) { index -> (payload.size ushr (24 - 8 * index)).toByte() } + payload
}
