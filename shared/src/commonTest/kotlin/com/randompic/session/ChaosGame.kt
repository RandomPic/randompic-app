@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.model.MultiRoundTournament
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.SingleSession
import com.randompic.model.TimedReveal
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

/** What one chaos game went through, to check that the campaign really plays games. */
data class ChaosOutcome(val started: Boolean, val roundsPlayed: Int, val endedWithPlayers: Int)

/**
 * Plays a [ChaosScenario] on the fake transport with a real host and real guests (issue #76), and
 * checks after every step what must hold whatever happens:
 * - the game ends, or is refused with a typed error, within its timers: it never stalls;
 * - no photo is played twice, and a player who left is never drawn again;
 * - no score is negative;
 * - nobody has voted, and no time runs, in a round whose photo is still on its way;
 * - no guest learns whose photo is on screen, or how the others voted, before the reveal;
 * - once the room is quiet, every guest still in the game shows the host's session, and every
 *   player the host keeps, those who may still come back aside, is still connected.
 */
class ChaosGame(private val scope: TestScope, val scenario: ChaosScenario) {

    private val random = Random(scenario.seed)
    private val party = SimulatedParty(scope, random.nextLong(), LocalPlayer("p0", "Host"), scenario.mode, revealHoldMs = scenario.revealHoldMs)
    private val host get() = party.host

    /** Guest `n` of the scenario at index `n - 1`; replaced by a new controller when it joins again. */
    private val guests = MutableList(scenario.guestCount) { party.newGuest("p${it + 1}", "Player ${it + 1}") }

    private val timerMs = (scenario.mode.revealPolicy as TimedReveal).durationMs
    private val playedMedia = mutableSetOf<String>()
    private var currentMedia: String? = null
    private var startedAtMs = 0L

    private val now get() = scope.testScheduler.currentTime

    /** Plays the whole scenario; throws on the first broken invariant. */
    fun play(): ChaosOutcome {
        setUpLobby()
        host.startGame()
        settle()
        val session = host.state.value.session
        if (session.state == SessionState.LOBBY) {
            // Refused: the host must say why, and nobody may be stuck in a game.
            assertNotNull(host.state.value.error, "a refused start says why")
            assertTrue(!host.canStart(), "a start is refused only when the game cannot start")
            check()
            return ChaosOutcome(started = false, roundsPlayed = 0, endedWithPlayers = session.players.size)
        }
        startedAtMs = now
        check()

        for (action in scenario.actions) {
            advanceTo(startedAtMs + action.atMs)
            apply(action)
            settle()
            check()
        }
        finish()
        return ChaosOutcome(started = true, roundsPlayed = playedMedia.size, endedWithPlayers = host.state.value.session.players.size)
    }

    private fun setUpLobby() {
        repeat(scenario.hostPhotos) { party.importHostPhoto("p0-${it + 1}", photo()) }
        guests.forEachIndexed { index, guest ->
            party.network.setConditions(party.hostTransport, guest.transport, scenario.links[index])
            if (index < scenario.lobbyGuests) {
                val importFirst = random.nextBoolean()
                if (importFirst) importGuestPhotos(index)
                party.join(guest)
                if (!importFirst) importGuestPhotos(index)
            }
        }
        settle()
    }

    private fun importGuestPhotos(index: Int) = repeat(scenario.guestPhotos[index]) {
        party.importPhoto(guests[index], "p${index + 1}-${it + 1}", photo())
    }

    private fun apply(action: ChaosAction) {
        when (action) {
            is ChaosAction.Vote -> vote(action.voter, action.guess)
            is ChaosAction.NextRound -> if (host.state.value.session.state == SessionState.REVEAL) host.nextRound()
            is ChaosAction.Leave -> guest(action.guest).controller.leave()
            is ChaosAction.Cut -> party.network.cut(party.hostTransport, guest(action.guest).transport)
            is ChaosAction.CutDuringNextTransfer -> {
                val guest = guest(action.guest).transport
                if (action.toHost) {
                    party.network.cutDuringNextTransfer(guest, party.hostTransport, action.progress)
                } else {
                    party.network.cutDuringNextTransfer(party.hostTransport, guest, action.progress)
                }
            }
            is ChaosAction.SetLink -> party.network.setConditions(
                party.hostTransport,
                guest(action.guest).transport,
                com.randompic.transport.fake.LinkConditions(action.latencyMs, action.bytesPerSecond)
            )
            is ChaosAction.Join -> join(action.guest)
        }
    }

    private fun guest(number: Int) = guests[number - 1]

    private fun vote(voter: Int, guess: Int) {
        val players = host.state.value.session.players
        if (players.isEmpty()) return
        val guessed = players[guess % players.size].id
        if (voter == 0) {
            host.submitVote(guessed)
        } else {
            val guest = guest(voter)
            if (guest.state.phase == ClientPhase.JOINED) guest.controller.submitVote(guessed)
        }
    }

