package com.randompic.game

import com.randompic.model.GameMode
import com.randompic.model.ImmediateReveal
import com.randompic.model.NoConstraint
import com.randompic.model.NoScoring
import com.randompic.model.Player
import com.randompic.model.PointScoring
import com.randompic.model.ScoringStrategy
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.SingleSession
import com.randompic.session.viewFor
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What each player reads on the result of a round (issue #238). */
class RoundResultTest {

    private val engine = OpeningEngine(random = Random(1), now = { 1_000L })
    private val players = listOf("ana", "ben", "chloe", "dan").map { Player(it, it.uppercase(), it, isHost = it == "ana") }

    /** The result of a photo of Ana's: Ben finds her, Chloé names Ben, Dan does not answer. */
    private fun revealed(scoring: ScoringStrategy, scores: Map<String, Int> = emptyMap()): Session {
        val mode = GameMode("test", scoring, NoConstraint, SingleSession, ImmediateReveal)
        var s = Session("s", "ana", mode, players, listOf("m"), mapOf("m" to "ana"), state = SessionState.LOBBY)
        s = engine.reduce(s, GameEvent.StartSession).copy(scores = scores)
        s = engine.reduce(s, GameEvent.VoteSubmitted("ben", "ana", 500))
        s = engine.reduce(s, GameEvent.VoteSubmitted("chloe", "ben", 700))
        return engine.reduce(s, GameEvent.TimeExpired)
    }

    @Test
    fun eachPlayerLearnsHowTheyDid() {
        val s = revealed(PointScoring())
        val answers = players.associate { it.id to s.roundResultFor(it.id)?.answer }
        assertEquals(
            mapOf("ana" to RoundAnswer.NONE, "ben" to RoundAnswer.RIGHT, "chloe" to RoundAnswer.WRONG, "dan" to RoundAnswer.NONE),
            answers
        )
    }

    @Test
    fun thePointsOfTheRoundAndTheRankingAreThoseTheEngineCounted() {
        val s = revealed(PointScoring(correctGuess = 6, perPlayerFooled = 2), scores = mapOf("chloe" to 7, "ana" to 1))
        assertEquals(6, s.roundResultFor("ben")?.earned)
        assertEquals(0, s.roundResultFor("dan")?.earned)
        assertEquals(
            listOf(
                RankedPlayer("chloe", "CHLOE", rank = 1, points = 7, earned = 0),
                RankedPlayer("ben", "BEN", rank = 2, points = 6, earned = 6),
                RankedPlayer("ana", "ANA", rank = 3, points = 3, earned = 2),
                RankedPlayer("dan", "DAN", rank = 4, points = 0, earned = 0)
            ),
            s.roundResultFor("ben")?.ranking
        )
    }

    @Test
    fun aGuestReadsTheSameResultAsTheHost() {
        val s = revealed(PointScoring())
        assertEquals(s.roundResultFor("ben"), s.viewFor("ben").roundResultFor("ben"))
    }

    @Test
    fun aModeWithoutPointsSaysOnlyWhetherThePlayerFoundIt() {
        val result = assertNotNull(revealed(NoScoring).roundResultFor("ben"))
        assertEquals(RoundResult(RoundAnswer.RIGHT, earned = null, ranking = emptyList()), result)
    }

    @Test
    fun nothingIsSaidBeforeTheReveal() {
        val s = revealed(PointScoring())
        assertNull(s.copy(currentRound = s.currentRound?.copy(revealedOwnerId = null)).roundResultFor("ben"))
    }

    @Test
    fun aPlayerWhoLeavesDuringTheResultChangesNoOnesPoints() {
        val s = engine.reduce(revealed(PointScoring()), GameEvent.PlayerLeft("chloe"))
        assertEquals(1, s.roundResultFor("ana")?.earned, "Chloé was fooled, and her points were counted")
        assertEquals(listOf("ana", "ben", "dan"), s.roundResultFor("ana")?.ranking?.map { it.playerId })
    }

    @Test
    fun equalPlayersShareTheirRank() {
        val ranks = ranking(players, mapOf("ben" to 4, "dan" to 4, "chloe" to 2)).map { it.playerId to it.rank }
        assertEquals(listOf("ben" to 1, "dan" to 1, "chloe" to 3, "ana" to 4), ranks)
    }
}
