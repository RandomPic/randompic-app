package com.randompic.game

import com.randompic.model.Player
import com.randompic.model.Session
import com.randompic.model.SessionState
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A round is drawn closed, and opens once its photo has reached the phones (decision D9, issue #241). */
class RoundOpeningTest {
    private var clock = 1_000L
    private val engine = GameEngine(random = Random(1), now = { clock })
    private val players = listOf("p1", "p2", "p3").map { Player(it, it, "e-$it", isHost = it == "p1") }

    private fun drawn(): Session = engine.reduce(
        Session(
            id = "s",
            hostId = "p1",
            mode = GameModePresets.Competitive.withoutMinimum(),
            players = players,
            state = SessionState.LOBBY,
            pickPool = listOf("m1", "m2", "m3"),
            mediaOwners = mapOf("m1" to "p1", "m2" to "p2", "m3" to "p3")
        ),
        GameEvent.StartSession
    )

    private val Session.round get() = currentRound!!

    @Test
    fun aRoundIsDrawnClosedAndItsTimeRunsFromItsOpening() {
        val waiting = drawn()
        assertEquals(SessionState.IN_ROUND, waiting.state)
        assertFalse(waiting.round.isOpen)
        assertNull(waiting.round.deadlineAtMs, "no time runs yet")

        clock += 6_000
        val open = engine.reduce(waiting, GameEvent.OpenRound)
        assertTrue(open.round.isOpen)
        assertEquals(7_000, open.round.startedAt)
        assertEquals(37_000, open.round.deadlineAtMs)
        assertEquals(waiting.round.mediaItemId, open.round.mediaItemId)
        assertEquals(waiting.round.choices, open.round.choices)

        clock += 1_000
        assertEquals(open, engine.reduce(open, GameEvent.OpenRound), "a round opens once")
    }

    @Test
    fun nobodyVotesAndNoTimerRunsOutBeforeTheOpening() {
        val waiting = drawn()
        assertEquals(waiting, engine.reduce(waiting, GameEvent.VoteSubmitted("p2", "p1", 10)))
        assertEquals(waiting, engine.reduce(waiting, GameEvent.TimeExpired))
    }

    @Test
    fun whileThePhotoTravelsPlayersMayGoAndTheRoundMayBeSkippedOrTheGameEnded() {
        val waiting = drawn()
        val owner = waiting.mediaOwners.getValue(waiting.round.mediaItemId)
        val others = players.map { it.id } - owner

        val oneAway = engine.reduce(waiting, GameEvent.PlayerAway(others[0]))
        assertEquals(waiting.round, oneAway.round)
        assertEquals(SessionState.IN_ROUND, engine.reduce(oneAway, GameEvent.PlayerLeft(others[1])).state)

        val skipped = engine.reduce(waiting, GameEvent.MediaUnavailable(waiting.round.mediaItemId))
        assertNotEquals(waiting.round.mediaItemId, skipped.round.mediaItemId)
        assertFalse(skipped.round.isOpen, "the next photo has to travel too")

        assertEquals(SessionState.ENDED, engine.reduce(waiting, GameEvent.EndGame).state)
    }

    @Test
    fun openingMeansNothingOutsideARound() {
        val lobby = drawn().copy(state = SessionState.LOBBY, currentRound = null)
        assertEquals(lobby, engine.reduce(lobby, GameEvent.OpenRound))
        val revealed = engine.reduce(engine.reduce(drawn(), GameEvent.OpenRound), GameEvent.TimeExpired)
        assertEquals(revealed, engine.reduce(revealed, GameEvent.OpenRound))
    }
}