    /** A guest that is not in the game (yet, or any more) tries to join it, as the app would. */
    private fun join(number: Int) {
        var guest = guest(number)
        if (guest.state.phase == ClientPhase.JOINED) return
        if (guest.state.phase == ClientPhase.ENDED) {
            guest = party.rejoin(guest)
            guests[number - 1] = guest
        }
        if (guest.state.phase != ClientPhase.IDLE) return
        guest.controller.startDiscovery()
        guest.controller.join(party.hostTransport.endpointId)
        guest.controller.acceptConnection()
        host.acceptConnection(guest.transport.endpointId)
    }

    /**
     * After the last action: the host keeps tapping "Next round" when the game waits for it, and
     * the game must end before every remaining round has used up its timers.
     */
    private fun finish() {
        val session = host.state.value.session
        val remaining = remainingRounds(session) + 1
        val perRoundMs = DEFAULT_PHOTO_ARRIVAL_TIMEOUT_MS + DEFAULT_PHOTO_SPREAD_TIMEOUT_MS + timerMs + (scenario.revealHoldMs ?: 0) + STEP_MS * 2
        val deadline = now + remaining * perRoundMs
        while (host.state.value.session.state != SessionState.ENDED) {
            if (now > deadline) fail("the game stalled in ${host.state.value.session.state} after its timers")
            if (scenario.revealHoldMs == null && host.state.value.session.state == SessionState.REVEAL) host.nextRound()
            advanceTo(now + STEP_MS)
            check()
        }
        // Let every message land, then compare every phone with the host.
        advanceTo(now + QUIET_MS)
        check()
        val final = host.state.value.session
        for (guest in guests) {
            val inGame = final.players.any { it.id == guest.id } && guest.id !in final.awayPlayerIds
            if (inGame) {
                assertEquals(ClientPhase.JOINED, guest.state.phase, "${guest.id} is kept by the host but left")
                assertEquals(final.viewFor(guest.id), guest.state.session, "${guest.id} ends on the host's session")
            }
        }
    }

    private fun remainingRounds(session: Session): Int {
        // With the photos of those who dropped: they may come back with them.
        val left = (session.pickPool.toSet() - session.playedItemIds).size
        return when (val structure = session.mode.sessionStructure) {
            SingleSession -> left
            is MultiRoundTournament -> minOf(left, (structure.totalRounds - session.roundNumber).coerceAtLeast(0))
        }
    }

    /** Every invariant that holds at any moment. */
    private fun check() {
        val session = host.state.value.session
        val ids = session.players.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "a player is listed once")
        assertTrue(session.scores.values.all { it >= 0 }, "no negative score: ${session.scores}")

        val round = session.currentRound
        if (session.state == SessionState.IN_ROUND || session.state == SessionState.REVEAL) {
            assertNotNull(round, "a round is on screen in ${session.state}")
            assertNotNull(session.mediaOwners[round.mediaItemId], "the round's photo has an owner")
            if (!round.isOpen) {
                assertEquals(SessionState.IN_ROUND, session.state, "only a round that opened has a result")
                assertTrue(round.votes.isEmpty() && round.deadlineAtMs == null, "a round waiting for its photo: $round")
            }
            if (round.mediaItemId != currentMedia) {
                assertTrue(round.mediaItemId !in playedMedia, "${round.mediaItemId} is played a second time")
                val ownerId = session.mediaOwners[round.mediaItemId]
                assertTrue(ownerId !in session.photosAwayPlayerIds, "${round.mediaItemId} is drawn though $ownerId dropped")
                playedMedia += round.mediaItemId
                currentMedia = round.mediaItemId
            }
        }
        val waiting = session.pickPool.toSet() - session.playedItemIds - setOfNotNull(round?.mediaItemId)
        for (mediaId in waiting) {
            assertTrue(session.mediaOwners[mediaId] in ids, "$mediaId of a player who left can still be drawn")
        }

        for (guest in guests) {
            val view = guest.state.session ?: continue
            assertTrue(view.mediaOwners.values.all { it == guest.id }, "${guest.id} sees whose photos the others are")
            assertTrue(view.pickPool.isEmpty(), "${guest.id} sees the draw")
            if (view.state == SessionState.IN_ROUND) {
                val shown = assertNotNull(view.currentRound, "${guest.id} shows a round")
                assertNull(shown.revealedOwnerId, "${guest.id} learns the owner before the reveal")
                assertTrue(shown.votes.keys.all { it == guest.id }, "${guest.id} sees the others' votes before the reveal")
            }
        }
    }

    private fun settle() = scope.runCurrent()

    private fun advanceTo(timeMs: Long) {
        // Small steps, so that the invariants are also checked between the actions.
        while (now < timeMs) {
            scope.advanceTimeBy(minOf(STEP_MS, timeMs - now))
            scope.runCurrent()
            check()
        }
    }

    private fun photo(): ByteArray = random.nextBytes(random.nextInt(200, 4_000))

    private companion object {
        const val STEP_MS = 1_000L
        const val QUIET_MS = 10_000L
    }
}
