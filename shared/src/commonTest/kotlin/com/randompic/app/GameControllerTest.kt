package com.randompic.app

import com.randompic.app.simulation.FakeNetworkGames
import com.randompic.app.simulation.MediaFiles
import com.randompic.app.simulation.SampleImages
import com.randompic.media.ImportFilters
import com.randompic.media.MediaPreparer
import com.randompic.model.SessionState
import com.randompic.session.ClientSession
import com.randompic.session.HostSession
import com.randompic.session.LocalPlayer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The controller both apps' screens drive (ADR 0014), through a whole game against simulated
 * players: what the iOS and Android screens show at each step. Runs on the JVM, Android and iOS.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GameControllerTest {

    private class InMemoryPlayers : LocalPlayerStore {
        override val playerId = "me"
        override var displayName = ""
        override var importFilters = ImportFilters()
    }

    /** Photos as files, the prepared copies included. */
    private class InMemoryFiles : MediaFiles, MediaPreparer {
        val stored = mutableMapOf<String, ByteArray>()
        var cleared = 0
        override fun read(uri: String): ByteArray? = stored[uri]
        override fun save(mediaId: String, bytes: ByteArray): String = "file:///received/$mediaId".also { stored[it] = bytes }
        override fun clear() {
            cleared++
            stored.keys.removeAll { !it.startsWith("content://") }
        }
        override suspend fun prepare(sourceUri: String): String? =
            stored[sourceUri]?.let { bytes -> "file:///prepared/${sourceUri.hashCode()}".also { stored[it] = bytes } }
    }

    /** The radio is never used here: every game is simulated. */
    private object NoRadio : SessionFactory {
        override fun host(player: LocalPlayer, scope: CoroutineScope): HostSession = error("no radio in this test")
        override fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession = error("no radio in this test")
        override fun release() = Unit
    }

    private val players = InMemoryPlayers()
    private val files = InMemoryFiles()

    private fun TestScope.controller(withSimulatedGames: Boolean = true): GameController {
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val games = FakeNetworkGames(
            files = files,
            sampleImages = SampleImages { _, player, photo -> byteArrayOf(player.toByte(), photo.toByte()) },
            clock = { testScheduler.currentTime },
            random = Random(47),
            photosPerPlayer = 2,
            voteDelayMs = 500L..1_500L
        )
        return GameController(
            players = players,
            sessions = NoRadio,
            preparer = files,
            scope = scope,
            simulatedGames = games.takeIf { withSimulatedGames },
            clock = { testScheduler.currentTime }
        )
    }

    private fun TestScope.settle(ms: Long = 3_000) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun noGameStartsBeforeThePlayerHasAName() = runTest {
        val game = controller()

        game.hostSimulatedGame(2)
        assertEquals(Role.NONE, game.uiState.value.role)

        game.setDisplayName("  ")
        assertEquals("", game.uiState.value.displayName, "a blank name is not a name")
        game.setDisplayName("Antoine")
        assertEquals("Antoine", game.uiState.value.displayName)
        game.close()
    }

    @Test
    fun aWholeSimulatedGameAsTheScreensSeeIt() = runTest {
        players.displayName = "Me"
        files.stored["content://gallery/1"] = byteArrayOf(9)
        val game = controller()

        game.hostSimulatedGame(2)
        assertEquals(Role.HOST, game.uiState.value.role)
        assertEquals(SessionState.LOBBY, game.uiState.value.session?.state)

        // Each simulated player asks to join: the screens show one code at a time.
        repeat(2) {
            settle(100)
            assertNotNull(game.uiState.value.pendingConnection, "player ${it + 1} waits for the code check")
            game.acceptConnection()
        }
        game.importPhotos(listOf("content://gallery/1"))
        settle()
        val lobby = game.uiState.value
        assertNull(lobby.pendingConnection)
        assertEquals(listOf("Me", "Ana (sim)", "Ben (sim)"), lobby.session?.players?.map { it.displayName })
        assertTrue(lobby.canStart)

        game.startGame()
        var rounds = 0
        while (game.uiState.value.session?.state == SessionState.IN_ROUND) {
            settle()
            val round = game.uiState.value
            assertNotNull(round.currentRoundUri, "the round's photo is shown")
            assertFalse(round.hasVoted)
            game.submitVote(round.session!!.players.first().id)
            settle(100)
            assertTrue(game.uiState.value.hasVoted)
            assertEquals(SessionState.REVEAL, game.uiState.value.session?.state, "everyone voted")
            game.nextRound()
            rounds++
        }

        assertEquals(5, rounds, "one round per photo")
        assertEquals(SessionState.ENDED, game.uiState.value.session?.state)
        assertEquals(3, game.uiState.value.session?.scores?.size, "a score for each player")

        game.leaveSession()
        assertEquals(Role.NONE, game.uiState.value.role)
        assertNull(game.uiState.value.session)
        assertTrue(files.stored.keys.none { it.startsWith("file:///prepared/") }, "the copies sent go with the session")
        game.close()
    }

    @Test
    fun withoutSimulatedGamesNothingStarts() = runTest {
        players.displayName = "Me"
        val game = controller(withSimulatedGames = false)

        game.hostSimulatedGame(2)

        assertEquals(Role.NONE, game.uiState.value.role)
        game.close()
    }
}
