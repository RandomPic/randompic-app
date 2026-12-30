@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.game.voteOptions
import com.randompic.model.GameMode
import com.randompic.model.MultiRoundTournament
import com.randompic.model.NoScoring
import com.randompic.model.PointScoring
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.SingleSession
import com.randompic.model.TimedReveal
import com.randompic.transport.fake.LinkConditions
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle

/** One round of a simulated game, in a form two runs can compare. Times count from the round's start. */
data class RoundRecord(
    val roundNumber: Int,
    val mediaId: String,
    val ownerId: String,
    /** True if every player still connected showed the photo before voting. */
    val photoShown: Boolean,
    /** voterId -> guessed owner, as the host counted them. */
    val votes: Map<String, String>,
    /** voterId -> elapsed time the vote carried. */
    val voteTimesMs: Map<String, Long>,
    val revealedAfterMs: Long,
    val scores: Map<String, Int>,
    /** True if the owner left while their photo was on screen: the next photo replaced it. */
    val skipped: Boolean = false
)

/** What a whole simulated game produced. Two runs with the same seed give equal records. */
data class GameRecord(
    val sessionId: String,
    val playerIds: List<String>,
    val rounds: List<RoundRecord>,
    val finalScores: Map<String, Int>
)

/**
 * A full game on [FakeNetwork][com.randompic.transport.fake.FakeNetwork]: a real host and real
 * client controllers, played by scripted players. Every choice (photo sizes, links, who votes for
 * whom and when, who stays silent) is drawn from [seed], so a simulation always plays the same.
 *
 * Each round checks what every connected phone must agree on: the host's session, the photo's
 * bytes, the counted votes, the revealed owner and the scores, computed here on the side from the
 * votes the script cast.
 */
