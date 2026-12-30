@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.game.withoutMinimum
import com.randompic.model.Round
import com.randompic.model.SessionState
import com.randompic.protocol.NetMessage
import com.randompic.transport.fake.FakeNetwork
import com.randompic.transport.fake.FakeTransport
import com.randompic.transport.fake.LinkConditions
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The host opens a round once every phone has its photo, and bounds the time each vote claims
 * (decision D9, issue #241).
 */
class RoundOpeningOnTheHostTest {
    private val alice = LocalPlayer("host-alice", "Alice")

    private class Room(val network: FakeNetwork, val hostTransport: FakeTransport, val host: HostSessionController) {
        val round: Round get() = host.state.value.session.currentRound!!
    }

    /** Alice's room, with one photo of hers in the game unless [withPhoto] is false. */
    private fun TestScope.room(withPhoto: Boolean = true): Room {
        val network = FakeNetwork(this, Random(3))
        val transport = network.newDevice()
        val host = HostSessionController(
            transport = transport,
            scope = controllerScope(),
            localPlayer = alice,
            clock = { testScheduler.currentTime },
            random = Random(11),
            mode = GameModePresets.Competitive.withoutMinimum()
        )
        host.start()
        if (withPhoto) {
            transport.addLocalMedia("content://alice/a1", photo)
            host.addLocalMedia(mapOf("a1" to "content://alice/a1"))
        }
        return Room(network, transport, host)
    }

    private val photo = ByteArray(1_000) { it.toByte() }

    private fun TestScope.join(room: Room, id: String, announcePhotos: Boolean = true): ScriptedGuest {
        val guest = ScriptedGuest(this, room.network.newDevice(), id, id, announcePhotos = announcePhotos)
        guest.requestToJoin(room.hostTransport)
        room.host.acceptConnection(guest.transport.endpointId)
        advanceUntilIdle()
        return guest
    }

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    /** The photo takes [seconds] to reach [guest], where it reaches the others at once. */
    private fun Room.slowDown(guest: ScriptedGuest, seconds: Long) =
        network.setConditions(hostTransport, guest.transport, LinkConditions(latencyMs = 20, bytesPerSecond = photo.size / seconds))

    @Test
    fun theRoundOpensOnceTheSlowestPhoneHasThePhoto() = runTest {
        val room = room()
        val bob = join(room, "p-bob")
        val carol = join(room, "p-carol")
        room.slowDown(carol, seconds = 4)

        room.host.startGame()
        pass(3_000)
        assertNotNull(bob.receivedMedia["a1"])
        assertNull(carol.receivedMedia["a1"])
        assertNotNull(room.host.state.value.currentRoundUri)
        assertFalse(room.round.isOpen)
        assertNull(room.round.deadlineAtMs)
        assertFalse(bob.session.currentRound!!.isOpen)
        assertEquals(1, bob.snapshots.count { it.state == SessionState.IN_ROUND }, "nobody learns who has the photo")

        pass(2_000)
        assertNotNull(carol.receivedMedia["a1"])
        assertTrue(room.round.isOpen)
        assertEquals(room.round.startedAt + 30_000, room.round.deadlineAtMs, "the time runs from the opening")
        assertTrue(room.round.startedAt >= 4_000)
        for (guest in listOf(bob, carol)) assertEquals(room.round, guest.session.currentRound)
    }

    @Test
    fun theNextRoundWaitsForItsOwnPhoto() = runTest {
        val room = room()
        room.hostTransport.addLocalMedia("content://alice/a2", photo)
        room.host.addLocalMedia(mapOf("a2" to "content://alice/a2"))
        val bob = join(room, "p-bob")
        room.host.startGame()
        advanceUntilIdle()
        room.host.submitVote(alice.id)
        bob.vote(alice.id)
        advanceUntilIdle()
        room.slowDown(bob, seconds = 3)

        room.host.nextRound()
        pass(2_000)
        assertFalse(room.round.isOpen, "Bob had the first photo, not this one")
        pass(2_000)
        assertTrue(room.round.isOpen)
    }

    @Test
    fun theOwnersPhoneAndTheHostsWaitLikeTheOthers() = runTest {
        // Bob's photo: he has it from the start, Alice gets it before Carol.
        val room = room(withPhoto = false)
        val bob = join(room, "p-bob")
        val carol = join(room, "p-carol")
        bob.importPhoto("b1", photo)
        bob.sendManifest()
        advanceUntilIdle()
        room.slowDown(carol, seconds = 3)
        room.host.startGame()
        pass(2_000)
        assertEquals("b1", room.round.mediaItemId)
        assertNotNull(room.host.state.value.currentRoundUri)
        assertFalse(room.round.isOpen)
        assertFalse(bob.session.currentRound!!.isOpen)
        pass(2_000)
        assertTrue(room.round.isOpen)
    }

    @Test
    fun aSilentPhoneHoldsTheRoundOnlyForAWhile() = runTest {
        val room = room()
        join(room, "p-bob")
        join(room, "p-carol", announcePhotos = false)
        room.host.startGame()

        pass(DEFAULT_PHOTO_SPREAD_TIMEOUT_MS - 1)
        assertFalse(room.round.isOpen)
        pass(1)
        assertTrue(room.round.isOpen)
        assertEquals(testScheduler.currentTime + 30_000, room.round.deadlineAtMs)
    }

    @Test
    fun aPlayerWhoGoesWhileTheRoomWaitsNoLongerHoldsTheRound() {
        val departures = listOf<(Room, ScriptedGuest) -> Unit>(
            { room, carol -> room.network.cut(room.hostTransport, carol.transport) },
            { _, carol -> carol.toHost(NetMessage.Bye("Leaving")) }
        )
        for (goes in departures) runTest {
            val room = room()
            join(room, "p-bob")
            val carol = join(room, "p-carol", announcePhotos = false)
            room.host.startGame()
            pass(1_000)
            assertFalse(room.round.isOpen)

            goes(room, carol)
            pass(500)
            assertEquals(SessionState.IN_ROUND, room.host.state.value.session.state)
            assertTrue(room.round.isOpen)
        }
    }

    @Test
    fun aPlayerBackWhileTheRoomWaitsIsWaitedForAgain() = runTest {
        val room = room()
        val bob = join(room, "p-bob", announcePhotos = false)
        val carol = join(room, "p-carol")
        room.host.startGame()
        pass(1_000)
        room.network.cut(room.hostTransport, carol.transport)
        val again = ScriptedGuest(this, room.network.newDevice(), "p-carol", "p-carol", announcePhotos = false)
        again.requestToJoin(room.hostTransport)
        room.host.acceptConnection(again.transport.endpointId)
        pass(500)
        assertNotNull(again.receivedMedia["a1"])

        // Bob has it too now: only Carol's new phone is missing.
        bob.toHost(NetMessage.PhotoReady("a1"))
        pass(500)
        assertFalse(room.round.isOpen, "what her first phone said no longer counts")
        again.toHost(NetMessage.PhotoReady("a1"))
        pass(500)
        assertTrue(room.round.isOpen)
    }

    @Test
    fun onlyTheRoundsPhotoCounts() = runTest {
        val room = room()
        val bob = join(room, "p-bob", announcePhotos = false)
        bob.toHost(NetMessage.PhotoReady("a1"))
        advanceUntilIdle()
        room.host.startGame()
        pass(500)
        assertFalse(room.round.isOpen, "said in the lobby")
        bob.toHost(NetMessage.PhotoReady("another"))
        pass(500)
        assertFalse(room.round.isOpen)
        bob.toHost(NetMessage.PhotoReady("a1"))
        pass(500)
        assertTrue(room.round.isOpen)
    }

    @Test
    fun aVoteBeforeTheOpeningIsIgnored() = runTest {
        val room = room()
        val bob = join(room, "p-bob", announcePhotos = false)
        room.host.startGame()
        pass(1_000)
        bob.vote(alice.id)
        room.host.submitVote(alice.id)
        pass(500)
        assertEquals(emptyMap(), room.round.votes)
    }

    /** The time counted for Bob when he votes [afterMs] after the opening and claims [claimedMs]. */
    private fun timeCounted(claimedMs: Long, afterMs: Long): Long {
        var counted = -1L
        runTest {
            val room = room()
            val bob = join(room, "p-bob")
            join(room, "p-carol")
            room.host.startGame()
            advanceUntilIdle()
            assertTrue(room.round.isOpen)
            pass(room.round.startedAt + afterMs - LinkConditions().latencyMs - testScheduler.currentTime)
            bob.vote(alice.id, elapsedMs = claimedMs)
            pass(LinkConditions().latencyMs)
            counted = room.round.votes.getValue("p-bob").elapsedMs
        }
        return counted
    }

    @Test
    fun theHostBoundsTheTimeAVoteClaims() {
        assertEquals(9_900, timeCounted(claimedMs = 9_900, afterMs = 10_000), "a plausible time is kept")
        assertEquals(10_000, timeCounted(claimedMs = 60_000, afterMs = 10_000), "no longer than the round so far")
        assertEquals(10_000 - VOTE_TRAVEL_MS, timeCounted(claimedMs = 5, afterMs = 10_000), "no shorter than the trip explains")
        assertEquals(0, timeCounted(claimedMs = -5_000, afterMs = 1_000), "never negative")
    }

    @Test
    fun aPhotoThatComesAfterTheOpeningIsTimedFromItsArrival() = runTest {
        val room = room()
        val bob = join(room, "p-bob")
        val carol = join(room, "p-carol")
        room.slowDown(carol, seconds = 20)
        room.host.startGame()
        pass(DEFAULT_PHOTO_SPREAD_TIMEOUT_MS)
        assertTrue(room.round.isOpen, "the room does not wait 20 s")
        pass(21_000 - DEFAULT_PHOTO_SPREAD_TIMEOUT_MS)
        assertNotNull(carol.receivedMedia["a1"])
        pass(3_000)

        carol.vote(alice.id, elapsedMs = 2_000)
        bob.vote(alice.id, elapsedMs = 2_000)
        pass(500)
        assertEquals(2_000, room.round.votes.getValue("p-carol").elapsedMs)
        assertTrue(room.round.votes.getValue("p-bob").elapsedMs > 10_000, "Bob had it from the opening")
    }
}
