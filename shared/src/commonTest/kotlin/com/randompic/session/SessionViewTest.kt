package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.game.MAX_PHOTOS_PER_PLAYER
import com.randompic.model.Player
import com.randompic.model.Round
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.Vote
import com.randompic.protocol.MAX_MESSAGE_BYTES
import com.randompic.protocol.NetMessage
import com.randompic.protocol.ProtocolCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

        assertEquals(
            session.copy(mediaOwners = view.mediaOwners, currentRound = view.currentRound, pickPool = emptyList(), playedItemIds = emptySet()),
            view
        )
    }

    @Test
    fun theDrawStaysWithTheHost() {
        val view = session.viewFor("bob")

        assertTrue(session.pickPool.isNotEmpty())
        assertEquals(emptyList(), view.pickPool)
        assertEquals(emptySet(), view.playedItemIds)
        assertEquals(session.manifestSizes, view.manifestSizes, "the photo counts stay public")
    }

    @Test
    fun aGuestsViewOfTheBiggestGameFitsInOneMessage() {
        // Eight players of MAX_PHOTOS_PER_PLAYER photos each, with the apps' 36-character ids, mid-game.
        val players = (1..8).map { Player("player-$it-${"x".repeat(27)}", "Player number $it with a long name", "endpoint-$it", it == 1) }
        val ids = players.associate { player -> player.id to (1..MAX_PHOTOS_PER_PLAYER).map { "${player.id.take(8)}-0000-4000-8000-${it.toString().padStart(12, '0')}" } }
        val pool = ids.values.flatten()
        val full = Session(
            id = "session-id-0123456789abcdef",
            hostId = players.first().id,
            mode = GameModePresets.Champion,
            players = players,
            pickPool = pool,
            mediaOwners = ids.flatMap { (owner, mine) -> mine.map { it to owner } }.toMap(),
            manifestSizes = players.associate { it.id to MAX_PHOTOS_PER_PLAYER },
            playedItemIds = pool.take(400).toSet(),
            currentRound = Round(mediaItemId = pool[400], votes = players.associate { it.id to Vote(players.last().id, 12_345) }, startedAt = 1_700_000_000_000, deadlineAtMs = 1_700_000_030_000),
            roundNumber = 401,
            scores = players.associate { it.id to 400 },
            state = SessionState.IN_ROUND
        )

        for (player in players) {
            val size = ProtocolCodec.encode(NetMessage.StateSnapshot(full.viewFor(player.id))).size
            assertTrue(size <= MAX_MESSAGE_BYTES, "${player.id}'s view is $size bytes")
        }
        assertTrue(ProtocolCodec.encode(NetMessage.StateSnapshot(full)).size > MAX_MESSAGE_BYTES, "the full session would not fit")
    }
}
