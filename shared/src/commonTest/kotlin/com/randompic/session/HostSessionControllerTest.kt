@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.game.MAX_PHOTOS_PER_PLAYER
import com.randompic.game.withoutMinimum
import com.randompic.model.FALLBACK_DISPLAY_NAME
import com.randompic.model.MAX_DISPLAY_NAME_LENGTH
import com.randompic.model.SessionState
import com.randompic.model.totalRounds
import com.randompic.protocol.NetMessage
import com.randompic.transport.MAX_MEDIA_BYTES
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** [HostSessionController] against guests scripted on [FakeNetwork]. */
class HostSessionControllerTest {

    private val alice = LocalPlayer("host-alice", "Alice")
    /** Competitive, the default mode, reveals after 30 s. */
    private val photoTimeoutMs = 30_000L

    /** A host device and its controller, plus the network to add guests to. */
    private class Room(
        val network: FakeNetwork,
        val hostTransport: FakeTransport,
        val host: HostSessionController
    )

    private fun TestScope.room(revealHoldMs: Long? = null): Room {
        val network = FakeNetwork(this, Random(3))
        val hostTransport = network.newDevice()
        // Collected eagerly, and in the background so that runTest does not wait for it to end.
        val controllerScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val host = HostSessionController(
            transport = hostTransport,
            scope = controllerScope,
            localPlayer = alice,
            clock = { testScheduler.currentTime },
            random = Random(11),
            mode = GameModePresets.Competitive.withoutMinimum(),
            revealHoldMs = revealHoldMs
        )
        host.start()
        return Room(network, hostTransport, host)
    }

    /** Adds a guest, lets the host accept them, and waits for the Hello and the first snapshot. */
    private fun TestScope.join(room: Room, playerId: String, name: String): ScriptedGuest {
        val guest = ScriptedGuest(this, room.network.newDevice(), playerId, name)
        guest.requestToJoin(room.hostTransport)
        room.host.acceptConnection(guest.transport.endpointId)
        advanceUntilIdle()
        return guest
    }

    private fun photo(seed: Int) = ByteArray(200) { (it * seed).toByte() }

    // --- Joining -------------------------------------------------------------------------------

    @Test
    fun startAdvertisesUnderTheHostName() = runTest {
        val room = room()
        val guest = ScriptedGuest(this, room.network.newDevice(), "p-bob", "Bob")
        guest.transport.startDiscovery()

        val found = guest.events.filterIsInstance<TransportEvent.EndpointFound>().single()
        assertEquals(room.hostTransport.endpointId, found.endpoint.endpointId)
        assertEquals("Alice", found.endpoint.endpointName)
    }

    @Test
    fun guestJoinsOnlyOnceTheHostAcceptsTheCode() = runTest {
        val room = room()
        val guest = ScriptedGuest(this, room.network.newDevice(), "p-bob", "Bob")
        guest.requestToJoin(room.hostTransport)
        advanceUntilIdle()

        val pending = room.host.state.value.pendingConnections.single()
        val guestSide = guest.events.filterIsInstance<TransportEvent.ConnectionRequested>().single()
        assertEquals(guest.transport.endpointId, pending.endpointId)
        assertEquals("Bob", pending.endpointName)
        assertEquals(guestSide.pending.authenticationDigits, pending.authenticationDigits)
        assertEquals(1, room.host.state.value.session.players.size, "nobody joins before the host accepts")

        room.host.acceptConnection(pending.endpointId)
        advanceUntilIdle()

        val state = room.host.state.value
        assertEquals(emptyList(), state.pendingConnections)
        assertEquals(listOf(alice.id, "p-bob"), state.session.players.map { it.id })
        val bob = state.session.players.last()
        assertEquals("Bob", bob.displayName)
        assertEquals(guest.transport.endpointId, bob.deviceEndpointId)
        assertFalse(bob.isHost)
        assertEquals(room.hostTransport.endpointId, guest.hostEndpointId)
        val hello = guest.events.filterIsInstance<TransportEvent.MessageReceived>().first().message
        assertEquals(NetMessage.Hello(alice.id, "Alice", isHost = true), hello)
        assertEquals(state.session.viewFor(guest.playerId), guest.session, "the guest gets the session as soon as they join")
    }

    @Test
    fun rejectedGuestNeverJoins() = runTest {
        val room = room()
        val guest = ScriptedGuest(this, room.network.newDevice(), "p-bob", "Bob")
        guest.requestToJoin(room.hostTransport)

        room.host.rejectConnection(guest.transport.endpointId)
        advanceUntilIdle()

        assertEquals(emptyList(), room.host.state.value.pendingConnections)
        assertEquals(1, room.host.state.value.session.players.size)
        assertTrue(guest.events.any { it is TransportEvent.ConnectionRejected })
        assertNull(room.host.state.value.error, "the host's own refusal is not an error")
    }

    @Test
    fun severalGuestsCanWaitForTheHostAtOnce() = runTest {
        val room = room()
        val bob = ScriptedGuest(this, room.network.newDevice(), "p-bob", "Bob")
        val carol = ScriptedGuest(this, room.network.newDevice(), "p-carol", "Carol")
        bob.requestToJoin(room.hostTransport)
        carol.requestToJoin(room.hostTransport)

        assertEquals(
            listOf(bob.transport.endpointId, carol.transport.endpointId),
            room.host.state.value.pendingConnections.map { it.endpointId }
        )
    }

    @Test
    fun helloClaimingTheHostIdOrATakenIdIsAnsweredWithBye() = runTest {
        val room = room()
        val impostor = join(room, alice.id, "Mallory")
        assertEquals(listOf(HostSessionController.INVALID_PLAYER_ID), impostor.byes)

        join(room, "p-bob", "Bob")
        val twin = join(room, "p-bob", "Bob again")
        assertEquals(listOf(HostSessionController.INVALID_PLAYER_ID), twin.byes)

        val players = room.host.state.value.session.players
        assertEquals(listOf(alice.id, "p-bob"), players.map { it.id })
        assertEquals("Bob", players.last().displayName)
    }

    // --- Names (audit S9) ------------------------------------------------------------------------

