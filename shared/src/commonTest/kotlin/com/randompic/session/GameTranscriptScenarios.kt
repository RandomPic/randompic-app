@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.game.withoutMinimum
import com.randompic.model.GameMode
import com.randompic.model.SessionState
import com.randompic.transport.fake.LinkConditions
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle

/** A game whose transcript is kept in `protocol/transcripts/<name>.json`. */
class TranscriptScenario(
    val name: String,
    val description: String,
    /** Plays the game on [TranscriptRecorder]'s network and returns the transcript's text. */
    val play: TestScope.(TranscriptScenario) -> String
)

/**
 * The scenarios of issue #84: a normal game per beta mode, a player who leaves, and photos that
 * never arrive. Each is fixed by its seed: change one only on purpose, and record its transcript
 * again in the same pull request.
 */
object GameTranscriptScenarios {
    private val casual = GameModePresets.Casual.withoutMinimum()
    private val competitive = GameModePresets.Competitive.withoutMinimum()
    private val champion = GameModePresets.Champion.withoutMinimum()

    val all = listOf(
        TranscriptScenario("casual-3-players", "Casual, a host and 2 guests with 2 photos each.") {
            simulated(it, casual, seed = 8401, guests = 2, photos = 2)
        },
        TranscriptScenario("competitive-3-players", "Competitive, a host and 2 guests with 2 photos each.") {
            simulated(it, competitive, seed = 8402, guests = 2, photos = 2)
        },
        TranscriptScenario("champion-3-players", "Champion: 10 rounds out of the 12 photos of 3 players.") {
            simulated(it, champion, seed = 8403, guests = 2, photos = 4)
        },
        TranscriptScenario("guest-leaves", "Competitive, 4 players: a guest who is not the owner leaves during round 2.") {
            simulated(it, competitive, seed = 8404, guests = 3, photos = 2, leaveDuringRound = 2)
        },
        TranscriptScenario("owner-cut-while-sending", "Competitive, 3 players: a guest's link breaks while sending their first photo; their rounds are skipped.") {
            simulated(it, competitive, seed = 8405, guests = 2, photos = 2, cutOwnerAtStart = true)
        },
        TranscriptScenario("photo-never-arrives", "Competitive, 3 players: Carol's link is too slow, her photos never reach the host in time and her rounds are skipped.") {
            slowPhotos(it)
        }
    )

    /** A [GameSimulation] played to the end, then the host closes the game. */
    private fun TestScope.simulated(
        scenario: TranscriptScenario,
        mode: GameMode,
        seed: Long,
        guests: Int,
        photos: Int,
        leaveDuringRound: Int? = null,
        cutOwnerAtStart: Boolean = false
    ): String {
        val simulation = GameSimulation(this, seed, mode)
        val recorder = TranscriptRecorder(this, simulation.party.network)
        simulation.importHostPhotos(photos)
        repeat(guests) { simulation.addGuest(photoCount = photos) }
        if (cutOwnerAtStart) {
            simulation.party.network.cutDuringNextTransfer(simulation.guests[0].transport, simulation.party.hostTransport)
        }
        var left = false
        simulation.playToEnd(duringRound = { session ->
            if (session.roundNumber != leaveDuringRound || left) return@playToEnd
            val ownerId = session.mediaOwners.getValue(session.currentRound!!.mediaItemId)
            simulation.connectedGuests.first { it.id != ownerId }.controller.leave()
            left = true
        })
        if (leaveDuringRound != null) assertTrue(left, "${scenario.name}: a guest left")
        simulation.host.close()
        advanceUntilIdle()
        return recorder.render(scenario.name, scenario.description)
    }

    /**
     * Carol's link carries 100 bytes a second: her 2 000-byte photos take 20 s, more than
     * [DEFAULT_PHOTO_ARRIVAL_TIMEOUT_MS], so the host skips her rounds. Nobody votes: the timer
     * reveals the other rounds.
     */
    private fun TestScope.slowPhotos(scenario: TranscriptScenario): String {
        val party = SimulatedParty(this, seed = 8406, mode = competitive)
        val recorder = TranscriptRecorder(this, party.network)
        party.importHostPhoto("alice-1", photo(1))
        val bob = party.joinedGuest("p-bob", "Bob")
        party.importPhoto(bob, "bob-1", photo(2))
        val carol = party.joinedGuest("p-carol", "Carol")
        party.network.setConditions(party.hostTransport, carol.transport, LinkConditions(latencyMs = 40, bytesPerSecond = 100))
        party.importPhoto(carol, "carol-1", photo(3))
        party.importPhoto(carol, "carol-2", photo(4))
        advanceUntilIdle()

        party.host.startGame()
        val revealed = mutableListOf<String>()
        // The controllers' timers run in the background scope, which advanceUntilIdle does not
        // wait for: move the clock by steps, and tap "Next round" on each result.
        repeat(MAX_STEPS) {
            advanceUntilIdle()
            val session = party.host.state.value.session
            when (session.state) {
                SessionState.REVEAL -> {
                    revealed += session.currentRound!!.mediaItemId
                    party.host.nextRound()
                }
                SessionState.ENDED -> return@repeat
                else -> advanceTimeBy(STEP_MS)
            }
        }
        advanceUntilIdle()
        assertEquals(SessionState.ENDED, party.host.state.value.session.state, "${scenario.name}: the game ends")
        assertEquals(setOf("alice-1", "bob-1"), revealed.toSet(), "${scenario.name}: only the photos that arrived are played")
        party.host.close()
        advanceUntilIdle()
        return recorder.render(scenario.name, scenario.description)
    }

    private fun photo(seed: Int) = ByteArray(2_000) { (it * 31 + seed).toByte() }

    private const val STEP_MS = 1_000L
    private const val MAX_STEPS = 600
}
