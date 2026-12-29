package com.randompic.transport.nearby

import com.randompic.game.GameModePresets
import com.randompic.model.NoConstraint
import com.randompic.model.SessionState
import com.randompic.session.ClientPhase
import com.randompic.session.ClientSessionController
import com.randompic.session.HostSessionController
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A whole game between a host and a guest, with the real session controllers of `shared/` on
 * [NearbySessionTransport] over the simulated Nearby radio: discovery, the 4-digit code on both
 * phones, every round's photo reaching both phones byte for byte, and the host leaving.
 * The same controllers run on `FakeNetwork` elsewhere; this checks the Nearby transport
 * keeps them working.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NearbyPartySimulationTest {

    private val radio = FakeNearbyRadio()
    private val clients = mutableMapOf<String, FakeNearbyClient>()
    private val files = mutableMapOf<String, InMemoryMediaFiles>()

    private fun transport(name: String, scope: CoroutineScope): NearbySessionTransport {
        val received = InMemoryMediaFiles("received-$name").also { files[name] = it }
        return NearbySessionTransport(
            newClient = { listener ->
                radio.newClient(name)(listener).also { clients[name] = it; it.readReceived = received::bytesAt }
            },
            assembler = MediaPayloadAssembler(received),
            scope = scope
        )
    }

    /** A photo in [phone]'s gallery. */
    private fun photo(phone: String, mediaId: String, bytes: ByteArray): String =
        "content://media/$mediaId".also { clients.getValue(phone).photos[it] = bytes }

    /** A photo's bytes, from the phone's gallery or from the photos it received. */
    private fun read(phone: String, uri: String): ByteArray? =
        clients.getValue(phone).photos[uri] ?: files.getValue(phone).bytesAt(uri)

    private fun receivedFiles(name: String) = files.getValue(name).names()

    @Test
    fun aHostAndAGuestPlayEveryRoundOverNearby() = runTest(UnconfinedTestDispatcher()) {
        val clock = { testScheduler.currentTime }
        // No minimum of photos (decision D1 asks 50 per player): one photo each is enough here.
        val host = HostSessionController(
            transport("host", backgroundScope),
            backgroundScope,
            LocalPlayer("alice", "Alice"),
            clock,
            mode = GameModePresets.Competitive.copy(importConstraint = NoConstraint)
        )
        val guest = ClientSessionController(transport("guest", backgroundScope), backgroundScope, LocalPlayer("bob", "Bob"), clock = clock)
        val photos = mapOf("h1" to ByteArray(30_000) { 1 }, "g1" to ByteArray(20_000) { 2 })

        host.start()
        guest.start()
        guest.startDiscovery()
        assertEquals(listOf("Alice"), guest.state.value.discoveredEndpoints.map { it.endpointName })

        guest.join("host")
        val code = guest.state.value.pendingConnection!!.authenticationDigits
        assertEquals(code, host.state.value.pendingConnections.single().authenticationDigits)
        host.acceptConnection("guest")
        guest.acceptConnection()

        assertEquals(ClientPhase.JOINED, guest.state.value.phase)
        assertEquals(listOf("alice", "bob"), host.state.value.session.players.map { it.id })

        host.addLocalMedia(mapOf("h1" to photo("host", "h1", photos.getValue("h1"))))
        guest.addLocalMedia(mapOf("g1" to photo("guest", "g1", photos.getValue("g1"))))
        host.startGame()

        repeat(2) {
            val session = host.state.value.session
            assertEquals(SessionState.IN_ROUND, session.state)
            val mediaId = session.currentRound!!.mediaItemId
            assertContentEquals(photos.getValue(mediaId), read("host", host.state.value.currentRoundUri!!))
            assertContentEquals(photos.getValue(mediaId), read("guest", guest.state.value.currentRoundUri!!))
            val owner = session.mediaOwners.getValue(mediaId)
            // Both vote, the photo's owner included (spec §1).
            host.submitVote(owner)
            guest.submitVote(owner)
            assertEquals(SessionState.REVEAL, host.state.value.session.state)
            host.nextRound()
        }
        assertEquals(SessionState.ENDED, host.state.value.session.state)
        assertTrue(receivedFiles("guest").isNotEmpty())

        host.close()

        assertEquals(ClientPhase.ENDED, guest.state.value.phase)
        assertEquals(emptyList(), receivedFiles("guest"))
        assertEquals(emptyList(), receivedFiles("host"))
    }

    @Test
    fun aPhotoRightBehindItsRoundIsTakenEvenIfTheGuestsScreenIsBusy() = runTest(UnconfinedTestDispatcher()) {
        // On a phone, the radio's thread gets the round, then its photo's header, before the main
        // thread has looked at either: the photo was refused, and the round had no photo.
        val clock = { testScheduler.currentTime }
        val host = HostSessionController(
            transport("host", backgroundScope), backgroundScope, LocalPlayer("alice", "Alice"), clock,
            mode = GameModePresets.Competitive.copy(importConstraint = NoConstraint)
        )
        val busyScreen = CoroutineScope(backgroundScope.coroutineContext + StandardTestDispatcher(testScheduler))
        val guest = ClientSessionController(transport("guest", backgroundScope), busyScreen, LocalPlayer("bob", "Bob"), clock = clock)
        host.start()
        guest.start()
        guest.join("host")
        runCurrent()
        guest.acceptConnection()
        host.acceptConnection("guest")
        runCurrent()
        host.addLocalMedia(listOf("h1", "h2").associateWith { photo("host", it, it.encodeToByteArray()) })

        host.startGame()
        repeat(2) {
            runCurrent()
            val mediaId = host.state.value.session.currentRound!!.mediaItemId
            assertEquals(mediaId, guest.state.value.session?.currentRound?.mediaItemId)
            assertContentEquals(mediaId.encodeToByteArray(), guest.state.value.currentRoundUri?.let { read("guest", it) })
            host.submitVote("alice")
            guest.submitVote("alice")
            runCurrent()
            host.nextRound()
        }
        host.close()
    }
}