    @Test
    fun aHostileNameIsCleanedBeforeAnyScreenShowsIt() = runTest {
        val room = room()
        val hostile = "\u202EB\u0000o\u200Bb" + " x".repeat(5_000)
        val bob = ScriptedGuest(this, room.network.newDevice(), "p-bob", hostile)

        bob.requestToJoin(room.hostTransport)
        val asked = room.host.state.value.pendingConnections.single().endpointName
        room.host.acceptConnection(bob.transport.endpointId)
        advanceUntilIdle()

        val joined = room.host.state.value.session.players.single { it.id == "p-bob" }.displayName
        // Cut at 24 characters, then the trailing space goes.
        assertEquals("Bob" + " x".repeat(10), asked)
        assertEquals(asked, joined)
        assertTrue(joined.length <= MAX_DISPLAY_NAME_LENGTH)
    }

    @Test
    fun aNameWithNothingToShowBecomesPlayer() = runTest {
        val room = room()

        join(room, "p-bob", "\u0000 \u200B")

        assertEquals(FALLBACK_DISPLAY_NAME, room.host.state.value.session.players.single { it.id == "p-bob" }.displayName)
    }

    // --- One name per player (issue #239) -------------------------------------------------------

    private fun Room.names() = host.state.value.session.players.associate { it.id to it.displayName }

    @Test
    fun playersWithTheSameNameAreToldApartOnEveryPhone() = runTest {
        val room = room()
        val second = join(room, "p-alice-2", "ALICE")
        join(room, "p-alice-3", "  alice ")

        val expected = mapOf(alice.id to "Alice", "p-alice-2" to "ALICE 2", "p-alice-3" to "alice 3")
        assertEquals(expected, room.names())
        assertEquals(expected, second.session.players.associate { it.id to it.displayName })
    }

    @Test
    fun aPlayerWhoComesBackKeepsTheirName() = runTest {
        val room = room()
        val first = join(room, "p-1", "Léa")
        val second = join(room, "p-2", "Léa")
        assertEquals("Léa 2", room.names()["p-2"])

        // Both are cut; the second one is back first.
        room.network.cut(room.hostTransport, first.transport)
        room.network.cut(room.hostTransport, second.transport)
        advanceUntilIdle()
        assertEquals(setOf(alice.id), room.names().keys)
        join(room, "p-2", "Léa")
        assertEquals("Léa 2", room.names()["p-2"], "though the first Léa is gone")
        join(room, "p-1", "Léa")
        assertEquals("Léa", room.names()["p-1"])
    }

    // --- Identity (audit S1) ---------------------------------------------------------------------

    /** Alice and Bob in a round on Alice's photo, with Carol connected as [carolSaysHello] decides. */
    private fun TestScope.roundOnAlicesPhoto(carolSaysHello: Boolean = true): Triple<Room, ScriptedGuest, ScriptedGuest> {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        val carol = ScriptedGuest(this, room.network.newDevice(), "p-carol", "Carol", sayHello = carolSaysHello)
        carol.requestToJoin(room.hostTransport)
        room.host.acceptConnection(carol.transport.endpointId)
        advanceUntilIdle()
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        room.host.startGame()
        advanceUntilIdle()
        return Triple(room, bob, carol)
    }

    @Test
    fun voteCountsForThePlayerBoundToTheConnection() = runTest {
        val (room, bob, _) = roundOnAlicesPhoto()

        bob.vote(alice.id)
        advanceUntilIdle()

        assertEquals(setOf("p-bob"), room.host.state.value.session.currentRound!!.votes.keys)
    }

    @Test
    fun aVoteInTheLobbyIsIgnored() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        val before = room.host.state.value.session

        bob.vote(alice.id)
        advanceUntilIdle()

