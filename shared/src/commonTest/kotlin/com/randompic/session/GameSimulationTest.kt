package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.game.withoutMinimum
import com.randompic.model.GameMode
import com.randompic.model.MinimumPhotosConstraint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/**
 * Whole games of 2 to 8 phones on the fake transport, played by scripted players (issue #16).
 * [GameSimulation] checks every round; these tests choose the party and the incidents.
 */
class GameSimulationTest {

    // A game plays every photo: with the 50 photos of decision D1 each, single games would last
    // hundreds of rounds. Champion keeps its minimum, since it plays only ten.
    private val casual = GameModePresets.Casual.withoutMinimum()
    private val competitive = GameModePresets.Competitive.withoutMinimum()

    /** Enough photos for the mode's minimum, if it has one. */
    private fun photosFor(mode: GameMode, extra: Int) =
        ((mode.importConstraint as? MinimumPhotosConstraint)?.minCount ?: 1) + extra

    /** A host and [players] - 1 guests, each with a seeded number of photos. */
    private fun TestScope.simulation(mode: GameMode, players: Int, seed: Long): GameSimulation {
        val simulation = GameSimulation(this, seed, mode)
        simulation.importHostPhotos(photosFor(mode, extra = (seed % 3).toInt()))
        repeat(players - 1) { simulation.addGuest(photoCount = photosFor(mode, extra = ((seed + it) % 3).toInt())) }
        return simulation
    }

    private fun TestScope.playEveryPartySize(mode: GameMode) {
        for (players in 2..8) {
            val simulation = simulation(mode, players, seed = 100L + players)
            val expectedRounds = simulation.expectedRoundCount()

            val record = simulation.playToEnd()

            assertEquals(players, record.playerIds.size, "${mode.name}, $players players")
            assertEquals(expectedRounds, record.rounds.size, "${mode.name}, $players players")
            assertTrue(record.rounds.all { it.photoShown }, "${mode.name}, $players players: every photo reached everyone")
            simulation.host.close()
        }
    }

    // --- Full games ----------------------------------------------------------------------------

    @Test
    fun casualPlaysToTheEndWithTwoToEightPlayers() = runTest { playEveryPartySize(casual) }

    @Test
    fun competitivePlaysToTheEndWithTwoToEightPlayers() = runTest { playEveryPartySize(competitive) }

    @Test
    fun championPlaysItsTenRoundsWithTwoToEightPlayers() = runTest { playEveryPartySize(GameModePresets.Champion) }

    @Test
    fun casualKeepsNoScore() = runTest {
        val record = simulation(casual, players = 5, seed = 7).playToEnd()

        assertEquals(emptyMap(), record.finalScores)
        assertTrue(record.rounds.any { it.votes.isNotEmpty() }, "players did vote")
    }

    @Test
    fun silentPlayersAreRevealedByTheTimer() = runTest {
        val record = simulation(competitive, players = 6, seed = 11).playToEnd()

        val timeoutMs = 30_000L
        val timedOut = record.rounds.filter { it.revealedAfterMs > timeoutMs }
        assertTrue(timedOut.isNotEmpty(), "the seed has rounds where someone stays silent")
        assertTrue(timedOut.all { it.votes.size < 6 }, "the timer only reveals rounds still missing a vote")
    }

    // --- Same seed, same game ------------------------------------------------------------------

    @Test
    fun sameSeedPlaysTheSameGame() = runTest {
        val first = simulation(GameModePresets.Champion, players = 8, seed = 42).playToEnd()
        val second = simulation(GameModePresets.Champion, players = 8, seed = 42).playToEnd()

        assertEquals(first, second)
    }

    @Test
    fun anotherSeedPlaysAnotherGame() = runTest {
        val first = simulation(competitive, players = 4, seed = 1).playToEnd()
        val second = simulation(competitive, players = 4, seed = 2).playToEnd()

        assertNotEquals(first.rounds, second.rounds)
    }

    // --- Incidents -----------------------------------------------------------------------------

