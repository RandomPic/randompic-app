@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.protocol.NetMessage
import com.randompic.transport.TransportEvent
import com.randompic.transport.TransportOperation
import com.randompic.transport.fake.FakeNetwork
import com.randompic.transport.fake.FakeTransport
import com.randompic.transport.fake.LinkConditions
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/** [ClientSessionController] against a real [HostSessionController], every phone on [FakeNetwork]. */
class ClientSessionControllerTest {

    private val alice = LocalPlayer("host-alice", "Alice")

    /** Competitive, the default mode, reveals after 30 s. */
    private val photoTimeoutMs = 30_000L

    private class Guest(val transport: FakeTransport, val controller: ClientSessionController, val player: LocalPlayer) {
        val state get() = controller.state.value
        val id get() = player.id
    }

    private class Party(val network: FakeNetwork, val hostTransport: FakeTransport, val host: HostSessionController)

    private fun TestScope.controllerScope() =
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))

    private fun TestScope.party(linkConditions: LinkConditions = LinkConditions()): Party {
        val network = FakeNetwork(this, Random(5), linkConditions)
        val hostTransport = network.newDevice()
        val host = HostSessionController(
            transport = hostTransport,
            scope = controllerScope(),
            localPlayer = alice,
            clock = { testScheduler.currentTime },
            random = Random(13)
        )
        host.start()
        return Party(network, hostTransport, host)
    }

    private fun TestScope.newGuest(party: Party, id: String, name: String = id): Guest {
        val transport = party.network.newDevice()
        val player = LocalPlayer(id, name)
        val controller = ClientSessionController(transport, controllerScope(), player, clock = { testScheduler.currentTime })
        controller.start()
        return Guest(transport, controller, player)
    }

    /** Walks [guest] through discovery, the code check on both sides and the first snapshot. */
    private fun TestScope.join(party: Party, guest: Guest) {
        guest.controller.startDiscovery()
        guest.controller.join(party.hostTransport.endpointId)
        guest.controller.acceptConnection()
        party.host.acceptConnection(guest.transport.endpointId)
        advanceUntilIdle()
    }

    private fun TestScope.joinedGuest(party: Party, id: String, name: String = id) =
        newGuest(party, id, name).also { join(party, it) }

    private fun photo(seed: Int) = ByteArray(300) { (it * seed + 1).toByte() }

    private fun importPhoto(guest: Guest, mediaId: String, bytes: ByteArray) {
        val uri = "content://${guest.id}/$mediaId"
        guest.transport.addLocalMedia(uri, bytes)
        guest.controller.addLocalMedia(mapOf(mediaId to uri))
    }

    private fun importHostPhoto(party: Party, mediaId: String, bytes: ByteArray) {
        val uri = "content://alice/$mediaId"
        party.hostTransport.addLocalMedia(uri, bytes)
        party.host.addLocalMedia(mapOf(mediaId to uri))
    }

    /** The bytes a guest shows for the current round: its own file, or the one it received. */
    private fun shownBytes(guest: Guest, photos: Map<String, ByteArray>): ByteArray? {
        val uri = guest.state.currentRoundUri ?: return null
        return guest.transport.readReceivedMedia(uri)
            ?: photos[guest.state.session?.currentRound?.mediaItemId]?.takeIf { uri.startsWith("content://${guest.id}/") }
    }

    // --- Finding the host ----------------------------------------------------------------------

    @Test
    fun discoveryListsTheHostOnceAndForgetsItWhenItStopsAdvertising() = runTest {
        val party = party()
        val bob = newGuest(party, "p-bob")

        bob.controller.startDiscovery()
        assertEquals(ClientPhase.DISCOVERING, bob.state.phase)
        assertEquals(listOf("Alice"), bob.state.discoveredEndpoints.map { it.endpointName })
        assertEquals(party.hostTransport.endpointId, bob.state.discoveredEndpoints.single().endpointId)

        party.hostTransport.stopAdvertising()
        assertEquals(emptyList(), bob.state.discoveredEndpoints)
    }

    @Test
    fun cancelDiscoveryStopsTheScan() = runTest {
        val party = party()
        val bob = newGuest(party, "p-bob")
        bob.controller.startDiscovery()

        bob.controller.cancelDiscovery()
        val carolHost = party.network.newDevice()
        carolHost.startAdvertising("Carol")

        assertEquals(ClientPhase.IDLE, bob.state.phase)
        assertEquals(emptyList(), bob.state.discoveredEndpoints, "nothing is found once the scan stopped")
    }

    @Test
    fun guestJoinsOnceBothSidesAcceptTheSameCode() = runTest {
        val party = party()
        val bob = newGuest(party, "p-bob", "Bob")
        bob.controller.startDiscovery()
        bob.controller.join(party.hostTransport.endpointId)

        assertEquals(ClientPhase.CONNECTING, bob.state.phase)
        val guestSide = assertNotNull(bob.state.pendingConnection)
        val hostSide = party.host.state.value.pendingConnections.single()
        assertEquals("Alice", guestSide.endpointName)
        assertEquals("Bob", hostSide.endpointName)
        assertEquals(hostSide.authenticationDigits, guestSide.authenticationDigits)

        bob.controller.acceptConnection()
        advanceUntilIdle()
        assertEquals(ClientPhase.CONNECTING, bob.state.phase, "the host has not accepted yet")
        assertNull(bob.state.session)

        party.host.acceptConnection(bob.transport.endpointId)
        advanceUntilIdle()

        assertEquals(ClientPhase.JOINED, bob.state.phase)
        assertEquals(listOf(alice.id, "p-bob"), party.host.state.value.session.players.map { it.id })
        assertEquals("Bob", party.host.state.value.session.players.last().displayName)
        assertEquals(party.host.state.value.session, bob.state.session)
        assertNull(bob.state.error)
    }

    @Test
    fun guestWhoRejectsTheCodeNeverJoins() = runTest {
        val party = party()
        val bob = newGuest(party, "p-bob")
        bob.controller.startDiscovery()
        bob.controller.join(party.hostTransport.endpointId)

        bob.controller.rejectConnection()
        advanceUntilIdle()

        assertEquals(ClientPhase.IDLE, bob.state.phase)
        assertNull(bob.state.pendingConnection)
        assertNull(bob.state.error, "the guest's own refusal is not an error")
        assertEquals(emptyList(), party.host.state.value.pendingConnections)
        assertEquals(1, party.host.state.value.session.players.size)
    }

    @Test
    fun guestRefusedByTheHostCanTryAgain() = runTest {
        val party = party()
        val bob = newGuest(party, "p-bob")
        bob.controller.startDiscovery()
        bob.controller.join(party.hostTransport.endpointId)
        bob.controller.acceptConnection()

        party.host.rejectConnection(bob.transport.endpointId)
        advanceUntilIdle()
        assertEquals(ClientPhase.IDLE, bob.state.phase)
        assertEquals(ClientError.ConnectionDeclined, bob.state.error)

        join(party, bob)
        assertEquals(ClientPhase.JOINED, bob.state.phase)
        assertNull(bob.state.error)
        assertEquals(2, party.host.state.value.session.players.size)
    }

    @Test
    fun joiningAHostThatStoppedAdvertisingFailsAndGoesBackToIdle() = runTest {
        val party = party()
        val bob = newGuest(party, "p-bob")
        bob.controller.startDiscovery()
        party.hostTransport.stopAdvertising()

        bob.controller.join(party.hostTransport.endpointId)
        advanceUntilIdle()

        assertEquals(ClientPhase.IDLE, bob.state.phase)
        assertEquals(ClientError.Transport(TransportOperation.REQUEST_CONNECTION), bob.state.error)
        bob.controller.dismissError()
        assertNull(bob.state.error)
    }

    @Test
    fun hostLeavingDuringTheHandshakeSendsTheGuestBackToIdle() = runTest {
        val party = party()
        val bob = newGuest(party, "p-bob")
        bob.controller.startDiscovery()
        bob.controller.join(party.hostTransport.endpointId)
        bob.controller.acceptConnection()

        party.host.close()
        advanceUntilIdle()

        assertEquals(ClientPhase.IDLE, bob.state.phase)
        assertEquals(ClientError.Transport(TransportOperation.CONNECT), bob.state.error)
    }

    @Test
    fun secondPhoneWithTheSameIdIsRefused() = runTest {
        val party = party()
        joinedGuest(party, "p-bob")
        val impostor = joinedGuest(party, "p-bob")

        assertEquals(ClientPhase.ENDED, impostor.state.phase)
        assertEquals(ClientError.PlayerIdRejected, impostor.state.error)
        assertEquals(1, party.host.state.value.session.players.count { it.id == "p-bob" })
    }

    @Test
    fun hostClaimingTheGuestsIdIsAnsweredWithBye() = runTest {
        val raw = rawHost()

        raw.toGuest(NetMessage.Hello("p-bob", "Bob", isHost = true))
        advanceUntilIdle()

        assertEquals(NetMessage.Bye(HostSessionController.INVALID_PLAYER_ID), raw.received.last())
    }

    // --- Photos and manifests ------------------------------------------------------------------

    @Test
    fun photosImportedBeforeJoiningAreAnnouncedOnceConnected() = runTest {
        val party = party()
        val bob = newGuest(party, "p-bob")
        importPhoto(bob, "b1", photo(1))
        importPhoto(bob, "b2", photo(2))

        join(party, bob)
        importPhoto(bob, "b3", photo(3))
        advanceUntilIdle()

        val session = party.host.state.value.session
        assertEquals(listOf("b1", "b2", "b3"), session.pickPool)
        assertEquals(3, session.manifestSizes["p-bob"])
        assertEquals(session, bob.state.session)
    }

    @Test
    fun modeChangeReachesTheGuest() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")

        party.host.changeMode(GameModePresets.Casual)
        advanceUntilIdle()

        assertEquals(GameModePresets.Casual, bob.state.session?.mode)
    }

    @Test
    fun modeChangedMessageUpdatesTheMode() = runTest {
        val raw = rawHost()
        raw.toGuest(NetMessage.StateSnapshot(lobby))
        raw.toGuest(NetMessage.ModeChanged(GameModePresets.Champion))
        advanceUntilIdle()

        assertEquals(GameModePresets.Champion, raw.guest.state.session?.mode)
    }

    @Test
    fun guestSaysHelloThenAnnouncesItsPhotos() = runTest {
        val raw = rawHost()

        assertEquals(NetMessage.Hello("p-bob", "Bob", isHost = false), raw.received.first())
        assertEquals(NetMessage.Manifest("p-bob", listOf("b1")), raw.received[1])
    }

    @Test
    fun photoRequestOutsideItsRoundIsIgnored() = runTest {
        val raw = rawHost()
        raw.toGuest(NetMessage.StateSnapshot(lobby))

        raw.toGuest(NetMessage.RequestMedia("b1"))
        advanceUntilIdle()

        assertTrue(raw.photos.isEmpty(), "no round is running: the photo stays on the phone")
    }

    // --- Playing -------------------------------------------------------------------------------

    @Test
    fun fullGameWithThreeGuestsShowsEveryPhotoAndEndsWithTheSameScoresEverywhere() = runTest {
        val party = party()
        val guests = listOf(joinedGuest(party, "p-bob"), joinedGuest(party, "p-carol"), joinedGuest(party, "p-dan"))
        val photos = mapOf("a1" to photo(1), "b1" to photo(2), "c1" to photo(3), "d1" to photo(4))
        importHostPhoto(party, "a1", photos.getValue("a1"))
        importPhoto(guests[0], "b1", photos.getValue("b1"))
        importPhoto(guests[1], "c1", photos.getValue("c1"))
        importPhoto(guests[2], "d1", photos.getValue("d1"))
        advanceUntilIdle()

        party.host.startGame()
        val played = mutableListOf<String>()
        while (party.host.state.value.session.state == SessionState.IN_ROUND) {
            advanceUntilIdle()
            val session = party.host.state.value.session
            val mediaId = session.currentRound!!.mediaItemId
            val owner = session.mediaOwners.getValue(mediaId)
            played += mediaId

            for (guest in guests) {
                assertEquals(session, guest.state.session, "${guest.id} renders the host's session")
                assertEquals(guest.id == owner, guest.state.isRoundOwner)
                assertContentEquals(photos.getValue(mediaId), shownBytes(guest, photos), "${guest.id} shows $mediaId")
            }

            if (owner != alice.id) party.host.submitVote(owner)
            guests.filter { it.id != owner }.forEach { it.controller.submitVote(owner) }
            advanceUntilIdle()
            assertTrue(guests.filter { it.id != owner }.all { it.state.hasVoted })
            assertEquals(SessionState.REVEAL, party.host.state.value.session.state, "everyone voted")
            guests.forEach { assertEquals(owner, it.state.session?.currentRound?.revealedOwnerId) }
            party.host.nextRound()
        }

        advanceUntilIdle()
        val final = party.host.state.value.session
        assertEquals(SessionState.ENDED, final.state)
        assertEquals(setOf("a1", "b1", "c1", "d1"), played.toSet())
        assertEquals(mapOf(alice.id to 3, "p-bob" to 3, "p-carol" to 3, "p-dan" to 3), final.scores)
        guests.forEach {
            assertEquals(final, it.state.session)
            assertNull(it.state.currentRoundUri)
        }
    }

    @Test
    fun voteIsTimedOnTheGuestsClock() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")
        importHostPhoto(party, "a1", photo(1))
        party.host.startGame()
        advanceUntilIdle()

        advanceTimeBy(4_000)
        val sentAt = testScheduler.currentTime
        bob.controller.submitVote(alice.id)
        advanceUntilIdle()

        val round = party.host.state.value.session.currentRound!!
        assertEquals(sentAt - round.startedAt, round.votes.getValue("p-bob").elapsedMs)
    }

    @Test
    fun ownerCannotVoteOnTheirOwnPhoto() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")
        importPhoto(bob, "b1", photo(1))
        advanceUntilIdle()
        party.host.startGame()
        advanceUntilIdle()

        assertTrue(bob.state.isRoundOwner)
        assertEquals("content://p-bob/b1", bob.state.currentRoundUri, "the owner shows their own file")
        bob.controller.submitVote(alice.id)
        advanceUntilIdle()

        assertEquals(emptyMap(), party.host.state.value.session.currentRound!!.votes)
    }

    @Test
    fun voteOutsideARoundIsNotSent() = runTest {
        val raw = rawHost()
        raw.guest.controller.submitVote("host")
        raw.toGuest(NetMessage.StateSnapshot(lobby))
        advanceUntilIdle()

        raw.guest.controller.submitVote("host")
        advanceUntilIdle()

        assertTrue(raw.received.none { it is NetMessage.VoteCast })
    }

    @Test
    fun roundTimerRevealsOnTheGuestsScreenWhenNobodyVotes() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")
        importHostPhoto(party, "a1", photo(1))
        party.host.startGame()
        advanceUntilIdle()
        assertEquals(SessionState.IN_ROUND, bob.state.session?.state)

        advanceTimeBy(photoTimeoutMs + 1)
        advanceUntilIdle()

        assertEquals(SessionState.REVEAL, bob.state.session?.state)
        assertEquals(alice.id, bob.state.session?.currentRound?.revealedOwnerId)
    }

    @Test
    fun gameCompletesForGuestsOnSlowUnevenLinks() = runTest {
        val party = party()
        val guests = List(5) { joinedGuest(party, "p-$it") }
        val photos = mutableMapOf<String, ByteArray>()
        guests.forEachIndexed { index, guest ->
            party.network.setConditions(
                party.hostTransport,
                guest.transport,
                LinkConditions(latencyMs = 30L + 200L * index, bytesPerSecond = 1_500L * (index + 1))
            )
            photos["g$index"] = photo(index + 7)
            importPhoto(guest, "g$index", photos.getValue("g$index"))
        }
        advanceUntilIdle()

        party.host.startGame()
        var rounds = 0
        while (party.host.state.value.session.state == SessionState.IN_ROUND) {
            advanceUntilIdle()
            val session = party.host.state.value.session
            val owner = session.mediaOwners.getValue(session.currentRound!!.mediaItemId)
            for (guest in guests) {
                assertContentEquals(photos.getValue(session.currentRound!!.mediaItemId), shownBytes(guest, photos))
                if (guest.id != owner) guest.controller.submitVote(owner)
            }
            party.host.submitVote(owner)
            advanceUntilIdle()
            assertEquals(SessionState.REVEAL, party.host.state.value.session.state)
            rounds++
            party.host.nextRound()
        }
        advanceUntilIdle()

        assertEquals(5, rounds)
        guests.forEach {
            assertEquals(party.host.state.value.session, it.state.session)
            assertEquals(4, it.state.session?.scores?.get(it.id))
        }
    }

    @Test
    fun guestSeesNoStalePhotoWhileTheNextOneIsOnItsWay() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")
        val carol = joinedGuest(party, "p-carol")
        importHostPhoto(party, "a1", photo(1))
        importHostPhoto(party, "a2", photo(2))
        party.network.setConditions(party.hostTransport, bob.transport, LinkConditions(latencyMs = 50, bytesPerSecond = 100))
        advanceUntilIdle()

        party.host.startGame()
        advanceTimeBy(60)
        assertEquals(SessionState.IN_ROUND, bob.state.session?.state, "the snapshot is there")
        assertNull(bob.state.currentRoundUri, "the photo is still on its way")
        advanceUntilIdle()
        assertNotNull(bob.state.currentRoundUri)

        bob.controller.submitVote(alice.id)
        carol.controller.submitVote(alice.id)
        advanceUntilIdle()
        party.host.nextRound()
        advanceTimeBy(60)

        assertEquals(2, bob.state.session?.roundNumber)
        assertNull(bob.state.currentRoundUri, "the first round's photo is not shown over the second")
    }

    // --- Leaving and losing the host -----------------------------------------------------------

    @Test
    fun hostClosingEndsTheSessionAndDeletesReceivedPhotos() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")
        importHostPhoto(party, "a1", photo(1))
        party.host.startGame()
        advanceUntilIdle()
        val receivedUri = assertNotNull(bob.state.currentRoundUri)
        assertNotNull(bob.transport.readReceivedMedia(receivedUri))

        party.host.close()
        advanceUntilIdle()

        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(ClientError.HostLost, bob.state.error)
        assertNull(bob.state.session)
        assertNull(bob.state.currentRoundUri)
        assertNull(bob.transport.readReceivedMedia(receivedUri), "the host's photo is gone from the guest's phone")
    }

    @Test
    fun hostOutOfRangeEndsTheSession() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")

        party.network.cut(party.hostTransport, bob.transport)
        advanceUntilIdle()

        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(ClientError.HostLost, bob.state.error)
        assertEquals(listOf(alice.id), party.host.state.value.session.players.map { it.id })
    }

    @Test
    fun byeFromTheHostEndsTheSession() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")

        party.hostTransport.send(party.hostTransport.connectedEndpoints.value.single(), NetMessage.Bye("see you"))
        advanceUntilIdle()

        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(ClientError.HostEndedSession, bob.state.error)
        assertEquals(emptyList(), bob.transport.connectedEndpoints.value)
    }

    @Test
    fun guestWhoLeavesIsRemovedAndTheGameGoesOn() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")
        val carol = joinedGuest(party, "p-carol")
        importHostPhoto(party, "a1", photo(1))
        importHostPhoto(party, "a2", photo(2))
        party.host.startGame()
        advanceUntilIdle()

        carol.controller.leave()
        bob.controller.submitVote(alice.id)
        advanceUntilIdle()

        assertEquals(ClientPhase.ENDED, carol.state.phase)
        assertNull(carol.state.error, "leaving is not an error")
        assertEquals(listOf(alice.id, "p-bob"), party.host.state.value.session.players.map { it.id })
        assertEquals(SessionState.REVEAL, bob.state.session?.state, "Carol no longer holds up the round")
    }

    @Test
    fun ownerLostDuringTheirPhotoTransferLeavesTheRoundToTheTimer() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")
        val carol = joinedGuest(party, "p-carol")
        importPhoto(bob, "b1", photo(1))
        advanceUntilIdle()
        party.network.cutDuringNextTransfer(bob.transport, party.hostTransport)

        party.host.startGame()
        advanceUntilIdle()
        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(ClientError.HostLost, bob.state.error)
        assertNull(carol.state.currentRoundUri, "the photo never arrived")

        advanceTimeBy(photoTimeoutMs + 1)
        advanceUntilIdle()
        assertEquals(SessionState.REVEAL, carol.state.session?.state)
    }

    /**
     * Rejoining works in the lobby only: the engine takes new players there, as in the prototype.
     * Resuming mid-game is the reconnection work of M4 (spec §4, audit plan).
     */
    @Test
    fun guestWhoDropsInTheLobbyRejoinsWithANewControllerAndPlays() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob", "Bob")
        val carol = joinedGuest(party, "p-carol", "Carol")
        importHostPhoto(party, "a1", photo(1))
        importPhoto(bob, "b1", photo(2))
        advanceUntilIdle()

        party.network.cut(party.hostTransport, bob.transport)
        advanceUntilIdle()
        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(listOf(alice.id, "p-carol"), party.host.state.value.session.players.map { it.id })

        // The app makes a new controller on the same phone and transport, under the same player id,
        // and imports the same photo again.
        val bobAgain = Guest(
            bob.transport,
            ClientSessionController(bob.transport, controllerScope(), bob.player) { testScheduler.currentTime }.also { it.start() },
            bob.player
        )
        importPhoto(bobAgain, "b1", photo(2))
        join(party, bobAgain)

        val session = party.host.state.value.session
        assertEquals(ClientPhase.JOINED, bobAgain.state.phase)
        assertEquals(listOf(alice.id, "p-carol", "p-bob"), session.players.map { it.id })
        assertEquals(listOf("a1", "b1"), session.pickPool, "the photo is not counted twice")
        assertEquals(session, bobAgain.state.session)

        party.host.startGame()
        while (party.host.state.value.session.state == SessionState.IN_ROUND) {
            advanceUntilIdle()
            val round = party.host.state.value.session
            val mediaId = round.currentRound!!.mediaItemId
            val owner = round.mediaOwners.getValue(mediaId)
            assertNotNull(bobAgain.state.currentRoundUri, "Bob shows $mediaId")
            assertNotNull(carol.state.currentRoundUri, "Carol shows $mediaId")
            if (owner != alice.id) party.host.submitVote(owner)
            listOf(bobAgain, carol).filter { it.id != owner }.forEach { it.controller.submitVote(owner) }
            advanceUntilIdle()
            assertEquals(SessionState.REVEAL, party.host.state.value.session.state)
            party.host.nextRound()
        }
        advanceUntilIdle()

        assertEquals(SessionState.ENDED, bobAgain.state.session?.state)
        assertEquals(party.host.state.value.session, bobAgain.state.session)
        assertEquals(party.host.state.value.session, carol.state.session)
    }

    @Test
    fun gameGoesOnWithoutAGuestWhoDropsMidRound() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")
        val carol = joinedGuest(party, "p-carol")
        importHostPhoto(party, "a1", photo(1))
        importHostPhoto(party, "a2", photo(2))
        party.host.startGame()
        advanceUntilIdle()

        party.network.cut(party.hostTransport, bob.transport)
        carol.controller.submitVote(alice.id)
        advanceUntilIdle()

        assertEquals(ClientError.HostLost, bob.state.error)
        assertEquals(SessionState.REVEAL, carol.state.session?.state, "Carol's vote was the last one needed")
        party.host.nextRound()
        advanceUntilIdle()
        carol.controller.submitVote(alice.id)
        advanceUntilIdle()
        party.host.nextRound()
        advanceUntilIdle()
        assertEquals(SessionState.ENDED, carol.state.session?.state)
        assertEquals(2, carol.state.session?.scores?.get("p-carol"))
    }

    @Test
    fun afterLeavingTheControllerIgnoresEverything() = runTest {
        val party = party()
        val bob = joinedGuest(party, "p-bob")
        bob.controller.leave()
        advanceUntilIdle()

        bob.controller.startDiscovery()
        bob.controller.join(party.hostTransport.endpointId)
        importPhoto(bob, "b1", photo(1))
        bob.controller.submitVote(alice.id)
        advanceUntilIdle()

        assertEquals(ClientSessionState(localPlayerId = "p-bob", phase = ClientPhase.ENDED), bob.state)
        assertEquals(emptyList(), bob.transport.connectedEndpoints.value)
        assertEquals(1, party.host.state.value.session.players.size)
    }

    // --- A hand-driven host, to see exactly what the guest sends -------------------------------

    private val lobby = Session(id = "s", hostId = "host", mode = GameModePresets.Competitive, players = emptyList(), state = SessionState.LOBBY)

    private class RawHost(val transport: FakeTransport, val guest: Guest) {
        val received = mutableListOf<NetMessage>()
        val photos = mutableListOf<String>()
        fun toGuest(message: NetMessage) = transport.send(guest.transport.endpointId, message)
    }

    /** A host played by the test on a bare [FakeTransport], joined by guest "p-bob" who imported "b1". */
    private fun TestScope.rawHost(): RawHost {
        val network = FakeNetwork(this, Random(1))
        val hostTransport = network.newDevice()
        val guestTransport = network.newDevice()
        val bob = LocalPlayer("p-bob", "Bob")
        val guest = Guest(guestTransport, ClientSessionController(guestTransport, controllerScope(), bob) { testScheduler.currentTime }, bob)
        val raw = RawHost(hostTransport, guest)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            hostTransport.events.collect { event ->
                when (event) {
                    is TransportEvent.MessageReceived -> raw.received += event.message
                    is TransportEvent.MediaReceived -> raw.photos += event.mediaId
                    else -> Unit
                }
            }
        }
        hostTransport.startAdvertising("Host")
        guest.controller.start()
        importPhoto(guest, "b1", photo(1))
        guest.controller.startDiscovery()
        guest.controller.join(hostTransport.endpointId)
        guest.controller.acceptConnection()
        hostTransport.acceptConnection(guestTransport.endpointId)
        advanceUntilIdle()
        return raw
    }
}
