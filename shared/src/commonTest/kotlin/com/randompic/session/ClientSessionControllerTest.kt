@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.game.withoutMinimum
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.Round
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.Vote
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** [ClientSessionController] against a real [HostSessionController], every phone on [FakeNetwork]. */
class ClientSessionControllerTest {

    private val alice = LocalPlayer("host-alice", "Alice")

    /** Competitive, the default mode, reveals after 30 s. */
    private val photoTimeoutMs = 30_000L

    private fun TestScope.party() = SimulatedParty(this, hostPlayer = alice)

    private fun photo(seed: Int) = ByteArray(300) { (it * seed + 1).toByte() }

    // --- Finding the host ----------------------------------------------------------------------

    @Test
    fun discoveryListsTheHostOnceAndForgetsItWhenItStopsAdvertising() = runTest {
        val party = party()
        val bob = party.newGuest("p-bob")

        bob.controller.startDiscovery()
        assertEquals(ClientPhase.DISCOVERING, bob.state.phase)
        assertEquals(listOf("Alice"), bob.state.discoveredEndpoints.map { it.endpointName })
        assertEquals(party.hostTransport.endpointId, bob.state.discoveredEndpoints.single().endpointId)

        party.hostTransport.stopAdvertising()
        assertEquals(emptyList(), bob.state.discoveredEndpoints)
    }

    @Test
    fun aHostileHostNameIsCleanedBeforeTheListShowsIt() = runTest {
        val party = party()
        val bob = party.newGuest("p-bob")
        party.hostTransport.stopAdvertising()
        party.network.newDevice().startAdvertising("\u202EMallory\u0007" + "!".repeat(1_000))

        bob.controller.startDiscovery()

        assertEquals(listOf("Mallory" + "!".repeat(17)), bob.state.discoveredEndpoints.map { it.endpointName })
    }

    @Test
    fun cancelDiscoveryStopsTheScan() = runTest {
        val party = party()
        val bob = party.newGuest("p-bob")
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
        val bob = party.newGuest("p-bob", "Bob")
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
        assertEquals(party.host.state.value.session.viewFor(bob.id), bob.state.session)
        assertNull(bob.state.error)
    }

    @Test
    fun guestWhoRejectsTheCodeNeverJoins() = runTest {
        val party = party()
        val bob = party.newGuest("p-bob")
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
        val bob = party.newGuest("p-bob")
        bob.controller.startDiscovery()
        bob.controller.join(party.hostTransport.endpointId)
        bob.controller.acceptConnection()

        party.host.rejectConnection(bob.transport.endpointId)
        advanceUntilIdle()
        assertEquals(ClientPhase.IDLE, bob.state.phase)
        assertEquals(ClientError.ConnectionDeclined, bob.state.error)

        party.join(bob)
        assertEquals(ClientPhase.JOINED, bob.state.phase)
        assertNull(bob.state.error)
        assertEquals(2, party.host.state.value.session.players.size)
    }

    @Test
    fun joiningAHostThatStoppedAdvertisingFailsAndGoesBackToIdle() = runTest {
        val party = party()
        val bob = party.newGuest("p-bob")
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
        val bob = party.newGuest("p-bob")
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
        party.joinedGuest("p-bob")
        val impostor = party.joinedGuest("p-bob")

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
        val bob = party.newGuest("p-bob")
        party.importPhoto(bob, "b1", photo(1))
        party.importPhoto(bob, "b2", photo(2))

        party.join(bob)
        party.importPhoto(bob, "b3", photo(3))
        advanceUntilIdle()

        val session = party.host.state.value.session
        assertEquals(listOf("b1", "b2", "b3"), session.pickPool)
        assertEquals(3, session.manifestSizes["p-bob"])
        assertEquals(session.viewFor(bob.id), bob.state.session)
    }

    @Test
    fun modeChangeReachesTheGuest() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")

        party.host.changeMode(GameModePresets.Casual)
        advanceUntilIdle()

