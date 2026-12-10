package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.model.Player
import com.randompic.model.Round
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.Vote
import kotlin.test.Test
import kotlin.test.assertEquals

/** [viewFor]: what each player may know of the session (audit S2). */
class SessionViewTest {

    private val session = Session(
        id = "s",
        hostId = "alice",
        mode = GameModePresets.Competitive,
        players = listOf("alice", "bob", "carol").map { Player(it, it, "e-$it", isHost = it == "alice") },
        pickPool = listOf("m1", "m2", "m3"),
        mediaOwners = mapOf("m1" to "alice", "m2" to "bob", "m3" to "carol"),
        manifestSizes = mapOf("alice" to 1, "bob" to 1, "carol" to 1),
        currentRound = Round(
            mediaItemId = "m3",
            votes = mapOf("alice" to Vote("carol", 1_000), "bob" to Vote("alice", 2_000)),
            startedAt = 0
        ),
        roundNumber = 1,
        scores = mapOf("alice" to 2),
        state = SessionState.IN_ROUND
    )

    @Test
    fun eachPlayerOnlyLearnsTheirOwnPhotos() {
        assertEquals(mapOf("m2" to "bob"), session.viewFor("bob").mediaOwners)
        assertEquals(mapOf("m3" to "carol"), session.viewFor("carol").mediaOwners)
        assertEquals(emptyMap(), session.viewFor("someone-else").mediaOwners)
    }

    @Test
    fun anOpenRoundOnlyShowsThePlayersOwnVote() {
        assertEquals(mapOf("bob" to Vote("alice", 2_000)), session.viewFor("bob").currentRound!!.votes)
        assertEquals(emptyMap(), session.viewFor("carol").currentRound!!.votes)
    }

    @Test
    fun theRevealShowsEveryVote() {
        val revealed = session.copy(
            state = SessionState.REVEAL,
            currentRound = session.currentRound!!.copy(revealedOwnerId = "carol")
        )

        val view = revealed.viewFor("carol")

        assertEquals(revealed.currentRound, view.currentRound)
        assertEquals(mapOf("m3" to "carol"), view.mediaOwners, "past owners stay hidden: the round says whose it was")
    }

    @Test
    fun whatIsPublicToTheTableIsKept() {
        val view = session.viewFor("bob")

        assertEquals(session.copy(mediaOwners = view.mediaOwners, currentRound = view.currentRound), view)
    }
}