        assertEquals(before, room.host.state.value.session)
    }

    @Test
    fun aGiantManifestIsCappedAtTheLargestMinimum() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")

        bob.toHost(NetMessage.Manifest((1..500).map { "b$it" }))
        advanceUntilIdle()

        val session = room.host.state.value.session
        assertEquals(MAX_PHOTOS_PER_PLAYER, session.manifestSizes["p-bob"])
        assertEquals(MAX_PHOTOS_PER_PLAYER, session.mediaOwners.count { it.value == "p-bob" })
    }

    @Test
    fun secondHelloCannotTurnAConnectionIntoAnotherPlayer() = runTest {
        val (room, bob, carol) = roundOnAlicesPhoto()

        // Bob's device claims to be Carol, then votes as her.
        bob.toHost(NetMessage.Hello("p-carol", "Carol", isHost = false))
        bob.vote("p-bob")
        advanceUntilIdle()

        val votes = room.host.state.value.session.currentRound!!.votes
        assertEquals(setOf("p-bob"), votes.keys, "the vote is Bob's, not Carol's")
        val carolPlayer = room.host.state.value.session.players.single { it.id == "p-carol" }
        assertEquals(carol.transport.endpointId, carolPlayer.deviceEndpointId, "Carol keeps her own connection")
    }

    @Test
    fun secondHelloCannotRenameTheManifestSender() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        bob.toHost(NetMessage.Hello("p-mallory", "Mallory", isHost = false))
        bob.importPhoto("b1", photo(2))
        bob.sendManifest()
        advanceUntilIdle()

        val session = room.host.state.value.session
        assertEquals(listOf(alice.id, "p-bob"), session.players.map { it.id })
        assertEquals(mapOf("b1" to "p-bob"), session.mediaOwners)
    }

    @Test
    fun messagesBeforeHelloAreDropped() = runTest {
        val (room, _, carol) = roundOnAlicesPhoto(carolSaysHello = false)
        assertEquals(listOf(alice.id, "p-bob"), room.host.state.value.session.players.map { it.id })

        val photosBefore = carol.events.count { it is TransportEvent.MediaReceived }
        carol.vote(alice.id)
        carol.importPhoto("c1", photo(3))
        carol.sendManifest()
        carol.toHost(NetMessage.RequestMedia("a1"))
        advanceUntilIdle()

        val session = room.host.state.value.session
        assertEquals(emptyMap(), session.currentRound!!.votes)
        assertFalse("c1" in session.mediaOwners)
        assertEquals(photosBefore, carol.events.count { it is TransportEvent.MediaReceived }, "no photo on request")
    }

    // --- What guests see (audit S2) ------------------------------------------------------------

    @Test
    fun noOwnerAndNoOtherVoteReachesAGuestBeforeTheReveal() = runTest {
        val room = room()
        // Every snapshot sent to Bob, as bytes on the wire, with the host's session at that moment.
        val toBob = mutableListOf<Pair<SessionState, String>>()
        val bob = join(room, "p-bob", "Bob")
        val carol = join(room, "p-carol", "Carol")
        room.network.wireTap = { from, to, bytes ->
            if (from == room.hostTransport.endpointId && to == bob.transport.endpointId) {
                toBob += room.host.state.value.session.state to bytes.decodeToString()
            }
        }
        val owners = mapOf("m-1" to alice.id, "m-2" to "p-bob", "m-3" to "p-carol")
        room.hostTransport.addLocalMedia("content://alice/m-1", photo(1))
        room.host.addLocalMedia(mapOf("m-1" to "content://alice/m-1"))
        bob.importPhoto("m-2", photo(2))
        bob.sendManifest()
        carol.importPhoto("m-3", photo(3))
        carol.sendManifest()
        advanceUntilIdle()

        room.host.startGame()
        while (room.host.state.value.session.state == SessionState.IN_ROUND) {
            advanceUntilIdle()
            val owner = owners.getValue(room.host.state.value.session.currentRound!!.mediaItemId)
            // Everyone votes, the owner included; Bob last, so his snapshots show the others' votes.
            room.host.submitVote(owner)
            carol.vote(owner)
            advanceUntilIdle()
            bob.vote(owner)
            advanceUntilIdle()
            assertEquals(SessionState.REVEAL, room.host.state.value.session.state)
            room.host.nextRound()
        }
        advanceUntilIdle()

        val snapshots = toBob.filter { (_, text) -> "\"t\":\"state\"" in text }
        val beforeReveal = snapshots.filter { (state, _) -> state == SessionState.LOBBY || state == SessionState.IN_ROUND }
        assertTrue(beforeReveal.size >= 6, "lobby and round snapshots were sent: ${beforeReveal.size}")
        for ((_, text) in beforeReveal) {
            assertFalse("\"m-1\":\"${alice.id}\"" in text, "Alice's photo is named in $text")
            assertFalse("\"m-3\":\"p-carol\"" in text, "Carol's photo is named in $text")
            assertFalse("\"${alice.id}\":{\"guessedOwnerId\"" in text, "Alice's vote is in $text")
            assertFalse("\"p-carol\":{\"guessedOwnerId\"" in text, "Carol's vote is in $text")
        }
        assertTrue(beforeReveal.any { (_, text) -> "\"m-2\":\"p-bob\"" in text }, "Bob learns which photo is his")
        val reveals = snapshots.filter { (state, _) -> state == SessionState.REVEAL }.map { it.second }
        assertTrue(reveals.any { "\"p-carol\":{\"guessedOwnerId\"" in it }, "the reveal shows Carol's vote")
    }

    @Test
    fun aConnectionThatHasNotSaidHelloGetsNoSnapshot() = runTest {
        val room = room()
        val stranger = ScriptedGuest(this, room.network.newDevice(), "p-x", "X", sayHello = false)
        stranger.requestToJoin(room.hostTransport)
        room.host.acceptConnection(stranger.transport.endpointId)
        advanceUntilIdle()

        join(room, "p-bob", "Bob")
        room.host.changeMode(GameModePresets.Casual)
        advanceUntilIdle()

        assertTrue(stranger.snapshots.isEmpty())
    }

    // --- Which files the host keeps (audit S4) ---------------------------------------------------

    /** Bob owns the only photo, "b1", so the round is on it; Carol is connected too. */
    private fun TestScope.roundOnBobsPhoto(): Triple<Room, ScriptedGuest, ScriptedGuest> {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        val carol = join(room, "p-carol", "Carol")
        bob.importPhoto("b1", photo(2))
        bob.sendManifest()
        advanceUntilIdle()
        room.host.startGame()
        return Triple(room, bob, carol)
    }

    /** Sends a file straight from [guest]'s device, as a modified app could. */
    private fun ScriptedGuest.pushFile(mediaId: String, bytes: ByteArray) {
        val uri = "content://$playerId/pushed/$mediaId"
        transport.addLocalMedia(uri, bytes)
        transport.sendMedia(listOf(hostEndpointId!!), mediaId, uri)
    }

    @Test
    fun theOwnersPhotoForTheCurrentRoundIsKeptAndRelayed() = runTest {
        val (room, _, carol) = roundOnBobsPhoto()
        advanceUntilIdle()

        val uri = assertNotNull(room.host.state.value.currentRoundUri)
        assertContentEquals(photo(2), room.hostTransport.readReceivedMedia(uri))
        assertNotNull(carol.receivedMedia["b1"])
    }

    @Test
    fun anUnsolicitedFileIsRefused() = runTest {
        val (room, bob, carol) = roundOnBobsPhoto()
        advanceUntilIdle()

        bob.pushFile("b7", photo(7))
        advanceUntilIdle()

        assertEquals(HostError.Transport(TransportOperation.RECEIVE_MEDIA), room.host.state.value.error)
        assertNull(carol.receivedMedia["b7"], "nothing is relayed")
        assertContentEquals(photo(2), room.hostTransport.readReceivedMedia(room.host.state.value.currentRoundUri!!))
    }

    @Test
    fun aFileFromAnotherPlayerThanTheOwnerIsRefused() = runTest {
        val (room, _, carol) = roundOnBobsPhoto()

        // Carol's file under Bob's media id lands before Bob answers the host's request.
        carol.pushFile("b1", photo(9))
        advanceUntilIdle()

        val uri = assertNotNull(room.host.state.value.currentRoundUri)
        assertContentEquals(photo(2), room.hostTransport.readReceivedMedia(uri), "only Bob's photo is kept")
        assertEquals(HostError.Transport(TransportOperation.RECEIVE_MEDIA), room.host.state.value.error)
    }

    @Test
    fun aPhotoOverTheSizeLimitIsRefusedAndItsRoundSkipped() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        bob.importPhoto("b1", ByteArray((MAX_MEDIA_BYTES + 1).toInt()))
        bob.sendManifest()
        advanceUntilIdle()
        room.host.startGame()
        advanceUntilIdle()

        assertNull(room.host.state.value.currentRoundUri)
        assertEquals(HostError.Transport(TransportOperation.RECEIVE_MEDIA), room.host.state.value.error)
        // Spec §8: the photo will never come, so its round is skipped at once. It was the only one.
        val session = room.host.state.value.session
        assertEquals(SessionState.ENDED, session.state)
        assertEquals(listOf(alice.id, "p-bob"), session.players.map { it.id }, "Bob stays in the game")
        assertEquals(session.viewFor("p-bob"), bob.session)
    }

    // --- Lobby ---------------------------------------------------------------------------------

    @Test
    fun manifestsFromEveryoneFillThePickPool() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        bob.importPhoto("b1", photo(2))
        bob.importPhoto("b2", photo(3))
        bob.sendManifest()
        advanceUntilIdle()

        val session = room.host.state.value.session
        assertEquals(listOf("a1", "b1", "b2"), session.pickPool)
        assertEquals(mapOf("a1" to alice.id, "b1" to "p-bob", "b2" to "p-bob"), session.mediaOwners)
        assertEquals(mapOf(alice.id to 1, "p-bob" to 2), session.manifestSizes)
        assertEquals(session.viewFor(bob.playerId), bob.session, "every change is sent")
    }

    @Test
    fun startGameNeedsAGuestThenPhotos() = runTest {
        val room = room()
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))

        assertFalse(room.host.canStart())
        room.host.startGame()
        assertEquals(HostError.NotEnoughPlayers, room.host.state.value.error)
        assertEquals(SessionState.LOBBY, room.host.state.value.session.state)

        room.host.dismissError()
        join(room, "p-bob", "Bob")
        room.host.changeMode(GameModePresets.Champion)
        room.host.startGame()
        assertEquals(HostError.NotEnoughPhotos(listOf("Alice", "Bob")), room.host.state.value.error)
        assertEquals(SessionState.LOBBY, room.host.state.value.session.state)

        room.host.changeMode(GameModePresets.Competitive.withoutMinimum())
        assertTrue(room.host.canStart())
        room.host.startGame()
        assertEquals(SessionState.IN_ROUND, room.host.state.value.session.state)
    }

    // --- Game ----------------------------------------------------------------------------------

    @Test
    fun fullGameDeliversEveryPhotoToEveryoneAndScoresTheVotes() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        val carol = join(room, "p-carol", "Carol")
        val photos = mapOf("a1" to photo(1), "b1" to photo(2), "c1" to photo(3))
        room.hostTransport.addLocalMedia("content://alice/a1", photos.getValue("a1"))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        bob.importPhoto("b1", photos.getValue("b1"))
        bob.sendManifest()
        carol.importPhoto("c1", photos.getValue("c1"))
        carol.sendManifest()
        advanceUntilIdle()

        room.host.startGame()
        val played = mutableListOf<String>()
        while (room.host.state.value.session.state == SessionState.IN_ROUND) {
            advanceUntilIdle()
            val session = room.host.state.value.session
            val mediaId = session.currentRound!!.mediaItemId
            val owner = session.mediaOwners.getValue(mediaId)
            played += mediaId

            // Every device now holds the round's photo, byte for byte.
            val hostUri = assertNotNull(room.host.state.value.currentRoundUri, "host has photo $mediaId")
            if (owner != alice.id) assertContentEquals(photos[mediaId], room.hostTransport.readReceivedMedia(hostUri))
            for (guest in listOf(bob, carol).filter { it.playerId != owner }) {
                val uri = assertNotNull(guest.receivedMedia[mediaId], "${guest.displayName} has photo $mediaId")
                assertContentEquals(photos[mediaId], guest.transport.readReceivedMedia(uri))
            }

            room.host.submitVote(owner)
            listOf(bob, carol).forEach { it.vote(owner) }
            advanceUntilIdle()
            assertEquals(SessionState.REVEAL, room.host.state.value.session.state, "everyone voted")
            assertEquals(owner, room.host.state.value.session.currentRound!!.revealedOwnerId)
            room.host.nextRound()
        }

        val final = room.host.state.value.session
        assertEquals(SessionState.ENDED, final.state)
        assertEquals(setOf("a1", "b1", "c1"), played.toSet())
        assertEquals(3, played.size)
        // Three rounds, three right guesses each: everyone recognizes their own photo too.
        assertEquals(mapOf(alice.id to 3, "p-bob" to 3, "p-carol" to 3), final.scores)
        advanceUntilIdle()
        assertEquals(final.viewFor(bob.playerId), bob.session)
        assertEquals(final.viewFor(carol.playerId), carol.session)
    }

    @Test
    fun theHostVotesOnTheirOwnPhotoLikeEveryone() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        room.host.startGame()
        advanceUntilIdle()

        room.host.submitVote("p-bob")
        assertEquals("p-bob", room.host.state.value.session.currentRound!!.votes.getValue(alice.id).guessedOwnerId)
        assertEquals(SessionState.IN_ROUND, room.host.state.value.session.state, "Bob has not voted")

        bob.vote(alice.id)
        advanceUntilIdle()
        assertEquals(SessionState.REVEAL, room.host.state.value.session.state)
    }

    @Test
    fun roundTimerForcesTheRevealWhenNobodyVotes() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        room.host.startGame()
        advanceUntilIdle()
        val deadline = room.host.state.value.session.currentRound!!.deadlineAtMs!!
        assertEquals(room.host.state.value.session.currentRound!!.startedAt + photoTimeoutMs, deadline)

        advanceTimeBy(deadline - testScheduler.currentTime - 1)
        runCurrent()
        assertEquals(SessionState.IN_ROUND, room.host.state.value.session.state)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(SessionState.REVEAL, room.host.state.value.session.state)
        assertEquals(alice.id, room.host.state.value.session.currentRound!!.revealedOwnerId)
        advanceUntilIdle()
        assertEquals(SessionState.REVEAL, bob.session.state)
    }

    // --- After the reveal (issue #108) ---------------------------------------------------------

    /** Alice and Bob, three host photos, the game started: the round number on screen. */
    private fun TestScope.twoPlayerGame(
        revealHoldMs: Long?,
        moreGuests: (Room) -> Unit = {}
    ): Pair<Room, ScriptedGuest> {
        val room = room(revealHoldMs)
        val bob = join(room, "p-bob", "Bob")
        moreGuests(room)
        val photos = (1..3).associate { "a$it" to "content://alice/a$it" }
        photos.forEach { (_, uri) -> room.hostTransport.addLocalMedia(uri, photo(uri.length)) }
        room.host.addLocalMedia(photos)
        room.host.startGame()
        advanceUntilIdle()
        return room to bob
    }

    /** Both vote once the round is open; returns once the result is on screen, to the millisecond (no idling past it). */
    private fun TestScope.everyoneVotes(room: Room, bob: ScriptedGuest) {
        repeat(1_000) {
            if (room.host.state.value.session.currentRound?.isOpen == true) return@repeat
            advanceTimeBy(1)
            runCurrent()
        }
        room.host.submitVote(alice.id)
        bob.vote(alice.id)
        runCurrent()
        repeat(1_000) {
            if (room.host.state.value.session.state == SessionState.REVEAL) return
            advanceTimeBy(1)
            runCurrent()
        }
        assertEquals(SessionState.REVEAL, room.host.state.value.session.state)
    }

    @Test
    fun theNextPhotoComesOnItsOwnOnceTheResultHasBeenShown() = runTest {
        val (room, bob) = twoPlayerGame(revealHoldMs = 5_000)
        everyoneVotes(room, bob)

        advanceTimeBy(4_999)
        runCurrent()
        assertEquals(SessionState.REVEAL, room.host.state.value.session.state, "the result stays a few seconds")

        advanceTimeBy(1)
        runCurrent()
        assertEquals(SessionState.IN_ROUND, room.host.state.value.session.state)
        assertEquals(2, room.host.state.value.session.roundNumber)
        advanceTimeBy(1_000)
        runCurrent()
        val session = room.host.state.value.session
        assertEquals(session.viewFor("p-bob"), bob.session, "Bob sees the next photo too")
    }

    @Test
    fun aWholeGamePlaysWithoutTappingNextRound() = runTest {
        val (room, bob) = twoPlayerGame(revealHoldMs = 5_000)
        repeat(3) {
            everyoneVotes(room, bob)
            advanceTimeBy(5_000)
            runCurrent()
        }
        assertEquals(SessionState.ENDED, room.host.state.value.session.state)
        assertEquals(3, room.host.state.value.session.scores["p-bob"])
    }

    @Test
    fun theHostCanMoveOnSoonerWithoutSkippingAPhoto() = runTest {
        val (room, bob) = twoPlayerGame(revealHoldMs = 5_000)
        everyoneVotes(room, bob)
        advanceTimeBy(1_000)
        room.host.nextRound()
        val second = room.host.state.value.session.currentRound!!.mediaItemId

        advanceTimeBy(10_000)
        runCurrent()

        val session = room.host.state.value.session
        assertEquals(2, session.roundNumber, "the old timer does not fire on the new round")
        assertEquals(second, session.currentRound!!.mediaItemId)
        assertEquals(SessionState.IN_ROUND, session.state)
    }

    @Test
    fun aChangeDuringTheResultDoesNotRestartTheWait() = runTest {
        lateinit var carol: ScriptedGuest
        val (room, bob) = twoPlayerGame(revealHoldMs = 5_000) { carol = join(it, "p-carol", "Carol") }
        room.network.cut(room.hostTransport, carol.transport)
        advanceTimeBy(1_000)
        runCurrent()
        // Carol left before voting, so the two votes end the round; then, during the result, a
        // second change: Bob leaves too. The wait still ends 5 s after the result came up.
        everyoneVotes(room, bob)
        advanceTimeBy(3_000)
        room.network.cut(room.hostTransport, bob.transport)
        runCurrent()
        assertEquals(SessionState.REVEAL, room.host.state.value.session.state)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(2, room.host.state.value.session.roundNumber)
    }

    @Test
    fun withoutAHoldTheResultWaitsForTheHost() = runTest {
        val (room, bob) = twoPlayerGame(revealHoldMs = null)
        everyoneVotes(room, bob)

        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(SessionState.REVEAL, room.host.state.value.session.state)

        room.host.nextRound()
        assertEquals(2, room.host.state.value.session.roundNumber)
    }

    @Test
    fun goingBackToTheLobbyOrClosingDisarmsTheWait() = runTest {
        val (room, bob) = twoPlayerGame(revealHoldMs = 5_000)
        everyoneVotes(room, bob)
        room.host.returnToLobby()
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(SessionState.LOBBY, room.host.state.value.session.state)

        room.host.startGame()
        everyoneVotes(room, bob)
        room.host.close()
        val closed = room.host.state.value.session
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(closed, room.host.state.value.session)
    }

    @Test
    fun endingTheGameTakesEveryoneToTheScoresAndDisarmsTheTimers() = runTest {
        val (room, bob) = twoPlayerGame(revealHoldMs = 5_000)
        everyoneVotes(room, bob)
        assertEquals(SessionState.REVEAL, room.host.state.value.session.state)

        room.host.endGame()
        advanceTimeBy(1_000)
        runCurrent()
        val ended = room.host.state.value.session
        assertEquals(SessionState.ENDED, ended.state)
        assertEquals(SessionState.ENDED, bob.snapshots.last().state)
        assertEquals(ended.scores, bob.snapshots.last().scores)

        // Neither the wait on the result nor a round's timer moves the game on.
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(ended, room.host.state.value.session)

        room.host.returnToLobby()
        room.host.startGame()
        room.host.endGame()
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(SessionState.ENDED, room.host.state.value.session.state)
    }

    @Test
    fun theRoundsTheHostSetsReachEveryone() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        room.host.changeRounds(15)
        advanceUntilIdle()
        assertEquals(15, room.host.state.value.session.mode.totalRounds)
        assertEquals(15, bob.snapshots.last().mode.totalRounds)
    }

    @Test
    fun roundTimerIsDisarmedOnceTheRoundIsOver() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.hostTransport.addLocalMedia("content://alice/a2", photo(2))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1", "a2" to "content://alice/a2"))
        room.host.startGame()
        advanceUntilIdle()
        room.host.submitVote(alice.id)
        bob.vote(alice.id)
        advanceUntilIdle()
        room.host.nextRound()
        advanceUntilIdle()
        val secondRound = room.host.state.value.session.currentRound!!
        room.host.submitVote(alice.id)
        bob.vote(alice.id)
        advanceUntilIdle()
        room.host.returnToLobby()
        val lobby = room.host.state.value.session

        advanceTimeBy(secondRound.deadlineAtMs!! - testScheduler.currentTime + 1)
        runCurrent()

        assertEquals(SessionState.LOBBY, lobby.state)
        assertEquals(lobby, room.host.state.value.session, "no stale TimeExpired")
    }

    @Test
    fun guestWhoDropsNoLongerHoldsUpTheRoundAndLosesTheirPlaceAfterAWhile() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        val carol = join(room, "p-carol", "Carol")
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        room.host.startGame()
        advanceUntilIdle()
        room.host.submitVote(alice.id)
        bob.vote(alice.id)
        advanceUntilIdle()
        assertEquals(SessionState.IN_ROUND, room.host.state.value.session.state, "waiting for Carol")

        room.network.cut(room.hostTransport, carol.transport)
        advanceUntilIdle()

        val waiting = room.host.state.value.session
        assertEquals(SessionState.REVEAL, waiting.state)
        assertEquals(listOf(alice.id, "p-bob", "p-carol"), waiting.players.map { it.id }, "she may come back")

        advanceTimeBy(DEFAULT_COME_BACK_MS + 1)
        advanceUntilIdle()
        val session = room.host.state.value.session
        assertEquals(listOf(alice.id, "p-bob"), session.players.map { it.id })
        assertEquals(session.viewFor(bob.playerId), bob.session)
    }

    // --- Coming back during a game (issue #236) -------------------------------------------------

    /** Carol, with two photos, drops while Bob and Alice are in the first round, on Alice's photo. */
    private fun TestScope.gameCarolDropsFrom(carolVotes: Boolean = false): Triple<Room, ScriptedGuest, ScriptedGuest> {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        val carol = join(room, "p-carol", "Carol")
        repeat(4) { room.hostTransport.addLocalMedia("content://alice/a$it", photo(it + 1)) }
        room.host.addLocalMedia(List(4) { "a$it" to "content://alice/a$it" }.toMap())
        room.host.startGame()
        advanceUntilIdle()
        if (carolVotes) carol.vote(alice.id)
        advanceUntilIdle()
        room.network.cut(room.hostTransport, carol.transport)
        advanceUntilIdle()
        return Triple(room, bob, carol)
    }

    /** Carol's phone comes back as the app makes it: a new guest under the same player id. */
    private fun TestScope.comesBack(room: Room, carol: ScriptedGuest): ScriptedGuest {
        val again = ScriptedGuest(this, room.network.newDevice(), carol.playerId, carol.displayName)
        again.requestToJoin(room.hostTransport)
        room.host.acceptConnection(again.transport.endpointId)
        advanceUntilIdle()
        return again
    }

    @Test
    fun aPlayerWhoComesBackFindsTheRoundOnScreenAndVotes() = runTest {
        val (room, bob, carol) = gameCarolDropsFrom()
        val roundOnScreen = room.host.state.value.session.currentRound!!.mediaItemId

        val again = comesBack(room, carol)

        assertEquals(emptyList(), again.byes)
        assertEquals(room.host.state.value.session.viewFor("p-carol"), again.session)
        assertEquals(roundOnScreen, again.session.currentRound?.mediaItemId)
        assertNotNull(again.receivedMedia[roundOnScreen], "the photo is sent again")
        room.host.submitVote(alice.id)
        bob.vote(alice.id)
        advanceUntilIdle()
        assertEquals(SessionState.IN_ROUND, room.host.state.value.session.state, "her vote counts again")
        again.vote(alice.id)
        advanceUntilIdle()
        assertEquals(SessionState.REVEAL, room.host.state.value.session.state)
        assertEquals(1, room.host.state.value.session.scores["p-carol"])

        // And her place no longer depends on the wait.
        advanceTimeBy(DEFAULT_COME_BACK_MS * 2)
        runCurrent()
        assertTrue(room.host.state.value.session.players.any { it.id == "p-carol" })
    }

    @Test
    fun aVoteCastBeforeTheCutStillCounts() = runTest {
        val (room, bob, carol) = gameCarolDropsFrom(carolVotes = true)
        room.host.submitVote(alice.id)
        bob.vote(alice.id)
        advanceUntilIdle()
        assertEquals(1, room.host.state.value.session.scores["p-carol"])
        assertEquals(1, comesBack(room, carol).session.scores["p-carol"], "her score waited for her")
    }

    @Test
    fun aStrangerIsToldThatAGameIsOnAndCountsForNothing() = runTest {
        val (room, _, _) = gameCarolDropsFrom()
        val before = room.host.state.value.session

        val dave = join(room, "p-dave", "Dave")
        dave.importPhoto("d1", photo(9))
        dave.sendManifest()
        dave.vote(alice.id)
        room.host.nextRound()
        advanceUntilIdle()

        assertEquals(listOf(HostSessionController.GAME_IN_PROGRESS), dave.byes)
        assertTrue(dave.snapshots.isEmpty())
        assertTrue(dave.receivedMedia.isEmpty(), "nor any photo")
        val session = room.host.state.value.session
        assertEquals(before.players, session.players)
        assertEquals(before.pickPool, session.pickPool)
        assertTrue("p-dave" !in session.currentRound!!.votes)
    }

    @Test
    fun aPlayerWhoTookTooLongIsAStranger() = runTest {
        val (room, _, carol) = gameCarolDropsFrom()
        advanceTimeBy(DEFAULT_COME_BACK_MS + 1)
        advanceUntilIdle()
        assertEquals(listOf(HostSessionController.GAME_IN_PROGRESS), comesBack(room, carol).byes)
    }

    @Test
    fun aGuestWhoSaysByeDuringAGameIsNotWaitedFor() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        join(room, "p-carol", "Carol")
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        room.host.startGame()
        bob.toHost(NetMessage.Bye("leaving"))
        advanceUntilIdle()
        assertEquals(listOf(alice.id, "p-carol"), room.host.state.value.session.players.map { it.id })
    }

    @Test
    fun guestWhoSaysByeIsRemoved() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")

        bob.toHost(NetMessage.Bye("leaving"))
        advanceUntilIdle()

        assertEquals(listOf(alice.id), room.host.state.value.session.players.map { it.id })
    }

    // --- Offering a renewal to everyone (spec §4, issue #208) -------------------------------------

    private fun ScriptedGuest.renewalsOffered() =
        events.count { it is TransportEvent.MessageReceived && it.message == NetMessage.RenewalOffered }

    /** Lets the round's time run out, then comes back to the lobby from its result. */
    private fun TestScope.backToTheLobby(room: Room) {
        advanceTimeBy(photoTimeoutMs + 1)
        room.host.returnToLobby()
        advanceUntilIdle()
        assertEquals(SessionState.LOBBY, room.host.state.value.session.state)
    }

    @Test
    fun theHostOffersARenewalToEveryGuestBetweenTwoGames() = runTest {
        lateinit var carol: ScriptedGuest
        lateinit var stranger: ScriptedGuest
        val (room, bob) = twoPlayerGame(revealHoldMs = null) { room ->
            carol = join(room, "p-carol", "Carol")
            stranger = ScriptedGuest(this, room.network.newDevice(), "p-dave", "Dave", sayHello = false)
            stranger.requestToJoin(room.hostTransport)
            room.host.acceptConnection(stranger.transport.endpointId)
            advanceUntilIdle()
        }
        backToTheLobby(room)
        assertTrue(room.host.state.value.canOfferRenewal)
        assertFalse(room.host.state.value.renewalOffered)

        room.host.offerRenewal()
        room.host.offerRenewal()
        advanceUntilIdle()

        assertEquals(1, bob.renewalsOffered(), "once between two games")
        assertEquals(1, carol.renewalsOffered())
        assertEquals(0, stranger.renewalsOffered(), "a connection that has not said Hello is nobody")
        assertFalse(room.host.state.value.canOfferRenewal)
        assertTrue(room.host.state.value.renewalOffered)
    }

    @Test
    fun noRenewalIsOfferedBeforeAGameNorDuringOne() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        assertFalse(room.host.state.value.canOfferRenewal, "no photo has come up yet")
        room.host.offerRenewal()

        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        room.host.startGame()
        advanceUntilIdle()
        assertFalse(room.host.state.value.canOfferRenewal)
        room.host.offerRenewal()
        advanceUntilIdle()

        assertEquals(0, bob.renewalsOffered())
        assertFalse(room.host.state.value.renewalOffered)
    }

    @Test
    fun aNewGameLetsTheHostOfferARenewalAgain() = runTest {
        val (room, bob) = twoPlayerGame(revealHoldMs = null)
        backToTheLobby(room)
        room.host.offerRenewal()
        room.host.startGame()
        advanceUntilIdle()
        assertFalse(room.host.state.value.renewalOffered, "the offer lapses with the lobby")

        backToTheLobby(room)
        assertTrue(room.host.state.value.canOfferRenewal)
        room.host.offerRenewal()
        advanceUntilIdle()

        assertEquals(2, bob.renewalsOffered())
    }

    @Test
    fun aGuestCannotOfferARenewal() = runTest {
        val (room, bob) = twoPlayerGame(revealHoldMs = null)
        backToTheLobby(room)

        bob.toHost(NetMessage.RenewalOffered)
        advanceUntilIdle()

        assertFalse(room.host.state.value.renewalOffered)
    }

    @Test
    fun guestCanRequestTheRoundPhotoAgain() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        room.host.startGame()
        advanceUntilIdle()
        val received = bob.events.count { it is TransportEvent.MediaReceived }

        bob.toHost(NetMessage.RequestMedia("a1"))
        bob.toHost(NetMessage.RequestMedia("not-this-round"))
        advanceUntilIdle()

        assertEquals(received + 1, bob.events.count { it is TransportEvent.MediaReceived })
    }

    @Test
    fun transportFailureIsReported() = runTest {
        val room = room()
        room.hostTransport.send("fake-404", NetMessage.Bye("nobody"))
        assertEquals(HostError.Transport(TransportOperation.SEND), room.host.state.value.error)
    }

    // --- Faults --------------------------------------------------------------------------------

    /** One of Bob's two photos on screen, over a link too slow to bring either in time. */
    private fun TestScope.roundOnASlowPhoto(): Triple<Room, ScriptedGuest, ScriptedGuest> {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        val carol = join(room, "p-carol", "Carol")
        bob.importPhoto("b1", photo(2))
        bob.importPhoto("b2", photo(3))
        bob.sendManifest()
        advanceUntilIdle()
        room.network.setConditions(bob.transport, room.hostTransport, LinkConditions(bytesPerSecond = 1))
        room.host.startGame()
        runCurrent()
        return Triple(room, bob, carol)
    }

    @Test
    fun aPhotoThatNeverArrivesHasItsRoundSkipped() = runTest {
        val (room, bob, carol) = roundOnASlowPhoto()
        val first = room.host.state.value.session.currentRound!!.mediaItemId
        val second = (setOf("b1", "b2") - first).single()

        advanceTimeBy(DEFAULT_PHOTO_ARRIVAL_TIMEOUT_MS - 1)
        runCurrent()
        assertEquals(first, room.host.state.value.session.currentRound!!.mediaItemId, "still waiting")

        advanceTimeBy(1)
        runCurrent()
        val session = room.host.state.value.session
        assertEquals(SessionState.IN_ROUND, session.state)
        assertEquals(second, session.currentRound!!.mediaItemId, "the next photo comes up instead")
        assertEquals(1, session.roundNumber, "the skipped round does not count")
        assertEquals(listOf(alice.id, "p-bob", "p-carol"), session.players.map { it.id }, "Bob stays")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(session, room.host.state.value.session)
        assertEquals(session.viewFor("p-carol"), carol.session)
        assertEquals(session.viewFor("p-bob"), bob.session)
    }

    @Test
    fun aPhotoThatArrivesInTimeKeepsItsRound() = runTest {
        val (room, _, carol) = roundOnBobsPhoto()
        advanceTimeBy(DEFAULT_PHOTO_ARRIVAL_TIMEOUT_MS + 1)
        runCurrent()

        val session = room.host.state.value.session
        assertEquals(SessionState.IN_ROUND, session.state)
        assertEquals("b1", session.currentRound!!.mediaItemId)
        assertNotNull(carol.receivedMedia["b1"])
    }

    @Test
    fun aFileRefusedFromAnotherPlayerDoesNotSkipTheRound() = runTest {
        val (room, _, carol) = roundOnASlowPhoto()
        val awaited = room.host.state.value.session.currentRound!!.mediaItemId

        carol.pushFile(awaited, ByteArray((MAX_MEDIA_BYTES + 1).toInt()))
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(HostError.Transport(TransportOperation.RECEIVE_MEDIA), room.host.state.value.error)
        assertEquals(awaited, room.host.state.value.session.currentRound!!.mediaItemId, "Bob's photo is still awaited")
    }

    @Test
    fun aGameWhereNobodyImportedNamesEveryone() = runTest {
        val room = room()
        join(room, "p-bob", "Bob")

        room.host.startGame()

        assertEquals(HostError.NotEnoughPhotos(listOf("Alice", "Bob")), room.host.state.value.error)
        assertEquals(SessionState.LOBBY, room.host.state.value.session.state)
    }

    @Test
    fun ownerLostDuringTheirPhotoTransferSkipsTheRound() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        val carol = join(room, "p-carol", "Carol")
        bob.importPhoto("b1", photo(2))
        bob.sendManifest()
        advanceUntilIdle()
        room.network.cutDuringNextTransfer(bob.transport, room.hostTransport)

        room.host.startGame()
        advanceUntilIdle()

        // Audit B4: the photo can no longer arrive, so the round is skipped instead of waiting for
        // its timer. Bob's photo was the only one: the game is over.
        val session = room.host.state.value.session
        assertEquals(setOf("p-bob"), session.awayPlayerIds)
        assertEquals(SessionState.ENDED, session.state)
        assertNull(room.host.state.value.currentRoundUri)
        assertNull(carol.receivedMedia["b1"])
        assertEquals(HostError.Transport(TransportOperation.RECEIVE_MEDIA), room.host.state.value.error)
        assertEquals(session.viewFor("p-carol"), carol.session)
    }

    @Test
    fun aGuestWhoLeavesTakesTheirUnplayedPhotosAlong() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        join(room, "p-carol", "Carol")
        bob.importPhoto("b1", photo(2))
        bob.importPhoto("b2", photo(3))
        bob.sendManifest()
        room.hostTransport.addLocalMedia("content://alice/a1", photo(1))
        room.host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        advanceUntilIdle()
        assertEquals(setOf("a1", "b1", "b2"), room.host.state.value.session.pickPool.toSet())

        room.network.cut(room.hostTransport, bob.transport)
        advanceUntilIdle()

        val session = room.host.state.value.session
        assertEquals(listOf("a1"), session.pickPool)
        assertEquals(mapOf("a1" to alice.id), session.mediaOwners)
        room.host.startGame()
        assertEquals("a1", room.host.state.value.session.currentRound!!.mediaItemId)
    }

    @Test
    fun guestWhoDropsCanRejoinUnderTheSameId() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        room.network.cut(room.hostTransport, bob.transport)
        advanceUntilIdle()
        assertEquals(listOf(alice.id), room.host.state.value.session.players.map { it.id })

        bob.requestToJoin(room.hostTransport)
        room.host.acceptConnection(bob.transport.endpointId)
        advanceUntilIdle()

        assertEquals(listOf(alice.id, "p-bob"), room.host.state.value.session.players.map { it.id })
        assertEquals(emptyList(), bob.byes)
    }

    @Test
    fun guestWhoGivesUpDuringTheHandshakeNoLongerWaits() = runTest {
        val room = room()
        val bob = ScriptedGuest(this, room.network.newDevice(), "p-bob", "Bob")
        bob.requestToJoin(room.hostTransport)

        bob.transport.disconnect()

        assertEquals(emptyList(), room.host.state.value.pendingConnections)
    }

    @Test
    fun gameCompletesOverSlowUnevenLinks() = runTest {
        val room = room()
        val guests = List(4) { join(room, "p-$it", "Guest $it") }
        guests.forEachIndexed { index, guest ->
            room.network.setConditions(
                room.hostTransport,
                guest.transport,
                LinkConditions(latencyMs = 40L + 150L * index, bytesPerSecond = 2_000L * (index + 1))
            )
            guest.importPhoto("g$index", photo(index + 5))
            guest.sendManifest()
        }
        advanceUntilIdle()

        room.host.startGame()
        var rounds = 0
        while (room.host.state.value.session.state == SessionState.IN_ROUND) {
            advanceUntilIdle()
            val session = room.host.state.value.session
            val owner = session.mediaOwners.getValue(session.currentRound!!.mediaItemId)
            for (guest in guests) {
                if (guest.playerId != owner) assertNotNull(guest.receivedMedia[session.currentRound!!.mediaItemId])
                guest.vote(owner)
            }
            room.host.submitVote(owner)
            advanceUntilIdle()
            assertEquals(SessionState.REVEAL, room.host.state.value.session.state)
            rounds++
            room.host.nextRound()
        }

        assertEquals(4, rounds)
        assertEquals(SessionState.ENDED, room.host.state.value.session.state)
        assertEquals(4, room.host.state.value.session.scores[alice.id])
        assertTrue(guests.all { room.host.state.value.session.scores[it.playerId] == 4 }, "right on every round, their own included")
    }

    // --- Leaving -------------------------------------------------------------------------------

    @Test
    fun closeDropsEveryGuestAndDeletesReceivedPhotos() = runTest {
        val room = room()
        val bob = join(room, "p-bob", "Bob")
        bob.importPhoto("b1", photo(2))
        bob.sendManifest()
        advanceUntilIdle()
        room.host.startGame()
        advanceUntilIdle()
        val hostUri = assertNotNull(room.host.state.value.currentRoundUri)
        assertNotNull(room.hostTransport.readReceivedMedia(hostUri))

        room.host.close()
        advanceUntilIdle()

        assertTrue(bob.events.any { it is TransportEvent.Disconnected })
        assertNull(room.hostTransport.readReceivedMedia(hostUri))
        assertNull(room.host.state.value.currentRoundUri)
        val late = ScriptedGuest(this, room.network.newDevice(), "p-dan", "Dan")
        late.transport.startDiscovery()
        assertFalse(late.events.any { it is TransportEvent.EndpointFound }, "no longer advertising")
    }
}