    @Test
    fun playersLeavingMidRoundDoNotStopTheGame() = runTest {
        val simulation = simulation(competitive, players = 7, seed = 21)
        val leavers = mutableListOf<SimulatedGuest>()
        val lost = mutableListOf<SimulatedGuest>()
        val incidents = mutableSetOf<Int>()

        val record = simulation.playToEnd(duringRound = { session ->
            val ownerId = session.mediaOwners.getValue(session.currentRound!!.mediaItemId)
            val guests = simulation.connectedGuests
            // A skipped round's replacement keeps its number: one incident per number.
            if (!incidents.add(session.roundNumber)) return@playToEnd
            when (session.roundNumber) {
                // The owner of the photo on screen puts the phone away.
                2 -> guests.firstOrNull { it.id == ownerId }?.let { it.controller.leave(); leavers += it }
                // A voter leaves the app.
                3 -> guests.first { it.id != ownerId }.let { it.controller.leave(); leavers += it }
                // A voter walks out of range.
                4 -> guests.first { it.id != ownerId }.let {
                    simulation.party.network.cut(simulation.party.hostTransport, it.transport)
                    lost += it
                }
            }
        })
        advanceUntilIdle()

        assertTrue(leavers.size == 2 && lost.size == 1, "the seed puts a guest's photo on round 2")
        leavers.forEach {
            assertEquals(ClientPhase.ENDED, it.state.phase)
            assertNull(it.state.error, "leaving is not an error")
        }
        assertEquals(ClientError.HostLost, lost.single().state.error)
        val gone = (leavers + lost).map { it.id }.toSet()
        assertEquals(7 - 3, record.playerIds.size)
        assertTrue(record.playerIds.none { it in gone })
        // The goodbye of a phone that hangs up at once may be lost: the host then waits for its
        // player as for one who may come back, and the photo it already has is played to its result.
        assertTrue(record.rounds.none { it.skipped }, "a photo everyone has is played")
        val afterLeaving = record.rounds.filter { it.roundNumber > 2 }
        assertTrue(afterLeaving.none { it.ownerId == leavers.first().id }, "a player's photos leave with them")
        assertTrue(
            record.rounds.filter { it.roundNumber > 4 }.none { it.ownerId in gone },
            "nobody's photos come up once they are gone"
        )
    }

    @Test
    fun lateArrivalInTheLobbyJoinsTheNextGame() = runTest {
        val simulation = simulation(competitive, players = 4, seed = 31)

        val late = simulation.addGuest(photoCount = 2, importFirst = false)

        val lobby = simulation.host.state.value.session
        assertEquals(lobby.viewFor(late.id), late.state.session, "the latecomer sees the lobby as it is")
        assertEquals(5, lobby.players.size)
        assertTrue(listOf("p4-1", "p4-2").all { it in lobby.pickPool })

        val record = simulation.playToEnd()

        assertTrue(record.rounds.any { it.ownerId == late.id }, "the latecomer's photos are played")
        assertTrue(record.rounds.any { late.id in it.votes }, "the latecomer votes")
        assertEquals(simulation.host.state.value.session.viewFor(late.id), late.state.session)
    }

    @Test
    fun guestCutWhileReceivingAPhotoIsDroppedAndTheGameGoesOn() = runTest {
        val simulation = simulation(competitive, players = 6, seed = 41)
        val victim = simulation.guests[2]

        val record = simulation.playToEnd(beforeRound = { round ->
            if (round == 2) simulation.party.network.cutDuringNextTransfer(simulation.party.hostTransport, victim.transport)
        })

        assertEquals(ClientPhase.ENDED, victim.state.phase)
        assertEquals(ClientError.HostLost, victim.state.error)
        assertTrue(victim.id !in record.playerIds)
        assertEquals(simulation.expectedRoundCount(), record.rounds.size, "every photo is still played")
    }

    @Test
    fun ownerCutWhileSendingTheirPhotoIsSkippedWithAllTheirPhotos() = runTest {
        val simulation = simulation(competitive, players = 6, seed = 51)
        val owner = simulation.guests[1]
        simulation.party.network.cutDuringNextTransfer(owner.transport, simulation.party.hostTransport)

        val record = simulation.playToEnd()

        assertEquals(ClientError.HostLost, owner.state.error)
        assertTrue(owner.id !in record.playerIds)
        // The host skips the round as soon as the owner is lost, before anyone could vote on it,
        // and none of their other photos comes up.
        assertTrue(record.rounds.none { it.ownerId == owner.id && !it.skipped }, "their photos never play")
        assertTrue(record.rounds.filter { !it.skipped }.all { it.photoShown })
    }
}