        assertEquals(GameModePresets.Casual, bob.state.session?.mode)
    }

    @Test
    fun theHostsMinimumOfPhotosReachesTheGuestInTheLobby() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")
        party.host.changeMode(GameModePresets.Champion)

        party.host.changeMinimumPhotos(35)
        advanceUntilIdle()

        assertEquals(MinimumPhotosConstraint(35), bob.state.session?.mode?.importConstraint)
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
    fun theHostsRenewalOfferLastsUntilTheNextGame() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")
        party.importHostPhoto("a1", photo(1))
        party.host.startGame()
        advanceUntilIdle()
        advanceTimeBy(photoTimeoutMs + 1)
        party.host.returnToLobby()
        advanceUntilIdle()
        assertEquals(SessionState.LOBBY, bob.state.session?.state)
        assertFalse(bob.state.renewalOffered)

        party.host.offerRenewal()
        advanceUntilIdle()
        assertTrue(bob.state.renewalOffered)
        party.host.changeMode(GameModePresets.Casual)
        advanceUntilIdle()
        assertTrue(bob.state.renewalOffered, "a change in the lobby keeps it")

        party.host.changeMode(GameModePresets.Competitive.withoutMinimum())
        party.host.startGame()
        advanceUntilIdle()
        assertEquals(SessionState.IN_ROUND, bob.state.session?.state)
        assertFalse(bob.state.renewalOffered)
    }

    @Test
    fun aRenewalOfferedDuringAGameIsIgnored() = runTest {
        val raw = rawHost()
        raw.toGuest(NetMessage.RenewalOffered)
        advanceUntilIdle()
        assertFalse(raw.guest.state.renewalOffered, "no lobby yet")

        raw.toGuest(NetMessage.StateSnapshot(lobby.copy(state = SessionState.IN_ROUND)))
        raw.toGuest(NetMessage.RenewalOffered)
        advanceUntilIdle()
        assertFalse(raw.guest.state.renewalOffered)
    }

    @Test
    fun guestSaysHelloThenAnnouncesItsPhotos() = runTest {
        val raw = rawHost()

        assertEquals(NetMessage.Hello("p-bob", "Bob", isHost = false), raw.received.first())
        assertEquals(NetMessage.Manifest(listOf("b1")), raw.received[1])
    }

    @Test
    fun photoRequestOutsideItsRoundIsIgnored() = runTest {
        val raw = rawHost()
        raw.toGuest(NetMessage.StateSnapshot(lobby))

        raw.toGuest(NetMessage.RequestMedia("b1"))
        advanceUntilIdle()

        assertTrue(raw.photos.isEmpty(), "no round is running: the photo stays on the phone")
    }

    @Test
    fun guestKeepsOnlyTheCurrentRoundsPhotoFromItsHost() = runTest {
        val raw = rawHost()
        val inRound = lobby.copy(
            state = SessionState.IN_ROUND,
            currentRound = com.randompic.model.Round(mediaItemId = "a1", startedAt = 0)
        )
        raw.toGuest(NetMessage.StateSnapshot(inRound))
        advanceUntilIdle()

        raw.transport.addLocalMedia("content://host/x", ByteArray(100) { 1 })
        raw.transport.sendMedia(listOf(raw.guest.transport.endpointId), "a2", "content://host/x")
        advanceUntilIdle()
        assertNull(raw.guest.state.currentRoundUri)
        assertEquals(ClientError.Transport(TransportOperation.RECEIVE_MEDIA), raw.guest.state.error)
        raw.guest.controller.dismissError()

        raw.transport.sendMedia(listOf(raw.guest.transport.endpointId), "a1", "content://host/x")
        advanceUntilIdle()
        assertNotNull(raw.guest.state.currentRoundUri, "the round's photo from the host is kept")
        assertNull(raw.guest.state.error)
    }

    // --- Playing -------------------------------------------------------------------------------

    @Test
    fun fullGameWithThreeGuestsShowsEveryPhotoAndEndsWithTheSameScoresEverywhere() = runTest {
        val party = party()
        val guests = listOf(party.joinedGuest("p-bob"), party.joinedGuest("p-carol"), party.joinedGuest("p-dan"))
        val photos = mapOf("a1" to photo(1), "b1" to photo(2), "c1" to photo(3), "d1" to photo(4))
        party.importHostPhoto("a1", photos.getValue("a1"))
        party.importPhoto(guests[0], "b1", photos.getValue("b1"))
        party.importPhoto(guests[1], "c1", photos.getValue("c1"))
        party.importPhoto(guests[2], "d1", photos.getValue("d1"))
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
                assertEquals(session.viewFor(guest.id), guest.state.session, "${guest.id} renders the host's session")
                assertContentEquals(photos.getValue(mediaId), party.shownBytes(guest, photos), "${guest.id} shows $mediaId")
            }

            party.host.submitVote(owner)
            guests.forEach { it.controller.submitVote(owner) }
            advanceUntilIdle()
            assertTrue(guests.all { it.state.hasVoted })
            assertEquals(SessionState.REVEAL, party.host.state.value.session.state, "everyone voted")
            guests.forEach { assertEquals(owner, it.state.session?.currentRound?.revealedOwnerId) }
            party.host.nextRound()
        }

        advanceUntilIdle()
        val final = party.host.state.value.session
        assertEquals(SessionState.ENDED, final.state)
        assertEquals(setOf("a1", "b1", "c1", "d1"), played.toSet())
        // Four rounds, four right guesses each: everyone recognizes their own photo too.
        assertEquals(mapOf(alice.id to 4, "p-bob" to 4, "p-carol" to 4, "p-dan" to 4), final.scores)
        guests.forEach {
            assertEquals(final.viewFor(it.id), it.state.session)
            assertNull(it.state.currentRoundUri)
        }
    }

    @Test
    fun voteIsTimedOnTheGuestsClock() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")
        party.importHostPhoto("a1", photo(1))
        party.host.startGame()
        advanceUntilIdle()

        advanceTimeBy(4_000)
        val sentAt = testScheduler.currentTime
        bob.controller.submitVote(alice.id)
        advanceUntilIdle()

        val round = party.host.state.value.session.currentRound!!
        // From the round's arrival on Bob's phone (issue #237), one trip after the host drew it.
        assertEquals(sentAt - round.startedAt - LinkConditions().latencyMs, round.votes.getValue("p-bob").elapsedMs)
    }

    @Test
    fun ownerVotesOnTheirOwnPhotoLikeEveryone() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")
        party.importPhoto(bob, "b1", photo(1))
        advanceUntilIdle()
        party.host.startGame()
        advanceUntilIdle()

        assertEquals("content://p-bob/b1", bob.state.currentRoundUri, "the owner shows their own file")
        bob.controller.submitVote(alice.id)
        advanceUntilIdle()

        assertEquals(alice.id, party.host.state.value.session.currentRound!!.votes.getValue("p-bob").guessedOwnerId)
        assertTrue(bob.state.hasVoted)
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
        val bob = party.joinedGuest("p-bob")
        party.importHostPhoto("a1", photo(1))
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
        val guests = List(5) { party.joinedGuest("p-$it") }
        val photos = mutableMapOf<String, ByteArray>()
        guests.forEachIndexed { index, guest ->
            party.network.setConditions(
                party.hostTransport,
                guest.transport,
                LinkConditions(latencyMs = 30L + 200L * index, bytesPerSecond = 1_500L * (index + 1))
            )
            photos["g$index"] = photo(index + 7)
            party.importPhoto(guest, "g$index", photos.getValue("g$index"))
        }
        advanceUntilIdle()

        party.host.startGame()
        var rounds = 0
        while (party.host.state.value.session.state == SessionState.IN_ROUND) {
            advanceUntilIdle()
            val session = party.host.state.value.session
            val owner = session.mediaOwners.getValue(session.currentRound!!.mediaItemId)
            for (guest in guests) {
                assertContentEquals(photos.getValue(session.currentRound!!.mediaItemId), party.shownBytes(guest, photos))
                guest.controller.submitVote(owner)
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
            assertEquals(party.host.state.value.session.viewFor(it.id), it.state.session)
            assertEquals(5, it.state.session?.scores?.get(it.id), "right on every round, their own included")
        }
    }

    @Test
    fun guestSeesNoStalePhotoWhileTheNextOneIsOnItsWay() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")
        val carol = party.joinedGuest("p-carol")
        party.importHostPhoto("a1", photo(1))
        party.importHostPhoto("a2", photo(2))
        party.network.setConditions(party.hostTransport, bob.transport, LinkConditions(latencyMs = 50, bytesPerSecond = 100))
        advanceUntilIdle()

        party.host.startGame()
        advanceTimeBy(60)
        assertEquals(SessionState.IN_ROUND, bob.state.session?.state, "the snapshot is there")
        assertNull(bob.state.currentRoundUri, "the photo is still on its way")
        advanceUntilIdle()
        assertNotNull(bob.state.currentRoundUri)

        party.host.submitVote(alice.id)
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
        val bob = party.joinedGuest("p-bob")
        party.importHostPhoto("a1", photo(1))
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
        val bob = party.joinedGuest("p-bob")

        party.network.cut(party.hostTransport, bob.transport)
        advanceUntilIdle()

        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(ClientError.HostLost, bob.state.error)
        assertEquals(listOf(alice.id), party.host.state.value.session.players.map { it.id })
    }

    @Test
    fun byeFromTheHostEndsTheSession() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")

        party.hostTransport.send(party.hostTransport.connectedEndpoints.value.single(), NetMessage.Bye("see you"))
        advanceUntilIdle()

        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(ClientError.HostEndedSession, bob.state.error)
        assertEquals(emptyList(), bob.transport.connectedEndpoints.value)
    }

    @Test
    fun guestWhoLeavesIsRemovedAndTheGameGoesOn() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")
        val carol = party.joinedGuest("p-carol")
        party.importHostPhoto("a1", photo(1))
        party.importHostPhoto("a2", photo(2))
        party.host.startGame()
        advanceUntilIdle()

        party.host.submitVote(alice.id)
        carol.controller.leave()
        bob.controller.submitVote(alice.id)
        advanceUntilIdle()

        assertEquals(ClientPhase.ENDED, carol.state.phase)
        assertNull(carol.state.error, "leaving is not an error")
        assertEquals(SessionState.REVEAL, bob.state.session?.state, "Carol no longer holds up the round")
        advanceTimeBy(DEFAULT_COME_BACK_MS + 1)
        advanceUntilIdle()
        assertEquals(listOf(alice.id, "p-bob"), bob.state.session?.players?.map { it.id })
    }

    @Test
    fun ownerLostDuringTheirPhotoTransferSkipsTheRound() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")
        val carol = party.joinedGuest("p-carol")
        party.importPhoto(bob, "b1", photo(1))
        advanceUntilIdle()
        party.network.cutDuringNextTransfer(bob.transport, party.hostTransport)

        party.host.startGame()
        advanceUntilIdle()
        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(ClientError.HostLost, bob.state.error)
        assertNull(carol.state.currentRoundUri, "the photo never arrived")
        // Bob's photo was the only one: the round is skipped and the game is over, at once.
        assertEquals(SessionState.ENDED, carol.state.session?.state)
        assertEquals(0, carol.state.session?.roundNumber)
    }

    /**
     * In the lobby, a player who drops leaves at once and joins again like anyone. During a game
     * their place waits for them: see `aGuestCutDuringARoundComesBackWithTheirPhotos` (issue #236).
     */
    @Test
    fun guestWhoDropsInTheLobbyRejoinsWithANewControllerAndPlays() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob", "Bob")
        val carol = party.joinedGuest("p-carol", "Carol")
        party.importHostPhoto("a1", photo(1))
        party.importPhoto(bob, "b1", photo(2))
        advanceUntilIdle()

        party.network.cut(party.hostTransport, bob.transport)
        advanceUntilIdle()
        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(listOf(alice.id, "p-carol"), party.host.state.value.session.players.map { it.id })

        // The app makes a new controller on the same phone and transport, under the same player id,
        // and imports the same photo again.
        val bobAgain = party.rejoin(bob)
        party.importPhoto(bobAgain, "b1", photo(2))
        party.join(bobAgain)

        val session = party.host.state.value.session
        assertEquals(ClientPhase.JOINED, bobAgain.state.phase)
        assertEquals(listOf(alice.id, "p-carol", "p-bob"), session.players.map { it.id })
        assertEquals(listOf("a1", "b1"), session.pickPool, "the photo is not counted twice")
        assertEquals(session.viewFor(bobAgain.id), bobAgain.state.session)

        party.host.startGame()
        while (party.host.state.value.session.state == SessionState.IN_ROUND) {
            advanceUntilIdle()
            val round = party.host.state.value.session
            val mediaId = round.currentRound!!.mediaItemId
            val owner = round.mediaOwners.getValue(mediaId)
            assertNotNull(bobAgain.state.currentRoundUri, "Bob shows $mediaId")
            assertNotNull(carol.state.currentRoundUri, "Carol shows $mediaId")
            party.host.submitVote(owner)
            listOf(bobAgain, carol).forEach { it.controller.submitVote(owner) }
            advanceUntilIdle()
            assertEquals(SessionState.REVEAL, party.host.state.value.session.state)
            party.host.nextRound()
        }
        advanceUntilIdle()

        assertEquals(SessionState.ENDED, bobAgain.state.session?.state)
        assertEquals(party.host.state.value.session.viewFor(bobAgain.id), bobAgain.state.session)
        assertEquals(party.host.state.value.session.viewFor(carol.id), carol.state.session)
    }

    /** Connects [guest] to a phone that accepts them and then says nothing it can read. */
    private fun TestScope.connectToASilentHost(party: SimulatedParty, guest: SimulatedGuest): FakeTransport {
        val silent = party.network.newDevice()
        silent.startAdvertising("Zoe")
        guest.controller.startDiscovery()
        guest.controller.join(silent.endpointId)
        runCurrent()
        guest.controller.acceptConnection()
        silent.acceptConnection(guest.transport.endpointId)
        runCurrent()
        assertEquals(ClientPhase.JOINED, guest.state.phase)
        assertNull(guest.state.session)
        return silent
    }

    @Test
    fun aGuestDoesNotWaitForeverForAHostThatNeverSendsItsState() = runTest {
        // As between two versions of the app: each drops the other's messages (issue #235).
        val party = party()
        val bob = party.newGuest("p-bob")
        connectToASilentHost(party, bob)

        advanceTimeBy(DEFAULT_HOST_ANSWER_TIMEOUT_MS - 1)
        runCurrent()
        assertEquals(ClientPhase.JOINED, bob.state.phase)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(ClientPhase.ENDED, bob.state.phase)
        assertEquals(ClientError.HostSilent, bob.state.error)
    }

    @Test
    fun onceTheHostAnsweredTheGuestStays() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")
        advanceTimeBy(DEFAULT_HOST_ANSWER_TIMEOUT_MS * 2)
        runCurrent()
        assertEquals(ClientPhase.JOINED, bob.state.phase)
    }

    @Test
    fun aGuestWhoGaveUpIsNotToldAboutTheSilenceLater() = runTest {
        val party = party()
        val bob = party.newGuest("p-bob")
        connectToASilentHost(party, bob)
        bob.controller.leave()
        advanceTimeBy(DEFAULT_HOST_ANSWER_TIMEOUT_MS * 2)
        runCurrent()
        assertNull(bob.state.error)
    }

    @Test
    fun aGuestCutDuringARoundComesBackWithTheirPhotos() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob", "Bob")
        val carol = party.joinedGuest("p-carol", "Carol")
        party.importHostPhoto("a1", photo(1))
        listOf("b1", "b2").forEach { party.importPhoto(bob, it, photo(2)) }
        advanceUntilIdle()
        party.host.startGame()
        advanceUntilIdle()

        party.network.cut(party.hostTransport, bob.transport)
        advanceUntilIdle()
        assertEquals(ClientError.HostLost, bob.state.error)
        // Back under a new controller; this phone still has one of the two photos.
        val bobAgain = party.rejoin(bob)
        party.importPhoto(bobAgain, "b2", photo(2))
        party.join(bobAgain)

        assertEquals(ClientPhase.JOINED, bobAgain.state.phase)
        val shown = mutableSetOf<String>()
        while (party.host.state.value.session.state == SessionState.IN_ROUND) {
            advanceUntilIdle()
            val round = party.host.state.value.session
            shown += round.currentRound!!.mediaItemId
            for (guest in listOf(bobAgain, carol)) assertNotNull(guest.state.currentRoundUri, "${guest.id} shows the photo")
            party.host.submitVote("p-bob")
            listOf(bobAgain, carol).forEach { it.controller.submitVote("p-bob") }
            advanceUntilIdle()
            party.host.nextRound()
        }
        advanceUntilIdle()
        // The lost photo may have been on screen before the cut; it is never drawn after it.
        assertTrue(shown.containsAll(setOf("a1", "b2")), "$shown")
        assertEquals(party.host.state.value.session.viewFor("p-bob"), bobAgain.state.session)
    }

    @Test
    fun aStrangerLearnsThatAGameIsBeingPlayed() = runTest {
        val party = party()
        party.joinedGuest("p-bob")
        party.importHostPhoto("a1", photo(1))
        party.host.startGame()
        advanceUntilIdle()

        val dave = party.newGuest("p-dave")
        party.join(dave)

        assertEquals(ClientPhase.ENDED, dave.state.phase)
        assertEquals(ClientError.GameInProgress, dave.state.error)
    }

    @Test
    fun gameGoesOnWithoutAGuestWhoDropsMidRound() = runTest {
        val party = party()
        val bob = party.joinedGuest("p-bob")
        val carol = party.joinedGuest("p-carol")
        party.importHostPhoto("a1", photo(1))
        party.importHostPhoto("a2", photo(2))
        party.host.startGame()
        advanceUntilIdle()

        party.host.submitVote(alice.id)
        party.network.cut(party.hostTransport, bob.transport)
        carol.controller.submitVote(alice.id)
        advanceUntilIdle()

        assertEquals(ClientError.HostLost, bob.state.error)
        assertEquals(SessionState.REVEAL, carol.state.session?.state, "Carol's vote was the last one needed")
        party.host.nextRound()
        advanceUntilIdle()
        party.host.submitVote(alice.id)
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
        val bob = party.joinedGuest("p-bob")
        bob.controller.leave()
        advanceUntilIdle()

        bob.controller.startDiscovery()
        bob.controller.join(party.hostTransport.endpointId)
        party.importPhoto(bob, "b1", photo(1))
        bob.controller.submitVote(alice.id)
        advanceUntilIdle()

        assertEquals(ClientSessionState(localPlayerId = "p-bob", phase = ClientPhase.ENDED), bob.state)
        assertEquals(emptyList(), bob.transport.connectedEndpoints.value)
        assertEquals(1, party.host.state.value.session.players.size)
    }

    // --- A hand-driven host, to see exactly what the guest sends -------------------------------

    private val lobby = Session(id = "s", hostId = "host", mode = GameModePresets.Competitive, players = emptyList(), state = SessionState.LOBBY)

    private class RawHost(val transport: FakeTransport, val guest: SimulatedGuest) {
        val received = mutableListOf<NetMessage>()
        val photos = mutableListOf<String>()
        fun toGuest(message: NetMessage) = transport.send(guest.transport.endpointId, message)
    }

    /** A host played by the test on a bare [FakeTransport], joined by guest "p-bob" who imported "b1". */
    private fun TestScope.rawHost(guestClockOffsetMs: Long = 0): RawHost {
        val network = FakeNetwork(this, Random(1))
        val hostTransport = network.newDevice()
        val guestTransport = network.newDevice()
        val bob = LocalPlayer("p-bob", "Bob")
        val guest = SimulatedGuest(guestTransport, ClientSessionController(guestTransport, controllerScope(), bob) { testScheduler.currentTime + guestClockOffsetMs }, bob)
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
        guestTransport.addLocalMedia("content://p-bob/b1", photo(1))
        guest.controller.addLocalMedia(mapOf("b1" to "content://p-bob/b1"))
        guest.controller.startDiscovery()
        guest.controller.join(hostTransport.endpointId)
        guest.controller.acceptConnection()
        hostTransport.acceptConnection(guestTransport.endpointId)
        advanceUntilIdle()
        return raw
    }

    // --- The round's countdown, by this phone's own clock (audit S3, issue #237) ---------------

    private fun roundOf(startedAt: Long, durationMs: Long?, votes: Map<String, Vote> = emptyMap()) = lobby.copy(
        state = SessionState.IN_ROUND,
        roundNumber = 1,
        currentRound = Round("m1", startedAt = startedAt, deadlineAtMs = durationMs?.let { startedAt + it }, votes = votes)
    )

    /** Lets the message just sent reach the other phone. */
    private fun TestScope.arrive() {
        advanceTimeBy(LinkConditions().latencyMs)
        runCurrent()
    }

    @Test
    fun theCountdownIgnoresHowFarTheClocksAre() {
        for (offset in listOf(-5 * 60_000L, 0L, 7 * 60_000L)) runTest {
            val raw = rawHost(guestClockOffsetMs = offset)
            fun guestNow() = testScheduler.currentTime + offset
            fun left() = raw.guest.state.roundEndsAtMs!! - guestNow()
            val round = roundOf(startedAt = testScheduler.currentTime, durationMs = 30_000)

            raw.toGuest(NetMessage.StateSnapshot(round))
            arrive()
            assertEquals(30_000, left(), "clock off by $offset ms")

            // Someone votes ten seconds later: the count goes on, it does not start again.
            advanceTimeBy(10_000 - LinkConditions().latencyMs)
            raw.toGuest(NetMessage.StateSnapshot(round.copy(currentRound = round.currentRound!!.copy(votes = mapOf("x" to Vote("host", 1))))))
            arrive()
            assertEquals(20_000, left())

            raw.guest.controller.submitVote("host")
            arrive()
            assertEquals(10_000, raw.received.filterIsInstance<NetMessage.VoteCast>().single().elapsedMs)

            // The result has no countdown, and the next round starts its own.
            raw.toGuest(NetMessage.StateSnapshot(round.copy(state = SessionState.REVEAL)))
            arrive()
            assertNull(raw.guest.state.roundEndsAtMs)
            val next = roundOf(startedAt = testScheduler.currentTime, durationMs = 30_000)
            raw.toGuest(NetMessage.StateSnapshot(next.copy(currentRound = next.currentRound!!.copy(mediaItemId = "m2"))))
            arrive()
            assertEquals(30_000, left())
        }
    }

    // --- The round opens once its photo is on every phone (decision D9, issue #241) -------------

    private fun RawHost.sendRound(mediaId: String, isOpen: Boolean, startedAt: Long) {
        val round = roundOf(startedAt, durationMs = if (isOpen) 30_000 else null)
        toGuest(NetMessage.StateSnapshot(round.copy(currentRound = round.currentRound!!.copy(mediaItemId = mediaId, isOpen = isOpen))))
    }

    private fun RawHost.sendPhoto(mediaId: String) {
        transport.addLocalMedia("content://host/$mediaId", photo(3))
        transport.sendMedia(listOf(guest.transport.endpointId), mediaId, "content://host/$mediaId")
    }

    private val RawHost.photosAnnounced get() = received.filterIsInstance<NetMessage.PhotoReady>().map { it.mediaId }

    @Test
    fun theGuestSaysOnceThatTheRoundsPhotoIsHere() = runTest {
        val raw = rawHost()
        raw.sendRound("m1", isOpen = false, startedAt = 0)
        advanceUntilIdle()
        assertEquals(emptyList(), raw.photosAnnounced)

        raw.sendPhoto("m1")
        advanceUntilIdle()
        raw.sendRound("m1", isOpen = true, startedAt = 5)
        raw.sendPhoto("m1")
        advanceUntilIdle()
        assertEquals(listOf("m1"), raw.photosAnnounced)

        // Their own photo is there from the start, and a photo played again in the next game counts again.
        raw.sendRound("b1", isOpen = false, startedAt = 10)
        raw.toGuest(NetMessage.StateSnapshot(lobby))
        raw.sendRound("b1", isOpen = false, startedAt = 20)
        advanceUntilIdle()
        assertEquals(listOf("m1", "b1", "b1"), raw.photosAnnounced)
    }

    @Test
    fun nothingCountsBeforeTheRoundOpens() = runTest {
        val raw = rawHost(guestClockOffsetMs = -60_000)
        raw.sendRound("b1", isOpen = false, startedAt = 0)
        advanceTimeBy(4_000)
        assertNull(raw.guest.state.roundEndsAtMs)
        raw.guest.controller.submitVote("host")
        arrive()
        assertTrue(raw.received.none { it is NetMessage.VoteCast })

        raw.sendRound("b1", isOpen = true, startedAt = 4_000)
        arrive()
        assertEquals(30_000, raw.guest.state.roundEndsAtMs!! - (testScheduler.currentTime - 60_000))
        advanceTimeBy(1_500)
        raw.guest.controller.submitVote("host")
        arrive()
        assertEquals(1_500, raw.received.filterIsInstance<NetMessage.VoteCast>().single().elapsedMs)
    }

    @Test
    fun aVoteIsTimedFromThePhotoWhenItComesAfterTheOpening() = runTest {
        val raw = rawHost()
        raw.sendRound("m1", isOpen = true, startedAt = 0)
        advanceTimeBy(3_000)
        raw.sendPhoto("m1")
        advanceTimeBy(1_000)
        assertNotNull(raw.guest.state.currentRoundUri)
        raw.guest.controller.submitVote("host")
        advanceUntilIdle()
        val elapsed = raw.received.filterIsInstance<NetMessage.VoteCast>().single().elapsedMs
        assertTrue(elapsed in 900..1_000, "timed from the photo: $elapsed")
    }

    @Test
    fun aRoundWithoutATimerHasNoCountdown() = runTest {
        val raw = rawHost()
        raw.toGuest(NetMessage.StateSnapshot(roundOf(startedAt = 0, durationMs = null)))
        arrive()
        assertNotNull(raw.guest.state.session?.currentRound)
        assertNull(raw.guest.state.roundEndsAtMs)
    }
}
