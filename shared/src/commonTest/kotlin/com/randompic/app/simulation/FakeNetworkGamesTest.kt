package com.randompic.app.simulation

import com.randompic.game.GameModePresets
import com.randompic.model.NoConstraint
import com.randompic.model.SessionState
import com.randompic.session.DEFAULT_REVEAL_HOLD_MS
import com.randompic.session.HostSession
import com.randompic.session.LocalPlayer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The debug build's simulated game (issue #19) on the JVM: the real host controller of this phone
 * against simulated players, each on the real client controller, over the fake network.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FakeNetworkGamesTest {

    /** Photos as files: what the screens would decode. */
    private class InMemoryFiles : MediaFiles {
        val stored = mutableMapOf<String, ByteArray>()
        override fun read(uri: String): ByteArray? = stored[uri]
        override fun save(mediaId: String, bytes: ByteArray): String =
            "file:///cache/${safeFileName(mediaId)}".also { stored[it] = bytes }
        override fun clear() = stored.keys.removeAll { it.startsWith("file:///cache/") }.let { }
    }

    private val files = InMemoryFiles()

    /** Every sample photo is distinct, so a photo shown tells whose it is. */
    private val samples = SampleImages { _, player, photo -> byteArrayOf(player.toByte(), photo.toByte()) + ByteArray(500) }

    private val me = LocalPlayer("me", "Me")

    private fun TestScope.games(revealHoldMs: Long? = DEFAULT_REVEAL_HOLD_MS): FakeNetworkGames = FakeNetworkGames(
        files = files,
        sampleImages = samples,
        clock = { testScheduler.currentTime },
        random = Random(19),
        photosPerPlayer = 2,
        voteDelayMs = 1_000L..4_000L,
        revealHoldMs = revealHoldMs
    )

    private fun TestScope.mainScope(): CoroutineScope =
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))

    /** Lets messages, photos and the simulated players' votes arrive, well before a round's timer. */
    private fun TestScope.settle(ms: Long = 5_000) {
        advanceTimeBy(ms)
        runCurrent()
    }

    /** Hosts against [count] simulated players and accepts each one, as the player would tap. */
    private fun TestScope.hostWithAllJoined(count: Int, revealHoldMs: Long? = DEFAULT_REVEAL_HOLD_MS): HostSession {
        val host = games(revealHoldMs).host(me, mainScope(), count)
        host.start()
        repeat(count) {
            settle(100)
            val pending = assertNotNull(host.state.value.pendingConnections.firstOrNull(), "player ${it + 1} asks to join")
            host.acceptConnection(pending.endpointId)
        }
        settle()
        return host
    }

    @Test
    fun simulatedPlayersJoinOfferPhotosAndPlayAWholeGame() = runTest {
        files.stored["content://me/1"] = ByteArray(300) { 7 }
        val host = hostWithAllJoined(3)
        host.addLocalMedia(mapOf("my-photo" to "content://me/1"))
        settle()

        val lobby = host.state.value.session
        assertEquals(SessionState.LOBBY, lobby.state)
        assertEquals(listOf("Me", "Ana (sim)", "Ben (sim)", "Chloe (sim)"), lobby.players.map { it.displayName })
        assertEquals(mapOf("me" to 1, "simulated-1" to 2, "simulated-2" to 2, "simulated-3" to 2), lobby.manifestSizes)
        assertTrue(host.canStart())

        host.startGame()
        val playedOwners = mutableListOf<String>()
        while (host.state.value.session.state == SessionState.IN_ROUND) {
            settle()
            val state = host.state.value
            val round = assertNotNull(state.session.currentRound)
            val ownerId = state.session.mediaOwners.getValue(round.mediaItemId)
            playedOwners += ownerId

            // This phone shows the photo: its own file, or the copy received from its owner.
            val shown = assertNotNull(state.currentRoundUri, "round ${state.session.roundNumber} photo shown")
            val ownerIndex = ownerId.removePrefix("simulated-").toIntOrNull()?.minus(1)
            if (ownerIndex == null) {
                assertEquals("content://me/1", shown)
            } else {
                assertEquals(ownerIndex.toByte(), assertNotNull(files.read(shown)).first(), "the owner's photo")
            }

            // Every simulated player has voted, the photo's owner included (spec §1), for a player.
            val playerIds = state.session.players.map { it.id }
            assertEquals(playerIds.filter { it != "me" }.toSet(), round.votes.keys)
            round.votes.forEach { (voter, vote) -> assertTrue(vote.guessedOwnerId in playerIds, "$voter votes for a player") }

            host.submitVote(ownerId)
            settle(100)
            assertEquals(SessionState.REVEAL, host.state.value.session.state, "everyone voted: reveal")
            host.nextRound()
        }

        assertEquals(SessionState.ENDED, host.state.value.session.state)
        assertEquals(7, playedOwners.size, "one round per photo")
        assertEquals(2, playedOwners.count { it == "simulated-2" })
    }

    /** The host lets the round's timer run out, then moves on by hand, as on a slow phone. */
    @Test
    fun theHostMovesOnAfterARoundThatEndedOnItsTimer() = runTest {
        val host = hostWithAllJoined(2, revealHoldMs = null)
        host.startGame()
        settle(60_000)

        val first = host.state.value.session
        assertEquals(SessionState.REVEAL, first.state, "the timer ended the round")
        assertTrue("me" !in assertNotNull(first.currentRound).votes, "without the host's vote")
        assertEquals(1, first.roundNumber, "the result waits for the host")

        host.nextRound()
        settle()
        val second = host.state.value
        assertEquals(SessionState.IN_ROUND, second.session.state)
        assertEquals(2, second.session.roundNumber)
        assertNotNull(second.currentRoundUri, "with its photo")
    }

    @Test
    fun withSixPlayersTheSimulatedOnesVoteAmongTheFourNamesOffered() = runTest {
        files.stored["content://me/1"] = ByteArray(300) { 7 }
        val host = hostWithAllJoined(5)
        host.addLocalMedia(mapOf("my-photo" to "content://me/1"))
        settle()
        assertTrue(host.canStart())
        host.startGame()
        settle()

        val session = host.state.value.session
        val round = assertNotNull(session.currentRound)
        assertEquals(6, session.players.size)
        assertEquals(4, round.choices.size, "four names at most (spec §1)")
        assertTrue(session.mediaOwners.getValue(round.mediaItemId) in round.choices, "the owner is offered")
        assertEquals(session.players.map { it.id }.filter { it != "me" }.toSet(), round.votes.keys)
        round.votes.forEach { (voter, vote) -> assertTrue(vote.guessedOwnerId in round.choices, "$voter votes for a name offered") }
    }

    @Test
    fun theNextPhotoComesOnItsOwnAfterEachResult() = runTest {
        val host = hostWithAllJoined(2)
        host.startGame()
        var rounds = 0
        while (host.state.value.session.state == SessionState.IN_ROUND) {
            settle()
            val round = assertNotNull(host.state.value.session.currentRound)
            host.submitVote(host.state.value.session.players.first().id)
            settle(100)
            assertEquals(SessionState.REVEAL, host.state.value.session.state)
            rounds++
            // Nobody taps "Next round": the result stays a few seconds, then the game moves on.
            settle(DEFAULT_REVEAL_HOLD_MS)
            assertTrue(host.state.value.session.currentRound?.mediaItemId != round.mediaItemId || host.state.value.session.state == SessionState.ENDED)
        }
        assertEquals(SessionState.ENDED, host.state.value.session.state)
        assertEquals(4, rounds, "two photos per simulated player")
    }

    @Test
    fun withoutAHoldEachResultWaitsForTheHost() = runTest {
        val host = hostWithAllJoined(2, revealHoldMs = null)
        host.startGame()
        settle()
        val round = assertNotNull(host.state.value.session.currentRound)
        host.submitVote(host.state.value.session.players.first().id)
        settle(100)
        assertEquals(SessionState.REVEAL, host.state.value.session.state)

        // Far longer than the usual hold, and well past the round's timer: the result stays.
        settle(DEFAULT_REVEAL_HOLD_MS * 20)
        assertEquals(SessionState.REVEAL, host.state.value.session.state, "the result waits for the host")
        assertEquals(round.mediaItemId, host.state.value.session.currentRound?.mediaItemId)

        host.nextRound()
        settle(100)
        assertEquals(SessionState.IN_ROUND, host.state.value.session.state, "the host moves on")
        assertTrue(host.state.value.session.currentRound?.mediaItemId != round.mediaItemId)
    }

    @Test
    fun closingTheGameSendsThePlayersAwayAndDeletesReceivedPhotos() = runTest {
        val host = hostWithAllJoined(2)
        host.startGame()
        settle()
        assertTrue(files.stored.keys.any { it.startsWith("file:///cache/") }, "a received photo is stored")

        host.close()
        settle()
        assertTrue(files.stored.keys.none { it.startsWith("file:///cache/") }, "received photos deleted")
    }

    @Test
    fun aSimulatedGameAsksForNoMinimumOfPhotosInAnyMode() = runTest {
        val host = hostWithAllJoined(2)
        host.changeMode(GameModePresets.Champion)
        host.changeMinimumPhotos(100)
        settle(100)

        val mode = host.state.value.session.mode
        assertEquals("Champion", mode.name)
        assertEquals(NoConstraint, mode.importConstraint)
        assertTrue(host.canStart(), "the simulated players' photos are enough")
    }

    @Test
    fun theNumberOfSimulatedPlayersIsTwoToFive() = runTest {
        assertFailsWith<IllegalArgumentException> { games().host(me, mainScope(), 1) }
        assertFailsWith<IllegalArgumentException> { games().host(me, mainScope(), 6) }
    }

    @Test
    fun receivedPhotosGetSafeFileNames() {
        assertEquals("a_b_c-d", safeFileName("a/b.c-d"))
        assertEquals("_", safeFileName(""))
    }
}