class GameSimulation(
    private val scope: TestScope,
    val seed: Long,
    val mode: GameMode,
    hostPlayer: LocalPlayer = LocalPlayer("host", "Host")
) {
    private val random = Random(seed)
    val party = SimulatedParty(scope, random.nextLong(), hostPlayer, mode)
    val host get() = party.host
    val hostId = hostPlayer.id

    /** Every imported photo's bytes, by media id. */
    val photos = mutableMapOf<String, ByteArray>()
    val guests = mutableListOf<SimulatedGuest>()
    val rounds = mutableListOf<RoundRecord>()
    private val expectedScores = mutableMapOf<String, Int>()

    private val context get() = "${mode.name}, seed $seed, round ${host.state.value.session.roundNumber}"

    /** Guests still in the game. */
    val connectedGuests: List<SimulatedGuest>
        get() = guests.filter { it.state.phase == ClientPhase.JOINED }

    fun importHostPhotos(count: Int) = repeat(count) {
        val mediaId = "$hostId-${it + 1}"
        party.importHostPhoto(mediaId, newPhoto(mediaId))
    }

    /**
     * A new player joins on a link drawn from the seed and imports [photoCount] photos, before or
     * after joining as the seed decides.
     */
    fun addGuest(photoCount: Int, importFirst: Boolean = random.nextBoolean()): SimulatedGuest {
        val number = guests.size + 1
        val guest = party.newGuest("p$number", "Player $number")
        party.network.setConditions(party.hostTransport, guest.transport, randomLink())
        val mediaIds = List(photoCount) { "p$number-${it + 1}" }
        if (importFirst) mediaIds.forEach { party.importPhoto(guest, it, newPhoto(it)) }
        party.join(guest)
        if (!importFirst) mediaIds.forEach { party.importPhoto(guest, it, newPhoto(it)) }
        scope.advanceUntilIdle()
        guests += guest
        assertEquals(ClientPhase.JOINED, guest.state.phase, "${guest.id} joined")
        return guest
    }

    /** The rounds the mode will play with the photos imported so far. */
    fun expectedRoundCount(): Int {
        val pool = host.state.value.session.pickPool.size
        return when (val structure = mode.sessionStructure) {
            SingleSession -> pool
            is MultiRoundTournament -> minOf(pool, structure.totalRounds)
        }
    }

    /**
     * Starts the game and plays it to the end. [beforeRound] runs before each round starts, with
     * its number; [duringRound] runs once about half of the round's planned votes are cast.
     */
    fun playToEnd(
        beforeRound: (roundNumber: Int) -> Unit = {},
        duringRound: (Session) -> Unit = {}
    ): GameRecord {
        scope.advanceUntilIdle()
        assertTrue(host.canStart(), "$context: the game can start")
        beforeRound(1)
        host.startGame()
        while (host.state.value.session.state == SessionState.IN_ROUND) {
            if (!playRound(duringRound)) continue // skipped: the next round is already on
            beforeRound(host.state.value.session.roundNumber + 1)
            host.nextRound()
        }
        scope.advanceUntilIdle()

        val final = host.state.value.session
        assertEquals(SessionState.ENDED, final.state, context)
        assertEquals(rounds.size, rounds.map { it.mediaId }.toSet().size, "$context: no photo is played twice")
        for (guest in connectedGuests) {
            assertEquals(final.viewFor(guest.id), guest.state.session, "$context: ${guest.id} ends on the host's session")
            assertNull(guest.state.currentRoundUri, "$context: ${guest.id} shows no photo once ended")
        }
        assertEquals(expectedScores.toMap(), final.scores, "$context: final scores")
        return GameRecord(final.id, final.players.map { it.id } - final.awayPlayerIds, rounds.toList(), final.scores)
    }

    /** Plays the round on screen; false if its owner left and the host skipped it. */
    private fun playRound(duringRound: (Session) -> Unit): Boolean {
        scope.advanceUntilIdle()
        val session = host.state.value.session
        val round = assertNotNull(session.currentRound, context)
        // The photo has reached every phone: the round is open, and its time runs from there (D9).
        assertTrue(round.isOpen, "$context: the round is open")
        val startedAt = round.startedAt
        val ownerId = session.mediaOwners.getValue(round.mediaItemId)
        val photoShown = checkEveryoneShowsThePhoto(session, ownerId)
        checkTheVoteOffersTheOwner(round.choices, ownerId, session)

        val deadline = assertNotNull(round.deadlineAtMs, "$context: beta modes have a timer")
        val timeoutMs = (mode.revealPolicy as TimedReveal).durationMs
        // Everyone votes, the photo's owner included (spec §1).
        val plan = session.players.map { it.id }
            .map { voter -> voter to planVote(voter, ownerId, session) }
            .sortedBy { (_, vote) -> vote?.atMs ?: Long.MAX_VALUE }
        val cast = mutableMapOf<String, String>()
        plan.forEachIndexed { index, (voterId, vote) ->
            if (index == plan.size / 2) duringRound(host.state.value.session)
            val stillOn = host.state.value.session.let { it.state == SessionState.IN_ROUND && it.currentRound?.mediaItemId == round.mediaItemId }
            if (vote == null || !stillOn) return@forEachIndexed
            check(vote.atMs < timeoutMs)
            advanceTo(startedAt + vote.atMs)
            if (castVote(voterId, vote.guess)) cast[voterId] = vote.guess
            scope.advanceUntilIdle()
        }
        if (plan.isEmpty()) duringRound(host.state.value.session)
        if (wasSkipped(round.mediaItemId, ownerId)) {
            rounds += RoundRecord(
                roundNumber = session.roundNumber,
                mediaId = round.mediaItemId,
                ownerId = ownerId,
                photoShown = photoShown,
                votes = emptyMap(),
                voteTimesMs = emptyMap(),
                revealedAfterMs = scope.testScheduler.currentTime - startedAt,
                scores = host.state.value.session.scores,
                skipped = true
            )
            assertEquals(expectedScores.toMap(), host.state.value.session.scores, "$context: nobody scores on a skipped round")
            return false
        }
        if (host.state.value.session.state == SessionState.IN_ROUND) {
            advanceTo(deadline + 1)
            scope.advanceUntilIdle()
        }

        val revealed = host.state.value.session
        val counted = assertNotNull(revealed.currentRound, context)
        assertEquals(SessionState.REVEAL, revealed.state, context)
        assertEquals(ownerId, counted.revealedOwnerId, context)
        val stillHere = revealed.players.map { it.id }.toSet()
        assertEquals(cast.filterKeys { it in stillHere }, counted.votes.mapValues { it.value.guessedOwnerId }, "$context: votes")
        addExpectedPoints(ownerId, counted.votes.mapValues { it.value.guessedOwnerId })
        assertEquals(expectedScores.toMap(), revealed.scores, "$context: scores")
        for (guest in connectedGuests) {
            assertEquals(revealed.viewFor(guest.id), guest.state.session, "$context: ${guest.id} shows the reveal")
        }
        rounds += RoundRecord(
            roundNumber = revealed.roundNumber,
            mediaId = counted.mediaItemId,
            ownerId = ownerId,
            photoShown = photoShown,
            votes = counted.votes.mapValues { it.value.guessedOwnerId },
            voteTimesMs = counted.votes.mapValues { it.value.elapsedMs },
            revealedAfterMs = scope.testScheduler.currentTime - startedAt,
            scores = revealed.scores
        )
        return true
    }

    /**
     * True if the round's owner left while it was on screen: the host dropped the round, and the
     * next photo (or the end of the game) replaced it on every phone.
     */
    private fun wasSkipped(mediaId: String, ownerId: String): Boolean {
        val now = host.state.value.session
        if (now.players.any { it.id == ownerId }) return false
        if (now.state == SessionState.REVEAL && now.currentRound?.mediaItemId == mediaId) return false
        assertTrue(now.currentRound?.mediaItemId != mediaId, "$context: the leaver's round is dropped")
        assertTrue(now.state == SessionState.IN_ROUND || now.state == SessionState.ENDED, context)
        assertTrue(now.pickPool.none { it !in now.playedItemIds && now.mediaOwners[it] == ownerId }, "$context: their photos left the draw")
        scope.advanceUntilIdle()
        for (guest in connectedGuests) {
            assertEquals(host.state.value.session.viewFor(guest.id), guest.state.session, "$context: ${guest.id} follows the skip")
        }
        return true
    }

    /**
     * Every connected phone renders the host's session and, if the photo's owner is still there,
     * shows the photo's exact bytes; if the owner left, nobody shows anything. Returns whether shown.
     */
    private fun checkEveryoneShowsThePhoto(session: Session, ownerId: String): Boolean {
        val mediaId = session.currentRound!!.mediaItemId
        val ownerPresent = session.players.any { it.id == ownerId }
        val expected = if (ownerPresent) photos.getValue(mediaId) else null
        assertBytes(expected, party.hostShownBytes(photos), "$context: the host shows $mediaId")
        for (guest in connectedGuests) {
            assertEquals(session.viewFor(guest.id), guest.state.session, "$context: ${guest.id} renders the host's session")
            assertBytes(expected, party.shownBytes(guest, photos), "$context: ${guest.id} shows $mediaId")
        }
        return ownerPresent
    }

    /** Spec §1: at most [GameMode.voteChoices] names, the owner's among them, none twice. */
    private fun checkTheVoteOffersTheOwner(choices: List<String>, ownerId: String, session: Session) {
        // A player whose connection dropped keeps their place, but is not offered (issue #236).
        val expected = minOf(session.players.size - session.awayPlayerIds.size, mode.voteChoices)
        assertEquals(expected, choices.size, "$context: the vote offers $expected names")
        assertEquals(choices.size, choices.toSet().size, "$context: no name is offered twice")
        if (session.players.any { it.id == ownerId }) assertTrue(ownerId in choices, "$context: the owner is offered")
    }

    private class PlannedVote(val guess: String, val atMs: Long)

    /**
     * Half the players find the owner, a third guess someone else, the rest stay silent. The owner
     * plays too: they recognize their photo, or take it for someone else's.
     */
    private fun planVote(voterId: String, ownerId: String, session: Session): PlannedVote? {
        val timeoutMs = (mode.revealPolicy as TimedReveal).durationMs
        val roll = random.nextInt(100)
        // Only the names offered can be picked (spec §1); an owner who left is not among them.
        val offered = session.voteOptions().map { it.id }
        val others = offered.filter { it != voterId && it != ownerId }
        val guess = when {
            roll < 15 -> return null
            (roll < 50 || ownerId !in offered) && others.isNotEmpty() -> others[random.nextInt(others.size)]
            ownerId in offered -> ownerId
            else -> return null
        }
        return PlannedVote(guess, atMs = random.nextLong(500, timeoutMs - 2_000))
    }

    /** True if the vote left the phone: a player who already left cannot vote. */
    private fun castVote(voterId: String, guess: String): Boolean {
        if (voterId == hostId) {
            host.submitVote(guess)
            return true
        }
        val guest = connectedGuests.firstOrNull { it.id == voterId } ?: return false
        guest.controller.submitVote(guess)
        return true
    }

    /** The scoring rules of the beta modes, written again on the side from the votes cast. */
    private fun addExpectedPoints(ownerId: String, votes: Map<String, String>) {
        when (mode.scoringStrategy) {
            NoScoring -> Unit
            PointScoring() -> {
                // The owner's own wrong guess fools no one; their right guess scores like anyone's.
                val fooled = votes.count { it.key != ownerId && it.value != ownerId }
                votes.filterValues { it == ownerId }.keys.forEach { expectedScores[it] = (expectedScores[it] ?: 0) + 1 }
                if (fooled > 0) expectedScores[ownerId] = (expectedScores[ownerId] ?: 0) + fooled
            }
            else -> fail("${mode.name}: the simulation knows the beta modes' scoring only")
        }
    }

    private fun advanceTo(timeMs: Long) {
        val delta = timeMs - scope.testScheduler.currentTime
        if (delta > 0) scope.advanceTimeBy(delta)
    }

    private fun newPhoto(mediaId: String): ByteArray =
        random.nextBytes(random.nextInt(200, 4_000)).also { photos[mediaId] = it }

    /** From a phone next to the host to one across the room behind a wall. */
    private fun randomLink() = LinkConditions(
        latencyMs = random.nextLong(5, 250),
        bytesPerSecond = random.nextLong(2_000, 1_000_000)
    )

    private fun assertBytes(expected: ByteArray?, actual: ByteArray?, message: String) {
        if (expected == null) assertNull(actual, message) else assertContentEquals(expected, actual, message)
    }
}
