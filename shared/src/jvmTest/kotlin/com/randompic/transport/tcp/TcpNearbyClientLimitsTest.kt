package com.randompic.transport.tcp

import com.randompic.transport.nearby.ConnectionOutcome
import com.randompic.transport.nearby.IncomingFile
import com.randompic.transport.nearby.NearbyListener
import com.randompic.transport.nearby.NearbyStrategy
import com.randompic.transport.nearby.TransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
 * requests that may end before the host answers them. Real handshakes (JDK), links in memory.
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
        override fun onEndpointFound(endpointId: String, endpointName: String) = Unit
        override fun onEndpointLost(endpointId: String) = Unit
        override fun onConnectionInitiated(endpointId: String, endpointName: String, authenticationDigits: String) {
            requests += endpointId
        }
        override fun onConnectionResult(endpointId: String, outcome: ConnectionOutcome) = Unit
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
    fun requestsThatVanishUnansweredSpendABudgetThatComesBackWithTheHostsAnswer() = runTest {
        val (client, platform, events) = host()

        // Five requests withdrawn before the host answers, as a man in the middle drawing codes would.
        repeat(TCP_UNANSWERED_BUDGET) {
            requestFrom(platform, "Zoé").close()
            runCurrent()
        }
        assertEquals(TCP_UNANSWERED_BUDGET, events.requests.size)
        assertEquals(TCP_UNANSWERED_BUDGET, events.disconnected.size)

        val (_, refused) = connectTo(platform)
        runCurrent()
        assertTrue(refused.closed, "the budget is spent: closed before any handshake")

        // One attempt comes back a minute later.
        advanceTimeBy(TCP_BUDGET_REFILL_MS + 1)
        runCurrent()
        requestFrom(platform, "Zoé")
        runCurrent()
        assertEquals(TCP_UNANSWERED_BUDGET + 1, events.requests.size)

        // The host answers it: the whole budget is back.
        client.rejectConnection(events.requests.last()) {}
        runCurrent()
        repeat(TCP_UNANSWERED_BUDGET) {
            requestFrom(platform, "Zoé").close()
            runCurrent()
        }
        assertEquals(2 * TCP_UNANSWERED_BUDGET + 1, events.requests.size)
    }

    @Test
    fun handshakesGivenUpOnceTheHostsKeyIsOutSpendTheBudgetToo() = runTest {
        val (_, platform, events) = host()

        // The initiator can work out the code as soon as it has the host's key; it then gives up
        // without revealing its own, and the host never shows a request.
        repeat(TCP_UNANSWERED_BUDGET) {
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
        repeat(TCP_UNANSWERED_BUDGET + 2) {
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
        repeat(TCP_UNANSWERED_BUDGET + 2) {
            val guest = requestFrom(platform, "Guest $it")
            client.acceptConnection(events.requests.last()) {}
            runCurrent()
            guest.close()
            runCurrent()
        }
        assertEquals(TCP_UNANSWERED_BUDGET + 2, events.requests.size, "every request reached the host")
    }

    private fun frame(payload: ByteArray): ByteArray =
        ByteArray(4) { index -> (payload.size ushr (24 - 8 * index)).toByte() } + payload
}
