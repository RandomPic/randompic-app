package com.randompic.android.transport

import com.randompic.game.GameModePresets
import com.randompic.model.NoConstraint
import com.randompic.model.SessionState
import com.randompic.session.ClientPhase
import com.randompic.session.ClientSessionController
import com.randompic.session.HostSessionController
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URI
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A whole game between a host and a guest, with the real session controllers of `shared/` on
 * [NearbySessionTransport] over the simulated Nearby radio: discovery, the 4-digit code on both
 * phones, every round's photo reaching both phones byte for byte, and the host leaving.
 * The same controllers run on the fake transport in `shared/`; this checks the Nearby adapter
 * keeps them working.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NearbyPartySimulationTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val radio = FakeNearbyRadio()

    private fun transport(name: String, scope: CoroutineScope) = NearbySessionTransport(
        newClient = radio.newClient(name),
        assembler = MediaPayloadAssembler(File(folder.root, "received-$name")) { it.toURI().toString() },
        scope = scope
    )

    /** A photo in this phone's gallery, as a readable `file:` URI. */
    private fun photo(name: String, bytes: ByteArray): String =
        File(folder.root, "$name.jpg").apply { writeBytes(bytes) }.toURI().toString()

    private fun receivedFiles(name: String) = File(folder.root, "received-$name").listFiles()?.toList().orEmpty()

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
        val guest = ClientSessionController(transport("guest", backgroundScope), backgroundScope, LocalPlayer("bob", "Bob"), clock)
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

        host.addLocalMedia(mapOf("h1" to photo("h1", photos.getValue("h1"))))
        guest.addLocalMedia(mapOf("g1" to photo("g1", photos.getValue("g1"))))
        host.startGame()

        repeat(2) {
            val session = host.state.value.session
            assertEquals(SessionState.IN_ROUND, session.state)
            val mediaId = session.currentRound!!.mediaItemId
            for (uri in listOf(host.state.value.currentRoundUri, guest.state.value.currentRoundUri)) {
                assertContentEquals(photos.getValue(mediaId), File(URI(uri!!)).readBytes())
            }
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
}
